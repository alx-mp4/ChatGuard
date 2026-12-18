package io.github.alx.chatguard.player;

import io.github.alx.chatguard.config.Settings;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class MessagesTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void translatesOnlyTheSixteenBetaColorsAndNormalizesUppercase() {
        String input = "&0&1&2&3&4&5&6&7&8&9&A&B&C&D&E&F &l &r &z &";
        assertEquals("§0§1§2§3§4§5§6§7§8§9"
                + "§a§b§c§d§e§f &l &r &z &", Messages.translateColorCodes(input));
    }

    @Test
    public void dynamicTextDoesNotActivateColorOrFormatCodes() {
        assertEquals("§bA&c%s&1%prefix%", Messages.defaults().text(
                "captcha.long-code", "code", "A&c%s&1%prefix%"));
    }

    @Test
    public void defaultMarkerLeadsChatWithoutChangingMapLabelsOrRawCodes() {
        Messages messages = Messages.defaults();
        assertEquals("§9» ", messages.text("marker"));
        assertEquals("§9» §7ChatGuard: ", messages.text("prefix"));
        assertEquals("» ChatGuard: Captcha verification passed.", messages.plain("captcha.passed"));
        assertEquals("» Message cancelled due to bad words.", messages.plain("filter.chat"));
        assertEquals("TYPE IN CHAT", messages.text("captcha.map-header"));
        assertEquals("Case-sensitive", messages.text("captcha.map-footer"));
        assertEquals("§b%code%", messages.text("captcha.long-code"));
    }

    @Test
    public void markerCanBeChangedOrHiddenIndependentlyOfThePluginName() {
        Messages custom = new Messages(Collections.singletonMap("marker", "&b>> "));
        assertEquals(">> ChatGuard: Configurations reloaded.", custom.plain("command.reloaded"));
        assertEquals(">> Please use fewer capital letters.", custom.plain("caps.warning"));
        Messages hidden = new Messages(Collections.singletonMap("marker", ""));
        assertEquals("ChatGuard: Configurations reloaded.", hidden.plain("command.reloaded"));
        assertEquals("Please use fewer capital letters.", hidden.plain("caps.warning"));
        assertThrows(IllegalArgumentException.class, () -> new Messages(Collections.singletonMap("marker", "%prefix%")));
        assertThrows(IllegalArgumentException.class, () -> new Messages(Collections.singletonMap("prefix", "%prefix%")));
    }

    @Test
    public void quotedPrefixOwnsAllSpacingAndDefaultTemplatesFollowIt() throws Exception {
        Path config = temp.getRoot().toPath();
        Messages original = Settings.load(config).messages;
        assertEquals("§9» §7ChatGuard: §7Captcha verification passed.", original.text("captcha.passed"));
        for (String prefix : Arrays.asList("[ChatGuard] ", "[CG]  ", "", ">>")) {
            Files.write(config.resolve("messages.yml"), Arrays.asList("prefix: \"" + prefix + "\"",
                    "captcha:", "  passed: \"&a%prefix%&cMessage\""));
            Messages custom = Settings.load(config).messages;
            assertEquals("§a" + prefix + "§cMessage", custom.text("captcha.passed"));
            assertEquals(prefix + "§7Incorrect captcha code.", custom.text("captcha.incorrect"));
            assertEquals("TYPE IN CHAT", custom.plain("captcha.map-header"));
        }
    }

    @Test
    public void existingMessageFilesCanRetainRetiredCommandKeys() throws Exception {
        Path config = temp.getRoot().toPath();
        Files.write(config.resolve("messages.yml"), Arrays.asList("prefix: '[CG] '",
                "captcha:", "  none: 'Legacy'", "  players-only: 'Legacy'", "  usage: 'Legacy'",
                "help:", "  captcha: 'Legacy'"));
        Messages custom = Settings.load(config).messages;
        assertEquals("[CG] §7Captcha verification passed.", custom.text("captcha.passed"));
        assertThrows(IllegalArgumentException.class, () -> custom.text("help.captcha"));
    }

    @Test
    public void incorrectKeysAndUnusableCodePromptsFailBeforeReload() {
        for (String key : Arrays.asList("captcha.unknown", "captcha.text", "captcha.long-code")) {
            assertThrows(IllegalArgumentException.class, () -> new Messages(Collections.singletonMap(key, "Wrong")));
        }
        assertThrows(IllegalArgumentException.class, () ->
                new Messages(Collections.singletonMap("filter.chat", "%misspelled%")));
    }
}
