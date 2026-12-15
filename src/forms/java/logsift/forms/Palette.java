package logsift.forms;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.util.Map;
import javax.swing.UIManager;
import logsift.theme.LogsiftTheme;

/**
 * The grid's colors and fonts, read from the look and feel each time they are painted, so a
 * switch between light and dark shows at once. Logsift's look gives its own keys; any other look
 * gives the table's colors, with the rest mixed from them.
 */
final class Palette {
    private Palette() {}

    static boolean logsift() {
        return LogsiftTheme.isInstalled();
    }

    static Color color(String key, Color fallback) {
        Color c = UIManager.getColor(key);
        return c != null ? c : fallback;
    }

    static Color background() {
        return color("Table.background", Color.WHITE);
    }

    static Color foreground() {
        return color("Table.foreground", Color.BLACK);
    }

    static boolean dark() {
        return luminance(background()) < 0.45;
    }

    /** The lines between cells: a hairline, but one to see cells by. */
    static Color grid() {
        return mix(background(), foreground(), dark() ? 0.13 : 0.10);
    }

    /** The column titles' and row numbers' strip. */
    static Color header() {
        return mix(background(), foreground(), dark() ? 0.035 : 0.022);
    }

    /** A selected column's title, a selected row's number. */
    static Color headerSelected() {
        return logsift() ? color(LogsiftTheme.RAISED, mix(background(), foreground(), 0.08))
                : mix(header(), selection(true), 0.7);
    }

    static Color muted() {
        return logsift() ? color(LogsiftTheme.MUTED, Color.GRAY) : mix(foreground(), background(), 0.38);
    }

    static Color faint() {
        return logsift() ? color(LogsiftTheme.FAINT, Color.GRAY) : mix(foreground(), background(), 0.6);
    }

    /** Selected cells: neutral in Logsift's look, the look's own selection, lightened, in others. */
    static Color selection(boolean focused) {
        if (logsift()) {
            return focused ? color("Table.selectionBackground", new Color(0xE4E4E9))
                    : color("Table.selectionInactiveBackground", color("Table.selectionBackground", new Color(0xEFEFF2)));
        }
        Color sel = color("Table.selectionBackground", new Color(0xB8CFE5));
        return mix(background(), sel, focused ? 0.32 : 0.18);
    }

    /** The edge around the selected cells. */
    static Color outline(boolean focused) {
        Color c;
        if (logsift()) {
            c = mix(foreground(), background(), 0.12);
        } else {
            Color sel = color("Table.selectionBackground", new Color(0x2675BF));
            c = luminance(sel) > 0.55 ? mix(sel, foreground(), 0.5) : sel;
        }
        return focused ? c : mix(c, background(), 0.5);
    }

    static Color error() {
        Color c = UIManager.getColor(LogsiftTheme.ERROR);
        if (c == null) {
            c = UIManager.getColor("Actions.Red");
        }
        return c != null ? c : (dark() ? new Color(0xFF6369) : new Color(0xD93025));
    }

    /** Under a cell whose value is wrong. */
    static Color errorWash() {
        return alpha(error(), dark() ? 0.14 : 0.07);
    }

    static Font font() {
        Font f = UIManager.getFont("Table.font");
        return f != null ? f : new Font(Font.DIALOG, Font.PLAIN, 12);
    }

    /** A heavier weight of {@code base}: Inter SemiBold in Logsift's look, bold elsewhere. */
    static Font strong(Font base) {
        Font semi = UIManager.getFont("semibold.font");
        if (semi != null && logsift()) {
            return semi.deriveFont(base.getSize2D());
        }
        return base.deriveFont(Font.BOLD);
    }

    static Font small(Font base) {
        return base.deriveFont(Math.max(9f, base.getSize2D() - 1f));
    }

    // ---- mixing

    static Color mix(Color a, Color b, double t) {
        return new Color(
                (int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    static Color alpha(Color c, double a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), (int) Math.round(255 * a));
    }

    static double luminance(Color c) {
        return (0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue()) / 255;
    }

    /** Text and shapes smooth, as the system draws its own text. */
    static void hints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        Object desktop = null;
        try {
            desktop = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
        } catch (RuntimeException e) {
            // no desktop
        }
        if (desktop instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() instanceof RenderingHints.Key k) {
                    g.setRenderingHint(k, e.getValue());
                }
            }
        } else {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        }
    }
}
