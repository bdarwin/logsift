package logsift.forms;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.nio.file.Path;
import java.time.LocalDate;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.basic.BasicTableHeaderUI;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;

/** The grid's table: cells selected as a rectangle, edited and moved through as in a spreadsheet. */
final class GridTable extends JTable {
    final GridModel model;
    final CellRenderer renderer;
    final GridEditor editor;
    int hoverRow = -1;
    int hoverColumn = -1;
    /** Where a run of Tabs started: Enter after it goes back to this column on the next row. */
    private int tabStart = -1;
    JPopupMenu contextMenu;
    /** The chooser's answer in tests (null: ask the person). */
    java.util.function.Function<Path, Path> chooser;

    GridTable(GridModel model) {
        super(model);
        this.model = model;
        renderer = new CellRenderer(this);
        editor = new GridEditor(this);
        setAutoCreateColumnsFromModel(false);
        setCellSelectionEnabled(true);
        getSelectionModel().setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
        getColumnModel().getSelectionModel().setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
        setSurrendersFocusOnKeystroke(true);
        putClientProperty("JTable.autoStartsEdit", Boolean.FALSE);
        putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        setFillsViewportHeight(true);
        setAutoResizeMode(AUTO_RESIZE_OFF);
        setDefaultRenderer(Object.class, renderer);
        setDefaultEditor(Object.class, editor);
        getTableHeader().setReorderingAllowed(false);
        getTableHeader().setDefaultRenderer(new HeaderRenderer());
        setToolTipText(""); // tooltips per cell
        model.select = this::select;
        mouse();
        typing();
        lookChanged();
    }

    // ---- look

    @Override
    public void updateUI() {
        super.updateUI();
        if (editor != null) {
            lookChanged();
        }
    }

    @Override
    protected JTableHeader createDefaultTableHeader() {
        return new JTableHeader(columnModel) {
            @Override
            public void updateUI() {
                // the same plain header in every look: the renderer paints it all
                setUI(new BasicTableHeaderUI());
            }
        };
    }

    void lookChanged() {
        renderer.updateUI();
        editor.updateLook();
        if (contextMenu != null) {
            SwingUtilities.updateComponentTreeUI(contextMenu);
        }
        setShowGrid(true);
        setIntercellSpacing(new Dimension(1, 1));
        setGridColor(Palette.grid());
        setBackground(Palette.background());
        Font f = Palette.font();
        setFont(f);
        FontMetrics fm = getFontMetrics(f);
        setRowHeight(Math.max(fm.getHeight() + px(12), UIManager.getInt("Table.rowHeight")));
        sizeColumns();
        JTableHeader h = getTableHeader();
        if (h != null) {
            h.setPreferredSize(new Dimension(getColumnModel().getTotalColumnWidth(), getRowHeight() + px(2)));
        }
    }

    /** {@code v} pixels at the grid's font size (13 is 1:1), so the grid scales with the font. */
    int px(int v) {
        Font f = getFont();
        float size = f == null ? 13f : f.getSize2D();
        return Math.round(v * size / 13f);
    }

    void sizeColumns() {
        Font f = getFont();
        if (f == null || getColumnModel().getColumnCount() != model.columns.size()) {
            return;
        }
        FontMetrics fm = getFontMetrics(f);
        int ch = fm.charWidth('n');
        for (int c = 0; c < model.columns.size(); c++) {
            TableColumn tc = getColumnModel().getColumn(c);
            Column col = model.columns.get(c);
            int w = col.chars() * ch + px(18);
            tc.setPreferredWidth(w);
            tc.setWidth(w);
            tc.setMinWidth(px(28));
        }
    }

    /** Wide enough to fill the window: the last column takes what's left. */
    @Override
    public boolean getScrollableTracksViewportWidth() {
        Component p = getParent();
        return p != null && getPreferredSize().width < p.getWidth();
    }

    @Override
    public void doLayout() {
        int mode = getScrollableTracksViewportWidth() ? AUTO_RESIZE_LAST_COLUMN : AUTO_RESIZE_OFF;
        if (mode != getAutoResizeMode()) {
            setAutoResizeMode(mode);
        }
        super.doLayout();
    }

    /** Painted as focused or not whatever has the focus (screenshots of a window in the background). */
    Boolean paintFocused;

    boolean focusedHere() {
        if (paintFocused != null) {
            return paintFocused;
        }
        Component f = KeyboardFocusManager.getCurrentKeyboardFocusManager().getPermanentFocusOwner();
        return f != null && (f == this || SwingUtilities.isDescendingFrom(f, this));
    }

    // ---- selection

    /** The selected cells, or null. */
    Range selection() {
        ListSelectionModel rs = getSelectionModel();
        ListSelectionModel cs = getColumnModel().getSelectionModel();
        if (rs.isSelectionEmpty() || cs.isSelectionEmpty()) {
            return null;
        }
        return new Range(rs.getMinSelectionIndex(), cs.getMinSelectionIndex(), rs.getMaxSelectionIndex(), cs.getMaxSelectionIndex());
    }

    /** The cell a range was started from: typing edits it, and it's drawn unshaded. */
    int activeRow() {
        int r = getSelectionModel().getAnchorSelectionIndex();
        return r >= 0 && r < getRowCount() && getSelectionModel().isSelectedIndex(r) ? r : getSelectionModel().getMinSelectionIndex();
    }

    int activeColumn() {
        ListSelectionModel cs = getColumnModel().getSelectionModel();
        int c = cs.getAnchorSelectionIndex();
        return c >= 0 && c < getColumnCount() && cs.isSelectedIndex(c) ? c : cs.getMinSelectionIndex();
    }

    void select(Range r) {
        if (r == null || getRowCount() == 0 || getColumnCount() == 0) {
            return;
        }
        int r0 = clamp(r.r0(), getRowCount());
        int r1 = clamp(r.r1(), getRowCount());
        int c0 = clamp(r.c0(), getColumnCount());
        int c1 = clamp(r.c1(), getColumnCount());
        getSelectionModel().setSelectionInterval(r0, r1);
        getColumnModel().getSelectionModel().setSelectionInterval(c0, c1);
        getSelectionModel().setAnchorSelectionIndex(r0);
        getColumnModel().getSelectionModel().setAnchorSelectionIndex(c0);
        Rectangle a = getCellRect(r0, c0, true);
        scrollRectToVisible(a);
    }

    private static int clamp(int v, int n) {
        return Math.max(0, Math.min(v, n - 1));
    }

    /** A selection to act on: the selection, or the active cell. */
    Range target() {
        Range r = selection();
        if (r == null && getRowCount() > 0 && getColumnCount() > 0) {
            r = Range.cell(0, 0);
        }
        return r;
    }

    // ---- editing

    /**
     * Starts editing a cell: with {@code text} replacing its value (typing), or keeping it (null:
     * F2, a double click); {@code list} opens a choice's list or a file's chooser.
     */
    boolean startEdit(int r, int c, String text, boolean list) {
        if (isEditing() && !getCellEditor().stopCellEditing()) {
            return false;
        }
        if (r < 0 || c < 0 || r >= getRowCount() || c >= getColumnCount()) {
            return false;
        }
        Column col = model.columns.get(c);
        if (col.readOnly || col.type == Column.Type.CHECKBOX) {
            return false;
        }
        if (col.type == Column.Type.FILE && list) {
            browse(r, c);
            return true;
        }
        editor.begin(text, list);
        scrollRectToVisible(getCellRect(r, c, true));
        if (!editCellAt(r, c)) {
            return false;
        }
        editor.focus();
        repaint();
        return true;
    }

    /** Keeps what's typed and moves: down with Enter, right with Tab (to the next row at the end). */
    void commitAndMove(int dr, int dc, boolean tab) {
        int r = getEditingRow();
        int c = getEditingColumn();
        if (!isEditing() || !getCellEditor().stopCellEditing()) {
            return;
        }
        requestFocusInWindow();
        moveFrom(r, c, dr, dc, tab);
    }

    void moveFrom(int r, int c, int dr, int dc, boolean tab) {
        if (tab) {
            if (tabStart < 0) {
                tabStart = c;
            }
            c += dc;
            if (c >= getColumnCount()) {
                c = 0;
                r++;
            } else if (c < 0) {
                c = getColumnCount() - 1;
                r--;
            }
        } else {
            if (dr != 0 && dc == 0 && tabStart >= 0) {
                c = tabStart;
            }
            tabStart = -1;
            r += dr;
            c += dc;
        }
        r = clamp(r, getRowCount());
        c = clamp(c, getColumnCount());
        moving = true;
        try {
            changeSelection(r, c, false, false);
        } finally {
            moving = false;
        }
    }

    private boolean moving;

    @Override
    public void changeSelection(int row, int col, boolean toggle, boolean extend) {
        if (!moving) {
            tabStart = -1; // a click or an arrow ends a run of Tabs
        }
        super.changeSelection(row, col, toggle, extend);
    }

    /** A file chosen for a cell (F4, Alt+↓, or the … in the editor). */
    void browse(int r, int c) {
        Object v = model.getValueAt(r, c);
        Path start = v instanceof Path p ? p : null;
        Path chosen;
        if (chooser != null) {
            chosen = chooser.apply(start);
        } else {
            JFileChooser fc = new JFileChooser(start != null && start.getParent() != null ? start.getParent().toFile() : null);
            fc.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
            if (start != null) {
                fc.setSelectedFile(start.toFile());
            }
            chosen = fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION ? fc.getSelectedFile().toPath() : null;
        }
        if (chosen != null) {
            Range after = model.setCell(r, c, chosen, "Choose File", Range.cell(r, c));
            if (after != null) {
                select(after);
            }
        }
        requestFocusInWindow();
    }

    // ---- painting

    @Override
    protected void paintChildren(Graphics g) {
        super.paintChildren(g);
        Range r = selection();
        if (r == null) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        Palette.hints(g2);
        Rectangle a = getCellRect(r.r0(), r.c0(), true);
        Rectangle b = getCellRect(r.r1(), r.c1(), true);
        Rectangle u = a.union(b);
        float stroke = Math.max(2f, px(2));
        g2.setColor(Palette.outline(focusedHere()));
        g2.setStroke(new BasicStroke(stroke));
        g2.draw(new Rectangle2D.Float(u.x + stroke / 2f - 0.5f, u.y + stroke / 2f - 0.5f, u.width - stroke, u.height - stroke));
        g2.dispose();
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        int r = rowAtPoint(e.getPoint());
        int c = columnAtPoint(e.getPoint());
        if (r < 0 || c < 0) {
            return null;
        }
        if (model.isNewRow(r)) {
            return "Type here to add a row";
        }
        String why = model.problem(r, c);
        String text = model.text(r, c);
        Column col = model.columns.get(c);
        if (why != null) {
            return why;
        }
        if (col.type == Column.Type.CHECKBOX) {
            return null;
        }
        FontMetrics fm = getFontMetrics(getFont());
        int space = getColumnModel().getColumn(c).getWidth() - px(16);
        if (text.indexOf('\n') >= 0 || fm.stringWidth(text) > space) {
            return text;
        }
        return null;
    }

    @Override
    public Point getToolTipLocation(MouseEvent e) {
        int r = rowAtPoint(e.getPoint());
        int c = columnAtPoint(e.getPoint());
        if (r < 0 || c < 0) {
            return null;
        }
        Rectangle cell = getCellRect(r, c, true);
        return new Point(cell.x, cell.y + cell.height + px(2));
    }

    boolean rowHasProblem(int r) {
        for (int c = 0; c < model.columns.size(); c++) {
            if (model.problem(r, c) != null) {
                return true;
            }
        }
        return false;
    }

    // ---- the mouse

    private void mouse() {
        MouseAdapter m = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                popupMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                popupMenu(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.isShiftDown() || (e.getModifiersEx() & menuMask()) != 0) {
                    return;
                }
                int r = rowAtPoint(e.getPoint());
                int c = columnAtPoint(e.getPoint());
                if (r < 0 || c < 0) {
                    return;
                }
                Column col = model.columns.get(c);
                Rectangle cell = getCellRect(r, c, false);
                if (col.type == Column.Type.CHECKBOX && !col.readOnly && !model.isNewRow(r)) {
                    Range after = model.toggle(Range.cell(r, c));
                    if (after != null) {
                        select(after);
                    }
                } else if (e.getClickCount() == 2) {
                    startEdit(r, c, null, false);
                } else if (col.type == Column.Type.CHOICE && e.getClickCount() == 1 && CellRenderer.onChevron(GridTable.this, cell, e.getX())
                        && !model.isNewRow(r)) {
                    startEdit(r, c, null, true);
                }
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                int r = rowAtPoint(e.getPoint());
                int c = columnAtPoint(e.getPoint());
                if (r != hoverRow || c != hoverColumn) {
                    int oldR = hoverRow;
                    int oldC = hoverColumn;
                    hoverRow = r;
                    hoverColumn = c;
                    if (oldR >= 0 && oldC >= 0) {
                        repaint(getCellRect(oldR, oldC, true));
                    }
                    if (r >= 0 && c >= 0) {
                        repaint(getCellRect(r, c, true));
                    }
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (hoverRow >= 0 && hoverColumn >= 0) {
                    repaint(getCellRect(hoverRow, hoverColumn, true));
                }
                hoverRow = -1;
                hoverColumn = -1;
            }
        };
        addMouseListener(m);
        addMouseMotionListener(m);
        JTableHeader header = getTableHeader();
        MouseAdapter h = new MouseAdapter() {
            private int from = -1;

            @Override
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || header.getResizingColumn() != null
                        || header.getCursor().getType() == java.awt.Cursor.E_RESIZE_CURSOR) {
                    from = -1;
                    return;
                }
                int c = columnAtPoint(e.getPoint());
                if (c < 0 || (isEditing() && !getCellEditor().stopCellEditing())) {
                    return;
                }
                requestFocusInWindow();
                from = e.isShiftDown() && activeColumn() >= 0 ? activeColumn() : c;
                selectColumns(from, c);
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (from >= 0 && header.getResizingColumn() == null) {
                    int c = columnAtPoint(e.getPoint());
                    if (c >= 0) {
                        selectColumns(from, c);
                    }
                }
            }
        };
        header.addMouseListener(h);
        header.addMouseMotionListener(h);
    }

    private void selectColumns(int from, int to) {
        int rows = Math.max(1, model.dataRows());
        getSelectionModel().setSelectionInterval(0, rows - 1);
        getSelectionModel().setAnchorSelectionIndex(0);
        getColumnModel().getSelectionModel().setSelectionInterval(from, to);
    }

    private void popupMenu(MouseEvent e) {
        if (!e.isPopupTrigger() || contextMenu == null) {
            return;
        }
        int r = rowAtPoint(e.getPoint());
        int c = columnAtPoint(e.getPoint());
        Range sel = selection();
        if (r >= 0 && c >= 0 && (sel == null || !sel.contains(r, c))) {
            changeSelection(r, c, false, false);
        }
        if (isEditing()) {
            getCellEditor().stopCellEditing();
        }
        requestFocusInWindow();
        contextMenu.show(this, e.getX(), e.getY());
    }

    // ---- typing starts editing

    private void typing() {
        addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if (isEditing() || e.isConsumed()) {
                    return;
                }
                char ch = e.getKeyChar();
                if (ch == KeyEvent.CHAR_UNDEFINED || Character.isISOControl(ch)) {
                    return;
                }
                int mods = e.getModifiersEx();
                boolean altGraph = (mods & InputEvent.CTRL_DOWN_MASK) != 0 && (mods & InputEvent.ALT_DOWN_MASK) != 0;
                if ((mods & InputEvent.META_DOWN_MASK) != 0 || ((mods & InputEvent.CTRL_DOWN_MASK) != 0 && !altGraph)) {
                    return;
                }
                if (typed(ch)) {
                    e.consume();
                }
            }
        });
    }

    /** A character typed on the grid: starts editing the active cell with it, or ticks a checkbox. */
    boolean typed(char ch) {
        int r = activeRow();
        int c = activeColumn();
        if (r < 0 || c < 0) {
            return false;
        }
        Column col = model.columns.get(c);
        if (col.type == Column.Type.CHECKBOX) {
            if (ch == ' ' || col.readOnly || model.isNewRow(r)) {
                return ch == ' ';
            }
            Object v = Values.parse(col, String.valueOf(ch), model.locale);
            if (v instanceof Boolean) {
                Range after = model.setCell(r, c, v, "Typing", Range.cell(r, c));
                if (after != null) {
                    select(after);
                }
            }
            return true;
        }
        return startEdit(r, c, String.valueOf(ch), false);
    }

    /** Ctrl+; puts today's date in the date cells selected. */
    void today() {
        Range sel = target();
        if (sel == null) {
            return;
        }
        StringBuilder any = new StringBuilder();
        for (int c = sel.c0(); c <= sel.c1(); c++) {
            if (model.columns.get(c).type == Column.Type.DATE) {
                any.append(c);
            }
        }
        if (any.length() == 0) {
            return;
        }
        GridModel.Tx tx = model.begin();
        for (int r = sel.r0(); r <= Math.min(sel.r1(), model.dataRows() - 1); r++) {
            for (int c = sel.c0(); c <= sel.c1(); c++) {
                Column col = model.columns.get(c);
                if (col.type == Column.Type.DATE && !col.readOnly) {
                    tx.set(r, c, LocalDate.now());
                }
            }
        }
        model.commit(tx, "Today", sel, sel);
    }

    /** The menu shortcut key (⌘ on macOS, Ctrl elsewhere), also without a display. */
    static int menuMask() {
        if (GraphicsEnvironment.isHeadless()) {
            return System.getProperty("os.name", "").toLowerCase().contains("mac") ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
        }
        return Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
    }

    // ---- the column titles

    /** Paints a column's title: muted, the key's heavier, a * on required ones, aligned as its cells. */
    private final class HeaderRenderer extends JComponent implements TableCellRenderer {
        private Column column;
        private boolean selected;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int col) {
            column = model.columns.get(col);
            Range sel = selection();
            selected = sel != null && col >= sel.c0() && col <= sel.c1();
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Palette.hints(g2);
            int w = getWidth();
            int h = getHeight();
            g2.setColor(selected ? Palette.headerSelected() : Palette.header());
            g2.fillRect(0, 0, w, h);
            Font base = Palette.small(GridTable.this.getFont());
            Font font = column.key ? Palette.strong(base) : base;
            g2.setFont(font);
            FontMetrics fm = g2.getFontMetrics();
            int pad = px(8);
            String mark = column.required || column.key ? " *" : "";
            int markWidth = fm.stringWidth(mark);
            String title = CellRenderer.fit(fm, column.title, w - pad * 2 - markWidth);
            int tw = fm.stringWidth(title) + markWidth;
            int x = switch (column.type) {
                case NUMBER -> w - pad - tw;
                case CHECKBOX -> (w - tw) / 2;
                default -> pad;
            };
            int baseline = (h - fm.getHeight()) / 2 + fm.getAscent();
            Color text = selected && focusedHere() ? Palette.foreground() : column.key ? Palette.foreground() : Palette.muted();
            g2.setColor(text);
            g2.drawString(title, x, baseline);
            if (!mark.isEmpty()) {
                g2.setColor(Palette.faint());
                g2.drawString(mark, x + fm.stringWidth(title), baseline);
            }
            g2.setColor(Palette.grid());
            g2.fillRect(w - 1, 0, 1, h);
            g2.fillRect(0, h - 1, w, 1);
            g2.dispose();
        }
    }
}
