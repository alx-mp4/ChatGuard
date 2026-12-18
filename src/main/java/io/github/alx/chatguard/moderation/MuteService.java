package io.github.alx.chatguard.moderation;

import io.github.alx.chatguard.player.Messages;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.util.logging.Logger;

public interface MuteService {
    boolean blocksChat(Player player);

    boolean mute(Player player, MuteDuration duration);

    static MuteService detect(PluginManager manager, Logger logger, Messages messages) {
        Plugin essentials = manager.getPlugin("Essentials");
        if (essentials != null && essentials.isEnabled()) {
            try {
                return new EssentialsMutes(essentials, logger, messages);
            } catch (LinkageError | ClassCastException incompatible) {
                logger.warning("[ChatGuard] Incompatible Essentials version. Automatic muting disabled.");
            }
        }
        return new MuteService() {
            @Override
            public boolean blocksChat(Player player) {
                return false;
            }

            @Override
            public boolean mute(Player player, MuteDuration duration) {
                return false;
            }
        };
    }
}
