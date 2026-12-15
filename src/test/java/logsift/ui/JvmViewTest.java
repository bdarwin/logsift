package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.prefs.Preferences;
import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/**
 * Logsift's JVM views as another program uses them (without a display): thread dumps, a GC log,
 * a profile, a heap dump and two heap dumps compared, each picked from the file; what they
 * remember kept in their own context (never Logsift's own); what the host overrides offered;
 * nothing live (no dumps taken, no profiling, no JVM connected); the actions following the
 * view; closing stops the work and removes a big dump's index.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JvmViewTest {
    @TempDir
    static Path dir;
    Path samples;
    Path threads;
    Path gc;
    Path profile;
    Path small;
    Path later;
    private final List<JvmView> views = new ArrayList<>();

    @BeforeAll
    void files() throws Exception {
        samples = logsift.tools.EmbedDemo.sampleJvmFiles(dir.resolve("samples"));
        threads = samples.resolve("orders-threads.txt");
        gc = samples.resolve("orders-gc.log");
        profile = samples.resolve("orders-cpu.collapsed");
        small = logsift.tools.EmbedDemo.sampleHeapDump(dir.resolve("dumps"), "small.hprof", 2_000);
        later = logsift.tools.EmbedDemo.sampleHeapDump(dir.resolve("dumps"), "later.hprof", 6_000);
        // the later one written last: compared, the earlier comes first whatever the order given
    }

    @AfterEach
    void closeAll() throws Exception {
        onEdt(() -> {
            views.forEach(JvmView::close);
            views.clear();
            return null;
        });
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
        long end = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < end) {
            if (onEdt(onEdtCheck::getAsBoolean)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private JvmFileView view(LogsiftContext ctx, JvmViewHost host, Path file) throws Exception {
        JvmFileView v = (JvmFileView) onEdt(() -> {
            JvmView.Builder b = JvmView.builder(ctx).host(host);
            if (file != null) {
                b.open(file);
            }
            return b.build();
        });
        views.add(v);
        return v;
    }

    private static void waitShown(JvmView v, JvmView.Kind kind) throws Exception {
        waitFor(() -> v.kind() == kind && !v.isBusy(), kind + " shown (now " + v.kind() + ", " + v.statusText() + ")");
    }

    private LogsiftContext context() {
        return LogsiftContext.of(dir.resolve("home-" + System.nanoTime()));
    }

    /** The buttons shown in a component, by their text. */
    private static List<String> buttons(Container c) {
        List<String> out = new ArrayList<>();
        for (Component k : c.getComponents()) {
            if (k instanceof JButton b && b.isVisible() && b.getText() != null) {
                out.add(b.getText());
            }
            if (k instanceof Container inner && k.isVisible()) {
                out.addAll(buttons(inner));
            }
        }
        return out;
    }

    private static List<JButton> buttonsNamed(Container c, String text) {
        List<JButton> out = new ArrayList<>();
        for (Component k : c.getComponents()) {
            if (k instanceof JButton b && text.equals(b.getText()) && b.isVisible()) {
                out.add(b);
            }
            if (k instanceof Container inner) {
                out.addAll(buttonsNamed(inner, text));
            }
        }
        return out;
    }

    @Test
    void picksTheViewFromTheFile() throws Exception {
        LogsiftContext ctx = context();
        List<String> heard = new CopyOnWriteArrayList<>();
        JvmFileView t = view(ctx, new JvmViewHost() {}, threads);
        onEdt(() -> {
            t.addListener(new JvmView.Listener() {
                @Override
                public void statusChanged(JvmView view) {
                    heard.add(view.kind() + ":" + view.isBusy());
                }
            });
            return null;
        });
        waitShown(t, JvmView.Kind.THREADS);
        assertInstanceOf(ThreadsTab.class, onEdt(t::shownForTest));
        assertEquals("Threads: orders-threads.txt", onEdt(t::title));
        assertEquals(List.of(threads.toAbsolutePath().normalize()), onEdt(t::files));
        assertTrue(onEdt(() -> ((ThreadsTab) t.shownForTest()).report().findings().size()) > 0, "findings");
        assertFalse(onEdt(t::statusText).isBlank());
        assertTrue(heard.contains("THREADS:false"), "listeners heard it read: " + heard);
        assertTrue(onEdt(() -> t.selectThread("worker-A")), "a thread selected by name");
        assertFalse(onEdt(() -> t.selectThread("no-such-thread")));

        // the same view shows another file in place
        onEdt(() -> {
            t.open(gc);
            return null;
        });
        waitShown(t, JvmView.Kind.GC);
        assertInstanceOf(GcTab.class, onEdt(t::shownForTest));
        assertEquals("GC: orders-gc.log", onEdt(t::title));
        assertTrue(onEdt(t::statusText).contains("pauses"), onEdt(t::statusText));
        assertFalse(onEdt(() -> t.selectThread("main")), "no threads in a GC log");

        onEdt(() -> {
            t.open(profile);
            return null;
        });
        waitShown(t, JvmView.Kind.PROFILE);
        ProfileTab p = (ProfileTab) onEdt(t::shownForTest);
        assertEquals("Profile: orders-cpu.collapsed", onEdt(t::title));
        assertTrue(onEdt(() -> p.profile().total()) > 0);

        onEdt(() -> {
            t.open(small);
            return null;
        });
        waitShown(t, JvmView.Kind.HEAP_DUMP);
        HeapDumpTab h = (HeapDumpTab) onEdt(t::shownForTest);
        assertTrue(onEdt(h::isLoaded), onEdt(t::statusText));
        assertEquals("Heap: small.hprof", onEdt(t::title));
        assertTrue(onEdt(t::statusText).contains("in use"), onEdt(t::statusText));

        // thread dumps the program has as text (Windows line ends too)
        String text = Files.readString(threads).replace("\r\n", "\n").replace("\n", "\r\n");
        onEdt(() -> {
            t.showThreadDump("from my program", text);
            return null;
        });
        waitShown(t, JvmView.Kind.THREADS);
        assertEquals("Threads: from my program", onEdt(t::title));
        assertEquals(List.of(), onEdt(t::files));
        assertTrue(onEdt(() -> ((ThreadsTab) t.shownForTest()).dumps().get(0).threads().size()) > 10);

        // jcmd Thread.dump_to_file's JSON
        Path json = dir.resolve("threads.json");
        try (var in = JvmViewTest.class.getResourceAsStream("/threaddumps/dump-21.json")) {
            Files.write(json, in.readAllBytes());
        }
        onEdt(() -> {
            t.open(json);
            return null;
        });
        waitShown(t, JvmView.Kind.THREADS);
        assertEquals("Threads: threads.json", onEdt(t::title));
    }

    @Test
    void whyAFileCantBeShownShowsInItsStatus() throws Exception {
        LogsiftContext ctx = context();
        Path notes = Files.writeString(dir.resolve("notes.txt"), "just some notes\nnothing more\n");
        JvmFileView v = view(ctx, new JvmViewHost() {}, notes);
        waitFor(() -> !v.isBusy() && v.statusText().contains("isn't a thread dump"), "why: " + v.statusText());
        assertEquals(JvmView.Kind.NONE, onEdt(v::kind));

        onEdt(() -> {
            v.open(dir.resolve("missing.log"));
            return null;
        });
        waitFor(() -> !v.isBusy() && v.statusText().startsWith("Could not read missing.log: There is no file"),
                "missing: " + v.statusText());

        // said to be a profile, it isn't one
        onEdt(() -> {
            v.open(notes, JvmView.Kind.PROFILE);
            return null;
        });
        waitFor(() -> !v.isBusy() && v.statusText().contains("is not a profile"), "not a profile: " + v.statusText());
        assertEquals(JvmView.Kind.NONE, onEdt(v::kind));

        // collapsed stacks with Windows line ends and another name are a profile
        Path crlf = Files.writeString(dir.resolve("stacks.txt"), Files.readString(profile).replace("\n", "\r\n"));
        onEdt(() -> {
            v.open(crlf);
            return null;
        });
        waitShown(v, JvmView.Kind.PROFILE);

        // a thread dump file without any dump: said so
        Path log = Files.writeString(dir.resolve("app.log"), "2026-12-15 10:00:00 INFO started\n");
        onEdt(() -> {
            v.open(log, JvmView.Kind.THREADS);
            return null;
        });
        waitFor(() -> !v.isBusy() && v.statusText().equals("There is no Java thread dump in app.log."), v.statusText());
    }

    @Test
    void comparesTwoHeapDumpsEarlierFirst() throws Exception {
        LogsiftContext ctx = context();
        JvmFileView v = (JvmFileView) onEdt(() -> JvmView.builder(ctx).compareHeapDumps(later, small).build());
        views.add(v);
        waitShown(v, JvmView.Kind.HEAP_COMPARE);
        HeapCompareTab c = (HeapCompareTab) onEdt(v::shownForTest);
        assertTrue(onEdt(c::isLoadedForTest), onEdt(v::statusText));
        assertEquals(List.of(small.toAbsolutePath().normalize(), later.toAbsolutePath().normalize()), onEdt(v::files),
                "the earlier dump first, whatever the order given");
        assertEquals("Heap: small.hprof → later.hprof", onEdt(v::title));
    }

    @Test
    void viewsOfTheirOwnContextNeverTouchLogsiftsOwnSettings() throws Exception {
        String wasHome = System.getProperty("logsift.home");
        String wasPrefs = System.getProperty("logsift.prefs");
        String wasDisk = System.getProperty("logsift.heap.onDisk");
        Path logsiftHome = dir.resolve("logsift-own-home");
        String node = "/logsift-test/jvm-untouched-" + Long.toHexString(System.nanoTime());
        System.setProperty("logsift.home", logsiftHome.toString());
        System.setProperty("logsift.prefs", node);
        System.setProperty("logsift.heap.onDisk", "true"); // the index on disk, as for a dump of several GB
        try {
            Path home = dir.resolve("own-home");
            LogsiftContext ctx = LogsiftContext.of(home);
            ctx.preferences().putInt("threads.group", 0); // chosen before: no groups
            JvmFileView t = view(ctx, new JvmViewHost() {}, threads);
            waitShown(t, JvmView.Kind.THREADS);
            ThreadsTab tab = (ThreadsTab) onEdt(t::shownForTest);
            assertEquals(0, onEdt(() -> tab.groupForTest().getSelectedIndex()), "as chosen in its context");
            onEdt(() -> {
                tab.groupForTest().setSelectedIndex(2);
                return null;
            });
            assertEquals(2, ctx.preferences().getInt("threads.group", -1), "kept in its own context");
            assertTrue(Files.exists(home.resolve("settings.properties")), "in its own folder's preferences file");

            JvmFileView h = view(ctx, new JvmViewHost() {}, small);
            waitShown(h, JvmView.Kind.HEAP_DUMP);
            assertTrue(onEdt(() -> ((HeapDumpTab) h.shownForTest()).dumpForTest().isOnDisk()), "an index on disk");
            Path index = home.resolve("heap-index");
            assertEquals(1, count(index), "the index in the context's folder");

            JvmFileView p = view(ctx, new JvmViewHost() {}, profile);
            waitShown(p, JvmView.Kind.PROFILE);
            JvmFileView g = view(ctx, new JvmViewHost() {}, gc);
            waitShown(g, JvmView.Kind.GC);
            onEdt(() -> {
                t.close();
                h.close();
                p.close();
                g.close();
                return null;
            });
            assertEquals(0, count(index), "the index removed when the view closed");
            assertFalse(Files.exists(logsiftHome), "nothing in Logsift's folder");
            Preferences own = Preferences.userRoot().node(node);
            assertEquals(0, own.keys().length, "nothing in Logsift's preferences: " + List.of(own.keys()));
            assertEquals(0, own.childrenNames().length);
            own.removeNode();

            // another context doesn't see the choice
            assertEquals(-1, LogsiftContext.of(dir.resolve("other-home")).preferences().getInt("threads.group", -1));
        } finally {
            restore("logsift.home", wasHome);
            restore("logsift.prefs", wasPrefs);
            restore("logsift.heap.onDisk", wasDisk);
        }
    }

    private static long count(Path folder) throws Exception {
        if (!Files.isDirectory(folder)) {
            return 0;
        }
        try (var s = Files.list(folder)) {
            return s.count();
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
    void closingStopsTheWorkAndRemovesTheIndex() throws Exception {
        String wasDisk = System.getProperty("logsift.heap.onDisk");
        System.setProperty("logsift.heap.onDisk", "true");
        try {
            Path home = dir.resolve("closing-home");
            LogsiftContext ctx = LogsiftContext.of(home);
            List<String> closed = new CopyOnWriteArrayList<>();
            JvmFileView v = view(ctx, new JvmViewHost() {}, later);
            onEdt(() -> {
                v.addListener(new JvmView.Listener() {
                    @Override
                    public void closed(JvmView view) {
                        closed.add(view.title());
                    }
                });
                assertTrue(v.isBusy(), "reading in the background");
                v.close();
                v.close(); // twice is fine
                return null;
            });
            assertEquals(1, closed.size(), "closed once: " + closed);
            assertTrue(onEdt(v::isClosed));
            // whether the reading was stopped or had just finished, nothing is kept
            waitFor(() -> {
                try {
                    return count(home.resolve("heap-index")) == 0;
                } catch (Exception e) {
                    return false;
                }
            }, "the index removed");
            Thread.sleep(300);
            assertEquals(0, count(home.resolve("heap-index")), "and it stays removed");
            onEdt(() -> {
                v.open(threads); // closed: nothing more is read
                return null;
            });
            assertEquals(JvmView.Kind.NONE, onEdt(v::kind));
            assertFalse(onEdt(v::isBusy));

            // a thread dump being read, closed: dropped
            JvmFileView t = view(ctx, new JvmViewHost() {}, threads);
            onEdt(() -> {
                t.close();
                return null;
            });
            Thread.sleep(500);
            assertEquals(null, onEdt(t::shownForTest), "nothing shown once closed");
        } finally {
            restore("logsift.heap.onDisk", wasDisk);
        }
    }

    @Test
    void madeOnTheSwingThreadWithSomethingToShowWithoutAChooser() throws Exception {
        LogsiftContext ctx = context();
        assertThrows(IllegalStateException.class, () -> JvmView.builder(ctx).build(), "off the Swing thread");
        assertThrows(IllegalStateException.class, () -> onEdt(() -> JvmView.builder(ctx).chooser(false).build()));
        assertThrows(NullPointerException.class, () -> JvmView.builder(null));
        assertThrows(IllegalArgumentException.class, () -> JvmView.builder(ctx).open(gc, JvmView.Kind.HEAP_COMPARE));
        assertThrows(IllegalArgumentException.class, () -> JvmView.builder(ctx).open(gc, JvmView.Kind.NONE));
        JvmFileView empty = (JvmFileView) onEdt(() -> JvmView.builder(ctx).build());
        views.add(empty);
        assertEquals(JvmView.Kind.NONE, empty.kind());
        assertEquals("JVM", onEdt(empty::title));
        assertTrue(onEdt(() -> buttons(empty)).contains("Open…"), "nothing open: Open… offered");
        JvmFileView fixed = (JvmFileView) onEdt(() -> JvmView.builder(ctx).chooser(false).open(gc).build());
        views.add(fixed);
        waitShown(fixed, JvmView.Kind.GC);
        assertFalse(onEdt(() -> fixed.actions().open().isEnabled()), "no chooser: no Open…");
    }

    @Test
    void nothingLiveIsOffered() throws Exception {
        LogsiftContext ctx = context();
        List<String> live = List.of("Take Dump", "Record…", "Stop", "Profile…", "Heap…", "Start Profiling",
                "Take Histogram", "Save Heap Dump…", "Lines in Log");
        for (Path f : List.of(threads, profile, small)) {
            JvmFileView v = view(ctx, new JvmViewHost() {}, f);
            waitFor(() -> v.kind() != JvmView.Kind.NONE && !v.isBusy(), f + " shown");
            List<String> shown = onEdt(() -> buttons(v));
            for (String b : live) {
                assertFalse(shown.contains(b), f.getFileName() + " offers " + b + ": " + shown);
            }
            if (onEdt(v::shownForTest) instanceof ThreadsTab t) {
                assertFalse(t.isLive(), "no JVM behind the threads");
                onEdt(() -> {
                    t.takeDumpNow(); // nothing to take one from
                    return null;
                });
                assertEquals(1, onEdt(() -> t.dumps().size() >= 1 ? 1 : 0));
                assertFalse(onEdt(t::isRecording));
            }
            if (onEdt(v::shownForTest) instanceof ProfileTab p) {
                assertFalse(onEdt(p::isRunning));
                onEdt(() -> {
                    p.startProfiling(); // no JVM: nothing starts
                    return null;
                });
                assertFalse(onEdt(p::isRunning), "never profiles");
            }
        }
    }

    @Test
    void whatTheHostDoesntDoIsNotOffered() throws Exception {
        LogsiftContext ctx = context();
        // a GC log: Show in Log only with openLine
        JvmFileView plain = view(ctx, new JvmViewHost() {}, gc);
        waitShown(plain, JvmView.Kind.GC);
        assertEquals(0, onEdt(() -> buttonsNamed(plain, "Show in Log").size()), "no Show in Log without openLine");

        List<String> opened = new CopyOnWriteArrayList<>();
        List<String> threadsShown = new CopyOnWriteArrayList<>();
        List<String> compared = new CopyOnWriteArrayList<>();
        JvmViewHost host = new JvmViewHost() {
            @Override
            public void openLine(Path file, long line) {
                opened.add(file.getFileName() + ":" + line);
            }

            @Override
            public void showThreads(String name, String threadDump) {
                threadsShown.add(name + ":" + threadDump.contains("LeakApp.main"));
            }

            @Override
            public void compareHeapDumps(Path before, Path after) {
                compared.add(before.getFileName() + "→" + after.getFileName());
            }
        };
        JvmFileView g = view(ctx, host, gc);
        waitShown(g, JvmView.Kind.GC);
        List<JButton> show = onEdt(() -> buttonsNamed(g, "Show in Log"));
        assertFalse(show.isEmpty(), "Show in Log on the findings");
        onEdt(() -> {
            show.get(0).doClick();
            return null;
        });
        assertEquals(1, opened.size(), opened.toString());
        assertTrue(opened.get(0).matches("orders-gc\\.log:[1-9]\\d*"), "a line from 1: " + opened);

        // a heap dump: Threads only with showThreads; Compare with Another Dump… goes to the host
        JvmFileView none = view(ctx, new JvmViewHost() {}, small);
        waitShown(none, JvmView.Kind.HEAP_DUMP);
        HeapDumpTab nt = (HeapDumpTab) onEdt(none::shownForTest);
        assertFalse(onEdt(() -> nt.threadsButtonForTest().isVisible()), "no Threads without showThreads");
        assertFalse(onEdt(() -> none.actions().threadsInDump().isEnabled()));
        assertTrue(onEdt(() -> nt.compareButtonForTest().isVisible()), "Compare with Another Dump… with a chooser");

        JvmFileView h = view(ctx, host, small);
        waitShown(h, JvmView.Kind.HEAP_DUMP);
        HeapDumpTab ht = (HeapDumpTab) onEdt(h::shownForTest);
        assertTrue(onEdt(() -> ht.threadsButtonForTest().isVisible()));
        assertTrue(onEdt(() -> h.actions().threadsInDump().isEnabled()));
        onEdt(() -> {
            h.actions().threadsInDump().actionPerformed(null);
            return null;
        });
        assertEquals(List.of("small.hprof:true"), threadsShown, "the dump's threads, with their stacks");
        h.chooseForTest = title -> later;
        onEdt(() -> {
            h.actions().compareWithAnotherDump().actionPerformed(null);
            return null;
        });
        assertEquals(List.of("later.hprof→small.hprof"), compared);
        assertEquals(JvmView.Kind.HEAP_DUMP, onEdt(h::kind), "compared in the host's view, not in this one");

        // without the host's compareHeapDumps, the two are compared in the dump's place
        none.chooseForTest = title -> later;
        onEdt(() -> {
            nt.compareButtonForTest().doClick();
            return null;
        });
        waitShown(none, JvmView.Kind.HEAP_COMPARE);
        assertEquals(List.of(small.toAbsolutePath().normalize(), later.toAbsolutePath().normalize()),
                onEdt(none::files));

        // without a chooser, nothing to choose with
        JvmFileView fixed = (JvmFileView) onEdt(() -> JvmView.builder(ctx).host(host).chooser(false).open(small).build());
        views.add(fixed);
        waitShown(fixed, JvmView.Kind.HEAP_DUMP);
        HeapDumpTab ft = (HeapDumpTab) onEdt(fixed::shownForTest);
        assertFalse(onEdt(() -> ft.compareButtonForTest().isVisible()));
        assertFalse(onEdt(() -> fixed.actions().compareWithAnotherDump().isEnabled()));
    }

    @Test
    void actionsFollowTheViewsState() throws Exception {
        LogsiftContext ctx = context();
        JvmFileView v = view(ctx, new JvmViewHost() {}, null);
        JvmViewActions a = onEdt(v::actions);
        assertEquals(List.of("Open…", "Find…", "Save As…", "Compare with Another Dump…", "Threads in the Dump"),
                onEdt(() -> a.all().stream().map(x -> (String) x.getValue(Action.NAME)).toList()));
        assertTrue(onEdt(() -> a.open().isEnabled()));
        assertFalse(onEdt(() -> a.find().isEnabled()), "nothing to find in yet");
        assertFalse(onEdt(() -> a.saveAs().isEnabled()));
        for (Action x : onEdt(a::all)) {
            assertNotNull(x.getValue(Action.SHORT_DESCRIPTION), x.getValue(Action.NAME) + " has a tooltip");
            assertNotNull(x.getValue(Action.SMALL_ICON), x.getValue(Action.NAME) + " has an icon");
        }

        v.chooseForTest = title -> threads;
        onEdt(() -> {
            a.open().actionPerformed(null);
            return null;
        });
        waitShown(v, JvmView.Kind.THREADS);
        assertTrue(onEdt(() -> a.find().isEnabled() && a.saveAs().isEnabled()));
        assertFalse(onEdt(() -> a.compareWithAnotherDump().isEnabled()));
        assertTrue(onEdt(v::focusFind));
        Path saved = dir.resolve("saved-threads.txt");
        assertTrue(onEdt(() -> v.save(saved)));
        JvmFileView again = view(ctx, new JvmViewHost() {}, saved);
        waitShown(again, JvmView.Kind.THREADS); // what was saved opens again here

        onEdt(() -> {
            v.open(gc);
            return null;
        });
        waitShown(v, JvmView.Kind.GC);
        assertFalse(onEdt(() -> a.find().isEnabled() || a.saveAs().isEnabled()), "a GC log: nothing to find or save");
        assertFalse(onEdt(v::focusFind));
        assertFalse(onEdt(() -> v.save(dir.resolve("gc-copy.txt"))));

        onEdt(() -> {
            v.open(profile);
            return null;
        });
        waitShown(v, JvmView.Kind.PROFILE);
        assertTrue(onEdt(() -> a.find().isEnabled() && a.saveAs().isEnabled()));
        Path stacks = dir.resolve("saved.collapsed");
        assertTrue(onEdt(() -> v.save(stacks)));
        assertTrue(Files.readString(stacks).contains("com.example.orders.Pricing.compute"));

        onEdt(() -> {
            v.open(small);
            return null;
        });
        waitShown(v, JvmView.Kind.HEAP_DUMP);
        assertTrue(onEdt(() -> a.find().isEnabled() && a.compareWithAnotherDump().isEnabled()));
        assertFalse(onEdt(() -> a.saveAs().isEnabled()));
        assertTrue(onEdt(v::focusFind), "a heap dump's classes filter");
        assertEquals(HeapDumpTab.CLASSES_TAB,
                onEdt(() -> ((HeapDumpTab) v.shownForTest()).viewsForTest().getSelectedIndex()));

        // the shortcuts work while the view has the focus, without menus
        KeyStroke find = (KeyStroke) a.find().getValue(Action.ACCELERATOR_KEY);
        assertNotNull(find);
        assertEquals("logsift.jvm.Find…", onEdt(() -> v.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(find)));

        onEdt(() -> {
            v.close();
            return null;
        });
        for (Action x : onEdt(a::all)) {
            assertFalse(x.isEnabled(), x.getValue(Action.NAME) + " disabled once closed");
        }
    }
}
