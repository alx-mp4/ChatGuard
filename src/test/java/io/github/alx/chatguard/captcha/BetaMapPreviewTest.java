package io.github.alx.chatguard.captcha;

import net.minecraft.server.InventoryPlayer;
import net.minecraft.server.ItemStack;
import org.bukkit.Material;
import org.bukkit.craftbukkit.inventory.CraftInventoryPlayer;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BetaMapPreviewTest {
    private final InventoryPlayer handle = new InventoryPlayer(null);
    private final CraftInventoryPlayer inventory = new CraftInventoryPlayer(handle);

    @Test
    public void outOfRangeSelectionNeverUsesAFreeBackpackSlot() {
        handle.itemInHandIndex = 9;
        assertEquals(0, BetaMapPreview.freeHotbarSlot(inventory));
        for (int i = 0; i < 9; i++) {
            handle.items[i] = new ItemStack(Material.STONE.getId(), 1, 0);
        }
        assertEquals(-1, BetaMapPreview.freeHotbarSlot(inventory));
    }

    @Test
    public void preferSelectedSlotThenFirstAvailableHotbarSlot() {
        handle.itemInHandIndex = 8;
        assertEquals(8, BetaMapPreview.freeHotbarSlot(inventory));
        handle.items[8] = new ItemStack(Material.STONE.getId(), 1, 0);
        handle.items[0] = new ItemStack(Material.DIRT.getId(), 1, 0);
        assertEquals(1, BetaMapPreview.freeHotbarSlot(inventory));
    }
}
