package io.github.alx.chatguard.listener;

import io.github.alx.chatguard.captcha.CaptchaMaps;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityListener;

public final class DeathEvents extends EntityListener {
    private final CaptchaMaps maps;

    public DeathEvents(CaptchaMaps maps) {
        this.maps = maps;
    }

    @Override
    public void onEntityDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof Player) {
            maps.release(((Player) event.getEntity()).getName());
        }
    }
}
