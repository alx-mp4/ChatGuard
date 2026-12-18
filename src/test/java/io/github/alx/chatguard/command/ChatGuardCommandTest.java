package io.github.alx.chatguard.command;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.YamlFile;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.logging.IncidentHistory;
import io.github.alx.chatguard.player.Messages;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.TextWrapper;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.yaml.snakeyaml.Yaml;

import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChatGuardCommandTest {
    private static final String MARKER = "§9» ";
    private static final String PREFIX = MARKER + "§7ChatGuard: ";

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();
    private final List<String> messages = new ArrayList<>();
    private final Player player = sender(Player.class);
    private final CommandSender console = sender(CommandSender.class);
    private ChatGuardCommand command;
    private PlayerData data;
    private boolean staff;
    private boolean reloadSucceeds = true;
    private int reloadCount;

    @Before
    public void setUp() throws Exception {
        Path root = temp.getRoot().toPath();
        Map<?, ?> metadata = YamlFile.read(root.resolve("plugin.yml"));
        // CB1060 requires a live Bukkit singleton to register permissions. The proxy supplies them here.
        metadata.remove("permissions");
        PluginDescriptionFile description = new PluginDescriptionFile(new StringReader(new Yaml().dump(metadata)));
        data = new PlayerData(root.resolve("data"));
        data.register("Alice");
        command = new ChatGuardCommand(description, () -> {
            reloadCount++;
            return reloadSucceeds;
        }, Logger.getAnonymousLogger(), new IncidentHistory(root.resolve("data/history.yml")));
        command.bind(Settings.load(root.resolve("config")), data);
    }

    private <T extends CommandSender> T sender(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isOp": return false;
                        case "getName": return "Alice";
                        case "hasPermission": return staff && "chatguard.staff".equals(args[0]);
                        case "sendMessage": messages.add((String) args[0]); return null;
                        default: throw new AssertionError(method.getName());
                    }
                }));
    }

    private String run(CommandSender sender, String... args) {
        messages.clear();
        assertTrue(command.onCommand(sender, null, "cg", args));
        assertFalse(messages.isEmpty());
        return String.join("\n", messages);
    }

    @Test
    public void helpColorsCommandNamesAndHidesStaffCommands() {
        String help = run(player);
        assertTrue(help.contains(MARKER + "§7ChatGuard §9commands:"));
        assertTrue(help.contains(MARKER + "§7/cg §9- §fDisplays this content."));
        assertTrue(help.contains(MARKER + "§7/cg about §9- §fAbout ChatGuard."));
        assertFalse(help.contains("captcha"));
        assertFalse(help.contains("/cg reload"));
        assertFalse(help.contains("/cg strike"));
        staff = true;
        String expanded = run(player);
        assertFalse(expanded.contains("captcha"));
        assertTrue(expanded.contains(MARKER + "§7ChatGuard §9staff commands:"));
        assertTrue(expanded.contains(MARKER + "§7/cg reload §9- §fReload ChatGuard config."));
        assertTrue(expanded.contains(MARKER + "§7/cg strike "));
        for (String line : messages) {
            if (line.contains("/cg")) {
                assertTrue(line, line.startsWith(MARKER + "§7/cg"));
                assertTrue(line, line.contains(" §9- §f"));
            }
            assertEquals(1, TextWrapper.wrapText(line).length);
        }
    }

    @Test
    public void historyWrapsAtWordsBeforeCraftBukkitSplitsTheLastWord() {
        Messages.defaults().send(player, "history.entry", "id", "ac64b0ddfc384f35", "time", "2026-12-17 23:13:45",
                "type", "Name Filter", "summary", "Name rejected");
        assertEquals(2, messages.size());
        assertTrue(messages.get(1), messages.get(1).startsWith("§7"));
        assertTrue(String.join(" ", messages).replace("§7", "").endsWith("Name rejected"));
        for (String line : messages) {
            assertEquals(1, TextWrapper.wrapText(line).length);
        }
    }

    @Test
    public void unbrokenColoredWordsKeepEveryCharacterAcrossLines() {
        String code = String.join("", java.util.Collections.nCopies(32, "ABCDEF"));
        Messages.defaults().send(player, "captcha.long-code", "code", code);
        StringBuilder result = new StringBuilder();
        for (String line : messages) {
            assertTrue(line.startsWith("§b"));
            assertEquals(1, TextWrapper.wrapText(line).length);
            result.append(line.substring(2));
        }
        assertEquals(code, result.toString());
    }

    @Test
    public void aboutColorsLabelsAndValues() {
        String about = run(player, "about");
        assertTrue(about.contains(MARKER + "§7ChatGuard §9v7.0.0"));
        assertTrue(about, about.replace("\n§f", " ").contains(
                MARKER + "§7Description: §fThe Nº1 chat moderation plugin for Beta 1.7.3 Minecraft."));
        assertTrue(run(console, "about").contains("The №1 chat moderation plugin for Beta 1.7.3 Minecraft."));
        assertTrue(about.contains(MARKER + "§7Contributor(s): §fmoderator_man"));
    }

    @Test
    public void staffStrikeFeedbackDistinguishesNamesTiersAndErrors() {
        staff = true;
        assertEquals(PREFIX + "§fAlice §7is on strike §b0§7.",
                run(player, "strike", "Alice"));
        String changed = run(player, "strike", "Alice", "3");
        assertEquals(PREFIX + "§fAlice §7strike set from §b0 §7to §b3§7.", changed);
        assertEquals(PREFIX + "§7Player §fNobody §7not found.", run(player, "strike", "Nobody"));
        assertTrue(run(player, "strike", "Alice", "6").startsWith(PREFIX + "§7Invalid range."));
        assertTrue(run(player, "strike", "Alice", "abc").startsWith(PREFIX + "§7Invalid input."));
        assertEquals(3, data.strike("Alice"));
    }

    @Test
    public void unauthorizedCommandsShowDenialAndDoNotChangeState() {
        String denied = PREFIX + "§7You don't have permission to do that.";
        assertEquals(denied, run(player, "reload"));
        assertEquals(denied, run(player, "strike", "Alice", "3"));
        assertEquals(0, reloadCount);
        assertEquals(0, data.strike("Alice"));
    }

    @Test
    public void reloadKeepsThePrefixAndExplainsFailureInSecondaryText() {
        staff = true;
        assertEquals(PREFIX + "§7Configurations reloaded.", run(player, "reload"));
        reloadSucceeds = false;
        assertTrue(run(player, "reload").startsWith(PREFIX + "§7Reload failed. Previous settings"));
        for (String line : messages) {
            assertEquals(1, TextWrapper.wrapText(line).length);
        }
        assertEquals(2, reloadCount);
    }

    @Test
    public void consoleGetsPlainTextIncludingStaffActions() {
        String help = run(console);
        assertTrue(help.contains("/cg reload"));
        String output = String.join("\n", help, run(console, "about"), run(console, "strike", "Alice"),
                run(console, "strike", "Alice", "2"), run(console, "strike", "Nobody"), run(console, "reload"));
        assertTrue(output.contains("» ChatGuard: Configurations reloaded."));
        assertFalse(output.contains("§"));
        assertFalse(output.matches("(?is).*&[0-9a-f].*"));
    }
}
