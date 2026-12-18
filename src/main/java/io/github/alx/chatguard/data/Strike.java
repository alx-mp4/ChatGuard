package io.github.alx.chatguard.data;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.StrikeDecay;
import io.github.alx.chatguard.config.YamlFile;

import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable so an asynchronous save always writes the tier and its clock together. */
final class Strike {
    private static final long NO_TIMER = -1;
    private static final long LAST_TIMESTAMP = 253402300799999L; // End of year 9999 UTC.
    // Most registered players have tier zero. Untimed tiers are immutable and shared.
    private static final Strike[] UNTIMED = new Strike[Settings.MAX_STRIKE + 1];
    static {
        for (int tier = 0; tier < UNTIMED.length; tier++) {
            UNTIMED[tier] = new Strike(tier, NO_TIMER, NO_TIMER);
        }
    }

    final int tier;
    private final long since;
    final long due;

    private Strike(int tier, long since, long due) {
        this.tier = tier;
        this.since = since;
        this.due = due;
    }

    static Strike start(int tier, long now, StrikeDecay decay) {
        return tier > 0 && decay.enabled ? new Strike(tier, now, decay.nextAfter(now)) : UNTIMED[tier];
    }

    static Strike read(Object raw, StrikeDecay decay) {
        if (!(raw instanceof Map)) {
            int tier = YamlFile.integer("Strike tier", raw, 0, Settings.MAX_STRIKE);
            return UNTIMED[tier];
        }
        Map<?, ?> record = (Map<?, ?>) raw;
        int tier = YamlFile.integer("Strike tier", record.get("tier"), 1, Settings.MAX_STRIKE);
        Object timestamp = record.get("since");
        if (record.size() != 2 || !(timestamp instanceof Long || timestamp instanceof Integer)) {
            throw new IllegalArgumentException("Expected tier and since (Unix milliseconds) in strikes.yml");
        }
        long since = ((Number) timestamp).longValue();
        if (since < 0 || since > LAST_TIMESTAMP) {
            throw new IllegalArgumentException("Invalid strike timestamp in strikes.yml");
        }
        return new Strike(tier, since, decay.enabled ? decay.nextAfter(since) : NO_TIMER);
    }

    Object encode() {
        if (since == NO_TIMER) {
            return tier;
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("tier", tier);
        record.put("since", since);
        return record;
    }

    boolean timed() {
        return since != NO_TIMER;
    }
}
