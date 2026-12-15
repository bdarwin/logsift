package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JTable;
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
 * Logsift's Compare in a plain window of another program, with the program's own menus: two
 * tables, two texts and two folders compared, in Logsift's look (light and dark), in FlatLaf's
 * own (Classic) and under Swing's own look (Metal). Screenshots go to {@code build/screenshots-embed}.
 */
@Tag("visual")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EmbedCompareVisualTest {
    private final Path shots = Path.of(System.getProperty("logsift.screenshots", "build/screenshots"))
            .resolveSibling("screenshots-embed");
    private Path dir;
    private Path tables;
    private Path oldText;
    private Path newText;
    private LogsiftContext context;
    private JFrame frame;
    private FileCompareTab view;
    private final List<String> opened = new CopyOnWriteArrayList<>();

    @BeforeAll
    void setUp() throws Exception {
        Files.createDirectories(shots);
        dir = Files.createTempDirectory("logsift-embed-compare");
        tables = logsift.tools.EmbedDemo.sampleTables(dir.resolve("tables"));
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 120; i++) {
            String line = "orders.pool." + i + ".size=" + (10 + i % 7) + "\n";
            a.append(line);
            if (i == 12) {
                b.append("orders.pool.12.size=64\n");
            } else if (i == 30) {
                b.append(line).append("orders.pool.30.timeout=5s\n");
            } else if (i != 50) {
                b.append(line);
            }
        }
        oldText = Files.writeString(dir.resolve("orders-1.properties"), a);
        newText = Files.writeString(dir.resolve("orders-2.properties"), b);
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
        long end = System.currentTimeMillis() + 30_000;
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

    /** A plain window, as another program has it: its own menus with the comparison's actions. */
    private void show(Path left, Path right) throws Exception {
        onEdt(() -> {
            closeAll();
            view = (FileCompareTab) CompareView.builder(context).near(dir).compare(left, right)
                    .host(new CompareViewHost() {
                        @Override
                        public void openLine(Path file, long line) {
                            opened.add(file.getFileName() + ":" + line);
                        }
                    }).build();
            CompareViewActions a = view.actions();
            JMenuBar bar = new JMenuBar();
            JMenu edit = new JMenu("Edit");
            edit.add(a.find());
            edit.add(a.findNext());
            bar.add(edit);
            JMenu go = new JMenu("Go");
            go.add(a.nextDifference());
            go.add(a.previousDifference());
            bar.add(go);
            frame = new JFrame("Host program");
            frame.setJMenuBar(bar);
            frame.add(view, BorderLayout.CENTER);
            frame.setSize(1360, 760);
            frame.setLocation(60, 60);
            frame.setVisible(true);
            return null;
        });
    }

    private void compared(CompareView.Kind kind) throws Exception {
        waitFor(() -> view.kind() == kind && !view.isBusy(), kind + " compared (" + view.statusText() + ")");
        if (kind == CompareView.Kind.TABLE) {
            waitFor(() -> view.csv().useSuggestedForTest() != null && !view.isBusy(), "a key suggested");
            onEdt(() -> {
                view.csv().useSuggestedForTest().doClick(); // rows matched by sku, wherever they are
                return null;
            });
            waitFor(() -> !view.isBusy() && view.csv().result() != null && view.csv().result().keyed(), "by key");
        }
        if (kind == CompareView.Kind.FOLDERS) {
            waitFor(() -> view.folder().result() != null, "the folders compared");
        }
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

    /** The visible part of a component inside a scroll pane. */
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

    /** Pixels close to {@code c} in {@code r}. */
    private static int pixelsLike(BufferedImage img, Rectangle r, Color c) {
        int n = 0;
        for (int y = r.y; y < r.y + r.height; y++) {
            for (int x = r.x; x < r.x + r.width; x++) {
                Color p = new Color(img.getRGB(x, y));
                if (Math.abs(p.getRed() - c.getRed()) + Math.abs(p.getGreen() - c.getGreen())
                        + Math.abs(p.getBlue() - c.getBlue()) <= 12) {
                    n++;
                }
            }
        }
        return n;
    }

    private static JTable firstTable(Container c) {
        for (Component k : c.getComponents()) {
            if (k instanceof JTable t && t.isShowing()) {
                return t;
            }
            if (k instanceof Container inner) {
                JTable t = firstTable(inner);
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
    }

    /** Two tables: rows read, and the added, removed and changed rows coloured as in Logsift. */
    private void assertTable(BufferedImage img, String look) throws Exception {
        JTable t = onEdt(() -> view.csv().tableForTest());
        Rectangle r = visible(t);
        assertInk(img, r, 60, look + ", the table");
        for (String kind : List.of("added", "removed", "changed")) {
            Color bg = onEdt(() -> switch (kind) {
                case "added" -> Theme.color("Logsift.diff.table.added", 0xECFDF3, 0x1B2D21);
                case "removed" -> Theme.color("Logsift.diff.table.removed", 0xFEF2F2, 0x33201F);
                default -> Theme.color("Logsift.diff.table.changed", 0xFFFBEB, 0x2B271B);
            });
            assertTrue(pixelsLike(img, r, bg) > 300, look + ": " + kind + " rows coloured");
        }
    }

    /** Two texts: both sides' lines read, and each file's name above its own side. */
    private void assertText(BufferedImage img, String look) throws Exception {
        int[] at = onEdt(() -> view.text().fileRowSplitForTest());
        assertTrue(at[1] > 300 && Math.abs(at[0] - at[1]) <= 1, look + ": the right name starts where its side does, "
                + at[0] + " vs " + at[1]);
        for (int s = 0; s < 2; s++) {
            int side = s;
            DiffPane p = onEdt(() -> view.text().paneForTest(side));
            Rectangle r = visible(p);
            assertInk(img, r, r.height / 18 * 3 / 2, look + ", side " + s);
        }
    }

    private void assertFolders(BufferedImage img, String look) throws Exception {
        JTable t = onEdt(() -> firstTable(view.folder()));
        assertNotNull(t, "the folders' table");
        assertInk(img, visible(t), 30, look + ", the folders");
    }

    @Test
    @Order(1)
    void inLogsiftsLook() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(false);
            return null;
        });
        show(tables.resolve("prices-old.csv"), tables.resolve("prices-new.csv"));
        compared(CompareView.Kind.TABLE);
        assertTable(shot("embed-compare-table-logsift-light"), "Logsift's look, light");
        // F7 from the host's menu: the first difference selected
        onEdt(() -> {
            view.actions().nextDifference().actionPerformed(null);
            return null;
        });
        assertTrue(onEdt(() -> view.csv().tableForTest().getSelectedRow() >= 0), "a difference selected");

        onEdt(() -> {
            view.compare(oldText, newText);
            return null;
        });
        compared(CompareView.Kind.TEXT);
        onEdt(() -> view.nextDifference(true));
        assertText(shot("embed-compare-text-logsift-light"), "Logsift's look, light");

        onEdt(() -> {
            view.compare(tables.resolve("release-1"), tables.resolve("release-2"));
            return null;
        });
        compared(CompareView.Kind.FOLDERS);
        assertFolders(shot("embed-compare-folders-logsift-light"), "Logsift's look, light");

        // Choose Files: the file browsers in the comparison's place
        onEdt(() -> {
            view.showChooser(true);
            return null;
        });
        assertTrue(onEdt(view::isChooserShown));
        shot("embed-compare-chooser-logsift-light");
    }

    @Test
    @Order(2)
    void darkInLogsiftsDarkLook() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(true);
            return null;
        });
        show(tables.resolve("prices-old.csv"), tables.resolve("prices-new.csv"));
        compared(CompareView.Kind.TABLE);
        assertTrue(Theme.isDark());
        assertTrue(onEdt(() -> view.csv().tableForTest().getBackground().getRed() < 80), "the table is dark");
        assertTable(shot("embed-compare-table-logsift-dark"), "Logsift's look, dark");
        onEdt(() -> {
            view.compare(oldText, newText);
            return null;
        });
        compared(CompareView.Kind.TEXT);
        assertText(shot("embed-compare-text-logsift-dark"), "Logsift's look, dark");
    }

    @Test
    @Order(3)
    void inFlatLafsOwnLook() throws Exception {
        onEdt(() -> {
            Theme.apply(Theme.Style.CLASSIC, false);
            return null;
        });
        show(tables.resolve("prices-old.csv"), tables.resolve("prices-new.csv"));
        compared(CompareView.Kind.TABLE);
        assertTable(shot("embed-compare-table-classic"), "Classic");
    }

    @Test
    @Order(4)
    void inTheProgramsOwnLook() throws Exception {
        onEdt(() -> {
            closeAll();
            UIManager.setLookAndFeel(new MetalLookAndFeel());
            return null;
        });
        show(tables.resolve("prices-old.csv"), tables.resolve("prices-new.csv"));
        assertTrue(onEdt(() -> UIManager.getLookAndFeel() instanceof MetalLookAndFeel), "the comparison set no look");
        compared(CompareView.Kind.TABLE);
        assertTable(shot("embed-compare-table-metal"), "Metal");
        // a double-click on a row opens its line in the host's viewer
        onEdt(() -> {
            view.csv().openRowForTest(0);
            return null;
        });
        assertEquals(1, opened.size(), "the host opened a line: " + opened);
        assertTrue(opened.get(0).matches("prices-new\\.csv:\\d+|prices-old\\.csv:\\d+"), opened.get(0));

        onEdt(() -> {
            view.compare(oldText, newText);
            return null;
        });
        compared(CompareView.Kind.TEXT);
        assertText(shot("embed-compare-text-metal"), "Metal");
        onEdt(() -> {
            view.compare(tables.resolve("release-1"), tables.resolve("release-2"));
            return null;
        });
        compared(CompareView.Kind.FOLDERS);
        assertFolders(shot("embed-compare-folders-metal"), "Metal");
        assertTrue(onEdt(() -> UIManager.getLookAndFeel() instanceof MetalLookAndFeel), "still the program's look");
    }
}
