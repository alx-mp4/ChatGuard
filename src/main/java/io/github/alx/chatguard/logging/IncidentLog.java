package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.config.Settings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Logger;

public final class IncidentLog {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private final Logger logger;
    private final Path file;
    private final Settings settings;
    private final DiscordWebhook webhook;
    private final ExecutorService disk;
    private final ExecutorService network;
    private final IncidentHistory history;

    public IncidentLog(Logger logger, Path file, Settings settings, DiscordWebhook webhook,
                       ExecutorService disk, ExecutorService network, IncidentHistory history) {
        this.logger = logger;
        this.file = file;
        this.settings = settings;
        this.webhook = webhook;
        this.disk = disk;
        this.network = network;
        this.history = history;
    }

    public void record(Incident incident) {
        Incident event = settings.historyEnabled ? history.record(incident, settings) : incident;
        boolean captcha = event.type == Incident.Type.CAPTCHA;
        if (captcha ? settings.captcha.logConsole : settings.logConsole) {
            logger.info("[ChatGuard] " + reference(event) + "[" + event.type + "] " + event.name + " "
                    + (captcha ? "triggered verification" : "blocked for " + event.content));
        }
        if (settings.logFile && (event.type == Incident.Type.CHAT || event.type == Incident.Type.SIGN)) {
            try {
                disk.execute(() -> append(event));
            } catch (RejectedExecutionException full) {
                logger.warning("[ChatGuard] Log queue full, skipped file entry.");
            }
        }
        if (webhook.enabled(event.type)) {
            try {
                network.execute(() -> {
                    try {
                        webhook.send(event);
                    } catch (IOException | RuntimeException e) {
                        logger.warning("[ChatGuard] Discord request failed (" + DiscordWebhook.failureReason(e) + ")");
                    }
                });
            } catch (RejectedExecutionException full) {
                logger.warning("[ChatGuard] Discord queue full, skipped notification.");
            }
        }
    }

    private static String reference(Incident event) {
        return event.id == null ? "" : "[#" + event.id + "] ";
    }

    private void append(Incident event) {
        String time = DATE.format(Instant.ofEpochSecond(event.time));
        String address = event.address == null ? "N/A" : event.address;
        String line = "[" + time + "] " + reference(event) + "[" + event.type + "] [" + address + "] <"
                + event.name + "> " + event.content;
        try {
            Files.write(file, Collections.singletonList(line), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            logger.warning("[ChatGuard] Could not append to log.txt. " + e.getMessage());
        }
    }
}
