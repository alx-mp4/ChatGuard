package io.github.alx.chatguard.captcha;

import net.minecraft.server.EntityPlayer;
import net.minecraft.server.Packet;
import net.minecraft.server.Packet103SetSlot;
import net.minecraft.server.Packet131;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import static io.github.alx.chatguard.captcha.CaptchaImage.SIZE;

/** CB1060 has no inventory-click event. Only the recipient's client ever gets this item. */
class BetaMapPreview {
    private static final short MAP = (short) Material.MAP.getId();
    private static final int HOTBAR_START = 36; // Window 0 numbers the hotbar after the main inventory.
    private static final int HOTBAR_SIZE = 9;

    boolean inPlayerWindow(Player player) {
        EntityPlayer handle = ((CraftPlayer) player).getHandle();
        return handle.activeContainer == handle.defaultContainer;
    }

    void send(Player player, Packet packet) {
        ((CraftPlayer) player).getHandle().netServerHandler.sendPacket(packet);
    }

    int freeSlot(Player player) {
        return inPlayerWindow(player) ? freeHotbarSlot(player.getInventory()) : -1;
    }

    static int freeHotbarSlot(PlayerInventory inventory) {
        // CB1060 can report slot 9 as held, but the client only has slots 0 through 8.
        int held = inventory.getHeldItemSlot();
        if (held >= 0 && held < HOTBAR_SIZE && empty(inventory, held)) {
            return held;
        }
        // CraftInventory.firstEmpty() copies and wraps the entire inventory.
        for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
            if (slot != held && empty(inventory, slot)) {
                return slot;
            }
        }
        return -1;
    }

    boolean available(Player player, int slot) {
        return inPlayerWindow(player) && empty(player.getInventory(), slot);
    }

    private static boolean empty(PlayerInventory inventory, int slot) {
        // CraftInventory.getItem wraps empty slots as AIR on this build.
        ItemStack item = inventory.getItem(slot);
        return item == null || item.getType() == Material.AIR;
    }

    short unusedId(Player player) {
        Server server = player.getServer();
        ItemStack[] contents = player.getInventory().getContents();
        // Keep the number of cache warm-up packets bounded, even on a world with thousands of maps.
        // getMap only looks up existing data. createMap would permanently advance idcounts.dat.
        for (int id = 7; id <= 255; id = 2 * id + 1) {
            if (server.getMap((short) id) == null && !containsMap(contents, id)) {
                return (short) id;
            }
        }
        return -1;
    }

    private static boolean containsMap(ItemStack[] contents, int id) {
        for (ItemStack item : contents) {
            if (item != null && item.getType() == Material.MAP && item.getDurability() == id) {
                return true;
            }
        }
        return false;
    }

    void show(Player player, short id, int slot, byte[] pixels) {
        // Beta allocates cache misses sequentially from zero, ignoring the requested ID.
        // Empty marker updates populate that cache before any pixels or the held item arrive.
        byte[] emptyMarkers = {1};
        for (int i = 0; i <= id; i++) {
            mapData(player, id, emptyMarkers);
        }
        columns(player, id, pixels);
        showSlot(player, id, slot);
    }

    void showSlot(Player player, short id, int slot) {
        net.minecraft.server.ItemStack map = new net.minecraft.server.ItemStack(MAP, 1, id);
        send(player, new Packet103SetSlot(0, HOTBAR_START + slot, map));
    }

    @SuppressWarnings("deprecation")
    void hide(Player player, short id) {
        // Resync the actual open window and cursor, including any item picked up in the meantime.
        player.updateInventory();
        // The client keeps map pixels across inventory changes. Clear them before a future map uses the ID.
        columns(player, id, null);
    }

    private void columns(Player player, short id, byte[] pixels) {
        for (int x = 0; x < SIZE; x++) {
            byte[] column = new byte[SIZE + 3]; // [pixel update, x, starting y, ...colors]
            column[1] = (byte) x;
            if (pixels != null) {
                for (int y = 0; y < SIZE; y++) {
                    column[3 + y] = pixels[y * SIZE + x];
                }
            }
            mapData(player, id, column);
        }
    }

    private void mapData(Player player, short id, byte[] data) {
        Packet131 packet = new Packet131(MAP, id, data);
        // Use the same FIFO as SetSlot. Otherwise the item can overtake its cache initialization.
        packet.k = false;
        send(player, packet);
    }
}
