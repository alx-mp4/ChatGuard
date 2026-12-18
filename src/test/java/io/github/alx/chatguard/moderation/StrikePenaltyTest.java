package io.github.alx.chatguard.moderation;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.YamlFile;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.logging.Incident;
import org.bukkit.entity.Player;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StrikePenaltyTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void filterResetsTheTimerForBothChatAndSignsEvenAtTheCap() throws Exception {
        Path config = temp.newFile("config.yml").toPath();
        Files.write(config, Arrays.asList("miscellaneous: {audio-cues: false}", "filter:",
                "  strike-decay: {enabled: true, interval: 7d}", "  warn-player: false",
                "  auto-mute: {enabled: false}"));
        Settings settings = new Settings(YamlFile.load(config));
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
                (proxy, method, args) -> {
                    if ("getName".equals(method.getName())) {
                        return "Alex";
                    }
                    throw new AssertionError(method.getName());
                });
        for (Incident.Type type : Arrays.asList(Incident.Type.CHAT, Incident.Type.SIGN)) {
            Path folder = temp.newFolder(type.name()).toPath();
            Path file = folder.resolve("strikes.yml");
            long now = System.currentTimeMillis();
            long yesterday = now - TimeUnit.DAYS.toMillis(1);
            Files.write(file, Collections.singletonList("Alex: {tier: 5, since: " + yesterday + "}"));
            PlayerData data = new PlayerData(folder, settings.strikeDecay);
            new PenaltyEnforcer(settings, data, null).enforce(player, type);
            data.flush();
            Map<?, ?> record = (Map<?, ?>) YamlFile.read(file).get("Alex");
            assertEquals(5, record.get("tier"));
            assertTrue((Long) record.get("since") >= now);
        }
    }
}
