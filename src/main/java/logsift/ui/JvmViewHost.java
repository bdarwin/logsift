package logsift.ui;

import java.nio.file.Path;

/**
 * What a {@link JvmView} asks of the program around it. Every method is optional: a feature
 * whose method your host doesn't override is not offered (its button isn't shown, a double-click
 * does nothing), except where a method says what happens without it. Called on the Swing thread.
 *
 * <pre>{@code
 * JvmViewHost host = new JvmViewHost() {
 *     @Override
 *     public void openLine(Path file, long line) {
 *         myTabs.openLog(file).goToLine(line);       // a LogViewer of yours, say
 *     }
 * };
 * }</pre>
 */
public interface JvmViewHost {

    /**
     * Shows a line (from 1) of a GC log shown: Show in Log on a finding, a click on a chart's
     * point, a double-click on a collection or a kind of pause. Offered: those.
     */
    default void openLine(Path file, long line) {}

    /**
     * The threads in a heap dump shown, with their stacks, as thread dump text (as jstack writes
     * it), named after the dump: in a view of yours ({@code
     * JvmView.builder(context).threadDump(name, text)}), beside the dump. Offered: the heap
     * dump's Threads button and action.
     */
    default void showThreads(String name, String threadDump) {}

    /**
     * Two heap dumps to compare (Compare with Another Dump… on a heap dump, once the person has
     * chosen the other one): in a view of yours, beside the dump. Without this, they are
     * compared in this view, in the dump's place.
     */
    default void compareHeapDumps(Path before, Path after) {}
}
