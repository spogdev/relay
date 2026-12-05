package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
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
 * <p>The newest {@link #recentMax} lines of each group stay on this machine, and are what a player
 * sees when they open the chat. Lines go to the {@link Archive} -- a Discord thread per group --
 * as messages holding one line of chat per line of text: as soon as a full message's worth has
 * fallen out of the local window, and all of what is left once the group has been quiet for
 * {@link #quietMillis}. One post per few dozen lines keeps far inside Discord's rate limits. A line
 * archived while still in the window stays here too, so the chat still opens without asking
 * Discord; it is only dropped from here once it is both archived and out of the window.
 *
 * <p>Nothing is lost to a restart or a crash. Each group is saved as {@code <dir>/<group>.json} a
 * moment after it changes, and every line is also appended to {@code <dir>/<group>.log} the
 * moment it arrives; on start the log is replayed over the saved file, and saving clears it. Lines
 * waiting for the archive are in both, so they go once the relay is back.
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

        /** Every thread this archive has made, open or archived, that is still there. */
        List<String> ownThreads() throws IOException;

        /** Deletes a thread and everything in it; one already gone is not an error. */
        void deleteThread(String thread) throws IOException;
    }

    /** The archive no longer has the thread: a new one is made for what comes next. */
    static final class ThreadGone extends IOException {
        ThreadGone(String message) {
            super(message);
        }
    }

    /**
     * One line of chat. {@code seq} counts up from 1 in each group and orders its history.
     * {@code kind} is null for a message, or what happened for a line the relay wrote itself --
     * {@code invited}, {@code joined}, {@code left} or {@code kicked} -- with {@code from} and
     * {@code name} the player it happened to. {@code color} is that player's ping colour,
     * {@code #rrggbb}, or null if it was not known.
     */
    record Line(long seq, long at, String from, String name, String text, String kind, String color) {
        Line(long seq, long at, String from, String name, String text) {
            this(seq, at, from, name, text, null, null);
        }

        /**
         * {@code seq|at|[kind:]uuid[@color]|name|text}: names, UUIDs, kinds and colours hold no
         * bars, and the text comes last.
         */
        String encode() {
            String who = (kind != null ? kind + ":" : "") + from + (color != null ? "@" + color : "");
            return seq + "|" + at + "|" + who + "|" + name + "|" + text;
        }

        static Line decode(String raw) {
            String[] p = raw.split("\\|", 5);
            if (p.length < 5) {
                return null;
            }
            try {
                String who = p[2];
                String kind = null;
                String color = null;
                int colon = who.indexOf(':');
                if (colon >= 0) {
                    kind = who.substring(0, colon);
                    who = who.substring(colon + 1);
                }
                int at = who.indexOf('@');
                if (at >= 0) {
                    color = who.substring(at + 1);
                    who = who.substring(0, at);
                }
                return new Line(Long.parseLong(p[0]), Long.parseLong(p[1]), who, p[3], p[4], kind, color);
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
        /** The last line the archive holds; every line up to it has been posted. */
        long archivedThrough;
        /** The newest lines, oldest first, archived or not. */
        ArrayDeque<Line> recent = new ArrayDeque<>();
        /** Out of the window and not yet archived, oldest first. */
        ArrayDeque<Line> pending = new ArrayDeque<>();
        /** Archived, oldest first. */
        List<Batch> archived = new ArrayList<>();

        /** Every line not yet archived, oldest first. */
        List<Line> unarchived() {
            List<Line> out = new ArrayList<>(pending);
            for (Line l : recent) {
                if (l.seq() > archivedThrough) {
                    out.add(l);
                }
            }
            return out;
        }

        void append(Line line, int recentMax) {
            recent.addLast(line);
            nextSeq = Math.max(nextSeq, line.seq() + 1);
            while (recent.size() > recentMax) {
                Line old = recent.pollFirst();
                // Already in the archive: nothing more to keep it for.
                if (old.seq() > archivedThrough) {
                    pending.addLast(old);
                }
            }
        }
    }

    private final Path dir;
    private final Archive archive;
    private final int recentMax;
    /** How long a group must go without a message before all of its chat is archived. */
    long quietMillis = TimeUnit.HOURS.toMillis(1);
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
    private final Object flushLock = new Object();
    private boolean saveQueued;
    /**
     * A saved history could not be read at startup. Its thread is then unknown, so the daily sweep
     * would take it for a deleted group's and delete it; it is skipped instead.
     */
    private boolean loadFailed;
    private boolean flushQueued;

    /**
     * @param dir where each group's files go, or null to keep everything in memory (tests)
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
        // Groups gone quiet, every minute; and straight away, for any that went quiet while the
        // relay was down.
        worker.scheduleWithFixedDelay(() -> flush(false), 0, 1, TimeUnit.MINUTES);
        // Deleted groups' threads, once a day; the first a few minutes after starting.
        worker.scheduleWithFixedDelay(this::sweepQuietly, 5, TimeUnit.DAYS.toMinutes(1), TimeUnit.MINUTES);
    }

    /** Adds a line to the group's history and returns it, numbered and stamped. */
    synchronized Line add(long group, String groupName, UUID from, String name, String text) {
        return add(group, groupName, from, name, text, null, null);
    }

    /** Adds a message or, with a {@code kind}, a line about something that happened; see {@link Line}. */
    synchronized Line add(long group, String groupName, UUID from, String name, String text, String kind,
                          String color) {
        GroupLog log = logs.computeIfAbsent(group, k -> new GroupLog());
        log.name = groupName;
        Line line = new Line(log.nextSeq, System.currentTimeMillis(), from.toString(), name, text, kind, color);
        journal(group, line);
        log.append(line, recentMax);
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

    /** Appends the line to the group's journal before anything else, so a crash cannot lose it. */
    private void journal(long group, Line line) {
        if (dir == null) {
            return;
        }
        try {
            Files.createDirectories(dir);
            Files.writeString(journalFile(group), line.encode() + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
        } catch (IOException e) {
            LOG.error("could not journal a chat line of group {}", group, e);
        }
    }

    /**
     * Forgets a group that no longer exists. Its thread in the archive is left for the next
     * {@link #sweep}, which deletes it.
     */
    synchronized void forget(long group) {
        logs.remove(group);
        dirty.remove(group);
        if (dir != null) {
            try {
                Files.deleteIfExists(file(group));
                Files.deleteIfExists(journalFile(group));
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
        List<Batch> older = new ArrayList<>();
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
            // Below everything held here: the archive overlaps the window, and those lines are
            // already in local.
            Line oldestHere = !log.pending.isEmpty() ? log.pending.peekFirst() : log.recent.peekFirst();
            if (oldestHere != null) {
                limit = Math.min(limit, oldestHere.seq());
            }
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
     * Posts every full batch that has fallen out of the window, and everything not yet archived
     * in groups quiet for {@link #quietMillis} (or in every group, when {@code everything}).
     * Stops at the first failure and tries again on the next round, so nothing is skipped.
     */
    void flush(boolean everything) {
        // One flush at a time, whoever calls it: two at once would post the same lines twice.
        synchronized (flushLock) {
            flushOnce(everything);
        }
    }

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
                    if (log == null) {
                        break;
                    }
                    List<Line> waiting = log.unarchived();
                    if (waiting.isEmpty()) {
                        break;
                    }
                    Line newest = waiting.get(waiting.size() - 1);
                    boolean quiet = System.currentTimeMillis() - newest.at() >= quietMillis;
                    // Out of the window alone, unless the whole group is to go.
                    List<Line> candidates = everything || quiet ? waiting : new ArrayList<>(log.pending);
                    int chars = 0;
                    boolean full = false;
                    for (Line l : candidates) {
                        int len = l.encode().length() + 1;
                        if (chars + len > MESSAGE_CHARS && !batch.isEmpty()) {
                            full = true;
                            break;
                        }
                        batch.add(l);
                        chars += len;
                    }
                    if (batch.isEmpty() || (!full && !quiet && !everything)) {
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
                        long last = batch.get(batch.size() - 1).seq();
                        log.archivedThrough = Math.max(log.archivedThrough, last);
                        while (!log.pending.isEmpty() && log.pending.peekFirst().seq() <= last) {
                            log.pending.pollFirst();
                        }
                        log.archived.add(new Batch(message, batch.get(0).seq(), last));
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

    private Path journalFile(long group) {
        return dir.resolve(Long.toUnsignedString(group, 16) + ".log");
    }

    /**
     * Writes each changed group's file -- to a temporary file, then renamed over the real one --
     * and then clears its journal, which the file now covers. Under the lock throughout, so no line
     * can be journalled between the two and lost with the journal.
     */
    synchronized void save() {
        saveQueued = false;
        if (dir == null) {
            dirty.clear();
            return;
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            LOG.error("could not create {}", dir, e);
            return;
        }
        for (long group : List.copyOf(dirty)) {
            GroupLog log = logs.get(group);
            dirty.remove(group);
            if (log == null) {
                continue;
            }
            try {
                Path f = file(group);
                Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
                Files.writeString(tmp, GSON.toJson(log), StandardCharsets.UTF_8);
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                Files.deleteIfExists(journalFile(group));
            } catch (IOException e) {
                // The journal stays, so nothing is lost; the next save tries again.
                dirty.add(group);
                LOG.error("could not save the chat history of group {}", group, e);
            }
        }
    }

    private void load() {
        if (!Files.isDirectory(dir)) {
            return;
        }
        List<Path> journals = new ArrayList<>();
        try (var files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String name = f.getFileName().toString();
                if (name.endsWith(".log")) {
                    journals.add(f);
                }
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
                        if (log.name == null) log.name = "";
                        logs.put(group, log);
                    }
                } catch (RuntimeException | IOException e) {
                    loadFailed = true;
                    LOG.error("could not read chat history {}", f, e);
                }
            }
        } catch (IOException e) {
            loadFailed = true;
            LOG.error("could not list {}", dir, e);
        }
        // Lines that arrived after the last save, on top of it.
        for (Path f : journals) {
            String name = f.getFileName().toString();
            try {
                long group = Long.parseUnsignedLong(name.substring(0, name.length() - 4), 16);
                GroupLog log = logs.computeIfAbsent(group, k -> new GroupLog());
                int replayed = 0;
                for (String raw : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    Line l = Line.decode(raw);
                    if (l != null && l.seq() >= log.nextSeq) {
                        log.append(l, recentMax);
                        replayed++;
                    }
                }
                if (replayed > 0) {
                    LOG.info("recovered {} unsaved chat lines of group {}", replayed, group);
                    dirty.add(group);
                }
            } catch (RuntimeException | IOException e) {
                LOG.error("could not replay chat journal {}", f, e);
            }
        }
        if (!dirty.isEmpty()) {
            save();
        }
    }

    /** Saves what is waiting and stops; for shutdown and tests. */
    /**
     * Deletes every thread of the archive's own that no group here still has, which is what is left
     * of a group once its last member has gone. Holds the flush lock, so no thread is made while
     * the list is taken. Returns how many were deleted.
     */
    int sweep() throws IOException {
        if (archive == null) {
            return 0;
        }
        synchronized (flushLock) {
            Set<String> live = new HashSet<>();
            synchronized (this) {
                if (loadFailed) {
                    LOG.warn("not sweeping the chat archive: a saved history could not be read");
                    return 0;
                }
                for (GroupLog log : logs.values()) {
                    if (log.thread != null) {
                        live.add(log.thread);
                    }
                }
            }
            int deleted = 0;
            for (String thread : archive.ownThreads()) {
                if (!live.contains(thread)) {
                    archive.deleteThread(thread);
                    deleted++;
                }
            }
            if (deleted > 0) {
                LOG.info("deleted {} archive thread(s) of groups that no longer exist", deleted);
            }
            return deleted;
        }
    }

    /** {@link #sweep}, for the worker: a failure is logged, and the next day tries again. */
    private void sweepQuietly() {
        try {
            sweep();
        } catch (IOException | RuntimeException e) {
            LOG.warn("could not sweep the chat archive", e);
        }
    }

    void close() {
        save();
        worker.shutdownNow();
        readers.shutdownNow();
    }
}
