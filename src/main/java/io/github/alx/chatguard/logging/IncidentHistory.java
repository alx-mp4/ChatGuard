package io.github.alx.chatguard.logging;

import io.github.alx.chatguard.config.Settings;
import io.github.alx.chatguard.config.YamlFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Logger;

/** Bounded, newest-first records shared across reloads. No connection or challenge secrets are stored. */
public final class IncidentHistory {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private final Path file;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private boolean loaded;
    private boolean dirty;
    private boolean pending;

    public IncidentHistory(Path file) {
        this.file = file;
    }

    public synchronized void configure(Settings settings) throws IOException {
        if (!settings.historyEnabled) {
            return;
        }
        if (!loaded && Files.exists(file)) {
            Deque<Entry> restored = new ArrayDeque<>();
            for (Map.Entry<?, ?> row : YamlFile.readExisting(file).entrySet()) {
                if (!(row.getKey() instanceof String) || !(row.getValue() instanceof Map)) {
                    throw new IOException("Malformed entry in history.yml");
                }
                Map<?, ?> fields = (Map<?, ?>) row.getValue();
                restored.addLast(new Entry((String) row.getKey(), field(fields, "time"), field(fields, "player"),
                        field(fields, "type"), field(fields, "summary"), field(fields, "content")));
            }
            entries.addAll(restored);
        }
        loaded = true;
        trim(settings.historyLimit);
    }

    private static String field(Map<?, ?> fields, String key) {
        return YamlFile.string("history.yml " + key, fields.get(key));
    }

    Incident record(Incident incident, Settings settings) {
        String summary = incident.summary == null ? "Name rejected" : incident.summary;
        String content = settings.historyContent && incident.type != Incident.Type.NAME ? incident.content : "";
        String id = add(incident.name, incident.type.title, summary, content,
                Instant.ofEpochSecond(incident.time), settings.historyLimit);
        return incident.withId(id);
    }

    public String recordStrike(String player, String actor, int from, int to, Settings settings) {
        return add(player, "Strike", "S" + from + " -> S" + to + " by " + actor, "",
                Instant.now(), settings.historyLimit);
    }

    private synchronized String add(String name, String type, String summary, String content, Instant time, int limit) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        entries.addFirst(new Entry(id, DATE.format(time), name, type, summary, content));
        dirty = true;
        trim(limit);
        return id;
    }

    private void trim(int limit) {
        while (entries.size() > limit) {
            entries.removeLast();
            dirty = true;
        }
    }

    public List<Entry> recent(String name) {
        return page(name, 1, Integer.MAX_VALUE).entries;
    }

    /** Count all matches but only copy the requested page while holding the history lock. */
    public synchronized Page page(String name, int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page and size must be positive");
        }
        long offset = (long) (page - 1) * size;
        int matches = 0;
        String player = name;
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.player.equalsIgnoreCase(name)) {
                if (matches == 0) {
                    player = entry.player;
                }
                if (matches >= offset && result.size() < size) {
                    result.add(entry);
                }
                matches++;
            }
        }
        return new Page(player, matches == 0 ? 0 : 1 + (matches - 1) / size, result);
    }

    public static final class Page {
        public final String player;
        public final int totalPages;
        public final List<Entry> entries;

        private Page(String player, int totalPages, List<Entry> entries) {
            this.player = player;
            this.totalPages = totalPages;
            this.entries = entries;
        }
    }

    public synchronized void saveChanges(ExecutorService storage, Logger logger) {
        if (!dirty || pending) {
            return;
        }
        pending = true;
        try {
            storage.execute(() -> {
                try {
                    flush();
                } catch (IOException e) {
                    logger.warning("[ChatGuard] Failed to save history.yml. Retrying on the next save.");
                } finally {
                    synchronized (IncidentHistory.this) {
                        pending = false;
                    }
                }
            });
        } catch (RejectedExecutionException full) {
            pending = false;
            logger.warning("[ChatGuard] Storage queue full. Retrying history.yml on the next save.");
        }
    }

    /** Called on the serial storage worker. Hold the lock only while taking a snapshot. */
    public void flush() throws IOException {
        Entry[] snapshot;
        synchronized (this) {
            if (!dirty) {
                return;
            }
            snapshot = entries.toArray(new Entry[0]);
            dirty = false;
        }
        try {
            Map<String, Map<String, String>> rows = new LinkedHashMap<>();
            for (Entry entry : snapshot) {
                Map<String, String> row = new LinkedHashMap<>();
                row.put("time", entry.time);
                row.put("player", entry.player);
                row.put("type", entry.type);
                row.put("summary", entry.summary);
                row.put("content", entry.content);
                rows.put(entry.id, row);
            }
            YamlFile.save(file, rows);
        } catch (IOException | RuntimeException e) {
            synchronized (this) {
                dirty = true;
            }
            throw e;
        }
    }

    public static final class Entry {
        public final String id;
        public final String time;
        public final String player;
        public final String type;
        public final String summary;
        public final String content;

        private Entry(String id, String time, String player, String type, String summary, String content) {
            this.id = id;
            this.time = time;
            this.player = player;
            this.type = type;
            this.summary = summary;
            this.content = content;
        }
    }
}
