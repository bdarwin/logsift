package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.metal.MetalLookAndFeel;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Logsift's JVM views in a plain window of another program, with the program's own menus:
 * thread dumps, a GC log, a profile, a heap dump and two heap dumps compared, in Logsift's look
 * (light and dark), in FlatLaf's own (Classic) and under Swing's own look (Metal). Screenshots go
 * to {@code build/screenshots-embed}.
 */
@Tag("visual")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EmbedJvmVisualTest {
    private final Path shots = Path.of(System.getProperty("logsift.screenshots", "build/screenshots"))
            .resolveSibling("screenshots-embed");
    private Path dir;
    private Path threads;
    private Path gc;
    private Path profile;
    private Path early;
    private Path later;
    private LogsiftContext context;
    private JFrame frame;
    private JvmFileView view;
    private final List<String> opened = new CopyOnWriteArrayList<>();

    @BeforeAll
    void setUp() throws Exception {
        Files.createDirectories(shots);
        dir = Files.createTempDirectory("logsift-embed-jvm");
        Path samples = logsift.tools.EmbedDemo.sampleJvmFiles(dir.resolve("samples"));
        threads = samples.resolve("orders-threads.txt");
        gc = samples.resolve("orders-gc.log");
        profile = samples.resolve("orders-cpu.collapsed");
        early = logsift.tools.EmbedDemo.sampleHeapDump(dir.resolve("dumps"), "shop-early.hprof", 2_000);
        later = logsift.tools.EmbedDemo.sampleHeapDump(dir.resolve("dumps"), "shop-later.hprof", 8_000);
        context = LogsiftContext.of(dir.resolve("host-home"));
    }

    @AfterAll
    void tearDown() throws Exception {
        onEdt(() -> {
            closeAll();
            Theme.apply(Theme.Style.CLASSIC, false); // as the other visual tests expect
            return null;
        });
    }

    private void closeAll() {
        if (view != null) {
            view.close();
            view = null;
        }
        if (frame != null) {
            frame.dispose();
            frame = null;
        }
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

    private static void waitFor(BooleanSupplier check, String what) throws Exception {
        long end = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < end) {
            if (onEdt(check::getAsBoolean)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            onEdt(() -> null);
            Thread.sleep(150);
        }
    }

    /** A plain window, as another program has it: its own menus with the view's actions. */
    private void show(Path file) throws Exception {
        onEdt(() -> {
            closeAll();
            view = (JvmFileView) JvmView.builder(context).open(file).host(new JvmViewHost() {
                @Override
                public void openLine(Path f, long line) {
                    opened.add(f.getFileName() + ":" + line);
                }
            }).build();
            JvmViewActions a = view.actions();
            JMenuBar bar = new JMenuBar();
            JMenu fileMenu = new JMenu("File");
            fileMenu.add(a.open());
            fileMenu.add(a.saveAs());
            bar.add(fileMenu);
            JMenu edit = new JMenu("Edit");
            edit.add(a.find());
            bar.add(edit);
            frame = new JFrame("Host program");
            frame.setJMenuBar(bar);
            frame.add(view, BorderLayout.CENTER);
            frame.setSize(1360, 800);
            frame.setLocation(60, 60);
            frame.setVisible(true);
            return null;
        });
    }

    private void shown(JvmView.Kind kind) throws Exception {
        waitFor(() -> view.kind() == kind && !view.isBusy(), kind + " shown (" + view.statusText() + ")");
        settle();
    }

    private BufferedImage shot(String name) throws Exception {
        settle();
        BufferedImage img = onEdt(() -> {
            JComponent root = frame.getRootPane();
            BufferedImage im = new BufferedImage(root.getWidth(), root.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = im.createGraphics();
            root.printAll(g);
            g.dispose();
            return im;
        });
        Path out = shots.resolve(name + ".png");
        ImageIO.write(img, "png", out.toFile());
        System.out.println("Screenshot: " + out);
        return img;
    }

    /** The visible part of a component, in the root pane. */
    private Rectangle visible(JComponent c) throws Exception {
        return onEdt(() -> {
            Rectangle v = c.getVisibleRect();
            Point p = SwingUtilities.convertPoint(c, v.x, v.y, frame.getRootPane());
            return new Rectangle(p.x, p.y, v.width, v.height);
        });
    }

    /**
     * Text shows in {@code r}: pixel rows where several pixels differ clearly from the
     * background (taken at the area's bottom right corner, where no text reaches).
     */
    private static void assertInk(BufferedImage img, Rectangle r, int minRows, String what) {
        Color bg = new Color(img.getRGB(r.x + r.width - 3, r.y + r.height - 3));
        int rows = 0;
        for (int y = r.y; y < r.y + r.height; y++) {
            int inRow = 0;
            for (int x = r.x; x < r.x + r.width; x++) {
                Color c = new Color(img.getRGB(x, y));
                if (Math.abs(c.getRed() - bg.getRed()) + Math.abs(c.getGreen() - bg.getGreen())
                        + Math.abs(c.getBlue() - bg.getBlue()) > 200) {
                    inRow++;
                }
            }
            if (inRow >= 3) {
                rows++;
            }
        }
        assertTrue(rows >= minRows, what + ": text shows (" + rows + " pixel rows with text, at least " + minRows + ")");
    }

    /** How many different colours (to 4 bits a channel) are in {@code r}: a chart or flame graph has many. */
    private static int colours(BufferedImage img, Rectangle r) {
        Set<Integer> seen = new HashSet<>();
        for (int y = r.y; y < r.y + r.height; y += 2) {
            for (int x = r.x; x < r.x + r.width; x += 2) {
                int c = img.getRGB(x, y);
                seen.add(((c >> 20) & 0xF) << 8 | ((c >> 12) & 0xF) << 4 | ((c >> 4) & 0xF));
            }
        }
        return seen.size();
    }

    private void assertThreads(BufferedImage img, String look) throws Exception {
        ThreadsTab t = (ThreadsTab) onEdt(view::shownForTest);
        assertInk(img, visible(onEdt(t::tableForTest)), 40, look + ", the threads");
        assertInk(img, visible(onEdt(t::findingsForTest)), 20, look + ", the findings");
    }

    private void assertGc(BufferedImage img, String look) throws Exception {
        GcTab g = (GcTab) onEdt(view::shownForTest);
        onEdt(() -> {
            g.viewsForTest().setSelectedIndex(1); // the heap over time
            return null;
        });
        settle();
        BufferedImage heap = shot("embed-jvm-gc-heap-" + look.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]+", "-"));
        Rectangle r = visible(onEdt(g::heapChartForTest));
        assertTrue(r.width > 300 && r.height > 200, "the chart is laid out: " + r);
        assertTrue(colours(heap, r) >= 6, look + ": the heap chart is drawn (" + colours(heap, r) + " colours)");
        onEdt(() -> {
            g.viewsForTest().setSelectedIndex(0);
            return null;
        });
        assertTrue(img.getWidth() > 0);
    }

    private void assertProfile(BufferedImage img, String look) throws Exception {
        ProfileTab p = (ProfileTab) onEdt(view::shownForTest);
        Rectangle g = visible(onEdt(p::graphForTest));
        assertTrue(colours(img, g) >= 6, look + ": the flame graph is drawn (" + colours(img, g) + " colours)");
        assertInk(img, visible(onEdt(p::methodsForTest)), 30, look + ", the methods");
    }

    private void assertHeap(BufferedImage img, String look) throws Exception {
        HeapDumpTab h = (HeapDumpTab) onEdt(view::shownForTest);
        assertTrue(onEdt(h::isLoadedForTest));
        assertTrue(onEdt(h::findingsTextForTest).contains("Session"), "the leak named: " + onEdt(h::findingsTextForTest));
        Rectangle r = visible(onEdt(h::viewsForTest));
        assertInk(img, r, 60, look + ", what fills the heap");
    }

    @Test
    @Order(1)
    void inLogsiftsLook() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(false);
            return null;
        });
        show(threads);
        shown(JvmView.Kind.THREADS);
        onEdt(() -> view.selectThread("worker-A"));
        assertThreads(shot("embed-jvm-threads-logsift-light"), "Logsift's look, light");
        // ⌘F from the host's menu: the threads' search
        onEdt(() -> {
            view.actions().find().actionPerformed(null);
            return null;
        });

        onEdt(() -> {
            view.open(gc);
            return null;
        });
        shown(JvmView.Kind.GC);
        BufferedImage summary = shot("embed-jvm-gc-logsift-light");
        assertInk(summary, visible(onEdt(() -> ((GcTab) view.shownForTest()).viewsForTest())), 40,
                "Logsift's look, light, the GC summary");
        assertGc(summary, "Logsift light");

        onEdt(() -> {
            view.open(profile);
            return null;
        });
        shown(JvmView.Kind.PROFILE);
        assertProfile(shot("embed-jvm-profile-logsift-light"), "Logsift's look, light");

        onEdt(() -> {
            view.open(later);
            return null;
        });
        shown(JvmView.Kind.HEAP_DUMP);
        assertHeap(shot("embed-jvm-heap-logsift-light"), "Logsift's look, light");
    }

    @Test
    @Order(2)
    void darkInLogsiftsDarkLook() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(true);
            return null;
        });
        show(threads);
        shown(JvmView.Kind.THREADS);
        assertTrue(Theme.isDark());
        ThreadsTab t = (ThreadsTab) onEdt(view::shownForTest);
        assertTrue(onEdt(() -> t.tableForTest().getBackground().getRed() < 80), "the threads table is dark");
        assertThreads(shot("embed-jvm-threads-logsift-dark"), "Logsift's look, dark");
        onEdt(() -> {
            view.open(later);
            return null;
        });
        shown(JvmView.Kind.HEAP_DUMP);
        assertHeap(shot("embed-jvm-heap-logsift-dark"), "Logsift's look, dark");
        onEdt(() -> {
            view.open(profile);
            return null;
        });
        shown(JvmView.Kind.PROFILE);
        assertProfile(shot("embed-jvm-profile-logsift-dark"), "Logsift's look, dark");
    }

    @Test
    @Order(3)
    void inFlatLafsOwnLook() throws Exception {
        onEdt(() -> {
            Theme.apply(Theme.Style.CLASSIC, false);
            return null;
        });
        show(gc);
        shown(JvmView.Kind.GC);
        BufferedImage img = shot("embed-jvm-gc-classic");
        assertGc(img, "Classic");
        show(threads);
        shown(JvmView.Kind.THREADS);
        assertThreads(shot("embed-jvm-threads-classic"), "Classic");
    }

    @Test
    @Order(4)
    void inTheProgramsOwnLook() throws Exception {
        onEdt(() -> {
            closeAll();
            UIManager.setLookAndFeel(new MetalLookAndFeel());
            return null;
        });
        show(profile);
        assertTrue(onEdt(() -> UIManager.getLookAndFeel() instanceof MetalLookAndFeel), "the view set no look");
        shown(JvmView.Kind.PROFILE);
        assertProfile(shot("embed-jvm-profile-metal"), "Metal");

        onEdt(() -> {
            view.open(gc);
            return null;
        });
        shown(JvmView.Kind.GC);
        assertGc(shot("embed-jvm-gc-metal"), "Metal");
        // Show in Log on a finding: the host opens the GC log's line
        onEdt(() -> {
            for (java.awt.Component c : allIn(view)) {
                if (c instanceof javax.swing.JButton b && "Show in Log".equals(b.getText())) {
                    b.doClick();
                    break;
                }
            }
            return null;
        });
        assertEquals(1, opened.size(), "the host opened a line: " + opened);
        assertTrue(opened.get(0).matches("orders-gc\\.log:[1-9]\\d*"), opened.get(0));

        onEdt(() -> {
            view.open(later);
            return null;
        });
        shown(JvmView.Kind.HEAP_DUMP);
        assertHeap(shot("embed-jvm-heap-metal"), "Metal");

        // Compare with Another Dump…: without the host's compareHeapDumps, in the dump's place
        view.chooseForTest = title -> early;
        onEdt(() -> {
            view.actions().compareWithAnotherDump().actionPerformed(null);
            return null;
        });
        shown(JvmView.Kind.HEAP_COMPARE);
        HeapCompareTab c = (HeapCompareTab) onEdt(view::shownForTest);
        assertTrue(onEdt(c::isLoadedForTest));
        assertFalse(onEdt(c::findingsTextForTest).isBlank());
        BufferedImage cmp = shot("embed-jvm-heapcompare-metal");
        assertInk(cmp, visible(view), 60, "Metal, two heap dumps compared");
        assertTrue(onEdt(() -> UIManager.getLookAndFeel() instanceof MetalLookAndFeel), "still the program's look");
    }

    private static List<java.awt.Component> allIn(java.awt.Container c) {
        List<java.awt.Component> out = new java.util.ArrayList<>();
        for (java.awt.Component k : c.getComponents()) {
            out.add(k);
            if (k instanceof java.awt.Container inner) {
                out.addAll(allIn(inner));
            }
        }
        return out;
    }
}
