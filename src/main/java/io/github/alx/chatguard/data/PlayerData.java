package io.github.alx.chatguard.data;

import io.github.alx.chatguard.config.CaptchaSettings;
import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.StrikeDecay;
import io.github.alx.chatguard.config.YamlFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/** The server thread owns live values. Each writer receives only the edits since its last batch. */
public final class PlayerData {
    private final Table<Strike> strikes;
    private final Table<String> challenges;
    private final StrikeDecay decay;
    private final LongSupplier clock;
    // At most one timer per nonzero tier, including players who have logged out.
    private final TreeSet<LiveValue<Strike>> timers = new TreeSet<>(Comparator
            .comparingLong((LiveValue<Strike> entry) -> entry.value.due).thenComparing(entry -> entry.name));

    public PlayerData(Path folder) throws IOException {
        this(folder, StrikeDecay.DISABLED);
    }

    public PlayerData(Path folder, StrikeDecay decay) throws IOException {
        this(folder, decay, System::currentTimeMillis);
    }

    PlayerData(Path folder, StrikeDecay decay, LongSupplier clock) throws IOException {
        this.decay = decay;
        this.clock = clock;
        Files.createDirectories(folder);
        strikes = new Table<>(folder.resolve("strikes.yml"), Strike::encode);
        challenges = new Table<>(folder.resolve("captchas.yml"), code -> code);
        boolean duplicateStrikes = false;
        boolean savedTimers = false;
        for (Map.Entry<?, ?> entry : strikes.read().entrySet()) {
            Strike value = Strike.read(entry.getValue(), decay);
            savedTimers |= value.timed();
            duplicateStrikes |= strikes.load(entry.getKey(), value);
        }
        for (Map.Entry<?, ?> entry : challenges.read().entrySet()) {
            String code = YamlFile.string("CAPTCHA", entry.getValue());
            if (code.length() > 100 || CaptchaSettings.isInvalidChatInput(code)) {
                throw new IOException("Unusable code in captchas.yml");
            }
            if (challenges.load(entry.getKey(), code)) {
                throw new IOException("Duplicate player in captchas.yml");
            }
        }
        if (duplicateStrikes) {
            // Legacy /cg strike could write the command's spelling as a second key.
            // Preserve the original file and first spelling, applying the last tier in file order.
            Path backup = Files.createTempFile(folder, "strikes-", ".yml.bak");
            Files.copy(strikes.file, backup, StandardCopyOption.REPLACE_EXISTING);
            YamlFile.save(strikes.file, strikes.mirror);
            Logger.getLogger(PlayerData.class.getName()).warning("[ChatGuard] Merged case variants in strikes.yml"
                    + " using the last tier for each name. Original saved to " + backup.getFileName());
        }
        if (decay.enabled || savedTimers) {
            initializeTimers();
        }
    }

    private void initializeTimers() {
        long now = clock.getAsLong();
        for (LiveValue<Strike> entry : strikes.byName.values()) {
            Strike strike = entry.value;
            if (strike.tier == 0) {
                continue;
            }
            if (strike.timed() != decay.enabled) {
                // Legacy tiers start now. Disabling decay removes timers, preserving the current tier.
                replaceStrike(entry.name, Strike.start(strike.tier, now, decay));
            } else if (strike.timed()) {
                timers.add(entry);
            }
        }
        expireDue(now);
    }

    public void register(String player) {
        if (!known(player)) {
            setStrike(player, 0);
        }
    }

    public boolean known(String player) {
        return strikes.get(player) != null;
    }

    /** Returns the first recorded spelling, or null if the player is unknown. */
    public String storedName(String player) {
        LiveValue<Strike> entry = strikes.entry(player);
        return entry == null ? null : entry.name;
    }

    public int strike(String player) {
        LiveValue<Strike> entry = strikes.entry(player);
        if (entry == null) {
            return 0;
        }
        if (entry.value.timed()) {
            expire(entry, clock.getAsLong());
        }
        return entry.value.tier;
    }

    public void setStrike(String player, int tier) {
        if (tier < 0 || tier > Settings.MAX_STRIKE) {
            throw new IllegalArgumentException("Strike tier must be between 0 and " + Settings.MAX_STRIKE);
        }
        long now = decay.enabled && tier > 0 ? clock.getAsLong() : 0;
        replaceStrike(player, Strike.start(tier, now, decay));
    }

    private void replaceStrike(String player, Strike strike) {
        LiveValue<Strike> entry = strikes.entry(player);
        // Remove before changing the sort key. A repeat offense replaces the old deadline.
        if (entry != null && entry.value.timed()) {
            timers.remove(entry);
        }
        strikes.set(player, strike);
        if (strike.timed()) {
            timers.add(strikes.entry(player));
        }
    }

    private void expire(LiveValue<Strike> entry, long now) {
        Strike strike = entry.value;
        // Advance from the previous deadline to retain partial intervals across downtime.
        while (strike.timed() && strike.due <= now) {
            strike = Strike.start(strike.tier - 1, strike.due, decay);
        }
        if (strike != entry.value) {
            replaceStrike(entry.name, strike);
        }
    }

    private void expireDue(long now) {
        while (!timers.isEmpty()) {
            LiveValue<Strike> next = timers.first();
            if (next.value.due > now) {
                return;
            }
            expire(next, now);
        }
    }

    public String challenge(String player) {
        return challenges.get(player);
    }

    public void setChallenge(String player, String code) {
        challenges.set(player, code);
    }

    public void saveChanges(ExecutorService writer) throws IOException {
        if (!timers.isEmpty()) {
            expireDue(clock.getAsLong());
        }
        try {
            strikes.saveChanges(writer);
        } finally {
            challenges.saveChanges(writer);
        }
    }

    /** A reload can retry later without waiting on the server thread for an in-flight write. */
    public boolean flushForReload() throws IOException {
        if (strikes.writing() || challenges.writing()) {
            return false;
        }
        flush();
        return true;
    }

    public void flush() throws IOException {
        if (!timers.isEmpty()) {
            expireDue(clock.getAsLong());
        }
        try {
            strikes.flush();
        } finally {
            challenges.flush();
        }
    }

    private static final class LiveValue<T> {
        private final String name;
        private T value;

        private LiveValue(String name, T value) {
            this.name = name;
            this.value = value;
        }
    }

    private static final class Table<T> {
        private final Path file;
        private final Function<T, Object> encode;
        private final Map<String, LiveValue<T>> byName = new HashMap<>();
        private Map<String, T> edits = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        // After load only the writer touches this ordered, original-case copy. A flush
        // takes ownership back by joining the previous task before applying final edits.
        private final Map<String, Object> mirror = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private Future<Void> pending;
        private boolean retry;

        private Table(Path file, Function<T, Object> encode) {
            this.file = file;
            this.encode = encode;
        }

        private Map<?, ?> read() throws IOException {
            if (Files.notExists(file)) {
                Files.createFile(file);
                return Collections.emptyMap();
            }
            return YamlFile.readExisting(file);
        }

        private boolean load(Object key, T value) throws IOException {
            if (!(key instanceof String) || ((String) key).isEmpty()) {
                throw new IOException("Invalid player name in " + file.getFileName());
            }
            String name = (String) key;
            boolean duplicate = replace(name, value) != null;
            boolean duplicateInMirror = mirror.put(name, encode.apply(value)) != null;
            if (duplicateInMirror != duplicate) {
                throw new IOException("Ambiguous player name in " + file.getFileName());
            }
            return duplicate;
        }

        private LiveValue<T> entry(String name) {
            return byName.isEmpty() ? null : byName.get(name.toLowerCase(Locale.ROOT));
        }

        private T get(String name) {
            LiveValue<T> entry = entry(name);
            return entry == null ? null : entry.value;
        }

        private T replace(String key, T value) {
            String id = key.toLowerCase(Locale.ROOT);
            if (value == null) {
                LiveValue<T> removed = byName.remove(id);
                return removed == null ? null : removed.value;
            }
            LiveValue<T> entry = byName.get(id);
            if (entry == null) {
                byName.put(id, new LiveValue<>(key, value));
                return null;
            }
            T previous = entry.value;
            entry.value = value;
            return previous;
        }

        private void set(String key, T value) {
            T previous = replace(key, value);
            if (!Objects.equals(value, previous)) {
                edits.put(key, value); // null represents a deletion, including an answered CAPTCHA.
            }
        }

        private boolean writing() {
            return pending != null && !pending.isDone();
        }

        private void saveChanges(ExecutorService writer) throws IOException {
            if (writing()) {
                return;
            }
            finishWrite(false);
            if (edits.isEmpty() && !retry) {
                return;
            }
            Map<String, T> batch = edits;
            try {
                pending = writer.submit(() -> {
                    write(batch);
                    return null;
                });
            } catch (RejectedExecutionException e) {
                // Keep the entire batch for the next tick or shutdown.
                throw new IOException("Could not queue " + file.getFileName(), e);
            }
            edits = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            retry = false;
        }

        private void write(Map<String, T> batch) throws IOException {
            for (Map.Entry<String, T> edit : batch.entrySet()) {
                if (edit.getValue() == null) {
                    mirror.remove(edit.getKey());
                } else {
                    mirror.put(edit.getKey(), encode.apply(edit.getValue()));
                }
            }
            // A failed atomic replacement leaves the applied edits in the mirror for retry.
            YamlFile.save(file, mirror);
        }

        private void finishWrite(boolean retrySynchronously) throws IOException {
            if (pending == null) {
                return;
            }
            try {
                pending.get();
                pending = null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted writing " + file.getFileName(), e);
            } catch (ExecutionException e) {
                pending = null;
                retry = true;
                if (!retrySynchronously) {
                    throw new IOException("Could not save " + file.getFileName(), e.getCause());
                }
            }
        }

        private void flush() throws IOException {
            // Reload and shutdown have no guaranteed next tick to retry a failed write.
            finishWrite(true);
            if (retry || !edits.isEmpty()) {
                write(edits);
                edits.clear();
                retry = false;
            }
        }
    }
}
