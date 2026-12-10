package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.prefs.Preferences;
import javax.swing.Action;
import javax.swing.SwingUtilities;
import logsift.core.BookmarkStore;
import logsift.core.SearchQuery;
import logsift.embed.LogsiftTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The log viewer as another program uses it (without a display): what it remembers stays in its
 * own context, closing stops its work, its actions follow its state, and what it needs from the
 * program is optional.
 */
class LogViewerTest {
    @TempDir
    Path dir;
    Path log;
    Path homeA;
    Path homeB;

    @BeforeEach
    void files() throws Exception {
        log = dir.resolve("logs").resolve("app.log");
        Files.createDirectories(log.getParent());
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            b.append(String.format("2026-11-26 10:%02d:%02d %s order %d%s%n", i / 60, i % 60,
                    i % 17 == 0 ? "ERROR" : "INFO ", i, i == 40 ? " failed" : ""));
            if (i == 41) {
                b.append("java.lang.IllegalStateException: no stock\n");
                b.append("\tat com.example.OrderService.reserve(OrderService.java:42)\n");
            }
        }
        Files.writeString(log, b);
        homeA = dir.resolve("hostA");
        homeB = dir.resolve("hostB");
    }

    private static <T> T onEdt(Callable<T> c) throws Exception {
        AtomicReference<T> out = new AtomicReference<>();
        AtomicReference<Exception> err = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                out.set(c.call());
            } catch (Exception e) {
                err.set(e);
            }
        });
        if (err.get() != null) {
            throw err.get();
        }
        return out.get();
    }

    private static void waitFor(BooleanSupplier onEdtCheck, String what) throws Exception {
        long end = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < end) {
            if (onEdt(onEdtCheck::getAsBoolean)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private LogViewer open(LogsiftContext ctx, LogViewerHost host) throws Exception {
        LogViewer v = onEdt(() -> LogViewer.opener(ctx).host(host).open(log));
        waitFor(() -> !v.isReading() && v.lineCount() > 200, "the log read");
        return v;
    }

    @Test
    void twoContextsShareNothingTheyRemember() throws Exception {
        LogsiftContext a = LogsiftContext.of(homeA);
        LogsiftContext b = LogsiftContext.of(homeB);
        LogViewer va = open(a, new LogViewerHost() {});
        LogViewer vb = open(b, new LogViewerHost() {});
        try {
            onEdt(() -> {
                va.setBookmark(7, "the start");
                va.context().prefs().putBoolean("wrap", true);
                ((LogTab) va).context().findHistory().add(new SearchQuery("order 40", false, false, false));
                return null;
            });
            assertEquals(Map.of(7L, "the start"), onEdt(va::bookmarkedLines));
            assertTrue(Files.exists(BookmarkStore.file(homeA, log)), "kept in A's folder");
            assertFalse(Files.exists(BookmarkStore.file(homeB, log)), "not in B's");
            assertFalse(Files.exists(BookmarkStore.file(LogsiftContext.standard().home(), log)), "not in Logsift's own");
            // B looks at its bookmark file every 2 s: it still has none
            Thread.sleep(2300);
            assertTrue(onEdt(vb::bookmarkedLines).isEmpty(), "B has no bookmarks");
            assertEquals(1, ((LogTab) va).context().findHistory().entries().size());
            assertTrue(((LogTab) vb).context().findHistory().entries().isEmpty(), "B's recent searches");
            assertFalse(b.preferences().getBoolean("wrap", false));
            assertTrue(Files.readString(homeA.resolve("settings.properties")).contains("wrap"),
                    "A's choices are in a file in its folder");

            // filters and position are remembered per context when the viewer closes
            onEdt(() -> {
                va.addFilter("order 4", LogViewer.FilterMode.SHOW);
                va.goToLine(41);
                return null;
            });
            waitFor(() -> va.selectedLine() == 41, "line 41 selected");
            onEdt(() -> {
                va.close();
                return null;
            });
            assertNotNull(a.loadFileState(log), "A remembers the file");
            assertEquals(null, b.loadFileState(log), "B doesn't");
            LogViewer again = open(a, new LogViewerHost() {});
            try {
                waitFor(again::isFiltering, "the filter back");
                waitFor(() -> again.selectedLine() == 41, "back at line 41");
            } finally {
                onEdt(() -> {
                    again.close();
                    return null;
                });
            }
        } finally {
            onEdt(() -> {
                va.close();
                vb.close();
                return null;
            });
        }
    }

    @Test
    void viewersOfTheirOwnContextNeverTouchLogsiftsOwnSettings() throws Exception {
        // Logsift's own folder and preferences, fresh for this test: nothing may appear in them
        String wasHome = System.getProperty("logsift.home");
        String wasPrefs = System.getProperty("logsift.prefs");
        Path logsiftHome = dir.resolve("logsift-own-home");
        String node = "/logsift-test/embed-untouched-" + Long.toHexString(System.nanoTime());
        System.setProperty("logsift.home", logsiftHome.toString());
        System.setProperty("logsift.prefs", node);
        try {
            LogViewer v = open(LogsiftContext.of(homeA), new LogViewerHost() {});
            onEdt(() -> {
                v.setBookmark(3, "");
                v.addFilter("ERROR", LogViewer.FilterMode.SHOW);
                v.openFindBar("order 12");
                v.setWrap(true);
                v.actions().matchingOnly().actionPerformed(null);
                ((LogTab) v).setValuesTreeVisible(false);
                return null;
            });
            waitFor(v::isFiltering, "filtered");
            onEdt(() -> {
                v.findNext();
                v.close();
                return null;
            });
            assertFalse(Files.exists(logsiftHome), "nothing in Logsift's folder");
            Preferences own = Preferences.userRoot().node(node);
            assertEquals(0, own.keys().length, "nothing in Logsift's preferences: " + List.of(own.keys()));
            assertEquals(0, own.childrenNames().length);
            own.removeNode();
            assertTrue(Files.exists(homeA.resolve("files")), "the viewer's own folder has its memory");
        } finally {
            restore("logsift.home", wasHome);
            restore("logsift.prefs", wasPrefs);
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void preferencesInAFileSurviveARestart() throws Exception {
        Path f = dir.resolve("p").resolve("settings.properties");
        Preferences p = FilePreferences.root(f);
        p.put("a", "1");
        p.node("chat").node("audit").putInt("width", 640);
        Preferences again = FilePreferences.root(f);
        assertEquals("1", again.get("a", null));
        assertEquals(640, again.node("chat").node("audit").getInt("width", 0));
        assertEquals(List.of("chat"), List.of(again.childrenNames()));
        again.node("chat").removeNode();
        assertEquals(0, FilePreferences.root(f).node("chat").node("audit").getInt("width", 0));
    }

    @Test
    void aContextNeedsAFolder() {
        assertThrows(IllegalStateException.class, () -> LogsiftContext.builder().build());
        assertEquals(AppState.home(), LogsiftContext.standard().home(), "Logsift's own is AppState's");
    }

    @Test
    void closingStopsTimersAndThreads() throws Exception {
        LogViewer v = open(LogsiftContext.of(homeA), new LogViewerHost() {});
        LogTab t = (LogTab) v;
        onEdt(() -> {
            v.setFollow(true);
            return null;
        });
        assertTrue(onEdt(t::timersRunningForTest), "its timers run while open");
        List<String> listened = new ArrayList<>();
        v.addListener(new LogViewer.Listener() {
            @Override
            public void closed(LogViewer viewer) {
                listened.add("closed");
            }
        });
        onEdt(() -> {
            v.close();
            return null;
        });
        assertTrue(v.isClosed());
        assertFalse(onEdt(t::timersRunningForTest), "timers stopped");
        assertEquals(List.of("closed"), listened);
        String reader = "logsift-index-" + log.getFileName();
        long end = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < end && Thread.getAllStackTraces().keySet().stream()
                .anyMatch(th -> th.getName().startsWith(reader) && th.isAlive())) {
            Thread.sleep(50);
        }
        assertFalse(Thread.getAllStackTraces().keySet().stream()
                .anyMatch(th -> th.getName().startsWith(reader) && th.isAlive()), "the file's reader stopped");
        onEdt(() -> {
            v.close(); // twice is fine
            return null;
        });
    }

    @Test
    void actionsFollowTheViewersState() throws Exception {
        LogViewer v = open(LogsiftContext.of(homeA), new LogViewerHost() {});
        LogViewerActions a = v.actions();
        assertEquals(18, a.all().size());
        for (Action x : a.all()) {
            assertNotNull(x.getValue(Action.NAME));
        }
        assertNotNull(a.find().getValue(Action.ACCELERATOR_KEY), "find has its shortcut");
        assertNotNull(a.find().getValue(Action.SMALL_ICON), "and its icon");
        assertFalse(a.split().isEnabled(), "this host doesn't place copies");
        assertFalse(a.nextBookmark().isEnabled(), "no bookmarks yet");
        waitFor(() -> a.goToTime().isEnabled(), "timestamps found");
        onEdt(() -> {
            v.goToLine(10);
            return null;
        });
        waitFor(() -> v.selectedLine() == 10, "line 10");
        onEdt(() -> {
            a.toggleBookmark().actionPerformed(null);
            return null;
        });
        assertEquals(Map.of(10L, ""), onEdt(v::bookmarkedLines));
        assertTrue(a.nextBookmark().isEnabled(), "a bookmark to go to");
        assertEquals(Boolean.FALSE, a.follow().getValue(Action.SELECTED_KEY));
        onEdt(() -> {
            a.follow().actionPerformed(null);
            return null;
        });
        assertTrue(v.isFollow(), "follow on");
        assertEquals(Boolean.TRUE, a.follow().getValue(Action.SELECTED_KEY), "the action shows it");
        onEdt(() -> {
            v.close();
            return null;
        });
        for (Action x : a.all()) {
            assertFalse(x.isEnabled(), x.getValue(Action.NAME) + " disabled once closed");
        }
    }

    @Test
    void whatTheHostDoesntDoIsNotOffered() throws Exception {
        LogViewer bare = open(LogsiftContext.of(homeA), new LogViewerHost() {});
        List<String> opened = new ArrayList<>();
        LogViewerHost full = new LogViewerHost() {
            @Override
            public void openSource(LogViewer viewer, String className, String fileName, int line) {
                opened.add(className + " " + fileName + ":" + line);
            }

            @Override
            public void defineFormat(LogViewer viewer) {}

            @Override
            public void placeCopy(LogViewer source, LogViewer copy) {}
        };
        LogViewer rich = open(LogsiftContext.of(homeB), full);
        try {
            assertEquals(java.util.Set.of(), HostAdapter.offered(new LogViewerHost() {}));
            assertEquals(java.util.EnumSet.of(LogTab.Feature.OPEN_SOURCE, LogTab.Feature.DEFINE_FORMAT),
                    HostAdapter.offered(full));
            assertTrue(rich.actions().split().isEnabled(), "this host places copies");
            assertFalse(((LogTab) bare).defineFormatOfferedForTest());
            assertTrue(((LogTab) rich).defineFormatOfferedForTest());
            // the stack frame's line (line 44: after 42 log lines and the exception's)
            for (LogViewer v : List.of(bare, rich)) {
                onEdt(() -> {
                    v.goToLine(44);
                    return null;
                });
                waitFor(() -> v.selectedLine() == 44, "the frame's line");
            }
            List<String> bareMenu = onEdt(((LogTab) bare)::popupForTest);
            List<String> richMenu = onEdt(((LogTab) rich)::popupForTest);
            assertTrue(bareMenu.stream().noneMatch(s -> s.contains("in Editor")), bareMenu.toString());
            assertTrue(bareMenu.stream().noneMatch(s -> s.contains("Assistant")), bareMenu.toString());
            assertTrue(bareMenu.stream().anyMatch(s -> s.contains("Bookmark")), "its own items stay: " + bareMenu);
            assertTrue(richMenu.stream().anyMatch(s -> s.contains("in Editor")), richMenu.toString());
        } finally {
            onEdt(() -> {
                bare.close();
                rich.close();
                return null;
            });
        }
    }

    @Test
    void theToolsSeeTheViewersLog() throws Exception {
        LogsiftContext ctx = LogsiftContext.of(homeA);
        LogViewer v = open(ctx, new LogViewerHost() {});
        try (LogsiftTools tools = LogsiftTools.builder().home(ctx.home()).root(dir).workingDir(dir)
                .waitMillis(30_000).build()) {
            String handle = v.shareWith(tools);
            assertEquals("log:1", handle);
            LogsiftTools.Result open = tools.call("list_open", Map.of());
            assertTrue(open.text().contains("log:1") && open.text().contains("app.log"), open.text());
            LogsiftTools.Result found = tools.call("search", Map.of("log", handle, "query", "failed"));
            assertFalse(found.error(), found.text());
            assertTrue(found.text().contains("41"), "the line as shown: " + found.text());
            onEdt(() -> {
                v.close();
                return null;
            });
            assertTrue(tools.call("list_open", Map.of()).text().startsWith("No logs open"), "forgotten when closed");
        }
    }

    @Test
    void opensInTheBackgroundAndSaysWhyNot() throws Exception {
        LogViewer v = LogViewer.opener(LogsiftContext.of(homeA)).openLater(log).get(20, TimeUnit.SECONDS);
        try {
            assertEquals(log.toAbsolutePath().normalize(), v.path());
            assertTrue(onEdt(v::statusText).contains("app.log"));
        } finally {
            onEdt(() -> {
                v.close();
                return null;
            });
        }
        var missing = LogViewer.opener(LogsiftContext.of(homeA)).openLater(dir.resolve("nope.log"));
        var e = assertThrows(java.util.concurrent.ExecutionException.class, () -> missing.get(20, TimeUnit.SECONDS));
        assertTrue(e.getCause() instanceof java.io.IOException, String.valueOf(e.getCause()));
        assertThrows(IllegalStateException.class, () -> LogViewer.opener(LogsiftContext.of(homeA)).open(log),
                "only on the Swing thread");
    }
}
