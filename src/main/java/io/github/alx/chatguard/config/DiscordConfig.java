package io.github.alx.chatguard.config;

import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Snapshot of the Discord settings that produced a particular webhook request. */
public final class DiscordConfig {
    private static final String FILE = "discord.yml";
    private static final String[] TYPES = {"chat", "sign", "name", "captcha"};
    private static final Pattern LINE_BREAK = Pattern.compile("\r\n|[\n\r\u0085\u2028\u2029]");
    private final Path file;
    private final byte[] original;
    private final Map<?, ?> values;

    public static DiscordConfig load(Path file) throws IOException {
        YamlFile.copyDefault(file.toAbsolutePath(), FILE);
        return new DiscordConfig(file.toRealPath());
    }

    private DiscordConfig(Path file) throws IOException {
        this.file = file;
        original = Files.readAllBytes(file);
        values = YamlFile.parse(new StringReader(source()), FILE);
    }

    public YamlFile settings() {
        return new YamlFile(values);
    }

    private String source() throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(original)).toString();
    }

    private boolean hasChanged() throws IOException {
        try {
            return !Arrays.equals(original, Files.readAllBytes(file));
        } catch (NoSuchFileException deleted) {
            return true;
        }
    }

    /** A delayed failure must never reset a replacement webhook or an administrator's edits. */
    public boolean disableEmbeds() throws IOException {
        if (hasChanged()) {
            return false;
        }
        YamlFile config = settings();
        boolean enabled = false;
        for (String type : TYPES) {
            enabled |= Boolean.TRUE.equals(config.get("embed-log.type." + type));
        }
        if (!enabled) {
            return true;
        }
        String updated = disabledSource(source());
        Path temp = Files.createTempFile(file.getParent(), "chatguard-discord-", ".tmp");
        try {
            Files.write(temp, updated.getBytes(StandardCharsets.UTF_8));
            if (hasChanged()) {
                return false;
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private String disabledSource(String source) throws IOException {
        Node root;
        try {
            root = new Yaml(new SafeConstructor()).compose(new StringReader(source));
        } catch (YAMLException invalid) {
            throw new IOException("Invalid YAML in discord.yml");
        }
        Node types = child(child(root, "embed-log"), "type");
        Map<Object, Object> expected = new LinkedHashMap<>(values);
        Map<Object, Object> flags = copySection(copySection(expected, "embed-log"), "type");
        // Work backwards so replacing a scalar never shifts a later edit's source position.
        Map<Integer, Integer> edits = new TreeMap<>(Collections.reverseOrder());
        for (String type : TYPES) {
            if (!Boolean.TRUE.equals(flags.get(type))) {
                continue;
            }
            Node flag = child(types, type);
            if (!(flag instanceof ScalarNode) || !Tag.BOOL.equals(flag.getTag())) {
                throw unsafeEdit();
            }
            int start = offset(source, flag.getStartMark());
            int end = offset(source, flag.getEndMark());
            if (start > end || end > source.length()
                    || !source.substring(start, end).equals(((ScalarNode) flag).getValue())) {
                throw unsafeEdit();
            }
            edits.put(start, end);
            flags.put(type, false);
        }
        StringBuilder text = new StringBuilder(source);
        edits.forEach((start, end) -> text.replace(start, end, "false"));
        String result = text.toString();
        // Aliases or merges can make one scalar control unrelated settings. Refuse those edits.
        if (!expected.equals(YamlFile.parse(new StringReader(result), FILE))) {
            throw unsafeEdit();
        }
        return result;
    }

    private static Map<Object, Object> copySection(Map<Object, Object> parent, String key) {
        Map<Object, Object> copy = new LinkedHashMap<>((Map<?, ?>) parent.get(key));
        parent.put(key, copy);
        return copy;
    }

    private static Node child(Node parent, String key) throws IOException {
        if (parent instanceof MappingNode) {
            for (NodeTuple entry : ((MappingNode) parent).getValue()) {
                Node name = entry.getKeyNode();
                if (name instanceof ScalarNode && key.equals(((ScalarNode) name).getValue())) {
                    return entry.getValueNode();
                }
            }
        }
        throw unsafeEdit();
    }

    // The SnakeYAML version in CB1060 exposes lines and columns, without absolute offsets.
    private static int offset(String source, Mark mark) throws IOException {
        int start = source.startsWith("\uFEFF") ? 1 : 0;
        Matcher lines = LINE_BREAK.matcher(source);
        for (int line = 0; line < mark.getLine(); line++) {
            if (!lines.find()) {
                throw unsafeEdit();
            }
            start = lines.end();
        }
        return start + mark.getColumn();
    }

    private static IOException unsafeEdit() {
        return new IOException("Cannot safely update embed-log.type in discord.yml");
    }
}
