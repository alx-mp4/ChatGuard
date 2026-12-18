package io.github.alx.chatguard;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Serial queues keep file edits ordered and isolate map generation from slow webhooks. */
final class Workers implements AutoCloseable {
    // Two player tables and one history snapshot can be pending before the final flush.
    final ExecutorService storage = queue("player data", 4);
    final ExecutorService logs = queue("logs", 512);
    final ExecutorService network = queue("network", 64);
    // CaptchaImages bounds admission until the pending PNG deletion finishes.
    final ExecutorService images = Executors.newSingleThreadExecutor(factory("images"));
    private final Logger logger;

    Workers(Logger logger) {
        this.logger = logger;
    }

    private static ExecutorService queue(String name, int capacity) {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(capacity),
                factory(name));
    }

    private static ThreadFactory factory(String name) {
        return job -> {
            Thread thread = new Thread(job, "ChatGuard " + name);
            thread.setDaemon(true);
            return thread;
        };
    }

    @Override
    public void close() {
        storage.shutdown();
        logs.shutdown();
        images.shutdown();
        network.shutdown();
        try {
            awaitWrites(storage, "Player data");
            awaitWrites(images, "CAPTCHA image");
            awaitWrites(logs, "Local log");
            if (!network.awaitTermination(1, TimeUnit.SECONDS)) {
                network.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            network.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void awaitWrites(ExecutorService worker, String name) throws InterruptedException {
        if (!worker.awaitTermination(5, TimeUnit.SECONDS)) {
            logger.warning("[ChatGuard] " + name + " writes are still finishing after 5 seconds.");
        }
    }
}
