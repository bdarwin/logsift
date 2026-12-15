package logsift.ui;

import java.nio.file.Path;

/**
 * What Logsift's window does for its thread dump, GC, profile and heap tabs, done here for a
 * {@link JvmView} in another program or handed to the program's {@link JvmViewHost}. A feature
 * is offered when the program's host overrides its method.
 */
final class JvmHostAdapter {
    private final JvmViewHost host;
    private final boolean opensLines;
    private final boolean showsThreads;
    private final boolean comparesHeaps;
    private JvmFileView view;

    JvmHostAdapter(JvmViewHost host) {
        this.host = host;
        Class<?> c = host.getClass();
        opensLines = overrides(c, "openLine", Path.class, long.class);
        showsThreads = overrides(c, "showThreads", String.class, String.class);
        comparesHeaps = overrides(c, "compareHeapDumps", Path.class, Path.class);
    }

    void attach(JvmFileView v) {
        this.view = v;
    }

    private static boolean overrides(Class<?> c, String name, Class<?>... params) {
        try {
            return c.getMethod(name, params).getDeclaringClass() != JvmViewHost.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    boolean opensLines() {
        return opensLines;
    }

    /** A line (0-based, as the views count) of a GC log, shown by the program (from 1). */
    void openLine(Path file, long line) {
        if (opensLines) {
            host.openLine(file, line + 1);
        }
    }

    boolean showsThreads() {
        return showsThreads;
    }

    void showThreads(String name, String threadDump) {
        if (showsThreads) {
            host.showThreads(name, threadDump);
        }
    }

    /** Two heap dumps compared by the program, or in this view in the dump's place. */
    void compareHeapDumps(Path before, Path after) {
        if (comparesHeaps) {
            host.compareHeapDumps(before, after);
        } else if (view != null) {
            view.compareHeapDumps(before, after);
        }
    }
}
