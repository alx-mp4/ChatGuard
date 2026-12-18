package io.github.alx.chatguard.filter;

import io.github.alx.chatguard.config.YamlFile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Optional fallback for disguised literal words. Each candidate is scanned without backtracking. */
final class SmartTerms {
    private static final String SUBSTITUTES = "0123456789@$";
    private static final String LETTERS =     "oizeasgtbgas";

    private final Map<Character, List<String>> byInitial = new HashMap<>();
    private final boolean separators;
    private final boolean repeats;
    private final boolean leetspeak;

    SmartTerms(YamlFile config, Set<String> terms) {
        separators = config.flag("filter.smart.separators", true);
        repeats = config.flag("filter.smart.repeated-letters", true);
        leetspeak = config.flag("filter.smart.leetspeak", true);
        int minimum = config.number("filter.smart.minimum-length", 3, 2, 100);
        if (!config.flag("filter.smart.enabled", false) || (!separators && !repeats && !leetspeak)) {
            return;
        }
        for (String term : terms) {
            if (term.length() < minimum || !term.chars().allMatch(Character::isLetter)) {
                continue;
            }
            char initial = term.charAt(0);
            add(initial, term);
            if (leetspeak) {
                for (int i = 0; i < SUBSTITUTES.length(); i++) {
                    char symbol = SUBSTITUTES.charAt(i);
                    if (matches(symbol, initial)) {
                        add(symbol, term);
                    }
                }
            }
        }
        for (List<String> candidates : byInitial.values()) {
            Collections.sort(candidates);
        }
    }

    private void add(char initial, String term) {
        byInitial.computeIfAbsent(initial, key -> new ArrayList<>()).add(term);
    }

    TextRules.Match find(TextRules.FilteredText input) {
        if (byInitial.isEmpty()) {
            return null;
        }
        String text = input.text;
        for (int start = 0; start < text.length(); start++) {
            if (start > 0 && continuesWord(text.charAt(start - 1))) {
                continue;
            }
            List<String> candidates = byInitial.get(text.charAt(start));
            if (candidates == null) {
                continue;
            }
            for (String term : candidates) {
                int end = matchEnd(text, start, term);
                if (end > start && input.contiguous(start, end)) {
                    return input.match("smart", term, term, start, end);
                }
            }
        }
        return null;
    }

    private int matchEnd(String text, int start, String term) {
        int consumed = 1;
        boolean hasLetter = Character.isLetter(text.charAt(start));
        int i = start + 1;
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            // Consume required doubles before treating any extra letters as padding.
            if (consumed < term.length() && matches(c, term.charAt(consumed))) {
                consumed++;
            } else if (!repeats || !matches(c, term.charAt(consumed - 1))) {
                if (consumed == term.length() || !separators || Character.isLetterOrDigit(c)) {
                    break;
                }
                continue;
            }
            hasLetter |= Character.isLetter(c);
        }
        if (consumed != term.length() || !hasLetter || (i < text.length() && continuesWord(text.charAt(i)))) {
            return -1;
        }
        return i;
    }

    private boolean continuesWord(char c) {
        return separators ? Character.isLetterOrDigit(c) : !Character.isWhitespace(c);
    }

    private boolean matches(char c, char expected) {
        if (c == expected) {
            return true;
        }
        if (!leetspeak || Character.isLetter(c)) {
            return false;
        }
        int index = SUBSTITUTES.indexOf(c);
        return index >= 0 && (LETTERS.charAt(index) == expected || c == '1' && expected == 'l');
    }
}
