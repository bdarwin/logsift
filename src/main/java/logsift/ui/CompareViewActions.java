package logsift.ui;

import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.KeyStroke;

/**
 * A {@link CompareView}'s commands as Swing {@link Action}s, for your menus and toolbar: each has
 * a name, a short description, an icon and Logsift's keyboard shortcut. The shortcuts also work
 * while the view has the focus, without being in any menu. Choose Files keeps {@link
 * Action#SELECTED_KEY} up to date, so a {@code JCheckBoxMenuItem} or {@code JToggleButton} made
 * from it shows whether the file browsers are shown.
 *
 * <pre>{@code
 * JMenu go = new JMenu("Go");
 * go.add(compare.actions().nextDifference());       // F7
 * go.add(compare.actions().previousDifference());   // Shift+F7
 * toolbar.add(compare.actions().find());
 * }</pre>
 *
 * Actions that can't do anything now are disabled (Find Next in a table or folder comparison,
 * Next Difference in a folder comparison, all of them before the first comparison and once the
 * view is closed).
 */
public final class CompareViewActions {
    private static final int MENU = UiKit.menuMask();
    private static final int SHIFT = InputEvent.SHIFT_DOWN_MASK;

    /** An action, with what makes it enabled and (for an on/off one) its state. */
    private static final class Command extends AbstractAction {
        private final transient Runnable run;
        private final transient BooleanSupplier enabled;
        private final transient BooleanSupplier selected;

        Command(String name, String tip, String icon, KeyStroke key, Runnable run, BooleanSupplier enabled,
                BooleanSupplier selected) {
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
                run.run();
            }
        }

        void update(boolean closed) {
            setEnabled(!closed && (enabled == null || enabled.getAsBoolean()));
            if (selected != null) {
                putValue(SELECTED_KEY, !closed && selected.getAsBoolean());
            }
        }
    }

    private final FileCompareTab view;
    private final List<Command> all = new ArrayList<>();
    private final Command find;
    private final Command findNext;
    private final Command findPrevious;
    private final Command nextDifference;
    private final Command previousDifference;
    private final Command chooseFiles;
    /** Second shortcuts (macOS: ⌘G and ⇧⌘G for Find Next and Previous). */
    private final List<Object[]> extraKeys = new ArrayList<>();

    CompareViewActions(FileCompareTab view) {
        this.view = view;
        BooleanSupplier comparing = () -> view.kind() != CompareView.Kind.NONE;
        BooleanSupplier text = () -> view.kind() == CompareView.Kind.TEXT;
        BooleanSupplier changes = () -> view.kind() == CompareView.Kind.TEXT || view.kind() == CompareView.Kind.TABLE;
        find = add("Find…", "Search the comparison: a text's lines, a table's results, a folder's names", "search",
                key(KeyEvent.VK_F, MENU), () -> beepUnless(view.focusFind()), comparing, null);
        findNext = add("Find Next", "The next match of the text comparison's find", "arrow-down",
                key(KeyEvent.VK_F3, 0), () -> beepUnless(view.findNext(true)), text, null);
        findPrevious = add("Find Previous", "The previous match", "arrow-up", key(KeyEvent.VK_F3, SHIFT),
                () -> beepUnless(view.findNext(false)), text, null);
        if (UiKit.isMac()) {
            extraKeys.add(new Object[] {key(KeyEvent.VK_G, MENU), findNext});
            extraKeys.add(new Object[] {key(KeyEvent.VK_G, MENU | SHIFT), findPrevious});
        }
        nextDifference = add("Next Difference", "The next change, added or removed line or row", "chevron-down",
                key(KeyEvent.VK_F7, 0), () -> beepUnless(view.nextDifference(true)), changes, null);
        previousDifference = add("Previous Difference", "The previous difference", "chevron-up",
                key(KeyEvent.VK_F7, SHIFT), () -> beepUnless(view.nextDifference(false)), changes, null);
        chooseFiles = add("Choose Files", "Choose other files: a file browser for each side, in the comparison's place",
                "folder-open", null, () -> view.showChooser(!view.isChooserShown()),
                () -> view.hasChooser() && view.kind() != CompareView.Kind.NONE, view::isChooserShown);
        update();
    }

    private Command add(String name, String tip, String icon, KeyStroke key, Runnable run, BooleanSupplier enabled,
                        BooleanSupplier selected) {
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

    /** Brings enabled and on/off states up to date (the view calls it as things change). */
    void update() {
        boolean closed = view.isClosed();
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
                String id = "logsift.compare." + a.getValue(Action.NAME);
                in.put(k, id);
                c.getActionMap().put(id, a);
            }
        }
        for (Object[] extra : extraKeys) {
            Command a = (Command) extra[1];
            in.put((KeyStroke) extra[0], "logsift.compare." + a.getValue(Action.NAME));
        }
    }

    /** Every action, in menu order. */
    public List<Action> all() {
        return List.copyOf(all);
    }

    /** ⌘F / Ctrl+F: the focus in the comparison's own search. */
    public Action find() {
        return find;
    }

    /** F3 (and ⌘G on a Mac): a text comparison's next match. */
    public Action findNext() {
        return findNext;
    }

    /** Shift+F3 (and ⇧⌘G on a Mac): the previous match. */
    public Action findPrevious() {
        return findPrevious;
    }

    /** F7: the next difference of a text or table comparison. */
    public Action nextDifference() {
        return nextDifference;
    }

    /** Shift+F7: the previous difference. */
    public Action previousDifference() {
        return previousDifference;
    }

    /** The file browsers in the comparison's place, or the comparison again; disabled without a chooser. */
    public Action chooseFiles() {
        return chooseFiles;
    }
}
