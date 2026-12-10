package logsift.ui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import logsift.core.SearchQuery;

/**
 * A log tab's owner when the tab is a {@link LogViewer} in another program: what Logsift's window
 * does for its tabs, done here or handed to the program's {@link LogViewerHost}. A feature is
 * offered when the program's host overrides its method.
 */
final class HostAdapter implements LogTab.Host {
    private final LogViewerHost host;
    private final Set<LogTab.Feature> offered;
    private LogTab tab;

    HostAdapter(LogViewerHost host) {
        this.host = host;
        this.offered = offered(host);
    }

    void attach(LogTab t) {
        this.tab = t;
    }

    LogViewerHost host() {
        return host;
    }

    /** The features the host's class overrides the methods of. */
    static Set<LogTab.Feature> offered(LogViewerHost host) {
        Set<LogTab.Feature> out = EnumSet.noneOf(LogTab.Feature.class);
        Class<?> c = host.getClass();
        if (overrides(c, "openSource", LogViewer.class, String.class, String.class, int.class)) {
            out.add(LogTab.Feature.OPEN_SOURCE);
        }
        if (overrides(c, "askAssistant", LogViewer.class, String.class)) {
            out.add(LogTab.Feature.ASSISTANT);
        }
        if (overrides(c, "analyzeThreadDumps", LogViewer.class)) {
            out.add(LogTab.Feature.THREAD_DUMPS);
        }
        if (overrides(c, "showThread", LogViewer.class, String.class)) {
            out.add(LogTab.Feature.SHOW_THREAD);
        }
        if (overrides(c, "analyzeGc", LogViewer.class)) {
            out.add(LogTab.Feature.GC);
        }
        if (overrides(c, "explainCrash", LogViewer.class)) {
            out.add(LogTab.Feature.CRASH);
        }
        if (overrides(c, "openHeapDump", LogViewer.class, long.class)) {
            out.add(LogTab.Feature.HEAP_DUMP);
        }
        if (overrides(c, "defineFormat", LogViewer.class)) {
            out.add(LogTab.Feature.DEFINE_FORMAT);
        }
        if (overrides(c, "showSettings", LogViewer.class, String.class)) {
            out.add(LogTab.Feature.SETTINGS);
        }
        if (overrides(c, "searchInFolder", String.class)) {
            out.add(LogTab.Feature.SEARCH_IN_FOLDER);
        }
        if (overrides(c, "compareCsv", LogViewer.class)) {
            out.add(LogTab.Feature.COMPARE_CSV);
        }
        if (overrides(c, "openAt", Path.class, long.class)) {
            out.add(LogTab.Feature.OPEN_AT);
        }
        return out;
    }

    /** Whether the host can place a second viewer of the same log (Split). */
    static boolean placesCopies(LogViewerHost host) {
        return overrides(host.getClass(), "placeCopy", LogViewer.class, LogViewer.class);
    }

    private static boolean overrides(Class<?> c, String name, Class<?>... params) {
        try {
            return c.getMethod(name, params).getDeclaringClass() != LogViewerHost.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    @Override
    public boolean offers(LogTab.Feature f) {
        return offered.contains(f);
    }

    @Override
    public void tabStatusChanged(LogTab t) {
        // the viewer tells its listeners itself
    }

    @Override
    public void runFindAll(SearchQuery q) {
        if (tab != null) {
            tab.findAll(q);
        }
    }

    @Override
    public void defineFormat(LogTab t) {
        host.defineFormat(t);
    }

    @Override
    public void fillFormatMenu(LogTab t, javax.swing.JPopupMenu menu) {
        LogTab.formatMenu(menu, t, t.context().customFormats(),
                offers(LogTab.Feature.DEFINE_FORMAT) ? () -> host.defineFormat(t) : null,
                offers(LogTab.Feature.SETTINGS) ? () -> host.showSettings(t, SettingsDialog.FORMATS) : null);
    }

    @Override
    public void setValuesTree(boolean on) {
        if (tab != null) {
            tab.context().prefs().putBoolean("valuesTree", on);
            tab.setValuesTreeVisible(on);
        }
    }

    @Override
    public void analyzeThreads(LogTab t) {
        host.analyzeThreadDumps(t);
    }

    @Override
    public void analyzeGc(LogTab t) {
        host.analyzeGc(t);
    }

    @Override
    public void showSettings(String page) {
        host.showSettings(tab, page);
    }

    @Override
    public void explainCrash(LogTab t) {
        host.explainCrash(t);
    }

    @Override
    public void showThread(LogTab t, String thread) {
        host.showThread(t, thread);
    }

    @Override
    public void openSource(LogTab t, logsift.core.Exceptions.Frame frame) {
        host.openSource(t, frame.cls(), frame.file(), Math.max(0, frame.line()));
    }

    @Override
    public List<LogTab> openLogs() {
        List<LogTab> out = new ArrayList<>();
        if (tab != null) {
            out.add(tab);
        }
        for (LogViewer v : host.otherViewers()) {
            if (v instanceof LogTab t && t != tab && !t.isClosed()) {
                out.add(t);
            }
        }
        return out;
    }

    @Override
    public void openAt(Path file, long line, SearchQuery q) {
        host.openAt(file, line + 1);
    }

    @Override
    public void searchInFolder(String text) {
        host.searchInFolder(text);
    }

    @Override
    public void askAssistant(LogTab t, String question) {
        host.askAssistant(t, question);
    }

    @Override
    public void openHeapDumpOf(LogTab t, long line) {
        host.openHeapDump(t, line + 1);
    }

    @Override
    public void compareCsv(LogTab t) {
        host.compareCsv(t);
    }
}
