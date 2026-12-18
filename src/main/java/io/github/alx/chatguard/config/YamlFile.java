package io.github.alx.chatguard.config;

import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads the SnakeYAML version supplied by CB1060 without Bukkit's silent load failures. */
public final class YamlFile {
    private final Map<?, ?> values;

    public YamlFile(Map<?, ?> values) {
        this.values = values;
    }

    public static YamlFile load(Path path) throws IOException {
        return new YamlFile(read(path));
    }

    public static Map<?, ?> read(Path path) throws IOException {
        copyDefault(path, path.getFileName().toString());
        return readExisting(path);
    }

    public static void copyDefault(Path path, String resource) throws IOException {
        if (Files.notExists(path)) {
            Files.createDirectories(path.getParent());
            try (InputStream source = YamlFile.class.getResourceAsStream("/" + resource)) {
                if (source == null) {
                    throw new IOException("Missing default resource " + resource);
                }
                Files.copy(source, path);
            }
        }
    }

    public static Map<?, ?> readExisting(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path)) {
            return parse(reader, path.getFileName().toString());
        }
    }

    public static Map<?, ?> bundled(String name) throws IOException {
        try (InputStream input = YamlFile.class.getResourceAsStream("/" + name)) {
            if (input == null) {
                throw new IOException("Missing default resource " + name);
            }
            return parse(new InputStreamReader(input, StandardCharsets.UTF_8), name);
        }
    }

    static Map<?, ?> parse(Reader reader, String name) throws IOException {
        try {
            Object root = new Yaml(new CheckedConstructor(name)).load(reader);
            if (root == null) {
                return Collections.emptyMap();
            }
            if (!(root instanceof Map)) {
                throw new IOException("Expected a mapping in " + name);
            }
            return (Map<?, ?>) root;
        } catch (YAMLException e) {
            // Parser messages can include the webhook URL or a verification code.
            throw new IOException("Invalid YAML in " + name);
        }
    }

    // CB1060's SnakeYAML silently replaces earlier settings when a key is repeated.
    // Check explicit keys before merging anchored mappings, without logging any YAML content.
    private static final class CheckedConstructor extends SafeConstructor {
        private final String file;

        private CheckedConstructor(String file) {
            this.file = file;
        }

        @Override
        protected void constructMapping2ndStep(MappingNode node, Map<Object, Object> mapping) {
            Set<String> keys = new HashSet<>();
            for (NodeTuple entry : node.getValue()) {
                if (entry.getKeyNode() instanceof ScalarNode) {
                    ScalarNode key = (ScalarNode) entry.getKeyNode();
                    if (!keys.add(key.getValue())) {
                        throw new IllegalArgumentException("Duplicate key in " + file
                                + " at line " + (key.getStartMark().getLine() + 1));
                    }
                }
            }
            super.constructMapping2ndStep(node, mapping);
        }
    }

    public static void save(Path path, Map<String, ?> data) throws IOException {
        Path temp = Files.createTempFile(path.getParent(), "chatguard-", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(temp)) {
                new Yaml().dump(data, writer);
            }
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public Object get(String path) {
        Object current = values;
        int start = 0;
        while (true) {
            if (current == null) {
                return null;
            }
            if (!(current instanceof Map)) {
                throw new IllegalArgumentException(path.substring(0, start - 1) + " must be a mapping");
            }
            int dot = path.indexOf('.', start);
            Map<?, ?> section = (Map<?, ?>) current;
            if (dot < 0) {
                return section.get(path.substring(start));
            }
            current = section.get(path.substring(start, dot));
            start = dot + 1;
        }
    }

    public boolean flag(String key, boolean fallback) {
        Object value = get(key);
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof Boolean)) {
            throw new IllegalArgumentException(key + " must be true or false");
        }
        return (Boolean) value;
    }

    public void requireSection(String key) {
        Object value = get(key);
        if (value != null && !(value instanceof Map)) {
            throw new IllegalArgumentException(key + " must be a mapping");
        }
    }

    public String text(String key, String fallback) {
        Object value = get(key);
        return value == null ? fallback : string(key, value);
    }

    public static String string(String key, Object value) {
        if (!(value instanceof String)) {
            throw new IllegalArgumentException(key + " must contain quoted text");
        }
        return (String) value;
    }

    public int number(String key, int fallback, int min, int max) {
        Object value = get(key);
        return value == null ? fallback : integer(key, value, min, max);
    }

    public static int integer(String key, Object value, int min, int max) {
        if (!(value instanceof Integer) || (int) value < min || (int) value > max) {
            throw new IllegalArgumentException(key + " must be an integer between " + min + " and " + max);
        }
        return (int) value;
    }

    public List<?> list(String key) {
        Object value = get(key);
        if (value == null) {
            return Collections.emptyList();
        }
        if (!(value instanceof List)) {
            throw new IllegalArgumentException(key + " must be a list");
        }
        return (List<?>) value;
    }

    public List<String> strings(String key) {
        List<String> result = new ArrayList<>();
        for (Object value : list(key)) {
            String text = string(key, value).trim();
            if (text.isEmpty()) {
                throw new IllegalArgumentException("Empty entry in " + key);
            }
            result.add(text);
        }
        return result;
    }
}
