package io.github.alx.chatguard.captcha;

import io.github.alx.chatguard.config.CaptchaAppearance.Theme;
import org.bukkit.map.MapPalette;

import java.awt.Color;
import java.awt.Graphics2D;
import java.util.Random;

/** Pixel art drawn in the native 128px map palette. Keep the horizon clear for the answer. */
enum CaptchaLandscape {
    MOONLIGHT(48, 20, 21, 22, 33, 20, 48, 44),
    SUNRISE(52, 40, 42, 9, 10, 41, 40, 52),
    ALPINE(44, 36, 38, 32, 33, 36, 44, 28);

    private static final CaptchaLandscape[] SCENES = values();
    private static final Color SNOW = Color.WHITE;
    private static final Color GOLD = color(10);
    private final Color night;
    private final Color twilight;
    private final Color dawn;
    private final Color sky;
    private final Color horizon;
    private final Color rock;
    private final Color shade;
    private final Color trees;

    CaptchaLandscape(int night, int twilight, int dawn, int sky, int horizon, int rock, int shade, int trees) {
        this.night = color(night);
        this.twilight = color(twilight);
        this.dawn = color(dawn);
        this.sky = color(sky);
        this.horizon = color(horizon);
        this.rock = color(rock);
        this.shade = color(shade);
        this.trees = color(trees);
    }

    private static Color color(int index) {
        return MapPalette.getColor((byte) index);
    }

    static void draw(Graphics2D g, Random random, boolean multiline, Theme theme) {
        CaptchaLandscape scene = theme == Theme.RANDOM ? SCENES[random.nextInt(SCENES.length)] : valueOf(theme.name());
        scene.sky(g, random, multiline);
        scene.mountains(g, random, multiline);
    }

    private void sky(Graphics2D g, Random random, boolean multiline) {
        g.setColor(SNOW);
        g.fillRect(0, 0, 128, 128);
        int step = multiline ? 2 : 6;
        g.setColor(night);
        g.fillRect(0, 0, 128, 16);
        g.setColor(twilight);
        g.fillRect(0, 16, 128, step);
        g.setColor(dawn);
        g.fillRect(0, 16 + step, 128, step);
        g.setColor(sky);
        g.fillRect(0, 16 + step * 2, 128, step);
        g.setColor(horizon);
        g.fillRect(0, 16 + step * 3, 128, step);
        g.setColor(GOLD);
        for (int x : new int[] {9, 118}) {
            g.fillRect(x - 2, 10, 5, 1);
            g.fillRect(x, 8, 1, 5);
        }
        g.setColor(SNOW);
        for (int i = 0; i < 17; i++) {
            g.fillRect(random.nextInt(128), 17 + random.nextInt(step + 4), 1, 1);
        }
        int sun = random.nextBoolean() ? 24 : 104;
        int radius = multiline ? 4 : 7;
        int center = multiline ? 21 : 29;
        g.setColor(this == SUNRISE ? SNOW : GOLD);
        g.fillRect(sun - radius + 2, center - radius, radius * 2 - 4, radius * 2);
        g.fillRect(sun - radius, center - radius + 2, radius * 2, radius * 2 - 4);
        if (multiline) {
            return;
        }
        g.setColor(SNOW);
        for (int i = 0; i < 4; i++) {
            int x = i * 36 + random.nextInt(12);
            int y = 33 + random.nextInt(6);
            g.fillRect(x - 6, y, 28, 2);
            g.fillRect(x, y - 2, 14, 2);
            g.fillRect(x + 4, y - 4, 6, 2);
        }
    }

    private void mountains(Graphics2D g, Random random, boolean multiline) {
        for (int x = -6; x < 152; x += 22) {
            peak(g, x, 88 + random.nextInt(6), 24);
        }
        // Lower just the two tallest summits to clear the last row of a long code.
        int offset = multiline ? 6 : 0;
        peak(g, 18, 83 + offset, 24);
        peak(g, 106, 82 + offset, 26);
        g.setColor(sky);
        g.fillRect(0, 102, 128, 10);
        g.setColor(SNOW);
        for (int i = 0; i < 9; i++) {
            g.fillRect(32 + random.nextInt(56), 103 + random.nextInt(7), 3 + random.nextInt(9), 1);
        }
        g.setColor(trees);
        for (int x = 0; x < 128; x += 5) {
            int edge = Math.max(0, Math.abs(x - 64) - 24);
            int height = 3 + edge / 3 + random.nextInt(6);
            for (int y = 0; y < height; y++) {
                int radius = y / 4;
                g.fillRect(x - radius, 111 - height + y, 1 + radius * 2, 1);
            }
        }
        g.fillRect(0, 110, 128, 18);
    }

    private void peak(Graphics2D g, int x, int y, int height) {
        for (int i = 0; i < height; i += 2) {
            g.setColor(i < 6 ? horizon : rock);
            g.fillRect(x - i, y + i, i + 2, 2);
            g.setColor(i < 4 ? sky : shade);
            g.fillRect(x + 2, y + i, i, 2);
        }
    }
}
