package logsift.ui;

import java.awt.BorderLayout;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import logsift.embed.LogsiftTools;

/**
 * Logsift's assistant as a Swing component, for a program of your own: a chat beside your logs
 * where GitHub Copilot or Claude Code answers with Logsift's tools, citing lines that are one
 * click away, with its chats, their history and search, its costs and its audit, as in Logsift's
 * window. Logsift's window uses the same component.
 *
 * <pre>{@code
 * LogsiftContext logsift = LogsiftContext.of(myAppFolder.resolve("logsift"));   // once
 * LogsiftTools tools = LogsiftTools.builder().home(logsift.home()).build();     // once
 * viewer.shareWith(tools);                                                        // each log it may read
 * AssistantView assistant = AssistantView.builder(logsift).tools(tools).host(myHost).build();
 * frame.add(assistant, BorderLayout.EAST);
 * ...
 * assistant.close();                       // when it goes: stops its answer, lets the assistant's program go
 * }</pre>
 *
 * <p>Call it on the Swing thread. It connects to the assistant the first time it is shown (a
 * view never shown costs nothing), and asks the model only when the person asks a question. What
 * it keeps (chats, its settings, the audit) goes to its {@link LogsiftContext}'s folder; the
 * assistant's sign-in is the person's own (see {@link Builder#copilotHome}). It paints with the
 * look and feel of your program (it never sets one).
 */
public abstract sealed class AssistantView extends JPanel permits ChatPanel {

    /** Who may answer. */
    public enum Engine {
        /**
         * GitHub Copilot, through the Copilot runtime that comes with Logsift: nothing to install.
         * The person's Copilot subscription pays.
         */
        COPILOT,
        /**
         * Claude Code: the person's own {@code claude} program on this computer, signed in with
         * {@code claude auth login}. Their Claude subscription (or Console account) pays.
         */
        CLAUDE;

        String key() {
            return this == CLAUDE ? logsift.chat.ChatSettings.CLAUDE : logsift.chat.ChatSettings.COPILOT;
        }
    }

    /** Where the assistant is, for {@link AssistantViewHost#placement()} and its move button. */
    public enum Placement {
        /** A tab (or a large panel) of its own: its chats at the left when there is room. */
        TAB,
        /** Beside a log: the conversation only. */
        SIDE,
        /** A window of its own. */
        WINDOW;

        logsift.chat.ChatInstructions.Where where() {
            return switch (this) {
                case TAB -> logsift.chat.ChatInstructions.Where.TAB;
                case SIDE -> logsift.chat.ChatInstructions.Where.SIDE;
                case WINDOW -> logsift.chat.ChatInstructions.Where.WINDOW;
            };
        }

        static Placement of(logsift.chat.ChatInstructions.Where w) {
            return switch (w) {
                case TAB -> TAB;
                case SIDE -> SIDE;
                case WINDOW -> WINDOW;
            };
        }
    }

    /** Hears what happens in an assistant (on the Swing thread). */
    public interface Listener {
        /** It started answering (true) or is done (false). */
        default void answering(AssistantView view, boolean answering) {}

        /** It connected and someone is signed in (true), or it can't answer now (false). */
        default void readyChanged(AssistantView view, boolean ready) {}

        /** The view was closed. */
        default void closed(AssistantView view) {}
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    AssistantView() {
        super(new BorderLayout());
    }

    // ---------------------------------------------------------------- making one

    /**
     * Builds an assistant that keeps its chats and settings in {@code context}. With {@link
     * LogsiftContext#standard()} it is Logsift's own assistant: the Logsift app's chats and
     * settings, which then also decide who answers and where Copilot is signed in.
     */
    public static Builder builder(LogsiftContext context) {
        return new Builder(Objects.requireNonNull(context, "context"));
    }

    /** Builds an {@link AssistantView}. */
    public static final class Builder {
        private final LogsiftContext context;
        private LogsiftTools tools;
        private AssistantViewHost host = new AssistantViewHost() {};
        private final Set<Engine> engines = EnumSet.allOf(Engine.class);
        private LogsiftTools.Approver approver;
        private Path copilotHome;

        private Builder(LogsiftContext context) {
            this.context = context;
        }

        /**
         * The tools the assistant answers with (required): the same instance your viewers are
         * shared with ({@code viewer.shareWith(tools)}), so it reads the logs on screen. Their
         * folders, masking and whether changes are allowed hold for the assistant too.
         */
        public Builder tools(LogsiftTools tools) {
            this.tools = Objects.requireNonNull(tools, "tools");
            return this;
        }

        /** What the assistant asks of your program (default: nothing; those features are not offered). */
        public Builder host(AssistantViewHost host) {
            this.host = Objects.requireNonNull(host, "host");
            return this;
        }

        /**
         * Who may answer (default: both, the person chooses in its settings, Copilot first). With
         * one, its settings don't offer the other.
         */
        public Builder engines(Engine... allowed) {
            if (allowed.length == 0) {
                throw new IllegalArgumentException("At least one engine");
            }
            engines.clear();
            engines.addAll(List.of(allowed));
            return this;
        }

        /**
         * Who to ask before the assistant touches a running program (thread dump, heap dump…) or
         * changes something. Default: it asks in the chat, above the question box, as in Logsift.
         * Files it wasn't given are always asked about in the chat (when its settings say so).
         */
        public Builder approver(LogsiftTools.Approver approver) {
            this.approver = approver;
            return this;
        }

        /**
         * A folder for Copilot's own files, its sign-in among them, to keep this program's sign-in
         * apart from the person's own ({@code ~/.copilot}, as Copilot's program and Logsift use):
         * the person then signs in once, from the chat. Default: the person's own. Claude Code is
         * always signed in as its own program is.
         */
        public Builder copilotHome(Path folder) {
            this.copilotHome = folder == null ? null : folder.toAbsolutePath().normalize();
            return this;
        }

        /** Makes the view, on the Swing thread. It connects the first time it is shown. */
        public AssistantView build() {
            if (!SwingUtilities.isEventDispatchThread()) {
                throw new IllegalStateException("Make an AssistantView on the Swing thread");
            }
            if (tools == null) {
                throw new IllegalStateException("An assistant needs its tools: builder(context).tools(tools)");
            }
            String only = engines.size() == 1 ? engines.iterator().next().key() : null;
            Path cop = copilotHome;
            logsift.chat.ChatService service = context.chat(home -> logsift.chat.ChatService.open(home, only, cop));
            AssistantHostAdapter adapter = new AssistantHostAdapter(host, context, service,
                    logsift.embed.Internal.workspace(tools), approver);
            ChatPanel panel = new ChatPanel(adapter, service, context);
            adapter.attach(panel);
            return panel;
        }
    }

    // ---------------------------------------------------------------- using it

    /** Where it keeps its chats and settings. */
    public abstract LogsiftContext context();

    /** Its commands as Swing actions, for your menus and toolbar. */
    public abstract AssistantViewActions actions();

    /**
     * Asks {@code question} now, as if typed and sent, with the log shown and the lines chosen.
     * When it can't answer now (not connected yet, not signed in, answering), the question waits
     * in the box instead. True when asked.
     */
    public abstract boolean ask(String question);

    /** Puts a question in the box for the person to finish and send ("Ask about these lines"). */
    public abstract void prefill(String question);

    /** Puts the focus in the question box. */
    public abstract void focusInput();

    /**
     * Adds a picture to the next question, as if the person pasted it: shown above the box with ×
     * to take it out, made smaller when big, and sent with the question to a model that sees
     * pictures. Nothing is sent until the person asks. Safe from any thread.
     *
     * @param image the picture (a screenshot of your program, say)
     * @param name  its name for people, or null
     */
    public abstract void addImage(java.awt.Image image, String name);

    /** A new chat (the one shown is kept with the others). Not while it answers. */
    public abstract void newChat();

    /** Stops the answer under way. */
    public abstract void stop();

    /** Whether it is connected and signed in, so it can answer. */
    public abstract boolean isReady();

    /** Whether it is answering now. */
    public abstract boolean isAnswering();

    /** Who answers: "GitHub Copilot" or "Claude Code". */
    public abstract String engineName();

    public void addListener(Listener l) {
        listeners.add(Objects.requireNonNull(l, "listener"));
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Whether {@link #close()} was called. */
    public abstract boolean isClosed();

    /**
     * Closes the assistant: stops the answer under way and its timers, and (with the last view of
     * its context) lets the assistant's program go and closes its chats. They are kept for the
     * next time.
     */
    public abstract void close();

    // ---------------------------------------------------------------- for the package

    void fireAnswering(boolean on) {
        for (Listener l : listeners) {
            l.answering(this, on);
        }
    }

    void fireReady(boolean ready) {
        for (Listener l : listeners) {
            l.readyChanged(this, ready);
        }
    }

    void fireClosed() {
        for (Listener l : listeners) {
            l.closed(this);
        }
    }
}
