package io.github.alx.chatguard.data;

import io.github.alx.chatguard.config.YamlFile;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PlayerDataTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();
    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0,
            TimeUnit.SECONDS, new LinkedBlockingQueue<>());

    @After
    public void stopWriter() throws InterruptedException {
        writer.shutdownNow();
        assertTrue(writer.awaitTermination(5, TimeUnit.SECONDS));
    }

    private void drainWriter() throws Exception {
        writer.submit(() -> {}).get(5, TimeUnit.SECONDS);
    }

    @Test
    public void missingDataFilesAreCreatedWithoutReplacingExistingRecords() throws IOException {
        Path folder = temp.getRoot().toPath().resolve("data");
        Path strikes = folder.resolve("strikes.yml");
        Path challenges = folder.resolve("captchas.yml");
        PlayerData fresh = new PlayerData(folder);
        assertTrue(Files.isRegularFile(strikes));
        assertTrue(Files.isRegularFile(challenges));
        assertFalse(fresh.known("Alex"));
        assertNull(fresh.challenge("Alex"));

        fresh.setStrike("Alex", 2);
        fresh.flush();
        Files.delete(challenges);
        PlayerData restored = new PlayerData(folder);
        assertEquals(2, restored.strike("Alex"));
        assertTrue(Files.isRegularFile(challenges));
        assertNull(restored.challenge("Alex"));
    }

    @Test
    public void caseVariantsFromLegacyCommandsAreBackedUpAndMergedOnce() throws Exception {
        Path folder = temp.getRoot().toPath();
        Path strikes = folder.resolve("strikes.yml");
        Files.write(strikes, Arrays.asList("Alice: 0", "alice: 3", "Bob: 2", "BOB: 0"));
        byte[] before = Files.readAllBytes(strikes);
        PlayerData data = new PlayerData(folder);
        assertEquals(3, data.strike("ALICE"));
        assertEquals("Alice", data.storedName("ALICE"));
        assertEquals("Bob", data.storedName("bob"));
        assertEquals(0, data.strike("Bob"));
        assertEquals(2, YamlFile.read(strikes).size());
        assertEquals(3, YamlFile.read(strikes).get("Alice"));
        assertEquals(3, new PlayerData(folder).strike("alice"));
        try (DirectoryStream<Path> backups = Files.newDirectoryStream(folder, "*.bak")) {
            Iterator<Path> entries = backups.iterator();
            assertArrayEquals(before, Files.readAllBytes(entries.next()));
            assertFalse(entries.hasNext());
        }
    }

    @Test
    public void storedNameSurvivesRegistrationTierChangesAndReload() throws Exception {
        Path folder = temp.getRoot().toPath();
        PlayerData data = new PlayerData(folder);
        assertNull(data.storedName("alice"));
        data.register("ALiCe");
        data.register("alice");
        assertEquals("ALiCe", data.storedName("ALICE"));
        data.setStrike("Alice", 2);
        assertEquals("ALiCe", data.storedName("alice"));
        data.flush();
        PlayerData loaded = new PlayerData(folder);
        assertEquals("ALiCe", loaded.storedName("Alice"));
        assertEquals(2, loaded.strike("ALICE"));
    }

    @Test
    public void conflictingCaptchasPreventAnyStrikeMigration() throws Exception {
        Path folder = temp.getRoot().toPath();
        Path strikes = folder.resolve("strikes.yml");
        Files.write(strikes, Arrays.asList("Alice: 0", "alice: 3"));
        Files.write(folder.resolve("captchas.yml"), Arrays.asList("Alice: 'ABC'", "alice: 'DEF'"));
        byte[] before = Files.readAllBytes(strikes);
        assertThrows(IOException.class, () -> new PlayerData(folder));
        assertArrayEquals(before, Files.readAllBytes(strikes));
    }

    @Test
    public void pendingBatchesAreIsolatedAndNewEditsCoalesce() throws Exception {
        Path folder = temp.getRoot().toPath();
        PlayerData data = new PlayerData(folder);
        data.setStrike("Alice", 1);
        data.setChallenge("Bob", "Answer");
        CountDownLatch gate = new CountDownLatch(1);
        writer.submit(() -> {
            gate.await();
            return null;
        });
        try {
            data.saveChanges(writer);
            for (int i = 0; i < 50; i++) {
                data.setStrike("ALICE", i % 6);
                data.setChallenge("bob", null);
                data.saveChanges(writer);
            }
            data.setStrike("alice", 5);
            assertEquals(2, writer.getQueue().size());
            assertFalse(data.flushForReload());
            assertEquals(5, data.strike("Alice"));
            assertEquals("Alice", data.storedName("ALICE"));
            assertNull(data.challenge("Bob"));
        } finally {
            gate.countDown();
        }
        drainWriter();
        PlayerData first = new PlayerData(folder);
        assertEquals(1, first.strike("ALICE"));
        assertEquals("Answer", first.challenge("bob"));

        assertTrue(data.flushForReload());
        PlayerData second = new PlayerData(folder);
        assertEquals(5, second.strike("Alice"));
        assertNull(second.challenge("Bob"));
        assertTrue(YamlFile.read(folder.resolve("strikes.yml")).containsKey("Alice"));
    }

    @Test
    public void failedBatchRetriesWithNewChangesAndRetainsUnchangedRows() throws Exception {
        Path folder = temp.newFolder("data").toPath();
        Path offline = folder.resolveSibling("offline");
        PlayerData data = new PlayerData(folder);
        data.setStrike("Existing", 2);
        data.flush();
        Files.move(folder, offline);
        data.setStrike("First", 3);
        data.saveChanges(writer);
        drainWriter();
        Files.move(offline, folder);
        data.setStrike("Next", 4);
        assertThrows(IOException.class, () -> data.saveChanges(writer));
        data.saveChanges(writer);
        drainWriter();
        PlayerData reloaded = new PlayerData(folder);
        assertEquals(2, reloaded.strike("Existing"));
        assertEquals(3, reloaded.strike("First"));
        assertEquals(4, reloaded.strike("Next"));
    }

    @Test
    public void rejectedSubmissionLeavesEditsForFinalFlush() throws Exception {
        Path folder = temp.getRoot().toPath();
        PlayerData data = new PlayerData(folder);
        data.setChallenge("Bob", "Pending");
        writer.shutdown();
        assertThrows(IOException.class, () -> data.saveChanges(writer));
        data.flush();
        assertEquals("Pending", new PlayerData(folder).challenge("Bob"));
    }
}
