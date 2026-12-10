package logsift.ui;

import java.awt.Component;
import java.awt.Graphics;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.prefs.Preferences;
import javax.swing.AbstractAction;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import logsift.core.SearchQuery;

/**
 * The recent searches of a search box (the find bar, Search in Folder), most recent first, kept
 * in the preferences so they survive a restart. Only searches that really ran are added (Enter,
 * Find All, leaving the box), not every keystroke.
 *
 * <p>{@link #install} gives a box the way back to them: the search icon at its start becomes a
 * button with the list, and Up / Down in the box step through them.
 */
final class SearchHistory {
    static final int MAX = 15;

    /** The find bar's searches, shared by every log. */
    static final SearchHistory FIND = new SearchHistory("find");
    /** Search in Folder's searches. */
    static final SearchHistory FOLDER = new SearchHistory("folder");

    private final String key;
    private final Supplier<Preferences> prefs;

    /** A history kept in Logsift's own preferences. */
    SearchHistory(String name) {
        this(name, AppState::prefs);
    }

    /** A history kept in these preferences (an embedded viewer's context). */
    SearchHistory(String name, Supplier<Preferences> prefs) {
        this.key = "searchHistory." + name;
        this.prefs = prefs;
    }

    private Preferences prefs() {
        return prefs.get();
    }

    /** The recent searches, most recent first. */
    List<SearchQuery> entries() {
        return decode(prefs().get(key, ""));
    }

    /** The last search, or null. */
    SearchQuery last() {
        List<SearchQuery> l = entries();
        return l.isEmpty() ? null : l.get(0);
    }

    /** Puts a search first (once: an older copy moves up); null is ignored. */
    void add(SearchQuery q) {
        if (q == null || q.text().indexOf('\n') >= 0 || q.text().indexOf('\r') >= 0) {
            return;
        }
        List<SearchQuery> l = entries();
        if (!l.isEmpty() && l.get(0).equals(q)) {
            return;
        }
        l.remove(q);
        l.add(0, q);
        while (l.size() > MAX) {
            l.remove(l.size() - 1);
        }
        String s = encode(l);
        while (s.length() > Preferences.MAX_VALUE_LENGTH && !l.isEmpty()) {
            l.remove(l.size() - 1); // very long searches: keep what fits
            s = encode(l);
        }
        prefs().put(key, s);
    }

    void clear() {
        prefs().remove(key);
    }

    /** One line per search: three flags (match case, whole word, regex) then the text. */
    static String encode(List<SearchQuery> l) {
        StringBuilder b = new StringBuilder();
        for (SearchQuery q : l) {
            if (b.length() > 0) {
                b.append('\n');
            }
            b.append(q.matchCase() ? '1' : '0').append(q.wholeWord() ? '1' : '0').append(q.regex() ? '1' : '0')
                    .append(q.text());
        }
        return b.toString();
    }

    static List<SearchQuery> decode(String s) {
        List<SearchQuery> l = new ArrayList<>();
        for (String line : s.split("\n")) {
            if (line.length() > 3 && line.substring(0, 3).matches("[01]{3}")) {
                SearchQuery q = new SearchQuery(line.substring(3), line.charAt(0) == '1', line.charAt(2) == '1',
                        line.charAt(1) == '1');
                if (!l.contains(q)) {
                    l.add(q);
                }
            }
        }
        return l;
    }

    /** How a search shows in the list: its text and, after it, the options that were on. */
    static String label(SearchQuery q) {
        String t = q.text().length() > 80 ? q.text().substring(0, 80) + "…" : q.text();
        StringBuilder opts = new StringBuilder();
        if (q.matchCase()) {
            opts.append("  Aa");
        }
        if (q.wholeWord()) {
            opts.append("  W");
        }
        if (q.regex()) {
            opts.append("  .*");
        }
        return opts.isEmpty() ? t : t + "   " + opts.toString().trim();
    }

    // ---------------------------------------------------------------- in a search box

    /**
     * Gives a search box its history: a "recent searches" button in place of the leading search
     * icon, and Up / Down to step through them. {@code current} is the box's search (or null) and
     * {@code apply} puts one back in the box, options included.
     */
    Browser install(JTextField field, Supplier<SearchQuery> current, Consumer<SearchQuery> apply) {
        Browser b = new Browser(field, current, apply);
        field.putClientProperty("JTextField.leadingIcon", null);
        field.putClientProperty("JTextField.leadingComponent", b.button);
        bind(field, KeyEvent.VK_UP, "historyOlder", () -> b.step(1));
        bind(field, KeyEvent.VK_DOWN, "historyNewer", () -> b.step(-1));
        return b;
    }

    private static void bind(JTextField f, int key, String name, Runnable r) {
        f.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name);
        f.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                r.run();
            }
        });
    }

    /** A box's way through the history. */
    final class Browser {
        final JButton button;
        private final JTextField field;
        private final Supplier<SearchQuery> current;
        private final Consumer<SearchQuery> apply;
        private int at = -1;           // the entry shown by Up / Down, or -1: what was typed
        private SearchQuery draft;     // ... which comes back after the newest one
        private SearchQuery shown;     // the entry put in the box last

        Browser(JTextField field, Supplier<SearchQuery> current, Consumer<SearchQuery> apply) {
            this.field = field;
            this.current = current;
            this.apply = apply;
            button = new JButton(new WithArrow(Icons.find()));
            button.setToolTipText("Recent searches (↑ ↓ in the box)");
            button.putClientProperty("JButton.buttonType", "toolBarButton");
            button.setFocusable(false);
            button.addActionListener(e -> menu().show(button, 0, button.getHeight()));
        }

        /** Up (+1, older) or Down (-1, newer); false when there is nowhere to go. */
        boolean step(int dir) {
            List<SearchQuery> l = entries();
            SearchQuery now = current.get();
            if (at >= 0 && !java.util.Objects.equals(now, shown)) {
                at = -1; // typed since: start again from what is in the box
            }
            if (at < 0) {
                draft = now;
            }
            int to = at + dir;
            if (to == 0 && at < 0 && now != null && !l.isEmpty() && l.get(0).equals(now)) {
                to = 1; // the box already has the last search: Up goes to the one before
            }
            if (to < -1 || to >= l.size() || (to == -1 && at < 0)) {
                return false;
            }
            at = to;
            shown = at < 0 ? draft : l.get(at);
            if (shown == null) {
                field.setText("");
            } else {
                apply.accept(shown);
            }
            field.setCaretPosition(field.getText().length());
            return true;
        }

        /** The list under the button: click one to search for it again. */
        JPopupMenu menu() {
            JPopupMenu m = new JPopupMenu();
            List<SearchQuery> l = entries();
            if (l.isEmpty()) {
                JMenuItem none = new JMenuItem("No recent searches");
                none.setEnabled(false);
                m.add(none);
                return m;
            }
            for (SearchQuery q : l) {
                JMenuItem mi = new JMenuItem(label(q), Icons.of("history"));
                if (q.text().length() > 80) {
                    mi.setToolTipText(q.text().length() > 500 ? q.text().substring(0, 500) + "…" : q.text());
                }
                mi.addActionListener(e -> {
                    at = -1;
                    apply.accept(q);
                    field.requestFocusInWindow();
                    field.selectAll();
                });
                m.add(mi);
            }
            m.addSeparator();
            JMenuItem clear = new JMenuItem("Clear Recent Searches", Icons.of("x"));
            clear.addActionListener(e -> {
                at = -1;
                clear();
            });
            m.add(clear);
            return m;
        }
    }

    /** The search icon with a small arrow after it: there is a list here. */
    private static final class WithArrow implements Icon {
        private final Icon icon;
        private final Icon arrow = Icons.of("chevron-down", 9);

        WithArrow(Icon icon) {
            this.icon = icon;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            icon.paintIcon(c, g, x, y);
            arrow.paintIcon(c, g, x + icon.getIconWidth(), y + (icon.getIconHeight() - arrow.getIconHeight()) / 2 + 1);
        }

        @Override
        public int getIconWidth() {
            return icon.getIconWidth() + arrow.getIconWidth();
        }

        @Override
        public int getIconHeight() {
            return icon.getIconHeight();
        }
    }
}
