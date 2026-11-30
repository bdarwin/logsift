package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import logsift.core.BookmarkStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The window's bookmarks and an agent's (set_bookmark writes the same file) don't lose each other's. */
class BookmarksTest {
    @TempDir
    Path dir;

    private Path log() throws Exception {
        Path log = dir.resolve("app-" + System.nanoTime() + ".log");
        Files.writeString(log, "a\nb\nc\nd\ne\n");
        return log;
    }

    /** What an agent's set_bookmark does: read the file, add one, write it back. */
    private static void agentAdds(Path log, long line, String note) throws Exception {
        Path home = AppState.home();
        long size = Files.size(log);
        TreeMap<Long, String> marks = BookmarkStore.load(home, log, size);
        marks.put(line, note);
        BookmarkStore.save(home, log, size, marks);
        // a later time than the window's own write, as it would be in practice
        Path f = BookmarkStore.file(home, log);
        Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(
                Files.getLastModifiedTime(f).toMillis() + 2000));
    }

    @Test
    void aChangeInTheWindowKeepsAnAgentsBookmark() throws Exception {
        Path log = log();
        Bookmarks b = new Bookmarks(log, () -> 10);
        b.toggle(0);
        agentAdds(log, 3, "from the agent");
        b.toggle(1); // the window's next change starts from the file
        assertEquals(java.util.List.of(0L, 1L, 3L), java.util.List.copyOf(b.all().keySet()));
        assertEquals(3, BookmarkStore.load(AppState.home(), log, Files.size(log)).size());
        assertEquals("from the agent", b.all().get(3L));
    }

    @Test
    void refreshShowsAnAgentsBookmarkWithoutReopening() throws Exception {
        Path log = log();
        Bookmarks b = new Bookmarks(log, () -> 10);
        AtomicInteger told = new AtomicInteger();
        b.addListener(told::incrementAndGet);
        assertFalse(b.refresh(), "nothing changed yet");
        agentAdds(log, 2, "");
        assertTrue(b.refresh());
        assertTrue(b.contains(2));
        assertEquals(1, told.get());
        assertFalse(b.refresh(), "read once");
        assertEquals(1, told.get());
    }

    @Test
    void anAgentRemovingTheLastBookmarkIsSeen() throws Exception {
        Path log = log();
        Bookmarks b = new Bookmarks(log, () -> 10);
        b.toggle(4);
        Files.delete(BookmarkStore.file(AppState.home(), log)); // set_bookmark remove: true, the last one
        assertTrue(b.refresh());
        assertEquals(0, b.size());
    }

    @Test
    void theWindowsOwnChangesAreNotReadBackAsOutsideOnes() throws Exception {
        Path log = log();
        Bookmarks b = new Bookmarks(log, () -> 10);
        b.toggle(1);
        b.set(1, "note");
        assertFalse(b.refresh());
        assertEquals("note", b.all().get(1L));
    }
}
