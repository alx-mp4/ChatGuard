package io.github.alx.chatguard;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.YamlFile;
import io.github.alx.chatguard.data.PlayerData;
import io.github.alx.chatguard.filter.TextRules;
import io.github.alx.chatguard.moderation.MuteDuration;
import io.github.alx.chatguard.moderation.PlayerSession;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.Assert.*;

public class RulesTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    public static YamlFile yaml(String text) {
        return new YamlFile((Map<?, ?>) new Yaml(new SafeConstructor()).load(text));
    }

    public static TextRules.Match assertMatch(TextRules rules, String input) {
        TextRules.Match match = rules.find(input);
        assertNotNull("Expected a rule to match " + input, match);
        return match;
    }

    private static Settings settings(String text) {
        return new Settings(yaml(text));
    }

    @Test
    public void mapDeliveryRequiresTheNestedMapFlag() {
        assertTrue(settings("captcha: {code: {via: {map: true}}}").captcha.map);
        assertFalse(settings("captcha: {code: {via: {map: false}}}").captcha.map);
        assertFalse(settings("{}").captcha.map);
        assertThrows(IllegalArgumentException.class,
                () -> settings("captcha: {code: {via: {map: 'true'}}}"));
    }

    @Test
    public void removedDeliveryOptionsAreIgnored() {
        for (String code : Arrays.asList("via-map: true", "use-map: true", "via: {chat: false}")) {
            assertFalse(code, settings("captcha: {code: {" + code + "}}").captcha.map);
        }
        assertTrue(settings("captcha: {code: {via-map: unused, use-map: unused, via: {map: true, chat: unused}}}").captcha.map);
    }

    @Test
    public void mapPreviewTimeoutHasSafeBoundsAndDefaultsForExistingConfigs() {
        assertEquals(60, settings("{}").captcha.mapPreviewSeconds);
        for (int seconds : new int[] {1, 45, 600}) {
            assertEquals(seconds, settings("captcha: {map-preview-seconds: " + seconds + "}").captcha.mapPreviewSeconds);
        }
        for (String invalid : Arrays.asList("0", "-1", "601", "forever")) {
            assertThrows(IllegalArgumentException.class,
                    () -> settings("captcha: {map-preview-seconds: " + invalid + "}"));
        }
    }

    @Test
    public void filterKeepsLiteralAndRegexRulesDistinct() {
        Settings s = settings("filter:\n  rules:\n    whitelist: {terms: [skip], regex: ['^abc']}\n"
                + "    blacklist: {terms: [stop, 'a+b', 'x$'], regex: ['b[0-9]+d']}");
        assertNull(s.filter.find("stopper aaab"));
        assertEquals("stop", assertMatch(s.filter, "abcSTOP").rule);
        assertEquals("a+b", assertMatch(s.filter, "skip A+B").rule);
        assertEquals("say __X$__", assertMatch(s.filter, "say X$").highlight("say X$"));
        assertEquals("a __B12D__!", assertMatch(s.filter, "a B12D!").highlight("a B12D!"));
    }

    @Test
    public void prototypePairsAndFlatExclusions() {
        Settings s = settings("filter: {rules: {blacklist: [['te.t', 'test rule']], whitelist: ['^test$']}}\n"
                + "captcha: {rules-whitelist: ['[0-9]']}");
        assertNull(s.filter.find("TEST"));
        assertEquals("test rule", assertMatch(s.filter, "TEXT").rule);
        assertEquals("hello", s.captcha.rules.normalize(" Hello123 "));
    }

    @Test
    public void documentedSixSeriesRulesWorkWithoutReplacingExplicitNewLists() {
        String old = "filter:\n  rules:\n    terms: {whitelist: [pass], blacklist: [STOP, pass]}\n"
                + "    regex: ['^b[0-9]d$']\n";
        Settings legacy = settings(old + "captcha: {whitelist: ['a.b']}");
        assertNull(legacy.filter.find("pass"));
        assertEquals("stop", assertMatch(legacy.filter, "STOP").rule);
        assertEquals("^b[0-9]d$", assertMatch(legacy.filter, "b3d").rule);
        assertEquals("", legacy.captcha.rules.normalize("A.B axb"));

        Settings current = settings(old + "    whitelist: {terms: []}\n"
                + "    blacklist: {terms: [pass], regex: []}\n"
                + "captcha: {whitelist: [keep], rules-whitelist: {terms: []}}");
        assertEquals("pass", assertMatch(current.filter, "pass").rule);
        assertNull(current.filter.find("stop"));
        assertNull(current.filter.find("b3d"));
        assertEquals("keep", current.captcha.rules.normalize("keep"));
    }

    @Test
    public void legacyTierMapsAndEssentialsDefaultsRespectModernOverrides() {
        String legacy = "spam-prevention:\n  cooldown-ms:\n"
                + "    command: {s5: 17500, s0: 5000, s2: 10000, s3: 12500, s4: 15000, s1: 7500}\n"
                + "filter:\n  essentials-mute:\n    enabled: false\n"
                + "    duration: {s0: '10m', s1: '1h', s2: '2h', s3: '3h', s4: '4h', s5: '5h'}\n";
        Settings old = settings(legacy);
        assertEquals(7500, old.cooldown(true, 1));
        assertEquals(17500, old.cooldown(true, 5));
        assertFalse(old.autoMute);
        assertEquals("10m", old.muteDuration(0).toString());
        Settings current = settings(legacy + "  auto-mute: {enabled: true, duration: [1h, 2h, 3h, 4h, 5h, 6h]}");
        assertTrue(current.autoMute);
        assertEquals("1h", current.muteDuration(0).toString());
        assertThrows(IllegalArgumentException.class, () -> settings(legacy.replace("s5: 17500", "s6: 17500")));
    }

    @Test
    public void blankPrototypeSectionsLeaveFilteringEnabledWithoutInventingRules() {
        Settings prototype = settings("captcha:\n  rules-whitelist:\nfilter:\n  rules:\n    whitelist:\n    blacklist:\n");
        assertTrue(prototype.chatFilter && prototype.nameFilter && prototype.signFilter);
        assertNull(prototype.filter.find("hello"));
        assertEquals("hello", prototype.captcha.rules.normalize(" Hello "));
        for (int tier = 0; tier <= Settings.MAX_STRIKE; tier++) {
            assertEquals((tier + 1) * 1000, prototype.cooldown(false, tier));
            assertEquals((tier + 1) * 1000, prototype.cooldown(true, tier));
        }
    }

    @Test
    public void quotedRegexSpacesRemainSignificantAcrossRuleFormats() {
        for (String blacklist : Arrays.asList("{regex: [' x ']}", "[' x ']", "[[' x ', label]]")) {
            Settings s = settings("filter: {rules: {blacklist: " + blacklist + "}}\n"
                    + "captcha: {rules-whitelist: {regex: [' ']}}");
            assertNull(s.filter.find("axb"));
            assertEquals(" x ", assertMatch(s.filter, "a x b").expression);
            assertEquals("ab", s.captcha.rules.normalize("a b"));
        }
    }

    @Test
    public void highlightingUsesTheActualMatchingOccurrence() {
        Settings s = settings("filter: {rules: {blacklist: {terms: [stop], regex: ['end$']}}}");
        String literal = "  stopper STOP  ";
        String regex = "end END";
        assertEquals("  stopper __STOP__  ", assertMatch(s.filter, literal).highlight(literal));
        assertEquals("end __END__", assertMatch(s.filter, regex).highlight(regex));
    }

    @Test
    public void badConfigurationFailsBeforeActivation() {
        for (String input : Arrays.asList("filter: {rules: {blacklist: {regex: ['[']}}}",
                "captcha: {code: {characters: ''}}", "captcha: {code: {length: 0}}", "captcha: {threshold: 0}",
                "spam-prevention: {cooldown-ms: {chat: [10, 20]}}",
                "filter: {auto-mute: {duration: [1h, 2h, 3h, 4h, 'oops', 6h]}}")) {
            assertThrows(input, IllegalArgumentException.class, () -> settings(input));
        }
    }

    @Test
    public void commandsAreMatchedByName() {
        Settings s = settings("spam-prevention: {rules-whitelist: {command: [help, /wand]}}");
        assertTrue(s.allowsCommand("/HELP one two"));
        assertTrue(s.allowsCommand("//wand"));
        assertFalse(s.allowsCommand("/helper"));
        assertFalse(s.allowsCommand(""));
    }

    @Test
    public void repeatedMessagesKeepTriggeringUntilContentChanges() {
        PlayerSession session = new PlayerSession();
        assertFalse(session.repeated("a", 2));
        assertFalse(session.repeated("b", 2));
        assertFalse(session.repeated("", 2));
        assertTrue(session.repeated("b", 2));
        assertTrue(session.repeated("b", 2));
        assertFalse(session.repeated("", 2));
        assertTrue(session.repeated("b", 2));
        assertFalse(session.repeated("c", 2));
        assertTrue(session.repeated("c", 2));
        assertTrue(session.repeated("d", 1));
    }

    @Test
    public void quittingClearsOnlyMessageHistoryAndCooldownsExpireIndependently() {
        PlayerSession session = new PlayerSession();
        assertFalse(session.hasCooldown(0, 1000, 2000));
        assertFalse(session.repeated("hi", 2));
        assertTrue(session.repeated("hi", 2));
        assertEquals(0, session.remainingMillis(false, 1000, 0));
        assertEquals(0, session.remainingMillis(true, 2000, 100_000_000));
        session.clearMessageHistory();
        assertFalse(session.repeated("hi", 2));
        assertEquals(500, session.remainingMillis(false, 1000, 500_000_000));
        assertEquals(1600, session.remainingMillis(true, 2000, 500_000_000));
        assertTrue(session.hasCooldown(999_999_999, 1000, 0));
        assertFalse(session.hasCooldown(1_000_000_000, 1000, 0));
        assertTrue(session.hasCooldown(2_099_999_999L, 1000, 2000));
        assertFalse(session.hasCooldown(2_100_000_000L, 1000, 2000));
    }

    @Test
    public void cooldownsAreIndependentAndExclusiveAtBoundary() {
        PlayerSession session = new PlayerSession();
        assertEquals(0, session.remainingMillis(false, 1000, 0));
        assertEquals(0, session.remainingMillis(true, 1000, 0));
        assertEquals(600, session.remainingMillis(false, 1000, 400_000_000));
        assertEquals(0, session.remainingMillis(false, 1000, 1_000_000_000));
        assertEquals(1000, session.remainingMillis(true, 2000, 1_000_000_000));
    }

    @Test
    public void muteDurationHonorsCalendarAndCompoundUnits() {
        ZonedDateTime now = ZonedDateTime.parse("2024-01-31T12:00Z");
        assertEquals(now.plusMonths(1).plusHours(2).plusMinutes(15).toInstant().toEpochMilli(),
                new MuteDuration("1mo 2h 15m").expiresAt(now));
        assertThrows(IllegalArgumentException.class, () -> new MuteDuration("junk1h"));
        assertThrows(IllegalArgumentException.class, () -> new MuteDuration("0m"));
        assertEquals("1d 00h 00m 01s", MuteDuration.remaining(86400001));
    }

    @Test
    public void snapshotsSurviveReloadWithoutCaseDuplicatesOrLostUpdates() throws Exception {
        Path folder = temp.getRoot().toPath();
        PlayerData data = new PlayerData(folder);
        ExecutorService writer = Executors.newSingleThreadExecutor();
        try {
            data.register("User");
            data.setStrike("USER", 3);
            data.setChallenge("user", "01234");
            data.saveChanges(writer);
            data.setStrike("uSer", 4);
            data.flush();
            PlayerData loaded = new PlayerData(folder);
            assertEquals(4, loaded.strike("USER"));
            assertEquals("01234", loaded.challenge("User"));
            assertEquals(1, YamlFile.read(folder.resolve("strikes.yml")).size());
            loaded.setChallenge("user", null);
            loaded.flush();
            assertNull(new PlayerData(folder).challenge("User"));
        } finally {
            writer.shutdownNow();
        }
    }

    @Test
    public void captchaAlphabetAndSavedAnswersMustBeTypableOnBeta() throws Exception {
        assertEquals("Z9é", settings("captcha: {code: {characters: 'Z9é'}}").captcha.characters);
        for (String invalid : Arrays.asList("x y", "x/y", "x☃")) {
            assertThrows(IllegalArgumentException.class,
                    () -> settings("captcha: {code: {characters: '" + invalid + "'}}"));
        }
        Path folder = temp.getRoot().toPath();
        Files.write(folder.resolve("captchas.yml"), Collections.singletonList("Player: 'x☃'"));
        assertThrows(IOException.class, () -> new PlayerData(folder));
    }

    @Test
    public void finalFlushRetriesFailedSnapshotUsingLatestValues() throws Exception {
        Path folder = temp.newFolder("data").toPath();
        Path offline = folder.resolveSibling("offline");
        PlayerData data = new PlayerData(folder);
        ExecutorService writer = Executors.newSingleThreadExecutor();
        try {
            Files.move(folder, offline);
            data.setStrike("Player", 2);
            data.saveChanges(writer);
            writer.submit(() -> {}).get();
            Files.move(offline, folder);
            data.setStrike("Player", 4);
            data.flush();
            assertEquals(4, new PlayerData(folder).strike("Player"));
        } finally {
            writer.shutdownNow();
        }
    }

    @Test
    public void refusesInvalidPlayerDataWithoutRewritingIt() throws Exception {
        Path folder = temp.getRoot().toPath();
        Path strikes = folder.resolve("strikes.yml");
        Files.write(strikes, Collections.singletonList("Player: 19"));
        assertThrows(IllegalArgumentException.class, () -> new PlayerData(folder));
        assertEquals("Player: 19", Files.readAllLines(strikes).get(0));
        Files.write(strikes, Collections.singletonList("Player: ["));
        assertThrows(IOException.class, () -> new PlayerData(folder));
    }
}
