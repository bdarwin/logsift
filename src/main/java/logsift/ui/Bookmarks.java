package logsift.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Bookmarked lines of one file, each with an optional note. Saved per file under
 * {@code ~/.logsift/bookmarks}, and dropped when the file was truncated (line numbers would
 * point at other lines). The file is shared with agents' tools (here or in {@code logsift-mcp}):
 * each change starts from what the file holds, and {@link #refresh()} picks up changes made
 * outside the window.
 */
final class Bookmarks {
    private final Path file;
    private final java.util.function.LongSupplier size;
    private final java.util.function.Supplier<Path> home;
    private final TreeMap<Long, String> marks = new TreeMap<>();
    private final List<Runnable> listeners = new ArrayList<>();
    /** The bookmark file as last read or written: its time and size, or null if it didn't exist. */
    private String stamp;

    /**
     * @param shownSize the size of what is shown: used when the file is not on disk as such (a
     *     file in a zip, shown from an unpacked copy)
     */
    Bookmarks(Path file, java.util.function.LongSupplier shownSize) {
        this(file, shownSize, AppState::home);
    }

    /** @param home the folder bookmarks are kept in (Logsift's own, or an embedded viewer's context's) */
    Bookmarks(Path file, java.util.function.LongSupplier shownSize, java.util.function.Supplier<Path> home) {
        this.file = file;
        this.home = home;
        this.size = () -> {
            try {
                return Files.size(file);
            } catch (IOException e) {
                return shownSize.getAsLong();
            }
        };
        load();
    }

    void addListener(Runnable r) {
        listeners.add(r);
    }

    boolean contains(long line) {
        return marks.containsKey(line);
    }

    int size() {
        return marks.size();
    }

    NavigableMap<Long, String> all() {
        return java.util.Collections.unmodifiableNavigableMap(marks);
    }

    /** Adds or removes a bookmark; returns true if the line is now bookmarked. */
    boolean toggle(long line) {
        reloadIfChanged();
        boolean on;
        if (marks.containsKey(line)) {
            marks.remove(line);
            on = false;
        } else {
            marks.put(line, "");
            on = true;
        }
        changed();
        return on;
    }

    void set(long line, String note) {
        reloadIfChanged();
        marks.put(line, note == null ? "" : note);
        changed();
    }

    void remove(long line) {
        reloadIfChanged();
        if (marks.remove(line) != null) {
            changed();
        }
    }

    void clear() {
        reloadIfChanged();
        if (!marks.isEmpty()) {
            marks.clear();
            changed();
        }
    }

    /** The next bookmark after {@code line} (wrapping), or -1. */
    long next(long line, boolean forward) {
        if (marks.isEmpty()) {
            return -1;
        }
        Long l = forward ? marks.higherKey(line) : marks.lowerKey(line);
        if (l == null) {
            l = forward ? marks.firstKey() : marks.lastKey();
        }
        return l;
    }

    private void changed() {
        save();
        listeners.forEach(Runnable::run);
    }

    /**
     * Picks up bookmarks changed outside the window (an agent's set_bookmark), telling the
     * listeners. Cheap when nothing changed: it only looks at the file's time and size.
     *
     * @return whether the bookmarks changed
     */
    boolean refresh() {
        if (!reloadIfChanged()) {
            return false;
        }
        listeners.forEach(Runnable::run);
        return true;
    }

    // ---------------------------------------------------------------- storage

    private Path store() {
        return logsift.core.BookmarkStore.file(home.get(), file);
    }

    private static String stampOf(Path p) {
        try {
            java.nio.file.attribute.BasicFileAttributes a =
                    Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes.class);
            return a.lastModifiedTime().toMillis() + ":" + a.size();
        } catch (IOException e) {
            return null;
        }
    }

    /** Reads the file again if it changed since it was last read or written. */
    private boolean reloadIfChanged() {
        String now = stampOf(store());
        if (java.util.Objects.equals(now, stamp)) {
            return false;
        }
        java.util.TreeMap<Long, String> before = new java.util.TreeMap<>(marks);
        marks.clear();
        load();
        return !marks.equals(before);
    }

    private void load() {
        marks.putAll(logsift.core.BookmarkStore.load(home.get(), file, size.getAsLong()));
        stamp = stampOf(store());
    }

    private void save() {
        try {
            logsift.core.BookmarkStore.save(home.get(), file, size.getAsLong(), marks);
        } catch (IOException | RuntimeException e) {
            // not fatal: bookmarks just won't be remembered
        }
        stamp = stampOf(store());
    }
}
