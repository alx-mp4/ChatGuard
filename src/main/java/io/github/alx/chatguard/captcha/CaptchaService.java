package io.github.alx.chatguard.captcha;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.logging.Incident;
import io.github.alx.chatguard.logging.IncidentLog;
import io.github.alx.chatguard.moderation.PlayerSession;
import io.github.alx.chatguard.player.AudioCue;
import io.github.alx.chatguard.player.Permissions;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChatEvent;

import java.security.SecureRandom;

public final class CaptchaService {
    private final SecureRandom random = new SecureRandom();
    private final Settings settings;
    private final PlayerData data;
    private final CaptchaMaps maps;
    private final IncidentLog log;

    public CaptchaService(Settings settings, PlayerData data, CaptchaMaps maps, IncidentLog log) {
        this.settings = settings;
        this.data = data;
        this.maps = maps;
        this.log = log;
    }

    public void remind(Player player) {
        if (!settings.captcha.enabled) {
            return;
        }
        String code = data.challenge(player.getName());
        if (code != null && !Permissions.bypasses(player)) {
            settings.messages.send(player, "captcha.active");
            maps.present(player, code, settings.captcha, settings.messages);
        }
    }

    /** Keep previously issued answers private across configuration and permission changes. */
    public boolean handleAnswer(PlayerChatEvent event, boolean bypass) {
        Player player = event.getPlayer();
        String code = data.challenge(player.getName());
        if (code == null) {
            return false;
        }
        boolean correct = code.equals(event.getMessage());
        if (!correct && (bypass || !settings.captcha.enabled)) {
            return false;
        }
        event.setCancelled(true);
        event.setMessage("");
        if (correct) {
            String name = player.getName();
            data.setChallenge(name, null);
            maps.release(name);
            settings.messages.send(player, "captcha.passed");
            if (settings.captcha.logConsole) {
                player.getServer().getLogger().info("[ChatGuard] Player " + name + " passed captcha verification.");
            }
        } else {
            settings.messages.send(player, "captcha.incorrect");
            maps.remind(player, code, settings.messages);
        }
        if (settings.audio) {
            AudioCue.play(player, correct);
        }
        return true;
    }

    public boolean shouldChallenge(PlayerSession session, String message) {
        return settings.captcha.enabled
                && session.repeated(settings.captcha.rules.normalize(message), settings.captcha.threshold);
    }

    public void challenge(Player player, String message, String address) {
        String name = player.getName();
        String code = generateCode();
        data.setChallenge(name, code);
        settings.messages.send(player, "captcha.triggered");
        maps.present(player, code, settings.captcha, settings.messages);
        if (settings.audio) {
            AudioCue.play(player, false);
        }
        log.record(Incident.captcha(name, address, message, settings.captcha.threshold, code));
        for (Player staff : player.getServer().getOnlinePlayers()) {
            if (Permissions.receivesAlerts(staff)) {
                settings.messages.send(staff, "captcha.alert", "player", name);
            }
        }
    }

    private String generateCode() {
        String alphabet = settings.captcha.characters;
        char[] result = new char[settings.captcha.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = alphabet.charAt(random.nextInt(alphabet.length()));
        }
        return new String(result);
    }
}
