package dev.spog.teamlocator.relay;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Chat history: the window kept here, batches to the archive, and pages read back across both. */
class ChatLogTest {
    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());

    @TempDir
    Path dir;

    /** An archive in memory, counting its posts. */
    static final class FakeArchive implements ChatLog.Archive {
        final Map<String, String> messages = new LinkedHashMap<>();
        int threads;
        int reads;

        final java.util.Set<String> live = new java.util.LinkedHashSet<>();

        @Override
        public String createThread(String name) {
            String id = "t" + ++threads;
            live.add(id);
            return id;
        }

        @Override
        public List<String> ownThreads() {
            return List.copyOf(live);
        }

        @Override
        public void deleteThread(String thread) {
            live.remove(thread);
        }

        @Override
        public String post(String thread, String content) {
            assertTrue(content.length() <= 2000, "a post fits in a Discord message");
            String id = "m" + messages.size();
            messages.put(id, content);
            return id;
        }

        @Override
        public String read(String thread, String message) throws IOException {
            reads++;
            String content = messages.get(message);
            if (content == null) {
                throw new IOException("no such message");
            }
            return content;
        }
    }

    private static String text(int i) {
        // Long enough that a batch holds a handful, so several posts are needed.
        return "message " + i + " " + "x".repeat(200);
    }

    @Test
    void oldLinesGoToTheArchiveInFullBatchesAndReadBackInOrder() {
        FakeArchive archive = new FakeArchive();
        ChatLog log = new ChatLog(null, archive, 10);
        for (int i = 1; i <= 60; i++) {
            log.add(1, "Base", ALICE, "alice", text(i));
        }
        log.flush(false);
        assertEquals(1, archive.threads, "one thread for the group");
        assertFalse(archive.messages.isEmpty(), "full batches were posted");
        int archivedLines = 0;
        for (String m : archive.messages.values()) {
            archivedLines += m.split("\n").length;
            assertTrue(m.split("\n").length > 1, "each post holds several lines");
        }
        assertTrue(archivedLines < 50, "a part-filled batch waits, got " + archivedLines);

        ChatLog.Page newest = log.page(1, null);
        assertEquals(60, newest.lines().size(), "a page reaches back across the archive");
        assertEquals(1, newest.lines().get(0).seq());
        assertEquals(60, newest.lines().get(59).seq());
        assertFalse(newest.more());

        ChatLog.Page older = log.page(1, 20L);
        assertEquals(19, older.lines().size());
        assertEquals(19, older.lines().get(18).seq());
    }

    @Test
    void pagesStopAtAHundredAndSayThereIsMore() {
        FakeArchive archive = new FakeArchive();
        ChatLog log = new ChatLog(null, archive, 10);
        for (int i = 1; i <= 250; i++) {
            log.add(1, "Base", ALICE, "alice", text(i));
        }
        log.flush(true);
        ChatLog.Page first = log.page(1, null);
        assertEquals(ChatLog.PAGE, first.lines().size());
        assertEquals(151, first.lines().get(0).seq());
        assertTrue(first.more());
        List<ChatLog.Line> all = new ArrayList<>(first.lines());
        ChatLog.Page page = first;
        while (page.more()) {
            page = log.page(1, all.get(0).seq());
            all.addAll(0, page.lines());
        }
        assertEquals(250, all.size(), "every line comes back exactly once");
        for (int i = 0; i < all.size(); i++) {
            assertEquals(i + 1, all.get(i).seq());
        }
    }

    @Test
    void historySurvivesARestart() {
        FakeArchive archive = new FakeArchive();
        ChatLog log = new ChatLog(dir, archive, 10);
        for (int i = 1; i <= 40; i++) {
            log.add(7, "Base", ALICE, "alice", text(i));
        }
        log.flush(true);
        log.close();
        ChatLog again = new ChatLog(dir, archive, 10);
        assertEquals(40, again.page(7, null).lines().size());
        assertEquals(41, again.add(7, "Base", ALICE, "alice", "hi").seq(), "numbering carries on");
        again.close();
    }

    @Test
    void textWithBarsAndMentionsSurvivesTheRoundTrip() {
        ChatLog.Line line = new ChatLog.Line(3, 99, ALICE.toString(), "alice", "a | b @everyone");
        assertEquals(line, ChatLog.Line.decode(line.encode()));
        ChatLog.Line system = new ChatLog.Line(4, 99, ALICE.toString(), "alice", "", "joined", "#12ab34");
        assertEquals(system, ChatLog.Line.decode(system.encode()));
    }

    @Test
    void aQuietGroupIsArchivedWholeAndStillReadsFromHere() {
        FakeArchive archive = new FakeArchive();
        ChatLog log = new ChatLog(null, archive, 10);
        log.add(1, "Base", ALICE, "alice", "one");
        log.add(1, "Base", ALICE, "alice", "two");
        log.flush(false);
        assertTrue(archive.messages.isEmpty(), "nothing goes while the group is still talking");
        log.quietMillis = 0;
        log.flush(false);
        assertEquals(1, archive.messages.size(), "a quiet group's lines go in one message");
        assertEquals(2, archive.messages.values().iterator().next().split("\n").length);
        log.flush(false);
        assertEquals(1, archive.messages.size(), "and only once");
        int reads = archive.reads;
        ChatLog.Page page = log.page(1, null);
        assertEquals(2, page.lines().size(), "no line twice");
        assertEquals(reads, archive.reads, "the window is still read from here");

        // Pushed out of the window later, an archived line is not archived again.
        for (int i = 0; i < 12; i++) {
            log.add(1, "Base", ALICE, "alice", "more " + i);
        }
        log.flush(false);
        int lines = 0;
        for (String m : archive.messages.values()) {
            lines += m.split("\n").length;
        }
        assertEquals(14, lines, "every line archived exactly once");
        assertEquals(14, log.page(1, null).lines().size());
    }

    @Test
    void theSweepDeletesOnlyTheThreadsOfGroupsThatAreGone() throws IOException {
        FakeArchive archive = new FakeArchive();
        ChatLog log = new ChatLog(null, archive, 10);
        log.quietMillis = 0;
        log.add(1, "Base", ALICE, "alice", "staying");
        log.add(2, "Raid", ALICE, "alice", "going");
        log.flush(false);
        assertEquals(2, archive.live.size(), "a thread for each group");
        log.forget(2);
        assertEquals(1, log.sweep(), "the gone group's thread is deleted");
        assertEquals(List.of("t1"), List.copyOf(archive.live), "the other group's stays");
        assertEquals(0, log.sweep(), "and nothing more the next day");
        assertEquals(1, log.page(1, null).lines().size());
    }

    @Test
    void linesNotYetSavedSurviveACrash() {
        FakeArchive archive = new FakeArchive();
        ChatLog log = new ChatLog(dir, archive, 10);
        log.add(9, "Base", ALICE, "alice", "saved");
        log.save();
        log.add(9, "Base", ALICE, "alice", "only journalled");
        // No close(): as if the process died before its next save.
        ChatLog again = new ChatLog(dir, archive, 10);
        List<ChatLog.Line> lines = again.page(9, null).lines();
        assertEquals(2, lines.size(), "the journal is replayed over the saved file");
        assertEquals("only journalled", lines.get(1).text());
        assertEquals(3, again.add(9, "Base", ALICE, "alice", "next").seq());
        again.close();
        log.close();
    }
}
