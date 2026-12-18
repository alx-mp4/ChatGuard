package io.github.alx.chatguard.filter;

import org.junit.Test;

import java.util.Arrays;

import static io.github.alx.chatguard.RulesTest.assertMatch;
import static io.github.alx.chatguard.RulesTest.yaml;
import static org.junit.Assert.*;

public class SmartFilterTest {
    private static TextRules rules(String options) {
        return TextRules.filter(yaml("filter:\n  smart: {" + options + "}\n  rules:\n"
                + "    whitelist: {terms: [skip], regex: ['^safe: .*?;']}\n"
                + "    blacklist: {terms: [spam, book, pass, go, test, 'a+b', list], regex: ['x[0-9]+']}"));
    }

    @Test
    public void smartMatchingIsOptInAndPreservesOrdinaryRulePriority() {
        TextRules off = rules("");
        assertNull(off.find("s.p.a.m"));
        assertNull(off.find("Sp4m"));
        assertNull(off.find("spam!"));
        assertNull(rules("enabled: false").find("spaaam"));
        TextRules on = rules("enabled: true");
        TextRules.Match term = assertMatch(on, "s.p.a.m X123 TEST");
        assertEquals("term", term.method);
        assertEquals("test", term.rule);
        assertEquals("TEST", term.matchedText());
        TextRules.Match regex = assertMatch(on, "s.p.a.m X123");
        assertEquals("regex", regex.method);
        assertEquals("x[0-9]+", regex.expression);
        assertEquals("X123", regex.matchedText());
    }

    @Test
    public void highlightsOriginalSpellingOfDisguisedWord() {
        TextRules on = rules("enabled: true");
        for (String word : new String[]{"s p a m", "S__p.a-m", "SSpaaaMM", "5p4m", "$p@m", "SS.p 4___MM"}) {
            String text = "  Say (" + word + ") now  ";
            TextRules.Match hit = assertMatch(on, text);
            assertEquals("smart", hit.method);
            assertEquals("spam", hit.rule);
            assertEquals("spam", hit.expression);
            assertEquals(word, hit.matchedText());
            assertEquals("  Say (__" + word + "__) now  ", hit.highlight(text));
        }
        assertEquals("list", assertMatch(on, "1i5t").rule);
        assertEquals("list", assertMatch(on, "l1st").rule);
    }

    @Test
    public void guardsWordBoundariesShortTermsAndRealDoubleLetters() {
        TextRules on = rules("enabled: true");
        for (String input : new String[]{"b0k", "bok", "pa5", "compass", "bypass", "p.a.s.sage",
                "spammer", "a5p4m", "7357", "g.o", "a...b", "s a p m"}) {
            assertNull(input, on.find(input));
        }
        assertEquals("book", assertMatch(on, "boooook").rule);
        assertEquals("pass", assertMatch(on, "p4s5").rule);
        assertEquals("term", assertMatch(on, "go").method);
        assertEquals("term", assertMatch(on, "a+b").method);
        assertEquals("go", assertMatch(rules("enabled: true, minimum-length: 2"), "g.o").rule);
    }

    @Test
    public void modesCanBeDisabledIndependently() {
        assertNull(rules("enabled: true, repeated-letters: false").find("spaaam"));
        assertNull(rules("enabled: true, separators: false").find("s.p.a.m"));
        assertNull(rules("enabled: true, separators: false").find("spam!"));
        assertNull(rules("enabled: true, leetspeak: false").find("sp4m"));
    }

    @Test
    public void invalidSmartSettingsFailAtLoadTime() {
        assertThrows(IllegalArgumentException.class, () -> rules("enabled: true, minimum-length: 1"));
        assertThrows(IllegalArgumentException.class, () -> rules("enabled: true, leetspeak: 1"));
        assertThrows(IllegalArgumentException.class, () -> rules("enabled: false, minimum-length: 101"));
        assertThrows(IllegalArgumentException.class, () -> rules("separators: 'no'"));
        assertThrows(IllegalArgumentException.class, () -> TextRules.filter(yaml("filter: {smart: 1}")));
    }

    @Test
    public void literalScanKeepsWhitespaceBoundariesAndOriginalPositions() {
        TextRules rules = rules("enabled: false");
        for (char space : new char[] {' ', '\t', '\n', '\013', '\f', '\r'}) {
            String lead = "spam!" + space + space;
            String suffix = space + "BOOK";
            TextRules.Match hit = assertMatch(rules, lead + "Spam" + suffix);
            assertEquals("term", hit.method);
            assertEquals(lead + "__Spam__" + suffix, hit.highlight(lead + "Spam" + suffix));
        }
        assertNull(rules.find("ok\u00a0spam"));
        assertEquals("spam", assertMatch(rules, "safe: Spam; ok SPAM").rule);
        assertEquals("a+b", assertMatch(rules, "A+B").rule);
    }

    @Test
    public void longRunsAreScannedWithoutBacktracking() {
        char[] padding = new char[16384];
        Arrays.fill(padding, '-');
        String prefix = "s" + new String(padding) + "paaa";
        TextRules on = rules("enabled: true");
        assertNull(on.find(prefix + "z"));
        assertEquals("spam", assertMatch(on, prefix + "m").rule);
    }

    @Test
    public void exclusionsAreRespectedAndHighlightsPointToTheRightOccurrence() {
        TextRules on = rules("enabled: true");
        assertNull(on.find("safe: sp4m;"));
        assertNull(on.find("sp skip am"));
        String text = "safe: SP4M; skip SP4M";
        assertEquals("safe: SP4M; skip __SP4M__", assertMatch(on, text).highlight(text));
        String regular = "safe: Spam; skip Spam";
        assertEquals("safe: Spam; skip __Spam__", assertMatch(on, regular).highlight(regular));
        String expanded = "İ S.P.A.M!";
        assertEquals("İ __S.P.A.M__!", assertMatch(on, expanded).highlight(expanded));
    }

    @Test
    public void zeroWidthMatchesHaveNoHighlight() {
        TextRules regex = TextRules.filter(yaml("filter: {rules: {blacklist: {regex: ['^']}}}"));
        TextRules.Match hit = assertMatch(regex, "Text");
        assertEquals("regex", hit.method);
        assertEquals("", hit.matchedText());
        assertEquals("Text", hit.highlight("Text"));
    }

    @Test
    public void legacyTermsWorkAndRegexLabelsRemainUnchanged() {
        String config = "filter:\n  smart: {enabled: true}\n  rules:\n";
        TextRules old = TextRules.filter(yaml(config + "    terms: {blacklist: [spam]}"));
        assertEquals("smart", assertMatch(old, "sp4m").method);
        TextRules pairs = TextRules.filter(yaml(config + "    blacklist: [['spam', 'marketing']]"));
        assertNull(pairs.find("sp4m"));
        TextRules.Match labeled = assertMatch(pairs, "Spam");
        assertEquals("marketing", labeled.rule);
        assertEquals("spam", labeled.expression);
    }
}
