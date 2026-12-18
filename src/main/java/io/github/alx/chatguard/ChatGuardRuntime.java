package io.github.alx.chatguard;

import io.github.alx.chatguard.captcha.CaptchaMaps;
import io.github.alx.chatguard.captcha.CaptchaService;
import io.github.alx.chatguard.command.ChatGuardCommand;
import io.github.alx.chatguard.config.DiscordConfig;
import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.logging.DiscordAlerts;
import io.github.alx.chatguard.logging.IncidentHistory;
import io.github.alx.chatguard.logging.IncidentLog;
import io.github.alx.chatguard.logging.UpdateCheck;
import io.github.alx.chatguard.moderation.Moderation;
import io.github.alx.chatguard.moderation.MuteService;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginDescriptionFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.logging.Logger;

/** Keeps long-lived workers and preview delivery separate from replaceable moderation settings. */
final class ChatGuardRuntime implements AutoCloseable {
    private final Server server;
    private final Path folder;
    private final String version;
    private final Logger logger;
    private final Workers workers;
    private final CaptchaMaps maps;
    private final IncidentHistory history;
    private DiscordAlerts alerts;
    final ChatGuardCommand command;
    // The pre-login event reads this reference from the verification thread.
    private volatile Moderation current;

    ChatGuardRuntime(Server server, Path folder, PluginDescriptionFile description) {
        this.server = server;
        this.folder = folder;
        this.version = description.getVersion();
        logger = server.getLogger();
        workers = new Workers(logger);
        maps = new CaptchaMaps(folder.resolve("maps"), workers.images, logger);
        history = new IncidentHistory(folder.resolve("data/history.yml"));
        command = new ChatGuardCommand(description, this::reload, logger, history);
    }

    Moderation moderation() {
        return current;
    }

    CaptchaMaps maps() {
        return maps;
    }

    PlayerData players() {
        return current.data();
    }

    boolean reload() {
        if (alerts != null) {
            // Handle a rejection received just before /cg reload, before reading the switches again.
            alerts.check(server);
        }
        Moderation next;
        Settings settings;
        DiscordAlerts nextAlerts;
        try {
            Path config = folder.resolve("config");
            settings = Settings.load(config);
            nextAlerts = new DiscordAlerts(DiscordConfig.load(config.resolve("discord.yml")), version,
                    settings.messages, alerts);
            if (current != null && !players().flushForReload()) {
                logger.warning("[ChatGuard] Saving player data. Retry /cg reload shortly.");
                return false;
            }
            PlayerData data = new PlayerData(folder.resolve("data"), settings.strikeDecay);
            IncidentLog log = new IncidentLog(logger, folder.resolve("log.txt"), settings, nextAlerts.webhook(),
                    workers.logs, workers.network, history);
            MuteService mutes = MuteService.detect(server.getPluginManager(), logger, settings.messages);
            CaptchaService captcha = new CaptchaService(settings, data, maps, log);
            next = new Moderation(settings, data, mutes, log, captcha);
            history.configure(settings);
        } catch (IOException | IllegalArgumentException e) {
            logger.severe("[ChatGuard] Load failed. " + e.getMessage());
            return false;
        }
        if (current == null && settings.checkUpdates) {
            UpdateCheck.schedule(workers.network, version, logger);
        }
        maps.clear();
        current = next;
        alerts = nextAlerts;
        command.bind(settings, next.data());
        alerts.check(server);
        for (Player player : server.getOnlinePlayers()) {
            next.resume(player);
        }
        return true;
    }

    void saveChanges() {
        alerts.check(server);
        current.expireCooldowns();
        history.saveChanges(workers.storage, logger);
        try {
            players().saveChanges(workers.storage);
        } catch (IOException e) {
            logger.severe("[ChatGuard] Save failed, retrying. " + e.getMessage());
        }
    }

    @Override
    public void close() {
        PlayerData data = current == null ? null : players();
        current = null;
        try {
            if (data != null) {
                // Hand off the final edits after all previously queued writes.
                workers.storage.execute(() -> {
                    try {
                        data.flush();
                    } catch (IOException e) {
                        logger.severe("[ChatGuard] Save failed during shutdown. " + e.getMessage());
                    }
                    try {
                        history.flush();
                    } catch (IOException e) {
                        logger.severe("[ChatGuard] Could not save history.yml during shutdown.");
                    }
                });
            }
            maps.clear();
        } finally {
            workers.close();
            if (alerts != null) {
                alerts.check(server);
            }
        }
    }
}
