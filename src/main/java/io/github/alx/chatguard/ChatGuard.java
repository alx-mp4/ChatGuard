package io.github.alx.chatguard;

import io.github.alx.chatguard.listener.DeathEvents;
import io.github.alx.chatguard.listener.PlayerEvents;
import io.github.alx.chatguard.listener.SignEvents;
import org.bukkit.event.Event.Priority;
import org.bukkit.event.Event.Type;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;

public final class ChatGuard extends JavaPlugin {
    private ChatGuardRuntime runtime;

    @Override
    public void onEnable() {
        PluginManager manager = getServer().getPluginManager();
        runtime = new ChatGuardRuntime(getServer(), getDataFolder().toPath(), getDescription());
        if (!runtime.reload()) {
            manager.disablePlugin(this);
            return;
        }

        PlayerEvents players = new PlayerEvents(runtime::moderation, runtime.maps());
        for (Type type : new Type[] {Type.PLAYER_PRELOGIN, Type.PLAYER_LOGIN, Type.PLAYER_JOIN, Type.PLAYER_CHAT,
                Type.PLAYER_COMMAND_PREPROCESS, Type.PLAYER_QUIT, Type.PLAYER_RESPAWN}) {
            manager.registerEvent(type, players, Priority.Lowest, this);
        }
        manager.registerEvent(Type.SIGN_CHANGE, new SignEvents(runtime::moderation), Priority.Lowest, this);
        manager.registerEvent(Type.ENTITY_DEATH, new DeathEvents(runtime.maps()), Priority.Normal, this);
        manager.registerEvent(Type.MAP_INITIALIZE, runtime.maps(), Priority.Monitor, this);
        getCommand("chatguard").setExecutor(runtime.command);

        BukkitScheduler scheduler = getServer().getScheduler();
        scheduler.scheduleSyncRepeatingTask(this, runtime.maps()::tick, 1L, 2L);
        scheduler.scheduleSyncRepeatingTask(this, runtime::saveChanges, 20L, 20L);
        getServer().getLogger().info("[ChatGuard] v" + getDescription().getVersion() + " enabled.");
    }

    @Override
    public void onDisable() {
        getServer().getScheduler().cancelTasks(this);
        if (runtime != null) {
            runtime.close();
            runtime = null;
        }
        getServer().getLogger().info("[ChatGuard] Disabled.");
    }
}
