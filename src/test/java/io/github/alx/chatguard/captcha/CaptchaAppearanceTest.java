package io.github.alx.chatguard.captcha;

import io.github.alx.chatguard.config.CaptchaAppearance;
import io.github.alx.chatguard.player.Messages;
import org.bukkit.map.MapPalette;
import org.junit.Test;

import java.awt.Color;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;

import static io.github.alx.chatguard.RulesTest.yaml;
import static org.junit.Assert.*;

public class CaptchaAppearanceTest {
    private static CaptchaAppearance appearance(String fields) {
        return new CaptchaAppearance(yaml("captcha: {appearance: {" + fields + "}}"));
    }

    private static CaptchaImage render(String fields) {
        return new CaptchaImage("B5m#z", new Random(127), appearance(fields), Messages.defaults());
    }

    @Test
    public void paletteConversionMatchesCraftBukkitForAllThemesAndCustomInk() {
        for (String theme : Arrays.asList("moonlight", "alpine", "sunrise")) {
            CaptchaImage image = render("theme: " + theme + ", code-color: '#A8B49C', lines: {width: 2.5}");
            assertArrayEquals(theme, MapPalette.imageToBytes(image.image), image.pixels);
        }
    }

    @Test
    public void explicitDefaultsMatchUnconfiguredMaps() {
        CaptchaAppearance defaults = new CaptchaAppearance(yaml("{}"));
        CaptchaImage original = new CaptchaImage("B5m#z", new Random(127), defaults, Messages.defaults());
        CaptchaImage configured = render("theme: random, font: Monospaced, font-size: 44, code-color: '#000000', "
                + "lines: {count: 5, width: 1.35, opacity: 65, color: '#73808F'}");
        assertArrayEquals(original.pixels, configured.pixels);
        assertEquals(1.35f, defaults.lineWidth, 0f);
        assertFalse(Arrays.equals(original.pixels, render("lines: {width: 1.0}").pixels));
        assertEquals(new Color(115, 128, 143, 166), defaults.lineColor);
    }

    @Test
    public void olderFontSettingUsesTheJavaDefault() {
        assertSame(CaptchaAppearance.DEFAULT_FONT, appearance("font: atkinson").font);
        assertArrayEquals(render("").pixels, render("font: Atkinson").pixels);
    }

    @Test
    public void fixedThemesUseTheirOwnSkyAndDoNotChangeFutureRequests() {
        byte[] before = render("").pixels;
        assertEquals(MapPalette.getColor((byte) 48).getRGB(), render("theme: moonlight").image.getRGB(0, 0));
        assertEquals(MapPalette.getColor((byte) 52).getRGB(), render("theme: sunrise").image.getRGB(0, 0));
        assertEquals(MapPalette.getColor((byte) 44).getRGB(), render("theme: ALPINE").image.getRGB(0, 0));
        assertArrayEquals(before, render("").pixels);
    }

    @Test
    public void longCodesLeaveTheLandscapeClearAndKeepLakeReflections() {
        CaptchaAppearance clear = appearance("theme: moonlight, lines: {count: 0}");
        for (String code : Arrays.asList("Q8%r4P7", "ggjpyqgg", "W9%gyqJ4W9%gyqJ4",
                String.join("", Collections.nCopies(8, "Q8%r4P7g")))) {
            CaptchaImage map = new CaptchaImage(code, new Random(84), clear, Messages.defaults());
            String empty = String.join("", Collections.nCopies(code.length(), " "));
            CaptchaImage scene = new CaptchaImage(empty, new Random(84), clear, Messages.defaults());
            boolean reflection = false;
            boolean water = false;
            for (int y = 0; y < CaptchaImage.SIZE; y++) {
                if (y >= 25 && y < 88) {
                    continue;
                }
                for (int x = 0; x < CaptchaImage.SIZE; x++) {
                    int pixel = map.image.getRGB(x, y);
                    assertEquals(code, scene.image.getRGB(x, y), pixel);
                    if (y >= 103 && y < 110 && x >= 32 && x < 100) {
                        reflection |= pixel == Color.WHITE.getRGB();
                        water |= pixel == MapPalette.getColor((byte) 22).getRGB();
                    }
                }
            }
            assertTrue("Missing lake or reflections", water && reflection);
        }
    }

    @Test
    public void inkAndLineOptionsChangeRenderedPixels() {
        CaptchaImage none = render("lines: {count: 0}");
        assertArrayEquals(none.pixels, render("lines: {opacity: 0}").pixels);
        assertFalse(Arrays.equals(none.pixels,
                render("lines: {count: 1, color: '#FF0000', width: 3, opacity: 100}").pixels));
        CaptchaImage small = render("font: serif, font-size: 16, code-color: '#FF0000', lines: {count: 0}");
        CaptchaImage large = render("font: serif, font-size: 44, code-color: '#FF0000', lines: {count: 0}");
        assertTrue(redPixels(small) > 0);
        assertTrue(redPixels(large) > redPixels(small));
    }

    private static int redPixels(CaptchaImage image) {
        int count = 0;
        for (int y = 44; y < 84; y++) {
            for (int x = 0; x < CaptchaImage.SIZE; x++) {
                if (image.image.getRGB(x, y) == Color.RED.getRGB()) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    public void defaultPercentHasTwoOpenRingsAndADistinctSlashOnTheMap() {
        CaptchaAppearance clear = appearance("lines: {count: 0}");
        CaptchaImage code = new CaptchaImage("M7%Q2", new Random(82), clear, Messages.defaults());
        CaptchaImage plain = new CaptchaImage("M7 Q2", new Random(82), clear, Messages.defaults());
        byte ink = MapPalette.matchColor(Color.BLACK);
        boolean upperRing = false;
        boolean lowerRing = false;
        for (int y = 0; y < CaptchaImage.SIZE; y++) {
            int left = 0;
            int right = 0;
            boolean previous = false;
            for (int x = 0; x < CaptchaImage.SIZE; x++) {
                int index = y * CaptchaImage.SIZE + x;
                boolean changed = code.pixels[index] != plain.pixels[index];
                if (changed) {
                    assertTrue("Percent escaped the middle cell", x >= 52 && x < 76);
                }
                boolean dark = changed && code.pixels[index] == ink;
                if (dark && !previous) {
                    if (x < 64) {
                        left++;
                    } else {
                        right++;
                    }
                }
                previous = dark;
            }
            // A horizontal scan through a ring crosses both its edges and the opposite slash.
            upperRing |= y < 64 && left == 2 && right == 1;
            lowerRing |= y > 64 && left == 1 && right == 2;
        }
        assertTrue("Missing upper-left ring or slash", upperRing);
        assertTrue("Missing lower-right ring or slash", lowerRing);
    }

    @Test
    public void whiteInkKeepsAVisibleOutlineOnWhitePaper() {
        CaptchaImage white = render("code-color: '#FFFFFF', lines: {count: 0}");
        byte paper = MapPalette.matchColor(Color.WHITE);
        int visible = 0;
        for (int i = 48 * CaptchaImage.SIZE; i < 80 * CaptchaImage.SIZE; i++) {
            if (white.pixels[i] != paper) {
                visible++;
            }
        }
        assertTrue(visible > 100);
    }

    @Test
    public void localizedLabelsStayInsideTheHeaderAndFooter() {
        Messages labels = new Messages(Collections.singletonMap("captcha",
                Collections.singletonMap("map-header", "&aEnter this long challenge code in chat to continue")));
        byte[] normal = render("").pixels;
        byte[] translated = new CaptchaImage("B5m#z", new Random(127), appearance(""), labels).pixels;
        assertFalse(Arrays.equals(normal, translated));
        int offset = 16 * CaptchaImage.SIZE;
        assertArrayEquals(Arrays.copyOfRange(normal, offset, normal.length),
                Arrays.copyOfRange(translated, offset, translated.length));
    }

    @Test
    public void invalidAppearanceFailsBeforeIssuingMaps() {
        for (String invalid : Arrays.asList("theme: ocean", "font: NoSuchFontChatGuard123", "font-size: 49",
                "code-color: '#zzzzzz'", "lines: 2", "lines: {count: -1}", "lines: {count: 13}",
                "lines: {width: .nan}", "lines: {width: 3.1}", "lines: {opacity: 101}")) {
            assertThrows(invalid, IllegalArgumentException.class, () -> appearance(invalid));
        }
    }
}
