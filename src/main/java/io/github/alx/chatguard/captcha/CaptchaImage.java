package io.github.alx.chatguard.captcha;

import io.github.alx.chatguard.config.CaptchaAppearance;
import io.github.alx.chatguard.player.Messages;
import org.bukkit.map.MapPalette;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Random;

/** Produces both the PNG source and the 1060 palette pixels without touching a player or world. */
final class CaptchaImage {
    static final int SIZE = 128;
    private static final int SINGLE_LINE_LIMIT = 6;
    // The compact sky ends at row 24. Leave the summits and shoreline clear below row 87.
    private static final int MULTILINE_HEIGHT = 62;
    private static final int MULTILINE_CENTER = 56;
    private static final Font HINT = CaptchaAppearance.DEFAULT_FONT.deriveFont(13f);

    final BufferedImage image;
    final byte[] pixels;

    CaptchaImage(String code, Random random, CaptchaAppearance appearance, Messages messages) {
        image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            boolean multiline = code.length() > SINGLE_LINE_LIMIT;
            CaptchaLandscape.draw(g, random, multiline, appearance.theme);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setColor(Color.WHITE);
            label(g, messages.plain("captcha.map-header"), 9, 102);
            label(g, messages.plain("captcha.map-footer"), 118, 122);
            g.setColor(appearance.codeColor);
            drawCode(g, code, appearance, multiline);
            drawLines(g, random, appearance);
        } finally {
            g.dispose();
        }
        pixels = toMapPixels(image);
    }

    /**
     * CB1060's imageToBytes copies the entire bitmap and scans the palette for every pixel.
     * The landscape repeats many exact colors. A small direct cache avoids redundant lookups and
     * retains the same matchColor result even when two colors share a slot.
     */
    private static byte[] toMapPixels(BufferedImage image) {
        // The freshly allocated TYPE_INT_RGB raster is contiguous. Ignore the unused high byte.
        int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        int[] colors = new int[2048];
        byte[] palette = new byte[colors.length];
        byte[] result = new byte[SIZE * SIZE];
        for (int i = 0; i < result.length; i++) {
            int rgb = pixels[i] | 0xff000000; // Zero always denotes an unused cache slot.
            int slot = (rgb ^ (rgb >>> 11)) & (colors.length - 1);
            if (colors[slot] != rgb) {
                colors[slot] = rgb;
                palette[slot] = MapPalette.matchColor(new Color(rgb));
            }
            result[i] = palette[slot];
        }
        return result;
    }

    private static void label(Graphics2D g, String text, int y, int width) {
        Font font = HINT;
        int measured = g.getFontMetrics(font).stringWidth(text);
        if (measured > width) {
            font = font.deriveFont(Math.max(8f, font.getSize2D() * width / measured));
            FontMetrics metrics = g.getFontMetrics(font);
            if (metrics.stringWidth(text) > width) {
                int end = 0;
                while (end < text.length()) {
                    int next = text.offsetByCodePoints(end, 1);
                    if (metrics.stringWidth(text.substring(0, next) + "...") > width) {
                        break;
                    }
                    end = next;
                }
                text = text.substring(0, end) + "...";
            }
        }
        g.setFont(font);
        centered(g, text, y, false, false);
    }

    private static void drawLines(Graphics2D g, Random random, CaptchaAppearance appearance) {
        int count = appearance.lineCount;
        if (count == 0 || appearance.lineColor.getAlpha() == 0) {
            return;
        }
        // Stroke a single path so intersections don't accumulate opacity.
        Path2D.Float lines = new Path2D.Float();
        for (int i = 0; i < count; i++) {
            int top = 34 + random.nextInt(21);
            int bottom = 74 + random.nextInt(21);
            boolean rising = i % 2 == 0;
            int bend = count == 1 ? 64 : 32 + 64 * i / (count - 1);
            lines.moveTo(4, rising ? bottom : top);
            lines.curveTo(36, bend + random.nextInt(17) - 8, 92, bend + random.nextInt(17) - 8,
                    124, rising ? top : bottom);
        }
        g.setColor(appearance.lineColor);
        g.setStroke(new BasicStroke(appearance.lineWidth));
        g.draw(lines);
    }

    private static void drawCode(Graphics2D g, String code, CaptchaAppearance appearance, boolean multiline) {
        Font font = appearance.font;
        if (font != CaptchaAppearance.DEFAULT_FONT && font.canDisplayUpTo(code) >= 0) {
            font = CaptchaAppearance.DEFAULT_FONT;
        }
        float advance = maxAdvance(g, font, code);
        int rows = 1;
        float size = Math.min(appearance.fontSize, 118f / (code.length() * advance));
        // Keep short codes on one line. Fit longer ones to both dimensions of the map.
        for (int lines = 2; multiline && lines <= 8; lines++) {
            int count = (code.length() + lines - 1) / lines;
            float rowSize = Math.min(appearance.fontSize, (float) MULTILINE_HEIGHT / lines);
            float candidate = Math.min(rowSize, 118f / (count * advance));
            if (candidate > size) {
                rows = lines;
                size = candidate;
            }
        }
        int columns = (code.length() + rows - 1) / rows;
        int lineHeight = MULTILINE_HEIGHT / rows;
        int center = multiline ? MULTILINE_CENTER : SIZE / 2;
        Color ink = appearance.codeColor;
        // Pale ink would disappear against the white center after conversion to the beta palette.
        boolean outline = 299 * ink.getRed() + 587 * ink.getGreen() + 114 * ink.getBlue() > 150000;
        g.setFont(font.deriveFont(size));
        for (int i = 0; i < rows; i++) {
            int start = i * columns;
            centered(g, code.substring(start, Math.min(start + columns, code.length())),
                    center + (2 * i + 1 - rows) * lineHeight / 2, outline, font == CaptchaAppearance.DEFAULT_FONT);
        }
    }

    private static float maxAdvance(Graphics2D g, Font font, String code) {
        if (font == CaptchaAppearance.DEFAULT_FONT) {
            return (float) font.getStringBounds("W", g.getFontRenderContext()).getWidth() / font.getSize2D();
        }
        // A system font may be proportional. Reserve enough space for its widest answer character.
        double width = 0;
        for (int i = 0; i < code.length(); i++) {
            width = Math.max(width, font.getStringBounds(code, i, i + 1, g.getFontRenderContext()).getWidth());
        }
        return (float) width / font.getSize2D();
    }

    private static void centered(Graphics2D g, String text, int y, boolean outline, boolean defaultCode) {
        FontMetrics metrics = g.getFontMetrics();
        int x = (SIZE - metrics.stringWidth(text)) / 2;
        int baseline = y + (metrics.getAscent() - metrics.getDescent()) / 2;
        if (defaultCode && text.indexOf('%') >= 0) {
            drawPercents(g, text, x, baseline, outline);
            text = text.replace('%', ' ');
        }
        if (outline) {
            Color ink = g.getColor();
            g.setColor(Color.BLACK);
            g.drawString(text, x - 1, baseline);
            g.drawString(text, x + 1, baseline);
            g.drawString(text, x, baseline - 1);
            g.drawString(text, x, baseline + 1);
            g.setColor(ink);
        }
        g.drawString(text, x, baseline);
    }

    // On some Java 8 systems the Monospaced percent looks like an 8 at map resolution.
    // Keep the original cells and digit height, with a steep slash between two open rings.
    private static void drawPercents(Graphics2D g, String text, int x, int baseline, boolean outline) {
        Font font = g.getFont();
        float advance = (float) font.getStringBounds("0", g.getFontRenderContext()).getWidth();
        Rectangle2D digit = font.createGlyphVector(g.getFontRenderContext(), "0").getVisualBounds();
        float stroke = advance * 0.12f;
        float diameter = advance * 0.26f;
        float top = baseline + (float) digit.getY() + stroke / 2;
        float bottom = baseline + (float) digit.getMaxY() - stroke / 2;
        Path2D.Float marks = new Path2D.Float();
        for (int i = text.indexOf('%'); i >= 0; i = text.indexOf('%', i + 1)) {
            float left = x + (i + 0.14f) * advance;
            float right = x + (i + 0.86f) * advance;
            marks.append(new Ellipse2D.Float(left, top, diameter, diameter), false);
            marks.moveTo(left, bottom);
            marks.lineTo(right, top);
            marks.append(new Ellipse2D.Float(right - diameter, bottom - diameter, diameter, diameter), false);
        }
        if (outline) {
            Color ink = g.getColor();
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(stroke + 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(marks);
            g.setColor(ink);
        }
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(marks);
    }
}
