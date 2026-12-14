package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JSplitPane;
import javax.swing.KeyStroke;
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
 * Logsift's log viewer in a plain window of another program: under Swing's own look (Metal) and
 * under FlatLaf, its shortcuts without any menu, and two viewers side by side. Screenshots go to
 * {@code build/screenshots-embed}.
 */
@Tag("visual")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EmbedVisualTest {
    private final Path shots = Path.of(System.getProperty("logsift.screenshots", "build/screenshots"))
            .resolveSibling("screenshots-embed");
    private Path dir;
    private Path log;
    private Path other;
    private JFrame frame;
    private final List<LogViewer> open = new ArrayList<>();

    @BeforeAll
    void setUp() throws Exception {
        Files.createDirectories(shots);
        dir = Files.createTempDirectory("logsift-embed-visual");
        log = dir.resolve("orders.log");
        other = dir.resolve("gateway.log");
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            String time = String.format("2026-12-01 09:%02d:%02d.%03d", (i / 60) % 60, i % 60, (i * 37) % 1000);
            String level = i % 41 == 0 ? "ERROR" : i % 13 == 0 ? "WARN " : "INFO ";
            a.append(time).append(' ').append(level).append(" [worker-").append(i % 4).append("] OrderService - order ")
                    .append(10_000 + i).append(i % 41 == 0 ? " failed: payment timed out" : " done").append('\n');
            b.append(time).append(' ').append(level).append(" [io-").append(i % 3).append("] Gateway - POST /orders ")
                    .append(i % 41 == 0 ? "504" : "201").append(" in ").append(12 + i % 90).append(" ms\n");
        }
        Files.writeString(log, a);
        Files.writeString(other, b);
    }

    @AfterAll
    void tearDown() throws Exception {
        onEdt(() -> {
            open.forEach(LogViewer::close);
            if (frame != null) {
                frame.dispose();
            }
            Theme.apply(Theme.Style.CLASSIC, false); // as the other visual tests expect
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

    private static void waitFor(BooleanSupplier check, String what) throws Exception {
        long end = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < end) {
            if (onEdt(check::getAsBoolean)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            onEdt(() -> null);
            Thread.sleep(150);
        }
    }

    /** A plain window with one component, as another program would have it (no menus). */
    private JFrame window(JComponent content) {
        if (frame != null) {
            frame.dispose();
        }
        frame = new JFrame("Host program");
        frame.add(content, BorderLayout.CENTER);
        frame.setSize(1100, 700);
        frame.setLocation(60, 60);
        frame.setVisible(true);
        return frame;
    }

    private LogViewer viewer(LogsiftContext ctx, Path file, LogViewerHost host) throws Exception {
        LogViewer v = onEdt(() -> LogViewer.opener(ctx).host(host).open(file));
        open.add(v);
        waitFor(() -> !v.isReading() && v.lineCount() >= 3000, "the log read");
        return v;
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

    /**
     * The log's text is there to read: in the log view's area of the screenshot, many pixels
     * differ clearly from the view's background.
     */
    private void assertTextVisible(BufferedImage img, LogViewer v, String look) throws Exception {
        LogView view = ((LogTab) v).mainView();
        java.awt.Rectangle r = onEdt(() -> {
            JComponent c = view.canvasForTest();
            Point p = SwingUtilities.convertPoint(c, 0, 0, frame.getRootPane());
            return new java.awt.Rectangle(p.x, p.y, c.getWidth(), c.getHeight());
        });
        Color bg = new Color(img.getRGB(r.x + r.width - 3, r.y + r.height - 3));
        int ink = 0;
        int rowsWithInk = 0;
        for (int y = r.y; y < r.y + r.height; y++) {
            int inRow = 0;
            for (int x = r.x; x < r.x + r.width; x++) {
                Color c = new Color(img.getRGB(x, y));
                int d = Math.abs(c.getRed() - bg.getRed()) + Math.abs(c.getGreen() - bg.getGreen())
                        + Math.abs(c.getBlue() - bg.getBlue());
                if (d > 200) {
                    inRow++;
                }
            }
            ink += inRow;
            if (inRow >= 20) {
                rowsWithInk++;
            }
        }
        // Text on most of the visible lines (each about 18 px), however small the font: a blank
        // or unreadable view has next to none.
        int lines = r.height / 18;
        assertTrue(rowsWithInk > lines * 2 && ink > lines * 100,
                look + ": the log's text shows (" + ink + " dark-on-light pixels in " + rowsWithInk + " pixel rows, "
                        + lines + " lines)");
    }

    @Test
    @Order(1)
    void showsUnderMetalWithoutLogsiftsLook() throws Exception {
        LogsiftContext ctx = LogsiftContext.of(dir.resolve("host-home"));
        onEdt(() -> {
            UIManager.setLookAndFeel(new MetalLookAndFeel());
            return null;
        });
        LogViewer v = viewer(ctx, log, new LogViewerHost() {});
        onEdt(() -> window(v));
        assertTrue(onEdt(() -> UIManager.getLookAndFeel() instanceof MetalLookAndFeel), "the viewer set no look");
        assertFalse(Theme.isDark());
        onEdt(() -> {
            v.goToLine(42);
            v.openFindBar("payment");
            return null;
        });
        waitFor(() -> v.selectedLine() == 42, "line 42");
        BufferedImage img = shot("embed-metal");
        assertTextVisible(img, v, "Metal");
    }

    @Test
    @Order(2)
    void shortcutsWorkWithoutMenus() throws Exception {
        LogViewer v = open.get(0);
        assertNull(onEdt(frame::getJMenuBar), "the host has no menus");
        JComponent target = onEdt(() -> ((LogTab) v).mainView().canvasForTest());
        int menu = UiKit.menuMask();
        java.util.function.Consumer<KeyStroke> press = k -> {
            try {
                onEdt(() -> {
                    KeyEvent e = new KeyEvent(target, KeyEvent.KEY_PRESSED, System.currentTimeMillis(),
                            k.getModifiers(), k.getKeyCode(), KeyEvent.CHAR_UNDEFINED);
                    assertTrue(SwingUtilities.processKeyBindings(e), "a binding for " + k);
                    return null;
                });
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
        // ⌘T / Ctrl+T: follow
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_T, menu));
        assertTrue(onEdt(v::isFollow), "follow on by its shortcut");
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_T, menu));
        assertFalse(onEdt(v::isFollow), "and off");
        // ⌘F2: a bookmark on the selected line; F2 goes to it
        onEdt(() -> {
            v.goToLine(100);
            return null;
        });
        waitFor(() -> v.selectedLine() == 100, "line 100");
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_F2, menu));
        assertEquals(Map.of(100L, ""), onEdt(v::bookmarkedLines));
        onEdt(() -> {
            v.goToLine(5);
            return null;
        });
        waitFor(() -> v.selectedLine() == 5, "line 5");
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0));
        waitFor(() -> v.selectedLine() == 100, "back at the bookmark by F2");
        // F8: the next error (lines 1, 42, 83… are errors)
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0));
        Thread.sleep(1500);
        assertEquals(124, (long) onEdt(v::selectedLine), "the next error after line 100");
        // ⇧⌘H: matching only
        onEdt(() -> {
            v.addFilter("ERROR", LogViewer.FilterMode.MARK);
            return null;
        });
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_H, menu | InputEvent.SHIFT_DOWN_MASK));
        assertTrue(onEdt(v::isMatchingOnly), "matching only by its shortcut");
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_H, menu | InputEvent.SHIFT_DOWN_MASK));
        // ⌘F: the find bar, with the focus in it
        onEdt(() -> {
            ((LogTab) v).findBar().close();
            return null;
        });
        press.accept(KeyStroke.getKeyStroke(KeyEvent.VK_F, menu));
        assertTrue(onEdt(() -> ((LogTab) v).findBar().isVisible()), "the find bar opened by its shortcut");
        shot("embed-metal-shortcuts");
    }

    @Test
    @Order(3)
    void twoViewersSideBySideUnderFlatLaf() throws Exception {
        onEdt(() -> {
            Theme.apply(Theme.Style.CLASSIC, false); // FlatLaf light, as a host using FlatLaf would
            return null;
        });
        LogsiftContext ctx = LogsiftContext.of(dir.resolve("host-home"));
        List<LogViewer> placed = new ArrayList<>();
        JSplitPane split = onEdt(() -> new JSplitPane(JSplitPane.HORIZONTAL_SPLIT));
        LogViewerHost host = new LogViewerHost() {
            @Override
            public void placeCopy(LogViewer source, LogViewer copy) {
                placed.add(copy);
                open.add(copy);
                split.setRightComponent(copy);
                split.setDividerLocation(0.5);
            }
        };
        LogViewer left = viewer(ctx, log, host);
        onEdt(() -> {
            split.setLeftComponent(left);
            split.setResizeWeight(0.5);
            window(split);
            left.addFilter("ERROR", LogViewer.FilterMode.SHOW);
            return null;
        });
        waitFor(left::isFiltering, "filtered");
        waitFor(() -> left.isMatchingOnly(), "matching only");
        onEdt(() -> {
            left.goToLine(83);
            return null;
        });
        waitFor(() -> left.selectedLine() == 83, "line 83");
        assertTrue(left.actions().split().isEnabled(), "the host places copies");
        onEdt(() -> {
            left.actions().split().actionPerformed(null);
            return null;
        });
        waitFor(() -> !placed.isEmpty(), "the copy placed");
        LogViewer right = placed.get(0);
        waitFor(() -> right.isFiltering() && right.selectedLine() == 83, "the copy has the same filter and line");
        // each changes on its own from then on
        onEdt(() -> {
            right.clearFilters();
            return null;
        });
        waitFor(() -> !right.isFiltering(), "the right one cleared");
        assertTrue(onEdt(left::isFiltering), "the left one keeps its filter");
        BufferedImage img = shot("embed-flatlaf-side-by-side");
        assertTextVisible(img, left, "FlatLaf, left");
        assertTextVisible(img, right, "FlatLaf, right");
    }

    @Test
    @Order(4)
    void aDarkLookGivesDarkColors() throws Exception {
        onEdt(() -> {
            Theme.apply(Theme.Style.CLASSIC, true); // FlatLaf dark
            return null;
        });
        settle();
        assertTrue(Theme.isDark());
        LogViewer v = open.get(open.size() - 1);
        assertTrue(onEdt(() -> Theme.background().getRed() < 80), "the log's background is dark");
        BufferedImage img = shot("embed-flatlaf-dark");
        assertTextVisible(img, v, "FlatLaf dark");
        // a dark look that isn't FlatLaf: the program says so
        onEdt(() -> {
            UIManager.setLookAndFeel(new MetalLookAndFeel());
            SwingUtilities.updateComponentTreeUI(frame);
            LogViewer.setDarkMode(() -> true);
            return null;
        });
        try {
            assertTrue(onEdt(() -> Theme.background().getRed() < 80), "dark when the program says so");
            BufferedImage metalDark = shot("embed-metal-dark");
            assertTextVisible(metalDark, v, "Metal, dark");
        } finally {
            onEdt(() -> {
                LogViewer.setDarkMode(null);
                return null;
            });
        }
        assertFalse(Theme.isDark(), "Metal again by itself");
    }

    @Test
    @Order(5)
    void viewersOfTwoProgramsShowTheirOwnBookmarks() throws Exception {
        onEdt(() -> {
            Theme.apply(Theme.Style.CLASSIC, false);
            return null;
        });
        LogViewer a = viewer(LogsiftContext.of(dir.resolve("program-a")), other, new LogViewerHost() {});
        LogViewer b = viewer(LogsiftContext.of(dir.resolve("program-b")), other, new LogViewerHost() {});
        onEdt(() -> {
            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, a, b);
            split.setResizeWeight(0.5);
            window(split);
            a.setBookmark(3, "a's");
            a.goToLine(3);
            b.goToLine(3);
            return null;
        });
        waitFor(() -> a.selectedLine() == 3 && b.selectedLine() == 3, "both at line 3");
        Thread.sleep(2300); // b looks at its bookmark file every 2 s
        assertEquals(Map.of(3L, "a's"), onEdt(a::bookmarkedLines));
        assertTrue(onEdt(b::bookmarkedLines).isEmpty(), "b's program has its own bookmarks");
        shot("embed-two-programs");
        onEdt(() -> {
            a.close();
            b.close();
            return null;
        });
        assertNotNull(a.context().home());
    }

    @Test
    @Order(6)
    void aProgramCanUseLogsiftsLook() throws Exception {
        LogsiftContext ctx = LogsiftContext.of(dir.resolve("themed-home"));
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(false);
            return null;
        });
        LogViewer v = viewer(ctx, log, new LogViewerHost() {});
        onEdt(() -> window(v));
        onEdt(() -> {
            v.goToLine(42);
            v.openFindBar("payment");
            return null;
        });
        waitFor(() -> v.selectedLine() == 42, "line 42");
        assertTrue(onEdt(logsift.theme.LogsiftTheme::isInstalled));
        assertEquals(new java.awt.Color(0xFFFFFF), onEdt(() -> new java.awt.Color(UIManager.getColor("Logsift.log.background").getRGB())));
        assertTextVisible(shot("embed-logsift-light"), v, "Logsift's look, light");
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(true);
            return null;
        });
        settle();
        assertTrue(Theme.isDark(), "the viewer follows the switch to dark");
        assertTextVisible(shot("embed-logsift-dark"), v, "Logsift's look, dark");
    }
}
