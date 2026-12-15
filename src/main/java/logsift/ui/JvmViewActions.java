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
 * A {@link JvmView}'s commands as Swing {@link Action}s, for your menus and toolbar: each has a
 * name, a short description, an icon and, where Logsift has one, its keyboard shortcut. The
 * shortcuts also work while the view has the focus, without being in any menu.
 *
 * <pre>{@code
 * JMenu file = new JMenu("File");
 * file.add(jvm.actions().open());
 * file.add(jvm.actions().saveAs());                 // Shift+Ctrl+S, ⇧⌘S on a Mac
 * toolbar.add(jvm.actions().find());
 * }</pre>
 *
 * Actions that can't do anything now are disabled (Save As… on a GC log or a heap dump, Compare
 * with Another Dump… on anything but a heap dump read, Open… without a chooser, all of them once
 * the view is closed).
 */
public final class JvmViewActions {
    private static final int MENU = UiKit.menuMask();
    private static final int SHIFT = InputEvent.SHIFT_DOWN_MASK;

    /** An action, with what makes it enabled. */
    private static final class Command extends AbstractAction {
        private final transient Runnable run;
        private final transient BooleanSupplier enabled;

        Command(String name, String tip, String icon, KeyStroke key, Runnable run, BooleanSupplier enabled) {
            super(name);
            this.run = run;
            this.enabled = enabled;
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
        }
    }

    private final JvmFileView view;
    private final List<Command> all = new ArrayList<>();
    private final Command open;
    private final Command find;
    private final Command saveAs;
    private final Command compareWithAnotherDump;
    private final Command threadsInDump;

    JvmViewActions(JvmFileView view) {
        this.view = view;
        open = add("Open…", "Open a thread dump, a GC log, a profile or a heap dump", "folder-open", null,
                view::openDialog, view::hasChooser);
        find = add("Find…", "Search what is shown: threads' names and stacks, a profile's methods, a heap dump's classes",
                "search", key(KeyEvent.VK_F, MENU), () -> beepUnless(view.focusFind()), view::canFind);
        saveAs = add("Save As…", "Save the thread dumps as text, or the profile as collapsed stacks", "save",
                key(KeyEvent.VK_S, MENU | SHIFT), view::saveDialog, view::canSave);
        compareWithAnotherDump = add("Compare with Another Dump…",
                "What grew between an earlier dump of the same program and this one, and what holds the growth",
                "git-compare", null, view::compareDialog, view::canCompareDumps);
        threadsInDump = add("Threads in the Dump", "The threads in the heap dump, with their stacks, as thread dumps",
                "cpu", null, view::showDumpThreads, view::canShowDumpThreads);
        update();
    }

    private Command add(String name, String tip, String icon, KeyStroke key, Runnable run, BooleanSupplier enabled) {
        Command c = new Command(name, tip, icon, key, run, enabled);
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

    /** Brings enabled states up to date (the view calls it as things change). */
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
                String id = "logsift.jvm." + a.getValue(Action.NAME);
                in.put(k, id);
                c.getActionMap().put(id, a);
            }
        }
    }

    /** Every action, in menu order. */
    public List<Action> all() {
        return List.copyOf(all);
    }

    /** Another file, chosen by the person, in place of what is shown; disabled without a chooser. */
    public Action open() {
        return open;
    }

    /** ⌘F / Ctrl+F: the focus in the view's own search (threads, a profile, a heap dump's classes). */
    public Action find() {
        return find;
    }

    /** Shift+Ctrl+S (⇧⌘S on a Mac): thread dumps or a profile saved as text, to a file the person chooses. */
    public Action saveAs() {
        return saveAs;
    }

    /** A heap dump compared with an earlier one of the same program, chosen by the person. */
    public Action compareWithAnotherDump() {
        return compareWithAnotherDump;
    }

    /** A heap dump's threads, to your host's {@link JvmViewHost#showThreads}; disabled without it. */
    public Action threadsInDump() {
        return threadsInDump;
    }
}
