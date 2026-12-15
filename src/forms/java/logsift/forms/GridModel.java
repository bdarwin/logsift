package logsift.forms;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.swing.table.AbstractTableModel;

/**
 * The grid's rows, and every change to them as a step that can be undone: edits, pastes, fills,
 * rows added and deleted. With {@code canAddRows} the table has one more row than the data, the
 * new row at the bottom; a value put there adds a row.
 */
final class GridModel extends AbstractTableModel {
    static final int UNDO_LIMIT = 500;

    sealed interface Change permits CellChange, RowsChange {}

    /** A cell's value from {@code before} to {@code after}. */
    record CellChange(int row, int col, Object before, Object after) implements Change {}

    /** Rows inserted at {@code at} (or, with {@code insert} false, deleted from there). */
    record RowsChange(int at, List<Object[]> rows, boolean insert) implements Change {}

    /** One step to undo: its changes and the selection before and after. */
    record Step(String name, List<Change> changes, Range before, Range after) {}

    final List<Column> columns;
    final int keyColumn;
    final boolean canAddRows;
    final Locale locale;
    private final List<Object[]> rows = new ArrayList<>();
    private final ArrayDeque<Step> undo = new ArrayDeque<>();
    private final ArrayDeque<Step> redo = new ArrayDeque<>();
    private final List<GridListener> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> afterChange = new CopyOnWriteArrayList<>();
    /** Selects a range after undo and redo (the table sets it). */
    Consumer<Range> select = r -> {};
    private Map<Long, String> problemAt;
    private List<Problem> problems;

    GridModel(List<Column> columns, boolean canAddRows, Locale locale) {
        this.columns = List.copyOf(columns);
        this.canAddRows = canAddRows;
        this.locale = locale;
        int key = -1;
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).key) {
                key = i;
            }
        }
        this.keyColumn = key;
    }

    // ---- the table

    @Override
    public int getRowCount() {
        return rows.size() + (canAddRows ? 1 : 0);
    }

    @Override
    public int getColumnCount() {
        return columns.size();
    }

    @Override
    public String getColumnName(int c) {
        return columns.get(c).title;
    }

    @Override
    public Object getValueAt(int r, int c) {
        return r < rows.size() ? rows.get(r)[c] : null;
    }

    /** Text editors edit these; checkboxes are ticked in place. */
    @Override
    public boolean isCellEditable(int r, int c) {
        Column col = columns.get(c);
        return !col.readOnly && col.type != Column.Type.CHECKBOX && r <= rows.size();
    }

    /** What an editor gives back: text to read as the column's type. */
    @Override
    public void setValueAt(Object value, int r, int c) {
        setCell(r, c, value, "Typing", Range.cell(r, c));
    }

    int dataRows() {
        return rows.size();
    }

    boolean isNewRow(int r) {
        return canAddRows && r == rows.size();
    }

    int column(String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name.equals(name)) {
                return i;
            }
        }
        throw new IllegalArgumentException("No column " + name);
    }

    String text(int r, int c) {
        return Values.format(columns.get(c), getValueAt(r, c));
    }

    // ---- rows from and to maps

    Object[] newRow() {
        Object[] row = new Object[columns.size()];
        for (int c = 0; c < row.length; c++) {
            Column col = columns.get(c);
            row[c] = col.defaultValue != null ? col.defaultValue : Values.empty(col);
        }
        return row;
    }

    Object[] rowFrom(Map<String, ?> values) {
        Object[] row = newRow();
        for (int c = 0; c < row.length; c++) {
            Column col = columns.get(c);
            if (values.containsKey(col.name)) {
                row[c] = Values.coerce(col, values.get(col.name), locale);
            }
        }
        return row;
    }

    /** A row as the program sees it: values by column name; text that couldn't be read stays text. */
    Map<String, Object> rowMap(int r) {
        Map<String, Object> m = new LinkedHashMap<>();
        Object[] row = rows.get(r);
        for (int c = 0; c < row.length; c++) {
            Object v = row[c];
            m.put(columns.get(c).name, v instanceof Values.Invalid i ? i.text() : v);
        }
        return m;
    }

    /** Replaces every row; nothing to undo after it. */
    void setRows(List<? extends Map<String, ?>> list) {
        rows.clear();
        for (Map<String, ?> m : list) {
            rows.add(rowFrom(m));
        }
        undo.clear();
        redo.clear();
        problems = null;
        fireTableDataChanged();
        fire(List.of(new GridChange(GridChange.Kind.RESET, 0, Math.max(0, rows.size() - 1), names(0, columns.size() - 1))));
    }

    // ---- listeners

    void addListener(GridListener l) {
        listeners.add(l);
    }

    void removeListener(GridListener l) {
        listeners.remove(l);
    }

    /** Called after every change (the grid repaints, its status line counts again). */
    void afterChange(Runnable r) {
        afterChange.add(r);
    }

    private void fire(List<GridChange> events) {
        for (Runnable r : afterChange) {
            r.run();
        }
        for (GridChange e : events) {
            for (GridListener l : listeners) {
                l.gridChanged(e);
            }
        }
    }

    private List<String> names(int c0, int c1) {
        List<String> out = new ArrayList<>();
        for (int c = c0; c <= c1; c++) {
            out.add(columns.get(c).name);
        }
        return out;
    }

    // ---- changes

    /** Changes as they are made, then told and kept as one step. */
    final class Tx {
        final List<Change> changes = new ArrayList<>();
        final List<GridChange> events = new ArrayList<>();
        private int dirtyFirst = Integer.MAX_VALUE;
        private int dirtyLast = -1;
        private final BitSet dirtyColumns = new BitSet();

        void set(int r, int c, Object value) {
            Object before = rows.get(r)[c];
            if (!Objects.equals(before, value)) {
                apply(new CellChange(r, c, before, value), true);
            }
        }

        void insert(int at, List<Object[]> newRows) {
            if (!newRows.isEmpty()) {
                apply(new RowsChange(at, copies(newRows), true), true);
            }
        }

        void delete(int from, int to) {
            if (to >= from) {
                apply(new RowsChange(from, copies(rows.subList(from, to + 1)), false), true);
            }
        }

        void apply(Change ch, boolean forward) {
            if (forward) {
                changes.add(ch);
            }
            if (ch instanceof CellChange cc) {
                rows.get(cc.row())[cc.col()] = forward ? cc.after() : cc.before();
                dirtyFirst = Math.min(dirtyFirst, cc.row());
                dirtyLast = Math.max(dirtyLast, cc.row());
                dirtyColumns.set(cc.col());
            } else if (ch instanceof RowsChange rc) {
                flush();
                int n = rc.rows().size();
                int last = rc.at() + n - 1;
                if (rc.insert() == forward) {
                    rows.addAll(rc.at(), copies(rc.rows()));
                    fireTableRowsInserted(rc.at(), last);
                    events.add(new GridChange(GridChange.Kind.ROWS_INSERTED, rc.at(), last, names(0, columns.size() - 1)));
                } else {
                    rows.subList(rc.at(), rc.at() + n).clear();
                    fireTableRowsDeleted(rc.at(), last);
                    events.add(new GridChange(GridChange.Kind.ROWS_DELETED, rc.at(), last, names(0, columns.size() - 1)));
                }
            }
        }

        private void flush() {
            if (dirtyLast >= 0) {
                fireTableRowsUpdated(dirtyFirst, dirtyLast);
                List<String> cols = new ArrayList<>();
                dirtyColumns.stream().forEach(c -> cols.add(columns.get(c).name));
                events.add(new GridChange(GridChange.Kind.CELLS, dirtyFirst, dirtyLast, cols));
                dirtyFirst = Integer.MAX_VALUE;
                dirtyLast = -1;
                dirtyColumns.clear();
            }
        }

        /** True when something changed. */
        boolean changed() {
            flush();
            return !events.isEmpty();
        }

        /** Tells what changed (after the step is kept, so Undo is enabled when listeners look). */
        void tell() {
            flush();
            if (!events.isEmpty()) {
                problems = null;
                fire(events);
            }
        }
    }

    private static List<Object[]> copies(List<Object[]> list) {
        List<Object[]> out = new ArrayList<>(list.size());
        for (Object[] r : list) {
            out.add(r.clone());
        }
        return out;
    }

    Tx begin() {
        return new Tx();
    }

    /** Keeps the changes of {@code tx} as one step; returns {@code after}, or null when nothing changed. */
    Range commit(Tx tx, String name, Range before, Range after) {
        if (!tx.changed()) {
            return null;
        }
        undo.push(new Step(name, List.copyOf(tx.changes), before, after));
        while (undo.size() > UNDO_LIMIT) {
            undo.removeLast();
        }
        redo.clear();
        tx.tell();
        return after;
    }

    boolean canUndo() {
        return !undo.isEmpty();
    }

    boolean canRedo() {
        return !redo.isEmpty();
    }

    String undoName() {
        return undo.isEmpty() ? null : undo.peek().name();
    }

    String redoName() {
        return redo.isEmpty() ? null : redo.peek().name();
    }

    boolean undo() {
        if (undo.isEmpty()) {
            return false;
        }
        Step s = undo.pop();
        Tx tx = new Tx();
        List<Change> back = new ArrayList<>(s.changes());
        Collections.reverse(back);
        for (Change ch : back) {
            tx.apply(ch, false);
        }
        redo.push(s);
        tx.tell();
        if (s.before() != null) {
            select.accept(s.before());
        }
        return true;
    }

    boolean redo() {
        if (redo.isEmpty()) {
            return false;
        }
        Step s = redo.pop();
        Tx tx = new Tx();
        for (Change ch : s.changes()) {
            tx.apply(ch, true);
        }
        tx.changes.clear();
        undo.push(s);
        tx.tell();
        if (s.after() != null) {
            select.accept(s.after());
        }
        return true;
    }

    // ---- what a person does

    /** One cell set; a value put in the new row adds a row. */
    Range setCell(int r, int c, Object value, String name, Range before) {
        Column col = columns.get(c);
        Object v = Values.coerce(col, value, locale);
        Tx tx = begin();
        if (r >= rows.size()) {
            if (!canAddRows || v == null || Objects.equals(v, Values.empty(col))) {
                return null;
            }
            tx.insert(rows.size(), List.<Object[]>of(newRow()));
            r = rows.size() - 1;
        }
        tx.set(r, c, v);
        return commit(tx, name, before, Range.cell(r, c));
    }

    /**
     * Pastes rows of text at the selection: one value fills the whole selection; a block that
     * fits the selection a whole number of times fills it so; else the block goes at its top left
     * cell, adding rows as needed. Each value is read as its column's type; what can't be read is
     * kept as text and marked.
     */
    Range paste(Range sel, List<List<String>> block) {
        int h = block.size();
        int w = block.stream().mapToInt(List::size).max().orElse(0);
        if (h == 0 || w == 0) {
            return null;
        }
        int height;
        int width;
        if (h == 1 && w == 1) {
            height = sel.height();
            width = sel.width();
        } else if (sel.height() % h == 0 && sel.width() % w == 0) {
            height = sel.height();
            width = sel.width();
        } else {
            height = h;
            width = w;
        }
        int lastCol = Math.min(sel.c0() + width - 1, columns.size() - 1);
        int lastRow = sel.r0() + height - 1;
        Tx tx = begin();
        if (lastRow >= rows.size()) {
            if (canAddRows) {
                List<Object[]> more = new ArrayList<>();
                for (int i = rows.size(); i <= lastRow; i++) {
                    more.add(newRow());
                }
                tx.insert(rows.size(), more);
            } else {
                lastRow = rows.size() - 1;
            }
        }
        for (int r = sel.r0(); r <= lastRow; r++) {
            List<String> line = block.get((r - sel.r0()) % h);
            for (int c = sel.c0(); c <= lastCol; c++) {
                Column col = columns.get(c);
                if (col.readOnly) {
                    continue;
                }
                int i = (c - sel.c0()) % w;
                String s = i < line.size() ? line.get(i) : "";
                tx.set(r, c, Values.parse(col, s, locale));
            }
        }
        if (lastRow < sel.r0()) {
            return null;
        }
        return commit(tx, "Paste", sel, new Range(sel.r0(), sel.c0(), lastRow, lastCol));
    }

    /** The top row's values into the rows below it; one row selected: the row above's values into it. */
    Range fillDown(Range sel) {
        int last = Math.min(sel.r1(), rows.size() - 1);
        int source = sel.height() == 1 ? sel.r0() - 1 : sel.r0();
        if (source < 0 || last < sel.r0() || source >= rows.size()) {
            return null;
        }
        Tx tx = begin();
        for (int c = sel.c0(); c <= sel.c1(); c++) {
            if (columns.get(c).readOnly) {
                continue;
            }
            Object v = rows.get(source)[c];
            for (int r = Math.max(sel.r0(), source + 1); r <= last; r++) {
                tx.set(r, c, v);
            }
        }
        return commit(tx, "Fill Down", sel, sel);
    }

    /** The left column's values into the columns right of it; one column selected: the column left of it. */
    Range fillRight(Range sel) {
        int last = Math.min(sel.r1(), rows.size() - 1);
        int source = sel.width() == 1 ? sel.c0() - 1 : sel.c0();
        if (source < 0 || last < sel.r0()) {
            return null;
        }
        Column from = columns.get(source);
        Tx tx = begin();
        for (int r = sel.r0(); r <= last; r++) {
            Object v = rows.get(r)[source];
            String text = Values.copyText(from, v);
            for (int c = Math.max(sel.c0(), source + 1); c <= sel.c1(); c++) {
                Column col = columns.get(c);
                if (!col.readOnly) {
                    // another column may have another type: its value as text, read as this column's
                    tx.set(r, c, col.type == from.type && !(v instanceof Values.Invalid) ? v : Values.parse(col, text, locale));
                }
            }
        }
        return commit(tx, "Fill Right", sel, sel);
    }

    Range clear(Range sel) {
        Tx tx = begin();
        for (int r = sel.r0(); r <= Math.min(sel.r1(), rows.size() - 1); r++) {
            for (int c = sel.c0(); c <= sel.c1(); c++) {
                Column col = columns.get(c);
                if (!col.readOnly) {
                    tx.set(r, c, Values.empty(col));
                }
            }
        }
        return commit(tx, "Clear", sel, sel);
    }

    /** Ticks every checkbox in the selection, or unticks them when all are ticked. */
    Range toggle(Range sel) {
        int last = Math.min(sel.r1(), rows.size() - 1);
        boolean allTicked = true;
        boolean any = false;
        for (int r = sel.r0(); r <= last; r++) {
            for (int c = sel.c0(); c <= sel.c1(); c++) {
                Column col = columns.get(c);
                if (col.type == Column.Type.CHECKBOX && !col.readOnly) {
                    any = true;
                    allTicked &= Boolean.TRUE.equals(rows.get(r)[c]);
                }
            }
        }
        if (!any) {
            return null;
        }
        Tx tx = begin();
        for (int r = sel.r0(); r <= last; r++) {
            for (int c = sel.c0(); c <= sel.c1(); c++) {
                Column col = columns.get(c);
                if (col.type == Column.Type.CHECKBOX && !col.readOnly) {
                    tx.set(r, c, !allTicked);
                }
            }
        }
        return commit(tx, allTicked ? "Untick" : "Tick", sel, sel);
    }

    Range insertRows(int at, List<Object[]> newRows, Range before) {
        at = Math.max(0, Math.min(at, rows.size()));
        Tx tx = begin();
        tx.insert(at, newRows);
        return commit(tx, newRows.size() == 1 ? "Insert Row" : "Insert Rows", before,
                new Range(at, before == null ? 0 : before.c0(), at + newRows.size() - 1, before == null ? 0 : before.c1()));
    }

    Range deleteRows(int from, int to, Range before) {
        to = Math.min(to, rows.size() - 1);
        if (from < 0 || to < from) {
            return null;
        }
        Tx tx = begin();
        tx.delete(from, to);
        int r = Math.min(from, Math.max(0, getRowCount() - 1));
        return commit(tx, to == from ? "Delete Row" : "Delete Rows", before,
                new Range(r, before == null ? 0 : before.c0(), r, before == null ? 0 : before.c1()));
    }

    /** The selection as text a spreadsheet pastes (the new row left out). */
    String copy(Range sel) {
        int last = Math.min(sel.r1(), rows.size() - 1);
        List<List<String>> out = new ArrayList<>();
        for (int r = sel.r0(); r <= last; r++) {
            List<String> line = new ArrayList<>();
            for (int c = sel.c0(); c <= sel.c1(); c++) {
                line.add(Values.copyText(columns.get(c), rows.get(r)[c]));
            }
            out.add(line);
        }
        return Tsv.write(out);
    }

    // ---- problems

    /** What's wrong with a cell, or null. */
    String problem(int r, int c) {
        validate();
        return problemAt.get(((long) r << 20) | c);
    }

    List<Problem> problems() {
        validate();
        return problems;
    }

    private void validate() {
        if (problems != null) {
            return;
        }
        Map<Long, String> at = new HashMap<>();
        List<Problem> list = new ArrayList<>();
        Map<Object, List<Integer>> keys = new HashMap<>();
        if (keyColumn >= 0) {
            for (int r = 0; r < rows.size(); r++) {
                Object k = Values.keyOf(rows.get(r)[keyColumn]);
                if (k != null) {
                    keys.computeIfAbsent(k, x -> new ArrayList<>(1)).add(r);
                }
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            Object[] row = rows.get(r);
            Object key = keyColumn >= 0 ? Values.keyOf(row[keyColumn]) : null;
            for (int c = 0; c < row.length; c++) {
                Column col = columns.get(c);
                String why = Values.check(col, row[c]);
                if (why == null && c == keyColumn && key != null) {
                    List<Integer> same = keys.get(key);
                    if (same.size() > 1) {
                        int other = same.get(0) == r ? same.get(1) : same.get(0);
                        why = Values.quote(Values.format(col, row[c]).strip()) + " is also in row " + (other + 1);
                    }
                }
                if (why != null) {
                    at.put(((long) r << 20) | c, why);
                    list.add(new Problem(r, col.name, key, why));
                }
            }
        }
        problemAt = at;
        problems = List.copyOf(list);
    }
}
