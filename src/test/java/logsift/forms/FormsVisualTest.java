package logsift.forms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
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
import logsift.theme.LogsiftTheme;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Logsift's forms grid in a plain window of another program: services to configure, three cells
 * wrong, a range selected and a choice's list open, in Logsift's look (light and dark) and in
 * Swing's own (Metal). Screenshots go to {@code build/screenshots-forms}.
 */
@Tag("visual")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FormsVisualTest {
    private final Path shots = Path.of(System.getProperty("logsift.screenshots", "build/screenshots"))
            .resolveSibling("screenshots-forms");
    private JFrame frame;
    private LogsiftGrid grid;

    @BeforeAll
    void setUp() throws Exception {
        Files.createDirectories(shots);
    }

    @AfterAll
    void tearDown() throws Exception {
        onEdt(() -> {
            close();
            FlatLightLaf.setup(); // Logsift's Classic look, as the other visual tests expect
            FlatLaf.updateUI();
            return null;
        });
    }

    private void close() {
        if (frame != null) {
            frame.dispose();
            frame = null;
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"logsift-light", "logsift-dark", "metal"})
    void servicesInEachLook(String look) throws Exception {
        onEdt(() -> {
            close();
            switch (look) {
                case "logsift-light" -> LogsiftTheme.install(false);
                case "logsift-dark" -> LogsiftTheme.install(true);
                default -> UIManager.setLookAndFeel(new MetalLookAndFeel());
            }
            grid = FormsSample.services();
            grid.table.paintFocused = true; // as when the person works in it, wherever the test's window is
            JMenuBar bar = new JMenuBar();
            JMenu edit = new JMenu("Edit");
            for (var a : grid.actions().all()) {
                edit.add(a);
            }
            bar.add(edit);
            frame = new JFrame("Services");
            frame.setJMenuBar(bar);
            frame.add(grid, BorderLayout.CENTER);
            frame.setSize(1240, 470);
            frame.setLocation(60, 60);
            frame.setVisible(true);
            return null;
        });
        waitFor(() -> grid.isShowing() && grid.table.getHeight() > 0, "the grid shown");
        settle();

        // three cells are wrong, and say why
        List<Problem> problems = onEdt(grid::problems);
        assertEquals(3, problems.size(), problems.toString());
        assertEquals("Must be from 1 to 65535", onEdt(() -> grid.problem(4, "port")));
        assertEquals("Required", onEdt(() -> grid.problem(6, "host")));
        assertTrue(onEdt(() -> grid.problem(7, "protocol")).startsWith("‘SFTP’ isn't one of"));

        // a range: hosts to ports of three rows
        onEdt(() -> {
            grid.table.requestFocusInWindow();
            grid.select(1, "host", 3, "port");
            return null;
        });
        settle();
        BufferedImage range = shot("forms-" + look + "-range");
        Color bg = onEdt(Palette::background);
        Point inRange = center(grid.table, 2, 2);
        Point outside = center(grid.table, 5, 2);
        assertNotEquals(bg.getRGB(), pixel(range, inRange).getRGB(), "a selected cell is shaded");
        assertTrue(near(pixel(range, outside), bg, 40), "a cell outside the range isn't: " + pixel(range, outside));
        Rectangle wrong = onEdt(() -> SwingUtilities.convertRectangle(grid.table, grid.table.getCellRect(4, 3, false), frame.getRootPane()));
        Color corner = pixel(range, new Point(wrong.x + wrong.width - 2, wrong.y + 1));
        assertTrue(corner.getRed() > corner.getGreen() + 60 && corner.getRed() > corner.getBlue() + 40,
                "a wrong cell has a red corner: " + corner);

        // a choice's list, open under its cell
        onEdt(() -> {
            grid.select(2, "protocol");
            grid.table.startEdit(2, 2, null, true);
            return null;
        });
        waitFor(() -> grid.table.editor.listShowing(), "the choices shown");
        settle();
        shot("forms-" + look + "-choice");
        assertEquals(List.of("TCP", "UDP", "HTTP", "HTTPS", "gRPC"), onEdt(() -> grid.table.editor.shownChoices()));
        assertEquals("gRPC", onEdt(() -> grid.table.editor.list.getSelectedValue()), "the value now is the one picked");
        // Up and Enter pick the one above it
        onEdt(() -> {
            press(grid.table.editor.field, java.awt.event.KeyEvent.VK_UP);
            press(grid.table.editor.field, java.awt.event.KeyEvent.VK_ENTER);
            return null;
        });
        settle();
        assertEquals("HTTPS", onEdt(() -> grid.get(2, "protocol")));
        assertTrue(onEdt(() -> !grid.table.isEditing()));
        onEdt(() -> grid.undo());
        assertEquals("gRPC", onEdt(() -> grid.get(2, "protocol")));
    }

    private static void press(JComponent c, int key) {
        long now = System.currentTimeMillis();
        c.dispatchEvent(new java.awt.event.KeyEvent(c, java.awt.event.KeyEvent.KEY_PRESSED, now, 0, key, java.awt.event.KeyEvent.CHAR_UNDEFINED));
    }

    private Point center(GridTable t, int r, int c) throws Exception {
        return onEdt(() -> {
            Rectangle cell = t.getCellRect(r, c, false);
            Point p = SwingUtilities.convertPoint(t, cell.x + cell.width / 2, cell.y + cell.height / 2 + cell.height / 3, frame.getRootPane());
            return p;
        });
    }

    private static Color pixel(BufferedImage img, Point p) {
        return new Color(img.getRGB(p.x, p.y));
    }

    private static boolean near(Color a, Color b, int tolerance) {
        return Math.abs(a.getRed() - b.getRed()) + Math.abs(a.getGreen() - b.getGreen()) + Math.abs(a.getBlue() - b.getBlue()) <= tolerance;
    }

    /** The window as it shows, with the popups over it (a list may be a window of its own). */
    private BufferedImage shot(String name) throws Exception {
        settle();
        BufferedImage img = onEdt(() -> {
            JComponent root = frame.getRootPane();
            BufferedImage im = new BufferedImage(root.getWidth(), root.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = im.createGraphics();
            root.printAll(g);
            Point origin = root.getLocationOnScreen();
            // a popup may be an AWT panel in the window (Metal's), which a Swing print leaves out
            for (java.awt.Component c : frame.getLayeredPane().getComponents()) {
                if (!(c instanceof JComponent) && c.isShowing()) {
                    Point p = SwingUtilities.convertPoint(c.getParent(), c.getLocation(), root);
                    Graphics2D cg = (Graphics2D) g.create(p.x, p.y, c.getWidth(), c.getHeight());
                    c.printAll(cg);
                    cg.dispose();
                }
            }
            for (Window w : frame.getOwnedWindows()) {
                if (w.isShowing() && w.getWidth() > 0) {
                    Point p = w.getLocationOnScreen();
                    Graphics2D wg = (Graphics2D) g.create(p.x - origin.x, p.y - origin.y, w.getWidth(), w.getHeight());
                    w.printAll(wg);
                    wg.dispose();
                }
            }
            g.dispose();
            return im;
        });
        Path out = shots.resolve(name + ".png");
        ImageIO.write(img, "png", out.toFile());
        System.out.println("Screenshot: " + out);
        return img;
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
        for (int i = 0; i < 4; i++) {
            onEdt(() -> null);
            Thread.sleep(120);
        }
    }
}
