package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.filter.TextRules;

/** Immutable snapshot. Log writers never access live Bukkit objects. */
public final class Incident {
    public enum Type {
        CHAT("chat", "Chat Filter", "Chat message blocked"),
        SIGN("sign", "Sign Filter", "Sign edit blocked"),
        NAME("name", "Name Filter", "Username rejected"),
        CAPTCHA("captcha", "CAPTCHA Trigger", "Verification required");

        final String key;
        final String title;
        final String embedTitle;

        Type(String key, String title, String embedTitle) {
            this.key = key;
            this.title = title;
            this.embedTitle = embedTitle;
        }
    }

    /** A mute is included only when the server actually applied it. */
    public static final class Penalty {
        final int from;
        final int to;
        final String mute;

        public Penalty(int from, int to, String mute) {
            this.from = from;
            this.to = to;
            this.mute = mute;
        }

        private String summary() {
            String strikes = from == to ? "S" + from + " (max)" : "S" + from + " -> S" + to;
            return mute == null ? strikes : strikes + " | Muted for " + mute;
        }
    }

    final Type type;
    final String id;
    final String name;
    final String address;
    final String content;
    final TextRules.Match match;
    final Penalty penalty;
    final int repetitions;
    final String summary;
    final String code;
    final long time;

    private Incident(Type type, String name, String address, String content, TextRules.Match match,
                     Penalty penalty, int repetitions, String summary, String code, String id, long time) {
        this.id = id;
        this.time = time;
        this.type = type;
        this.name = singleLine(name);
        this.address = address == null || address.isEmpty() ? null : singleLine(address);
        this.content = singleLine(content);
        this.match = match;
        this.penalty = penalty;
        this.repetitions = repetitions;
        this.summary = summary;
        this.code = code;
    }

    public static Incident filter(Type type, String name, String address, String content,
                                  TextRules.Match match, String summary) {
        return new Incident(type, name, address, content, match, null, 0, summary, null, null,
                System.currentTimeMillis() / 1000);
    }

    public static Incident penalized(Type type, String name, String address, String content,
                                     TextRules.Match match, Penalty penalty) {
        return new Incident(type, name, address, content, match, penalty, 0, penalty.summary(), null, null,
                System.currentTimeMillis() / 1000);
    }

    public static Incident captcha(String name, String address, String content, int threshold, String code) {
        return new Incident(Type.CAPTCHA, name, address, content, null, null, threshold,
                "Repeated message (" + threshold + "x)", code, null, System.currentTimeMillis() / 1000);
    }

    Incident withId(String id) {
        return new Incident(type, name, address, content, match, penalty, repetitions, summary, code, id, time);
    }

    private static String singleLine(String text) {
        return text.replace('\r', ' ').replace('\n', ' ');
    }
}
