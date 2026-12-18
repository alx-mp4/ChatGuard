package io.github.alx.chatguard.config;

import io.github.alx.chatguard.moderation.MuteDuration;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;

/** Calendar intervals use UTC so server timezone changes cannot shorten a clean period. */
public final class StrikeDecay {
    public static final StrikeDecay DISABLED = new StrikeDecay(new YamlFile(Collections.emptyMap()));

    public final boolean enabled;
    private final MuteDuration interval;

    public StrikeDecay(YamlFile config) {
        config.requireSection("filter.strike-decay");
        enabled = config.flag("filter.strike-decay.enabled", false);
        String duration = config.text("filter.strike-decay.interval", "7d");
        try {
            interval = new MuteDuration(duration);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("filter.strike-decay.interval must be a positive duration such as 7d");
        }
    }

    public long nextAfter(long startMillis) {
        return interval.expiresAt(Instant.ofEpochMilli(startMillis).atZone(ZoneOffset.UTC));
    }
}
