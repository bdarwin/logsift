package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.prefs.Preferences;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Logsift's Compare as another program uses it (without a display): texts, tables and folders
 * compared, what it remembers kept in its own context (never Logsift's own), what the host
 * overrides offered, its actions following its state, and closing.
 */
class CompareViewTest {
    @TempDir
    Path dir;
    Path oldCsv;
    Path newCsv;
    Path oldText;
    Path newText;
    Path v1;
    Path v2;
    private final List<CompareView> views = new ArrayList<>();

    @BeforeEach
    void files() throws Exception {
        Path data = Files.createDirectories(dir.resolve("data"));
        oldCsv = Files.writeString(data.resolve("prices-old.csv"),
                "sku,name,price\nA-1,Tea,10\nA-2,Coffee,20\nA-3,Cake,7\n");
        newCsv = Files.writeString(data.resolve("prices-new.csv"),
                "sku,name,price\nA-3,Cake,7\nA-2,Coffee,21\nA-1,Tea,10\nA-4,Milk,3\n");
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 60; i++) {
            a.append("setting.").append(i).append('=').append(i).append('\n');
            b.append("setting.").append(i).append('=').append(i == 20 ? "twenty" : i == 45 ? "45x" : "" + i).append('\n');
        }
        oldText = Files.writeString(data.resolve("app-old.conf"), a);
        newText = Files.writeString(data.resolve("app-new.conf"), b);
        v1 = Files.createDirectories(dir.resolve("release-1"));
        v2 = Files.createDirectories(dir.resolve("release-2"));
        Files.writeString(v1.resolve("app.conf"), a);
        Files.writeString(v2.resolve("app.conf"), b);
        Files.writeString(v1.resolve("same.txt"), "same\n");
        Files.writeString(v2.resolve("same.txt"), "same\n");
        Files.writeString(v2.resolve("notes.txt"), "only in 2\n");
    }

    @AfterEach
    void closeAll() throws Exception {
        onEdt(() -> {
            views.forEach(CompareView::close);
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
        long end = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < end) {
            if (onEdt(onEdtCheck::getAsBoolean)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private FileCompareTab view(LogsiftContext ctx, CompareViewHost host, Path left, Path right, boolean chooser)
            throws Exception {
        FileCompareTab v = (FileCompareTab) onEdt(() -> {
            CompareView.Builder b = CompareView.builder(ctx).host(host).chooser(chooser).near(dir);
            if (left != null) {
                b.compare(left, right);
            }
            return b.build();
        });
        views.add(v);
        return v;
    }

    /** Compared: the kind shown and nothing being read or compared. */
    private static void waitCompared(CompareView v, CompareView.Kind kind) throws Exception {
        waitFor(() -> v.kind() == kind && !v.isBusy(), kind + " compared (now " + v.kind() + ", "
                + v.statusText() + ")");
    }

    /** The key Logsift suggests, taken with a click (it suggests; people choose). */
    private static void useSuggestedKey(FileCompareTab v) throws Exception {
        waitFor(() -> v.csv() != null && v.csv().useSuggestedForTest() != null && !v.isBusy(), "a key suggested");
        onEdt(() -> {
            v.csv().useSuggestedForTest().doClick();
            return null;
        });
        waitFor(() -> !v.isBusy() && v.csv().result() != null && v.csv().result().keyed(), "rows matched by the key");
    }

    @Test
    void comparesTextsTablesAndFolders() throws Exception {
        LogsiftContext ctx = LogsiftContext.of(dir.resolve("home"));
        FileCompareTab v = view(ctx, new CompareViewHost() {}, oldCsv, newCsv, false);
        waitCompared(v, CompareView.Kind.TABLE);
        waitFor(() -> v.csv().result() != null, "the tables compared");
        useSuggestedKey(v);
        assertEquals(oldCsv.toAbsolutePath().normalize(), v.left());
        assertEquals(newCsv.toAbsolutePath().normalize(), v.right());
        assertTrue(onEdt(v::title).contains("prices-old.csv"), onEdt(v::title));
        assertEquals(List.of("sku"), onEdt(() -> v.csv().keysForTest()), "rows matched by the key suggested");
        assertTrue(onEdt(() -> v.nextDifference(true)), "a difference to go to");

        onEdt(() -> {
            v.compareAsText(oldCsv, newCsv);
            return null;
        });
        waitCompared(v, CompareView.Kind.TEXT);
        assertNotNull(onEdt(() -> v.text().result()));

        onEdt(() -> {
            v.compare(oldText, newText);
            return null;
        });
        waitCompared(v, CompareView.Kind.TEXT);
        assertEquals(newText.toAbsolutePath().normalize(), v.right());
        assertTrue(onEdt(() -> v.nextDifference(true)), "line 20");
        assertTrue(onEdt(() -> v.nextDifference(true)), "line 45");
        assertFalse(onEdt(() -> v.nextDifference(true)), "no third change");
        assertFalse(onEdt(v::hasUnsavedChanges));

        onEdt(() -> {
            v.compare(v1, v2);
            return null;
        });
        waitCompared(v, CompareView.Kind.FOLDERS);
        assertTrue(onEdt(() -> v.folder().result() != null));
        assertFalse(onEdt(() -> v.nextDifference(true)), "folders have no next difference");
        assertTrue(onEdt(v::focusFind), "a folder comparison's find a name");
    }

    @Test
    void readsFilesInZipsAndGzipFiles() throws Exception {
        Path zip = dir.resolve("old.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zip))) {
            z.putNextEntry(new ZipEntry("export/prices.csv"));
            z.write(Files.readAllBytes(oldCsv));
            z.closeEntry();
        }
        Path gz = dir.resolve("prices-new.csv.gz");
        try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(gz))) {
            o.write(Files.readAllBytes(newCsv));
        }
        FileCompareTab v = view(LogsiftContext.of(dir.resolve("home")), new CompareViewHost() {},
                logsift.core.Archives.pathOf(zip, "export/prices.csv"), gz, false);
        waitCompared(v, CompareView.Kind.TABLE);
        waitFor(() -> v.csv().result() != null, "the tables compared");
        assertTrue(onEdt(v::title).contains("prices.csv"), onEdt(v::title));
    }

    @Test
    void whyFilesCantBeComparedShowsInItsStatus() throws Exception {
        List<String> heard = new CopyOnWriteArrayList<>();
        FileCompareTab v = (FileCompareTab) onEdt(() -> {
            CompareView c = CompareView.builder(LogsiftContext.of(dir.resolve("home"))).chooser(false)
                    .compare(oldText, v1).build();
            c.addListener(new CompareView.Listener() {
                @Override
                public void statusChanged(CompareView view) {
                    heard.add(view.statusText());
                }
            });
            return c;
        });
        views.add(v);
        waitFor(() -> !v.isBusy() && v.statusText().contains("is a folder"), "the reason: " + v.statusText());
        assertEquals(CompareView.Kind.NONE, v.kind());
        assertTrue(heard.stream().anyMatch(s -> s.contains("is a folder")), "listeners heard why: " + heard);
    }

    @Test
    void viewsOfTheirOwnContextNeverTouchLogsiftsOwnSettings() throws Exception {
        String wasHome = System.getProperty("logsift.home");
        String wasPrefs = System.getProperty("logsift.prefs");
        Path logsiftHome = dir.resolve("logsift-own-home");
        String node = "/logsift-test/compare-untouched-" + Long.toHexString(System.nanoTime());
        System.setProperty("logsift.home", logsiftHome.toString());
        System.setProperty("logsift.prefs", node);
        try {
            Path home = dir.resolve("home");
            LogsiftContext ctx = LogsiftContext.of(home);
            // a choice made before: unchanged lines folded
            ctx.preferences().putBoolean("textCompareFold", true);
            FileCompareTab t = view(ctx, new CompareViewHost() {}, oldText, newText, true);
            waitCompared(t, CompareView.Kind.TEXT);
            assertTrue(onEdt(() -> t.text().shownRowsForTest() < 60), "folded, as chosen in its context");

            FileCompareTab c = view(ctx, new CompareViewHost() {}, oldCsv, newCsv, true);
            waitCompared(c, CompareView.Kind.TABLE);
            onEdt(() -> {
                c.csv().setSideBySideForTest(true);
                return null;
            });
            assertTrue(ctx.preferences().getBoolean("compareSideBySide", false), "kept in its own context");
            assertTrue(Files.exists(home.resolve("settings.properties")), "in its own folder's preferences file");

            FileCompareTab f = view(ctx, new CompareViewHost() {}, v1, v2, true);
            waitCompared(f, CompareView.Kind.FOLDERS);
            onEdt(() -> {
                t.close();
                c.close();
                f.close();
                return null;
            });
            assertFalse(Files.exists(logsiftHome), "nothing in Logsift's folder");
            Preferences own = Preferences.userRoot().node(node);
            assertEquals(0, own.keys().length, "nothing in Logsift's preferences: " + List.of(own.keys()));
            assertEquals(0, own.childrenNames().length);
            own.removeNode();

            // another context doesn't see the choice
            LogsiftContext other = LogsiftContext.of(dir.resolve("other-home"));
            assertFalse(other.preferences().getBoolean("compareSideBySide", false));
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
    void madeOnTheSwingThreadAndWithSomethingToCompareWithoutBrowsers() throws Exception {
        LogsiftContext ctx = LogsiftContext.of(dir.resolve("home"));
        assertThrows(IllegalStateException.class, () -> CompareView.builder(ctx).build(), "off the Swing thread");
        assertThrows(IllegalStateException.class, () -> onEdt(() -> CompareView.builder(ctx).chooser(false).build()));
        assertThrows(NullPointerException.class, () -> CompareView.builder(null));
    }

    @Test
    void theFileBrowsersAreOfferedUnlessSaidOtherwise() throws Exception {
        LogsiftContext ctx = LogsiftContext.of(dir.resolve("home"));
        FileCompareTab chooser = view(ctx, new CompareViewHost() {}, null, null, true);
        assertEquals(CompareView.Kind.NONE, chooser.kind());
        assertTrue(onEdt(chooser::isChooserShown), "the browsers, to choose");
        assertTrue(onEdt(chooser::hasChooser));
        assertTrue(onEdt(chooser::embeddedForTest));
        onEdt(() -> {
            chooser.compare(oldText, newText);
            return null;
        });
        waitCompared(chooser, CompareView.Kind.TEXT);
        assertFalse(onEdt(chooser::isChooserShown));
        assertTrue(onEdt(() -> chooser.filesButtonForTest().isVisible()), "Choose Files");
        onEdt(() -> {
            chooser.actions().chooseFiles().actionPerformed(null);
            return null;
        });
        assertTrue(onEdt(chooser::isChooserShown), "Choose Files shows the browsers");
        assertEquals(Boolean.TRUE, chooser.actions().chooseFiles().getValue(Action.SELECTED_KEY));
        onEdt(() -> {
            chooser.showChooser(false);
            return null;
        });
        assertFalse(onEdt(chooser::isChooserShown));

        FileCompareTab fixed = view(ctx, new CompareViewHost() {}, oldText, newText, false);
        waitCompared(fixed, CompareView.Kind.TEXT);
        assertFalse(onEdt(() -> fixed.filesButtonForTest().isVisible()), "no Choose Files");
        assertFalse(fixed.actions().chooseFiles().isEnabled());
        onEdt(() -> {
            fixed.showChooser(true);
            return null;
        });
        assertFalse(onEdt(fixed::isChooserShown), "never the browsers");
    }

    @Test
    void whatTheHostDoesntDoIsNotOffered() throws Exception {
        assertFalse(new CompareHostAdapter(new CompareViewHost() {}).opensLines());
        assertFalse(new CompareHostAdapter(new CompareViewHost() {}).opensFiles());
        List<String> asked = new CopyOnWriteArrayList<>();
        CompareViewHost host = new CompareViewHost() {
            @Override
            public void openLine(Path file, long line) {
                asked.add("line " + file.getFileName() + ":" + line);
            }

            @Override
            public void openFile(Path file) {
                asked.add("file " + file.getFileName());
            }
        };
        assertTrue(new CompareHostAdapter(host).opensLines());
        assertTrue(new CompareHostAdapter(host).opensFiles());

        // a table row's line, counted from 1 as on the screen
        LogsiftContext ctx = LogsiftContext.of(dir.resolve("home"));
        FileCompareTab table = view(ctx, host, oldCsv, newCsv, false);
        waitCompared(table, CompareView.Kind.TABLE);
        useSuggestedKey(table);
        waitFor(() -> table.csv().shownForTest().length > 0, "rows shown");
        int changed = onEdt(() -> {
            for (int r = 0; r < table.csv().shownForTest().length; r++) {
                if ("A-2".equals(table.csv().result().keyText(table.csv().shownForTest()[r]))) {
                    return r;
                }
            }
            return -1;
        });
        assertTrue(changed >= 0, "the changed row is shown");
        onEdt(() -> {
            table.csv().openRowForTest(changed);
            return null;
        });
        assertEquals(List.of("line prices-new.csv:3"), asked, "A-2 is on line 3 of the new file");

        // a folder comparison: a file on one side is opened; a pair, without compareFiles, compared here
        asked.clear();
        FileCompareTab folders = view(ctx, host, v1, v2, false);
        waitCompared(folders, CompareView.Kind.FOLDERS);
        onEdt(() -> {
            folders.folder().activateForTest("notes.txt");
            return null;
        });
        assertEquals(List.of("file notes.txt"), asked);
        onEdt(() -> {
            folders.folder().activateForTest("app.conf");
            return null;
        });
        waitCompared(folders, CompareView.Kind.TEXT);
        assertEquals(v2.resolve("app.conf").toAbsolutePath().normalize(), folders.right());

        // without openFile, a file on one side does nothing; with compareFiles, the pair goes to the host
        List<String> pairs = new CopyOnWriteArrayList<>();
        FileCompareTab own = view(ctx, new CompareViewHost() {
            @Override
            public void compareFiles(Path left, Path right) {
                pairs.add(left.getFileName() + " ↔ " + right.getFileName());
            }
        }, v1, v2, false);
        waitCompared(own, CompareView.Kind.FOLDERS);
        onEdt(() -> {
            own.folder().activateForTest("notes.txt");
            own.folder().activateForTest("app.conf");
            return null;
        });
        assertEquals(List.of("app.conf ↔ app.conf"), pairs);
        assertEquals(CompareView.Kind.FOLDERS, own.kind(), "still the folders");
    }

    @Test
    void actionsFollowTheViewsState() throws Exception {
        FileCompareTab v = view(LogsiftContext.of(dir.resolve("home")), new CompareViewHost() {}, null, null, true);
        CompareViewActions a = v.actions();
        assertEquals(6, a.all().size());
        for (Action x : a.all()) {
            assertNotNull(x.getValue(Action.NAME));
            assertNotNull(x.getValue(Action.SHORT_DESCRIPTION));
            assertFalse(x.isEnabled(), x.getValue(Action.NAME) + ": nothing compared yet");
        }
        assertEquals(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F7, 0),
                a.nextDifference().getValue(Action.ACCELERATOR_KEY));
        assertNotNull(a.find().getValue(Action.ACCELERATOR_KEY));
        // the keys work while the view has the focus, without any menu
        Object id = v.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F7, 0));
        assertNotNull(id);
        assertEquals(a.nextDifference(), v.getActionMap().get(id));

        onEdt(() -> {
            v.compare(oldText, newText);
            return null;
        });
        waitCompared(v, CompareView.Kind.TEXT);
        waitFor(() -> a.nextDifference().isEnabled() && a.findNext().isEnabled(), "text actions on");
        assertTrue(a.find().isEnabled() && a.chooseFiles().isEnabled());
        onEdt(() -> {
            a.nextDifference().actionPerformed(null);
            return null;
        });
        assertTrue(onEdt(() -> v.text().selectedLinesForTest()[0] >= 0), "a change selected");

        onEdt(() -> {
            v.compare(v1, v2);
            return null;
        });
        waitCompared(v, CompareView.Kind.FOLDERS);
        waitFor(() -> !a.nextDifference().isEnabled(), "no differences to step through in folders");
        assertFalse(a.findNext().isEnabled());
        assertTrue(a.find().isEnabled());

        List<String> heard = new ArrayList<>();
        v.addListener(new CompareView.Listener() {
            @Override
            public void closed(CompareView view) {
                heard.add("closed");
            }
        });
        onEdt(() -> {
            v.close();
            v.close(); // twice is fine
            return null;
        });
        assertTrue(v.isClosed());
        assertEquals(List.of("closed"), heard);
        for (Action x : a.all()) {
            assertFalse(x.isEnabled(), x.getValue(Action.NAME) + " after closing");
        }
        assertNull(onEdt(() -> {
            v.compare(oldText, newText); // closed: nothing
            return null;
        }));
        assertEquals(CompareView.Kind.FOLDERS, v.kind());
    }

    @Test
    void readsTextAsUtf8WithWindowsLineEnds() throws Exception {
        Path a = Files.write(dir.resolve("a.txt"), "one\r\ntwo\r\nthree\r\n".getBytes(StandardCharsets.UTF_8));
        Path b = Files.write(dir.resolve("b.txt"), "one\r\n2\r\nthree\r\n".getBytes(StandardCharsets.UTF_8));
        FileCompareTab v = view(LogsiftContext.of(dir.resolve("home")), new CompareViewHost() {}, a, b, false);
        waitCompared(v, CompareView.Kind.TEXT);
        assertEquals(List.of("one", "two", "three"), onEdt(() -> v.text().linesForTest(0)));
        assertTrue(onEdt(() -> v.nextDifference(true)));
    }
}
