package io.github.alx.chatguard.player;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class Permissions {
    private Permissions() {
    }

    public static boolean bypasses(Player player) {
        return player.isOp() || player.hasPermission("chatguard.bypass");
    }

    public static boolean canManage(CommandSender sender) {
        return isStaff(sender) || sender.hasPermission("chatguard.config");
    }

    public static boolean isStaff(CommandSender sender) {
        return !(sender instanceof Player) || sender.isOp() || sender.hasPermission("chatguard.staff");
    }

    public static boolean receivesAlerts(Player player) {
        return isStaff(player) || player.hasPermission("chatguard.captcha");
    }
}
