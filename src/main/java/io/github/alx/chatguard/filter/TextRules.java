package io.github.alx.chatguard.filter;

import io.github.alx.chatguard.config.YamlFile;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Compiled once per successful load. Literal terms and regular expressions stay distinct. */
public final class TextRules {
    private final List<Pattern> exclusions = new ArrayList<>();
    private final Set<String> terms = new HashSet<>();
    private final BitSet termLengths = new BitSet();
    private final List<Rule> patterns = new ArrayList<>();
    private SmartTerms smart;

    private TextRules(YamlFile config, String whitelist, String legacyWhitelist) {
        Object entries = config.get(whitelist);
        if (entries == null) {
            // Version 5 passed these entries directly to String.replaceAll.
            addExclusions(config, legacyWhitelist);
        } else if (entries instanceof List) {
            addExclusions(config, whitelist);
        } else if (entries instanceof Map) {
            for (String term : config.strings(whitelist + ".terms")) {
                exclusions.add(compile(whitelist, "\\b" + Pattern.quote(term) + "\\b"));
            }
            addExclusions(config, whitelist + ".regex");
        } else {
            throw new IllegalArgumentException("Invalid list in " + whitelist);
        }
    }

    public static TextRules captcha(YamlFile config) {
        return new TextRules(config, "captcha.rules-whitelist", "captcha.whitelist");
    }

    public static TextRules filter(YamlFile config) {
        TextRules rules = new TextRules(config, "filter.rules.whitelist", "filter.rules.terms.whitelist");
        String key = "filter.rules.blacklist";
        Object entries = config.get(key);
        if (entries instanceof List) {
            // The early 7.0.0 format used [regular expression, display label] pairs.
            for (Object entry : (List<?>) entries) {
                if (entry instanceof List && ((List<?>) entry).size() == 2) {
                    List<?> pair = (List<?>) entry;
                    rules.addPattern(key, YamlFile.string(key, pair.get(0)), YamlFile.string(key, pair.get(1)));
                } else {
                    String expression = YamlFile.string(key, entry);
                    rules.addPattern(key, expression, expression);
                }
            }
        } else if (entries instanceof Map || entries == null) {
            // The 6.x README used a different layout from the bundled defaults.
            String termsKey = entries == null ? "filter.rules.terms.blacklist" : key + ".terms";
            String regexKey = entries == null ? "filter.rules.regex" : key + ".regex";
            for (String term : config.strings(termsKey)) {
                String normalized = term.toLowerCase(Locale.ROOT);
                rules.terms.add(normalized);
                rules.termLengths.set(normalized.length());
            }
            for (Object value : config.list(regexKey)) {
                String expression = YamlFile.string(regexKey, value);
                rules.addPattern(regexKey, expression, expression);
            }
        } else {
            throw new IllegalArgumentException("Invalid list in " + key);
        }
        config.requireSection("filter.smart");
        if (config.get("filter.smart") != null) {
            rules.smart = new SmartTerms(config, rules.terms);
        }
        return rules;
    }

    private void addExclusions(YamlFile config, String key) {
        for (Object value : config.list(key)) {
            exclusions.add(compile(key, YamlFile.string(key, value)));
        }
    }

    private void addPattern(String key, String expression, String label) {
        if (label.isEmpty()) {
            throw new IllegalArgumentException("Empty filter entry in " + key);
        }
        patterns.add(new Rule(compile(key, expression), label));
    }

    private static Pattern compile(String key, String expression) {
        // Literal spaces in quoted patterns are meaningful, even at either end.
        if (expression.isEmpty()) {
            throw new IllegalArgumentException("Empty regex in " + key);
        }
        try {
            return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("Invalid regex in " + key + " (" + e.getDescription() + ")");
        }
    }

    public String normalize(String message) {
        String text = message.toLowerCase(Locale.ROOT);
        for (Pattern pattern : exclusions) {
            text = pattern.matcher(text).replaceAll("");
        }
        return text.trim();
    }

    public Match find(String content) {
        if (terms.isEmpty() && patterns.isEmpty()) {
            return null;
        }
        FilteredText input = new FilteredText(content, exclusions);
        String text = input.text;
        if (text.isEmpty()) {
            return null;
        }
        if (!terms.isEmpty()) {
            Match literal = findTerm(input);
            if (literal != null) {
                return literal;
            }
        }
        for (Rule rule : patterns) {
            Matcher matcher = rule.pattern.matcher(text);
            if (matcher.find()) {
                return input.match("regex", rule.label, rule.pattern.pattern(), matcher.start(), matcher.end());
            }
        }
        return smart == null ? null : smart.find(input);
    }

    // Same whitespace as Java's default \\s. Avoid a regex matcher and skip impossible word lengths.
    private Match findTerm(FilteredText input) {
        String text = input.text;
        int start = 0;
        for (int end = 0; end <= text.length(); end++) {
            if (end < text.length()) {
                char c = text.charAt(end);
                if (c != ' ' && (c < '\t' || c > '\r')) {
                    continue;
                }
            }
            if (termLengths.get(end - start)) {
                String word = text.substring(start, end);
                if (terms.contains(word)) {
                    return input.match("term", word, word, start, end);
                }
            }
            start = end + 1;
        }
        return null;
    }

    /** Keep source positions only when a whitelist actually removes characters. */
    static final class FilteredText {
        private final String original;
        private final boolean expanded;
        private int[] positions;
        private final int leading;
        final String text;

        FilteredText(String original, List<Pattern> exclusions) {
            this.original = original;
            String value = original.toLowerCase(Locale.ROOT);
            expanded = value.length() != original.length();
            for (Pattern pattern : exclusions) {
                Matcher matcher = pattern.matcher(value);
                if (!matcher.find()) {
                    continue;
                }
                if (positions == null) {
                    positions = new int[value.length()];
                    for (int i = 0; i < positions.length; i++) {
                        positions[i] = i;
                    }
                }
                value = removeMatches(value, matcher);
            }
            text = value.trim();
            leading = text.length() == value.length() ? 0 : value.indexOf(text);
        }

        private String removeMatches(String value, Matcher matcher) {
            StringBuilder kept = new StringBuilder(value.length());
            int from = 0;
            do {
                System.arraycopy(positions, from, positions, kept.length(), matcher.start() - from);
                kept.append(value, from, matcher.start());
                from = matcher.end();
            } while (matcher.find());
            System.arraycopy(positions, from, positions, kept.length(), value.length() - from);
            return kept.append(value, from, value.length()).toString();
        }

        private int position(int index) {
            return positions == null ? leading + index : positions[leading + index];
        }

        boolean contiguous(int start, int end) {
            return positions == null || position(end - 1) - position(start) == end - start - 1;
        }

        Match match(String method, String rule, String expression, int start, int end) {
            if (start == end) {
                return new Match(method, rule, expression, "", 0);
            }
            int first = originalPosition(position(start));
            int last = originalPosition(position(end - 1)) + 1;
            return new Match(method, rule, expression, original.substring(first, last), first);
        }

        private int originalPosition(int index) {
            if (!expanded) {
                return index;
            }
            // Some Unicode letters expand when lowercased, e.g. capital dotted I.
            int offset = 0;
            for (int i = 0; i < original.length(); i++) {
                offset += String.valueOf(original.charAt(i)).toLowerCase(Locale.ROOT).length();
                if (offset > index) {
                    return i;
                }
            }
            return original.length() - 1;
        }
    }

    private static final class Rule {
        private final Pattern pattern;
        private final String label;

        private Rule(Pattern pattern, String label) {
            this.pattern = pattern;
            this.label = label;
        }
    }

    public static final class Match {
        public final String method;
        public final String rule;
        public final String expression;
        private final String matched;
        private final int start;

        private Match(String method, String rule, String expression, String matched, int start) {
            this.method = method;
            this.rule = rule;
            this.expression = expression;
            this.matched = matched;
            this.start = start;
        }

        public String matchedText() {
            return matched;
        }

        public String highlight(String original) {
            return highlight(original, UnaryOperator.identity());
        }

        public String highlight(String original, UnaryOperator<String> escape) {
            if (matched.isEmpty()) {
                return escape.apply(original);
            }
            int index = start;
            if (!original.regionMatches(true, index, matched, 0, matched.length())) {
                // A notification can include extra text, such as a command prefix.
                index = 0;
                while (index <= original.length() - matched.length()
                        && !original.regionMatches(true, index, matched, 0, matched.length())) {
                    index++;
                }
                if (index > original.length() - matched.length()) {
                    return escape.apply(original);
                }
            }
            int end = index + matched.length();
            return escape.apply(original.substring(0, index)) + "__" + escape.apply(original.substring(index, end))
                    + "__" + escape.apply(original.substring(end));
        }
    }
}
