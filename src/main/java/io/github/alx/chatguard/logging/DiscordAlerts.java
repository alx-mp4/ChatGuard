package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.config.DiscordConfig;
import io.github.alx.chatguard.player.Messages;
import io.github.alx.chatguard.player.Permissions;
import org.bukkit.Server;
import org.bukkit.entity.Player;

import java.io.IOException;

/** One instance per successful reload. Network callbacks never touch Bukkit or a newer configuration. */
public final class DiscordAlerts {
    private final DiscordConfig config;
    private final Messages messages;
    private final DiscordWebhook webhook;
    private boolean reported;
    private boolean waitingForStaff;

    public DiscordAlerts(DiscordConfig config, String version, Messages messages) {
        this(config, version, messages, null);
    }

    public DiscordAlerts(DiscordConfig config, String version, Messages messages, DiscordAlerts previous) {
        this.config = config;
        this.messages = messages;
        this.webhook = new DiscordWebhook(config.settings(), version);
        // A console reload can happen before staff join. Keep just the notice, never the old webhook.
        waitingForStaff = previous != null && previous.waitingForStaff && !webhook.hasEnabledEvents();
    }

    public DiscordWebhook webhook() {
        return webhook;
    }

    /** Called on the server thread at load and during the once-per-second maintenance task. */
    public void check(Server server) {
        String reason = webhook.disabledReason();
        if (!reported && reason != null) {
            reported = true;
            waitingForStaff = true;
            server.getLogger().warning("[ChatGuard] Discord alerts disabled (" + reason + "). " + reset()
                    + " Fix webhook-url, enable the desired events and run /cg reload.");
        }
        // Startup usually has no online staff. Deliver one notice as soon as staff are present.
        if (waitingForStaff) {
            for (Player player : server.getOnlinePlayers()) {
                if (Permissions.isStaff(player)) {
                    messages.send(player, "discord.disabled");
                    waitingForStaff = false;
                }
            }
        }
    }

    private String reset() {
        try {
            return config.disableEmbeds() ? "Embed types set to false in discord.yml."
                    : "discord.yml changed since loading. The file was left untouched.";
        } catch (IOException | RuntimeException ignored) {
            // YAML and I/O exception messages may contain credentials.
            return "Could not save discord.yml. Alerts are disabled in memory.";
        }
    }
}
