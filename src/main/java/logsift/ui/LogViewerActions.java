package logsift.ui;

import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.KeyStroke;

/**
 * A {@link LogViewer}'s commands as Swing {@link Action}s, for your menus, toolbars and
 * shortcuts: each has a name, a short description, an icon and Logsift's keyboard shortcut. The
 * shortcuts also work while the viewer has the focus, without being in any menu. On/off ones
 * (Follow, Matching Only, Wrap, Bottom Panel) keep {@link Action#SELECTED_KEY} up to date, so a
 * {@code JCheckBoxMenuItem} or {@code JToggleButton} made from them shows the state.
 *
 * <pre>{@code
 * JMenu go = new JMenu("Go");
 * go.add(viewer.actions().goToLine());
 * go.add(new JCheckBoxMenuItem(viewer.actions().follow()));
 * toolbar.add(viewer.actions().find());
 * }</pre>
 *
 * Actions that can't do anything now are disabled (Go to Time without timestamps, Split when the
 * host doesn't place copies, all of them once the viewer is closed).
 */
public final class LogViewerActions {
    private static final int MENU = UiKit.menuMask();
    private static final int SHIFT = InputEvent.SHIFT_DOWN_MASK;

    /** An action, with what makes it enabled and (for on/off ones) its state. */
    private static final class Command extends AbstractAction {
        private final transient Consumer<ActionEvent> run;
        private final transient BooleanSupplier enabled;
        private final transient BooleanSupplier selected;

        Command(String name, String tip, String icon, KeyStroke key, Consumer<ActionEvent> run,
                BooleanSupplier enabled, BooleanSupplier selected) {
            super(name);
            this.run = run;
            this.enabled = enabled;
            this.selected = selected;
            putValue(SHORT_DESCRIPTION, tip);
            if (icon != null) {
                putValue(SMALL_ICON, Icons.of(icon));
            }
            if (key != null) {
                putValue(ACCELERATOR_KEY, key);
            }
            putValue(ACTION_COMMAND_KEY, name);
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            if (isEnabled()) {
                run.accept(e);
            }
        }

        void update(boolean closed) {
            setEnabled(!closed && (enabled == null || enabled.getAsBoolean()));
            if (selected != null) {
                putValue(SELECTED_KEY, !closed && selected.getAsBoolean());
            }
        }
    }

    private final LogTab tab;
    private final List<Command> all = new ArrayList<>();
    private final Command find;
    private final Command findNext;
    private final Command findPrevious;
    private final Command goToLine;
    private final Command goToTime;
    private final Command nextError;
    private final Command previousError;
    private final Command filters;
    private final Command matchingOnly;
    private final Command clearAll;
    private final Command toggleBookmark;
    private final Command nextBookmark;
    private final Command previousBookmark;
    private final Command follow;
    private final Command reload;
    private final Command wrap;
    private final Command bottomPanel;
    private final Command split;
    /** Second shortcuts (macOS: ⌘G and ⇧⌘G for Find Next and Previous). */
    private final List<Object[]> extraKeys = new ArrayList<>();

    LogViewerActions(LogTab tab, boolean placesCopies) {
        this.tab = tab;
        find = add("Find…", "Find in this log", "search", key(KeyEvent.VK_F, MENU), e -> tab.openFindBar(null), null, null);
        findNext = add("Find Next", "The next match of the find bar, or of the selected Find All", "arrow-down",
                key(KeyEvent.VK_F3, 0), e -> beepUnless(tab.findAgain(true)), null, null);
        findPrevious = add("Find Previous", "The previous match", "arrow-up", key(KeyEvent.VK_F3, SHIFT),
                e -> beepUnless(tab.findAgain(false)), null, null);
        if (UiKit.isMac()) {
            extraKeys.add(new Object[] {key(KeyEvent.VK_G, MENU), findNext});
            extraKeys.add(new Object[] {key(KeyEvent.VK_G, MENU | SHIFT), findPrevious});
        }
        goToLine = add("Go to Line…", "Go to a line by its number", "hash", key(KeyEvent.VK_L, MENU),
                e -> tab.goToLineDialog(tab), null, null);
        goToTime = add("Go to Time…", "Go to the first line at or after a time", "clock", key(KeyEvent.VK_L, MENU | SHIFT),
                e -> tab.goToTimeDialog(tab), tab::hasTimes, null);
        nextError = add("Next Error", "The next error line", "circle-alert", key(KeyEvent.VK_F8, 0),
                e -> beepUnless(tab.nextError(true)), null, null);
        previousError = add("Previous Error", "The previous error line", null, key(KeyEvent.VK_F8, SHIFT),
                e -> beepUnless(tab.nextError(false)), null, null);
        filters = add("Filters", "Add or change filters: show, hide or color lines", "filter", null,
                e -> tab.showFilters(), null, null);
        matchingOnly = add("Matching Lines Only", "Only the lines the filters keep", "list-filter",
                key(KeyEvent.VK_H, MENU | SHIFT), e -> tab.setMatchingOnly(!tab.isMatchingOnly()), null,
                tab::isMatchingOnly);
        clearAll = add("Clear All", "Back to the whole log: every filter, the time range and the searches", "x",
                null, e -> tab.clearEverything(), null, null);
        toggleBookmark = add("Toggle Bookmark", "Bookmark the selected line, or remove its bookmark", "bookmark",
                key(KeyEvent.VK_F2, MENU), e -> tab.toggleBookmark(), null, null);
        nextBookmark = add("Next Bookmark", "The next bookmarked line", "chevron-down", key(KeyEvent.VK_F2, 0),
                e -> beepUnless(tab.nextBookmark(true)), () -> tab.bookmarks().size() > 0, null);
        previousBookmark = add("Previous Bookmark", "The previous bookmarked line", "chevron-up",
                key(KeyEvent.VK_F2, SHIFT), e -> beepUnless(tab.nextBookmark(false)),
                () -> tab.bookmarks().size() > 0, null);
        follow = add("Follow (Tail)", "Follow the end of the file as it grows (tail -f)", "arrow-down-to-line",
                key(KeyEvent.VK_T, MENU), e -> tab.setFollow(!tab.isFollow()), null, tab::isFollow);
        reload = add("Reload", "Load what changed in the file on disk", "refresh-cw", key(KeyEvent.VK_F5, 0),
                e -> tab.reload(), null, null);
        wrap = add("Word Wrap", "Wrap long lines", "wrap-text", key(KeyEvent.VK_Z, InputEvent.ALT_DOWN_MASK),
                e -> tab.setWrap(!tab.isWrap()), null, tab::isWrap);
        bottomPanel = add("Bottom Panel", "Show or fold the panel below the log (filters, results…)", "panel-bottom",
                key(KeyEvent.VK_J, MENU), e -> tab.toggleBottom(), null, () -> !tab.isBottomCollapsed());
        split = add("Split", "The same log again beside this one, with the same filters and line", "panel-right",
                key(KeyEvent.VK_BACK_SLASH, MENU), e -> tab.split(), () -> placesCopies, null);
        update();
    }

    private Command add(String name, String tip, String icon, KeyStroke key, Consumer<ActionEvent> run,
                        BooleanSupplier enabled, BooleanSupplier selected) {
        Command c = new Command(name, tip, icon, key, run, enabled, selected);
        all.add(c);
        return c;
    }

    private static KeyStroke key(int code, int modifiers) {
        return KeyStroke.getKeyStroke(code, modifiers);
    }

    private static void beepUnless(boolean ok) {
        if (!ok) {
            Toolkit.getDefaultToolkit().beep();
        }
    }

    /** Brings enabled and on/off states up to date (the viewer calls it as things change). */
    void update() {
        boolean closed = tab.isClosed();
        for (Command c : all) {
            c.update(closed);
        }
    }

    /** Makes the shortcuts work while focus is anywhere inside {@code c}. */
    void bindKeys(JComponent c) {
        InputMap in = c.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        for (Command a : all) {
            KeyStroke k = (KeyStroke) a.getValue(Action.ACCELERATOR_KEY);
            if (k != null) {
                String id = "logsift." + a.getValue(Action.NAME);
                in.put(k, id);
                c.getActionMap().put(id, a);
            }
        }
        for (Object[] extra : extraKeys) {
            Command a = (Command) extra[1];
            String id = "logsift." + a.getValue(Action.NAME);
            in.put((KeyStroke) extra[0], id);
        }
        // split panes inside take F8 (and F6) for moving their divider: the viewer's keys go first
        for (javax.swing.JSplitPane sp : splitPanes(c, new ArrayList<>())) {
            InputMap own = sp.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
            for (KeyStroke k : in.keys() == null ? new KeyStroke[0] : in.keys()) {
                if (own.get(k) != null) {
                    own.put(k, "none");
                }
            }
        }
    }

    private static List<javax.swing.JSplitPane> splitPanes(java.awt.Container c, List<javax.swing.JSplitPane> out) {
        for (java.awt.Component k : c.getComponents()) {
            if (k instanceof javax.swing.JSplitPane sp) {
                out.add(sp);
            }
            if (k instanceof java.awt.Container inner) {
                splitPanes(inner, out);
            }
        }
        return out;
    }

    /** Every action, in menu order. */
    public List<Action> all() {
        return List.copyOf(all);
    }

    /** Opens the find bar (⌘F / Ctrl+F); text selected in the log becomes the search. */
    public Action find() {
        return find;
    }

    /** The next match (F3; also ⌘G on macOS). */
    public Action findNext() {
        return findNext;
    }

    /** The previous match (Shift+F3; also ⇧⌘G on macOS). */
    public Action findPrevious() {
        return findPrevious;
    }

    /** Asks for a line number and goes there (⌘L / Ctrl+L). */
    public Action goToLine() {
        return goToLine;
    }

    /** Asks for a time and goes there (⇧⌘L / Ctrl+Shift+L); enabled when the log has timestamps. */
    public Action goToTime() {
        return goToTime;
    }

    /** F8. */
    public Action nextError() {
        return nextError;
    }

    /** Shift+F8. */
    public Action previousError() {
        return previousError;
    }

    /** Opens the Filters tab below the log. */
    public Action filters() {
        return filters;
    }

    /** On/off: only the lines the filters keep (⇧⌘H / Ctrl+Shift+H). */
    public Action matchingOnly() {
        return matchingOnly;
    }

    /** Back to the whole log: filters, time range, tree and searches go. */
    public Action clearAll() {
        return clearAll;
    }

    /** ⌘F2 / Ctrl+F2. */
    public Action toggleBookmark() {
        return toggleBookmark;
    }

    /** F2; enabled when there are bookmarks. */
    public Action nextBookmark() {
        return nextBookmark;
    }

    /** Shift+F2; enabled when there are bookmarks. */
    public Action previousBookmark() {
        return previousBookmark;
    }

    /** On/off: follow the end of the file as it grows (⌘T / Ctrl+T). */
    public Action follow() {
        return follow;
    }

    /** F5. */
    public Action reload() {
        return reload;
    }

    /** On/off: wrap long lines (⌥Z / Alt+Z). */
    public Action wrap() {
        return wrap;
    }

    /** On/off: the panel below the log (⌘J / Ctrl+J). */
    public Action bottomPanel() {
        return bottomPanel;
    }

    /**
     * The same log again in a second viewer, which the host places ({@link
     * LogViewerHost#placeCopy}) (⌘\ / Ctrl+\). Disabled when the host doesn't place copies.
     */
    public Action split() {
        return split;
    }
}
