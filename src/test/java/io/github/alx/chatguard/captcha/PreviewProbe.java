package io.github.alx.chatguard.captcha;

import net.minecraft.server.Packet;
import net.minecraft.server.Packet103SetSlot;
import net.minecraft.server.Packet131;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.Assert.*;

/** Exercises the real Beta packet encoder with an in-memory recipient and clock. */
public final class PreviewProbe extends BetaMapPreview {
    public boolean containerOpen;
    public int slot = -1;
    public short id = -1;
    public int slotUpdates;
    public int columns;
    public int seconds;
    private final Set<Byte> colors = new HashSet<>();
    private int markers;
    private Player recipient;

    public CaptchaMaps create(Path path, ExecutorService worker, Logger logger, Player player) {
        recipient = player;
        return new CaptchaMaps(path, worker, logger, this, () -> TimeUnit.SECONDS.toNanos(seconds));
    }

    @Override
    boolean inPlayerWindow(Player player) {
        assertSame(recipient, player);
        return !containerOpen;
    }

    @Override
    void send(Player player, Packet packet) {
        assertSame(recipient, player);
        assertFalse("cache must be ready before the hotbar item arrives", packet.k);
        if (packet instanceof Packet103SetSlot) {
            Packet103SetSlot update = (Packet103SetSlot) packet;
            assertEquals(0, update.a);
            assertTrue(update.b >= 36 && update.b < 45);
            assertEquals(Material.MAP.getId(), update.c.id);
            assertEquals(id, update.c.getData());
            assertEquals(128, columns);
            assertTrue(colors.size() > 2);
            slot = update.b - 36;
            slotUpdates++;
            return;
        }
        Packet131 data = (Packet131) packet;
        assertEquals(Material.MAP.getId(), data.a);
        if (data.c[0] == 1) {
            assertEquals(1, data.c.length);
            if (markers == 0) {
                id = data.b;
                colors.clear();
                columns = 0;
            }
            markers++;
        } else {
            assertEquals(id + 1, markers);
            assertEquals(131, data.c.length);
            assertEquals(0, data.c[0]);
            assertEquals(columns % 128, data.c[1]);
            assertEquals(0, data.c[2]);
            for (int i = 3; i < data.c.length; i++) {
                if (columns >= 128) {
                    assertEquals(0, data.c[i]);
                } else {
                    colors.add(data.c[i]);
                }
            }
            columns++;
            if (columns == 256) {
                markers = 0;
            }
        }
        assertEquals(id, data.b);
    }

    public void resync() {
        slot = -1;
    }
}
