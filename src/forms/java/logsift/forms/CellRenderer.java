package logsift.forms;

import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import javax.swing.Icon;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.TableCellRenderer;

/**
 * Paints a cell: its value as its type shows it (numbers on the right, a checkbox, a file's name
 * kept when its folder doesn't fit, a chevron on a choice), the selection, and a wrong value's
 * red corner and underline.
 */
final class CellRenderer extends JComponent implements TableCellRenderer {
    private final GridTable table;
    /** The look's checkbox icon paints from a checkbox's state: this one's. */
    private final JCheckBox box = new JCheckBox();
    private Column column;
    private Object value;
    private String text;
    private boolean selected;
    private boolean active;
    private boolean newRow;
    private boolean chevron;
    private boolean invalid;

    CellRenderer(GridTable table) {
        this.table = table;
        box.setOpaque(false);
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (box != null) {
            box.updateUI();
        }
    }

    @Override
    public Component getTableCellRendererComponent(JTable t, Object v, boolean isSelected, boolean hasFocus, int row, int col) {
        GridModel m = table.model;
        column = m.columns.get(col);
        value = v;
        newRow = m.isNewRow(row);
        text = newRow ? (col == 0 ? "New row" : "") : oneLine(Values.format(column, v));
        // from the selection itself, not isSelected: printing (a screenshot) shows it too
        Range sel = table.selection();
        active = row == table.activeRow() && col == table.activeColumn();
        selected = sel != null && sel.contains(row, col) && !active;
        invalid = !newRow && m.problem(row, col) != null;
        chevron = column.type == Column.Type.CHOICE && !column.readOnly && !newRow
                && (active || (row == table.hoverRow && col == table.hoverColumn));
        setFont(t.getFont());
        return this;
    }

    private static String oneLine(String s) {
        return s.indexOf('\n') < 0 ? s : s.replace("\r", "").replace('\n', ' ');
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Palette.hints(g2);
        int w = getWidth();
        int h = getHeight();
        boolean focused = table.focusedHere();
        g2.setColor(selected ? Palette.selection(focused) : Palette.background());
        g2.fillRect(0, 0, w, h);
        if (invalid) {
            g2.setColor(Palette.errorWash());
            g2.fillRect(0, 0, w, h);
        }
        int pad = table.px(8);
        Font font = getFont();
        FontMetrics fm = g2.getFontMetrics(font);
        int baseline = (h - fm.getHeight()) / 2 + fm.getAscent();
        Color fg = newRow ? Palette.faint() : column.readOnly ? Palette.muted() : Palette.foreground();
        int textLeft = pad;
        int textRight = pad;
        if (column.type == Column.Type.CHECKBOX && !newRow && !(value instanceof Values.Invalid)) {
            Icon icon = UIManager.getIcon("CheckBox.icon");
            if (icon != null) {
                box.setSelected(Boolean.TRUE.equals(value));
                box.setEnabled(!column.readOnly);
                icon.paintIcon(box, g2, (w - icon.getIconWidth()) / 2, (h - icon.getIconHeight()) / 2);
            } else {
                g2.setColor(fg);
                g2.setFont(font);
                String s = Boolean.TRUE.equals(value) ? "✓" : "";
                g2.drawString(s, (w - fm.stringWidth(s)) / 2, baseline);
            }
        } else {
            int space = w - pad * 2;
            if (chevron) {
                int cw = table.px(10);
                Glyphs.chevron(g2, w - pad - cw / 2.0, h / 2.0, cw * 0.8, Palette.muted());
                space -= cw + table.px(4);
                textRight += cw + table.px(4);
            }
            g2.setFont(font);
            if (column.type == Column.Type.FILE && !newRow && !(value instanceof Values.Invalid)) {
                int[] span = drawPath(g2, fm, text, pad, baseline, space, fg);
                textLeft = span[0];
                textRight = w - span[1];
            } else {
                String s = fit(fm, text, space);
                int sw = fm.stringWidth(s);
                int x = column.numeric() && !newRow ? w - textRight - sw : pad;
                g2.setColor(fg);
                g2.drawString(s, x, baseline);
                textLeft = x;
                textRight = w - (x + sw);
            }
        }
        if (invalid) {
            Color red = Palette.error();
            int size = table.px(7);
            Glyphs.corner(g2, w, 0, size, red);
            int y = Math.min(h - 2, baseline + table.px(3));
            int x0 = text.isEmpty() || column.type == Column.Type.CHECKBOX ? pad : textLeft;
            int x1 = text.isEmpty() || column.type == Column.Type.CHECKBOX ? w - pad : w - textRight;
            g2.setColor(red);
            g2.fillRect(x0, y, Math.max(table.px(12), x1 - x0), Math.max(1, table.px(1)));
        }
        g2.dispose();
    }

    /** A path as folder (muted) and name; the folder loses its start first when it doesn't fit. */
    private static int[] drawPath(Graphics2D g, FontMetrics fm, String path, int x, int baseline, int space, Color fg) {
        int cut = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1;
        String folder = path.substring(0, cut);
        String name = path.substring(cut);
        int nameWidth = fm.stringWidth(name);
        if (nameWidth >= space) {
            String s = fit(fm, name, space);
            g.setColor(fg);
            g.drawString(s, x, baseline);
            return new int[] {x, x + fm.stringWidth(s)};
        }
        String f = folder;
        if (fm.stringWidth(f) + nameWidth > space) {
            int i = 0;
            while (i < f.length() && fm.stringWidth("…" + f.substring(i)) + nameWidth > space) {
                i++;
            }
            f = "…" + f.substring(i);
        }
        g.setColor(Palette.muted());
        g.drawString(f, x, baseline);
        int nx = x + fm.stringWidth(f);
        g.setColor(fg);
        g.drawString(name, nx, baseline);
        return new int[] {x, nx + nameWidth};
    }

    /** {@code s}, ending in … when it's wider than {@code space}. */
    static String fit(FontMetrics fm, String s, int space) {
        if (fm.stringWidth(s) <= space) {
            return s;
        }
        int lo = 0;
        int hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (fm.stringWidth(s.substring(0, mid) + "…") <= space) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo == 0 ? "" : s.substring(0, lo) + "…";
    }

    /** Where the chevron is drawn: a click there opens the list. */
    static boolean onChevron(GridTable table, Rectangle cell, int x) {
        return x >= cell.x + cell.width - table.px(8) - table.px(14);
    }

    // a renderer paints often: skip what JComponent would do for a component in a window
    @Override
    public void invalidate() {}

    @Override
    public void validate() {}

    @Override
    public void revalidate() {}

    @Override
    public void repaint(long tm, int x, int y, int width, int height) {}

    @Override
    public void repaint(Rectangle r) {}

    @Override
    protected void firePropertyChange(String propertyName, Object oldValue, Object newValue) {}

    static void updateTree(Component c) {
        if (c != null) {
            SwingUtilities.updateComponentTreeUI(c);
        }
    }
}
