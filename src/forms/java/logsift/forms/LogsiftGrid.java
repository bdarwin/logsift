package logsift.forms;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.HeadlessException;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;

/**
 * A grid of records to fill in as in a spreadsheet: a row per record, a column per field, each
 * column with a type (text, number, choice, date, checkbox, file) and rules (required, a range,
 * one of a list, a key that is unique, rules of your own). Cells that break a rule are marked
 * with a red corner and underline, the reason in their tooltip, and {@link #problems()} lists
 * them.
 *
 * <p>People use it as a spreadsheet: typing in a cell starts editing it, Enter and Tab keep the
 * value and move, the arrows move, F2 edits the value as it is, Esc leaves it, Delete clears;
 * Shift with the arrows or a drag selects a range; Ctrl+C and Ctrl+V (⌘ on macOS) copy and paste
 * ranges as tab-separated text, to and from spreadsheets, a pasted block adding rows as needed;
 * Ctrl+D and Ctrl+R fill down and right; Ctrl+Z and Shift+Ctrl+Z (or Ctrl+Y) undo and redo all
 * of it, rows added and deleted too. The row at the bottom, marked +, adds a row when something
 * is typed or pasted in it. {@link #actions()} gives these commands for a program's menus.
 *
 * <pre>{@code
 * LogsiftGrid grid = LogsiftGrid.builder()
 *         .column("name").text().key()
 *         .column("protocol").choice("TCP", "UDP").defaultValue("TCP")
 *         .column("port").number(1, 65535).required()
 *         .column("enabled").checkbox()
 *         .build();
 * frame.add(grid);
 * ...
 * if (!grid.hasProblems()) save(grid.rows());
 * }</pre>
 *
 * <p>Use it on the Swing thread. It looks its best in Logsift's look ({@code LogsiftTheme}), light
 * or dark, and paints with the colors of any other look and feel, Swing's own Metal included;
 * a switch of look shows at once. It needs only the Logsift theme jar and FlatLaf beside it.
 */
public final class LogsiftGrid extends JPanel {
    final GridModel model;
    final GridTable table;
    final RowHeader rowHeader;
    final JScrollPane scroll;
    private final JPanel statusBar;
    private final JLabel rowsLabel = new JLabel();
    final JLabel problemsLabel = new JLabel();
    private final GridActions actions;
    /** Where Copy and Paste go: the system's clipboard unless set (tests use their own). */
    Clipboard clipboard;
    private int nextProblem;

    private LogsiftGrid(Builder b) {
        super(new BorderLayout());
        model = new GridModel(b.columns, b.canAddRows, b.locale);
        table = new GridTable(model);
        rowHeader = new RowHeader(table);
        scroll = new JScrollPane(table);
        scroll.setRowHeaderView(rowHeader);
        scroll.setCorner(ScrollPaneConstants.UPPER_LEFT_CORNER, new Corner());
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll, BorderLayout.CENTER);

        statusBar = new JPanel(new BorderLayout());
        statusBar.add(rowsLabel, BorderLayout.WEST);
        statusBar.add(problemsLabel, BorderLayout.EAST);
        problemsLabel.setHorizontalTextPosition(SwingConstants.RIGHT);
        problemsLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        problemsLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                showNextProblem();
            }
        });
        if (b.statusBar) {
            add(statusBar, BorderLayout.SOUTH);
        }

        actions = new GridActions(this);
        actions.install(table);
        if (!b.rows.isEmpty()) {
            model.setRows(b.rows);
        }
        model.afterChange(this::changed);
        table.getSelectionModel().addListSelectionListener(e -> selectionChanged());
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> selectionChanged());
        table.addFocusListener(new java.awt.event.FocusListener() {
            @Override
            public void focusGained(java.awt.event.FocusEvent e) {
                selectionChanged();
            }

            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                selectionChanged();
            }
        });
        if (table.getRowCount() > 0) {
            table.changeSelection(0, 0, false, false);
        }
        lookChanged();
        changed();
    }

    /** Starts describing a grid: its columns, then {@link Builder#build()}. */
    public static Builder builder() {
        return new Builder();
    }

    // ---- look

    @Override
    public void updateUI() {
        super.updateUI();
        if (table != null) {
            lookChanged();
        }
    }

    private void lookChanged() {
        table.lookChanged();
        setBackground(Palette.background());
        scroll.getViewport().setBackground(Palette.background());
        scroll.setBackground(Palette.background());
        statusBar.setBackground(Palette.background());
        statusBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Palette.grid()),
                BorderFactory.createEmptyBorder(table.px(5), table.px(10), table.px(5), table.px(10))));
        rowsLabel.setFont(Palette.small(table.getFont()));
        problemsLabel.setFont(Palette.small(table.getFont()));
        status();
    }

    private void changed() {
        rowHeader.revalidate();
        rowHeader.repaint();
        table.repaint();
        table.getTableHeader().repaint();
        if (actions != null) {
            actions.update();
        }
        status();
    }

    private void selectionChanged() {
        table.repaint();
        table.getTableHeader().repaint();
        rowHeader.repaint();
        status();
    }

    private void status() {
        int n = model.dataRows();
        StringBuilder s = new StringBuilder(n == 1 ? "1 row" : String.format(Locale.ROOT, "%,d rows", n));
        Range sel = table.selection();
        if (sel != null && !sel.single()) {
            int h = Math.min(sel.r1(), Math.max(0, n - 1)) - sel.r0() + 1;
            s.append("   ·   ").append(Math.max(1, h)).append(" × ").append(sel.width()).append(" selected");
        }
        rowsLabel.setText(s.toString());
        rowsLabel.setForeground(Palette.muted());
        int p = model.problems().size();
        if (p == 0) {
            problemsLabel.setText("No problems");
            problemsLabel.setIcon(null);
            problemsLabel.setForeground(Palette.faint());
            problemsLabel.setToolTipText(null);
        } else {
            problemsLabel.setText(p == 1 ? "1 problem" : p + " problems");
            problemsLabel.setIcon(new Glyphs.Dot(table.px(7), Palette.error()));
            problemsLabel.setIconTextGap(table.px(6));
            problemsLabel.setForeground(Palette.error());
            problemsLabel.setToolTipText("Go to the next problem");
        }
    }

    /** Selects the next cell with a problem (the status line's "2 problems" does it). */
    void showNextProblem() {
        List<Problem> list = model.problems();
        if (list.isEmpty()) {
            return;
        }
        Problem p = list.get(nextProblem % list.size());
        nextProblem++;
        table.requestFocusInWindow();
        table.select(Range.cell(p.row(), model.column(p.column())));
    }

    Clipboard clipboard() {
        if (clipboard == null) {
            try {
                clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            } catch (HeadlessException | SecurityException e) {
                clipboard = new Clipboard("logsift-forms");
            }
        }
        return clipboard;
    }

    // ---- columns and rows

    /** The columns' names, in order. */
    public List<String> columns() {
        return model.columns.stream().map(c -> c.name).toList();
    }

    /** How many rows there are (the new row at the bottom isn't one). */
    public int rowCount() {
        return model.dataRows();
    }

    /**
     * Every row, as values by column name in the columns' order: {@code String} for text and
     * choices, {@code Long} for whole numbers and {@code Double} for others, {@code LocalDate},
     * {@code Boolean} for checkboxes (never null), {@code java.nio.file.Path} for files, and null
     * for an empty cell. A value that couldn't be read as its column's type is the text as typed
     * (a {@code String}); {@link #problems()} lists it. The maps are copies.
     */
    public List<Map<String, Object>> rows() {
        List<Map<String, Object>> out = new ArrayList<>(model.dataRows());
        for (int r = 0; r < model.dataRows(); r++) {
            out.add(model.rowMap(r));
        }
        return out;
    }

    /** One row, as {@link #rows()} has it. */
    public Map<String, Object> row(int row) {
        checkRow(row);
        return model.rowMap(row);
    }

    /**
     * Replaces every row. Each map gives values by column name, typed as {@link #rows()} has
     * them ({@code Integer}, {@code java.io.File}, {@code java.util.Date} and enums do too) or as
     * text to read as the column's type; a column missing from a map gets its default value, and
     * names that aren't columns are left out. Nothing is left to undo after it.
     */
    public void setRows(List<? extends Map<String, ?>> rows) {
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        model.setRows(rows);
        if (table.getRowCount() > 0) {
            table.changeSelection(0, 0, false, false);
        }
    }

    /** Adds a row at the bottom, its values as {@link #setRows} takes them. A person can undo it. */
    public void addRow(Map<String, ?> values) {
        insertRow(model.dataRows(), values);
    }

    /** Inserts a row before {@code index} ({@link #rowCount()} adds it at the bottom). A person can undo it. */
    public void insertRow(int index, Map<String, ?> values) {
        if (index < 0 || index > model.dataRows()) {
            throw new IndexOutOfBoundsException("Row " + index + " of " + model.dataRows());
        }
        Range sel = table.selection();
        model.insertRows(index, List.<Object[]>of(model.rowFrom(values)), sel);
    }

    /** Deletes a row. A person can undo it. */
    public void removeRow(int index) {
        checkRow(index);
        model.deleteRows(index, index, table.selection());
    }

    /** A cell's value, as {@link #rows()} has it. */
    public Object get(int row, String column) {
        checkRow(row);
        return model.rowMap(row).get(model.columns.get(model.column(column)).name);
    }

    /** A cell's value as it shows: "8080", "2026-12-15", "Yes". */
    public String text(int row, String column) {
        checkRow(row);
        return model.text(row, model.column(column));
    }

    /** Sets a cell, the value typed or as text to read as the column's type. A person can undo it. */
    public void set(int row, String column, Object value) {
        checkRow(row);
        int c = model.column(column);
        model.setCell(row, c, value, "Change", table.selection());
    }

    private void checkRow(int row) {
        if (row < 0 || row >= model.dataRows()) {
            throw new IndexOutOfBoundsException("Row " + row + " of " + model.dataRows());
        }
    }

    // ---- problems

    /**
     * Every cell that breaks its column's rules, by row and then column: required and empty,
     * not of the column's type, out of range, not one of the choices, a key also in another row,
     * or said no to by a rule of your own.
     */
    public List<Problem> problems() {
        return model.problems();
    }

    /** What's wrong with a cell, as its tooltip says it, or null when nothing is. */
    public String problem(int row, String column) {
        checkRow(row);
        return model.problem(row, model.column(column));
    }

    /** Whether a cell breaks its column's rules: {@link #problems()} isn't empty. */
    public boolean hasProblems() {
        return !model.problems().isEmpty();
    }

    // ---- changes

    /** Tells {@code l} about every change to the rows from now on. */
    public void addGridListener(GridListener l) {
        model.addListener(Objects.requireNonNull(l));
    }

    /** Stops telling {@code l}. */
    public void removeGridListener(GridListener l) {
        model.removeListener(l);
    }

    /** Undoes the last change; false when there was none. */
    public boolean undo() {
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        return model.undo();
    }

    /** Redoes what {@link #undo()} undid; false when there is nothing. */
    public boolean redo() {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            return false;
        }
        return model.redo();
    }

    /** Whether there is a change to undo. */
    public boolean canUndo() {
        return model.canUndo();
    }

    /** Whether there is an undone change to redo. */
    public boolean canRedo() {
        return model.canRedo();
    }

    /** The grid's commands, for a program's menus and toolbars. */
    public GridActions actions() {
        return actions;
    }

    // ---- selection and text

    /** Selects a cell and shows it. */
    public void select(int row, String column) {
        select(row, column, row, column);
    }

    /** Selects the cells from one corner to the other and shows them. */
    public void select(int firstRow, String firstColumn, int lastRow, String lastColumn) {
        table.select(new Range(firstRow, model.column(firstColumn), lastRow, model.column(lastColumn)));
    }

    /** The selected cells as tab-separated text, as Copy puts them on the clipboard; null with none. */
    public String selectionText() {
        Range sel = table.selection();
        return sel == null ? null : model.copy(sel);
    }

    /**
     * Pastes tab-separated text (rows on lines) at the selection, as Paste does: one value fills
     * the selection; a block goes at its top left, adding rows as needed; each value is read as
     * its column's type, and one that can't be is kept as text and marked. A person can undo it.
     */
    public void paste(String text) {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            return;
        }
        Range sel = table.target();
        if (sel == null || text == null) {
            return;
        }
        Range after = model.paste(sel, Tsv.parse(text));
        if (after != null) {
            table.select(after);
        }
    }

    /** The table inside, for tests and the actions. */
    JComponent table() {
        return table;
    }

    /** The top left corner, where the column titles meet the row numbers. */
    private final class Corner extends JComponent {
        @Override
        protected void paintComponent(java.awt.Graphics g) {
            g.setColor(Palette.header());
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(Palette.grid());
            g.fillRect(getWidth() - 1, 0, 1, getHeight());
            g.fillRect(0, getHeight() - 1, getWidth(), 1);
        }
    }

    // ---- the builder

    /**
     * Describes a grid, column by column: {@code column(name)} starts a column, and the methods
     * after it until the next {@code column} describe that one (its type, title, rules). A
     * column with no type is text.
     */
    public static final class Builder {
        private final List<Column> columns = new ArrayList<>();
        private Column current;
        private List<? extends Map<String, ?>> rows = List.of();
        private boolean canAddRows = true;
        private boolean statusBar = true;
        private Locale locale = Locale.getDefault(Locale.Category.FORMAT);

        private Builder() {}

        /** Starts a column; its name is how the program knows it, and its title until {@link #title}. */
        public Builder column(String name) {
            Objects.requireNonNull(name, "name");
            if (name.isBlank()) {
                throw new IllegalArgumentException("A column needs a name");
            }
            for (Column c : columns) {
                if (c.name.equals(name)) {
                    throw new IllegalArgumentException("Two columns named " + name);
                }
            }
            current = new Column(name);
            columns.add(current);
            return this;
        }

        private Column current() {
            if (current == null) {
                throw new IllegalStateException("column(name) first");
            }
            return current;
        }

        private Builder type(Column.Type type) {
            Column c = current();
            if (c.typeSet) {
                throw new IllegalStateException("Column " + c.name + " is already " + c.type.name().toLowerCase(Locale.ROOT));
            }
            c.type = type;
            c.typeSet = true;
            return this;
        }

        /** The column's title, as its header shows it. */
        public Builder title(String title) {
            current().title = Objects.requireNonNull(title);
            return this;
        }

        /** Text (the type of a column given none). */
        public Builder text() {
            return type(Column.Type.TEXT);
        }

        /** Numbers, with decimals ({@code Double}). "1,234.5", "1.234,5" and "8 080" are read too. */
        public Builder number() {
            return type(Column.Type.NUMBER);
        }

        /** Numbers with decimals ({@code Double}) from {@code min} to {@code max}. */
        public Builder number(double min, double max) {
            bounds(min, max);
            return type(Column.Type.NUMBER);
        }

        /** Whole numbers ({@code Long}) from {@code min} to {@code max}: {@code number(1, 65535)} for a port. */
        public Builder number(long min, long max) {
            bounds(min, max);
            current().whole = true;
            return type(Column.Type.NUMBER);
        }

        /** Whole numbers ({@code Long}). */
        public Builder integer() {
            current().whole = true;
            return type(Column.Type.NUMBER);
        }

        private void bounds(double min, double max) {
            if (min > max) {
                throw new IllegalArgumentException("min " + min + " is more than max " + max);
            }
            current().min = min;
            current().max = max;
        }

        /** Numbers shown with this many decimals (they are kept as typed). */
        public Builder decimals(int places) {
            if (places < 0) {
                throw new IllegalArgumentException("decimals " + places);
            }
            current().decimals = places;
            return this;
        }

        /** One of these ({@code String}); text typed or pasted in any case is taken as the choice it matches. */
        public Builder choice(String... choices) {
            return choice(Arrays.asList(choices));
        }

        /** One of these ({@code String}), in this order. */
        public Builder choice(List<String> choices) {
            Set<String> set = new LinkedHashSet<>();
            for (String s : choices) {
                if (s == null || s.isBlank()) {
                    throw new IllegalArgumentException("An empty choice in " + current().name);
                }
                set.add(s);
            }
            if (set.isEmpty()) {
                throw new IllegalArgumentException("Column " + current().name + " has no choices");
            }
            current().choices = List.copyOf(set);
            return type(Column.Type.CHOICE);
        }

        /** Dates ({@code LocalDate}), shown as 2026-12-15; read also as this computer's dates and as spreadsheets copy them. */
        public Builder date() {
            return type(Column.Type.DATE);
        }

        /** Dates shown (and read first) as {@code pattern}, as {@code java.time.format.DateTimeFormatter} has it: "dd.MM.yyyy". */
        public Builder date(String pattern) {
            current().datePattern(pattern);
            return type(Column.Type.DATE);
        }

        /** Yes or no ({@code Boolean}, never null); Space ticks it, and TRUE, yes, x and 1 paste as ticked. */
        public Builder checkbox() {
            return type(Column.Type.CHECKBOX);
        }

        /** A file or folder ({@code java.nio.file.Path}), typed, pasted (with quotes or without) or chosen with F4. */
        public Builder file() {
            return type(Column.Type.FILE);
        }

        /**
         * The column that tells rows apart: required, and each row's value unique (text compared
         * as it is, with spaces at its ends left out). One column at most.
         */
        public Builder key() {
            for (Column c : columns) {
                if (c.key && c != current()) {
                    throw new IllegalStateException("Two key columns: " + c.name + " and " + current().name);
                }
            }
            current().key = true;
            return this;
        }

        /** Each row needs a value here (a checkbox, ticked). */
        public Builder required() {
            current().required = true;
            return this;
        }

        /** Shown, but not changed by the person (the program still can). */
        public Builder readOnly() {
            current().readOnly = true;
            return this;
        }

        /**
         * A rule of your own: a value {@code rule} says false to (or throws on) is marked with
         * {@code message}. It's given values of the column's type, and never an empty value.
         */
        public Builder validate(Predicate<Object> rule, String message) {
            current().rules.add(new Column.Rule(Objects.requireNonNull(rule), Objects.requireNonNull(message)));
            return this;
        }

        /** A rule of your own for values of {@code type}: {@code validate(String.class, s -> s.matches("[a-z-]+"), "Lower case")}. */
        public <T> Builder validate(Class<T> type, Predicate<? super T> rule, String message) {
            Objects.requireNonNull(rule);
            return validate(v -> type.isInstance(v) && rule.test(type.cast(v)), message);
        }

        /** The value of a new row's cell, typed or as text to read as the column's type. */
        public Builder defaultValue(Object value) {
            current().defaultValue = value;
            return this;
        }

        /** About this many characters wide (by default, by its type and title). */
        public Builder width(int characters) {
            if (characters < 1) {
                throw new IllegalArgumentException("width " + characters);
            }
            current().widthChars = characters;
            return this;
        }

        /** The rows to start with, as {@link LogsiftGrid#setRows} takes them. */
        public Builder rows(List<? extends Map<String, ?>> rows) {
            this.rows = List.copyOf(rows);
            return this;
        }

        /** Whether people can add rows (the + row at the bottom, inserting, pasting); true by default. */
        public Builder canAddRows(boolean can) {
            this.canAddRows = can;
            return this;
        }

        /** Whether the line under the grid counts rows and problems; true by default. */
        public Builder statusBar(boolean show) {
            this.statusBar = show;
            return this;
        }

        /** How numbers and dates typed are read (this computer's by default). */
        public Builder locale(Locale locale) {
            this.locale = Objects.requireNonNull(locale);
            return this;
        }

        /** The grid. */
        public LogsiftGrid build() {
            if (columns.isEmpty()) {
                throw new IllegalStateException("A grid needs a column");
            }
            for (Column c : columns) {
                if (c.key && c.type == Column.Type.CHECKBOX) {
                    throw new IllegalStateException("A checkbox can't be the key: " + c.name);
                }
                if (c.decimals >= 0 && c.type != Column.Type.NUMBER) {
                    throw new IllegalStateException("decimals() is for numbers: " + c.name);
                }
                if (c.defaultValue != null) {
                    Object v = Values.coerce(c, c.defaultValue, locale);
                    if (v instanceof Values.Invalid i) {
                        throw new IllegalArgumentException("Default of " + c.name + ": " + i.reason());
                    }
                    c.defaultValue = v;
                }
            }
            return new LogsiftGrid(this);
        }
    }
}
