package logsift.ui;

import java.nio.file.Path;
import java.util.List;

/**
 * What a {@link LogViewer} asks of the program around it. Every method is optional: a feature
 * whose method your host doesn't override is not offered (its menu item, button or banner isn't
 * shown, its action is disabled). Called on the Swing thread.
 *
 * <pre>{@code
 * LogViewerHost host = new LogViewerHost() {
 *     @Override
 *     public void openAt(Path file, long line) {
 *         myTabs.openLog(file).goToLine(line);
 *     }
 *
 *     @Override
 *     public void placeCopy(LogViewer source, LogViewer copy) {
 *         mySplitPane.setRightComponent(copy);
 *     }
 * };
 * }</pre>
 */
public interface LogViewerHost {

    /**
     * Opens another log (or shows it, if it is open) at a line, from 1. Offered: following a
     * request from this log into the next one.
     */
    default void openAt(Path file, long line) {}

    /** The other logs open in your program (for following a request through them, and SQL joins). */
    default List<LogViewer> otherViewers() {
        return List.of();
    }

    /**
     * Shows {@code copy}, a second viewer of the same log made by Split (Logsift's Clone to the
     * Other Side), for example beside {@code source}. Your program owns it from then on (close it
     * when it goes). Without this, the split action is disabled.
     */
    default void placeCopy(LogViewer source, LogViewer copy) {}

    /**
     * Opens a stack frame's source file at a line ("Open … in Editor" on a stack trace line).
     *
     * @param className the frame's class ({@code com.example.OrderService})
     * @param fileName  its file as the stack trace names it ({@code OrderService.java})
     * @param line      the line in that file, from 1 (0: unknown)
     */
    default void openSource(LogViewer viewer, String className, String fileName, int line) {}

    /** Asks your assistant about the selected lines (the question is a starting point). */
    default void askAssistant(LogViewer viewer, String question) {}

    /** Opens the thread dumps found in this log ("Analyze Threads"). */
    default void analyzeThreadDumps(LogViewer viewer) {}

    /** Shows the named thread in a thread dump of the JVM that writes this log. */
    default void showThread(LogViewer viewer, String thread) {}

    /** Explains the GC log (or the GC lines) shown ("Analyze GC"). */
    default void analyzeGc(LogViewer viewer) {}

    /** Explains the Java crash report (hs_err file) shown. */
    default void explainCrash(LogViewer viewer) {}

    /** Opens the heap dump the log mentions near this line (from 1). */
    default void openHeapDump(LogViewer viewer, long line) {}

    /** Lets the person define a log format from this log's lines ("Define Its Format…"). */
    default void defineFormat(LogViewer viewer) {}

    /**
     * Opens settings on a page ("Metrics", "Log Formats"). Offered: links to settings, such as which
     * numbers count as measurements.
     */
    default void showSettings(LogViewer viewer, String page) {}

    /** Searches a folder for this text (the find bar's folder button). */
    default void searchInFolder(String text) {}

    /** Compares this CSV file with another one, as tables. */
    default void compareCsv(LogViewer viewer) {}
}
