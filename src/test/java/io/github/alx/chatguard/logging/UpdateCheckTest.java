package io.github.alx.chatguard.logging;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Logger;

import static org.junit.Assert.*;

public class UpdateCheckTest {
    private static final String RELEASE = "{\"tag_name\":\"v7.10.0\",\"html_url\":\"https://example.invalid\"}";
    private final Logger logger = Logger.getAnonymousLogger();
    private final List<String> messages = new ArrayList<>();

    public UpdateCheckTest() {
        logger.setFilter(record -> {
            messages.add(record.getMessage());
            return false;
        });
    }

    @Test
    public void onlyAnnouncesNewerStableVersionsAtTheFixedProjectUrl() {
        Stub response = new Stub(200, RELEASE);
        check(response);
        assertEquals(Collections.singletonList(
                "[ChatGuard] v7.10.0 available at https://github.com/alx-mp4/ChatGuard/releases"), messages);
        assertEquals("ChatGuard/7.9.9", response.getRequestProperty("User-Agent"));
        assertEquals(3000, response.getConnectTimeout());
        assertEquals(5000, response.getReadTimeout());
        assertFalse(response.getInstanceFollowRedirects());
    }

    @Test
    public void validatesEveryVersionComponentBeforeComparing() {
        assertTrue(UpdateCheck.newer("V8.0.0", "7.9.9"));
        assertTrue(UpdateCheck.newer("7.0.10", "7.0.9"));
        for (String invalid : Arrays.asList(null, "", "8.0", "8.00.0", "8.0.0.", "8.0.-1", "8.0.+1",
                "8.0.0-rc1", "8.0.0\n", "8.0.bad", "8.0.2147483648", "8.999999999999.0", "8.0.0\r\nsecret")) {
            assertFalse(UpdateCheck.newer(invalid, "7.0.0"));
            assertFalse(UpdateCheck.newer("9.0.0", invalid));
        }
    }

    @Test
    public void httpErrorsAndRedirectsNeverReadTheBodyOrLogAnything() {
        for (int status : new int[] {-1, 204, 301, 302, 307, 401, 403, 404, 429, 500, 503}) {
            Stub response = new Stub(status, RELEASE);
            check(response);
            assertFalse(response.opened);
            assertFalse(response.getInstanceFollowRedirects());
        }
        assertTrue(messages.isEmpty());
    }

    @Test
    public void offlineTimeoutAndWorkerRejectionAreSilent() {
        UpdateCheck.schedule(task -> { throw new RejectedExecutionException(); }, "7.0.0", logger);
        UpdateCheck.run("7.0.0", logger, () -> { throw new UnknownHostException("private"); });
        UpdateCheck.run("7.0.0\r\nsecret", logger, () -> { throw new AssertionError("Invalid user agent"); });
        check(new Stub(200, "") {
            @Override public InputStream getInputStream() throws IOException {
                throw new SocketTimeoutException("private");
            }
        });
        assertTrue(messages.isEmpty());
    }

    @Test
    public void missingMalformedAndUnpublishedTagsStaySilent() {
        for (String body : Arrays.asList("", "<html>", "null", "[]", "{}", "{\"tag_name\":\"v9.0.0\"",
                "{\"tag_name\":42}", "{\"tag_name\":\"8.0.bad\"}", "{\"tag_name\":\"7.9.9\"}",
                "{\"tag_name\":\"8.0.0\\nsecret\"}", "{\"tag_name\":\"8.0.0\",\"prerelease\":true}",
                "{\"tag_name\":\"8.0.0\",\"draft\":true}", "{\"tag_name\":\"8.0.0\",\"draft\":\"false\"}")) {
            check(new Stub(200, body));
        }
        assertTrue(messages.isEmpty());
    }

    @Test
    public void enforcesSizeLimitEvenWithoutAContentLength() {
        Stub declared = new Stub(200, RELEASE);
        declared.length = Long.MAX_VALUE;
        check(declared);
        assertFalse(declared.opened);
        Stub truncated = new Stub(200, RELEASE);
        truncated.length = RELEASE.length() + 1;
        check(truncated);
        char[] spaces = new char[64 * 1024];
        Arrays.fill(spaces, ' ');
        check(new Stub(200, RELEASE + new String(spaces)));
        assertTrue(messages.isEmpty());
    }

    private void check(Stub connection) {
        UpdateCheck.run("7.9.9", logger, () -> connection);
        assertTrue(connection.disconnected);
    }

    private static class Stub extends HttpURLConnection {
        private final String body;
        private long length = -1;
        private boolean opened;
        private boolean disconnected;

        Stub(int status, String body) {
            super(null);
            responseCode = status;
            this.body = body;
        }

        @Override public int getResponseCode() { return responseCode; }
        @Override public long getContentLengthLong() { return length; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { }
        @Override public void disconnect() { disconnected = true; }

        @Override
        public InputStream getInputStream() throws IOException {
            opened = true;
            return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }
    }
}
