package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.RulesTest;
import org.json.simple.JSONValue;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import static org.junit.Assert.*;

public class WebhookDeliveryTest {
    private static final byte[] PAYLOAD = {12, 34, 56};
    private final List<Long> waits = new ArrayList<>();

    private void send(String config, Stub... responses) throws IOException {
        Queue<Stub> queue = new ArrayDeque<>(Arrays.asList(responses));
        new WebhookDelivery(RulesTest.yaml(config), "7.0.0").send(PAYLOAD, queue::remove, millis -> {
            assertTrue(responses[responses.length - queue.size() - 1].disconnected);
            waits.add(millis);
        });
    }

    @Test
    public void rateLimitHonorsFractionalSecondsAndRetriesTheSamePayload() throws Exception {
        Stub first = new Stub(429, "1.2345");
        Stub second = new Stub(503, null);
        Stub last = new Stub(204, null);
        send("{}", first, second, last);
        assertEquals(Arrays.asList(1235L, 500L), waits);
        for (Stub connection : Arrays.asList(first, second, last)) {
            assertTrue(connection.disconnected);
            assertEquals(3000, connection.getConnectTimeout());
            assertEquals(5000, connection.getReadTimeout());
            assertFalse(connection.getInstanceFollowRedirects());
            assertEquals("POST", connection.getRequestMethod());
            assertEquals("ChatGuard/7.0.0", connection.getRequestProperty("User-Agent"));
            assertArrayEquals(PAYLOAD, connection.bytes.toByteArray());
        }
    }

    @Test
    public void recognizesDiscordResetHeaderAndHttpDates() throws Exception {
        Stub limited = new Stub(429, null);
        limited.resetAfter = "0.025";
        send("{}", limited, new Stub(503, "Wed, 21 Oct 2015 07:28:00 GMT"), new Stub(200, null));
        assertEquals(Arrays.asList(25L, 0L), waits);
    }

    @Test
    public void retriesEndAtConfiguredCountAndBackoffCap() {
        IOException error = assertThrows(IOException.class, () -> send("retry: {max-delay-ms: 350}",
                new Stub(500, null), new Stub(502, null), new Stub(504, null)));
        assertEquals(Arrays.asList(250L, 350L), waits);
        assertEquals("HTTP 504", DiscordWebhook.failureReason(error));
    }

    @Test
    public void unsafeDelaysAndPermanentErrorsStopWithoutRedirectsOrRetries() {
        for (Stub response : Arrays.asList(new Stub(429, "5.0001"), new Stub(503, "private"),
                new Stub(429, "99999999999999999999999"), new Stub(429, "-1"), new Stub(401, null),
                new Stub(307, null), new Stub(501, null))) {
            IOException error = assertThrows(IOException.class, () -> send("{}", response));
            assertEquals("HTTP " + response.status, DiscordWebhook.failureReason(error));
            assertTrue(response.disconnected);
        }
        assertTrue(waits.isEmpty());
    }

    @Test
    public void validatesRetrySettingsAndSupportsOptingOut() {
        assertThrows(IllegalArgumentException.class, () -> send("retry: {max-retries: 6}"));
        assertThrows(IllegalArgumentException.class, () -> send("retry: {max-delay-ms: 30001}"));
        assertThrows(IOException.class, () -> send("retry: {max-retries: 0}", new Stub(429, "1")));
        assertTrue(waits.isEmpty());
    }

    @Test
    public void ambiguousIoFailureAfterPostCannotDuplicateOrLeakSecrets() {
        Stub response = new Stub(-1, null);
        IOException error = assertThrows(SocketTimeoutException.class, () -> send("{}", response));
        assertArrayEquals(PAYLOAD, response.bytes.toByteArray());
        assertEquals("SocketTimeoutException", DiscordWebhook.failureReason(error));
        assertTrue(response.disconnected);
        assertTrue(waits.isEmpty());
    }

    @Test
    public void shutdownInterruptsBackoffAndPreservesInterruptFlag() {
        WebhookDelivery delivery = new WebhookDelivery(RulesTest.yaml("{}"), "7.0.0");
        boolean interrupted;
        try {
            assertThrows(InterruptedIOException.class, () -> delivery.send(PAYLOAD,
                    () -> new Stub(429, "0.5"), delay -> { throw new InterruptedException(); }));
        } finally {
            interrupted = Thread.interrupted();
        }
        assertTrue(interrupted);
    }

    @Test
    public void historyIdOnlyChangesTheCorrespondingFooterText() {
        DiscordWebhook webhook = new DiscordWebhook(RulesTest.yaml(
                "webhook-url: https://example.invalid/test\nembed-log: {type: {chat: true}}"), "7.0.0");
        Incident incident = Incident.filter(Incident.Type.CHAT, "Alice", null, "hello", null, null);
        Map<?, ?> identified = footer(webhook.payload(incident.withId("ABC123")));
        Map<?, ?> plain = footer(webhook.payload(incident));
        String text = (String) plain.get("text");
        assertTrue(text.startsWith("ChatGuard v7.0.0 • "));
        assertTrue(text.endsWith(" UTC"));
        assertEquals(text.replace("v7.0.0", "v7.0.0 ・ #ABC123"), identified.get("text"));
        assertEquals(plain.get("icon_url"), identified.get("icon_url"));
    }

    private static Map<?, ?> footer(String payload) {
        Map<?, ?> message = (Map<?, ?>) JSONValue.parse(payload);
        Map<?, ?> embed = (Map<?, ?>) ((List<?>) message.get("embeds")).get(0);
        return (Map<?, ?>) embed.get("footer");
    }

    static final class Stub extends HttpURLConnection {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final int status;
        private final String delay;
        private String resetAfter;
        private boolean disconnected;

        Stub(int status, String delay) {
            super(null);
            this.status = status;
            this.delay = delay;
        }

        @Override public OutputStream getOutputStream() { return bytes; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { }
        @Override public void disconnect() { disconnected = true; }

        @Override
        public String getHeaderField(String name) {
            if ("Retry-After".equals(name)) {
                return delay;
            }
            return "X-RateLimit-Reset-After".equals(name) ? resetAfter : null;
        }

        @Override
        public int getResponseCode() throws IOException {
            if (status == -1) {
                throw new SocketTimeoutException("webhook URL with credentials");
            }
            return status;
        }
    }
}
