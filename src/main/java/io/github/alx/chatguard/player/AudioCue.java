package io.github.alx.chatguard.player;

import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.entity.Player;

public final class AudioCue {
    private AudioCue() {
    }

    public static void play(Player player, boolean success) {
        Location location = player.getLocation();
        location.setY(location.getY() + player.getEyeHeight());
        player.playEffect(location, success ? Effect.CLICK1 : Effect.CLICK2, 0);
    }
}
