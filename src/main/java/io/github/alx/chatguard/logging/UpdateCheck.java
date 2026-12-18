package io.github.alx.chatguard.logging;

import org.json.simple.JSONValue;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Optional, run once on the network worker after startup. */
public final class UpdateCheck {
    private static final String LATEST = "https://api.github.com/repos/alx-mp4/ChatGuard/releases/latest";
    private static final int MAX_BYTES = 64 * 1024;
    private static final int READ_TIMEOUT = 5000;
    private static final String NUMBER = "(0|[1-9][0-9]{0,9})";
    private static final Pattern VERSION = Pattern.compile(NUMBER + "\\." + NUMBER + "\\." + NUMBER);

    private UpdateCheck() {
    }

    public static void schedule(Executor network, String version, Logger logger) {
        try {
            network.execute(() -> run(version, logger));
        } catch (RejectedExecutionException ignored) {
            // An optional check can be skipped if the network worker is busy or shutting down.
        }
    }

    public static void run(String version, Logger logger) {
        run(version, logger, () -> (HttpURLConnection) new URL(LATEST).openConnection());
    }

    interface ConnectionFactory {
        HttpURLConnection open() throws IOException;
    }

    static void run(String version, Logger logger, ConnectionFactory connections) {
        if (Thread.currentThread().isInterrupted() || parse(version) == null) {
            return;
        }
        try {
            HttpURLConnection connection = connections.open();
            try {
                connection.setConnectTimeout(3000);
                connection.setReadTimeout(READ_TIMEOUT);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("User-Agent", "ChatGuard/" + version);
                if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    return;
                }
                String tag = releaseTag(connection);
                if (!Thread.currentThread().isInterrupted() && newer(tag, version)) {
                    logger.info("[ChatGuard] " + tag + " available at https://github.com/alx-mp4/ChatGuard/releases");
                }
            } finally {
                connection.disconnect();
            }
        } catch (IOException | RuntimeException ignored) {
            // Offline servers and invalid responses must not disrupt startup or leak response text.
        }
    }

    private static String releaseTag(HttpURLConnection connection) throws IOException {
        long length = connection.getContentLengthLong();
        if (length > MAX_BYTES) {
            return null;
        }
        byte[] bytes = new byte[MAX_BYTES + 1];
        int size = 0;
        long start = System.nanoTime();
        try (InputStream input = connection.getInputStream()) {
            int count;
            while ((count = input.read(bytes, size, bytes.length - size)) != -1) {
                size += count;
                if (size > MAX_BYTES || count == 0 || Thread.currentThread().isInterrupted()
                        || System.nanoTime() - start > TimeUnit.MILLISECONDS.toNanos(READ_TIMEOUT)) {
                    return null;
                }
            }
        }
        if (length >= 0 && length != size) {
            return null;
        }
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size)).toString();
        Object parsed = JSONValue.parse(text);
        if (!(parsed instanceof Map)) {
            return null;
        }
        Map<?, ?> release = (Map<?, ?>) parsed;
        if ((release.containsKey("draft") && !Boolean.FALSE.equals(release.get("draft")))
                || (release.containsKey("prerelease") && !Boolean.FALSE.equals(release.get("prerelease")))) {
            return null;
        }
        Object tag = release.get("tag_name");
        return tag instanceof String ? (String) tag : null;
    }

    private static int[] parse(String version) {
        if (version == null) {
            return null;
        }
        Matcher match = VERSION.matcher(version);
        if (!match.matches()) {
            return null;
        }
        try {
            return new int[] {Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                    Integer.parseInt(match.group(3))};
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    static boolean newer(String tag, String current) {
        if (tag == null) {
            return false;
        }
        int[] remote = parse(tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag);
        int[] local = parse(current);
        if (remote == null || local == null) {
            return false;
        }
        for (int i = 0; i < remote.length; i++) {
            if (remote[i] != local[i]) {
                return remote[i] > local[i];
            }
        }
        return false;
    }
}
