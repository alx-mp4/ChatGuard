package io.github.alx.chatguard.moderation;

import com.earth2me.essentials.Essentials;
import com.earth2me.essentials.User;
import io.github.alx.chatguard.player.Messages;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.ZonedDateTime;
import java.util.logging.Logger;

/** Kept separate so a server without Essentials never resolves its classes. */
final class EssentialsMutes implements MuteService {
    private final Essentials essentials;
    private final Logger logger;
    private final Messages messages;
    private boolean incompatible;
    private boolean warned;

    EssentialsMutes(Plugin plugin, Logger logger, Messages messages) {
        this.essentials = (Essentials) plugin;
        this.logger = logger;
        this.messages = messages;
    }

    @Override
    public boolean blocksChat(Player player) {
        if (incompatible || !essentials.isEnabled()) {
            return false;
        }
        boolean muted = false;
        try {
            User user = essentials.getUser(player);
            if (user == null || !user.isMuted()) {
                return false;
            }
            muted = true;
            long until = user.getMuteTimeout();
            long now = System.currentTimeMillis();
            if (until > 0 && until <= now) {
                // Essentials 2.5.8 compares expiry strictly before the provided millisecond.
                user.checkMuteTimeout(now + 1);
                return user.isMuted();
            }
            if (until > 0) {
                messages.send(player, "filter.expires", "time", MuteDuration.remaining(until - now));
            } else {
                messages.send(player, "filter.muted");
            }
            return true;
        } catch (LinkageError | RuntimeException e) {
            reportFailure(e);
            return muted;
        }
    }

    @Override
    public boolean mute(Player player, MuteDuration duration) {
        if (incompatible || !essentials.isEnabled()) {
            return false;
        }
        try {
            User user = essentials.getUser(player);
            if (user == null) {
                return false;
            }
            user.setMuteTimeout(duration.expiresAt(ZonedDateTime.now()));
            user.setMuted(true);
            return true;
        } catch (LinkageError | RuntimeException e) {
            reportFailure(e);
            return false;
        }
    }

    private void reportFailure(Throwable error) {
        if (error instanceof LinkageError) {
            incompatible = true;
            logger.warning("[ChatGuard] Incompatible Essentials API. Muting disabled until reload ("
                    + error.getClass().getSimpleName() + ")");
        } else if (!warned) {
            // An individual user's data can fail to load. Continue checking other players.
            warned = true;
            logger.warning("[ChatGuard] Essentials mute operation failed (" + error.getClass().getSimpleName()
                    + "). Further runtime warnings suppressed until reload.");
        }
    }
}
