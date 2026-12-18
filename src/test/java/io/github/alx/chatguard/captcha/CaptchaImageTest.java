package io.github.alx.chatguard.captcha;

import io.github.alx.chatguard.config.CaptchaAppearance;
import io.github.alx.chatguard.player.Messages;
import org.bukkit.map.MapPalette;
import org.junit.Test;

import java.awt.Color;
import java.awt.Font;
import java.util.Arrays;
import java.util.Random;

import static io.github.alx.chatguard.RulesTest.yaml;
import static org.junit.Assert.*;

public class CaptchaImageTest {
    private static final CaptchaAppearance DEFAULT = new CaptchaAppearance(yaml("{}"));

    private static CaptchaImage render(String code, long seed) {
        return new CaptchaImage(code, new Random(seed), DEFAULT, Messages.defaults());
    }

    @Test
    public void javaDefaultFontCoversTheCodeAlphabet() {
        Font font = DEFAULT.font;
        assertEquals(Font.MONOSPACED, font.getName());
        assertTrue(font.isBold());
        assertEquals(-1, font.canDisplayUpTo("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%&"));
    }

    @Test
    public void linesRemainVisibleOverTheInkAfterConversionToMapColors() {
        // A space leaves the same background and curves in place, without any ink.
        CaptchaImage plain = render("     ", 1045);
        CaptchaImage code = render("HHHHH", 1045);
        byte ink = MapPalette.matchColor(Color.BLACK);
        int crossings = 0;
        int solid = 0;
        for (int y = 48; y < 80; y++) {
            for (int x = 4; x < 124; x++) {
                int index = y * CaptchaImage.SIZE + x;
                int background = plain.image.getRGB(x, y);
                int pixel = code.image.getRGB(x, y);
                if (pixel == Color.BLACK.getRGB()) {
                    solid++;
                }
                // Translucent blue-gray lines tint the black strokes. Behind the text they'd disappear.
                if (background != Color.WHITE.getRGB() && (pixel & 255) > ((pixel >> 16) & 255)
                        && (pixel & 255) < 100 && code.pixels[index] != ink) {
                    crossings++;
                }
            }
        }
        assertTrue("No overlay visible on the strokes", crossings > 0);
        assertTrue("The letters should dominate the overlay", solid > 4 * crossings);
    }

    @Test
    public void allSupportedLengthsKeepTheCodeInsideTheMapAndOffTheLabels() {
        assertGlyphFits('W');
        assertGlyphFits('%');
    }

    private static void assertGlyphFits(char glyph) {
        for (int length = 1; length <= 64; length++) {
            char[] text = new char[length];
            Arrays.fill(text, glyph);
            CaptchaImage code = render(new String(text), length);
            Arrays.fill(text, ' ');
            CaptchaImage plain = render(new String(text), length);
            int changed = 0;
            for (int i = 0; i < code.pixels.length; i++) {
                if (code.pixels[i] != plain.pixels[i]) {
                    int x = i % CaptchaImage.SIZE;
                    int y = i / CaptchaImage.SIZE;
                    if (x < 2 || x >= 126 || y < 17 || y >= 110) {
                        fail("Clipped " + glyph + " in code of length " + length);
                    }
                    changed++;
                }
            }
            assertTrue("Missing " + glyph + " glyphs at length " + length, changed >= length * 10);
        }
    }
}
