package logsift.ui;

import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.KeyStroke;

/**
 * An {@link AssistantView}'s commands as Swing {@link Action}s, for your menus and toolbar: each
 * has a name, a short description and an icon. Actions that can't do anything now are disabled
 * (Ask without a question or while answering, Stop when it isn't, all of them once the view is
 * closed). Only Bigger Text and Smaller Text have keys (⌘= and ⌘- / Ctrl+= and Ctrl+-), which work
 * while the focus is in the assistant; give the others yours with {@code putValue(Action.ACCELERATOR_KEY, …)}.
 *
 * <pre>{@code
 * JMenu ai = new JMenu("Assistant");
 * ai.add(assistant.actions().focusInput());
 * ai.add(assistant.actions().newChat());
 * ai.add(assistant.actions().stop());
 * }</pre>
 */
public final class AssistantViewActions {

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

    private final ChatPanel panel;
    private final List<Command> all = new ArrayList<>();
    private final Command ask;
    private final Command stop;
    private final Command newChat;
    private final Command chats;
    private final Command focusInput;
    private final Command settings;
    private final Command audit;
    private final Command biggerText;
    private final Command smallerText;

    AssistantViewActions(ChatPanel panel) {
        this.panel = panel;
        int menu = UiKit.menuMask();
        ask = add("Ask", "Send the question in the box", "send", null, panel::sendForActions,
                () -> panel.isReady() && !panel.isAnswering() && panel.hasQuestion());
        stop = add("Stop", "Stop the answer under way", "square", null, panel::stop, panel::isAnswering);
        newChat = add("New Chat", "A new chat (this one is kept with the others)", "square-pen", null, panel::newChat,
                () -> !panel.isAnswering());
        chats = add("Chats", "Every chat, and search them", "history", null, panel::showChats, null);
        focusInput = add("Ask the Assistant…", "Put the focus in the question box", "sparkles", null,
                panel::focusInput, null);
        settings = add("Assistant Settings…", "Who answers, what it's told, the audit", "settings", null,
                panel::openSettingsForActions, null);
        audit = add("Assistant Audit", "Every question, what it took and what looks wrong", "clipboard-list", null,
                panel::openAudit, null);
        biggerText = add("Bigger Text", "The assistant's text one point bigger", null,
                KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, menu), () -> panel.stepText(1), null);
        smallerText = add("Smaller Text", "The assistant's text one point smaller", null,
                KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, menu), () -> panel.stepText(-1), null);
        update();
    }

    private Command add(String name, String tip, String icon, KeyStroke key, Runnable run, BooleanSupplier enabled) {
        Command c = new Command(name, tip, icon, key, run, enabled);
        all.add(c);
        return c;
    }

    /** Brings enabled states up to date (the view calls it as things change). */
    void update() {
        boolean closed = panel.isClosed();
        for (Command c : all) {
            c.update(closed);
        }
    }

    /** Every action, in menu order. */
    public List<Action> all() {
        return List.copyOf(all);
    }

    /** Sends the question in the box; enabled when there is one and it can answer. */
    public Action ask() {
        return ask;
    }

    /** Stops the answer under way; enabled while it answers. */
    public Action stop() {
        return stop;
    }

    /** A new chat; disabled while it answers. */
    public Action newChat() {
        return newChat;
    }

    /** Every chat, and a search through them. */
    public Action chats() {
        return chats;
    }

    /** The focus in the question box (Logsift's window has ⌘I / Ctrl+I for it). */
    public Action focusInput() {
        return focusInput;
    }

    /** The assistant's settings: yours ({@link AssistantViewHost#showSettings}) or Logsift's. */
    public Action settings() {
        return settings;
    }

    /** The audit: every question asked, what it took, what looks wrong. Costs no tokens. */
    public Action audit() {
        return audit;
    }

    /** ⌘= / Ctrl+=: the assistant's text bigger, apart from the logs' (kept for next time). */
    public Action biggerText() {
        return biggerText;
    }

    /** ⌘- / Ctrl+-: the assistant's text smaller. */
    public Action smallerText() {
        return smallerText;
    }
}
