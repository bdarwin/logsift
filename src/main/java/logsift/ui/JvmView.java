package logsift.ui;

import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Logsift's views of a Java program's files as a Swing component, for a program of your own:
 * thread dumps explained (deadlocks, lock queues, stuck and busy threads, the threads over time),
 * a GC log explained (pauses, heap after GC, allocation, what went wrong), a profile as a flame
 * graph (a Flight Recorder recording or collapsed stacks), a heap dump explained (what fills the
 * memory and what keeps it alive, the biggest objects, the classes, wasted memory), or two heap
 * dumps compared (what grew). It picks the view from the file, as Logsift does; Logsift's window
 * shows the same views in its tabs.
 *
 * <pre>{@code
 * LogsiftContext logsift = LogsiftContext.of(myAppFolder.resolve("logsift"));   // once
 * JvmView jvm = JvmView.builder(logsift)
 *         .host(myHost)
 *         .open(Path.of("orders-gc.log"))            // or a thread dump, a .jfr, a .hprof…
 *         .build();
 * frame.add(jvm, BorderLayout.CENTER);
 * menu.add(jvm.actions().find());                     // with its name, icon and shortcut
 * ...
 * jvm.close();                                        // when it goes: stops its work, closes the files
 * }</pre>
 *
 * <p>Call it on the Swing thread. Files are read in the background (a heap dump of several GB
 * takes a minute, its index on disk in the context's folder); {@link #isBusy()} says when that
 * is going on, and listeners hear when it's done. It only reads files: it never connects to a
 * running JVM, never profiles one and never takes a heap dump. Its keyboard shortcuts ({@link
 * #actions()}) work while it has the focus, without any menu. It paints with the look and feel
 * of your program (it never sets one).
 *
 * <p>What it remembers (its view choices: how threads are grouped) goes to its {@link
 * LogsiftContext}. What needs the rest of a program (showing a GC log's line, a heap dump's
 * threads in a view of yours) goes to a {@link JvmViewHost}; what the host doesn't do isn't
 * offered.
 */
public abstract sealed class JvmView extends JPanel permits JvmFileView {

    /** What it shows. */
    public enum Kind {
        /**
         * Nothing: before a file is open, a file that isn't one of these (its {@link #statusText()}
         * says why), or once closed. A heap dump that couldn't be read stays {@code HEAP_DUMP}.
         */
        NONE,
        /** Thread dumps (jstack, jcmd, kill -3 output, their JSON; Python's too): the threads explained. */
        THREADS,
        /** A Java GC log (Java 8 to 25, any collector): pauses, heap, allocation, findings. */
        GC,
        /** A profile: a Flight Recorder recording (.jfr) or collapsed stacks, as a flame graph. */
        PROFILE,
        /** A Java heap dump (.hprof): what fills the memory and what keeps it alive. */
        HEAP_DUMP,
        /** Two heap dumps of the same program compared: what grew between them. */
        HEAP_COMPARE
    }

    /** Hears what happens in the view (on the Swing thread). */
    public interface Listener {
        /** What it shows changed: a file read (or why it couldn't be), its progress, a new title. */
        default void statusChanged(JvmView view) {}

        /** The view was closed. */
        default void closed(JvmView view) {}
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    JvmView() {
        super(new BorderLayout());
    }

    // ---------------------------------------------------------------- making one

    /** Builds a view that keeps its view choices (and big heap dumps' indexes) in {@code context}. */
    public static Builder builder(LogsiftContext context) {
        return new Builder(Objects.requireNonNull(context, "context"));
    }

    /** Builds a {@link JvmView}. */
    public static final class Builder {
        private final LogsiftContext context;
        private JvmViewHost host = new JvmViewHost() {};
        private Path file;
        private Kind kind;
        private String textName;
        private String text;
        private Path before;
        private Path after;
        private boolean chooser = true;

        private Builder(LogsiftContext context) {
            this.context = context;
        }

        /** What the view asks of your program (default: nothing; those features are not offered). */
        public Builder host(JvmViewHost host) {
            this.host = Objects.requireNonNull(host, "host");
            return this;
        }

        /**
         * Shows this file as soon as it is made, the view picked from the file: a thread dump, a
         * GC log, a profile (.jfr, or collapsed stacks) or a heap dump (.hprof).
         */
        public Builder open(Path file) {
            return open(file, null);
        }

        /**
         * Shows this file as {@code kind} ({@code THREADS}, {@code GC}, {@code PROFILE} or {@code
         * HEAP_DUMP}; null: picked from the file), for a file whose start doesn't say what it is.
         */
        public Builder open(Path file, Kind kind) {
            checkOpenKind(kind);
            this.file = Objects.requireNonNull(file, "file");
            this.kind = kind;
            this.text = null;
            this.before = null;
            return this;
        }

        /**
         * Shows thread dumps your program has as text (as jstack writes them, or the JSON of jcmd
         * Thread.dump_to_file), named {@code name}.
         */
        public Builder threadDump(String name, String text) {
            this.textName = Objects.requireNonNull(name, "name");
            this.text = Objects.requireNonNull(text, "text");
            this.file = null;
            this.before = null;
            return this;
        }

        /** Compares two heap dumps of the same program (put in order by when they were taken). */
        public Builder compareHeapDumps(Path before, Path after) {
            this.before = Objects.requireNonNull(before, "before");
            this.after = Objects.requireNonNull(after, "after");
            this.file = null;
            this.text = null;
            return this;
        }

        /**
         * Whether the person may open other files (default true): Open…, and Compare with Another
         * Dump… on a heap dump, each asking with a file chooser. Off, only what your program
         * gives is shown.
         */
        public Builder chooser(boolean on) {
            this.chooser = on;
            return this;
        }

        /** Makes the view, on the Swing thread. Reading goes on in the background. */
        public JvmView build() {
            if (!SwingUtilities.isEventDispatchThread()) {
                throw new IllegalStateException("Make a JvmView on the Swing thread");
            }
            if (!chooser && file == null && text == null && before == null) {
                throw new IllegalStateException("Without a chooser, say what to show: open(file), threadDump(name, text)"
                        + " or compareHeapDumps(before, after)");
            }
            JvmHostAdapter adapter = new JvmHostAdapter(host);
            JvmFileView v = new JvmFileView(context, adapter, chooser);
            adapter.attach(v);
            if (file != null) {
                v.open(file, kind);
            } else if (text != null) {
                v.showThreadDump(textName, text);
            } else if (before != null) {
                v.compareHeapDumps(before, after);
            }
            v.embedded();
            return v;
        }
    }

    static void checkOpenKind(Kind kind) {
        if (kind == Kind.NONE || kind == Kind.HEAP_COMPARE) {
            throw new IllegalArgumentException("A file is opened as THREADS, GC, PROFILE or HEAP_DUMP, not " + kind
                    + " (two heap dumps: compareHeapDumps)");
        }
    }

    // ---------------------------------------------------------------- using it

    /** Where it keeps its view choices. */
    public abstract LogsiftContext context();

    /** What it shows (or is reading). */
    public abstract Kind kind();

    /**
     * The files shown: one, or two for {@link Kind#HEAP_COMPARE} (the earlier first, once read);
     * none for thread dumps given as text, or before a file is open.
     */
    public abstract List<Path> files();

    /**
     * Shows another file in place of what is shown, the view picked from the file. Read in the
     * background; why it can't be shown shows in the view and {@link #statusText()}.
     */
    public abstract void open(Path file);

    /** Shows another file as {@code kind} (null: picked from the file). */
    public abstract void open(Path file, Kind kind);

    /** Shows thread dumps given as text, named {@code name}, in place of what is shown. */
    public abstract void showThreadDump(String name, String text);

    /** Compares two heap dumps of the same program, in place of what is shown. */
    public abstract void compareHeapDumps(Path before, Path after);

    /** Whether a file is being read (or two heap dumps compared) now. */
    public abstract boolean isBusy();

    /** A short title: "Threads: orders.txt", "GC: gc.log", "Heap: shop.hprof", "Profile: cpu.jfr", or "JVM". */
    public abstract String title();

    /** What it found, for your status bar ("G1 · 1,204 pauses · stopped 2.1% of the time…"), or what it is doing. */
    public abstract String statusText();

    /**
     * Puts the focus in the view's own search: the threads' search of names and stacks, the
     * profile's highlight of methods, a heap dump's filter of classes. False when it has none.
     */
    public abstract boolean focusFind();

    /**
     * Selects the thread a log calls {@code name} in thread dumps (the same name, or one a log
     * cut short, in the dump shown, else the newest). False when no thread has that name, or
     * no thread dumps are shown.
     */
    public abstract boolean selectThread(String name);

    /**
     * Saves what is shown as text: thread dumps as jstack writes them (they open again here), a
     * profile as collapsed stacks. False for the other kinds.
     */
    public abstract boolean save(Path file) throws IOException;

    /** Whether the person may open other files ({@link Builder#chooser}). */
    public abstract boolean hasChooser();

    // ---------------------------------------------------------------- actions, listeners, closing

    /** Actions for your menus, toolbar and shortcuts, with names, icons and accelerators. */
    public abstract JvmViewActions actions();

    public void addListener(Listener l) {
        listeners.add(Objects.requireNonNull(l, "listener"));
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Whether {@link #close()} was called. */
    public abstract boolean isClosed();

    /**
     * Closes the view: stops reading, closes the files, and removes a big heap dump's index
     * from the context's folder. It then shows nothing ({@link Kind#NONE}). Twice is fine.
     */
    public abstract void close();

    // ---------------------------------------------------------------- for the package

    void fireStatus() {
        for (Listener l : listeners) {
            l.statusChanged(this);
        }
    }

    void fireClosed() {
        for (Listener l : listeners) {
            l.closed(this);
        }
    }
}
