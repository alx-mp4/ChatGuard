package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.RulesTest;
import io.github.alx.chatguard.config.YamlFile;
import io.github.alx.chatguard.filter.TextRules;
import org.json.simple.JSONValue;
import org.junit.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class DiscordWebhookTest {
    private static DiscordWebhook hook(boolean censor) {
        return hook(censor, true, true, true);
    }

    private static DiscordWebhook hook(boolean censor, boolean ip, boolean code, boolean timestamp) {
        return hook(censor, ip, code, timestamp, "");
    }

    private static DiscordWebhook hook(boolean censor, boolean ip, boolean code, boolean timestamp, String extra) {
        return new DiscordWebhook(RulesTest.yaml("webhook-url: https://example.invalid/test\n"
                + "embed-log: {type: {captcha: true, name: true, chat: true, sign: true}, optional: {censor: "
                + censor + ", data: {ip-address: " + ip + ", captcha-code: " + code + ", timestamp: "
                + timestamp + extra + "}}}"), "7.0.0");
    }

    private static Map<?, ?> embed(String payload) {
        Map<?, ?> document = (Map<?, ?>) JSONValue.parse(payload);
        assertNotNull(document);
        return (Map<?, ?>) ((List<?>) document.get("embeds")).get(0);
    }

    private static Map<String, String> fields(String payload) {
        Map<String, String> values = new LinkedHashMap<>();
        for (Object field : (List<?>) embed(payload).get("fields")) {
            Map<?, ?> item = (Map<?, ?>) field;
            values.put((String) item.get("name"), (String) item.get("value"));
        }
        return values;
    }

    private static Map<?, ?> field(String payload, int index) {
        return (Map<?, ?>) ((List<?>) embed(payload).get("fields")).get(index);
    }

    private static Incident sample(Incident.Type type) {
        return type == Incident.Type.CAPTCHA ? Incident.captcha("Alice", null, "hello", 2, "TEST")
                : Incident.filter(type, "Alice", null, "hello", null, null);
    }

    @Test
    public void bundledSendersUseOneNameAndKeepPerEventColorsAndIcons() throws Exception {
        Map<Object, Object> defaults = new LinkedHashMap<>(YamlFile.bundled("discord.yml"));
        defaults.put("webhook-url", "https://example.invalid/test");
        defaults.put("embed-log", RulesTest.yaml(
                "config: {type: {chat: true, sign: true, name: true, captcha: true}}").get("config"));
        YamlFile config = new YamlFile(defaults);
        DiscordWebhook webhook = new DiscordWebhook(config, "7.0.0");
        for (Incident.Type type : Incident.Type.values()) {
            String key = "customize.type." + type.key;
            String payload = webhook.payload(sample(type));
            Map<?, ?> message = (Map<?, ?>) JSONValue.parse(payload);
            assertEquals("ChatGuard", message.get("username"));
            assertEquals(config.get(key + ".webhook.icon"), message.get("avatar_url"));
            assertEquals(Collections.singletonMap("parse", Collections.emptyList()), message.get("allowed_mentions"));
            assertEquals(Long.decode(config.text(key + ".color", "")), embed(payload).get("color"));
            Map<?, ?> author = (Map<?, ?>) embed(payload).get("author");
            assertEquals("Alice", author.get("name"));
            assertEquals("https://minotar.net/avatar/Alice.png", author.get("icon_url"));
        }
    }

    @Test
    public void explicitOldAndCustomNamesSurviveAndTypesRemainIndependent() {
        DiscordWebhook webhook = new DiscordWebhook(RulesTest.yaml("webhook-url: https://example.invalid/test\n"
                + "embed-log: {type: {chat: true, sign: true}}\ncustomize:\n  type:\n"
                + "    chat: {webhook: {name: 'ChatGuard - Chat'}}\n"
                + "    sign: {webhook: {name: 'Sign Watch'}}"), "7.0.0");
        Map<?, ?> chat = (Map<?, ?>) JSONValue.parse(webhook.payload(sample(Incident.Type.CHAT)));
        Map<?, ?> sign = (Map<?, ?>) JSONValue.parse(webhook.payload(sample(Incident.Type.SIGN)));
        assertEquals("ChatGuard - Chat", chat.get("username"));
        assertEquals("Sign Watch", sign.get("username"));
        assertFalse(webhook.enabled(Incident.Type.NAME));
        assertFalse(webhook.enabled(Incident.Type.CAPTCHA));
    }

    @Test
    public void everyEmbedDefaultsToOneUtcTimeWithTheVersionAndOriginalGitHubIcon() throws Exception {
        YamlFile defaults = new YamlFile(YamlFile.bundled("discord.yml"));
        assertTrue(defaults.flag("embed-log.optional.data.utc-timezone", false));
        DiscordWebhook webhook = hook(true);
        for (Incident.Type type : Incident.Type.values()) {
            Incident incident = sample(type);
            Map<?, ?> embed = embed(webhook.payload(incident));
            Map<?, ?> footer = (Map<?, ?>) embed.get("footer");
            String utc = Instant.ofEpochSecond(incident.time).toString().replace('T', ' ').replace("Z", " UTC");
            assertEquals("ChatGuard v7.0.0 • " + utc, footer.get("text"));
            assertFalse(embed.containsKey("timestamp"));
            assertEquals("https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png",
                    footer.get("icon_url"));
        }
    }

    @Test
    public void localTimeUsesOnlyDiscordsNativeTimestampAndPreservesHistory() {
        DiscordWebhook local = hook(true, true, false, true, ", utc-timezone: false");
        for (Incident.Type type : Incident.Type.values()) {
            Incident incident = sample(type).withId("ABC123");
            Map<?, ?> embed = embed(local.payload(incident));
            assertEquals("ChatGuard v7.0.0 ・ #ABC123", ((Map<?, ?>) embed.get("footer")).get("text"));
            assertEquals(Instant.ofEpochSecond(incident.time).toString(), embed.get("timestamp"));
        }
    }

    @Test
    public void timestampSwitchOverridesBothTimezoneModes() {
        for (boolean utc : new boolean[] {true, false}) {
            DiscordWebhook disabled = hook(true, true, false, false, ", utc-timezone: " + utc);
            Map<?, ?> embed = embed(disabled.payload(sample(Incident.Type.NAME).withId("A1")));
            assertEquals("ChatGuard v7.0.0 ・ #A1", ((Map<?, ?>) embed.get("footer")).get("text"));
            assertFalse(embed.containsKey("timestamp"));
        }
        assertThrows(IllegalArgumentException.class, () -> hook(true, false, false, true, ", utc-timezone: invalid"));
    }

    @Test
    public void jsonEscapesChatAndOmitsSensitiveDataByDefault() {
        DiscordWebhook hook = new DiscordWebhook(RulesTest.yaml(
                "webhook-url: https://example.invalid/test\nembed-log: {type: {captcha: true}}"), "7.0.0");
        Incident incident = Incident.captcha("Alice", "192.0.2.1", "quote\"\\\t☃", 3, "Secret");
        String payload = hook.payload(incident);
        assertEquals("> quote\"\\\\\\\\t☃", embed(payload).get("description"));
        assertFalse(fields(payload).containsKey("Content"));
        assertFalse(payload.contains("192.0.2.1"));
        assertFalse(payload.contains("Secret"));
    }

    @Test
    public void addressAndCodeCanBeRevealedIndependently() {
        Incident incident = Incident.captcha("A", "192.0.2.1", "hello", 2, "TEST");
        Map<String, String> censored = fields(hook(true).payload(incident));
        assertEquals("||192.0.2.1||", censored.get("IP"));
        assertEquals("||TEST||", censored.get("Code"));
        assertEquals("192.0.2.1", fields(hook(false).payload(incident)).get("IP"));
        assertEquals("TEST", fields(hook(false).payload(incident)).get("Code"));
        String ipOnly = hook(true, true, false, false).payload(incident);
        assertEquals("||192.0.2.1||", fields(ipOnly).get("IP"));
        assertFalse(ipOnly.contains("TEST"));
        assertFalse(embed(ipOnly).containsKey("timestamp"));
        String codeOnly = hook(true, false, true, true).payload(incident);
        assertEquals("||TEST||", fields(codeOnly).get("Code"));
        assertFalse(codeOnly.contains("192.0.2.1"));
        assertTrue(((Map<?, ?>) embed(codeOnly).get("footer")).get("text").toString().endsWith(" UTC"));
        assertFalse(embed(codeOnly).containsKey("timestamp"));
        assertFalse(fields(codeOnly).containsKey("Timestamp"));
    }

    @Test
    public void screenshotShowsPlayerAndContentButNoUnspoileredRuleOrRepeatedIp() {
        TextRules rules = TextRules.filter(RulesTest.yaml(
                "filter: {rules: {blacklist: [['b[0-9]+d|other', 'custom label']]}}"));
        for (Incident.Type type : Arrays.asList(Incident.Type.CHAT, Incident.Type.SIGN, Incident.Type.NAME)) {
            String name = type == Incident.Type.NAME ? "B12D" : "Alice";
            String content = type == Incident.Type.NAME ? name : "B12D ||test|| 192.0.2.1";
            Incident incident = Incident.filter(type, name, "192.0.2.1", content, rules.find(content), null);
            String payload = hook(true).payload(incident);
            Map<String, String> fields = fields(payload);
            assertEquals(name, ((Map<?, ?>) embed(payload).get("author")).get("name"));
            assertEquals("||custom label (b\\[0-9\\]+d\\|other)||", fields.get("Trigger"));
            assertEquals("||192.0.2.1||", fields.get("IP"));
            assertEquals(payload.indexOf("192.0.2.1"), payload.lastIndexOf("192.0.2.1"));
            assertEquals("Regex", fields.get("Match"));
            assertFalse(fields.containsKey("Content"));
            if (type == Incident.Type.NAME) {
                assertEquals("Username rejected", embed(payload).get("title"));
                assertFalse(embed(payload).containsKey("description"));
                assertEquals(Boolean.FALSE, field(payload, 0).get("inline"));
            } else {
                String description = (String) embed(payload).get("description");
                assertTrue(description.startsWith("> __B12D__"));
                assertFalse(description.contains("||"));
            }
        }
    }

    @Test
    public void ipv6EchoesAreHiddenEvenWhenSpelledDifferently() {
        String ip = "2001:db8:0:0:0:0:0:42";
        String message = "at 12:34:56 [2001:DB8::42] and 2001:db8::0042 but 2001:db8::43";
        Incident incident = Incident.captcha("Alice", ip, message, 3, "TEST");
        Map<String, String> fields = fields(hook(true).payload(incident));
        assertEquals("||" + ip + "||", fields.get("IP"));
        assertEquals("> at 12:34:56 \\[\\[hidden IP\\]\\] and \\[hidden IP\\] but 2001:db8::43",
                embed(hook(true).payload(incident)).get("description"));
        assertTrue(hook(false).payload(incident).contains("2001:DB8::42"));
    }

    @Test
    public void redactionRecognizesLabelsAndScopesWithoutChangingNearbyAddresses() {
        String text = "ip:2001:DB8::42 and 2001:db8:0:0:0:0:0:420";
        Incident event = Incident.captcha("Alice", "2001:db8:0:0:0:0:0:42", text, 2, "TEST");
        DiscordWebhook noIpField = hook(true, false, false, false);
        assertEquals("> ip:\\[hidden IP\\] and 2001:db8:0:0:0:0:0:420",
                embed(noIpField.payload(event)).get("description"));
        Incident scoped = Incident.captcha("Alice", "fe80:0:0:0:0:0:0:1%4", "fe80::1%4", 2, "TEST");
        assertEquals("> \\[hidden IP\\]", embed(noIpField.payload(scoped)).get("description"));
        Incident suffix = Incident.captcha("Alice", "db8::1", "2001:db8::1 and id:db8::1", 2, "TEST");
        assertEquals("> 2001:db8::1 and id:\\[hidden IP\\]", embed(noIpField.payload(suffix)).get("description"));
    }

    @Test
    public void ipv4RedactionPreservesOtherHostsAndRecognizesMappedLiterals() {
        String text = "192.0.2.10, 192.0.2.1:25565 and ::ffff:c000:201";
        Incident event = Incident.captcha("Alice", "192.0.2.1", text, 2, "TEST");
        assertEquals("> 192.0.2.10, \\[hidden IP\\]:25565 and \\[hidden IP\\]",
                embed(hook(true).payload(event)).get("description"));
        assertEquals("> " + text, embed(hook(false).payload(event)).get("description"));
        Incident mixed = Incident.captcha("Alice", "2001:db8::c000:201", "2001:DB8::192.0.2.1", 2, "TEST");
        assertEquals("> \\[hidden IP\\]", embed(hook(true).payload(mixed)).get("description"));
    }

    @Test
    public void chatSeparatesAppliedPenaltiesFromTheHiddenRuleAndAddress() {
        TextRules rules = TextRules.filter(RulesTest.yaml("filter: {rules: {blacklist: {terms: [blocked]}}}"));
        String text = "Please stop BLOCKED now";
        Incident incident = Incident.penalized(Incident.Type.CHAT, "Alice", "192.0.2.1", text, rules.find(text),
                new Incident.Penalty(0, 1, "30m")).withId("ABC123");
        String payload = hook(true).payload(incident);
        assertEquals("Chat message blocked", embed(payload).get("title"));
        assertEquals("> Please stop __BLOCKED__ now", embed(payload).get("description"));
        Map<String, String> values = fields(payload);
        assertArrayEquals(new String[]{"Strikes", "Mute", "Match", "Trigger", "IP"}, values.keySet().toArray());
        assertEquals("0 → 1", values.get("Strikes"));
        assertEquals("30m", values.get("Mute"));
        assertEquals("Term", values.get("Match"));
        assertEquals("||blocked||", values.get("Trigger"));
        assertEquals("||192.0.2.1||", values.get("IP"));
        for (int i = 0; i < values.size(); i++) {
            assertEquals(Boolean.TRUE, field(payload, i).get("inline"));
        }
        assertEquals("S0 -> S1 | Muted for 30m", incident.summary);
    }

    @Test
    public void noMuteAtMaximumTierAndTwoColumnRowsStaySeparate() {
        TextRules rules = TextRules.filter(RulesTest.yaml(
                "filter: {smart: {enabled: true}, rules: {blacklist: {terms: [spam]}}}"));
        String text = "s.p.a.m";
        Incident sign = Incident.penalized(Incident.Type.SIGN, "Alice", null, text, rules.find(text),
                new Incident.Penalty(5, 5, null));
        String payload = hook(true).payload(sign);
        assertEquals("Sign edit blocked", embed(payload).get("title"));
        assertEquals("> __s.p.a.m__", embed(payload).get("description"));
        Map<String, String> values = fields(payload);
        assertArrayEquals(new String[]{"Strikes", "Match", "\u200B", "Trigger", "IP"}, values.keySet().toArray());
        assertEquals("5 (max)", values.get("Strikes"));
        assertEquals("Smart", values.get("Match"));
        assertEquals("||spam||", values.get("Trigger"));
        assertEquals("Unavailable", values.get("IP"));
        assertEquals("S5 (max)", sign.summary);

        Incident chat = Incident.penalized(Incident.Type.CHAT, "Alice", null, text, rules.find(text),
                new Incident.Penalty(1, 2, null));
        String noIp = hook(false, false, false, false).payload(chat);
        assertArrayEquals(new String[]{"Strikes", "Match", "Trigger"}, fields(noIp).keySet().toArray());
        assertEquals(Boolean.FALSE, field(noIp, 2).get("inline"));
        assertEquals("spam", fields(noIp).get("Trigger"));
    }

    @Test
    public void captchaUsesRepetitionCountAndSeparateSpoilersWithoutFilterFields() {
        Incident captcha = Incident.captcha("Alice", "192.0.2.1", "hi", 5, "T|ST").withId("XY");
        String payload = hook(true).payload(captcha);
        assertEquals("Verification required", embed(payload).get("title"));
        assertEquals("> hi", embed(payload).get("description"));
        Map<String, String> values = fields(payload);
        assertArrayEquals(new String[]{"Repetitions", "IP", "Code"}, values.keySet().toArray());
        assertEquals("5 times", values.get("Repetitions"));
        assertEquals("||T\\|ST||", values.get("Code"));
        assertEquals(Boolean.FALSE, field(payload, 0).get("inline"));
        assertEquals("Repeated message (5x)", captcha.summary);
        Incident once = Incident.captcha("Alice", null, "hi", 1, "T");
        assertEquals(Collections.singletonMap("Repetitions", "1 time"),
                fields(hook(false, false, false, false).payload(once)));
    }

    @Test
    public void quotedEvidenceCannotInjectExtraQuotesListsHeadingsOrSpoilers() {
        String text = "# heading\n>>> **fake** ||secret|| [link](url) @everyone\u2028- item 1. list";
        Incident incident = Incident.filter(Incident.Type.CHAT, "Alice", null, text, null, "legacy action");
        String payload = hook(true).payload(incident);
        assertEquals("> \\# heading \\>\\>\\> \\*\\*fake\\*\\* \\|\\|secret\\|\\| \\[link\\](url)"
                + " \\@everyone \\- item 1\\. list", embed(payload).get("description"));
        assertEquals("legacy action", fields(payload).get("Action"));
    }

    @Test
    public void trailingRegexPipeCannotMergeWithClosingMarker() {
        String part = DiscordText.sensitive("left|right|", true).get(0);
        assertEquals("||left\\|right\\|\u200B||", part);
        assertEquals("left\\|right\\|", DiscordText.sensitive("left|right|", false).get(0));
    }

    @Test
    public void longAndMultilinePatternsCannotBreakOutOfSpoiler() {
        StringBuilder rule = new StringBuilder("(?x)\\bA|B");
        for (int i = 0; i < 90; i++) {
            rule.append("\\||\nsecret\\|*");
        }
        List<String> chunks = DiscordText.sensitive(rule.toString(), true);
        assertTrue(chunks.size() > 1);
        for (String part : chunks) {
            assertTrue(part.startsWith("||") && part.endsWith("||"));
            assertTrue(part.length() <= 1024);
            String inner = part.substring(2, part.length() - 2);
            assertFalse(inner.contains("||"));
            assertFalse(inner.contains("\n"));
            assertFalse(inner.matches(".*(?:^|[^\\\\])(?:\\\\\\\\)*\\\\$"));
        }
    }

    @Test
    public void updatesCompareNumericVersions() {
        assertTrue(UpdateCheck.newer("v7.10.0", "7.9.9"));
        assertFalse(UpdateCheck.newer("v6.0.1", "7.0.0"));
        assertFalse(UpdateCheck.newer("v7.0.0", "7.0.0"));
    }
}
