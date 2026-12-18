package io.github.alx.chatguard.config;

import io.github.alx.chatguard.filter.TextRules;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class CaptchaSettings {
    private static final String DEFAULT_CHARACTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789!@#$%&";
    private static final String CHAT_CHARACTERS = readChatCharacters();
    public final boolean enabled;
    public final boolean map;
    public final int mapPreviewSeconds;
    public final boolean logConsole;
    public final int threshold;
    public final int length;
    public final String characters;
    public final TextRules rules;
    public final CaptchaAppearance appearance;

    CaptchaSettings(YamlFile config) {
        enabled = config.flag("captcha.enabled", true);
        logConsole = config.flag("captcha.log-console", true);
        threshold = config.number("captcha.threshold", 5, 1, Integer.MAX_VALUE);
        mapPreviewSeconds = config.number("captcha.map-preview-seconds", 60, 1, 600);
        length = config.number("captcha.code.length", 5, 1, 64);
        characters = config.text("captcha.code.characters", DEFAULT_CHARACTERS);
        if (isInvalidChatInput(characters)) {
            throw new IllegalArgumentException("captcha.code.characters must contain chat-safe characters");
        }
        // The bundled config enables maps. Existing configs without this key keep private chat.
        map = config.flag("captcha.code.via.map", false);
        rules = TextRules.captcha(config);
        appearance = new CaptchaAppearance(config);
    }

    public static boolean isInvalidChatInput(String text) {
        return text.isEmpty() || text.chars().anyMatch(c -> CHAT_CHARACTERS.indexOf(c) < 0);
    }

    // CB1060 disconnects players whose chat contains characters outside its font table.
    private static String readChatCharacters() {
        InputStream input = CaptchaSettings.class.getResourceAsStream("/font.txt");
        if (input != null) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                StringBuilder chars = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("#")) {
                        chars.append(line);
                    }
                }
                return chars.toString().replace(" ", "").replace("/", "");
            } catch (IOException ignored) {
                // Use a conservative alphabet on forks without a readable font table.
            }
        }
        return DEFAULT_CHARACTERS + "IOlo01";
    }
}
