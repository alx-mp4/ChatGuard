package io.github.alx.chatguard.moderation;

import java.time.ZonedDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Calendar units preserve the month and year semantics used by Essentials. */
public final class MuteDuration {
    private static final Pattern DURATION = Pattern.compile(
            "(?i)\\s*(?:(\\d{1,4})\\s*y(?:ears?)?\\s*)?(?:(\\d{1,4})\\s*mo(?:nths?)?\\s*)?"
            + "(?:(\\d{1,4})\\s*w(?:eeks?)?\\s*)?(?:(\\d{1,4})\\s*d(?:ays?)?\\s*)?"
            + "(?:(\\d{1,6})\\s*h(?:ours?)?\\s*)?(?:(\\d{1,8})\\s*m(?:in(?:ute)?s?)?\\s*)?"
            + "(?:(\\d{1,9})\\s*s(?:ec(?:ond)?s?)?\\s*)?");
    private final int[] units = new int[7];
    private final String label;

    public MuteDuration(String value) {
        label = value;
        Matcher matcher = DURATION.matcher(value);
        boolean positive = false;
        if (matcher.matches()) {
            for (int i = 0; i < units.length; i++) {
                if (matcher.group(i + 1) != null) {
                    units[i] = Integer.parseInt(matcher.group(i + 1));
                    positive |= units[i] > 0;
                }
            }
        }
        if (!positive) {
            throw new IllegalArgumentException("Invalid auto-mute duration " + value);
        }
    }

    public long expiresAt(ZonedDateTime now) {
        return now.plusYears(units[0]).plusMonths(units[1]).plusWeeks(units[2]).plusDays(units[3])
                .plusHours(units[4]).plusMinutes(units[5]).plusSeconds(units[6]).toInstant().toEpochMilli();
    }

    public static String remaining(long millis) {
        long seconds = 1 + (Math.max(1, millis) - 1) / 1000;
        StringBuilder text = new StringBuilder(24);
        text.append(seconds / 86400).append("d ");
        appendUnit(text, seconds / 3600 % 24, "h ");
        appendUnit(text, seconds / 60 % 60, "m ");
        appendUnit(text, seconds % 60, "s");
        return text.toString();
    }

    private static void appendUnit(StringBuilder text, long amount, String unit) {
        if (amount < 10) {
            text.append('0');
        }
        text.append(amount).append(unit);
    }

    @Override
    public String toString() {
        return label;
    }
}
