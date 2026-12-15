package logsift.forms;

import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.ActionMap;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;

/**
 * A {@link LogsiftGrid}'s commands as Swing actions, with names and shortcuts (Ctrl, or ⌘ on
 * macOS), for a program's menus and toolbars. The shortcuts work in the grid without them; its
 * right-click menu has the same actions. Undo and Redo are enabled only when there is something
 * to undo or redo.
 */
public final class GridActions {
    private final LogsiftGrid grid;
    private final Action undo;
    private final Action redo;
    private final Action cut;
    private final Action copy;
    private final Action paste;
    private final Action fillDown;
    private final Action fillRight;
    private final Action clear;
    private final Action insertRowAbove;
    private final Action insertRowBelow;
    private final Action deleteRows;

    GridActions(LogsiftGrid grid) {
        this.grid = grid;
        int menu = GridTable.menuMask();
        undo = action("undo", "Undo", "Undo the last change", KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu), grid::undo, false);
        redo = action("redo", "Redo", "Redo what was undone", KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu | InputEvent.SHIFT_DOWN_MASK), grid::redo, true);
        cut = action("cut", "Cut", "Copy the selected cells and clear them", KeyStroke.getKeyStroke(KeyEvent.VK_X, menu), this::doCut, true);
        copy = action("copy", "Copy", "Copy the selected cells, to paste here or in a spreadsheet", KeyStroke.getKeyStroke(KeyEvent.VK_C, menu), this::doCopy, true);
        paste = action("paste", "Paste", "Paste cells copied here or in a spreadsheet", KeyStroke.getKeyStroke(KeyEvent.VK_V, menu), this::doPaste, true);
        fillDown = action("fillDown", "Fill Down", "Copy the top row of the selection into the rows below it",
                KeyStroke.getKeyStroke(KeyEvent.VK_D, menu), () -> act(grid.model::fillDown), true);
        fillRight = action("fillRight", "Fill Right", "Copy the left column of the selection into the columns right of it",
                KeyStroke.getKeyStroke(KeyEvent.VK_R, menu), () -> act(grid.model::fillRight), true);
        clear = action("clear", "Clear", "Empty the selected cells", KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0),
                () -> act(grid.model::clear), true);
        insertRowAbove = action("insertRowAbove", "Insert Row Above", "Insert empty rows above the selection",
                KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, menu | InputEvent.SHIFT_DOWN_MASK), () -> insertRows(true), true);
        insertRowBelow = action("insertRowBelow", "Insert Row Below", "Insert empty rows below the selection", null,
                () -> insertRows(false), true);
        deleteRows = action("deleteRows", "Delete Rows", "Delete the selected rows", KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, menu),
                this::doDeleteRows, true);
    }

    /** Undoes the last change: an edit, paste, fill, clear, or rows added or deleted. Ctrl+Z (⌘Z). */
    public Action undo() {
        return undo;
    }

    /** Redoes what Undo undid. Shift+Ctrl+Z (⇧⌘Z), or Ctrl+Y. */
    public Action redo() {
        return redo;
    }

    /** Copies the selected cells and clears them. Ctrl+X (⌘X). */
    public Action cut() {
        return cut;
    }

    /** Copies the selected cells as tab-separated text, as spreadsheets do. Ctrl+C (⌘C). */
    public Action copy() {
        return copy;
    }

    /** Pastes cells copied here or in a spreadsheet at the selection, adding rows as needed. Ctrl+V (⌘V). */
    public Action paste() {
        return paste;
    }

    /** Copies the selection's top row into the rows below it (one row: the row above into it). Ctrl+D (⌘D). */
    public Action fillDown() {
        return fillDown;
    }

    /** Copies the selection's left column into the columns right of it (one column: the one left of it). Ctrl+R (⌘R). */
    public Action fillRight() {
        return fillRight;
    }

    /** Empties the selected cells. Delete or Backspace. */
    public Action clear() {
        return clear;
    }

    /** Inserts as many empty rows above the selection as it has. Shift+Ctrl+= (⇧⌘=, Ctrl++ on most keyboards). */
    public Action insertRowAbove() {
        return insertRowAbove;
    }

    /** Inserts as many empty rows below the selection as it has. */
    public Action insertRowBelow() {
        return insertRowBelow;
    }

    /** Deletes the selected rows. Ctrl+- (⌘-). */
    public Action deleteRows() {
        return deleteRows;
    }

    /** All of them, in menu order. */
    List<Action> all() {
        return List.of(undo, redo, cut, copy, paste, fillDown, fillRight, clear, insertRowAbove, insertRowBelow, deleteRows);
    }

    private Action action(String id, String name, String tip, KeyStroke key, Runnable run, boolean commitFirst) {
        Action a = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                GridTable t = grid.table;
                if (t.isEditing()) {
                    if (commitFirst) {
                        if (!t.getCellEditor().stopCellEditing()) {
                            return;
                        }
                    } else {
                        t.getCellEditor().cancelCellEditing(); // Undo while typing: the typing goes
                        t.requestFocusInWindow();
                        return;
                    }
                }
                run.run();
            }
        };
        a.putValue(Action.SHORT_DESCRIPTION, tip);
        a.putValue(Action.ACTION_COMMAND_KEY, id);
        if (key != null) {
            a.putValue(Action.ACCELERATOR_KEY, key);
        }
        return a;
    }

    /** Puts the actions, their shortcuts and a few more keys on the table, and its right-click menu. */
    void install(GridTable t) {
        InputMap im = t.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        ActionMap am = t.getActionMap();
        for (Action a : all()) {
            String id = (String) a.getValue(Action.ACTION_COMMAND_KEY);
            am.put(id, a);
            KeyStroke k = (KeyStroke) a.getValue(Action.ACCELERATOR_KEY);
            if (k != null) {
                im.put(k, id);
            }
        }
        int menu = GridTable.menuMask();
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_Y, menu), "redo");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "clear");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ADD, menu), "insertRowAbove");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_PLUS, menu), "insertRowAbove");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SUBTRACT, menu), "deleteRows");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, InputEvent.CTRL_DOWN_MASK), "copy");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, InputEvent.SHIFT_DOWN_MASK), "paste");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, InputEvent.SHIFT_DOWN_MASK), "cut");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "toggle");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "startEditing");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK), "openList");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F4, 0), "openList");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SEMICOLON, menu), "today");
        // Enter and Shift+Enter on one cell go down and up and stop at the ends (the table's own wrap
        // to the next column); in a range they move within it, as the table does
        for (String[] e : new String[][] {{"selectNextRowCell", "1"}, {"selectPreviousRowCell", "-1"}}) {
            Action own = am.get(e[0]);
            int dr = Integer.parseInt(e[1]);
            am.put(e[0], simple(e[0], () -> {
                Range sel = t.selection();
                if (sel == null || sel.single() || own == null) {
                    int r = t.activeRow();
                    int c = t.activeColumn();
                    if (r >= 0 && c >= 0) {
                        t.moveFrom(r, c, dr, 0, false);
                    }
                } else {
                    own.actionPerformed(new ActionEvent(t, ActionEvent.ACTION_PERFORMED, e[0]));
                }
            }));
        }
        am.put("toggle", simple("toggle", () -> act(grid.model::toggle)));
        am.put("startEditing", simple("startEditing", () -> t.startEdit(t.activeRow(), t.activeColumn(), null, false)));
        am.put("openList", simple("openList", () -> t.startEdit(t.activeRow(), t.activeColumn(), null, true)));
        am.put("today", simple("today", t::today));

        JPopupMenu menuPopup = new JPopupMenu();
        List<List<Action>> groups = List.of(List.of(cut, copy, paste), List.of(fillDown, fillRight, clear),
                List.of(insertRowAbove, insertRowBelow, deleteRows), List.of(undo, redo));
        for (List<Action> g : groups) {
            if (menuPopup.getComponentCount() > 0) {
                menuPopup.addSeparator();
            }
            for (Action a : g) {
                menuPopup.add(a);
            }
        }
        t.contextMenu = menuPopup;
        update();
    }

    private static Action simple(String id, Runnable r) {
        return new AbstractAction(id) {
            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        };
    }

    /** Undo and Redo enabled when there is something, with what in their names. */
    void update() {
        GridModel m = grid.model;
        undo.setEnabled(m.canUndo());
        redo.setEnabled(m.canRedo());
        undo.putValue(Action.NAME, m.canUndo() ? "Undo " + m.undoName() : "Undo");
        redo.putValue(Action.NAME, m.canRedo() ? "Redo " + m.redoName() : "Redo");
    }

    // ---- what they do

    private void act(java.util.function.Function<Range, Range> op) {
        Range sel = grid.table.target();
        if (sel != null) {
            Range after = op.apply(sel);
            if (after != null) {
                grid.table.select(after);
            }
        }
    }

    private void doCopy() {
        String text = grid.selectionText();
        if (text != null) {
            grid.clipboard().setContents(new StringSelection(text), null);
        }
    }

    private void doCut() {
        doCopy();
        act(grid.model::clear);
    }

    private void doPaste() {
        String text;
        try {
            var cb = grid.clipboard();
            if (!cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                return;
            }
            text = (String) cb.getData(DataFlavor.stringFlavor);
        } catch (Exception e) {
            return; // nothing to paste, or another program has the clipboard just now
        }
        grid.paste(text);
    }

    private void insertRows(boolean above) {
        GridTable t = grid.table;
        Range sel = t.target();
        if (sel == null) {
            return;
        }
        int at = above ? sel.r0() : Math.min(sel.r1(), grid.model.dataRows() - 1) + 1;
        int count = Math.max(1, Math.min(sel.r1(), Math.max(sel.r0(), grid.model.dataRows() - 1)) - sel.r0() + 1);
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(grid.model.newRow());
        }
        Range after = grid.model.insertRows(at, rows, sel);
        if (after != null) {
            t.select(after);
        }
    }

    private void doDeleteRows() {
        Range sel = grid.table.target();
        if (sel != null) {
            Range after = grid.model.deleteRows(sel.r0(), sel.r1(), sel);
            if (after != null) {
                grid.table.select(after);
            }
        }
    }
}
