package logsift.forms;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

/**
 * The row numbers left of the grid, as a spreadsheet has them: a click selects a row, a drag or
 * Shift+click several; rows with a problem get a thin red tick; the new row shows a plus.
 */
final class RowHeader extends JComponent {
    private final GridTable table;
    private int pressed = -1;
    private int hover = -1;

    RowHeader(GridTable table) {
        this.table = table;
        setOpaque(true);
        MouseAdapter m = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                int r = table.rowAtPoint(new java.awt.Point(0, e.getY()));
                if (r < 0) {
                    return;
                }
                if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
                    return;
                }
                table.requestFocusInWindow();
                if (table.model.isNewRow(r)) {
                    table.changeSelection(r, 0, false, false);
                    pressed = -1;
                    return;
                }
                int from = e.isShiftDown() && table.activeRow() >= 0 ? table.activeRow() : r;
                pressed = from;
                selectRows(from, r);
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (pressed >= 0) {
                    int r = table.rowAtPoint(new java.awt.Point(0, e.getY()));
                    if (r < 0) {
                        r = e.getY() < 0 ? 0 : table.model.dataRows() - 1;
                    }
                    selectRows(pressed, Math.min(r, table.model.dataRows() - 1));
                    table.scrollRectToVisible(table.getCellRect(r, table.activeColumn() < 0 ? 0 : table.activeColumn(), true));
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                pressed = -1;
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                int r = table.rowAtPoint(new java.awt.Point(0, e.getY()));
                if (r != hover) {
                    hover = r;
                    repaint();
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = -1;
                repaint();
            }
        };
        addMouseListener(m);
        addMouseMotionListener(m);
    }

    private void selectRows(int from, int to) {
        if (table.getColumnCount() == 0 || to < 0) {
            return;
        }
        table.getSelectionModel().setSelectionInterval(from, to);
        table.getColumnModel().getSelectionModel().setSelectionInterval(0, table.getColumnCount() - 1);
        table.getColumnModel().getSelectionModel().setAnchorSelectionIndex(0);
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(numberFont());
        int digits = Math.max(3, String.valueOf(Math.max(1, table.model.dataRows())).length());
        int w = fm.stringWidth("0".repeat(digits)) + table.px(22);
        return new Dimension(w, Math.max(table.getPreferredSize().height, table.getHeight()));
    }

    private Font numberFont() {
        return Palette.small(table.getFont());
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Palette.hints(g2);
        Rectangle clip = g.getClipBounds();
        int w = getWidth();
        g2.setColor(Palette.header());
        g2.fillRect(clip.x, clip.y, clip.width, clip.height);
        Range sel = table.selection();
        Color line = Palette.grid();
        Font font = numberFont();
        g2.setFont(font);
        FontMetrics fm = g2.getFontMetrics();
        int rows = table.getRowCount();
        int first = Math.max(0, table.rowAtPoint(new java.awt.Point(0, clip.y)));
        int last = table.rowAtPoint(new java.awt.Point(0, clip.y + clip.height));
        if (last < 0) {
            last = rows - 1;
        }
        boolean focused = table.focusedHere();
        for (int r = first; r <= last && r < rows; r++) {
            Rectangle cell = table.getCellRect(r, 0, true);
            boolean selected = sel != null && r >= sel.r0() && r <= sel.r1();
            if (selected) {
                g2.setColor(Palette.headerSelected());
                g2.fillRect(0, cell.y, w, cell.height);
            }
            if (table.model.isNewRow(r)) {
                Color c = hover == r || selected ? Palette.muted() : Palette.faint();
                Glyphs.plus(g2, w - table.px(8) - table.px(5), cell.y + cell.height / 2.0, table.px(9), c);
            } else {
                String s = Integer.toString(r + 1);
                g2.setColor(selected && focused ? Palette.foreground() : selected ? Palette.muted() : Palette.faint());
                int baseline = cell.y + (cell.height - fm.getHeight()) / 2 + fm.getAscent();
                g2.drawString(s, w - table.px(8) - fm.stringWidth(s), baseline);
                if (table.rowHasProblem(r)) {
                    g2.setColor(Palette.error());
                    g2.fillRect(0, cell.y + table.px(4), Math.max(2, table.px(2)), cell.height - table.px(8) - 1);
                }
            }
            g2.setColor(line);
            g2.fillRect(0, cell.y + cell.height - 1, w, 1);
        }
        g2.setColor(line);
        g2.fillRect(w - 1, clip.y, 1, clip.height);
        g2.dispose();
    }
}
