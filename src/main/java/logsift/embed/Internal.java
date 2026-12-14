package logsift.embed;

/**
 * Logsift's own wiring between its parts. Not for programs: it may change in any release; use
 * {@link LogsiftTools} and the types in {@code logsift.ui} the guide lists.
 */
public final class Internal {
    private Internal() {
    }

    /** The workspace behind {@code tools}, for Logsift's assistant view. */
    public static logsift.agent.Workspace workspace(LogsiftTools tools) {
        return tools.workspace();
    }
}
