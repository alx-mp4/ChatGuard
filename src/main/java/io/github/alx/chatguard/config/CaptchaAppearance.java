package io.github.alx.chatguard.config;

import java.awt.Color;
import java.awt.Font;
import java.util.Locale;

/** Immutable drawing settings captured when a map is requested. */
public final class CaptchaAppearance {
    public enum Theme {
        RANDOM, MOONLIGHT, SUNRISE, ALPINE
    }

    private static final String ROOT = "captcha.appearance.";
    public static final Font DEFAULT_FONT = new Font(Font.MONOSPACED, Font.BOLD, 32);

    public final Theme theme;
    public final Font font;
    public final int fontSize;
    public final Color codeColor;
    public final int lineCount;
    public final float lineWidth;
    public final Color lineColor;

    public CaptchaAppearance(YamlFile config) {
        config.requireSection("captcha.appearance");
        config.requireSection(ROOT + "lines");
        String selection = config.text(ROOT + "theme", "random").trim();
        try {
            theme = Theme.valueOf(selection.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException(ROOT + "theme must be random, moonlight, sunrise or alpine");
        }
        font = fontFamily(config.text(ROOT + "font", Font.MONOSPACED).trim());
        fontSize = config.number(ROOT + "font-size", 44, 12, 48);
        codeColor = color(config, "code-color", "#000000");
        lineCount = config.number(ROOT + "lines.count", 5, 0, 12);
        lineWidth = width(config.get(ROOT + "lines.width"));
        Color tint = color(config, "lines.color", "#73808F");
        int opacity = config.number(ROOT + "lines.opacity", 65, 0, 100);
        lineColor = new Color(tint.getRed(), tint.getGreen(), tint.getBlue(), Math.round(opacity * 255f / 100));
    }

    private static Font fontFamily(String name) {
        // Keep existing 7.0.0 configs loadable after removing the old font resource.
        if (Font.MONOSPACED.equalsIgnoreCase(name) || "atkinson".equalsIgnoreCase(name)) {
            return DEFAULT_FONT;
        }
        // Java silently substitutes Dialog for an unknown family. Catch typos during reload.
        Font font = new Font(name, Font.BOLD, 32);
        if (Font.DIALOG.equalsIgnoreCase(font.getFamily(Locale.ROOT)) && !Font.DIALOG.equalsIgnoreCase(name)) {
            throw new IllegalArgumentException(ROOT + "font must be a Java font family or a font installed on the server");
        }
        return font;
    }

    private static Color color(YamlFile config, String property, String fallback) {
        String hex = config.text(ROOT + property, fallback);
        if (!hex.matches("#[0-9A-Fa-f]{6}")) {
            throw new IllegalArgumentException(ROOT + property + " requires a quoted #RRGGBB color");
        }
        return Color.decode(hex);
    }

    private static float width(Object value) {
        if (value == null) {
            return 1.35f;
        }
        if (value instanceof Number) {
            double number = ((Number) value).doubleValue();
            if (number >= 0.25 && number <= 3) {
                return (float) number;
            }
        }
        throw new IllegalArgumentException(ROOT + "lines.width must be a number from 0.25 to 3");
    }
}
