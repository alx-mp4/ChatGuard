package io.github.alx.chatguard.player;

import io.github.alx.chatguard.config.YamlFile;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.TextWrapper;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One immutable catalog per successful reload. Only templates are interpreted as Minecraft colors. */
public final class Messages {
    private static final int CHAT_LIMIT = 119;
    private static final String DEFAULT_FILE = "messages.yml";
    private static final Pattern LANGUAGE = Pattern.compile("[a-zA-Z]{2}-[a-zA-Z]{2}");
    private static final Pattern SLOT = Pattern.compile("%([a-z][a-z0-9-]*)%");
    private static final Map<String, String> BUNDLED = bundled();
    private final Map<String, String> templates = new HashMap<>();

    private static final class Defaults {
        private static final Messages INSTANCE = new Messages(Collections.emptyMap());
    }

    public static Messages defaults() {
        return Defaults.INSTANCE;
    }

    /** Named languages inherit missing keys from bundled English, independently of messages.yml. */
    public static Messages load(Path directory, YamlFile config) throws IOException {
        String selection = config.text("miscellaneous.language", "default").trim();
        Path legacy = directory.resolve(DEFAULT_FILE);
        Path languages = directory.resolve("languages");
        if ("default".equalsIgnoreCase(selection)) {
            if (Files.notExists(legacy)) {
                YamlFile.copyDefault(languages.resolve("en-US.yml"), DEFAULT_FILE);
            }
            return new Messages(YamlFile.read(legacy));
        }
        if (!LANGUAGE.matcher(selection).matches()) {
            throw new IllegalArgumentException("miscellaneous.language must be default or a language code such as en-US");
        }
        String locale = selection.substring(0, 2).toLowerCase(Locale.ROOT) + "-"
                + selection.substring(3).toUpperCase(Locale.ROOT);
        Path file = languages.resolve(locale + ".yml");
        if ("en-US".equals(locale)) {
            YamlFile.copyDefault(file, DEFAULT_FILE);
        }
        try {
            return new Messages(YamlFile.readExisting(file), file.getFileName().toString());
        } catch (NoSuchFileException missing) {
            throw new IOException("Missing language file " + file + " selected by miscellaneous.language", missing);
        }
    }

    private static Map<String, String> bundled() {
        try {
            Map<String, String> values = new HashMap<>();
            flatten("", YamlFile.bundled(DEFAULT_FILE), values, DEFAULT_FILE);
            return values;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load bundled messages.yml", e);
        }
    }

    public Messages(Map<?, ?> overrides) {
        this(overrides, DEFAULT_FILE);
    }

    private Messages(Map<?, ?> overrides, String source) {
        Map<String, String> changes = new HashMap<>();
        flatten("", overrides, changes, source);
        // Earlier messages.yml files included these entries for command-based verification.
        changes.remove("captcha.none");
        changes.remove("captcha.players-only");
        changes.remove("captcha.usage");
        changes.remove("help.captcha");
        for (String key : changes.keySet()) {
            if (!BUNDLED.containsKey(key)) {
                throw new IllegalArgumentException("Unknown " + source + " key " + key);
            }
        }
        String marker = changes.getOrDefault("marker", BUNDLED.get("marker"));
        if (SLOT.matcher(marker).find()) {
            throw new IllegalArgumentException(source + " marker cannot contain placeholders");
        }
        String prefix = changes.getOrDefault("prefix", BUNDLED.get("prefix")).replace("%marker%", marker);
        if (SLOT.matcher(prefix).find()) {
            throw new IllegalArgumentException(source + " prefix only accepts %marker%");
        }
        BUNDLED.forEach((key, original) -> {
            String value = changes.getOrDefault(key, original);
            Matcher slots = SLOT.matcher(value);
            while (slots.find()) {
                if (!"%prefix%".equals(slots.group()) && !"%marker%".equals(slots.group())
                        && !original.contains(slots.group())) {
                    throw new IllegalArgumentException("Unexpected placeholder " + slots.group() + " in " + source + " " + key);
                }
            }
            if (original.contains("%code%") && !value.contains("%code%")) {
                throw new IllegalArgumentException(source + " " + key + " must include %code%");
            }
            templates.put(key, translateColorCodes(value.replace("%prefix%", prefix).replace("%marker%", marker)));
        });
    }

    private static void flatten(String path, Map<?, ?> source, Map<String, String> target, String file) {
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            String key = path + YamlFile.string(file + " key", entry.getKey());
            Object value = entry.getValue();
            if (value instanceof Map) {
                if (!path.isEmpty()) {
                    throw new IllegalArgumentException("Unexpected section in " + file + " " + key);
                }
                flatten(key + ".", (Map<?, ?>) value, target, file);
            } else {
                target.put(key, YamlFile.string(file + " " + key, value));
            }
        }
    }

    public void send(CommandSender sender, String key, Object... values) {
        String message = text(key, values);
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.stripColor(message));
            return;
        }
        int limit;
        while ((limit = firstLineLength(message)) < message.length()) {
            int cut = message.lastIndexOf(' ', limit);
            if (cut < 3) {
                cut = limit;
                if (message.charAt(cut - 1) == '§' || Character.isHighSurrogate(message.charAt(cut - 1))) {
                    cut--;
                }
            }
            String line = message.substring(0, cut);
            sender.sendMessage(line);
            int color = line.lastIndexOf('§');
            String carry = color < 0 || color + 1 == line.length() ? "" : line.substring(color, color + 2);
            message = carry + message.substring(message.charAt(cut) == ' ' ? cut + 1 : cut);
        }
        sender.sendMessage(message);
    }

    // CB1060 also wraps at 320 pixels. Use its own font metrics before it can split a word.
    private static int firstLineLength(String message) {
        int length = Math.min(message.length(), CHAT_LIMIT);
        if (length < 40) {
            return length;
        }
        String[] lines = TextWrapper.wrapText(message.substring(0, length));
        return lines.length > 1 ? lines[0].length() : length;
    }

    public String plain(String key) {
        return ChatColor.stripColor(text(key));
    }

    /** Substitute each token once so player data and codes such as "&a%player%" remain literal. */
    public String text(String key, Object... values) {
        String template = templates.get(key);
        if (template == null) {
            throw new IllegalArgumentException("Missing message " + key);
        }
        if (values.length == 0) {
            return template;
        }
        Matcher slots = SLOT.matcher(template);
        StringBuilder out = new StringBuilder(template.length());
        int position = 0;
        while (slots.find()) {
            out.append(template, position, slots.start());
            String slot = slots.group(1);
            int i = 0;
            while (i < values.length && !slot.equals(values[i])) {
                i += 2;
            }
            if (i >= values.length - 1) {
                throw new IllegalArgumentException("Missing value " + slot + " in " + key);
            }
            out.append(values[i + 1]);
            position = slots.end();
        }
        return out.append(template, position, template.length()).toString();
    }

    static String translateColorCodes(String text) {
        int first = text.indexOf('&');
        if (first < 0) {
            return text;
        }
        char[] chars = text.toCharArray();
        for (int i = first; i < chars.length - 1; i++) {
            if (chars[i] == '&' && "0123456789abcdefABCDEF".indexOf(chars[i + 1]) >= 0) {
                chars[i] = '§';
                chars[i + 1] = Character.toLowerCase(chars[i + 1]);
                i++;
            }
        }
        return new String(chars);
    }
}
