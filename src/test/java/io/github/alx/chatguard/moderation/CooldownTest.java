package io.github.alx.chatguard.moderation;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.data.PlayerData;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.lang.reflect.Proxy;

import static io.github.alx.chatguard.RulesTest.yaml;
import static org.junit.Assert.*;

public class CooldownTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void disabledChannelsStillValidateConfiguredDelays() {
        String config = "spam-prevention:\n  enabled: {chat: false}\n  cooldown-ms: {chat: [10, 0, 0, 0, 0, 0]}";
        assertEquals(0, new Settings(yaml(config)).cooldown(false, 0));
        assertThrows(IllegalArgumentException.class, () -> new Settings(yaml(config.replace("10", "-1"))));
        assertThrows(IllegalArgumentException.class, () -> new Settings(yaml(config.replace("10", "bad"))));
    }

    @Test
    public void cooldownSurvivesReconnectingWithDifferentCapitalization() throws Exception {
        Settings settings = new Settings(yaml("spam-prevention:\n  warn-player: false\n"
                + "  cooldown-ms: {command: [60000, 0, 0, 0, 0, 0]}"));
        Moderation moderation = new Moderation(settings, new PlayerData(temp.getRoot().toPath()), null, null, null);
        assertFalse(blocked(moderation, "Alex"));
        moderation.quit("Alex");
        assertFalse(blocked(moderation, "Sam"));
        assertTrue(blocked(moderation, "ALEX"));
        moderation.quit("ALEX");
        assertTrue(blocked(moderation, "alex"));
    }

    private static boolean blocked(Moderation moderation, String name) {
        ClassLoader loader = Player.class.getClassLoader();
        Server server = (Server) Proxy.newProxyInstance(loader, new Class<?>[] {Server.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getOnlinePlayers": return new Player[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "toString": return "Server";
                default: throw new AssertionError(method.getName());
            }
        });
        Player player = (Player) Proxy.newProxyInstance(loader, new Class<?>[] {Player.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getName": return name;
                case "getServer": return server;
                case "isOp":
                case "hasPermission": return false;
                default: throw new AssertionError(method.getName());
            }
        });
        PlayerCommandPreprocessEvent event = new PlayerCommandPreprocessEvent(player, "/spawn");
        moderation.command(event);
        return event.isCancelled();
    }
}
