package logsift.forms;

import java.util.EventListener;

/**
 * Told about every change to a {@link LogsiftGrid}'s rows: a person's edits, pastes, fills,
 * added and deleted rows, undo and redo, and the program's own changes. Called on the Swing
 * thread, after the change.
 */
@FunctionalInterface
public interface GridListener extends EventListener {
    /** The rows changed as {@code change} says. */
    void gridChanged(GridChange change);
}
