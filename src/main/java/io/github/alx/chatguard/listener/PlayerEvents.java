package io.github.alx.chatguard.listener;

import io.github.alx.chatguard.captcha.CaptchaMaps;
import io.github.alx.chatguard.moderation.Moderation;
import org.bukkit.event.player.PlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerListener;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerPreLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.function.Supplier;

public final class PlayerEvents extends PlayerListener {
    private final Supplier<Moderation> current;
    private final CaptchaMaps maps;

    public PlayerEvents(Supplier<Moderation> current, CaptchaMaps maps) {
        this.current = current;
        this.maps = maps;
    }

    @Override
    public void onPlayerPreLogin(PlayerPreLoginEvent event) {
        Moderation snapshot = current.get();
        if (snapshot != null) {
            snapshot.preLogin(event);
        }
    }

    @Override
    public void onPlayerLogin(PlayerLoginEvent event) {
        current.get().login(event);
    }

    @Override
    public void onPlayerJoin(PlayerJoinEvent event) {
        current.get().join(event.getPlayer());
    }

    @Override
    public void onPlayerChat(PlayerChatEvent event) {
        current.get().chat(event);
    }

    @Override
    public void onPlayerCommandPreprocess(PlayerCommandPreprocessEvent event) {
        current.get().command(event);
    }

    @Override
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        current.get().resume(event.getPlayer());
    }

    @Override
    public void onPlayerQuit(PlayerQuitEvent event) {
        String name = event.getPlayer().getName();
        current.get().quit(name);
        maps.release(name);
    }
}
