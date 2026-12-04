package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Every group's chat history.
 *
 * <p>The newest {@link #recentMax} lines of each group stay on this machine, in
 * {@code <dir>/<group>.json}, and are what a player sees when they open the chat. Lines that fall
 * out of that window wait in the same file until there are enough to fill one archive message,
 * then go to the {@link Archive} -- a Discord thread per group -- as a single message holding one
 * line of chat per line of text. One post per few dozen lines keeps far inside Discord's rate
 * limits, and nothing is lost meanwhile: a line leaves this machine only once the post that holds
 * it has been accepted.
 *
 * <p>Scrolling back past the local window reads the archive messages back, newest first, by the
 * ids recorded when they were posted, and keeps the most recent reads in memory.
 */
final class ChatLog {
    private static final Logger LOG = LoggerFactory.getLogger(ChatLog.class);
    private static final Gson GSON = new Gson();

    /** How many lines a history page holds. */
    static final int PAGE = 100;
    /** The most one archive message may hold: Discord allows 2000, and this leaves room. */
    static final int MESSAGE_CHARS = 1900;
    /** A part-filled batch is archived anyway once its oldest line has waited this long. */
    private static final long PARTIAL_AFTER_MILLIS = TimeUnit.HOURS.toMillis(1);
    /** With no archive, how many lines past the window are kept before the oldest are dropped. */
    private static final int UNARCHIVED_MAX = 5000;
    /** How many archive messages are kept in memory once read back. */
    private static final int READ_CACHE = 256;

    /** Where archived lines go: a Discord channel's threads, in practice. */
    interface Archive {
        /** A new thread for a group's archive; returns its id. */
        String createThread(String name) throws IOException;

        /** Posts {@code content} to the thread; returns the message's id. */
        String post(String thread, String content) throws IOException;

        /** The text of a message posted earlier. */
        String read(String thread, String message) throws IOException;
    }

    /** The archive no longer has the thread: a new one is made for what comes next. */
    static final class ThreadGone extends IOException {
        ThreadGone(String message) {
            super(message);
        }
    }

    /** One line of chat. {@code seq} counts up from 1 in each group and orders its history. */
    record Line(long seq, long at, String from, String name, String text) {
        /** {@code seq|at|uuid|name|text}: names and UUIDs hold no bars, and the text comes last. */
        String encode() {
            return seq + "|" + at + "|" + from + "|" + name + "|" + text;
        }

        static Line decode(String raw) {
            String[] p = raw.split("\\|", 5);
            if (p.length < 5) {
                return null;
            }
            try {
                return new Line(Long.parseLong(p[0]), Long.parseLong(p[1]), p[2], p[3], p[4]);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    /** One archive message: its id, and the first and last line it holds. */
    record Batch(String message, long first, long last) {
    }

    /** A page of history, oldest first, and whether anything older is left. */
    record Page(List<Line> lines, boolean more) {
    }

    /** One group's history, as saved. */
    private static final class GroupLog {
        long nextSeq = 1;
        String name = "";
        String thread;
        ArrayDeque<Line> recent = new ArrayDeque<>();
        /** Out of the window and not yet archived, oldest first. */
        ArrayDeque<Line> pending = new ArrayDeque<>();
        /** Archived, oldest first. */
        List<Batch> archived = new ArrayList<>();
    }

    private final Path dir;
    private final Archive archive;
    private final int recentMax;
    private final Map<Long, GroupLog> logs = new HashMap<>();
    private final Set<Long> dirty = new HashSet<>();
    private final Map<String, List<Line>> readCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<Line>> eldest) {
                    return size() > READ_CACHE;
                }
            });
    /** Saves files and posts to the archive, one thing at a time, so posts never race. */
    private final ScheduledExecutorService worker;
    /** Reads the archive back for history requests, off the worker so posting never waits on them. */
    private final ExecutorService readers;
    private boolean saveQueued;
    private boolean flushQueued;

    /**
     * @param dir where each group's file goes, or null to keep everything in memory (tests)
     * @param archive where old lines go, or null to keep them here, up to a limit
     * @param recentMax how many lines of each group stay here
     */
    ChatLog(Path dir, Archive archive, int recentMax) {
        this.dir = dir;
        this.archive = archive;
        this.recentMax = recentMax;
        worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "relay-chat-archive");
            t.setDaemon(true);
            return t;
        });
        readers = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "relay-chat-read");
            t.setDaemon(true);
            return t;
        });
        if (dir != null) {
            load();
        }
        // Part-filled batches that have waited long enough, every few minutes.
        worker.scheduleWithFixedDelay(() -> flush(false), 5, 5, TimeUnit.MINUTES);
    }

    /** Adds a line to the group's history and returns it, numbered and stamped. */
    synchronized Line add(long group, String groupName, UUID from, String name, String text) {
        GroupLog log = logs.computeIfAbsent(group, k -> new GroupLog());
        log.name = groupName;
        Line line = new Line(log.nextSeq++, System.currentTimeMillis(), from.toString(), name, text);
        log.recent.addLast(line);
        while (log.recent.size() > recentMax) {
            log.pending.addLast(log.recent.pollFirst());
        }
        if (archive == null) {
            while (log.pending.size() > UNARCHIVED_MAX) {
                log.pending.pollFirst();
            }
        } else if (fullBatchWaiting(log)) {
            queueFlush();
        }
        markDirty(group);
        return line;
    }

    /** Forgets a group that no longer exists. Its archive is left where it is. */
    synchronized void forget(long group) {
        logs.remove(group);
        dirty.remove(group);
        if (dir != null) {
            try {
                Files.deleteIfExists(file(group));
            } catch (IOException e) {
                LOG.warn("could not delete the chat history of group {}", group, e);
            }
        }
    }

    /**
     * Up to a page of the group's lines older than {@code before} (or the newest, with null),
     * handed to {@code done} on a reader thread: reading the archive back can take a while.
     */
    void page(long group, Long before, Consumer<Page> done) {
        readers.execute(() -> {
            try {
                done.accept(page(group, before));
            } catch (RuntimeException e) {
                LOG.warn("could not read the chat history of group {}", group, e);
                done.accept(new Page(List.of(), false));
            }
        });
    }

    /** The page itself; blocks while archive messages are read back. */
    Page page(long group, Long before) {
        long limit = before != null ? before : Long.MAX_VALUE;
        List<Line> local = new ArrayList<>();
        List<Batch> older;
        String thread;
        synchronized (this) {
            GroupLog log = logs.get(group);
            if (log == null) {
                return new Page(List.of(), false);
            }
            for (Line l : log.pending) {
                if (l.seq() < limit) {
                    local.add(l);
                }
            }
            for (Line l : log.recent) {
                if (l.seq() < limit) {
                    local.add(l);
                }
            }
            older = new ArrayList<>();
            for (Batch b : log.archived) {
                if (b.first() < limit) {
                    older.add(b);
                }
            }
            thread = log.thread;
        }
        // Newest first, from what is here, then from the archive, until the page is full.
        List<Line> out = new ArrayList<>(local.subList(Math.max(0, local.size() - PAGE), local.size()));
        boolean more = local.size() > PAGE;
        int i = older.size() - 1;
        while (!more && out.size() < PAGE && i >= 0) {
            List<Line> lines = new ArrayList<>();
            for (Line l : readBatch(thread, older.get(i))) {
                if (l.seq() < limit) {
                    lines.add(l);
                }
            }
            int room = PAGE - out.size();
            if (lines.size() > room) {
                out.addAll(0, lines.subList(lines.size() - room, lines.size()));
                more = true;
            } else {
                out.addAll(0, lines);
            }
            i--;
        }
        more |= i >= 0;
        return new Page(out, more);
    }

    private List<Line> readBatch(String thread, Batch b) {
        List<Line> cached = readCache.get(b.message());
        if (cached != null) {
            return cached;
        }
        if (archive == null || thread == null) {
            return List.of();
        }
        try {
            List<Line> lines = new ArrayList<>();
            for (String raw : archive.read(thread, b.message()).split("\n")) {
                Line l = Line.decode(raw);
                if (l != null) {
                    lines.add(l);
                }
            }
            readCache.put(b.message(), List.copyOf(lines));
            return lines;
        } catch (IOException e) {
            LOG.warn("could not read archive message {} back", b.message(), e);
            return List.of();
        }
    }

    // ---- archiving ----

    private static boolean fullBatchWaiting(GroupLog log) {
        int chars = 0;
        for (Line l : log.pending) {
            chars += l.encode().length() + 1;
            if (chars > MESSAGE_CHARS) {
                return true;
            }
        }
        return false;
    }

    private void queueFlush() {
        if (!flushQueued) {
            flushQueued = true;
            worker.execute(() -> flush(false));
        }
    }

    /**
     * Posts every full batch waiting, and any part-filled one old enough (or all of them when
     * {@code everything}). Stops at the first failure and tries again
     * on the next round, so nothing is skipped.
     */
    void flush(boolean everything) {
        // One flush at a time, whoever calls it: two at once would post the same lines twice.
        synchronized (flushLock) {
            flushOnce(everything);
        }
    }

    private final Object flushLock = new Object();

    private void flushOnce(boolean everything) {
        synchronized (this) {
            flushQueued = false;
        }
        if (archive == null) {
            return;
        }
        List<Long> groups;
        synchronized (this) {
            groups = new ArrayList<>(logs.keySet());
        }
        for (long group : groups) {
            while (true) {
                String thread;
                String name;
                List<Line> batch = new ArrayList<>();
                synchronized (this) {
                    GroupLog log = logs.get(group);
                    if (log == null || log.pending.isEmpty()) {
                        break;
                    }
                    int chars = 0;
                    boolean full = false;
                    for (Line l : log.pending) {
                        int len = l.encode().length() + 1;
                        if (chars + len > MESSAGE_CHARS && !batch.isEmpty()) {
                            full = true;
                            break;
                        }
                        batch.add(l);
                        chars += len;
                    }
                    boolean old = System.currentTimeMillis() - batch.get(0).at() > PARTIAL_AFTER_MILLIS;
                    if (!full && !old && !everything) {
                        break;
                    }
                    thread = log.thread;
                    name = log.name;
                }
                try {
                    if (thread == null) {
                        thread = archive.createThread(name + " (" + Long.toUnsignedString(group, 36) + ")");
                        synchronized (this) {
                            GroupLog log = logs.get(group);
                            if (log == null) {
                                break;
                            }
                            log.thread = thread;
                            markDirty(group);
                        }
                    }
                    StringBuilder content = new StringBuilder();
                    for (Line l : batch) {
                        content.append(l.encode()).append('\n');
                    }
                    String message = archive.post(thread, content.toString().stripTrailing());
                    readCache.put(message, List.copyOf(batch));
                    synchronized (this) {
                        GroupLog log = logs.get(group);
                        if (log == null) {
                            break;
                        }
                        for (int i = 0; i < batch.size() && !log.pending.isEmpty(); i++) {
                            log.pending.pollFirst();
                        }
                        log.archived.add(new Batch(message, batch.get(0).seq(), batch.get(batch.size() - 1).seq()));
                        markDirty(group);
                    }
                } catch (ThreadGone e) {
                    LOG.warn("the archive thread of group {} is gone; starting a new one", group);
                    synchronized (this) {
                        GroupLog log = logs.get(group);
                        if (log != null) {
                            log.thread = null;
                            markDirty(group);
                        }
                    }
                } catch (IOException e) {
                    LOG.warn("could not archive the chat of group {}; trying again later", group, e);
                    return;
                }
            }
        }
    }

    // ---- storage ----

    private void markDirty(long group) {
        if (dir == null) {
            return;
        }
        dirty.add(group);
        if (!saveQueued) {
            saveQueued = true;
            worker.schedule(this::save, 2, TimeUnit.SECONDS);
        }
    }

    private Path file(long group) {
        return dir.resolve(Long.toUnsignedString(group, 16) + ".json");
    }

    /** Writes each changed group's file: to a temporary file, then renamed over the real one. */
    void save() {
        Map<Long, String> json = new HashMap<>();
        synchronized (this) {
            saveQueued = false;
            for (long group : dirty) {
                GroupLog log = logs.get(group);
                if (log != null) {
                    json.put(group, GSON.toJson(log));
                }
            }
            dirty.clear();
        }
        if (dir == null) {
            return;
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            LOG.error("could not create {}", dir, e);
            return;
        }
        json.forEach((group, text) -> {
            try {
                Path f = file(group);
                Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
                Files.writeString(tmp, text, StandardCharsets.UTF_8);
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                LOG.error("could not save the chat history of group {}", group, e);
            }
        });
    }

    private void load() {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String name = f.getFileName().toString();
                if (!name.endsWith(".json")) {
                    continue;
                }
                try {
                    long group = Long.parseUnsignedLong(name.substring(0, name.length() - 5), 16);
                    GroupLog log = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), GroupLog.class);
                    if (log != null) {
                        if (log.recent == null) log.recent = new ArrayDeque<>();
                        if (log.pending == null) log.pending = new ArrayDeque<>();
                        if (log.archived == null) log.archived = new ArrayList<>();
                        logs.put(group, log);
                    }
                } catch (RuntimeException | IOException e) {
                    LOG.error("could not read chat history {}", f, e);
                }
            }
        } catch (IOException e) {
            LOG.error("could not list {}", dir, e);
        }
    }

    /** Saves what is waiting and stops; for shutdown and tests. */
    void close() {
        save();
        worker.shutdownNow();
        readers.shutdownNow();
    }
}
