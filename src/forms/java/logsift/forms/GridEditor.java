package logsift.forms;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EventObject;
import java.util.List;
import java.util.Locale;
import javax.swing.AbstractAction;
import javax.swing.AbstractCellEditor;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.InputMap;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.TableCellEditor;
import javax.swing.text.DefaultEditorKit;

/**
 * Edits a cell as text, as spreadsheets do: started by typing, it replaces the value and the
 * arrows leave the cell; started with F2 or a double click, it keeps the value and the arrows
 * move in the text. Enter, Tab and the arrows keep the value and move; Esc leaves it as it was.
 * A choice shows its list under the cell, narrowed as you type.
 */
final class GridEditor extends AbstractCellEditor implements TableCellEditor {
    private final GridTable table;
    final JPanel panel;
    final JTextField field;
    private final JButton button;
    private Column column;
    private String startText;
    private boolean startList;
    /** Started by typing: the arrows leave the cell. */
    boolean typed;
    // the choice list
    private final DefaultListModel<String> items = new DefaultListModel<>();
    final JList<String> list = new JList<>(items);
    private final JScrollPane listScroll = new JScrollPane(list);
    private Popup popup;
    /** Narrow the list to what's typed (not when it was opened on the value as it is). */
    private boolean narrowing;
    private boolean filling;

    GridEditor(GridTable table) {
        this.table = table;
        field = new JTextField();
        field.setFocusTraversalKeysEnabled(false);
        button = new JButton();
        button.setFocusable(false);
        button.setBorderPainted(false);
        button.setContentAreaFilled(false);
        button.setRolloverEnabled(true);
        button.setMargin(new Insets(0, 0, 0, 0));
        button.addActionListener(e -> {
            if (column != null && column.type == Column.Type.FILE) {
                int r = table.getEditingRow();
                int c = table.getEditingColumn();
                cancelCellEditing();
                table.browse(r, c);
            } else if (popup != null) {
                hideList();
            } else {
                narrowing = false;
                showList();
                field.requestFocusInWindow();
            }
        });
        panel = new JPanel(new BorderLayout());
        panel.add(field, BorderLayout.CENTER);
        panel.add(button, BorderLayout.EAST);
        panel.addAncestorListener(new AncestorListener() {
            @Override
            public void ancestorAdded(AncestorEvent e) {}

            @Override
            public void ancestorRemoved(AncestorEvent e) {
                hideList();
            }

            @Override
            public void ancestorMoved(AncestorEvent e) {
                if (popup != null) {
                    hideList();
                    showList();
                }
            }
        });

        list.setFocusable(false);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int index, boolean sel, boolean focus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(l, v, index, sel, false);
                label.setBorder(BorderFactory.createEmptyBorder(0, table.px(10), 0, table.px(10)));
                return label;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (i >= 0 && list.getCellBounds(i, i).contains(e.getPoint())) {
                    pick(items.get(i), 0, 0);
                }
            }
        });
        listScroll.setFocusable(false);
        listScroll.getVerticalScrollBar().setFocusable(false);
        listScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {}
        });
        keys();
        updateLook();
    }

    /** Colors and fonts again, after a switch of look. */
    void updateLook() {
        CellRenderer.updateTree(panel);
        CellRenderer.updateTree(listScroll);
        field.setBorder(BorderFactory.createEmptyBorder(0, table.px(8) - 1, 0, table.px(8)));
        field.setOpaque(true);
        listScroll.setBorder(BorderFactory.createLineBorder(Palette.grid()));
        list.setBackground(Palette.background());
        list.setForeground(Palette.foreground());
        list.setSelectionBackground(Palette.selection(true));
        list.setSelectionForeground(Palette.foreground());
    }

    // ---- starting and stopping

    /** The next edit starts with this text (null: the cell's value) and, for a choice, its list open. */
    void begin(String text, boolean openList) {
        startText = text;
        startList = openList;
        typed = text != null;
    }

    @Override
    public Component getTableCellEditorComponent(JTable t, Object value, boolean selected, int row, int col) {
        column = table.model.columns.get(col);
        filling = true;
        field.setText(startText != null ? startText : table.model.isNewRow(row) ? "" : Values.format(column, value));
        filling = false;
        narrowing = typed;
        field.setFont(t.getFont());
        field.setBackground(Palette.background());
        field.setForeground(Palette.foreground());
        field.setCaretColor(Palette.foreground());
        field.setHorizontalAlignment(column.numeric() ? JTextField.RIGHT : JTextField.LEADING);
        field.putClientProperty("JTextField.placeholderText",
                column.type == Column.Type.DATE ? Values.format(column, LocalDate.of(2026, 12, 15)).replaceAll("\\d", "0") : null);
        panel.setBackground(Palette.background());
        boolean hasButton = column.type == Column.Type.CHOICE || column.type == Column.Type.FILE;
        button.setVisible(hasButton);
        if (hasButton) {
            int s = table.px(14);
            button.setIcon(column.type == Column.Type.FILE ? new Glyphs.Dots(s, Palette.muted()) : new Glyphs.Chevron(s, Palette.muted()));
            button.setPreferredSize(new Dimension(table.px(26), table.getRowHeight()));
            button.setToolTipText(column.type == Column.Type.FILE ? "Choose a file (F4)" : "Show the choices (Alt+↓)");
        }
        startText = null;
        return panel;
    }

    /** Puts the caret at the end and opens the list when asked; once the editor is on screen. */
    void focus() {
        field.requestFocusInWindow();
        field.setCaretPosition(field.getText().length());
        boolean open = startList || (typed && column != null && column.type == Column.Type.CHOICE);
        startList = false;
        if (open) {
            SwingUtilities.invokeLater(() -> {
                if (table.isEditing() && table.getCellEditor() == this) {
                    showList();
                }
            });
        }
    }

    @Override
    public Object getCellEditorValue() {
        return field.getText();
    }

    /** Only the table starts editing (by typing, F2, a double click), not any click. */
    @Override
    public boolean isCellEditable(EventObject e) {
        return !(e instanceof MouseEvent);
    }

    @Override
    public boolean stopCellEditing() {
        hideList();
        return super.stopCellEditing();
    }

    @Override
    public void cancelCellEditing() {
        hideList();
        super.cancelCellEditing();
    }

    // ---- keys

    private void keys() {
        InputMap im = field.getInputMap(JComponent.WHEN_FOCUSED);
        Action backward = field.getActionMap().get(DefaultEditorKit.backwardAction);
        Action forward = field.getActionMap().get(DefaultEditorKit.forwardAction);
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "grid.enter", () -> {
            if (popup != null && list.getSelectedValue() != null) {
                pick(list.getSelectedValue(), 1, 0);
            } else {
                table.commitAndMove(1, 0, false);
            }
        });
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK), "grid.shiftEnter", () -> table.commitAndMove(-1, 0, false));
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "grid.tab", () -> {
            if (popup != null && list.getSelectedValue() != null && narrowing) {
                field.setText(list.getSelectedValue());
            }
            table.commitAndMove(0, 1, true);
        });
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK), "grid.shiftTab", () -> table.commitAndMove(0, -1, true));
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "grid.escape", () -> {
            if (popup != null) {
                hideList();
            } else {
                cancelCellEditing();
                table.requestFocusInWindow();
            }
        });
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "grid.up", () -> {
            if (popup != null) {
                moveInList(-1);
            } else {
                table.commitAndMove(-1, 0, false);
            }
        });
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "grid.down", () -> {
            if (popup != null) {
                moveInList(1);
            } else {
                table.commitAndMove(1, 0, false);
            }
        });
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "grid.left", () -> {
            if (typed) {
                table.commitAndMove(0, -1, false);
            } else if (backward != null) {
                backward.actionPerformed(new ActionEvent(field, ActionEvent.ACTION_PERFORMED, null));
            }
        });
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "grid.right", () -> {
            if (typed) {
                table.commitAndMove(0, 1, false);
            } else if (forward != null) {
                forward.actionPerformed(new ActionEvent(field, ActionEvent.ACTION_PERFORMED, null));
            }
        });
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "grid.f2", () -> typed = !typed);
        Runnable open = () -> {
            if (column != null && column.type == Column.Type.FILE) {
                button.doClick(0);
            } else if (popup == null) {
                narrowing = false;
                showList();
            } else {
                hideList();
            }
        };
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, KeyEvent.ALT_DOWN_MASK), "grid.openList", open);
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_F4, 0), "grid.openList", open);
        bind(im, KeyStroke.getKeyStroke(KeyEvent.VK_SEMICOLON, GridTable.menuMask()), "grid.today", () -> {
            if (column != null && column.type == Column.Type.DATE) {
                field.setText(Values.format(column, LocalDate.now()));
            }
        });
    }

    private void bind(InputMap im, KeyStroke key, String name, Runnable r) {
        im.put(key, name);
        field.getActionMap().put(name, new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    // ---- the choice list

    private void changed() {
        if (filling || column == null || column.type != Column.Type.CHOICE) {
            return;
        }
        narrowing = true;
        if (popup != null) {
            fillList();
            hideList();
            showList();
        } else if (table.isEditing()) {
            showList();
        }
    }

    /** The choices, narrowed to the text typed when narrowing: those starting with it first. */
    List<String> shownChoices() {
        String t = field.getText().strip().toLowerCase(Locale.ROOT);
        if (!narrowing || t.isEmpty()) {
            return column.choices;
        }
        List<String> first = new ArrayList<>();
        List<String> then = new ArrayList<>();
        for (String s : column.choices) {
            String l = s.toLowerCase(Locale.ROOT);
            if (l.startsWith(t)) {
                first.add(s);
            } else if (l.contains(t)) {
                then.add(s);
            }
        }
        first.addAll(then);
        return first;
    }

    private void fillList() {
        items.clear();
        for (String s : shownChoices()) {
            items.addElement(s);
        }
        String t = field.getText().strip();
        int sel = 0;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).equalsIgnoreCase(t)) {
                sel = i;
            }
        }
        if (!items.isEmpty()) {
            list.setSelectedIndex(sel);
            list.ensureIndexIsVisible(sel);
        }
    }

    boolean listShowing() {
        return popup != null;
    }

    void showList() {
        if (column == null || column.type != Column.Type.CHOICE || !panel.isShowing()) {
            return;
        }
        fillList();
        if (items.isEmpty()) {
            hideList();
            return;
        }
        if (popup != null) {
            popup.hide();
        }
        int rowH = table.getRowHeight();
        list.setFixedCellHeight(rowH - table.px(2));
        list.setFont(table.getFont());
        int shown = Math.min(8, items.size());
        int width = Math.max(panel.getWidth(), list.getPreferredSize().width + table.px(28));
        listScroll.setPreferredSize(new Dimension(width, shown * list.getFixedCellHeight() + 2));
        Point p = panel.getLocationOnScreen();
        popup = PopupFactory.getSharedInstance().getPopup(table, listScroll, p.x, p.y + panel.getHeight());
        popup.show();
        int sel = list.getSelectedIndex();
        if (sel >= 0) {
            list.ensureIndexIsVisible(sel);
        }
    }

    void hideList() {
        if (popup != null) {
            popup.hide();
            popup = null;
        }
    }

    private void moveInList(int d) {
        int n = items.size();
        if (n == 0) {
            return;
        }
        int i = Math.max(0, Math.min(n - 1, list.getSelectedIndex() + d));
        list.setSelectedIndex(i);
        list.ensureIndexIsVisible(i);
    }

    private void pick(String choice, int dr, int dc) {
        filling = true;
        field.setText(choice);
        filling = false;
        hideList();
        table.commitAndMove(dr, dc, false);
    }
}
