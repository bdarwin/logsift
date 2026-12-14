package logsift.ui;

import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import logsift.core.LogDocument;
import logsift.core.SearchQuery;

/**
 * Logsift's log viewer as a Swing component, for a program of your own: one log with its find
 * bar, filters, timeline, bookmarks, Find results, insights and the rest, as in a tab of
 * Logsift's window. Put it anywhere in your window; Logsift's window uses the same component for
 * its tabs.
 *
 * <pre>{@code
 * LogsiftContext logsift = LogsiftContext.of(myAppFolder.resolve("logsift"));   // once
 * LogViewer viewer = LogViewer.opener(logsift).host(myHost).open(Path.of("/var/log/orders/app.log"));
 * frame.add(viewer, BorderLayout.CENTER);
 * menu.add(viewer.actions().find());            // with its name, icon and shortcut
 * ...
 * viewer.close();                               // when it goes: stops its timers and threads, closes the file
 * }</pre>
 *
 * <p>Call it on the Swing thread (the event dispatch thread). Line numbers here start at 1, as
 * on the screen. Its keyboard shortcuts ({@link #actions()}) work while it has the focus,
 * without any menu. It paints with the look and feel of your program (it never sets one).
 *
 * <p>What it remembers (bookmarks, each file's filters and position, recent searches, view
 * choices) goes to its {@link LogsiftContext}. What needs the rest of a program (open another
 * file, a source file, Settings, thread or GC analysis…) goes to a {@link LogViewerHost}; what the
 * host doesn't do isn't offered.
 */
public abstract sealed class LogViewer extends JPanel permits LogTab {

    /** What a filter does with the lines that match. */
    public enum FilterMode {
        /** Keep only the matching lines (with Matching Only on). */
        SHOW,
        /** Remove the matching lines. */
        HIDE,
        /** Only color the matching lines. */
        MARK;

        FilterDef.Action action() {
            return switch (this) {
                case SHOW -> FilterDef.Action.SHOW;
                case HIDE -> FilterDef.Action.HIDE;
                case MARK -> FilterDef.Action.MARK;
            };
        }
    }

    /** Hears what happens in a viewer (on the Swing thread). */
    public interface Listener {
        /** Something the status shows changed: lines read, the file grew, follow, filters… */
        default void statusChanged(LogViewer viewer) {}

        /** The selected line changed ({@code line} from 1, or 0: none). */
        default void selectionChanged(LogViewer viewer, long line) {}

        /** New lines matched a filter with an alert on ({@code line}: the first, from 1). */
        default void alert(LogViewer viewer, String message, long line) {}

        /** The viewer was closed. */
        default void closed(LogViewer viewer) {}
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    LogViewer() {
        super(new BorderLayout());
    }

    // ---------------------------------------------------------------- opening

    /** Opens logs with Logsift's own context ({@code ~/.logsift}): see {@link #opener(LogsiftContext)}. */
    public static Opener opener() {
        return new Opener(LogsiftContext.standard());
    }

    /** Opens logs into viewers that keep what they remember in {@code context}. */
    public static Opener opener(LogsiftContext context) {
        return new Opener(Objects.requireNonNull(context, "context"));
    }

    /** Opens a log into a new {@link LogViewer}. */
    public static final class Opener {
        private final LogsiftContext context;
        private LogViewerHost host = new LogViewerHost() {};
        private Charset charset;

        private Opener(LogsiftContext context) {
            this.context = context;
        }

        /** What the viewer asks of your program (default: nothing; those features are not offered). */
        public Opener host(LogViewerHost host) {
            this.host = Objects.requireNonNull(host, "host");
            return this;
        }

        /** The file's text encoding (default: detected, as Logsift does; UTF-8 when unsure). */
        public Opener charset(Charset charset) {
            this.charset = charset;
            return this;
        }

        /**
         * Opens a file now, on the Swing thread. Reading it (counting lines) goes on in the
         * background, so the viewer shows the first lines at once even for a big file. A file on a
         * slow network drive can take a moment to open: {@link #openLater} doesn't wait for it.
         *
         * @throws IOException when the file can't be read
         */
        public LogViewer open(Path file) throws IOException {
            onSwingThread();
            Opened o = read(file);
            return show(o);
        }

        private static void onSwingThread() {
            if (!SwingUtilities.isEventDispatchThread()) {
                throw new IllegalStateException("Open a LogViewer on the Swing thread (or use openLater)");
            }
        }

        /**
         * Opens a file in the background; the viewer is made on the Swing thread. The future
         * fails with the reason when the file can't be read.
         */
        public CompletableFuture<LogViewer> openLater(Path file) {
            CompletableFuture<LogViewer> out = new CompletableFuture<>();
            Thread t = new Thread(() -> {
                try {
                    Opened o = read(file);
                    SwingUtilities.invokeLater(() -> {
                        try {
                            out.complete(show(o));
                        } catch (RuntimeException e) {
                            o.doc().close();
                            out.completeExceptionally(e);
                        }
                    });
                } catch (IOException | RuntimeException e) {
                    out.completeExceptionally(e);
                }
            }, "logsift-open");
            t.setDaemon(true);
            t.start();
            return out;
        }

        /**
         * A viewer for a document opened already ({@code shownAs}: the path it goes by, for
         * bookmarks and the title). The viewer closes the document when it is closed.
         */
        public LogViewer open(LogDocument doc, Path shownAs) {
            return show(new Opened(doc, shownAs.toAbsolutePath().normalize(), null, null));
        }

        private record Opened(LogDocument doc, Path shown, String encodingLabel, Runnable onClose) {}

        private Opened read(Path file) throws IOException {
            Path abs = file.toAbsolutePath().normalize();
            if (!java.nio.file.Files.isRegularFile(abs)) {
                throw new IOException("Not a file (or not reachable): " + abs);
            }
            Charset cs = charset;
            if (cs == null) {
                try {
                    cs = logsift.core.Encoding.detect(abs, java.nio.charset.StandardCharsets.UTF_8);
                } catch (IOException e) {
                    cs = java.nio.charset.StandardCharsets.UTF_8;
                }
            }
            if (logsift.core.Encoding.isUtf16(cs)) {
                // read through a UTF-8 copy that follows the original, as Logsift does
                Path dir = java.nio.file.Files.createTempDirectory("logsift-utf16-");
                dir.toFile().deleteOnExit();
                Path copy = dir.resolve(abs.getFileName().toString());
                copy.toFile().deleteOnExit();
                logsift.core.Utf16Mirror mirror = logsift.core.Utf16Mirror.create(abs, copy, cs, p -> {}, () -> false);
                try {
                    LogDocument doc = LogDocument.open(mirror.copy(), logsift.core.LineIndex.DEFAULT_CHUNK_SIZE,
                            java.nio.charset.StandardCharsets.UTF_8);
                    mirror.follow(500);
                    return new Opened(doc, abs, cs.name(), mirror::close);
                } catch (IOException | RuntimeException e) {
                    mirror.close();
                    throw e;
                }
            }
            return new Opened(LogDocument.open(abs, logsift.core.LineIndex.DEFAULT_CHUNK_SIZE, cs), abs, null, null);
        }

        private LogViewer show(Opened o) {
            onSwingThread();
            HostAdapter adapter = new HostAdapter(host);
            LogTab tab = new LogTab(o.doc(), o.shown(), o.encodingLabel(), adapter, context);
            adapter.attach(tab);
            if (o.onClose() != null) {
                tab.addCloseHook(o.onClose());
            }
            tab.embedded();
            return tab;
        }
    }

    // ---------------------------------------------------------------- the log

    /** The file shown (the one opened, also when it is read through a converted copy). */
    public abstract Path path();

    /** Where this viewer keeps what it remembers. */
    public abstract LogsiftContext context();

    /** The text encoding shown ("UTF-8", "windows-1252"…). */
    public abstract String encoding();

    /** Lines read so far (the count grows while a big file is read and while it grows). */
    public abstract long lineCount();

    /** Whether the file is still being read through (line count not final yet). */
    public abstract boolean isReading();

    /** The selected line, from 1; 0 when none is selected. */
    public abstract long selectedLine();

    /** Selects a line (from 1) and scrolls it into view; waits for it while the file is read. */
    public abstract void goToLine(long line);

    /** The status line: the file, its size and line count, reading progress, changes on disk. */
    public abstract String statusText();

    /** Where you are: "Ln 1,234   2026-10-21 10:05:30.250", "MATCHING ONLY", "FOLLOW", the encoding. */
    public abstract String positionText();

    /** Loads what changed in the file on disk. */
    public abstract void reload();

    /** Follows the end of the file as it grows (tail -f). */
    public abstract void setFollow(boolean on);

    public abstract boolean isFollow();

    public abstract void setWrap(boolean on);

    public abstract boolean isWrap();

    /** The log's font size, in points. */
    public abstract void setFontSize(float points);

    // ---------------------------------------------------------------- finding

    /** Opens the find bar, with this text (null: the text selected in the log, or the last search). */
    public abstract void openFindBar(String text);

    /** Lists every line with this text below the log (Find All); the results stay until closed. */
    public abstract void searchAll(SearchQuery query);

    /** The next match: of the find bar, else of the selected Find All. False when there is none. */
    public abstract boolean findNext();

    /** The previous match. False when there is none. */
    public abstract boolean findPrevious();

    /** The next (or previous) error line. False when there is none. */
    public abstract boolean nextError(boolean forward);

    // ---------------------------------------------------------------- filters

    /** Adds a filter on this text (as typed: no regular expression, any case). */
    public void addFilter(String text, FilterMode mode) {
        addFilter(new SearchQuery(text, false, false, false), mode);
    }

    /** Adds a filter. {@link FilterMode#SHOW} and {@link FilterMode#HIDE} turn Matching Only on. */
    public abstract void addFilter(SearchQuery query, FilterMode mode);

    /** Removes every filter, the time range and what the tree of loggers hides. */
    public abstract void clearFilters();

    /** Whether any filter is on. */
    public abstract boolean isFiltering();

    /** On: only the lines the filters keep. Off: every line, with matching lines colored. */
    public abstract void setMatchingOnly(boolean on);

    public abstract boolean isMatchingOnly();

    /** Opens the Filters tab below the log. */
    public abstract void showFilters();

    // ---------------------------------------------------------------- bookmarks

    /** Bookmarks the selected line, or removes its bookmark. */
    public abstract void toggleBookmark();

    /** Goes to the next (or previous) bookmark. False when there is none. */
    public abstract boolean nextBookmark(boolean forward);

    /** The bookmarked lines (from 1) and their notes ("" for none). */
    public abstract SortedMap<Long, String> bookmarkedLines();

    /** Bookmarks a line (from 1) with a note (may be empty). */
    public abstract void setBookmark(long line, String note);

    public abstract void removeBookmark(long line);

    // ---------------------------------------------------------------- actions, listeners, closing

    /** Actions for your menus, toolbar and shortcuts, with names, icons and accelerators. */
    public abstract LogViewerActions actions();

    /**
     * The same log again in a new viewer, with the same filters, search, view and line; from then
     * on each changes on its own (Logsift's Split → Clone). Opens in the background.
     */
    public abstract CompletableFuture<LogViewer> openCopy();

    public void addListener(Listener l) {
        listeners.add(Objects.requireNonNull(l, "listener"));
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Whether {@link #close()} was called. */
    public abstract boolean isClosed();

    /**
     * Closes the log: stops its timers, background work and the file's following, and closes the
     * file. What it remembers (filters, position) is kept in its context for the next time.
     */
    public abstract void close();

    /**
     * Lets {@code tools} (and the assistant or model of your program that calls them) work on
     * this log as shown: {@code list_open} lists it, and the tools read this viewer's own copy of
     * the file, with the line numbers on screen. Until the viewer closes.
     *
     * @return the log's handle for the tools ({@code log:1})
     */
    public final String shareWith(logsift.embed.LogsiftTools tools) {
        LogDocument doc = document();
        String handle = tools.share(path(), doc);
        synchronized (SHARED) {
            SHARED.put(doc, this);
        }
        addListener(new Listener() {
            @Override
            public void closed(LogViewer viewer) {
                tools.unshare(doc);
                synchronized (SHARED) {
                    SHARED.remove(doc);
                }
            }
        });
        return handle;
    }

    /** Viewers shared with tools, by their document: an assistant's links find them. */
    private static final java.util.Map<LogDocument, LogViewer> SHARED = new java.util.WeakHashMap<>();

    /** The open viewer that shared this document with tools, or null. */
    static LogViewer shared(LogDocument doc) {
        synchronized (SHARED) {
            LogViewer v = SHARED.get(doc);
            return v == null || v.isClosed() ? null : v;
        }
    }

    /** The document shown (package: the tools and tests). */
    abstract LogDocument document();

    // ---------------------------------------------------------------- the look

    /**
     * Whether the viewers' colors are the dark ones. By default they follow the look and feel
     * (FlatLaf's dark themes, or any look whose panels are dark); give a supplier when your
     * program knows better. The look is one for the whole program, and so is this.
     */
    public static void setDarkMode(BooleanSupplier isDark) {
        Theme.setDarkOverride(isDark);
    }

    /**
     * Reads light or dark again: call it after your program changed its theme without changing
     * the look and feel (a change of look and feel is picked up by itself).
     */
    public static void themeChanged() {
        Theme.refresh();
    }

    // ---------------------------------------------------------------- for the package

    void fireStatus() {
        for (Listener l : listeners) {
            l.statusChanged(this);
        }
    }

    void fireSelection(long line) {
        for (Listener l : listeners) {
            l.selectionChanged(this, line);
        }
    }

    void fireAlert(String message, long line) {
        for (Listener l : listeners) {
            l.alert(this, message, line);
        }
    }

    void fireClosed() {
        for (Listener l : listeners) {
            l.closed(this);
        }
    }
}
