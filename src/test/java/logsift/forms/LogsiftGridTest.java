package logsift.forms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import org.junit.jupiter.api.Test;

/** The grid as a person and a program use it: rows, rules, paste, fill, undo, and the keys. */
class LogsiftGridTest {
    private static final int NAME = 0;
    private static final int PROTOCOL = 1;
    private static final int PORT = 2;
    private static final int ENABLED = 3;
    private static final int START = 4;

    private static LogsiftGrid.Builder builder() {
        return LogsiftGrid.builder().locale(Locale.US)
                .column("name").key()
                .column("protocol").choice("TCP", "UDP").defaultValue("TCP")
                .column("port").number(1, 65535).required()
                .column("enabled").checkbox().defaultValue(true)
                .column("start").date();
    }

    private static LogsiftGrid grid(Object[]... rows) {
        LogsiftGrid g = builder().rows(maps(rows)).build();
        g.clipboard = new Clipboard("test"); // never the person's own
        return g;
    }

    private static List<Map<String, Object>> maps(Object[]... rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        String[] names = {"name", "protocol", "port", "enabled", "start"};
        for (Object[] r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 0; i < r.length; i++) {
                m.put(names[i], r[i]);
            }
            out.add(m);
        }
        return out;
    }

    private static LogsiftGrid three() {
        return grid(new Object[] {"orders", "TCP", 8080, true, "2026-01-05"},
                new Object[] {"payments", "UDP", 443, false, "2026-02-10"},
                new Object[] {"search", "TCP", 9300, true, null});
    }

    private static void act(LogsiftGrid g, String name) {
        Action a = g.table.getActionMap().get(name);
        assertNotNull(a, name);
        a.actionPerformed(new ActionEvent(g.table, ActionEvent.ACTION_PERFORMED, name));
    }

    private static void sel(LogsiftGrid g, int r0, int c0, int r1, int c1) {
        g.table.select(new Range(r0, c0, r1, c1));
    }

    /**
     * Typing, as the keys do it: the first character on the grid starts editing (its key listener
     * calls {@code typed}), the rest go into the editor. Key events aren't delivered to a window
     * that isn't on screen, as in these tests without a display.
     */
    private static void type(LogsiftGrid g, String s) {
        for (char ch : s.toCharArray()) {
            if (g.table.isEditing()) {
                var f = g.table.editor.field;
                f.setCaretPosition(f.getDocument().getLength()); // the caret follows typing only on the Swing thread
                f.replaceSelection(String.valueOf(ch));
            } else {
                g.table.typed(ch);
            }
        }
    }

    /** A key pressed: the action it's bound to, in the editor while editing, else on the grid. */
    private static void press(LogsiftGrid g, int key, int mods) {
        KeyStroke ks = KeyStroke.getKeyStroke(key, mods);
        JComponent target = g.table.isEditing() ? g.table.editor.field : g.table;
        Object name = target.getInputMap(JComponent.WHEN_FOCUSED).get(ks);
        if (name == null) {
            target = g.table;
            name = g.table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(ks);
        }
        assertNotNull(name, "a key bound: " + ks);
        Action a = target.getActionMap().get(name);
        assertNotNull(a, "an action: " + name);
        a.actionPerformed(new ActionEvent(target, ActionEvent.ACTION_PERFORMED, null));
    }

    private static Range selection(LogsiftGrid g) {
        return g.table.selection();
    }

    // ---- building

    @Test
    void aBuilderSaysWhatsWrong() {
        assertThrows(IllegalStateException.class, () -> LogsiftGrid.builder().build(), "no columns");
        assertThrows(IllegalStateException.class, () -> LogsiftGrid.builder().required(), "a rule before a column");
        assertThrows(IllegalArgumentException.class, () -> LogsiftGrid.builder().column("a").column("a"));
        assertThrows(IllegalStateException.class, () -> LogsiftGrid.builder().column("a").number().date());
        assertThrows(IllegalStateException.class, () -> LogsiftGrid.builder().column("a").key().column("b").key());
        assertThrows(IllegalArgumentException.class, () -> LogsiftGrid.builder().column("a").number(10, 1));
        assertThrows(IllegalArgumentException.class, () -> LogsiftGrid.builder().column("a").choice());
        assertThrows(IllegalStateException.class, () -> LogsiftGrid.builder().column("a").checkbox().key().build());
        assertThrows(IllegalArgumentException.class, () -> LogsiftGrid.builder().column("a").number(1, 9).defaultValue("x").build());
        assertThrows(IllegalStateException.class, () -> LogsiftGrid.builder().column("a").text().decimals(2).build());
    }

    @Test
    void wholeNumbersOrDecimalsByTheBounds() {
        LogsiftGrid g = LogsiftGrid.builder().locale(Locale.US)
                .column("port").number(1, 65535)
                .column("ratio").number(0, 1.5)
                .column("count").integer()
                .column("price").number().decimals(2)
                .rows(List.of(Map.of("port", "8080", "ratio", "0.5", "count", 3, "price", 2.5)))
                .build();
        assertEquals(8080L, g.get(0, "port"));
        assertEquals(0.5, g.get(0, "ratio"));
        assertEquals(3L, g.get(0, "count"));
        assertEquals("2.50", g.text(0, "price"));
        assertEquals(List.of("port", "ratio", "count", "price"), g.columns());
    }

    // ---- rows

    @Test
    void rowsInAndOut() {
        LogsiftGrid g = three();
        assertEquals(3, g.rowCount());
        Map<String, Object> first = g.row(0);
        assertEquals(List.of("name", "protocol", "port", "enabled", "start"), List.copyOf(first.keySet()));
        assertEquals("orders", first.get("name"));
        assertEquals(8080L, first.get("port"));
        assertEquals(Boolean.TRUE, first.get("enabled"));
        assertEquals(LocalDate.of(2026, 1, 5), first.get("start"));
        assertNull(g.get(2, "start"));
        assertEquals("2026-02-10", g.text(1, "start"));
        assertEquals("No", g.text(1, "enabled"));
        assertFalse(g.hasProblems());

        g.setRows(List.of(Map.of("name", "x", "port", "22", "unknown", "left out")));
        assertEquals(1, g.rowCount());
        assertEquals("TCP", g.get(0, "protocol"), "a column missing from the map gets its default");
        assertEquals(Boolean.TRUE, g.get(0, "enabled"));
        assertFalse(g.canUndo(), "nothing to undo after the rows are replaced");
        assertThrows(IndexOutOfBoundsException.class, () -> g.row(1));
        assertThrows(IllegalArgumentException.class, () -> g.get(0, "nope"));
    }

    @Test
    void theProgramsChangesCanBeUndone() {
        LogsiftGrid g = three();
        g.set(0, "port", "9090");
        assertEquals(9090L, g.get(0, "port"));
        g.addRow(Map.of("name", "mail", "port", 25));
        g.insertRow(0, Map.of("name", "first", "port", 1));
        assertEquals(5, g.rowCount());
        assertEquals("first", g.get(0, "name"));
        g.removeRow(4);
        assertEquals(4, g.rowCount());
        assertTrue(g.undo());
        assertEquals("mail", g.get(4, "name"));
        assertTrue(g.undo());
        assertTrue(g.undo());
        assertEquals(3, g.rowCount());
        assertTrue(g.undo());
        assertEquals(8080L, g.get(0, "port"));
        assertFalse(g.undo());
        assertTrue(g.redo());
        assertEquals(9090L, g.get(0, "port"));
    }

    // ---- rules

    @Test
    void problemsSayWhatAndWhere() {
        LogsiftGrid g = grid(new Object[] {"orders", "SCTP", 99999, true, "2026-01-05"},
                new Object[] {"", "TCP", null, true, "soon"},
                new Object[] {"orders ", "udp", "80x", true, null});
        List<Problem> p = g.problems();
        assertEquals(List.of(
                "orders, name: ‘orders’ is also in row 3",
                "orders, protocol: ‘SCTP’ isn't one of TCP or UDP",
                "orders, port: Must be from 1 to 65535",
                "Row 2, name: Required",
                "Row 2, port: Required",
                "Row 2, start: ‘soon’ isn't a date (as 2026-12-15)",
                "orders, name: ‘orders’ is also in row 1",
                "orders, port: ‘80x’ isn't a number"), p.stream().map(Problem::toString).toList());
        assertEquals("UDP", g.get(2, "protocol"), "a choice in another case is the choice");
        assertEquals("80x", g.get(2, "port"), "text that isn't a number is kept, as text");
        assertEquals("SCTP", g.get(0, "protocol"));
        assertEquals("Must be from 1 to 65535", g.problem(0, "port"));
        assertNull(g.problem(0, "enabled"));
        assertTrue(g.hasProblems());
        assertEquals(new Problem(1, "port", null, "Required"), p.get(4));

        g.set(2, "name", "search");
        g.set(0, "protocol", "UDP");
        g.set(0, "port", 1);
        g.set(1, "name", "mail");
        g.set(1, "port", 25);
        g.set(1, "start", null);
        g.set(2, "port", 80);
        assertEquals(List.of(), g.problems());
    }

    @Test
    void rulesOfYourOwn() {
        LogsiftGrid g = LogsiftGrid.builder()
                .column("host").validate(String.class, s -> !s.contains(" "), "A host has no spaces")
                .column("size").number().validate(v -> ((Double) v) % 2 == 0, "Even sizes only")
                .column("ok").checkbox().required()
                .rows(List.of(Map.of("host", "a b", "size", 3, "ok", false), Map.of("host", "ab", "size", 4, "ok", true)))
                .build();
        assertEquals("A host has no spaces", g.problem(0, "host"));
        assertEquals("Even sizes only", g.problem(0, "size"));
        assertEquals("Needs to be ticked", g.problem(0, "ok"));
        assertEquals(3, g.problems().size());
    }

    // ---- paste

    @Test
    void pastingABlockAddsRowsAndReadsEachValue() {
        LogsiftGrid g = three();
        sel(g, 2, NAME, 2, NAME);
        g.paste("search\tUDP\t9400\tFALSE\t2026-03-01\r\nmail\ttcp\t25\tyes\t03/04/2026\r\nbad\tSCTP\t0\tmaybe\tnever\r\n");
        assertEquals(5, g.rowCount(), "two rows added");
        assertEquals(List.of("search", "UDP", 9400L, false, LocalDate.of(2026, 3, 1)), List.copyOf(g.row(2).values()));
        assertEquals(List.of("mail", "TCP", 25L, true, LocalDate.of(2026, 3, 4)), List.copyOf(g.row(3).values()));
        assertEquals("SCTP", g.get(4, "protocol"), "kept, and marked");
        assertNotNull(g.problem(4, "protocol"));
        assertEquals("Must be from 1 to 65535", g.problem(4, "port"));
        assertEquals("maybe", g.get(4, "enabled"));
        assertEquals("never", g.get(4, "start"));
        assertEquals(new Range(2, 0, 4, 4), selection(g), "what was pasted is selected");

        assertTrue(g.undo(), "one step");
        assertEquals(3, g.rowCount());
        assertEquals(9300L, g.get(2, "port"));
        assertTrue(g.redo());
        assertEquals(5, g.rowCount());
    }

    @Test
    void oneValueFillsTheSelectionAndBlocksRepeat() {
        LogsiftGrid g = three();
        sel(g, 0, PORT, 2, PORT);
        g.paste("7000\n");
        assertEquals(List.of(7000L, 7000L, 7000L), List.of(g.get(0, "port"), g.get(1, "port"), g.get(2, "port")));
        sel(g, 0, PROTOCOL, 1, PORT);
        g.paste("UDP\t1");
        assertEquals(List.of("UDP", 1L, "UDP", 1L), List.of(g.get(0, "protocol"), g.get(0, "port"), g.get(1, "protocol"), g.get(1, "port")),
                "a row pasted into two rows fills both");
        sel(g, 0, PORT, 0, PORT);
        g.paste("1\t0\t2026-01-01\textra\tmore");
        assertEquals(LocalDate.of(2026, 1, 1), g.get(0, "start"), "columns past the last are left out");
        assertEquals(3, g.rowCount());
    }

    @Test
    void pastingQuotedCellsAndIntoTheNewRow() {
        LogsiftGrid g = LogsiftGrid.builder().column("note").column("other").build();
        g.clipboard = new Clipboard("test");
        sel(g, 0, 0, 0, 0); // the new row
        assertTrue(g.model.isNewRow(0));
        g.paste("\"two\r\nlines\"\t\"tab\there\"\r\n\"say \"\"hi\"\"\"\tplain\r\n");
        assertEquals(2, g.rowCount());
        assertEquals("two\nlines", g.get(0, "note"));
        assertEquals("tab\there", g.get(0, "other"));
        assertEquals("say \"hi\"", g.get(1, "note"));
        sel(g, 0, 0, 1, 1);
        assertEquals("\"two\nlines\"\t\"tab\there\"\n\"say \"\"hi\"\"\"\tplain", g.selectionText(), "copied back as a spreadsheet takes it");
    }

    @Test
    void withoutAddingRowsAPasteStopsAtTheLastRow() {
        LogsiftGrid g = builder().canAddRows(false).rows(maps(new Object[] {"a", "TCP", 1, true, null})).build();
        assertEquals(1, g.table.getRowCount(), "no new row");
        sel(g, 0, NAME, 0, NAME);
        g.paste("x\ny\nz");
        assertEquals(1, g.rowCount());
        assertEquals("x", g.get(0, "name"));
    }

    @Test
    void readOnlyColumnsKeepTheirValues() {
        LogsiftGrid g = LogsiftGrid.builder().column("id").readOnly().column("v")
                .rows(List.of(Map.of("id", "1", "v", "a"))).build();
        sel(g, 0, 0, 0, 0);
        g.paste("9\tb");
        assertEquals("1", g.get(0, "id"));
        assertEquals("b", g.get(0, "v"));
        assertFalse(g.model.isCellEditable(0, 0));
        g.set(0, "id", "2");
        assertEquals("2", g.get(0, "id"), "the program can");
    }

    @Test
    void copyAndPasteThroughTheClipboard() throws Exception {
        LogsiftGrid g = three();
        sel(g, 0, NAME, 1, START);
        act(g, "copy");
        String copied = (String) g.clipboard.getData(DataFlavor.stringFlavor);
        assertEquals("orders\tTCP\t8080\tTRUE\t2026-01-05\npayments\tUDP\t443\tFALSE\t2026-02-10", copied);
        sel(g, 3, NAME, 3, NAME);
        act(g, "paste");
        assertEquals(5, g.rowCount());
        assertEquals(g.row(0), g.row(3), "a copy pastes back as it was");
        assertTrue(g.problems().stream().anyMatch(p -> p.message().contains("is also in row")), "but the key twice");

        g.clipboard.setContents(new StringSelection("cut-me"), null);
        sel(g, 2, NAME, 2, NAME);
        act(g, "cut");
        assertEquals("search", g.clipboard.getData(DataFlavor.stringFlavor));
        assertNull(g.get(2, "name"));
    }

    // ---- fill, clear, rows

    @Test
    void fillDownAndRight() {
        LogsiftGrid g = three();
        sel(g, 0, PROTOCOL, 2, PORT);
        act(g, "fillDown");
        assertEquals(List.of("TCP", 8080L), List.of(g.get(2, "protocol"), g.get(2, "port")));
        assertEquals(List.of("TCP", 8080L), List.of(g.get(1, "protocol"), g.get(1, "port")));
        assertTrue(g.undo());
        assertEquals(443L, g.get(1, "port"));

        sel(g, 1, START, 1, START);
        act(g, "fillDown"); // one row: from the row above
        assertEquals(LocalDate.of(2026, 1, 5), g.get(1, "start"));

        LogsiftGrid h = LogsiftGrid.builder().column("a").column("b").column("n").number()
                .rows(List.of(Map.of("a", "12", "b", "x", "n", 1))).build();
        sel(h, 0, 0, 0, 2);
        act(h, "fillRight");
        assertEquals("12", h.get(0, "b"));
        assertEquals(12.0, h.get(0, "n"), "read as the number column's type");
        sel(h, 0, 2, 0, 2);
        h.set(0, "b", "y");
        act(h, "fillRight"); // one column: from the one left of it
        assertEquals("y", h.get(0, "n"));
        assertNotNull(h.problem(0, "n"));
    }

    @Test
    void clearInsertAndDeleteRows() {
        LogsiftGrid g = three();
        sel(g, 0, NAME, 1, ENABLED);
        act(g, "clear");
        assertNull(g.get(0, "name"));
        assertNull(g.get(1, "port"));
        assertEquals(Boolean.FALSE, g.get(0, "enabled"), "a cleared checkbox is unticked");
        assertTrue(g.undo());
        assertEquals("orders", g.get(0, "name"));

        sel(g, 1, PORT, 2, PORT);
        act(g, "insertRowAbove");
        assertEquals(5, g.rowCount(), "as many rows as selected");
        assertNull(g.get(1, "name"));
        assertEquals("TCP", g.get(1, "protocol"), "new rows get the defaults");
        assertEquals("payments", g.get(3, "name"));
        assertEquals(new Range(1, PORT, 2, PORT), selection(g));
        act(g, "deleteRows");
        assertEquals(3, g.rowCount());
        assertEquals("payments", g.get(1, "name"));
        sel(g, 2, NAME, 2, NAME);
        act(g, "insertRowBelow");
        assertEquals(4, g.rowCount());
        assertNull(g.get(3, "name"));
        assertTrue(g.undo());
        assertTrue(g.undo());
        assertTrue(g.undo());
        assertEquals(List.of("orders", "payments", "search"), List.of(g.get(0, "name"), g.get(1, "name"), g.get(2, "name")));
    }

    @Test
    void undoAndRedoNameWhatTheyDo() {
        LogsiftGrid g = three();
        GridActions a = g.actions();
        assertFalse(a.undo().isEnabled());
        assertEquals("Undo", a.undo().getValue(Action.NAME));
        sel(g, 0, PORT, 0, PORT);
        g.paste("1");
        assertTrue(a.undo().isEnabled());
        assertEquals("Undo Paste", a.undo().getValue(Action.NAME));
        act(g, "undo");
        assertEquals("Redo Paste", a.redo().getValue(Action.NAME));
        assertTrue(a.redo().isEnabled());
        g.set(0, "name", "x");
        assertFalse(g.canRedo(), "a new change ends what could be redone");
        assertEquals(8080L, g.get(0, "port"));
        act(g, "undo");
        assertEquals(new Range(0, PORT, 0, PORT), selection(g), "undo selects what it changed back");
    }

    @Test
    void listenersHearEveryChange() {
        LogsiftGrid g = three();
        List<GridChange> heard = new ArrayList<>();
        g.addGridListener(heard::add);
        g.set(1, "port", 444);
        assertEquals(List.of(new GridChange(GridChange.Kind.CELLS, 1, 1, List.of("port"))), heard);
        heard.clear();
        sel(g, 2, PROTOCOL, 2, PROTOCOL);
        g.paste("UDP\t1\nTCP\t2");
        List<String> all = List.of("name", "protocol", "port", "enabled", "start");
        assertEquals(List.of(new GridChange(GridChange.Kind.ROWS_INSERTED, 3, 3, all),
                new GridChange(GridChange.Kind.CELLS, 2, 3, List.of("protocol", "port"))), heard);
        heard.clear();
        g.undo();
        assertEquals(GridChange.Kind.CELLS, heard.get(0).kind());
        assertEquals(new GridChange(GridChange.Kind.ROWS_DELETED, 3, 3, all), heard.get(1));
        heard.clear();
        g.setRows(List.of());
        assertEquals(GridChange.Kind.RESET, heard.get(0).kind());
    }

    // ---- the keys

    @Test
    void shortcutsAreTheMenuKey() {
        int menu = GridTable.menuMask();
        var im = g().table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        assertEquals("copy", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_C, menu)));
        assertEquals("paste", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_V, menu)));
        assertEquals("cut", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_X, menu)));
        assertEquals("fillDown", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_D, menu)));
        assertEquals("fillRight", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_R, menu)));
        assertEquals("undo", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu)));
        assertEquals("redo", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu | InputEvent.SHIFT_DOWN_MASK)));
        assertEquals("redo", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_Y, menu)));
        assertEquals("clear", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0)));
        assertEquals("clear", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0)));
        assertEquals("startEditing", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0)));
        assertEquals("openList", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK)));
        assertEquals("toggle", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0)));
        assertEquals("insertRowAbove", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, menu | InputEvent.SHIFT_DOWN_MASK)));
        assertEquals("deleteRows", im.get(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, menu)));
        assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_D, menu), g().actions().fillDown().getValue(Action.ACCELERATOR_KEY));
        boolean mac = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
        assertEquals(mac ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK, menu);
    }

    private static LogsiftGrid g() {
        return three();
    }

    @Test
    void typingStartsEditingAndEnterMovesDown() {
        LogsiftGrid g = three();
        sel(g, 0, PORT, 0, PORT);
        type(g, "7");
        assertTrue(g.table.isEditing());
        assertEquals("7", g.table.editor.field.getText(), "typing replaces the value");
        type(g, "001");
        press(g, KeyEvent.VK_ENTER, 0);
        assertFalse(g.table.isEditing());
        assertEquals(7001L, g.get(0, "port"));
        assertEquals(new Range(1, PORT, 1, PORT), selection(g), "Enter moves down");
        assertEquals("Undo Typing", g.actions().undo().getValue(Action.NAME));
    }

    @Test
    void escLeavesTheValueAndF2KeepsIt() {
        LogsiftGrid g = three();
        sel(g, 0, NAME, 0, NAME);
        type(g, "zzz");
        type(g, "zz");
        press(g, KeyEvent.VK_ESCAPE, 0);
        assertFalse(g.table.isEditing());
        assertEquals("orders", g.get(0, "name"));
        assertFalse(g.canUndo());

        act(g, "startEditing"); // F2
        assertEquals("orders", g.table.editor.field.getText());
        assertFalse(g.table.editor.typed);
        press(g, KeyEvent.VK_LEFT, 0);
        assertTrue(g.table.isEditing(), "after F2, Left moves in the text (the caret, on screen)");
        g.table.editor.field.setCaretPosition(5);
        g.table.editor.field.replaceSelection("X");
        press(g, KeyEvent.VK_TAB, 0);
        assertEquals("orderXs", g.get(0, "name"));
        assertEquals(new Range(0, PROTOCOL, 0, PROTOCOL), selection(g), "Tab moves right");

        type(g, "u");
        press(g, KeyEvent.VK_LEFT, 0);
        assertFalse(g.table.isEditing(), "after typing, Left keeps the value and moves");
        assertEquals("‘u’ isn't one of TCP or UDP", g.problem(0, "protocol"));
        assertEquals(new Range(0, NAME, 0, NAME), selection(g));
    }

    @Test
    void typingInTheNewRowAddsARowAndTabsThenEnterGoBack() {
        LogsiftGrid g = three();
        sel(g, 3, NAME, 3, NAME);
        assertTrue(g.model.isNewRow(3));
        type(g, "m");
        type(g, "ail");
        press(g, KeyEvent.VK_TAB, 0);
        assertEquals(4, g.rowCount());
        assertEquals("mail", g.get(3, "name"));
        type(g, "u");
        type(g, "dp");
        press(g, KeyEvent.VK_TAB, 0);
        type(g, "2");
        type(g, "5");
        press(g, KeyEvent.VK_ENTER, 0);
        assertEquals(List.of("mail", "UDP", 25L, true), List.of(g.get(3, "name"), g.get(3, "protocol"), g.get(3, "port"), g.get(3, "enabled")));
        assertEquals(new Range(4, NAME, 4, NAME), selection(g), "Enter after Tabs: the first column of the next row");
        assertTrue(g.model.isNewRow(4));
        press(g, KeyEvent.VK_ENTER, 0); // nothing typed: no row, and Enter stops at the new row
        assertEquals(4, g.rowCount());
        assertEquals(new Range(4, NAME, 4, NAME), selection(g));
        press(g, KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK);
        assertEquals(new Range(3, NAME, 3, NAME), selection(g), "Shift+Enter goes up");
    }

    @Test
    void checkboxesByKeyAndSpace() {
        LogsiftGrid g = three();
        sel(g, 0, ENABLED, 0, ENABLED);
        type(g, "n");
        assertEquals(Boolean.FALSE, g.get(0, "enabled"));
        assertFalse(g.table.isEditing(), "a checkbox isn't edited as text");
        type(g, "x");
        assertEquals(Boolean.TRUE, g.get(0, "enabled"));
        sel(g, 0, ENABLED, 2, ENABLED);
        act(g, "toggle"); // Space: some unticked, so all ticked
        assertEquals(List.of(true, true, true), List.of(g.get(0, "enabled"), g.get(1, "enabled"), g.get(2, "enabled")));
        act(g, "toggle");
        assertEquals(List.of(false, false, false), List.of(g.get(0, "enabled"), g.get(1, "enabled"), g.get(2, "enabled")));
        assertTrue(g.undo());
        assertEquals(Boolean.TRUE, g.get(1, "enabled"));
    }

    @Test
    void undoWhileTypingLeavesTheTyping() {
        LogsiftGrid g = three();
        g.set(1, "name", "changed");
        sel(g, 0, NAME, 0, NAME);
        type(g, "abc");
        act(g, "undo");
        assertFalse(g.table.isEditing());
        assertEquals("orders", g.get(0, "name"));
        assertEquals("changed", g.get(1, "name"), "the change before stays");
        act(g, "undo");
        assertEquals("payments", g.get(1, "name"));
    }

    @Test
    void fillDownWhileTypingKeepsTheTypingFirst() {
        LogsiftGrid g = three();
        sel(g, 0, PORT, 0, PORT);
        type(g, "1234");
        g.table.select(new Range(0, PORT, 2, PORT)); // as Shift+click would, the editor still open
        act(g, "fillDown");
        assertEquals(List.of(1234L, 1234L, 1234L), List.of(g.get(0, "port"), g.get(1, "port"), g.get(2, "port")));
    }

    @Test
    void choicesNarrowAsYouType() {
        LogsiftGrid g = LogsiftGrid.builder().column("team").choice("Identity", "Orders", "Payments", "Platform", "Search").build();
        g.table.select(Range.cell(0, 0));
        type(g, "p");
        assertEquals(List.of("Payments", "Platform"), g.table.editor.shownChoices());
        type(g, "l");
        assertEquals(List.of("Platform"), g.table.editor.shownChoices());
        g.table.editor.field.setText("or");
        assertEquals(List.of("Orders", "Platform"), g.table.editor.shownChoices(), "starting with it first, then containing it");
        g.table.editor.field.setText("a");
        assertEquals(List.of("Payments", "Platform", "Search"), g.table.editor.shownChoices());
        press(g, KeyEvent.VK_ESCAPE, 0);
        act(g, "openList"); // Alt+Down on a cell: every choice
        assertEquals(5, g.table.editor.shownChoices().size());
    }

    @Test
    void aFileIsChosen() {
        LogsiftGrid g = LogsiftGrid.builder().column("config").file().build();
        g.table.chooser = start -> Path.of("/etc/app.yaml");
        g.table.select(Range.cell(0, 0));
        act(g, "openList"); // F4
        assertEquals(Path.of("/etc/app.yaml"), g.get(0, "config"));
        assertEquals(1, g.rowCount(), "chosen in the new row: a row");
        g.table.chooser = start -> null; // cancelled
        act(g, "openList");
        assertEquals(Path.of("/etc/app.yaml"), g.get(0, "config"));
    }

    @Test
    void todayInADateCell() {
        LogsiftGrid g = three();
        sel(g, 2, START, 2, START);
        act(g, "today");
        assertEquals(LocalDate.now(), g.get(2, "start"));
    }

    @Test
    void theStatusLineCounts() {
        LogsiftGrid g = grid(new Object[] {"a", "TCP", 0, true, null});
        assertEquals("1 problem", g.problemsLabel.getText());
        g.set(0, "port", 1);
        assertEquals("No problems", g.problemsLabel.getText());
        g.set(0, "port", 0);
        java.awt.Rectangle cell = g.table.getCellRect(0, PORT, false);
        assertEquals("Must be from 1 to 65535", g.table.getToolTipText(new java.awt.event.MouseEvent(g.table,
                java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, cell.x + 3, cell.y + 3, 0, false)), "the reason in the tooltip");
        java.awt.Rectangle newRow = g.table.getCellRect(1, NAME, false);
        assertEquals("Type here to add a row", g.table.getToolTipText(new java.awt.event.MouseEvent(g.table,
                java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, newRow.x + 3, newRow.y + 3, 0, false)));
    }
}
