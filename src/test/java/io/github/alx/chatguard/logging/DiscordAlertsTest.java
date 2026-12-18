package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.config.DiscordConfig;
import io.github.alx.chatguard.config.YamlFile;
import io.github.alx.chatguard.player.Messages;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.Assert.*;

public class DiscordAlertsTest {
    private static final String ENABLED = "embed-log: {type: {chat: true, name: true, sign: true, captcha: true}}\n"
            + "retry: {max-retries: 0}\n";
    private static final String URL = "https://discord.com/api/webhooks/123456789/secret-token";
    private static final Incident EVENT = Incident.filter(Incident.Type.CHAT, "Alex", null, "hello", null, null);
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private final List<String> warnings = new ArrayList<>();
    private final List<String> recipients = new ArrayList<>();
    private Player[] online = {};
    private final Logger logger = new Logger("test", null) {
        @Override public void warning(String warning) {
            warnings.add(warning);
        }
    };
    private final Server server = (Server) Proxy.newProxyInstance(Server.class.getClassLoader(),
            new Class<?>[] {Server.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getOnlinePlayers": return online;
                    case "getLogger": return logger;
                    default: throw new AssertionError(method);
                }
            });

    private Player player(String role) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isOp": return "op".equals(role);
                        case "hasPermission": return role.equals(args[0]);
                        case "sendMessage":
                            assertEquals("Custom warning", args[0]);
                            recipients.add(role);
                            return null;
                        default: throw new AssertionError(method);
                    }
                });
    }

    private Path file() {
        return folder.getRoot().toPath().resolve("discord.yml");
    }

    private DiscordAlerts load(String config) throws IOException {
        Files.write(file(), config.getBytes(StandardCharsets.UTF_8));
        return reload(null);
    }

    private DiscordAlerts reload(DiscordAlerts previous) throws IOException {
        Messages messages = new Messages(Collections.singletonMap("discord",
                Collections.singletonMap("disabled", "Custom warning")));
        return new DiscordAlerts(DiscordConfig.load(file()), "7.0.0", messages, previous);
    }

    @Test
    public void pendingNoticeSurvivesConsoleReloadUntilStaffJoin() throws Exception {
        DiscordAlerts alerts = load(ENABLED);
        alerts.check(server);
        alerts = reload(alerts);
        alerts.check(server);
        assertTrue(recipients.isEmpty());
        online = new Player[] {player("chatguard.staff"), player("ordinary"), player("op")};
        alerts.check(server);
        reload(alerts).check(server);
        assertEquals(Arrays.asList("chatguard.staff", "op"), recipients);
        assertEquals(1, warnings.size());
    }

    @Test
    public void restoringAnEnabledWebhookCancelsThePendingNotice() throws Exception {
        DiscordAlerts alerts = load(ENABLED);
        alerts.check(server);
        Files.write(file(), (ENABLED + "webhook-url: " + URL).getBytes(StandardCharsets.UTF_8));
        alerts = reload(alerts);
        online = new Player[] {player("op")};
        alerts.check(server);
        assertTrue(alerts.webhook().enabled(EVENT.type));
        assertTrue(recipients.isEmpty());
        assertEquals(1, warnings.size());
    }

    @Test
    public void missingOrMalformedUrlsDisableAllEventsAndNotifyOnlyStaffOnce() throws Exception {
        online = new Player[] {player("chatguard.staff"), player("ordinary"), player("op"), player("chatguard.captcha")};
        for (String url : Arrays.asList("", "webhook-url: ''", "webhook-url: '   '", "webhook-url: false",
                "webhook-url: http://example.invalid/secret-token", "webhook-url: 'https://broken url/secret-token'",
                "webhook-url: https://discord.com/api/webhooks/123456789")) {
            warnings.clear();
            recipients.clear();
            DiscordAlerts alerts = load(ENABLED + url);
            alerts.webhook().send(EVENT, () -> { throw new AssertionError("Unexpected network access"); });
            alerts.check(server);
            alerts.check(server);
            assertEquals(1, warnings.size());
            assertFalse(warnings.get(0).contains("secret-token"));
            assertEquals(Arrays.asList("chatguard.staff", "op"), recipients);
            YamlFile saved = YamlFile.load(file());
            for (Incident.Type type : Incident.Type.values()) {
                assertFalse(alerts.webhook().enabled(type));
                assertFalse(saved.flag("embed-log.type." + type.key, true));
            }
            new DiscordAlerts(DiscordConfig.load(file()), "7.0.0", Messages.defaults()).check(server);
            assertEquals(1, warnings.size());
        }
    }

    @Test
    public void rejectedWebhookStopsQueuedSendsAndNotifiesStaffWhenAvailable() throws Exception {
        for (int status : new int[] {401, 403, 404, 410}) {
            warnings.clear();
            recipients.clear();
            online = new Player[] {player("ordinary")};
            DiscordAlerts alerts = load(ENABLED + "webhook-url: " + URL);
            DiscordWebhook webhook = alerts.webhook();
            alerts.check(server);
            assertTrue(warnings.isEmpty());
            assertTrue(webhook.enabled(EVENT.type));
            webhook.send(EVENT, () -> new WebhookDeliveryTest.Stub(status, null));
            webhook.send(EVENT, () -> { throw new AssertionError("Queued event attempted another send"); });
            assertTrue(warnings.isEmpty());
            alerts.check(server);
            assertEquals(1, warnings.size());
            assertTrue(warnings.get(0).contains("HTTP " + status));
            assertFalse(warnings.get(0).contains("secret-token"));
            assertTrue(recipients.isEmpty());
            online = new Player[] {player("chatguard.staff")};
            alerts.check(server);
            alerts.check(server);
            assertEquals(Collections.singletonList("chatguard.staff"), recipients);
            assertEquals(1, warnings.size());
            assertFalse(YamlFile.load(file()).flag("embed-log.type.chat", true));
        }
    }

    @Test
    public void transientDeliveryFailuresAndPayloadErrorsLeaveAlertsEnabled() throws Exception {
        DiscordAlerts alerts = load(ENABLED + "webhook-url: " + URL);
        for (int status : new int[] {400, 429, 500, 503, -1}) {
            assertThrows(IOException.class, () -> alerts.webhook().send(EVENT,
                    () -> new WebhookDeliveryTest.Stub(status, null)));
            alerts.check(server);
            assertTrue(alerts.webhook().enabled(EVENT.type));
        }
        alerts.webhook().send(EVENT, () -> new WebhookDeliveryTest.Stub(204, null));
        assertTrue(warnings.isEmpty());
        assertTrue(YamlFile.load(file()).flag("embed-log.type.chat", false));
    }

    @Test
    public void oldResponseDoesNotAlterEditedConfiguration() throws Exception {
        DiscordAlerts old = load(ENABLED + "webhook-url: " + URL);
        DiscordAlerts updated = load(ENABLED + "webhook-url: https://example.invalid/replacement");
        old.webhook().send(EVENT, () -> new WebhookDeliveryTest.Stub(404, null));
        old.check(server);
        assertTrue(warnings.get(0).contains("untouched"));
        assertTrue(updated.webhook().enabled(EVENT.type));
        assertTrue(YamlFile.load(file()).flag("embed-log.type.chat", false));
    }
}
