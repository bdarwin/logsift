package logsift.ui;

import java.awt.BorderLayout;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Logsift's Compare as a Swing component, for a program of your own: two text files side by side
 * (changes marked, copied from one side to the other, saved), two CSV or TSV tables with rows
 * matched by key columns in any order, or two folders (or zips) file by file, as in a Compare tab
 * of Logsift's window. Logsift's window uses the same component for its Compare tabs.
 *
 * <pre>{@code
 * LogsiftContext logsift = LogsiftContext.of(myAppFolder.resolve("logsift"));   // once
 * CompareView compare = CompareView.builder(logsift)
 *         .host(myHost)
 *         .compare(Path.of("prices-old.csv"), Path.of("prices-new.csv"))
 *         .build();
 * frame.add(compare, BorderLayout.CENTER);
 * menu.add(compare.actions().nextDifference());   // with its name, icon and shortcut
 * ...
 * compare.close();                                 // when it goes: stops its work, closes the files
 * }</pre>
 *
 * <p>Call it on the Swing thread. The files are read and compared in the background; {@link
 * #isBusy()} says when that is going on, and listeners hear when it's done. Its keyboard shortcuts
 * ({@link #actions()}) work while it has the focus, without any menu. It paints with the look and
 * feel of your program (it never sets one).
 *
 * <p>What it remembers (its view choices: side by side, folded lines…) goes to its {@link
 * LogsiftContext}. What needs the rest of a program (opening a file at a line, or a file of a
 * folder comparison) goes to a {@link CompareViewHost}; what the host doesn't do isn't offered.
 */
public abstract sealed class CompareView extends JPanel permits FileCompareTab {

    /** What is compared. */
    public enum Kind {
        /** Nothing yet: the file browsers, to choose two files or folders. */
        NONE,
        /** Two files line by line. */
        TEXT,
        /** Two CSV or TSV tables, rows matched by key columns. */
        TABLE,
        /** Two folders (or zips), file by file. */
        FOLDERS
    }

    /** Hears what happens in a comparison (on the Swing thread). */
    public interface Listener {
        /**
         * What it shows changed: other files compared, a comparison done (its summary is new), a
         * file saved, or why two files couldn't be compared.
         */
        default void statusChanged(CompareView view) {}

        /** The view was closed. */
        default void closed(CompareView view) {}
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    CompareView() {
        super(new BorderLayout());
    }

    // ---------------------------------------------------------------- making one

    /** Builds a comparison that keeps its view choices in {@code context}. */
    public static Builder builder(LogsiftContext context) {
        return new Builder(Objects.requireNonNull(context, "context"));
    }

    /** Builds a {@link CompareView}. */
    public static final class Builder {
        private final LogsiftContext context;
        private CompareViewHost host = new CompareViewHost() {};
        private Path left;
        private Path right;
        private Path near;
        private boolean chooser = true;

        private Builder(LogsiftContext context) {
            this.context = context;
        }

        /** What the comparison asks of your program (default: nothing; those features are not offered). */
        public Builder host(CompareViewHost host) {
            this.host = Objects.requireNonNull(host, "host");
            return this;
        }

        /**
         * Compares these two as soon as it is made: files (CSV and TSV ones as tables, others as
         * text) or folders (or zips). {@code left} is the older one. Without this, it opens with
         * the file browsers, for the person to choose.
         */
        public Builder compare(Path left, Path right) {
            this.left = Objects.requireNonNull(left, "left");
            this.right = Objects.requireNonNull(right, "right");
            return this;
        }

        /** The folder the file browsers show first when nothing is given to compare (default: the home folder and the disks). */
        public Builder near(Path folder) {
            this.near = folder;
            return this;
        }

        /**
         * Whether the person may choose other files (default true): the file browsers, before
         * the first comparison and behind Choose Files. Off, only what {@link #compare} gives, and
         * what your program compares later, is shown.
         */
        public Builder chooser(boolean on) {
            this.chooser = on;
            return this;
        }

        /** Makes the view, on the Swing thread. Reading and comparing go on in the background. */
        public CompareView build() {
            if (!SwingUtilities.isEventDispatchThread()) {
                throw new IllegalStateException("Make a CompareView on the Swing thread");
            }
            if (!chooser && left == null) {
                throw new IllegalStateException("Without the file browsers, say what to compare: compare(left, right)");
            }
            Path start = near != null ? near.toAbsolutePath().normalize()
                    : left != null ? left.toAbsolutePath().normalize().getParent() : null;
            CompareHostAdapter adapter = new CompareHostAdapter(host);
            FileCompareTab tab = new FileCompareTab(left, right, start, adapter, context, chooser);
            adapter.attach(tab);
            tab.embedded();
            return tab;
        }
    }

    // ---------------------------------------------------------------- using it

    /** Where it keeps its view choices. */
    public abstract LogsiftContext context();

    /** What is compared now. */
    public abstract Kind kind();

    /** The left (older) file or folder compared, or null before the first comparison. */
    public abstract Path left();

    /** The right (newer) file or folder compared, or null. */
    public abstract Path right();

    /**
     * Compares two other files, or folders (or zips), in place of what is shown: CSV and TSV files
     * as tables (a table comparison keeps its keys and options for the next pair), others as text.
     * Read in the background; why it can't be compared shows in the view and {@link #statusText()}.
     */
    public abstract void compare(Path left, Path right);

    /** Compares two files line by line, also CSV files. */
    public abstract void compareAsText(Path left, Path right);

    /** Whether a text comparison has changes not saved (copied from one side to the other): ask before closing. */
    public abstract boolean hasUnsavedChanges();

    /** Whether files are being read or compared now. */
    public abstract boolean isBusy();

    /** A short title: "Compare: old.csv ↔ new.csv" (• while a text has changes not saved), or "Compare". */
    public abstract String title();

    /** What it found, for your status bar: "3 changed, 1 added…", or what it is doing. */
    public abstract String statusText();

    /** Selects the next (or previous) difference of a text or table comparison. False when there is none to go to. */
    public abstract boolean nextDifference(boolean forward);

    /**
     * Puts the focus in the comparison's own search (a table's search in results, a text's find,
     * a folder comparison's find a name). False when nothing is compared yet.
     */
    public abstract boolean focusFind();

    /** A text comparison's next (or previous) match of its find. False when there is none. */
    public abstract boolean findNext(boolean forward);

    /** Whether the person may choose other files ({@link Builder#chooser}). */
    public abstract boolean hasChooser();

    /** Shows the file browsers in the comparison's place (Choose Files), or the comparison again. */
    public abstract void showChooser(boolean on);

    /** Whether the file browsers are shown (always before the first comparison, with a chooser). */
    public abstract boolean isChooserShown();

    // ---------------------------------------------------------------- actions, listeners, closing

    /** Actions for your menus, toolbar and shortcuts, with names, icons and accelerators. */
    public abstract CompareViewActions actions();

    public void addListener(Listener l) {
        listeners.add(Objects.requireNonNull(l, "listener"));
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Whether {@link #close()} was called. */
    public abstract boolean isClosed();

    /**
     * Closes the comparison: stops reading and comparing, closes the files and the file
     * browsers' work. Changes not saved in a text comparison are dropped ({@link
     * #hasUnsavedChanges()}). Twice is fine.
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
