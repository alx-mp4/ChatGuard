package io.github.alx.chatguard.moderation;

import io.github.alx.chatguard.captcha.CaptchaService;
import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.filter.TextRules;
import io.github.alx.chatguard.logging.Incident;
import io.github.alx.chatguard.logging.IncidentLog;
import io.github.alx.chatguard.player.Permissions;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerPreLoginEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/** One instance per configuration. Only the server thread mutates sessions and player data. */
public final class Moderation {
    private final NameFilter names;
    private final Map<String, PlayerSession> sessions = new HashMap<>();
    // A reconnect may change capitalization. Keep the hot path for online players keyed by exact name.
    private final Map<String, PlayerSession> disconnected = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Settings settings;
    private final PlayerData data;
    private final PenaltyEnforcer penalties;
    private final IncidentLog log;
    private final CaptchaService captcha;
    private final int maxChatMillis;
    private final int maxCommandMillis;

    public Moderation(Settings settings, PlayerData data, MuteService mutes, IncidentLog log, CaptchaService captcha) {
        this.settings = settings;
        this.names = new NameFilter(settings, log);
        this.data = data;
        this.penalties = new PenaltyEnforcer(settings, data, mutes);
        this.log = log;
        this.captcha = captcha;
        this.maxChatMillis = maximumCooldown(false);
        this.maxCommandMillis = maximumCooldown(true);
    }

    private int maximumCooldown(boolean command) {
        int max = 0;
        for (int tier = 0; tier <= Settings.MAX_STRIKE; tier++) {
            max = Math.max(max, settings.cooldown(command, tier));
        }
        return max;
    }

    public PlayerData data() {
        return data;
    }

    public void preLogin(PlayerPreLoginEvent event) {
        names.preLogin(event);
    }

    public void login(PlayerLoginEvent event) {
        names.login(event);
    }

    public void join(Player player) {
        if (!names.rejectAtJoin(player)) {
            resume(player);
        }
    }

    public void resume(Player player) {
        data.register(player.getName());
        captcha.remind(player);
    }

    public void quit(String player) {
        PlayerSession session = sessions.remove(player);
        if (session != null) {
            session.clearMessageHistory();
            if (session.hasCooldown(System.nanoTime(), maxChatMillis, maxCommandMillis)) {
                disconnected.put(player, session);
            }
        }
    }

    /** Called once per second on the server thread. No live players need to be scanned. */
    public void expireCooldowns() {
        if (!disconnected.isEmpty()) {
            long now = System.nanoTime();
            disconnected.values().removeIf(session -> !session.hasCooldown(now, maxChatMillis, maxCommandMillis));
        }
    }

    public void chat(PlayerChatEvent event) {
        if (event.isCancelled()) {
            // Essentials may cancel first. Still show the remaining mute time.
            penalties.blocksChat(event.getPlayer());
            return;
        }
        Player player = event.getPlayer();
        boolean bypass = Permissions.bypasses(player);
        if (captcha.handleAnswer(event, bypass)) {
            return;
        }
        if (penalties.blocksChat(player)) {
            event.setCancelled(true);
            return;
        }
        if (bypass) {
            return;
        }
        PlayerSession session = maxChatMillis > 0 || settings.captcha.enabled ? session(player.getName()) : null;
        if (maxChatMillis > 0 && applyCooldown(event, session)) {
            return;
        }
        String message = event.getMessage();
        if (settings.chatFilter && filterContent(event, player, Incident.Type.CHAT, message)) {
            return;
        }
        if (settings.caps.blocks(message)) {
            event.setCancelled(true);
            if (settings.caps.warnPlayer) {
                settings.messages.send(player, "caps.warning");
            }
            return;
        }
        if (captcha.shouldChallenge(session, message)) {
            event.setCancelled(true);
            captcha.challenge(player, message, PlayerAddress.connected(player));
        }
    }

    public void command(PlayerCommandPreprocessEvent event) {
        if (maxCommandMillis == 0 || event.isCancelled()) {
            return;
        }
        Player player = event.getPlayer();
        if (Permissions.bypasses(player) || settings.allowsCommand(event.getMessage())) {
            return;
        }
        applyCooldown(event, session(player.getName()));
    }

    public void sign(SignChangeEvent event) {
        if (event.isCancelled() || !settings.signFilter || Permissions.bypasses(event.getPlayer())) {
            return;
        }
        filterContent(event, event.getPlayer(), Incident.Type.SIGN, String.join(" ", event.getLines()));
    }

    private boolean filterContent(Cancellable event, Player player, Incident.Type type, String content) {
        TextRules.Match match = settings.filter.find(content);
        if (match == null) {
            return false;
        }
        event.setCancelled(true);
        Incident.Penalty penalty = penalties.enforce(player, type);
        log.record(Incident.penalized(type, player.getName(), PlayerAddress.connected(player), content, match, penalty));
        return true;
    }

    private PlayerSession session(String name) {
        PlayerSession active = sessions.get(name);
        if (active == null) {
            active = disconnected.remove(name);
            if (active == null) {
                active = new PlayerSession();
            }
            sessions.put(name, active);
        }
        return active;
    }

    // On CB1060 a command preprocess event is a chat event with its own cooldown clock.
    private boolean applyCooldown(PlayerChatEvent event, PlayerSession session) {
        Player player = event.getPlayer();
        boolean command = event instanceof PlayerCommandPreprocessEvent;
        int delay = settings.cooldown(command, data.strike(player.getName()));
        if (delay == 0) {
            return false;
        }
        long remaining = session.remainingMillis(command, delay, System.nanoTime());
        if (remaining == 0) {
            return false;
        }
        event.setCancelled(true);
        if (settings.warnSpam) {
            long hundredths = (remaining + 9) / 10;
            long fraction = hundredths % 100;
            String time = hundredths / 100 + (fraction < 10 ? ".0" : ".") + fraction;
            settings.messages.send(player, command ? "spam.command" : "spam.chat", "time", time);
        }
        return true;
    }
}
