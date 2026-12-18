package io.github.alx.chatguard.captcha;

import io.github.alx.chatguard.config.CaptchaSettings;
import io.github.alx.chatguard.player.Messages;
import org.bukkit.entity.Player;
import org.bukkit.event.server.MapInitializeEvent;
import org.bukkit.event.server.ServerListener;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/** Server-thread preview lifecycle. Ending a preview never resolves the underlying challenge. */
public final class CaptchaMaps extends ServerListener {
    private static final int DELIVERIES_PER_TICK = 2;
    private static final long REFRESH_INTERVAL = TimeUnit.SECONDS.toNanos(1);
    private final CaptchaImages images;
    private final Logger logger;
    private final BetaMapPreview preview;
    private final LongSupplier clock;
    private final Map<String, Ticket> active = new HashMap<>();
    private final Deque<Ticket> pending = new ArrayDeque<>();

    /** The worker must execute tasks serially in submission order, including during clear(). */
    public CaptchaMaps(Path folder, ExecutorService worker, Logger logger) {
        this(folder, worker, logger, new BetaMapPreview(), System::nanoTime);
    }

    CaptchaMaps(Path folder, ExecutorService worker, Logger logger, BetaMapPreview preview, LongSupplier clock) {
        this.images = new CaptchaImages(folder, worker, logger);
        this.logger = logger;
        this.preview = preview;
        this.clock = clock;
    }

    public void present(Player player, String code, CaptchaSettings settings, Messages messages) {
        String name = player.getName();
        Ticket ticket = active.get(name);
        if (settings.map && ticket != null && ticket.player == player && ticket.code.equals(code)) {
            remind(player, code, messages);
            return;
        }
        release(name);
        if (settings.map && freeSlot(player) >= 0) {
            Future<byte[]> pixels = images.prepare(name, code, settings.appearance, messages);
            if (pixels != null) {
                long deadline = clock.getAsLong() + TimeUnit.SECONDS.toNanos(settings.mapPreviewSeconds);
                Ticket request = new Ticket(player, code, pixels, messages, deadline);
                active.put(name, request);
                pending.addLast(request);
                messages.send(player, "captcha.preparing");
                return;
            }
        }
        showText(player, code, messages);
    }

    // A wrong answer must not start another render or extend the preview timeout.
    void remind(Player player, String code, Messages messages) {
        Ticket ticket = active.get(player.getName());
        if (ticket == null || ticket.player != player || !ticket.code.equals(code)) {
            showText(player, code, messages);
        } else {
            messages.send(player, ticket.visible() ? "captcha.map" : "captcha.preparing-again");
        }
    }

    public void tick() {
        if (active.isEmpty()) {
            return;
        }
        long now = clock.getAsLong();
        Iterator<Ticket> tickets = active.values().iterator();
        while (tickets.hasNext()) {
            Ticket ticket = tickets.next();
            if (now - ticket.deadline >= 0 || !maintain(ticket, now)) {
                tickets.remove();
                pending.remove(ticket);
                fallback(ticket);
            }
        }
        for (int i = 0; i < DELIVERIES_PER_TICK; i++) {
            // The serial worker completes requests in FIFO order.
            Ticket ticket = pending.peekFirst();
            if (ticket == null || !ticket.pixels.isDone()) {
                return;
            }
            pending.removeFirst();
            if (!deliver(ticket, now)) {
                active.remove(ticket.name);
                fallback(ticket);
            }
        }
    }

    private boolean maintain(Ticket ticket, long now) {
        if (!ticket.visible()) {
            return true;
        }
        try {
            if (!preview.available(ticket.player, ticket.slot)) {
                return false;
            }
            // Inventory resyncs (e.g. clicking a client-only item) can erase the preview.
            if (now - ticket.refreshAt >= 0) {
                preview.showSlot(ticket.player, ticket.id, ticket.slot);
                ticket.refreshAt = now + REFRESH_INTERVAL;
            }
            return true;
        } catch (RuntimeException | LinkageError error) {
            warn(error);
            return false;
        }
    }

    private int freeSlot(Player player) {
        try {
            return preview.freeSlot(player);
        } catch (RuntimeException | LinkageError error) {
            warn(error);
            return -1;
        }
    }

    private boolean deliver(Ticket ticket, long now) {
        try {
            byte[] pixels = ticket.pixels.get();
            ticket.slot = preview.freeSlot(ticket.player);
            if (ticket.slot < 0) {
                return false;
            }
            ticket.id = preview.unusedId(ticket.player);
            if (ticket.id < 0) {
                return false;
            }
            preview.show(ticket.player, ticket.id, ticket.slot, pixels);
            ticket.refreshAt = now + REFRESH_INTERVAL;
            ticket.messages.send(ticket.player, "captcha.map");
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | RuntimeException | LinkageError error) {
            warn(error);
        }
        return false;
    }

    // A world map created while the preview is open always takes precedence.
    @Override
    public void onMapInitialize(MapInitializeEvent event) {
        short id = event.getMap().getId();
        Iterator<Ticket> tickets = active.values().iterator();
        while (tickets.hasNext()) {
            Ticket ticket = tickets.next();
            if (ticket.visible() && ticket.id == id) {
                tickets.remove();
                fallback(ticket);
            }
        }
    }

    public void release(String name) {
        Ticket ticket = active.remove(name);
        if (ticket != null) {
            pending.remove(ticket);
            reclaim(ticket);
        }
    }

    public void clear() {
        pending.clear();
        for (Ticket ticket : active.values()) {
            reclaim(ticket);
        }
        active.clear();
    }

    private void fallback(Ticket ticket) {
        reclaim(ticket);
        showText(ticket.player, ticket.code, ticket.messages);
    }

    private void reclaim(Ticket ticket) {
        images.discard(ticket.name, ticket.pixels);
        if (ticket.visible()) {
            try {
                preview.hide(ticket.player, ticket.id);
            } catch (RuntimeException | LinkageError error) {
                logger.warning("[ChatGuard] Could not reset CAPTCHA preview. " + error);
            }
        }
    }

    private void warn(Throwable error) {
        logger.warning("[ChatGuard] Could not deliver map, using private chat. " + error);
    }

    private static void showText(Player player, String code, Messages messages) {
        // A legacy saved answer can be 100 characters. Packet3Chat accepts only 119 per line.
        if (code.length() > 64) {
            messages.send(player, "captcha.long-text");
            messages.send(player, "captcha.long-code", "code", code);
            return;
        }
        messages.send(player, "captcha.text", "code", code);
    }

    private static final class Ticket {
        private final Player player;
        private final String name;
        private final String code;
        private final Future<byte[]> pixels;
        private final Messages messages;
        private final long deadline;
        private short id = -1;
        private int slot;
        private long refreshAt;

        private Ticket(Player player, String code, Future<byte[]> pixels, Messages messages, long deadline) {
            this.player = player;
            this.name = player.getName();
            this.code = code;
            this.pixels = pixels;
            this.messages = messages;
            this.deadline = deadline;
        }

        private boolean visible() {
            return id >= 0;
        }
    }
}
