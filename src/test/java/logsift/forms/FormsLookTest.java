package logsift.forms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.metal.MetalLookAndFeel;
import logsift.theme.LogsiftTheme;
import org.junit.jupiter.api.Test;

/** The grid paints in Logsift's look, light and dark, and in Metal, without a display, and follows a switch. */
class FormsLookTest {
    @Test
    void paintsInEachLook() throws Exception {
        LookAndFeel was = UIManager.getLookAndFeel();
        try {
            LogsiftTheme.install(false);
            LogsiftGrid grid = FormsSample.services();
            BufferedImage light = paint(grid);
            assertEquals(Color.WHITE, Palette.background());
            assertRedCorner(grid, light);

            LogsiftTheme.install(true);
            SwingUtilities.updateComponentTreeUI(grid); // what a switch does to the windows open
            BufferedImage dark = paint(grid);
            assertNotEquals(pixel(grid, light, 0, 0), pixel(grid, dark, 0, 0), "a cell follows the switch");
            assertTrue(Palette.luminance(pixel(grid, dark, 0, 0)) < 0.2, "dark: " + pixel(grid, dark, 0, 0));
            assertRedCorner(grid, dark);
            assertEquals(new Color(0x0E0E11), grid.table.getBackground());

            UIManager.setLookAndFeel(new MetalLookAndFeel());
            SwingUtilities.updateComponentTreeUI(grid);
            BufferedImage metal = paint(grid);
            assertRedCorner(grid, metal);
            assertTrue(Palette.luminance(pixel(grid, metal, 0, 0)) > 0.8);
            assertTrue(grid.table.getRowHeight() >= 20, "rows with room around the text: " + grid.table.getRowHeight());
        } finally {
            UIManager.setLookAndFeel(was);
        }
    }

    private static void assertRedCorner(LogsiftGrid grid, BufferedImage img) {
        Rectangle cell = SwingUtilities.convertRectangle(grid.table, grid.table.getCellRect(4, 3, false), grid);
        Color c = new Color(img.getRGB(cell.x + cell.width - 2, cell.y + 1));
        assertTrue(c.getRed() > c.getGreen() + 60, "a wrong cell's corner is red: " + c);
    }

    private static Color pixel(LogsiftGrid grid, BufferedImage img, int r, int c) {
        Rectangle cell = SwingUtilities.convertRectangle(grid.table, grid.table.getCellRect(r, c, false), grid);
        Point p = new Point(cell.x + cell.width - 4, cell.y + cell.height - 4);
        return new Color(img.getRGB(p.x, p.y));
    }

    /** Laid out and painted as in a window of 1200 by 420, without one. */
    private static BufferedImage paint(LogsiftGrid grid) {
        grid.setSize(1200, 420);
        layout(grid);
        BufferedImage img = new BufferedImage(1200, 420, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        grid.printAll(g);
        g.dispose();
        return img;
    }

    private static void layout(Component c) {
        if (c instanceof Container k) {
            k.doLayout();
            for (Component child : k.getComponents()) {
                layout(child);
            }
        }
    }
}
