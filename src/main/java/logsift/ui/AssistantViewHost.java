package logsift.ui;

import java.nio.file.Path;

/**
 * What an {@link AssistantView} asks of the program around it. Every method is optional: a
 * feature whose method your host doesn't override is not offered (its button or link isn't
 * shown), except where a method says what happens without it. Called on the Swing thread.
 *
 * <pre>{@code
 * AssistantViewHost host = new AssistantViewHost() {
 *     @Override
 *     public LogViewer shownViewer() {
 *         return myTabs.selectedViewer();          // the log the person is looking at
 *     }
 *
 *     @Override
 *     public void showViewer(LogViewer viewer) {
 *         myTabs.select(viewer);                   // after a line link: its tab in front
 *     }
 * };
 * }</pre>
 */
public interface AssistantViewHost {

    /**
     * The viewer the person is looking at now, or null. The assistant is told it is the log shown,
     * with the lines chosen in it, and suggests questions about it. It has to be shared with the
     * assistant's tools ({@code viewer.shareWith(tools)}). Without this, the assistant is told
     * which logs are open, none of them as the one shown.
     */
    default LogViewer shownViewer() {
        return null;
    }

    /**
     * Brings a viewer into view (selects its tab, raises its window): after a line link in an
     * answer, Find in the Log or Open in Query has done its work in it. Without this, the viewer
     * still goes to the lines, wherever it is.
     */
    default void showViewer(LogViewer viewer) {}

    /**
     * A line link in an answer ({@code [app.log:120-124]}) to a log shared with the tools: the
     * viewer has selected lines {@code from} to {@code to} (from 1) already. By default this calls
     * {@link #showViewer}.
     */
    default void openLine(LogViewer viewer, long from, long to) {
        showViewer(viewer);
    }

    /**
     * Opens a file that isn't in a viewer of yours at a line (from 1; 0: where it opens): a link to
     * a log the assistant opened itself, or a heap dump it read. Offered: those links work, and
     * Open Heap Dump.
     */
    default void openFile(Path file, long line) {}

    /**
     * Shows your own settings for the assistant. Without this, its settings button opens
     * Logsift's assistant settings (who answers, what it's told, the audit) in a dialog.
     */
    default void showSettings(AssistantView view) {}

    /**
     * Hides the assistant (the × in its header). Keep the view to show it again; close it when
     * your program is done with it. Offered: the × button.
     */
    default void hide(AssistantView view) {}

    /**
     * Where the assistant is now. With room (a tab or window of its own, 720 pixels or wider),
     * it shows the chats at its left; beside a log it keeps to the conversation.
     */
    default AssistantView.Placement placement() {
        return AssistantView.Placement.TAB;
    }

    /** Moves the assistant there (and remembers it). Offered: the move button in its header. */
    default void move(AssistantView view, AssistantView.Placement to) {}

    /** Brings the assistant into view (the audit opens a question in its chat). */
    default void showAssistant(AssistantView view) {}

    /**
     * An answer is done (or stopped, or failed): for a notification or a badge while the
     * assistant is out of view. {@code chat} is the chat's title.
     */
    default void answered(AssistantView view, String chat) {}
}
