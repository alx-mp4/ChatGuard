package io.github.alx.chatguard.config;

import io.github.alx.chatguard.filter.TextRules;
import io.github.alx.chatguard.moderation.MuteDuration;
import io.github.alx.chatguard.player.Messages;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Immutable settings shared by listeners until the next successful reload. */
public final class Settings {
    public static final int MAX_STRIKE = 5;
    public final boolean audio;
    public final boolean checkUpdates;
    public final boolean chatFilter;
    public final boolean signFilter;
    public final boolean nameFilter;
    public final boolean warnFilter;
    public final boolean warnSpam;
    public final boolean logConsole;
    public final boolean logFile;
    public final boolean autoMute;
    public final TextRules filter;
    public final StrikeDecay strikeDecay;
    public final CapsSettings caps;
    public final CaptchaSettings captcha;
    public final Messages messages;
    public final boolean historyEnabled;
    public final boolean historyContent;
    public final int historyLimit;
    public final int historyPageSize;
    private final int[] chatDelays;
    private final int[] commandDelays;
    private final Set<String> allowedCommands = new HashSet<>();
    private final MuteDuration[] muteDurations = new MuteDuration[MAX_STRIKE + 1];

    public Settings(YamlFile config) {
        this(config, Messages.defaults());
    }

    public static Settings load(Path directory) throws IOException {
        YamlFile config = YamlFile.load(directory.resolve("config.yml"));
        return new Settings(config, Messages.load(directory, config));
    }

    public Settings(YamlFile config, Messages messages) {
        this.messages = messages;
        config.requireSection("history");
        historyEnabled = config.flag("history.enabled", true);
        historyContent = config.flag("history.include-content", true);
        historyLimit = config.number("history.max-entries", 1000, 1, 10000);
        historyPageSize = config.number("history.page-size", 5, 1, 10);
        audio = config.flag("miscellaneous.audio-cues", true);
        checkUpdates = config.flag("miscellaneous.check-updates", true);
        chatFilter = config.flag("filter.enabled.chat", true);
        signFilter = config.flag("filter.enabled.sign", true);
        nameFilter = config.flag("filter.enabled.name", true);
        warnFilter = config.flag("filter.warn-player", true);
        warnSpam = config.flag("spam-prevention.warn-player", true);
        logConsole = config.flag("filter.log.console", true);
        logFile = config.flag("filter.log.local-file", true);
        autoMute = config.flag(muteKey(config, "enabled"), true);
        filter = TextRules.filter(config);
        strikeDecay = new StrikeDecay(config);
        caps = new CapsSettings(config);
        captcha = new CaptchaSettings(config);
        chatDelays = delays(config, "chat");
        commandDelays = delays(config, "command");
        for (String command : config.strings("spam-prevention.rules-whitelist.command")) {
            allowedCommands.add(command.toLowerCase(Locale.ROOT));
        }
        String[] defaults = {"30m", "1h", "2h", "4h", "8h", "24h"};
        String durationKey = muteKey(config, "duration");
        List<?> durations = tiers(config, durationKey);
        for (int i = 0; i <= MAX_STRIKE; i++) {
            muteDurations[i] = new MuteDuration(durations.isEmpty() ? defaults[i]
                    : YamlFile.string(durationKey, durations.get(i)));
        }
    }

    private static String muteKey(YamlFile config, String property) {
        String key = "filter.auto-mute." + property;
        return config.get(key) == null ? "filter.essentials-mute." + property : key;
    }

    private static List<?> tiers(YamlFile config, String key) {
        Object raw = config.get(key);
        if (raw instanceof Map) {
            // Version 5 stored the same six values by tier, in arbitrary YAML order.
            Map<?, ?> byTier = (Map<?, ?>) raw;
            List<Object> ordered = new ArrayList<>(MAX_STRIKE + 1);
            for (int tier = 0; tier <= MAX_STRIKE; tier++) {
                Object value = byTier.get("s" + tier);
                if (value == null || byTier.size() != MAX_STRIKE + 1) {
                    throw new IllegalArgumentException(key + " needs the six keys s0 through s5");
                }
                ordered.add(value);
            }
            return ordered;
        }
        List<?> values = config.list(key);
        if (raw != null && values.size() != MAX_STRIKE + 1) {
            throw new IllegalArgumentException(key + " needs six entries for strike tiers 0-5");
        }
        return values;
    }

    private static int[] delays(YamlFile config, String channel) {
        String key = "spam-prevention.cooldown-ms." + channel;
        List<?> values = tiers(config, key);
        int[] delays = new int[MAX_STRIKE + 1];
        boolean enabled = config.flag("spam-prevention.enabled." + channel, true);
        for (int i = 0; i <= MAX_STRIKE; i++) {
            int millis = values.isEmpty() ? (i + 1) * 1000
                    : YamlFile.integer(key, values.get(i), 0, Integer.MAX_VALUE);
            delays[i] = enabled ? millis : 0;
        }
        return delays;
    }

    public int cooldown(boolean command, int tier) {
        return (command ? commandDelays : chatDelays)[tier];
    }

    public MuteDuration muteDuration(int tier) {
        return muteDurations[tier];
    }

    public boolean allowsCommand(String message) {
        if (allowedCommands.isEmpty() || !message.startsWith("/") || message.length() < 2) {
            return false;
        }
        int end = message.indexOf(' ');
        return allowedCommands.contains(message.substring(1, end < 0 ? message.length() : end).toLowerCase(Locale.ROOT));
    }
}
