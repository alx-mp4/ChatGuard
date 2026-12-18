package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.config.YamlFile;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.HttpURLConnection;
import java.time.DateTimeException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

/** Runs on the Discord worker. Each retry opens a new connection after releasing the previous one. */
final class WebhookDelivery {
    private static final Pattern SECONDS = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");
    private final int maxRetries;
    private final int maxDelayMillis;
    private final String userAgent;

    WebhookDelivery(YamlFile config, String version) {
        config.requireSection("retry");
        maxRetries = config.number("retry.max-retries", 2, 0, 5);
        maxDelayMillis = config.number("retry.max-delay-ms", 5000, 250, 30000);
        userAgent = "ChatGuard/" + version;
    }

    interface ConnectionFactory {
        HttpURLConnection open() throws IOException;
    }

    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    void send(byte[] payload, ConnectionFactory connections, Sleeper sleeper) throws IOException {
        for (int attempt = 0; ; attempt++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException();
            }
            // A transport failure can mean the POST succeeded but its response was lost.
            // Only an explicit retryable HTTP status allows another attempt.
            HttpURLConnection connection = connections.open();
            long delay;
            try {
                int status = post(connection, payload);
                if (status >= 200 && status < 300) {
                    return;
                }
                if (attempt >= maxRetries || !retryable(status)) {
                    throw new HttpFailure(status);
                }
                delay = retryDelay(connection, status, attempt);
            } finally {
                connection.disconnect();
            }
            try {
                sleeper.sleep(delay);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
        }
    }

    private int post(HttpURLConnection connection, byte[] payload) throws IOException {
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(5000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(payload.length);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(payload);
        }
        return connection.getResponseCode();
    }

    private static boolean retryable(int status) {
        return status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    private long retryDelay(HttpURLConnection connection, int status, int attempt) throws HttpFailure {
        String header = connection.getHeaderField("Retry-After");
        if (header == null && status == 429) {
            header = connection.getHeaderField("X-RateLimit-Reset-After");
        }
        if (header == null) {
            return Math.min(maxDelayMillis, 250L << attempt);
        }
        // Never shorten a server's requested delay. Drop the notification if the wait is unsafe.
        String value = header.trim();
        if (value.length() > 64) {
            throw new HttpFailure(status);
        }
        long millis;
        try {
            if (SECONDS.matcher(value).matches()) {
                millis = new BigDecimal(value).movePointRight(3).setScale(0, RoundingMode.CEILING).longValueExact();
            } else {
                long until = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli();
                millis = Math.max(0, until - System.currentTimeMillis());
            }
        } catch (DateTimeException | ArithmeticException ignored) {
            // Never include untrusted header values in logs.
            throw new HttpFailure(status);
        }
        if (millis > maxDelayMillis) {
            throw new HttpFailure(status);
        }
        return millis;
    }

    static final class HttpFailure extends IOException {
        private static final long serialVersionUID = 1L;
        private final int status;

        private HttpFailure(int status) {
            super(status == -1 ? "Invalid HTTP response" : "HTTP " + status);
            this.status = status;
        }

        boolean invalidWebhook() {
            // A bad payload (400), rate limit or outage says nothing about the webhook's validity.
            return status == 401 || status == 403 || status == 404 || status == 410;
        }
    }
}
