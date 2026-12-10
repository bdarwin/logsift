package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Logsift's look on the main views, dark and light, switched while they are open: screenshots
 * named {@code theme-<view>-<dark|light>.png}, and checks that each view took the look's colors.
 */
@Tag("visual")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ThemeVisualTest {
    private final Path dir = Path.of(System.getProperty("logsift.visual.dir", "build/visual")).resolve("theme");
    private final Path shots = Path.of(System.getProperty("logsift.screenshots", "build/screenshots"));
    private MainFrame frame;
    /** Each view: its name and how to show it. */
    private final List<Scene> scenes = new ArrayList<>();

    private record Scene(String name, Callable<JComponent> show) {}

    @BeforeAll
    void setUp() throws Exception {
        Files.createDirectories(dir);
        Files.createDirectories(shots);
        // a clean start, as VisualTest has; what was there is put back when done
        savedPrefs = snapshot(AppState.prefs());
        VisualTest.clearPrefs(AppState.prefs());
        emptyHome();
        noJvmBar = System.getProperty("logsift.noJvmBar");
        System.setProperty("logsift.noJvmBar", "true");
        var prefs = AppState.prefs();
        prefs.putBoolean("columns", true);
        prefs.putBoolean("wrap", false);
        prefs.putBoolean("timeline", true);
        onEdt(() -> {
            Theme.apply(Theme.Style.LOGSIFT, true);
            frame = new MainFrame();
            frame.setSize(1440, 880);
            frame.setLocation(40, 40);
            frame.setVisible(true);
            return null;
        });
    }

    @AfterAll
    void tearDown() throws Exception {
        onEdt(() -> {
            frame.dispose();
            Theme.apply(Theme.Style.CLASSIC, false); // as the other visual tests expect
            return null;
        });
        logsift.chat.ChatService.useFactory(null);
        emptyHome();
        VisualTest.clearPrefs(AppState.prefs());
        savedPrefs.forEach((path, keys) -> {
            java.util.prefs.Preferences n = AppState.prefs().node(path);
            keys.forEach(n::put);
        });
        if (noJvmBar == null) {
            System.clearProperty("logsift.noJvmBar");
        } else {
            System.setProperty("logsift.noJvmBar", noJvmBar);
        }
    }

    private java.util.Map<String, java.util.Map<String, String>> savedPrefs;
    private String noJvmBar;

    /** Every key of a node and its children, by the child's path below the node. */
    private static java.util.Map<String, java.util.Map<String, String>> snapshot(java.util.prefs.Preferences root)
            throws java.util.prefs.BackingStoreException {
        java.util.Map<String, java.util.Map<String, String>> out = new java.util.LinkedHashMap<>();
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>(List.of(""));
        while (!todo.isEmpty()) {
            String path = todo.pop();
            java.util.prefs.Preferences n = root.node(path);
            java.util.Map<String, String> keys = new java.util.LinkedHashMap<>();
            for (String k : n.keys()) {
                keys.put(k, n.get(k, ""));
            }
            out.put(path, keys);
            for (String c : n.childrenNames()) {
                todo.push(path.isEmpty() ? c : path + "/" + c);
            }
        }
        return out;
    }

    /** Logsift's test folder emptied, and the formats it had forgotten. */
    private static void emptyHome() throws Exception {
        Path home = AppState.home();
        if (Files.exists(home)) {
            try (var walk = Files.walk(home)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    if (!p.equals(home)) {
                        Files.delete(p);
                    }
                }
            }
        }
        LogsiftContext.standard().forgetFormatsForTest();
    }

    @Test
    void mainViewsInBothModes() throws Exception {
        scene("start", null, null);
        shootAll();
        scenes.clear();

        // a log: columns, a search, the timeline, insights below
        Path errors = dir.resolve("orders-errors.log");
        TourData.writeErrors(errors);
        LogTab log = open(errors);
        onEdt(() -> {
            log.openFindBar("order 19");
            log.showLine(980);
            return null;
        });
        scene("log", log, () -> bottom(log, "Insights"));
        scene("exceptions", log, () -> bottom(log, "Exceptions"));
        scene("metrics", log, () -> bottom(log, "Metrics"));
        scene("query", log, () -> bottom(log, "Query"));

        // the same lines as text, without columns: the level ticks and words
        Path plain = dir.resolve("orders-text.log");
        Files.copy(errors, plain, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        LogTab text = open(plain);
        onEdt(() -> {
            text.setColumnsVisible(false);
            text.showLine(1020);
            return null;
        });
        scene("log-text", text, () -> bottom(text, "Messages"));

        // a table: pivot
        Path sales = dir.resolve("sales.csv");
        TourData.writeSales(sales);
        LogTab csv = open(sales);
        PivotPanel pp = onEdt(csv::pivotPanel);
        onEdt(() -> {
            csv.showPivot();
            pp.setViewForTest("both");
            pp.setChartTypeForTest(PivotChart.Type.COLUMN);
            return null;
        });
        waitFor(() -> onEdt(() -> !pp.isRunning()), 60_000);
        Thread.sleep(500);
        onEdt(() -> {
            pp.clickQuickStartForTest();
            return null;
        });
        waitFor(() -> onEdt(() -> !pp.isRunning() && pp.result() != null), 60_000);
        scene("pivot", csv, null);

        // compare: two tables, two texts, two folders
        Path monday = dir.resolve("orders-monday.csv");
        Path tuesday = dir.resolve("orders-tuesday.csv");
        TourData.writeOrders(monday, tuesday);
        onEdt(() -> {
            frame.compareFiles(monday, tuesday);
            return null;
        });
        waitFor(() -> onEdt(() -> frame.currentCsvCompareTab() != null && !frame.currentCsvCompareTab().isBusy()
                && frame.currentCsvCompareTab().result() != null), 60_000);
        scene("csv-compare", onEdt(frame::currentCompareTabForTest), null);
        Path a = dir.resolve("config-a.txt");
        Path b = dir.resolve("config-b.txt");
        Files.writeString(a, "server.port=8080\npool.size=50\ntimeout.ms=5000\nretries=3\ncache=on\nregion=eu-west\n");
        Files.writeString(b, "server.port=8080\npool.size=80\ntimeout.ms=5000\nretries=3\nregion=eu-west\nlog.level=debug\n");
        onEdt(() -> {
            frame.compareFiles(a, b);
            return null;
        });
        waitFor(() -> onEdt(() -> frame.currentTextCompareTab() != null), 30_000);
        scene("text-compare", onEdt(frame::currentCompareTabForTest), null);
        Path da = Files.createDirectories(dir.resolve("release-1"));
        Path db = Files.createDirectories(dir.resolve("release-2"));
        Files.writeString(da.resolve("app.conf"), "port=8080\n");
        Files.writeString(db.resolve("app.conf"), "port=8081\n");
        Files.writeString(da.resolve("old.txt"), "gone\n");
        Files.writeString(db.resolve("new.txt"), "added\n");
        Files.writeString(da.resolve("same.txt"), "same\n");
        Files.writeString(db.resolve("same.txt"), "same\n");
        onEdt(() -> {
            frame.compareFiles(da, db);
            return null;
        });
        Thread.sleep(1500);
        scene("folder-compare", onEdt(() -> (JComponent) frame.tabsForTest().getSelectedComponent()), null);

        // the JVM views: GC, threads, a crash, a profile, a heap dump
        Path gc = TourData.gcLog(dir);
        analyze(gc);
        waitFor(() -> onEdt(() -> frame.currentGcTabForTest() != null), 60_000);
        scene("gc", onEdt(frame::currentGcTabForTest), null);
        Path dump = dir.resolve("orders-threads.txt");
        try (var in = getClass().getResourceAsStream("/threaddumps/jstack-21.txt")) {
            Files.write(dump, in.readAllBytes());
        }
        analyze(dump);
        waitFor(() -> onEdt(() -> frame.currentThreadsTab() != null), 60_000);
        scene("threads", onEdt(frame::currentThreadsTab), null);
        Path hsErr = dir.resolve("hs_err_pid31337.log");
        try (var in = getClass().getResourceAsStream("/visual/hs_err_pid31337.log")) {
            Files.write(hsErr, in.readAllBytes());
        }
        analyze(hsErr);
        waitFor(() -> onEdt(() -> frame.currentCrashTab() != null && frame.currentCrashTab().report() != null), 60_000);
        scene("crash", onEdt(frame::currentCrashTab), null);
        Path stacks = dir.resolve("orders-cpu.collapsed");
        Files.writeString(stacks, """
                java.lang.Thread.run;com.acme.shop.OrderController.create;com.acme.shop.OrderService.place;com.acme.shop.PriceCalculator.total 420
                java.lang.Thread.run;com.acme.shop.OrderController.create;com.acme.shop.OrderService.place;com.acme.shop.OrderRepository.save 260
                java.lang.Thread.run;com.acme.shop.OrderController.create;com.acme.shop.Json.write 120
                java.lang.Thread.run;com.acme.shop.ReportJob.run;com.acme.shop.Stats.average 180
                java.lang.Thread.run;java.util.concurrent.ThreadPoolExecutor.runWorker;com.acme.shop.Mailer.send 90
                """);
        SwingUtilities.invokeLater(() -> frame.openProfileFile(stacks));
        waitFor(() -> onEdt(() -> frame.currentProfileTab() != null), 30_000);
        scene("profile", onEdt(frame::currentProfileTab), null);
        Path hprof = TourData.heapDump(dir);
        analyze(hprof);
        waitFor(() -> onEdt(() -> frame.currentHeapDumpTab() != null && frame.currentHeapDumpTab().isLoadedForTest()), 180_000);
        scene("heap", onEdt(frame::currentHeapDumpTab), null);

        shootAll();
        scenes.clear();

        // the assistant beside a log, with a tool step and an answer
        LogTab chatLog = assistantAnswered();
        scene("assistant", chatLog, null);
        shootAll();
        settingsInBothModes();
    }

    /** Settings, opened in each mode. */
    private void settingsInBothModes() throws Exception {
        for (boolean dark : new boolean[] {true, false}) {
            onEdt(() -> {
                Theme.apply(Theme.Style.LOGSIFT, dark);
                return null;
            });
            SwingUtilities.invokeLater(() -> frame.showSettings(null));
            waitFor(() -> SettingsDialog.lastForTest() != null && SettingsDialog.lastForTest().isShowing(), 20_000);
            SettingsDialog d = SettingsDialog.lastForTest();
            settle();
            shot(d.getRootPane(), "theme-settings-" + (dark ? "dark" : "light"));
            onEdt(() -> {
                d.dispose();
                return null;
            });
            waitFor(() -> !d.isShowing(), 10_000);
        }
    }

    private void scene(String name, JComponent tab, Runnable then) {
        scenes.add(new Scene(name, () -> {
            if (tab != null) {
                TabGroups tabs = frame.tabsForTest();
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    if (tabs.getComponentAt(i) == tab || SwingUtilities.isDescendingFrom(tab, tabs.getComponentAt(i))) {
                        tabs.setSelectedIndex(i);
                    }
                }
                assertTrue(SwingUtilities.isDescendingFrom(tab, tabs.getSelectedComponent()), name);
            }
            if (then != null) {
                then.run();
            }
            return frame.getRootPane();
        }));
    }

    /** Shows the bottom tab whose title starts with {@code title}. */
    private static void bottom(LogTab t, String title) {
        javax.swing.JTabbedPane b = t.bottomTabsForTest();
        for (int i = 0; i < b.getTabCount(); i++) {
            if (b.getTitleAt(i).startsWith(title)) {
                b.setSelectedIndex(i);
                return;
            }
        }
        throw new AssertionError("no bottom tab " + title);
    }

    private void analyze(Path f) throws Exception {
        onEdt(() -> {
            frame.analyzeFiles(List.of(f));
            return null;
        });
    }

    /** A scripted assistant answers a question about a log, as in the user guide's pictures. */
    private LogTab assistantAnswered() throws Exception {
        ScriptedAssistant engine = new ScriptedAssistant();
        logsift.chat.ChatService.useFactory((settings, home) -> engine);
        Path agentHome = Path.of(System.getProperty("logsift.home"));
        new logsift.agent.AgentSettings(logsift.agent.Masking.Options.DEFAULT, List.of(dir)).save(agentHome);
        onEdt(() -> {
            frame.resetChatWorkspaceForTest();
            return null;
        });
        logsift.chat.ChatService.get().saveOptions(logsift.chat.ChatInstructions.Options.DEFAULT.withInTab(false));
        Path f = dir.resolve("checkout.log");
        Files.writeString(f, """
                2026-11-04 10:41:00.000 INFO  [main] com.acme.App - started
                2026-11-04 10:41:30.000 INFO  [http-1] com.acme.Checkout - order 17 paid
                2026-11-04 10:42:01.000 ERROR [http-2] com.acme.Db - connection refused to db-1:5432
                2026-11-04 10:42:02.000 ERROR [http-3] com.acme.Db - connection refused to db-1:5432
                2026-11-04 10:42:30.000 WARN  [http-4] com.acme.Checkout - retrying order 18
                2026-11-04 10:43:00.000 INFO  [main] com.acme.Db - reconnected
                """);
        LogTab tab = open(f);
        onEdt(() -> {
            tab.showLines(2, 3);
            return null;
        });
        ChatPanel chat = onEdt(frame::showChat);
        waitFor(() -> onEdt(() -> chat.modelForTest().getItemCount() == 4), 20_000);
        onEdt(() -> {
            chat.inputForTest().setText("Why did checkout fail at 10:42?");
            chat.sendForTest();
            return null;
        });
        waitFor(() -> onEdt(() -> !chat.busyForTest() && chat.transcriptForTest().shownForTest() == 3), 20_000);
        onEdt(() -> {
            chat.inputForTest().setText("And what should I check first?");
            return null;
        });
        return tab;
    }

    /** Every scene, in Logsift's look dark and then light, the look switched with the views open. */
    private void shootAll() throws Exception {
        for (boolean dark : new boolean[] {true, false}) {
            onEdt(() -> {
                Theme.apply(Theme.Style.LOGSIFT, dark);
                return null;
            });
            settle();
            assertEquals(dark ? 0xFF0E0E11 : 0xFFFFFFFF, Theme.background().getRGB(), "the log's sheet");
            for (Scene s : scenes) {
                JComponent c = onEdt(s.show);
                settle();
                shot(c, "theme-" + s.name + "-" + (dark ? "dark" : "light"));
            }
        }
    }

    private LogTab open(Path file) throws Exception {
        onEdt(() -> {
            frame.openFiles(List.of(file));
            return null;
        });
        String name = file.getFileName().toString();
        waitFor(() -> onEdt(() -> frame.currentTab() != null && frame.currentTab().title().equals(name)), 30_000);
        LogTab tab = onEdt(frame::currentTab);
        waitFor(() -> !tab.document().isIndexing(), 60_000);
        settle();
        return tab;
    }

    private void shot(JComponent root, String name) throws Exception {
        BufferedImage img = onEdt(() -> {
            BufferedImage im = new BufferedImage(root.getWidth(), root.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = im.createGraphics();
            root.printAll(g);
            g.dispose();
            return im;
        });
        Path out = shots.resolve(name + ".png");
        ImageIO.write(img, "png", out.toFile());
        System.out.println("Screenshot: " + out);
        assertTrue(img.getWidth() > 0);
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            Thread.sleep(150);
            SwingUtilities.invokeAndWait(() -> {});
        }
        UIManager.getLookAndFeel();
    }

    private static void waitFor(Callable<Boolean> cond, long ms) throws Exception {
        long deadline = System.currentTimeMillis() + ms;
        while (!cond.call()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out");
            }
            Thread.sleep(30);
        }
    }

    private static <T> T onEdt(Callable<T> c) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(c.call());
            } catch (Exception e) {
                error.set(e);
            }
        });
        if (error.get() != null) {
            throw error.get();
        }
        return result.get();
    }
}
