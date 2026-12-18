package io.github.alx.chatguard.captcha;

import io.github.alx.chatguard.config.CaptchaAppearance;
import io.github.alx.chatguard.player.Messages;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Serial image work. The queue never captures a player, inventory, map view or world. */
final class CaptchaImages {
    private static final Pattern FILE_NAME = Pattern.compile("[a-zA-Z0-9_]+");
    private final Semaphore capacity = new Semaphore(64);
    private final Path folder;
    private final ExecutorService worker;
    private final Logger logger;

    CaptchaImages(Path folder, ExecutorService worker, Logger logger) {
        this.folder = folder;
        this.worker = worker;
        this.logger = logger;
    }

    /** A null result requests immediate private-chat delivery, including during overload. */
    Future<byte[]> prepare(String name, String code, CaptchaAppearance appearance, Messages messages) {
        if (code.isEmpty() || code.length() > 64 || !FILE_NAME.matcher(name).matches() || !capacity.tryAcquire()) {
            return null;
        }
        try {
            return worker.submit(() -> {
                CaptchaImage image = new CaptchaImage(code, ThreadLocalRandom.current(), appearance, messages);
                save(path(name), image);
                return image.pixels;
            });
        } catch (RejectedExecutionException stopped) {
            capacity.release();
            return null;
        }
    }

    private Path path(String name) {
        return folder.resolve("captcha-" + name + ".png");
    }

    private void save(Path path, CaptchaImage image) {
        try {
            Files.createDirectories(folder);
            try (OutputStream out = Files.newOutputStream(path)) {
                ImageIO.write(image.image, "png", out);
            }
        } catch (IOException e) {
            // A read-only folder must not prevent the in-memory map from being delivered.
            logger.warning("[ChatGuard] Could not save CAPTCHA image. " + e.getMessage());
        }
    }

    void discard(String name, Future<byte[]> image) {
        image.cancel(false);
        // Enqueue behind any running write and before a possible reconnect for this name.
        // Hold the permit until deletion completes so rapid reconnects cannot flood the queue.
        try {
            worker.execute(() -> delete(name));
        } catch (RejectedExecutionException stopped) {
            // Still end the preview if shutdown was out of order.
            capacity.release();
            logger.warning("[ChatGuard] Image worker stopped before cleanup of " + path(name));
        }
    }

    private void delete(String name) {
        try {
            Files.deleteIfExists(path(name));
        } catch (IOException e) {
            logger.warning("[ChatGuard] Could not remove CAPTCHA image. " + e.getMessage());
        } finally {
            capacity.release();
        }
    }
}
