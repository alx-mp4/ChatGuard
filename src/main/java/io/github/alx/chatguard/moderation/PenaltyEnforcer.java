package io.github.alx.chatguard.moderation;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.logging.Incident;
import io.github.alx.chatguard.player.AudioCue;
import org.bukkit.entity.Player;

/** Applies the current tier's penalty, then reports the resulting tier for the incident log. */
final class PenaltyEnforcer {
    private final Settings settings;
    private final PlayerData data;
    private final MuteService mutes;

    PenaltyEnforcer(Settings settings, PlayerData data, MuteService mutes) {
        this.settings = settings;
        this.data = data;
        this.mutes = mutes;
    }

    boolean blocksChat(Player player) {
        return mutes.blocksChat(player);
    }

    Incident.Penalty enforce(Player player, Incident.Type type) {
        String name = player.getName();
        int tier = data.strike(name);
        int next = Math.min(tier + 1, Settings.MAX_STRIKE);
        // A violation at the maximum tier still starts a fresh clean interval.
        data.setStrike(name, next);
        String mute = null;
        if (type == Incident.Type.CHAT && settings.autoMute) {
            MuteDuration duration = settings.muteDuration(tier);
            if (mutes.mute(player, duration)) {
                mute = duration.toString();
                player.getServer().broadcastMessage(settings.messages.text(
                        "filter.broadcast", "player", name, "duration", duration));
            }
        }
        if (settings.warnFilter) {
            settings.messages.send(player, type == Incident.Type.SIGN ? "filter.sign" : "filter.chat");
        }
        if (settings.audio) {
            AudioCue.play(player, false);
        }
        return new Incident.Penalty(tier, next, mute);
    }
}
