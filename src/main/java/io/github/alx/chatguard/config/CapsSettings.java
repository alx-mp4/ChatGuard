package io.github.alx.chatguard.config;

/** Counts only letters with a case, so punctuation and uncased scripts cannot dilute the ratio. */
public final class CapsSettings {
    private final boolean enabled;
    private final int minimumLetters;
    private final int uppercasePercent;
    public final boolean warnPlayer;

    CapsSettings(YamlFile config) {
        config.requireSection("caps-prevention");
        enabled = config.flag("caps-prevention.enabled", false);
        minimumLetters = config.number("caps-prevention.minimum-letters", 6, 1, 100);
        uppercasePercent = config.number("caps-prevention.uppercase-percent", 80, 1, 100);
        warnPlayer = config.flag("caps-prevention.warn-player", true);
    }

    public boolean blocks(String message) {
        if (!enabled || message.length() < minimumLetters) {
            return false;
        }
        int uppercase = 0;
        int lowercase = 0;
        for (int i = 0; i < message.length();) {
            int codePoint = message.codePointAt(i);
            i += Character.charCount(codePoint);
            if (codePoint == '§' && i < message.length() && Character.digit(message.charAt(i), 16) >= 0) {
                i++; // A preceding chat plugin may already have applied a Beta color code.
                continue;
            }
            int type = Character.getType(codePoint);
            if (type == Character.UPPERCASE_LETTER || type == Character.TITLECASE_LETTER) {
                uppercase++;
            } else if (type == Character.LOWERCASE_LETTER) {
                lowercase++;
            }
        }
        int letters = uppercase + lowercase;
        return letters >= minimumLetters && uppercase * 100 >= letters * uppercasePercent;
    }
}
