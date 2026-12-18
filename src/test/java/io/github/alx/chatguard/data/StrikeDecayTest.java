package io.github.alx.chatguard.data;

import io.github.alx.chatguard.config.StrikeDecay;
import io.github.alx.chatguard.config.YamlFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class StrikeDecayTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();
    private static final long START = Instant.parse("2024-01-31T09:00:00Z").toEpochMilli();
    private long now = START;

    private Path file() {
        return temp.getRoot().toPath().resolve("strikes.yml");
    }

    private static StrikeDecay policy(Object input) {
        return new StrikeDecay(new YamlFile(Collections.singletonMap("filter",
                Collections.singletonMap("strike-decay", input))));
    }

    private static StrikeDecay enabled(Object interval) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("enabled", true);
        input.put("interval", interval);
        return policy(input);
    }

    private PlayerData load(StrikeDecay policy) throws IOException {
        return new PlayerData(file().getParent(), policy, () -> now);
    }

    private Map<?, ?> savedAlex() throws IOException {
        return (Map<?, ?>) YamlFile.read(file()).get("Alex");
    }

    @Test
    public void defaultPolicyLeavesLegacyRowsAndIdleSavesAlone() throws Exception {
        assertFalse(new StrikeDecay(new YamlFile(Collections.emptyMap())).enabled);
        Files.write(file(), Arrays.asList("Alex: 5", "Sam: 0"));
        byte[] before = Files.readAllBytes(file());
        PlayerData data = new PlayerData(file().getParent(), StrikeDecay.DISABLED, () -> {
            throw new AssertionError("Disabled decay read the clock");
        });
        data.setStrike("ALEX", 5);
        assertEquals(5, data.strike("alex"));
        ExecutorService stopped = Executors.newSingleThreadExecutor();
        stopped.shutdown();
        data.saveChanges(stopped);
        data.flush();
        assertArrayEquals(before, Files.readAllBytes(file()));
    }

    @Test
    public void intervalsArePositiveAndValidatedBeforeLoadingPlayerData() {
        assertThrows(IllegalArgumentException.class, () -> policy(true));
        assertThrows(IllegalArgumentException.class, () -> policy(Collections.singletonMap("enabled", "yes")));
        for (Object bad : Arrays.asList(7, "", "-1s", "0d", "1x", "1d trailing", "999999999999y")) {
            assertThrows(IllegalArgumentException.class, () -> enabled(bad));
        }
        StrikeDecay defaults = policy(Collections.singletonMap("enabled", true));
        assertEquals(START + TimeUnit.DAYS.toMillis(7), defaults.nextAfter(START));
        assertEquals(START + TimeUnit.MINUTES.toMillis(90), enabled("1h30m").nextAfter(START));
        assertEquals(Instant.parse("2024-02-29T09:00:00Z").toEpochMilli(), enabled("1mo").nextAfter(START));
    }

    @Test
    public void numericTiersBeginAtEnableAndKeepPartialIntervalsAcrossRestarts() throws Exception {
        Files.write(file(), Arrays.asList("Alex: 4", "Sam: 0"));
        StrikeDecay policy = enabled("10s");
        PlayerData data = load(policy);
        assertTrue(data.flushForReload());
        assertEquals(START, savedAlex().get("since"));
        assertEquals(0, YamlFile.read(file()).get("Sam"));
        now += 25_100;
        PlayerData reloaded = load(policy);
        assertEquals(2, reloaded.strike("aLEX"));
        reloaded.flush();
        assertEquals(START + 20_000, savedAlex().get("since"));
        now = START + 29_999;
        assertEquals(2, reloaded.strike("alex"));
        now++;
        assertEquals(1, reloaded.strike("Alex"));
        now += 100_000;
        reloaded.flush();
        assertEquals(0, YamlFile.read(file()).get("Alex"));
        assertTrue(reloaded.known("alex"));
    }

    @Test
    public void tierEditsAndNewOffensesAtMaximumReplaceTheDeadline() throws Exception {
        PlayerData data = load(enabled("1s"));
        data.setStrike("Alex", 5);
        now += 900;
        data.setStrike("aLeX", 5);
        now += 100;
        assertEquals(5, data.strike("ALEX"));
        now += 900;
        assertEquals(4, data.strike("Alex"));
        now += 200;
        data.setStrike("Alex", 2);
        now += 999;
        assertEquals(2, data.strike("Alex"));
        now++;
        assertEquals(1, data.strike("Alex"));
        data.setStrike("alex", 0);
        now += 999;
        data.setStrike("ALEX", 3);
        now++;
        data.flush();
        assertEquals(3, savedAlex().get("tier"));
        assertEquals(now - 1, savedAlex().get("since"));
        assertEquals(1, YamlFile.read(file()).size());
    }

    @Test
    public void backgroundBatchesAdvanceEqualDeadlinesWithoutReadsAndKeepTierWithItsClock() throws Exception {
        PlayerData data = load(enabled("2s"));
        data.setStrike("Alex", 3);
        data.setStrike("Sam", 1);
        ExecutorService writer = Executors.newSingleThreadExecutor();
        try {
            now += 2_500;
            data.saveChanges(writer);
            data.setStrike("aLex", 4);
            writer.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertEquals(2, savedAlex().get("tier"));
            assertEquals(START + 2_000, savedAlex().get("since"));
            assertEquals(0, YamlFile.read(file()).get("Sam"));
            assertTrue(data.flushForReload());
            assertEquals(4, savedAlex().get("tier"));
            assertEquals(now, savedAlex().get("since"));
        } finally {
            writer.shutdownNow();
            assertTrue(writer.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    public void disablingClearsTimersAndReEnablingDoesNotCountDisabledTime() throws Exception {
        StrikeDecay policy = enabled("1s");
        PlayerData data = load(policy);
        data.setStrike("Alex", 3);
        data.flush();
        PlayerData disabled = load(StrikeDecay.DISABLED);
        now += 10_000;
        disabled.flush();
        assertEquals(3, YamlFile.read(file()).get("Alex"));
        PlayerData reenabled = load(policy);
        assertEquals(3, reenabled.strike("Alex"));
        now += 1_000;
        assertEquals(2, reenabled.strike("Alex"));
    }

    @Test
    public void corruptTimersAreRejectedWithoutOverwritingData() throws Exception {
        for (String invalid : Arrays.asList("tier: 6, since: 0", "tier: 3", "tier: 2, since: -1",
                "tier: 1, since: 2.5", "tier: 1, since: 9223372036854775807", "tier: 2, since: 0, other: 1")) {
            Files.write(file(), Collections.singletonList("Alex: {" + invalid + "}"));
            byte[] before = Files.readAllBytes(file());
            assertThrows(IllegalArgumentException.class, () -> load(enabled("7d")));
            assertArrayEquals(before, Files.readAllBytes(file()));
        }
    }
}
