package logsift.ui;

import java.nio.file.Path;

/**
 * What a {@link CompareView} asks of the program around it. Every method is optional: a feature
 * whose method your host doesn't override is not offered (its menu item isn't shown, a
 * double-click does nothing), except where a method says what happens without it. Called on the
 * Swing thread.
 *
 * <pre>{@code
 * CompareViewHost host = new CompareViewHost() {
 *     @Override
 *     public void openLine(Path file, long line) {
 *         myTabs.openLog(file).goToLine(line);       // a LogViewer of yours, say
 *     }
 * };
 * }</pre>
 */
public interface CompareViewHost {

    /**
     * Opens a compared file at a line (from 1): Open … at Line on a text or a table row, and a
     * double-click on a row. A file in a zip is named as {@code x.zip/dir/file}. Offered: those.
     */
    default void openLine(Path file, long line) {}

    /**
     * Opens a file of a folder comparison that is on one side only (a double-click), or either
     * side's (Open the Left File, Open the Right File). Offered: those.
     */
    default void openFile(Path file) {}

    /**
     * Two files of a folder comparison, to compare (a double-click, Compare These Files): in a new
     * view of yours, beside the folders. Without this, they are compared in this view, in the
     * folders' place.
     */
    default void compareFiles(Path left, Path right) {}
}
