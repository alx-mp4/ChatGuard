package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.YamlFile;
import io.github.alx.chatguard.filter.TextRules;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static io.github.alx.chatguard.RulesTest.yaml;
import static org.junit.Assert.*;

public class IncidentHistoryTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private Path file() {
        return temp.getRoot().toPath().resolve("history.yml");
    }

    private static Settings enabled(String options) {
        return new Settings(yaml("history:\n  enabled: true\n" + options));
    }

    private IncidentHistory load(Settings settings) throws IOException {
        IncidentHistory history = new IncidentHistory(file());
        history.configure(settings);
        return history;
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    @Test
    public void historyContentAndUpdateChecksDefaultOnAndRespectExplicitOptOut() throws Exception {
        for (Settings defaults : new Settings[] {new Settings(yaml("{}")),
                new Settings(new YamlFile(YamlFile.bundled("config.yml")))}) {
            assertTrue(defaults.checkUpdates);
            assertTrue(defaults.historyEnabled);
            assertTrue(defaults.historyContent);
        }
        Settings disabled = new Settings(yaml("miscellaneous: {check-updates: false}\n"
                + "history: {enabled: false, include-content: false}"));
        assertFalse(disabled.checkUpdates);
        assertFalse(disabled.historyEnabled);
        assertFalse(disabled.historyContent);
        IncidentHistory history = load(disabled);
        history.flush();
        assertFalse(Files.exists(file()));
    }

    @Test
    public void fileLogAndHistoryShareAnIdWithoutSavingChatWhenContentIsOff() throws Exception {
        Settings settings = new Settings(yaml("history: {enabled: true, include-content: false}\n"
                + "filter: {log: {console: false, local-file: true}}"));
        IncidentHistory history = load(settings);
        Path log = file().resolveSibling("log.txt");
        Logger logger = Logger.getAnonymousLogger();
        ExecutorService disk = Executors.newSingleThreadExecutor();
        try {
            IncidentLog incidents = new IncidentLog(logger, log, settings, new DiscordWebhook(yaml("{}"), "7.0.0"),
                    disk, disk, history);
            incidents.record(Incident.filter(Incident.Type.CHAT, "Alice", "192.0.2.1", "private chat", null, "S1"));
            history.saveChanges(disk, logger);
            disk.shutdown();
            assertTrue(disk.awaitTermination(5, TimeUnit.SECONDS));
        } finally {
            disk.shutdownNow();
        }
        IncidentHistory.Entry entry = load(settings).recent("ALICE").get(0);
        assertFalse(entry.id.isEmpty());
        assertTrue(read(log).contains("[#" + entry.id + "]"));
        assertEquals("", entry.content);
        assertFalse(read(file()).contains("private chat"));
        assertFalse(read(file()).contains("192.0.2.1"));
    }

    @Test
    public void defaultContentOmitsConnectionAndChallengeDetailsAndRuleDefinitions() throws Exception {
        Settings settings = new Settings(yaml("{}"));
        IncidentHistory history = load(settings);
        TextRules rules = TextRules.filter(yaml("filter: {rules: {blacklist: [['b[0-9]+d', 'private rule']]}}"));
        String chat = "Hello B12D";
        TextRules.Match match = rules.find(chat);
        assertNotNull(match);
        Incident original = Incident.filter(Incident.Type.SIGN, "Alice", "192.0.2.2", chat, match, "S1");
        Incident recorded = history.record(original, settings);
        assertNull(original.id);
        assertEquals(original.time, recorded.time);
        assertSame(match, recorded.match);
        history.record(Incident.captcha("Alice", "2001:db8::1", "hello again", 3, "SecretCode"), settings);
        history.record(Incident.filter(Incident.Type.NAME, "B12D", "192.0.2.3", "B12D", match, null), settings);
        history.flush();

        String saved = read(file());
        for (String secret : new String[]{"192.0.2.2", "192.0.2.3", "2001:db8::1", "SecretCode",
                match.rule, match.expression}) {
            assertFalse(secret, saved.contains(secret));
        }
        IncidentHistory restored = load(settings);
        List<IncidentHistory.Entry> entries = restored.recent("alice");
        assertEquals(2, entries.size());
        assertEquals("hello again", entries.get(0).content);
        assertEquals(recorded.id, entries.get(1).id);
        assertEquals(chat, entries.get(1).content);
        assertEquals("", restored.recent("b12d").get(0).content);
    }

    @Test
    public void newestFirstLimitAppliesGloballyAndSurvivesReplacementAndReload() throws Exception {
        Settings settings = enabled("  max-entries: 3");
        IncidentHistory history = load(settings);
        String oldest = history.recordStrike("Alice", "Console", 0, 1, settings);
        history.flush();
        assertTrue(YamlFile.read(file()).containsKey(oldest));
        String earlier = history.recordStrike("ALICE", "Console", 1, 2, settings);
        history.recordStrike("Bob", "Console", 0, 1, settings);
        String latest = history.recordStrike("Alice", "Moderator", 2, 0, settings);
        history.flush();
        assertFalse(YamlFile.read(file()).containsKey(oldest));
        assertArrayEquals(new String[]{"history.yml"}, temp.getRoot().list());
        IncidentHistory restored = load(settings);
        restored.configure(settings);
        List<IncidentHistory.Entry> entries = restored.recent("aLiCe");
        assertEquals(2, entries.size());
        assertEquals(latest, entries.get(0).id);
        assertEquals("Strike", entries.get(0).type);
        assertEquals("S2 -> S0 by Moderator", entries.get(0).summary);
        assertEquals(earlier, entries.get(1).id);
        assertEquals(1, restored.recent("bob").size());

        restored.configure(enabled("  max-entries: 1"));
        restored.flush();
        assertEquals(1, YamlFile.read(file()).size());
        assertEquals(latest, load(settings).recent("Alice").get(0).id);
    }

    @Test
    public void pagesCountMatchingPlayersAndOnlyReturnRequestedEntries() throws Exception {
        Settings settings = enabled("");
        IncidentHistory history = load(settings);
        String oldest = history.recordStrike("ALICE", "Console", 0, 1, settings);
        history.recordStrike("Bob", "Console", 0, 1, settings);
        history.recordStrike("alice", "Console", 1, 2, settings);
        history.recordStrike("Alice", "Console", 2, 3, settings);
        IncidentHistory.Page second = history.page("aLiCe", 2, 2);
        assertEquals(2, second.totalPages);
        assertEquals("Alice", second.player);
        assertEquals(1, second.entries.size());
        assertEquals(oldest, second.entries.get(0).id);
        assertEquals(0, history.page("Unknown", 1, 5).totalPages);
        assertTrue(history.page("Alice", Integer.MAX_VALUE, 10).entries.isEmpty());
    }

    @Test
    public void failedSaveLeavesSnapshotAvailableForRetry() throws Exception {
        Settings settings = enabled("");
        Path target = file().resolveSibling("missing").resolve("history.yml");
        IncidentHistory history = new IncidentHistory(target);
        history.configure(settings);
        String id = history.recordStrike("Alice", "Console", 0, 1, settings);
        assertThrows(IOException.class, history::flush);
        Files.createDirectory(target.getParent());
        history.flush();
        assertTrue(YamlFile.read(target).containsKey(id));
    }

    @Test
    public void malformedFileDoesNotPartiallyLoadOrOverwriteSavedRecords() throws Exception {
        String saved = "first: {time: yesterday, player: Alice, type: Strike, summary: S1, content: ''}\n"
                + "broken: false\n";
        Files.write(file(), saved.getBytes(StandardCharsets.UTF_8));
        IncidentHistory history = new IncidentHistory(file());
        assertThrows(IOException.class, () -> history.configure(enabled("")));
        assertTrue(history.recent("Alice").isEmpty());
        history.flush();
        assertEquals(saved, read(file()));
    }
}
