package io.github.alx.chatguard.logging;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Encode data before adding our own Markdown. JSON escaping is a separate, later step. */
final class DiscordText {
    private static final int FIELD_LENGTH = 1024;
    private static final String SPECIAL = "\\|*_`~<>[]";
    private static final int MAX_PARTS = 4;
    // Collect complete literals including mixed IPv6/IPv4 spellings. Validate their bytes below.
    private static final Pattern IP_TOKEN = Pattern.compile(
            "(?:[0-9a-fA-F]{0,4}:){2,9}[0-9a-fA-F]*(?:(?:\\.[0-9]{1,3}){3})?(?:%[0-9a-zA-Z_-]+)?"
            + "|(?<![0-9])(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?![0-9])");
    private static final String HIDDEN_IP = "[hidden IP]";

    private DiscordText() {
    }

    static String evidence(Incident incident, boolean censor) {
        String text = incident.content;
        if (censor && incident.address != null) {
            // Hide echoed addresses before underlining so Markdown cannot split an address.
            text = hideAddress(text, incident.address);
        }
        return incident.match == null ? literal(text) : incident.match.highlight(text, DiscordText::literal);
    }

    private static String hideAddress(String text, String address) {
        if (text.indexOf('.') < 0 && text.indexOf(':') == text.lastIndexOf(':')) {
            return text;
        }
        Matcher tokens = IP_TOKEN.matcher(text);
        if (!tokens.find()) {
            return text;
        }
        InetAddress player = numericAddress(address);
        if (player == null) {
            return text;
        }
        StringBuffer result = new StringBuffer(text.length());
        do {
            String token = tokens.group();
            InetAddress candidate = numericAddress(token);
            if (player.equals(candidate)) {
                tokens.appendReplacement(result, HIDDEN_IP);
            } else if (candidate == null || (tokens.start() > 0 && Character.isLetter(text.charAt(tokens.start() - 1)))) {
                // A label such as "ip:2001:db8::1" can contribute its colon to the token.
                int start = token.indexOf(':') + 1;
                if (start > 0 && player.equals(numericAddress(token.substring(start)))) {
                    tokens.appendReplacement(result, token.substring(0, start) + HIDDEN_IP);
                }
            }
        } while (tokens.find());
        return result.length() == 0 ? text : tokens.appendTail(result).toString();
    }

    private static InetAddress numericAddress(String token) {
        // Strip interface scopes and force numeric parsing to avoid DNS. Java returns
        // an IPv4 address for an IPv4-mapped IPv6 literal, including its hex spelling.
        int scope = token.indexOf('%');
        if (scope >= 0) {
            token = token.substring(0, scope);
        }
        try {
            return InetAddress.getByName(token.indexOf(':') < 0 ? "::ffff:" + token : token);
        } catch (UnknownHostException malformed) {
            return null;
        }
    }

    static String literal(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // Discord parses headings and lists even inside a block quote.
            if (c == '#' || c == '@' || (i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1))
                    && (c == '-' || c == '+' || (c == '.' && i > 0 && Character.isDigit(text.charAt(i - 1)))))) {
                escaped.append('\\');
            }
            append(escaped, c);
        }
        return escaped.toString();
    }

    static String fieldValue(String value) {
        if (value.isEmpty()) {
            return "-";
        }
        return value.length() > FIELD_LENGTH ? value.substring(0, FIELD_LENGTH) : value;
    }

    static List<String> sensitive(String value, boolean censor) {
        List<String> parts = new ArrayList<>(1);
        String delimiter = censor ? "||" : "";
        // Keep enough room for both delimiters, a possible escaped character, and the final ellipsis.
        int limit = FIELD_LENGTH - 2 * delimiter.length() - 4;
        StringBuilder part = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            if (part.length() >= limit && !Character.isLowSurrogate(value.charAt(i))) {
                if (parts.size() == MAX_PARTS - 1) {
                    part.append('…');
                    break;
                }
                parts.add(wrap(part, delimiter));
                part.setLength(0);
            }
            append(part, value.charAt(i));
        }
        parts.add(wrap(part, delimiter));
        return parts;
    }

    private static String wrap(StringBuilder part, String delimiter) {
        // Keep a trailing regex alternative separate from the closing spoiler marker.
        if (!delimiter.isEmpty() && part.length() > 0 && part.charAt(part.length() - 1) == '|') {
            part.append('\u200B');
        }
        return delimiter + part + delimiter;
    }

    private static void append(StringBuilder out, char c) {
        // A Discord spoiler cannot span lines, even inside a regex with the COMMENTS flag.
        if (c == '\u0085' || c == '\u2028' || c == '\u2029') {
            out.append(' ');
        } else if (c == '\n' || c == '\r' || c == '\t') {
            out.append("\\\\").append(c == '\n' ? 'n' : c == '\r' ? 'r' : 't');
        } else {
            if (SPECIAL.indexOf(c) >= 0) {
                out.append('\\');
            }
            out.append(c);
        }
    }
}
