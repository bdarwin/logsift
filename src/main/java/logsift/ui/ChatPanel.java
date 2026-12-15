package logsift.ui;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import logsift.chat.ChatEngine;
import logsift.chat.ChatInfo;
import logsift.chat.ChatMessage;
import logsift.chat.ChatService;
import logsift.chat.ChatSession;
import logsift.chat.ChatStore;
import logsift.chat.ChatTools;

/**
 * The assistant beside the logs: ask about what's open, and GitHub Copilot answers with
 * Logsift's own tools, citing lines that are one click away. The model is chosen here, what each
 * answer cost is shown with it, and what's left of the allowance is always in view. Every chat
 * is kept, scrolls back as far as it goes, and can be searched.
 */
final class ChatPanel extends AssistantView {

    /** Features of Logsift's window a host may not have ({@link Host#offers}). */
    static final String MOVE = "move";
    static final String CLOSE = "close";
    static final String LOCATIONS = "locations";
    static final String GC_CHARTS = "gcCharts";
    static final String OPEN_FILE = "openFile";

    /** What the window gives the assistant. */
    interface Host {
        /** The logs open in the window, the one shown first. */
        List<OpenLog> openLogs();

        /** The lines chosen in the shown log (1-based, first and last), or null. */
        long[] chosenLines();

        void showLines(String handle, long from, long to);

        /**
         * Shows lines of a log by the file the chat says its handle meant ({@code file}, null if
         * it doesn't say): that file's tab, opened again if need be; else as {@link #showLines}.
         */
        default void showLines(String handle, String file, long from, long to) {
            showLines(handle, from, to);
        }

        /** The GC charts of a log (Analyze GC), by its handle or the file the chat says it was. */
        default void gcCharts(String handle, String file) {
        }

        /** A heap dump the assistant explained, in a Heap Dump tab. */
        default void openHeapDump(java.nio.file.Path file) {
        }

        void find(String handle, String text);

        void query(String handle, String sql);

        logsift.agent.Workspace workspace();

        logsift.agent.LogCatalog catalog();

        void closeChat();

        /** Shows the assistant (its tab, its window) and brings it forward. */
        default void showChat() {
        }

        /** Where the chat is: a tab of its own, beside the logs, or its own window. */
        default logsift.chat.ChatInstructions.Where where() {
            return logsift.chat.ChatInstructions.Where.SIDE;
        }

        /** Moves the chat there, and remembers it. */
        default void moveChat(logsift.chat.ChatInstructions.Where to) {
        }

        /** Opens Settings → Assistant. */
        default void openSettings() {
        }

        /** Opens Log Locations for Agents. */
        default void openLocations() {
        }

        /** Opens a file in a tab of its own, at a line (1-based; 0: where it opens). */
        default void openFile(java.nio.file.Path file, long line) {
        }

        /** Whether the assistant is in another program (its tools, gate and settings), not Logsift's window. */
        default boolean embedded() {
            return false;
        }

        /** Whether one of the window's features is there: {@link #MOVE}, {@link #CLOSE}, {@link #LOCATIONS}… */
        default boolean offers(String feature) {
            return true;
        }

        /** Whether the first of {@link #openLogs} is the one shown (else they are only open). */
        default boolean knowsShown() {
            return true;
        }

        /** Files opened lately, offered after the open logs for @. */
        default List<Path> recentFiles() {
            return AppState.recentFiles();
        }

        /** The gate for the assistant's own calls in a program's tools ({@link #embedded}). */
        default logsift.agent.Workspace.Gate gate(logsift.agent.Workspace.Gate chat) {
            return chat;
        }

        /** An answer is done (the chat's title). */
        default void answered(String chat) {
        }

        /** The panel was closed. */
        default void closed() {
        }
    }

    /**
     * A log open in the window, as the assistant knows it.
     *
     * @param handle its handle ({@code log:1})
     * @param name   its file's name
     * @param where  its path or address
     * @param lines  how many lines
     * @param table  whether it's a table (CSV)
     */
    record OpenLog(String handle, String name, String where, long lines, boolean table) {}

    private final Host host;
    private final ChatService service;
    private final ChatStore store;
    private final ChatTranscript transcript;
    /** What the chat's entries do when clicked. */
    private final ChatTranscript.Actions transcriptActions;
    private final JLabel title = new JLabel("New chat");
    /** The assistant is new: a pill beside the chat's name says so. */
    private final JLabel beta = betaPill();
    private final JLabel status = new JLabel(" ");
    private final JLabel credits = new JLabel(" ");
    private final JTextArea input = new JTextArea(3, 20);
    private final JButton send = new JButton(Icons.of("send"));
    private final JComboBox<ChatEngine.Model> model = new JComboBox<>();
    private final JComboBox<String> effort = new JComboBox<>();
    private final JPanel chips = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 2));
    /** Pictures pasted or dropped, to go with the next question. */
    private final List<logsift.chat.ChatImage> images = new ArrayList<>();
    private final JPanel imageChips = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 4));
    /** Why a picture wasn't added, or why the question can't go with its pictures. */
    private final JLabel imageNote = new JLabel();
    /** Pictures are read and made smaller here, not on the window's thread. */
    private final java.util.concurrent.ExecutorService imageWork = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "logsift-chat-images");
        t.setDaemon(true);
        return t;
    });
    /** Pictures being read now (they count toward the most a question takes). */
    private int imagesComing;
    private final JButton newer = new JButton("Newest ↓");
    /** While it answers: a turning ring, what it's doing and for how long. */
    private final ChatWorking working = new ChatWorking();
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JPanel message = new JPanel(new BorderLayout());
    private final JPanel suggestions = AssistantPanel.column();
    private final ChatHistory history;
    /** Every chat at the left, as chat apps have it (in a tab of its own: there's room). */
    private final ChatHistory sidebar;
    private final JPanel sidebarBox = new JPanel(new BorderLayout());
    /** The longest answer a tool gives the assistant: shorter than for coding agents, to spend less. */
    static final int ANSWER_CAP = 8_000;
    /** Asks before it reads what the person didn't open or name. */
    private final ChatGate gate;
    /** Files named with @. */
    private ChatMentions mentions;
    /** The chat asked in, for the tools' threads. */
    private volatile String chatNow;
    /** What it can do, at the right (in a tab of its own). */
    private final ChatSkills skills;
    /** The chats and the skills, folded: a strip with a button to open them again. */
    private final JPanel chatsStrip = new JPanel();
    private final JPanel skillsStrip = new JPanel();
    private final JButton skillsButton = toolButton("book-open", "Show or hide the skills: what the assistant can do", null);
    /** The panels' choices: Logsift's own node for Logsift's window, a program's in its context. */
    private final java.util.prefs.Preferences prefs;
    private final LogsiftContext context;
    private final AssistantViewActions actions;
    private final Timer contextTimer;

    private ChatService.State state;
    private ChatSession session;
    private ChatInfo chat;
    private boolean busy;
    private boolean sendShown = true;
    private boolean chooseSilently;
    /** The context the person took away from the next question (by its chip). */
    private boolean dropLog;
    private boolean dropLines;
    private String lastContextKey = "";

    ChatPanel(Host host, ChatService service) {
        this(host, service, LogsiftContext.standard());
    }

    ChatPanel(Host host, ChatService service, LogsiftContext context) {
        this.host = host;
        this.service = service;
        this.context = context;
        this.prefs = context.chatPrefs();
        this.store = service.store();
        setPreferredSize(new Dimension(420, 600));
        setMinimumSize(new Dimension(280, 200));
        setBackground(Theme.color("Logsift.panel", Theme.background()));

        transcriptActions = new ChatTranscript.Actions() {
            @Override
            public void link(ChatMessage from, String href) {
                openLink(from, href);
            }

            @Override
            public void action(ChatMessage tool, String what) {
                toolAction(tool, what);
            }

            @Override
            public JComponent inline(ChatMessage tool) {
                return inlineFor(tool);
            }

            @Override
            public boolean judges() {
                return true;
            }

            @Override
            public boolean offers(String action) {
                return switch (action) {
                    case ChatEntryView.SHOW_GC -> host.offers(GC_CHARTS);
                    case ChatEntryView.OPEN_HEAP -> host.offers(OPEN_FILE);
                    default -> true;
                };
            }

            @Override
            public int verdict(ChatMessage answer) {
                long q = store.questionOf(answer.chat(), answer.seq());
                return q == 0 ? 0 : store.turn(answer.chat(), q).rating();
            }

            @Override
            public int judge(ChatMessage answer, int verdict, java.awt.Component from) {
                return ChatPanel.this.judge(answer, verdict, from);
            }

            @Override
            public List<logsift.chat.ChatImage> images(ChatMessage question) {
                return store.images(question);
            }
        };
        transcript = new ChatTranscript(store, transcriptActions);
        transcript.onEndChanged(atEnd -> newer.setVisible(!atEnd));
        gate = new ChatGate(() -> chatNow, () -> service.options().askFiles(), words -> {
            String id = chatNow;
            if (id != null) {
                ChatMessage n = store.append(ChatMessage.note(id, words));
                SwingUtilities.invokeLater(() -> transcript.changed(n, true));
            }
        }, this::engineName);
        history = new ChatHistory(store, new ChatHistory.Host() {
            @Override
            public void open(String chatId, long seq) {
                openChat(chatId, seq);
            }

            @Override
            public void deleted(String chatId) {
                if (chat != null && chat.id().equals(chatId)) {
                    newChat();
                }
            }

            @Override
            public void back() {
                showCard("chat");
            }
        });
        sidebar = new ChatHistory(store, new ChatHistory.Host() {
            @Override
            public void open(String chatId, long seq) {
                openChat(chatId, seq);
            }

            @Override
            public void deleted(String chatId) {
                if (chat != null && chat.id().equals(chatId)) {
                    newChat();
                }
            }

            @Override
            public void back() {
            }

            @Override
            public void newChat() {
                ChatPanel.this.newChat();
            }

            @Override
            public void collapse() {
                prefs.putBoolean("sidebar", false);
                showSidebar();
            }
        }, true);
        sidebarBox.add(sidebar, BorderLayout.CENTER);
        sidebarBox.setPreferredSize(new Dimension(250, 100));
        sidebarBox.setMinimumSize(new Dimension(180, 100));
        sidebarBox.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.uiColor("Separator.foreground", Color.LIGHT_GRAY)));

        JPanel main = new JPanel(new BorderLayout());
        main.setOpaque(false);
        skills = new ChatSkills(logsift.agent.LogTools.all(), this::prefill, () -> {
            prefs.putBoolean("skills", false);
            showSidebar();
        });
        JPanel right = new JPanel(new BorderLayout());
        right.setOpaque(false);
        right.add(skills, BorderLayout.CENTER);
        right.add(skillsStrip, BorderLayout.EAST);
        add(right, BorderLayout.EAST);
        JPanel left = new JPanel(new BorderLayout());
        left.setOpaque(false);
        left.add(sidebarBox, BorderLayout.CENTER);
        left.add(chatsStrip, BorderLayout.WEST);
        add(left, BorderLayout.WEST);
        strip(chatsStrip, true, "panel-left-open", "history", "Show the chats", () -> {
            prefs.putBoolean("sidebar", true);
            showSidebar();
        });
        strip(skillsStrip, false, "panel-right-open", "book-open", "Show the skills", () -> {
            prefs.putBoolean("skills", true);
            showSidebar();
        });
        add(main, BorderLayout.CENTER);
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                if (room() != roomShown) {
                    showSidebar();
                }
            }
        });
        main.add(header(), BorderLayout.NORTH);
        JPanel chatCard = new JPanel(new BorderLayout());
        chatCard.setOpaque(false);
        javax.swing.JLayeredPane layered = new javax.swing.JLayeredPane() {
            @Override
            public void doLayout() {
                for (Component c : getComponents()) {
                    if (c == newer) {
                        Dimension d = newer.getPreferredSize();
                        c.setBounds((getWidth() - d.width) / 2, getHeight() - d.height - 8, d.width, d.height);
                    } else {
                        c.setBounds(0, 0, getWidth(), getHeight());
                    }
                }
            }
        };
        layered.add(transcript.scrollPane(), javax.swing.JLayeredPane.DEFAULT_LAYER);
        newer.setVisible(false);
        newer.putClientProperty("JButton.buttonType", "roundRect");
        newer.addActionListener(e -> transcript.jumpToEnd());
        layered.add(newer, javax.swing.JLayeredPane.PALETTE_LAYER);
        chatCard.add(layered, BorderLayout.CENTER);
        chatCard.add(working, BorderLayout.SOUTH);
        center.add(chatCard, "chat");
        center.add(suggestionsCard(), "empty");
        center.add(message, "message");
        center.add(history, "history");
        main.add(center, BorderLayout.CENTER);
        main.add(composer(), BorderLayout.SOUTH);
        showSidebar();

        String problem = service.storeProblem();
        showMessage("Connecting to " + engineName() + "…", null);
        if (problem != null) {
            status.setText(problem);
        }
        contextTimer = new Timer(700, e -> refreshContext());
        contextTimer.start();
        // Copilot starts the first time the chat is seen: a tab in the background costs nothing
        service.onEngineChanged(engineChanged);
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                connect();
            }
        });
        // the assistant's own text size (⌘+ / ⌘- in it, Settings → Assistant), apart from the logs'
        ChatFonts.follow(this, service);
        actions = new AssistantViewActions(this);
        if (host.embedded()) {
            // Logsift's window has these keys itself; in another program they work inside the assistant
            for (javax.swing.Action a : List.of(actions.biggerText(), actions.smallerText())) {
                KeyStroke k = (KeyStroke) a.getValue(javax.swing.Action.ACCELERATOR_KEY);
                getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(k, a.getValue(javax.swing.Action.NAME));
                getActionMap().put(a.getValue(javax.swing.Action.NAME), a);
            }
        }
    }

    private boolean connecting;

    /** Another assistant was chosen: the chat goes on with it (told what was said, if it must start again). */
    private final Runnable engineChanged = () -> SwingUtilities.invokeLater(this::otherEngine);

    private void otherEngine() {
        if (session != null) {
            session.close();
            session = null;
        }
        if (!connecting) {
            return; // never shown yet: it connects when it is
        }
        showMessage("Connecting to " + engineName() + "…", null);
        service.state().thenAccept(st -> SwingUtilities.invokeLater(() -> connected(st)));
    }

    /** Starts Copilot, once (the first time the chat is shown). */
    void connect() {
        if (connecting) {
            return;
        }
        connecting = true;
        service.state().thenAccept(s -> SwingUtilities.invokeLater(() -> connected(s)));
    }

    // ---------------------------------------------------------------- parts

    static final String BETA_TIP = "The assistant is in beta: what works and what doesn't helps. "
            + "Help → Report a Bug or Suggest a Feature…";

    private static JLabel betaPill() {
        JLabel b = new JLabel("BETA");
        b.setName("beta");
        b.setFont(b.getFont().deriveFont(Font.BOLD, b.getFont().getSize2D() - 2f));
        b.setForeground(ChatColors.accent());
        b.setBorder(BorderFactory.createCompoundBorder(
                new javax.swing.border.LineBorder(ChatColors.accent(), 1, true),
                BorderFactory.createEmptyBorder(0, 5, 0, 5)));
        b.setToolTipText(BETA_TIP);
        return b;
    }

    JLabel betaForTest() {
        return beta;
    }

    private JComponent header() {
        JPanel h = new JPanel(new BorderLayout(6, 2));
        h.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.uiColor("Separator.foreground", Color.LIGHT_GRAY)),
                BorderFactory.createEmptyBorder(6, 10, 6, 6)));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        title.setIcon(Icons.of("sparkles", ChatColors.accent(), 16));
        title.setToolTipText("Double-click to rename this chat");
        title.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    rename();
                }
            }
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(historyButton);
        historyButton.addActionListener(e -> showHistory());
        buttons.add(skillsButton);
        skillsButton.addActionListener(e -> {
            prefs.putBoolean("skills", !skills.isVisible());
            showSidebar();
        });
        buttons.add(toolButton("square-pen", "New chat", e -> newChat()));
        move.putClientProperty("JButton.buttonType", "toolBarButton");
        move.setFocusable(false);
        move.addActionListener(e -> {
            javax.swing.JPopupMenu m = moveMenu();
            m.show(move, move.getWidth() - m.getPreferredSize().width, move.getHeight());
        });
        move.setVisible(host.offers(MOVE));
        buttons.add(move);
        buttons.add(toolButton("clipboard-list", "Audit: every question, what it took and what looks wrong",
                e -> openAudit()));
        buttons.add(toolButton("settings", host.embedded() ? "The assistant's settings: who answers, and what it's told"
                : "Settings → Assistant: where it opens, and what it's told", e -> host.openSettings()));
        JButton x = toolButton("x", host.embedded() ? "Close" : "Close (" + (UiKit.isMac() ? "⌘I" : "Ctrl+I") + ")",
                e -> host.closeChat());
        x.setName("closeChat");
        x.setVisible(host.offers(CLOSE));
        buttons.add(x);
        placed();
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        JPanel named = new JPanel(new BorderLayout(6, 0));
        named.setOpaque(false);
        named.add(beta, BorderLayout.WEST);
        named.add(title, BorderLayout.CENTER);
        top.add(named, BorderLayout.CENTER);
        top.add(buttons, BorderLayout.EAST);
        h.add(top, BorderLayout.NORTH);
        JPanel line = new JPanel(new BorderLayout(8, 0));
        line.setOpaque(false);
        status.setForeground(Theme.dimmedForeground());
        status.setFont(status.getFont().deriveFont(status.getFont().getSize2D() - 1f));
        credits.setForeground(Theme.dimmedForeground());
        credits.setFont(status.getFont());
        credits.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        credits.setToolTipText("What the assistant cost: click for each model, today and this month");
        credits.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                showUsage();
            }
        });
        line.add(status, BorderLayout.CENTER);
        line.add(credits, BorderLayout.EAST);
        h.add(line, BorderLayout.SOUTH);
        return h;
    }

    private final JButton move = new JButton();
    private final JButton historyButton = toolButton("history", "Chats: every chat, and search them", null);

    /** The places the chat can go, the one it's in checked. */
    javax.swing.JPopupMenu moveMenu() {
        javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
        m.setName("moveMenu");
        logsift.chat.ChatInstructions.Where now = host.where();
        for (logsift.chat.ChatInstructions.Where w : logsift.chat.ChatInstructions.Where.values()) {
            javax.swing.JCheckBoxMenuItem i = new javax.swing.JCheckBoxMenuItem(placeName(w), Icons.of(placeIcon(w)), w == now);
            i.setName("move-" + w.key());
            i.addActionListener(e -> {
                if (w != host.where()) {
                    host.moveChat(w);
                    placed();
                }
            });
            m.add(i);
        }
        return m;
    }

    static String placeName(logsift.chat.ChatInstructions.Where w) {
        return switch (w) {
            case TAB -> "In a Tab of Its Own";
            case SIDE -> "Beside the Logs";
            case WINDOW -> "In Its Own Window";
        };
    }

    private static String placeIcon(logsift.chat.ChatInstructions.Where w) {
        return switch (w) {
            case TAB -> "app-window";
            case SIDE -> "panel-right";
            case WINDOW -> "picture-in-picture-2";
        };
    }

    /** Narrower than this, the chats aren't at the left (Chats in the header shows them instead). */
    static final int CHATS_WIDTH = 720;
    /** Narrower than this, the skills aren't at the right. */
    static final int SKILLS_WIDTH = 1000;

    /**
     * Room for the chats at the left: in a tab or a window of its own, wide enough for them and
     * the conversation (a window made narrow, or a narrow Logsift, has the chat alone).
     */
    private boolean roomy() {
        return host.where() != logsift.chat.ChatInstructions.Where.SIDE && (getWidth() == 0 || getWidth() >= CHATS_WIDTH);
    }

    /** Room for the skills at the right too. */
    private boolean roomyForSkills() {
        return roomy() && (getWidth() == 0 || getWidth() >= SKILLS_WIDTH);
    }

    /** What showSidebar last showed, by width: a resize past a step shows or hides them. */
    private int roomShown = -1;

    private int room() {
        return roomyForSkills() ? 2 : roomy() ? 1 : 0;
    }

    /** The move button shows where the chat is; the chats are at the left when there's room. */
    void placed() {
        logsift.chat.ChatInstructions.Where w = host.where();
        move.setIcon(Icons.of(placeIcon(w)));
        move.setToolTipText("Move the assistant: " + placeName(w).toLowerCase(java.util.Locale.ROOT) + " now");
        historyButton.setToolTipText(roomy() ? "Show or hide the chats at the left" : "Chats: every chat, and search them");
        showSidebar();
    }

    /** The sidebar: in a tab of its own, unless the person hid it. */
    private void showSidebar() {
        if (sidebar == null || skills == null) {
            return; // still being built
        }
        boolean show = roomy() && prefs.getBoolean("sidebar", true);
        if (show && !sidebarBox.isVisible() || show && sidebar.rowsForTest() == 0) {
            sidebar.refresh();
            sidebar.setCurrent(chat == null ? null : chat.id());
        }
        sidebarBox.setVisible(show);
        chatsStrip.setVisible(roomy() && !show);
        skills.setVisible(roomyForSkills() && prefs.getBoolean("skills", true));
        skillsStrip.setVisible(roomyForSkills() && !skills.isVisible());
        skillsButton.setVisible(roomyForSkills());
        roomShown = room();
        revalidate();
        repaint();
    }

    /** A folded panel: a narrow strip with a button that opens it, and its own icon (also opens it). */
    private static void strip(JPanel p, boolean left, String openIcon, String icon, String tip, Runnable open) {
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(ChatHistory.sidebarBackground());
        Color line = Theme.uiColor("Separator.foreground", Color.LIGHT_GRAY);
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, left ? 0 : 1, 0, left ? 1 : 0, line),
                BorderFactory.createEmptyBorder(6, 3, 6, 3)));
        for (String i : new String[] {openIcon, icon}) {
            JButton b = toolButton(i, tip, e -> open.run());
            if (i.equals(icon)) {
                b.setIcon(Icons.of(icon, ChatColors.accent(), 16));
            }
            b.setName(i.equals(openIcon) ? "expand" : "icon");
            b.setAlignmentX(CENTER_ALIGNMENT);
            p.add(b);
            p.add(Box.createVerticalStrut(4));
        }
        p.setVisible(false);
    }

    boolean chatsStripShownForTest() {
        return chatsStrip.isVisible();
    }

    JPanel skillsStripForTest() {
        return skillsStrip;
    }

    boolean skillsStripShownForTest() {
        return skillsStrip.isVisible();
    }

    void expandChatsForTest() {
        ((JButton) chatsStrip.getComponent(0)).doClick();
    }

    void collapseSkillsForTest() {
        prefs.putBoolean("skills", false);
        showSidebar();
    }

    /** The chats changed (one asked in, renamed, deleted): the sidebar says so. */
    private void chatsChanged() {
        if (sidebarBox.isVisible()) {
            sidebar.refresh();
            sidebar.setCurrent(chat == null ? null : chat.id());
        }
    }

    boolean skillsShownForTest() {
        return skills.isVisible();
    }

    ChatSkills skillsForTest() {
        return skills;
    }

    boolean sidebarShownForTest() {
        return sidebarBox.isVisible();
    }

    ChatHistory sidebarForTest() {
        return sidebar;
    }

    private static JButton toolButton(String icon, String tip, java.awt.event.ActionListener a) {
        JButton b = new JButton(Icons.of(icon));
        b.putClientProperty("JButton.buttonType", "toolBarButton");
        b.setToolTipText(tip);
        b.setFocusable(false);
        if (a != null) {
            b.addActionListener(a);
        }
        return b;
    }


    private JComponent composer() {
        JPanel c = new JPanel(new BorderLayout(0, 4));
        // the full width: the box is where everything starts (the answers keep to a column)
        c.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.uiColor("Separator.foreground", Color.LIGHT_GRAY)),
                BorderFactory.createEmptyBorder(2, 12, 10, 12)));
        chips.setOpaque(false);
        JPanel above = new JPanel();
        above.setLayout(new BoxLayout(above, BoxLayout.Y_AXIS));
        above.setOpaque(false);
        gate.setAlignmentX(LEFT_ALIGNMENT);
        chips.setAlignmentX(LEFT_ALIGNMENT);
        above.add(gate);
        above.add(chips);
        imageChips.setOpaque(false);
        imageChips.setName("imageChips");
        imageChips.setAlignmentX(LEFT_ALIGNMENT);
        imageChips.setVisible(false);
        above.add(imageChips);
        imageNote.setName("imageNote");
        imageNote.setAlignmentX(LEFT_ALIGNMENT);
        imageNote.setForeground(Theme.errorMark());
        imageNote.setIcon(Icons.of("circle-alert", Theme.errorMark(), 12));
        imageNote.setFont(imageNote.getFont().deriveFont(imageNote.getFont().getSize2D() - 1f));
        imageNote.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        imageNote.setVisible(false);
        above.add(imageNote);
        c.add(above, BorderLayout.NORTH);
        mentions = new ChatMentions(input, this::nameable);
        bindMentionKey(KeyEvent.VK_DOWN, () -> mentions.move(1));
        bindMentionKey(KeyEvent.VK_UP, () -> mentions.move(-1));
        bindMentionKey(KeyEvent.VK_TAB, () -> mentions.pick());
        bindMentionKey(KeyEvent.VK_ESCAPE, () -> mentions.close());
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        input.putClientProperty("JTextField.placeholderText", "Ask about the open logs…");
        input.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "send");
        input.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK), "insert-break");
        input.getActionMap().put("send", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (mentions != null && mentions.isOpen()) {
                    mentions.pick(); // Enter picks the file named
                    return;
                }
                sendOrStop();
            }
        });
        JScrollPane sp = new JScrollPane(input, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
            @Override
            public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                int line = input.getFontMetrics(input.getFont()).getHeight();
                // as tall as the person made it (5 lines at first), and taller for a long question
                int chosen = prefs.getInt("boxHeight", 5 * line + 14);
                int grown = Math.min(14, input.getLineCount()) * line + 14;
                return new Dimension(d.width, Math.max(3 * line + 14, Math.max(chosen, grown)));
            }
        };
        input.setMargin(new java.awt.Insets(6, 8, 6, 8));
        sp.putClientProperty("FlatLaf.styleClass", "aiBox"); // Logsift's look: the ask box's violet edge
        above.add(grip(sp), 0); // the handle, above the question and the chips
        input.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void grow() {
                SwingUtilities.invokeLater(() -> {
                    sp.revalidate();
                    updateSend();
                });
            }

            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                grow();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                grow();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                grow();
            }
        });
        c.add(sp, BorderLayout.CENTER);
        // pictures pasted (Ctrl/⌘+V) or dropped on the box go with the question; words paste as they did
        input.setTransferHandler(new ChatImages.Handler(input.getTransferHandler(), this::imagesIn));
        sp.setTransferHandler(new ChatImages.Handler(null, this::imagesIn));

        JPanel bottom = new JPanel(new BorderLayout(6, 0));
        bottom.setOpaque(false);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        left.setOpaque(false);
        model.setRenderer(new ModelRenderer());
        model.setToolTipText("The model that answers. Prices are AI credits per million tokens read · written.");
        model.addActionListener(e -> modelChosen());
        effort.setToolTipText("How hard the model thinks: harder is slower and costs more");
        effort.addActionListener(e -> modelChosen());
        left.add(model);
        left.add(effort);
        bottom.add(left, BorderLayout.CENTER);
        send.setToolTipText("Ask (Enter). Shift+Enter: a new line");
        send.putClientProperty("FlatLaf.styleClass", "aiSend");
        send.addActionListener(e -> sendOrStop());
        bottom.add(send, BorderLayout.EAST);
        c.add(bottom, BorderLayout.SOUTH);
        updateSend();
        return c;
    }

    /** The handle on the box's top edge: dragged, the box is taller or shorter (and stays so). */
    private JComponent grip(JScrollPane box) {
        JComponent g = new JComponent() {
            @Override
            protected void paintComponent(java.awt.Graphics g0) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g0.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(Theme.dimmedForeground());
                int w = 36;
                g2.fillRoundRect((getWidth() - w) / 2, getHeight() / 2 - 1, w, 3, 3, 3);
                g2.dispose();
            }
        };
        g.setName("boxGrip");
        g.setPreferredSize(new Dimension(10, 8));
        g.setCursor(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR));
        g.setToolTipText("Drag to make the box taller or shorter");
        MouseAdapter drag = new MouseAdapter() {
            private int fromY;
            private int fromH;

            @Override
            public void mousePressed(MouseEvent e) {
                fromY = e.getYOnScreen();
                fromH = box.getHeight();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                resizeBox(fromH + fromY - e.getYOnScreen());
            }
        };
        g.addMouseListener(drag);
        g.addMouseMotionListener(drag);
        boxView = box;
        g.setAlignmentX(LEFT_ALIGNMENT);
        g.setMaximumSize(new Dimension(Integer.MAX_VALUE, 8));
        return g;
    }

    private JScrollPane boxView;

    /** Makes the question box {@code h} pixels tall (within reason) and remembers it. */
    void resizeBox(int h) {
        int line = input.getFontMetrics(input.getFont()).getHeight();
        int most = Math.max(6 * line, getHeight() / 2);
        prefs.putInt("boxHeight", Math.max(3 * line + 14, Math.min(most, h)));
        if (boxView != null) {
            boxView.revalidate();
        }
        revalidate();
        repaint();
    }

    int boxHeightForTest() {
        return boxView == null ? 0 : boxView.getHeight();
    }

    /** While the @ list is open, a key moves in it instead of in the box. */
    private void bindMentionKey(int key, Runnable r) {
        KeyStroke ks = KeyStroke.getKeyStroke(key, 0);
        Object was = input.getInputMap().get(ks);
        javax.swing.Action before = was == null ? null : input.getActionMap().get(was);
        String name = "mention-" + key;
        input.getInputMap().put(ks, name);
        input.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (mentions.isOpen()) {
                    r.run();
                } else if (before != null) {
                    before.actionPerformed(e);
                } else if (key == KeyEvent.VK_TAB) {
                    input.transferFocus();
                }
            }
        });
    }

    /** The files a question can name: the logs open in the window, then the files opened lately. */
    List<ChatMentions.File> nameable() {
        List<ChatMentions.File> out = new ArrayList<>();
        java.util.Set<Path> seen = new java.util.HashSet<>();
        for (OpenLog l : host.openLogs()) {
            Path p = localPath(l.where());
            if (p != null) {
                seen.add(p);
            }
            out.add(new ChatMentions.File(l.name(), p, l.handle(),
                    p != null && p.getParent() != null ? p.getParent().toString() : l.where()));
        }
        for (Path r : host.recentFiles()) {
            Path abs = r.toAbsolutePath().normalize();
            if (seen.add(abs) && abs.getFileName() != null) {
                out.add(new ChatMentions.File(abs.getFileName().toString(), abs, null,
                        abs.getParent() == null ? "" : abs.getParent().toString()));
            }
        }
        return out;
    }

    private static Path localPath(String where) {
        try {
            Path p = Path.of(where);
            return p.isAbsolute() ? p.toAbsolutePath().normalize() : null;
        } catch (RuntimeException e) {
            return null; // a server's address
        }
    }

    private JComponent suggestionsCard() {
        suggestions.setLayout(new BoxLayout(suggestions, BoxLayout.Y_AXIS));
        suggestions.setBorder(BorderFactory.createEmptyBorder(24, 16, 16, 16));
        suggestions.setOpaque(false);
        JScrollPane sp = new JScrollPane(suggestions);
        sp.setBorder(null);
        return sp;
    }

    /** The welcome: questions to start with, for what's open and the services described, and what to set up. */
    private void refreshSuggestions() {
        suggestions.removeAll();
        JLabel hello = new JLabel("<html><span style='font-size:120%'><b>Ask about your logs</b></span><br>"
                + (claude() ? "Claude" : "Copilot") + " reads "
                + "them with Logsift's tools, and every line it cites is a click away."
                + (host.embedded() ? "</html>" : "<br><span style='font-size:90%'>"
                + "In beta: tell us what works and what doesn't (Help → Report a Bug or Suggest a Feature…).</span></html>"));
        hello.setIcon(Icons.of("sparkles", ChatColors.accent(), 24));
        hello.setIconTextGap(10);
        hello.setAlignmentX(LEFT_ALIGNMENT);
        suggestions.add(hello);
        suggestions.add(Box.createVerticalStrut(12));
        logsift.agent.LogCatalog catalog = host.catalog();
        List<String> services = catalog == null ? List.of()
                : catalog.entries().stream().map(e -> e.service().name()).filter(n -> !n.isEmpty()).toList();
        int turn = 0;
        List<OpenLog> open = host.knowsShown() ? host.openLogs() : List.of();
        for (String q : suggested(open, host.chosenLines() != null, services)) {
            JButton b = new JButton(q, Icons.of("message-square", ChatColors.turn(turn++), 14));
            b.setName("example");
            b.setAlignmentX(LEFT_ALIGNMENT);
            b.setHorizontalAlignment(JButton.LEFT);
            b.putClientProperty("JButton.buttonType", "roundRect");
            b.setToolTipText("Ask this");
            b.addActionListener(e -> {
                input.setText(q);
                sendOrStop();
            });
            suggestions.add(b);
            suggestions.add(Box.createVerticalStrut(6));
        }
        suggestions.add(Box.createVerticalStrut(14));
        JLabel setUp = new JLabel("<html><b>Set it up</b></html>");
        setUp.setForeground(ChatColors.accent());
        setUp.setAlignmentX(LEFT_ALIGNMENT);
        suggestions.add(setUp);
        suggestions.add(Box.createVerticalStrut(6));
        for (Setting st : settingsShown(services, service.options(), (ChatEngine.Model) model.getSelectedItem())) {
            if (st.action().equals("locations") && !host.offers(LOCATIONS)) {
                continue; // where logs are: Logsift's Log Locations
            }
            suggestions.add(setting(st));
            suggestions.add(Box.createVerticalStrut(6));
        }
        suggestions.revalidate();
        suggestions.repaint();
    }

    /**
     * Something the person can set, as the welcome shows it.
     *
     * @param title  what it is
     * @param now    how it is now
     * @param button the button's words
     * @param action what the button opens: locations, settings, model, program
     */
    record Setting(String title, String now, String button, String action) {}

    static List<Setting> settingsShown(List<String> services, logsift.chat.ChatInstructions.Options o,
                                       ChatEngine.Model m) {
        List<Setting> l = new ArrayList<>();
        l.add(new Setting("Where your logs are", services.isEmpty()
                ? "Not described yet: describe your services' log folders, and ask “what went wrong in orders this "
                + "morning?” without a path."
                : "It knows " + services.size() + (services.size() == 1 ? " service: " : " services: ")
                + String.join(", ", services.subList(0, Math.min(6, services.size())))
                + (services.size() > 6 ? ", …" : "") + ".", "Log Locations…", "locations"));
        List<String> told = new ArrayList<>();
        if (o.locations()) {
            told.add("where your logs are");
        }
        if (o.plans()) {
            told.add("step-by-step plans");
        }
        if (o.now()) {
            told.add("the time now");
        }
        if (!o.own().isEmpty()) {
            told.add("your own instructions");
        }
        l.add(new Setting("What it's told", "Logsift's instructions" + (told.isEmpty() ? "" : ", " + String.join(", ", told))
                + ". Add your own: names you use, what's normal.", "Assistant Settings…", "settings"));
        l.add(new Setting("The model", (m == null ? "Chosen below" : m.name() + ", below")
                + (m != null && logsift.chat.ChatCost.dollars(m.id())
                        ? ". Each answer shows what it cost, in dollars at API prices."
                        : ": each shows its price in AI credits per million tokens. Each answer shows what it cost."),
                "Choose…", "model"));
        return l;
    }

    private JComponent setting(Setting st) {
        JPanel row = AssistantPanel.row();
        row.setName("setting:" + st.action());
        row.setOpaque(false);
        row.setAlignmentX(LEFT_ALIGNMENT);
        JPanel words = new JPanel(new BorderLayout(0, 2));
        words.setOpaque(false);
        JLabel l = new JLabel(st.title());
        l.setFont(l.getFont().deriveFont(Font.BOLD));
        words.add(l, BorderLayout.NORTH);
        words.add(AssistantPanel.wrapped(st.now(), true), BorderLayout.CENTER);
        row.add(words, BorderLayout.CENTER);
        JButton b = new JButton(st.button());
        b.addActionListener(e -> {
            switch (st.action()) {
                case "locations" -> host.openLocations();
                case "settings" -> host.openSettings();
                case "model" -> {
                    model.requestFocusInWindow();
                    model.showPopup();
                }
                default -> {
                }
            }
            refreshSuggestions();
        });
        JPanel east = new JPanel(new BorderLayout());
        east.setOpaque(false);
        east.add(b, BorderLayout.NORTH);
        row.add(east, BorderLayout.EAST);
        return row;
    }

    static List<String> suggested(List<OpenLog> logs, boolean chosen, List<String> services) {
        List<String> l = new ArrayList<>();
        OpenLog shown = logs.isEmpty() ? null : logs.get(0);
        if (shown != null && shown.table()) {
            l.add("Describe " + shown.name() + ": what each column holds");
            l.add("Which rows or columns of " + shown.name() + " look odd?");
            l.add("Total the biggest numeric column by its main group");
        } else if (shown != null) {
            if (chosen) {
                l.add("Explain the chosen lines");
            }
            l.add("What went wrong in " + shown.name() + "?");
            l.add("Errors and warnings by hour, and what changed");
            l.add("Which exceptions are the root causes?");
            if (logs.size() > 1) {
                l.add("Compare " + shown.name() + " with " + logs.get(1).name());
            }
        }
        if (!services.isEmpty()) {
            String a = services.get(0);
            l.add("What went wrong in " + a + " this morning?");
            if (shown == null) {
                l.add("Errors in " + a + " in the last hour, minute by minute");
                l.add("Was " + a + " slow today? The slowest requests and why");
            }
            if (services.size() > 1) {
                l.add("Which of my services had errors in the last hour?");
            } else {
                l.add("Check the health of " + a);
            }
        } else if (shown == null) {
            l.add("What can you do with my logs?");
            l.add("Where are the logs on this computer?");
        }
        return l;
    }

    // ---------------------------------------------------------------- connecting

    private void connected(ChatService.State s) {
        state = s;
        fireReady(s.ready());
        if (!s.ready()) {
            showProblem(s.problem(), s.canSignIn());
            return;
        }
        ChatEntryView.modelNames = id -> s.models().stream().filter(m -> m.id().equals(id))
                .map(ChatEngine.Model::name).findFirst().orElse(id);
        chooseSilently = true;
        DefaultComboBoxModel<ChatEngine.Model> mm = new DefaultComboBoxModel<>();
        s.models().forEach(mm::addElement);
        model.setModel(mm);
        ChatEngine.Model pick = ChatService.pick(s.models(), service.settings().model());
        if (pick != null) {
            model.setSelectedItem(pick);
        }
        fillEfforts(pick, service.settings().effort());
        chooseSilently = false;
        status.setText(s.engine().name() + " · " + s.user());
        refreshCredits(s.quota());
        if (chat == null) {
            newChat();
        } else {
            showCard(transcript.chat() == null ? "empty" : "chat");
        }
        updateSend();
    }

    /** Whether Claude Code answers (Settings → Assistant), else GitHub Copilot. */
    private boolean claude() {
        return logsift.chat.ChatSettings.CLAUDE.equals(service.engine());
    }

    @Override
    public String engineName() {
        return claude() ? "Claude Code" : "GitHub Copilot";
    }

    /** Opens a page in the browser (tests catch it instead). */
    static java.util.function.BiConsumer<java.awt.Component, String> browser = HelpSupport::browse;

    /** The sign-in under way: set to stop it. */
    private java.util.concurrent.atomic.AtomicBoolean signingIn;

    /**
     * Signs in from here: GitHub's page in the browser, then waits for the person to be done
     * there, and connects. Nothing is asked of a model.
     */
    void signIn() {
        ChatService.State s = state;
        if (s == null || !s.canSignIn() || signingIn != null) {
            return;
        }
        ChatEngine engine = s.engine();
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        signingIn = stop;
        showSigningIn(null, stop);
        Thread t = new Thread(() -> {
            String failed = null;
            String user = null;
            try (ChatEngine.SignIn si = engine.signIn()) {
                String url = si.url();
                signInUrl = url;
                if (url != null) {
                    SwingUtilities.invokeLater(() -> {
                        if (!stop.get()) {
                            browser.accept(this, url);
                            showSigningIn(url, stop);
                        }
                    });
                }
                // Copilot may need the person's word: keep the sign-in in a file when there's no credential store
                user = si.await(stop::get, question -> askInPanel(question, stop));
            } catch (Exception ex) {
                failed = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            }
            String why = failed;
            boolean signedIn = user != null;
            SwingUtilities.invokeLater(() -> {
                if (signingIn != stop) {
                    return;
                }
                signingIn = null;
                if (stop.get()) {
                    connected(s); // cancelled: as before
                } else if (why != null || !signedIn) {
                    showProblem(why == null ? "The sign-in didn't finish. Try again." : why, true);
                } else {
                    showMessage("Signed in. Connecting to GitHub Copilot…", null);
                    // the Copilot that just signed in: a new one might not see the sign-in yet
                    service.signedIn().thenAccept(st -> SwingUtilities.invokeLater(() -> connected(st)));
                }
            });
        }, "logsift-sign-in");
        t.setDaemon(true);
        t.start();
    }

    /** The page of the sign-in under way, to open again after a question. */
    private volatile String signInUrl;

    /**
     * Asks the person from the sign-in's thread, and waits for their answer: true for yes. The
     * question is a card in this panel, not a dialog: the person is in the browser when Copilot
     * asks, and a dialog that blocks every window (and may open behind the browser) made Logsift
     * look frozen until it was found and answered.
     */
    private boolean askInPanel(String question, java.util.concurrent.atomic.AtomicBoolean stop) {
        java.util.concurrent.CompletableFuture<Boolean> answer = new java.util.concurrent.CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            if (signingIn != stop || stop.get()) {
                answer.complete(false);
            } else {
                showSignInQuestion(question, answer, stop);
            }
        });
        while (true) {
            try {
                return answer.get(200, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                if (stop.get()) {
                    return false;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (java.util.concurrent.ExecutionException e) {
                return false;
            }
        }
    }

    /** Copilot's question during the sign-in, with its two answers and Cancel. */
    private void showSignInQuestion(String question, java.util.concurrent.CompletableFuture<Boolean> answer,
                                    java.util.concurrent.atomic.AtomicBoolean stop) {
        message.removeAll();
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createEmptyBorder(24, 16, 16, 16));
        JLabel l = new JLabel("<html><b>Keep the Copilot sign-in?</b><br><br>" + ChatMarkdownEsc.esc(question) + "</html>");
        l.setName("signInQuestion");
        l.setAlignmentX(LEFT_ALIGNMENT);
        p.add(l);
        p.add(Box.createVerticalStrut(12));
        JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        b.setOpaque(false);
        b.setAlignmentX(LEFT_ALIGNMENT);
        JButton keep = new JButton("Keep It in a File");
        keep.setName("keepSignIn");
        keep.putClientProperty("JButton.buttonType", "default");
        JButton dont = new JButton("Don't Keep It");
        dont.setName("dontKeepSignIn");
        JButton cancel = new JButton("Cancel");
        cancel.setName("cancelSignIn");
        keep.addActionListener(e -> {
            answer.complete(true);
            showSigningIn(signInUrl, stop);
        });
        dont.addActionListener(e -> {
            answer.complete(false);
            showSigningIn(signInUrl, stop);
        });
        cancel.addActionListener(e -> {
            stop.set(true);
            answer.complete(false);
        });
        b.add(keep);
        b.add(Box.createHorizontalStrut(6));
        b.add(dont);
        b.add(Box.createHorizontalStrut(6));
        b.add(cancel);
        p.add(b);
        message.add(p, BorderLayout.NORTH);
        status.setText("Signing in: Copilot asks a question");
        showCard("message");
        message.revalidate();
        message.repaint();
        updateSend();
        java.awt.Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) {
            w.toFront(); // back from the browser to the question (Windows flashes the taskbar instead)
        }
        keep.requestFocusInWindow();
    }

    /** While the person signs in in the browser: what to do there, and Cancel. */
    private void showSigningIn(String url, java.util.concurrent.atomic.AtomicBoolean stop) {
        message.removeAll();
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createEmptyBorder(24, 16, 16, 16));
        JLabel l = new JLabel(url == null ? "<html><b>Signing in…</b><br><br>Opening GitHub's page.</html>"
                : "<html><b>Sign in on GitHub</b><br><br>GitHub's page is open in your browser. Sign in there and "
                + "authorize GitHub Copilot; the assistant is ready as soon as you're done.<br>Copilot keeps the "
                + "sign-in where <code>copilot</code>'s /login does.</html>");
        l.setName("signingIn");
        l.setAlignmentX(LEFT_ALIGNMENT);
        p.add(l);
        p.add(Box.createVerticalStrut(12));
        JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        b.setOpaque(false);
        b.setAlignmentX(LEFT_ALIGNMENT);
        if (url != null) {
            JButton again = new JButton("Open the Page Again");
            again.addActionListener(e -> browser.accept(this, url));
            b.add(again);
            b.add(Box.createHorizontalStrut(6));
            JButton copy = new JButton("Copy Link");
            copy.setToolTipText("For another browser");
            copy.addActionListener(e -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(url), null));
            b.add(copy);
            b.add(Box.createHorizontalStrut(6));
        }
        JButton cancel = new JButton("Cancel");
        cancel.setName("cancelSignIn");
        cancel.addActionListener(e -> stop.set(true));
        b.add(cancel);
        p.add(b);
        message.add(p, BorderLayout.NORTH);
        status.setText("Signing in…");
        showCard("message");
        message.revalidate();
        message.repaint();
        updateSend();
    }

    private void showProblem(String problem, boolean canSignIn) {
        message.removeAll();
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createEmptyBorder(24, 16, 16, 16));
        JLabel l = new JLabel("<html><b>The assistant isn't ready</b><br><br>" + ChatMarkdownEsc.esc(problem) + "</html>");
        l.setAlignmentX(LEFT_ALIGNMENT);
        p.add(l);
        p.add(Box.createVerticalStrut(12));
        JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        b.setOpaque(false);
        b.setAlignmentX(LEFT_ALIGNMENT);
        if (canSignIn) {
            JButton in = new JButton("Sign In to GitHub…", Icons.of("log-in", ChatColors.accent(), 14));
            in.setName("signIn");
            in.setToolTipText("Opens GitHub's sign-in page in your browser");
            in.addActionListener(e -> signIn());
            b.add(in);
            b.add(Box.createHorizontalStrut(6));
        }
        JButton again = new JButton("Try Again");
        again.addActionListener(e -> {
            showMessage("Connecting to " + engineName() + "…", null);
            service.reconnect().thenAccept(s -> SwingUtilities.invokeLater(() -> connected(s)));
        });
        b.add(again);
        b.add(Box.createHorizontalStrut(6));
        JButton choose = new JButton("Choose " + (claude() ? "Claude" : "Copilot") + " Program…");
        choose.addActionListener(e -> chooseProgram());
        b.add(choose);
        if (!claude() && service.settings().copilot() != null && logsift.chat.CopilotLocator.bundled()) {
            // a program chosen once (before Logsift brought its own) that no longer fits
            JButton own = new JButton("Use Logsift's Copilot");
            own.setName("useOwnCopilot");
            own.setToolTipText("Copilot as it comes with Logsift, instead of " + service.settings().copilot());
            own.addActionListener(e -> {
                service.saveSettings(service.settings().withCopilot(null));
                showMessage("Connecting to " + engineName() + "…", null);
                service.state().thenAccept(st -> SwingUtilities.invokeLater(() -> connected(st)));
            });
            b.add(Box.createHorizontalStrut(6));
            b.add(own);
        }
        p.add(b);
        p.add(Box.createVerticalStrut(12));
        JLabel help = new JLabel("<html><a href=''>How to set up the assistant</a></html>");
        help.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        help.setAlignmentX(LEFT_ALIGNMENT);
        help.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                HelpSupport.browse(ChatPanel.this, HelpSupport.guide("assistant"));
            }
        });
        p.add(help);
        message.add(p, BorderLayout.NORTH);
        status.setText("Not connected");
        showCard("message");
        updateSend();
    }

    private void chooseProgram() {
        javax.swing.JFileChooser fc = new javax.swing.JFileChooser();
        fc.setDialogTitle(claude() ? "The claude program" : "The copilot program");
        if (fc.showOpenDialog(this) == javax.swing.JFileChooser.APPROVE_OPTION) {
            String chosen = fc.getSelectedFile().getAbsolutePath();
            service.saveSettings(claude() ? service.settings().withClaude(chosen) : service.settings().withCopilot(chosen));
            showMessage("Connecting to " + engineName() + "…", null);
            service.state().thenAccept(s -> SwingUtilities.invokeLater(() -> connected(s)));
        }
    }

    private void showMessage(String text, String detail) {
        message.removeAll();
        JLabel l = new JLabel("<html>" + ChatMarkdownEsc.esc(text) + (detail == null ? "" : "<br>" + detail) + "</html>",
                JLabel.CENTER);
        l.setForeground(Theme.dimmedForeground());
        message.add(l, BorderLayout.CENTER);
        showCard("message");
    }

    private void showCard(String name) {
        cards.show(center, name);
        if (name.equals("empty")) {
            refreshSuggestions();
        }
    }

    // ---------------------------------------------------------------- chats

    /** A new chat: stored only once something is asked. */
    @Override
    public void newChat() {
        if (busy) {
            return;
        }
        closeSession();
        gate.cancel();
        chat = null;
        chatNow = null;
        sidebar.setCurrent(null);
        title.setText("New chat");
        transcript.show(null);
        showCard(state != null && state.ready() ? "empty" : "message");
        refreshCredits(null);
        input.requestFocusInWindow();
    }

    private void openChat(String id, long seq) {
        if (busy) {
            return;
        }
        ChatInfo c = store.chat(id);
        if (c == null) {
            return;
        }
        closeSession();
        gate.cancel();
        chat = c;
        chatNow = c.id();
        sidebar.setCurrent(c.id());
        title.setText(c.title());
        showCard("chat");
        validate();
        if (seq > 0) {
            transcript.showAround(id, seq);
        } else {
            transcript.show(id);
        }
        if (c.model() != null && state != null) {
            for (int i = 0; i < model.getItemCount(); i++) {
                if (model.getItemAt(i).id().equals(c.model())) {
                    chooseSilently = true;
                    model.setSelectedIndex(i);
                    chooseSilently = false;
                }
            }
        }
        showCard("chat");
        refreshCredits(null);
    }

    /** What the person is asked when they say an answer was bad. */
    static final String WHAT_WENT_WRONG = "What went wrong? (optional: kept in the audit, to find what to change)";

    /** For tests: what the person writes when asked what went wrong (null: they cancel). */
    static java.util.function.Function<String, String> askNoteForTest;

    /** Keeps the person's verdict on an answer; for a bad one, what went wrong. Gives the verdict now kept. */
    int judge(ChatMessage answer, int verdict, java.awt.Component from) {
        long q = store.questionOf(answer.chat(), answer.seq());
        if (q == 0) {
            return 0;
        }
        logsift.chat.ChatStore.TurnInfo was = store.turn(answer.chat(), q);
        String note = was.note();
        if (verdict < 0) {
            String said = askNoteForTest != null ? askNoteForTest.apply(note)
                    : (String) javax.swing.JOptionPane.showInputDialog(from == null ? this : from, WHAT_WENT_WRONG,
                    "A Bad Answer", javax.swing.JOptionPane.PLAIN_MESSAGE, null, null, note);
            if (said == null) {
                return was.rating(); // cancelled: as it was
            }
            note = said;
        }
        store.rate(answer.chat(), q, verdict, note);
        auditChanged();
        return verdict;
    }

    /** Opens the audit's window (one for the app). */
    void openAudit() {
        if (!auditListening) {
            auditListening = true;
            ChatAuditWindow.VERDICTS.add(id -> {
                if (chat != null && chat.id().equals(id)) {
                    transcript.verdictsChanged();
                }
            });
        }
        ChatAuditWindow.open(this, service, store, prefs, (chatId, seq) -> {
            host.showChat();
            openChat(chatId, seq);
        }, host::openSettings);
    }

    private boolean auditListening;

    /** The audit's window, when open, shows the change. */
    private void auditChanged() {
        ChatAuditWindow.refreshOpen();
    }

    private void showHistory() {
        if (roomy()) {
            prefs.putBoolean("sidebar", !sidebarBox.isVisible());
            showSidebar();
            return;
        }
        history.refresh();
        showCard("history");
    }

    private void rename() {
        if (chat == null) {
            return;
        }
        String t = (String) javax.swing.JOptionPane.showInputDialog(this, "Name:", "Rename Chat",
                javax.swing.JOptionPane.PLAIN_MESSAGE, null, null, chat.title());
        if (t != null && !t.isBlank()) {
            store.rename(chat.id(), t.strip());
            chat = store.chat(chat.id());
            title.setText(chat.title());
            chatsChanged();
        }
    }

    private void closeSession() {
        if (session != null) {
            session.close();
            session = null;
        }
    }

    // ---------------------------------------------------------------- asking

    private void sendOrStop() {
        if (busy) {
            gate.cancel();
            if (session != null) {
                session.stop();
            }
            return;
        }
        String q = input.getText().strip();
        if (q.isEmpty() || state == null || !state.ready()) {
            return;
        }
        ChatEngine.Model m = (ChatEngine.Model) model.getSelectedItem();
        if (m == null) {
            return;
        }
        if (imagesComing > 0) {
            imageNote("Wait a moment: a picture is still being added.");
            return;
        }
        String refused = refusedFor(m, images.size());
        if (refused != null) {
            imageNote(refused); // said, and the question and its pictures stay: nothing left out unseen
            return;
        }
        List<logsift.chat.ChatImage> pictures = List.copyOf(images);
        String context = questionContext();
        if (chat == null) {
            List<OpenLog> logs = host.openLogs();
            chat = store.create(ChatSession.title(q), m.id(), logs.isEmpty() ? null : logs.get(0).where());
            title.setText(chat.title());
            transcript.show(chat.id());
            chatsChanged();
        }
        chatNow = chat.id();
        logsift.agent.Workspace ws = host.workspace();
        boolean embedded = host.embedded();
        if (!embedded) {
            ws.setGate(gate.files());
            ws.setAnswerCap(ANSWER_CAP);
        }
        if (session == null) {
            List<ChatEngine.ToolSpec> tools;
            if (embedded) {
                // a program's tools, maybe its own model's too: the assistant's gate and cap for its calls only,
                // and changes as the program's tools allow them
                tools = ChatTools.of(logsift.agent.ToolCall.offered(logsift.agent.LogTools.all(), ws), ws,
                        host.gate(gate.files()), ANSWER_CAP);
            } else {
                // Settings → Agents → Let agents change things, as it is when this chat starts
                ws.setChangesAllowed(logsift.agent.AgentSettings.load(this.context.home()).allowChanges());
                tools = ChatTools.of(logsift.agent.ToolCall.offered(logsift.agent.LogTools.all(), ws), ws);
            }
            session = new ChatSession(store, state.engine(), chat, tools,
                    logsift.chat.ChatInstructions.text(service.options(), host.catalog()), m.id(),
                    (String) effort.getSelectedItem(), view());
        }
        session.keepSent(service.audit().keepSent());
        showCard("chat");
        input.setText("");
        images.clear();
        refreshImages();
        imageNote(null);
        dropLines = false;
        busy = true; // until the session says otherwise
        updateSend();
        told(true);
        working.start();
        ChatSession s = session;
        // the window's logs by handle, kept with the question: its answer's links open these files later on
        java.util.Map<String, String> asked = new java.util.LinkedHashMap<>();
        for (OpenLog o : host.openLogs()) {
            if (o.handle() != null && o.where() != null) {
                asked.put(o.handle(), o.where());
            }
        }
        // starting Copilot's session and sending wait on it: not on the window's thread
        Thread t = new Thread(() -> {
            try {
                s.ask(q, context, asked, pictures);
            } catch (Exception e) {
                // shown in the chat as an error, and the turn is over
            }
        }, "logsift-chat-ask");
        t.setDaemon(true);
        t.start();
    }

    private ChatSession.View view() {
        return new ChatSession.View() {
            @Override
            public void changed(ChatMessage m, boolean added) {
                SwingUtilities.invokeLater(() -> {
                    transcript.changed(m, added);
                    String now = busy ? doing(m) : null;
                    if (now != null) {
                        working.doing(now);
                    }
                });
            }

            @Override
            public void busy(boolean b) {
                SwingUtilities.invokeLater(() -> {
                    busy = b;
                    updateSend();
                    if (b) {
                        working.start();
                    } else {
                        working.stop();
                    }
                    if (!b) {
                        chatsChanged(); // its cost and entries, at the left
                        refreshCredits(null);
                        service.quota().thenAccept(q -> SwingUtilities.invokeLater(() -> refreshCredits(q)));
                    }
                    told(b);
                });
            }

            @Override
            public void titled(String t) {
                SwingUtilities.invokeLater(() -> {
                    title.setText(t);
                    chatsChanged();
                });
            }
        };
    }

    /** Whether listeners were told it answers. */
    private boolean answeringTold;

    /** Tells listeners (and the host, when an answer is done) once per change. */
    private void told(boolean answering) {
        if (answering == answeringTold) {
            return;
        }
        answeringTold = answering;
        fireAnswering(answering);
        if (!answering) {
            host.answered(chat == null ? title.getText() : chat.title());
        }
    }

    /** What the assistant is doing, by what just changed in the chat (null: as it was). */
    static String doing(ChatMessage m) {
        return switch (m.kind()) {
            case TOOL -> {
                if (m.ok() != null) {
                    yield ChatWorking.THINKING; // the tool answered: the model reads it
                }
                String s = ChatEntryView.toolSummary(m);
                yield s.isEmpty() ? ChatWorking.THINKING : Character.toUpperCase(s.charAt(0)) + s.substring(1);
            }
            case ASSISTANT -> m.text() == null || m.text().isEmpty() ? null : ChatWorking.WRITING;
            case USER -> ChatWorking.THINKING;
            default -> null;
        };
    }

    String workingForTest() {
        return working.textForTest();
    }

    /**
     * What goes before the question for the model: the open logs by handle (the shown one first)
     * and the lines chosen. Not shown in the chat.
     */
    String questionContext() {
        String now = service.options().now() ? logsift.chat.ChatInstructions.now(java.time.ZonedDateTime.now()) : null;
        String window = window();
        String c = now == null ? window : window == null ? now : now + "\n" + window;
        String named = named(input.getText());
        return named == null ? c : c == null ? named : c + "\n" + named;
    }

    /** The files the question names with @: told in a line, and read without asking. */
    private String named(String question) {
        if (mentions == null || question.indexOf('@') < 0) {
            return null;
        }
        List<ChatMentions.File> named = mentions.named(question, nameable());
        logsift.agent.Workspace ws = host.workspace();
        for (ChatMentions.File f : named) {
            if (f.path() != null && ws != null) {
                ws.know(f.path());
            }
        }
        return ChatMentions.line(named);
    }

    ChatGate gateForTest() {
        return gate;
    }

    ChatMentions mentionsForTest() {
        return mentions;
    }

    private String window() {
        List<OpenLog> logs = host.openLogs();
        if (logs.isEmpty()) {
            return null;
        }
        if (!host.knowsShown()) {
            // a program that doesn't say which log is in front: the logs it shares, none as shown
            StringBuilder b = new StringBuilder("[Logsift window] Open:");
            for (OpenLog l : logs) {
                b.append(' ').append(l.handle()).append(" = ").append(l.name()).append(" (")
                        .append(String.format("%,d", l.lines())).append(l.table() ? " rows" : " lines").append(");");
            }
            b.setLength(b.length() - 1);
            return b.append('.').toString();
        }
        StringBuilder b = new StringBuilder("[Logsift window] ");
        if (!dropLog) {
            OpenLog s = logs.get(0);
            b.append("Shown: ").append(s.handle()).append(" = ").append(s.name()).append(" (")
                    .append(String.format("%,d", s.lines())).append(s.table() ? " rows, a table" : " lines").append(", ")
                    .append(s.where()).append(").");
        }
        if (logs.size() > (dropLog ? 0 : 1)) {
            b.append(" Also open:");
            for (OpenLog l : logs.subList(dropLog ? 0 : 1, logs.size())) {
                b.append(' ').append(l.handle()).append(" = ").append(l.name()).append(';');
            }
            b.setLength(b.length() - 1);
            b.append('.');
        }
        long[] lines = host.chosenLines();
        if (lines != null && !dropLines && !dropLog) {
            b.append(" The person chose ").append(logs.get(0).handle()).append(" lines ").append(lines[0])
                    .append(lines[1] != lines[0] ? "-" + lines[1] : "").append(" (read them with read_lines).");
        }
        return b.toString();
    }

    private void updateSend() {
        boolean ready = state != null && state.ready();
        send.setEnabled(ready && (busy || !input.getText().isBlank()));
        if (busy != !sendShown) {
            sendShown = !busy;
            send.setIcon(Icons.of(busy ? "square" : "send"));
            send.setToolTipText(busy ? "Stop the answer (Enter)" : "Ask (Enter). Shift+Enter: a new line");
        }
        model.setEnabled(ready);
        effort.setEnabled(ready && effort.getItemCount() > 0);
        if (actions != null) {
            actions.update();
        }
    }

    // ---------------------------------------------------------------- pictures

    /**
     * Why the question can't go with {@code count} pictures to this model, or null when it can:
     * a model that can't see pictures, or takes fewer.
     */
    static String refusedFor(ChatEngine.Model m, int count) {
        if (count == 0 || m == null) {
            return null;
        }
        if (m.blind()) {
            return m.name() + " can't see pictures. Choose another model, or remove the pictures.";
        }
        if (m.images() > 0 && count > m.images()) {
            return m.name() + " takes " + (m.images() == 1 ? "one picture" : "up to " + m.images() + " pictures")
                    + " with a question. Remove " + (count - m.images() == 1 ? "one" : count - m.images())
                    + ", or choose another model.";
        }
        return null;
    }

    /** Pictures pasted or dropped: read and made smaller away from the window's thread, then shown above the box. */
    void imagesIn(ChatImages.Incoming in) {
        if (closed) {
            return;
        }
        List<String> why = new ArrayList<>();
        for (Path f : in.refused()) {
            why.add((f.getFileName() == null ? f.toString() : f.getFileName().toString()) + " isn't a picture.");
        }
        int room = logsift.chat.ChatImage.MAX_COUNT - images.size() - imagesComing;
        List<Object> todo = new ArrayList<>();
        todo.addAll(in.images());
        todo.addAll(in.files());
        if (todo.size() > room) {
            why.add("A question takes up to " + logsift.chat.ChatImage.MAX_COUNT + " pictures"
                    + (room <= 0 ? ": remove one to add another." : ": " + (todo.size() - room) + " left out."));
            todo = todo.subList(0, Math.max(0, room));
        }
        imageNote(why.isEmpty() ? null : String.join(" ", why));
        if (todo.isEmpty()) {
            return;
        }
        List<Object> work = List.copyOf(todo);
        imagesComing += work.size();
        imageWork.submit(() -> {
            List<logsift.chat.ChatImage> made = new ArrayList<>();
            List<String> problems = new ArrayList<>();
            for (Object o : work) {
                try {
                    made.add(o instanceof Path f ? logsift.chat.ChatImage.read(f)
                            : logsift.chat.ChatImage.of((java.awt.Image) o, "Pasted image"));
                } catch (logsift.chat.ChatImage.Refused e) {
                    problems.add(e.getMessage());
                } catch (RuntimeException | OutOfMemoryError e) {
                    problems.add("A picture couldn't be read: " + e.getMessage());
                }
            }
            SwingUtilities.invokeLater(() -> {
                imagesComing -= work.size();
                images.addAll(made);
                refreshImages();
                List<String> all = new ArrayList<>(why);
                all.addAll(problems);
                imageNote(all.isEmpty() ? null : String.join(" ", all));
            });
        });
    }

    /** Adds a picture to the next question, as if pasted (a host's own screenshot, a test). */
    @Override
    public void addImage(java.awt.Image image, String name) {
        Runnable r = () -> {
            if (closed) {
                return;
            }
            if (images.size() + imagesComing >= logsift.chat.ChatImage.MAX_COUNT) {
                imageNote("A question takes up to " + logsift.chat.ChatImage.MAX_COUNT + " pictures: remove one to add another.");
                return;
            }
            imagesComing++;
            imageWork.submit(() -> {
                logsift.chat.ChatImage made = null;
                String problem = null;
                try {
                    made = logsift.chat.ChatImage.of(image, name == null || name.isBlank() ? "Image" : name);
                } catch (logsift.chat.ChatImage.Refused e) {
                    problem = e.getMessage();
                }
                logsift.chat.ChatImage m = made;
                String p = problem;
                SwingUtilities.invokeLater(() -> {
                    imagesComing--;
                    if (m != null) {
                        images.add(m);
                        refreshImages();
                    }
                    if (p != null) {
                        imageNote(p);
                    }
                });
            });
        };
        if (SwingUtilities.isEventDispatchThread()) {
            r.run();
        } else {
            SwingUtilities.invokeLater(r);
        }
    }

    private void refreshImages() {
        imageChips.removeAll();
        for (logsift.chat.ChatImage i : images) {
            imageChips.add(ChatImages.chip(i, () -> {
                images.remove(i);
                refreshImages();
                imageNote(null);
            }));
        }
        imageChips.setVisible(!images.isEmpty());
        imageChips.revalidate();
        imageChips.repaint();
        revalidate();
    }

    private void imageNote(String text) {
        imageNote.setText(text == null ? "" : text);
        imageNote.setToolTipText(text);
        imageNote.setVisible(text != null && !text.isEmpty());
        revalidate();
        repaint();
    }

    List<logsift.chat.ChatImage> imagesForTest() {
        return List.copyOf(images);
    }

    JPanel imageChipsForTest() {
        return imageChips;
    }

    String imageNoteForTest() {
        return imageNote.isVisible() ? imageNote.getText() : null;
    }

    boolean imagesComingForTest() {
        return imagesComing > 0;
    }

    void openChatForTest(String id) {
        openChat(id, 0);
    }

    // ---------------------------------------------------------------- context chips

    private void refreshContext() {
        if (!isShowing()) {
            return;
        }
        List<OpenLog> logs = host.openLogs();
        long[] lines = host.chosenLines();
        String key = (logs.isEmpty() ? "" : logs.get(0).handle() + logs.get(0).name()) + "|"
                + (lines == null ? "" : lines[0] + "-" + lines[1]) + "|" + dropLog + dropLines;
        if (key.equals(lastContextKey)) {
            return;
        }
        if (!lastContextKey.isEmpty() && !lastContextKey.split("\\|", -1)[0].equals(key.split("\\|", -1)[0])) {
            dropLog = false; // another log shown: it goes with the question again
        }
        lastContextKey = key;
        chips.removeAll();
        if (!logs.isEmpty() && !dropLog && host.knowsShown()) {
            chips.add(chip(logs.get(0).name(), "The assistant is told this log is shown. Click × to leave it out.",
                    () -> dropLog = true));
            if (lines != null && !dropLines) {
                String l = lines[0] == lines[1] ? "line " + String.format("%,d", lines[0])
                        : "lines " + String.format("%,d", lines[0]) + "–" + String.format("%,d", lines[1]);
                chips.add(chip(l, "The chosen lines go with the question", () -> dropLines = true));
            }
        }
        chips.revalidate();
        chips.repaint();
        if (center.isShowing() && chat == null && state != null && state.ready()) {
            refreshSuggestions();
        }
    }

    private JComponent chip(String text, String tip, Runnable drop) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0)) {
            @Override
            protected void paintComponent(java.awt.Graphics g0) {
                java.awt.Graphics2D g = (java.awt.Graphics2D) g0.create();
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(Theme.color("Logsift.chip.background", 0xE8EDF5, 0x33383F));
                g.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
                g.dispose();
            }
        };
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 2));
        JLabel l = new JLabel(text);
        l.setFont(l.getFont().deriveFont(l.getFont().getSize2D() - 1f));
        l.setToolTipText(tip);
        p.add(l);
        JButton x = new JButton("×");
        x.putClientProperty("JButton.buttonType", "toolBarButton");
        x.setMargin(new java.awt.Insets(0, 2, 0, 2));
        x.setFocusable(false);
        x.setToolTipText("Leave out of the next question");
        x.addActionListener(e -> {
            drop.run();
            refreshContext();
        });
        p.add(x);
        return p;
    }

    // ---------------------------------------------------------------- models and credits

    private void modelChosen() {
        if (chooseSilently || state == null) {
            return;
        }
        ChatEngine.Model m = (ChatEngine.Model) model.getSelectedItem();
        if (m == null) {
            return;
        }
        if (!m.enabled()) {
            status.setText(m.name() + " isn't enabled for your account");
        }
        Object src = effort.getSelectedItem();
        if (!m.efforts().contains(String.valueOf(src))) {
            chooseSilently = true;
            fillEfforts(m, null);
            chooseSilently = false;
        }
        String e = (String) effort.getSelectedItem();
        service.saveSettings(service.settings().withModel(m.id(), e));
        ChatSession s = session;
        if (s != null) {
            Thread t = new Thread(() -> {
                try {
                    s.setModel(m.id(), e);
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> status.setText("Couldn't change the model: " + ex.getMessage()));
                }
            }, "logsift-chat-model");
            t.setDaemon(true);
            t.start();
        }
    }

    private void fillEfforts(ChatEngine.Model m, String wanted) {
        DefaultComboBoxModel<String> em = new DefaultComboBoxModel<>();
        if (m != null) {
            m.efforts().forEach(em::addElement);
        }
        effort.setModel(em);
        if (m != null && !m.efforts().isEmpty()) {
            effort.setSelectedItem(wanted != null && m.efforts().contains(wanted) ? wanted
                    : m.effort() != null ? m.effort() : m.efforts().get(0));
        }
        effort.setVisible(em.getSize() > 0);
        effort.setEnabled(em.getSize() > 0);
    }

    private ChatEngine.Quota quota;

    private void refreshCredits(ChatEngine.Quota q) {
        if (q != null) {
            quota = q;
        }
        StringBuilder b = new StringBuilder();
        if (chat != null) {
            ChatInfo c = store.chat(chat.id());
            if (c != null && c.nanoAiu() > 0) {
                b.append("This chat ").append(logsift.chat.ChatCost.format(c.model(), c.nanoAiu()));
            }
        }
        if (quota != null && !quota.unlimited() && quota.allowed() > 0) {
            if (b.length() > 0) {
                b.append(" · ");
            }
            b.append(String.format("%.0f%% left", quota.leftPct()));
        }
        credits.setText(b.length() == 0 ? "Usage" : b.toString());
    }

    /** What the assistant cost: this chat, today, this month, by model, and what's left. */
    private void showUsage() {
        JPopupMenu pop = new JPopupMenu();
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        p.add(new JLabel(usageHtml(store, quota, chat == null ? null : store.chat(chat.id()))), BorderLayout.CENTER);
        pop.add(p);
        pop.show(credits, credits.getWidth() - pop.getPreferredSize().width, credits.getHeight());
    }

    static String usageHtml(ChatStore store, ChatEngine.Quota quota, ChatInfo chat) {
        StringBuilder b = new StringBuilder("<html><table cellpadding=2>");
        if (quota != null) {
            b.append("<tr><td><b>Premium requests</b></td><td align=right>");
            if (quota.unlimited()) {
                b.append("unlimited");
            } else {
                b.append(String.format("%,d of %,d used (%.0f%% left)", quota.used(), quota.allowed(), quota.leftPct()));
            }
            b.append("</td></tr>");
            if (quota.resets() != null && quota.resets().length() >= 10) {
                b.append("<tr><td>Starts again</td><td align=right>").append(quota.resets(), 0, 10).append("</td></tr>");
            }
        }
        if (chat != null) {
            b.append("<tr><td><b>This chat</b></td><td align=right>")
                    .append(logsift.chat.ChatCost.format(chat.model(), chat.nanoAiu()))
                    .append("</td></tr>");
        }
        ZoneId z = ZoneId.systemDefault();
        long today = LocalDate.now(z).atStartOfDay(z).toInstant().toEpochMilli();
        long month = LocalDate.now(z).withDayOfMonth(1).atStartOfDay(z).toInstant().toEpochMilli();
        b.append("<tr><td><b>Today</b></td><td align=right>").append(logsift.chat.ChatCost.total(store.usage(today)))
                .append("</td></tr>");
        List<ChatStore.Usage> m = store.usage(month);
        b.append("<tr><td><b>This month</b></td><td align=right>")
                .append(logsift.chat.ChatCost.total(m)).append("</td></tr>");
        for (ChatStore.Usage u : m) {
            String named = ChatEntryView.modelNames.apply(u.model());
            b.append("<tr><td>&nbsp;&nbsp;").append(ChatMarkdownEsc.esc(named == null || named.equals(u.model())
                            ? logsift.chat.ChatCost.name(u.model()) : named))
                    .append("</td><td align=right>").append(logsift.chat.ChatCost.format(u.model(), u.nanoAiu())).append(" · ")
                    .append(String.format("%,d", u.answers())).append(u.answers() == 1 ? " answer" : " answers")
                    .append(" · ").append(ChatEntryView.tokens(u.tokensIn() + u.tokensOut())).append(" tokens</td></tr>");
        }
        b.append("</table><br><font size=-1>As each assistant reports it for each answer: AI credits for GitHub Copilot, "
                + "dollars at API prices for Claude Code (a Claude subscription doesn't charge them).</font></html>");
        return b.toString();
    }

    /** A model as the list shows it: its name, and what it costs. */
    private static final class ModelRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean sel, boolean focus) {
            super.getListCellRendererComponent(list, value, index, sel, focus);
            if (value instanceof ChatEngine.Model m) {
                String price = m.inputPrice() > 0 ? price(m.inputPrice()) + " · " + price(m.outputPrice()) : "";
                if (index < 0) {
                    setText(m.name()); // in the box itself: short
                } else {
                    setText("<html>" + ChatMarkdownEsc.esc(m.name()) + (price.isEmpty() ? ""
                            : "&nbsp;&nbsp;<font color='" + ChatMarkdown.hex(Theme.dimmedForeground()) + "'>" + price
                            + "</font>") + "</html>");
                }
                setEnabled(m.enabled());
                setToolTipText(m.inputPrice() > 0 ? price + " AI credits per million tokens read · written"
                        + (m.context() > 0 ? ". Reads up to " + ChatEntryView.tokens(m.context()) + " tokens." : "")
                        : null);
            }
            return this;
        }

        private static String price(double p) {
            return p == Math.rint(p) ? String.format("%.0f", p) : String.format("%.1f", p);
        }
    }

    // ---------------------------------------------------------------- links and tool actions

    private void openLink(ChatMessage from, String href) {
        ChatMarkdown.LineLink l = ChatMarkdown.LineLink.parse(href);
        if (l != null) {
            host.showLines(l.handle(), fileOf(from, l.handle()), l.from(), l.to());
            return;
        }
        ChatMarkdown.FileLink f = ChatMarkdown.FileLink.parse(href);
        if (f != null) {
            if (java.nio.file.Files.isRegularFile(f.path())) {
                host.openFile(f.path(), f.line());
            } else {
                status.setText("Couldn't find " + f.path());
            }
            return;
        }
        if (href != null && ChatMarkdown.allowed(href) && !href.startsWith("logsift:")) {
            try {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create(href));
            } catch (Exception e) {
                status.setText("Couldn't open " + href);
            }
        }
    }

    /**
     * A tool's log, as a file: its handle as the chat says it was, or what it was given read as the
     * tools read it (a path, {@code ~/…}, or a name from Log Locations such as {@code orders/gc.log}).
     */
    private String logFile(ChatMessage tool, String log) {
        if (log.startsWith("log:")) {
            return fileOf(tool, log);
        }
        if (log.regionMatches(true, 0, "http://", 0, 7) || log.regionMatches(true, 0, "https://", 0, 8)) {
            return log; // read pathOf would download it again
        }
        try {
            logsift.agent.Workspace ws = host.workspace();
            java.nio.file.Path p = ws == null ? logsift.agent.Workspace.path(log) : ws.pathOf(log);
            return p.toAbsolutePath().normalize().toString();
        } catch (Exception e) {
            return log;
        }
    }

    /** The heap chart under analyze_gc: Logsift draws it, so the answer needn't (and no token is spent). */
    private JComponent inlineFor(ChatMessage tool) {
        if (!"analyze_gc".equals(tool.tool())) {
            return null;
        }
        String h = String.valueOf(ChatEntryView.args(tool).getOrDefault("log", ""));
        if (h.isBlank()) {
            return null;
        }
        String file = logFile(tool, h);
        java.nio.file.Path p = file == null ? null : logsift.chat.ChatHandles.openable(file);
        return new ChatGcCard(p, host.offers(GC_CHARTS) ? () -> host.gcCharts(h, file) : null, line -> {
            if (p != null) {
                host.openFile(p, line + 1);
            }
        });
    }

    /** The file a handle meant in this entry's chat, or null if the chat doesn't say. */
    private String fileOf(ChatMessage from, String handle) {
        String chatId = from != null ? from.chat() : transcript.chat();
        if (chatId == null || handle == null || handle.isBlank()) {
            return null;
        }
        try {
            return logsift.chat.ChatHandles.find(store, chatId, from == null ? 0 : from.seq(), handle);
        } catch (RuntimeException e) {
            return null; // the store is closing: as before, by the handle
        }
    }

    private void toolAction(ChatMessage tool, String what) {
        var a = ChatEntryView.args(tool);
        String h = String.valueOf(a.getOrDefault("log", ""));
        switch (what) {
            case ChatEntryView.SHOW_LINES -> {
                long from = ChatEntryView.toLong(a.get("from"));
                long count = a.get("count") == null ? 50 : ChatEntryView.toLong(a.get("count"));
                host.showLines(h, fileOf(tool, h), from, from + Math.max(1, count) - 1);
            }
            case ChatEntryView.FIND_IN_LOG -> host.find(h, String.valueOf(a.get("query")));
            case ChatEntryView.OPEN_QUERY -> host.query(h, String.valueOf(a.get("sql")));
            case ChatEntryView.SHOW_GC -> host.gcCharts(h, logFile(tool, h));
            case ChatEntryView.OPEN_HEAP -> host.openHeapDump(logsift.agent.Workspace.path(String.valueOf(a.get("path"))));
            case ChatEntryView.COPY -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(tool.text() == null ? "" : tool.text()), null);
            default -> {
            }
        }
    }

    /** Focus on the question box. */
    @Override
    public void focusInput() {
        input.requestFocusInWindow();
    }

    /** Puts a question in the box (from a menu: "Ask about these lines"). */
    @Override
    public void prefill(String q) {
        input.setText(q);
        input.requestFocusInWindow();
    }

    @Override
    public boolean ask(String q) {
        if (closed || q == null || q.isBlank()) {
            return false;
        }
        input.setText(q);
        if (!isReady() || busy) {
            input.requestFocusInWindow();
            return false; // waits in the box
        }
        sendOrStop();
        return busy;
    }

    @Override
    public void stop() {
        if (busy) {
            sendOrStop();
        }
    }

    @Override
    public boolean isReady() {
        return state != null && state.ready();
    }

    @Override
    public boolean isAnswering() {
        return busy;
    }

    @Override
    public LogsiftContext context() {
        return context;
    }

    @Override
    public AssistantViewActions actions() {
        return actions;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    private boolean closed;

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        gate.cancel();
        service.removeEngineChanged(engineChanged);
        contextTimer.stop();
        working.stop();
        closeSession();
        imageWork.shutdownNow();
        if (actions != null) {
            actions.update();
        }
        fireClosed();
        host.closed();
    }

    /** A word in the status line (a link that couldn't open). */
    void say(String text) {
        status.setText(text);
    }

    // ---------------------------------------------------------------- for the actions

    boolean hasQuestion() {
        return !input.getText().isBlank();
    }

    void sendForActions() {
        if (!busy) {
            sendOrStop();
        }
    }

    void showChats() {
        showHistory();
    }

    void openSettingsForActions() {
        host.openSettings();
    }

    void stepText(int by) {
        ChatFonts.step(service, by);
    }

    // ---------------------------------------------------------------- for tests

    ChatService serviceForTest() {
        return service;
    }

    JButton moveButtonForTest() {
        return move;
    }

    /** What a tool's row offers here. */
    List<String> toolActionsForTest(ChatMessage tool) {
        return new ChatEntryView(tool, transcriptActions).toolActions();
    }

    void linkForTest(String href) {
        openLink(null, href);
    }

    void linkForTest(ChatMessage from, String href) {
        openLink(from, href);
    }

    void toolActionForTest(ChatMessage tool, String what) {
        toolAction(tool, what);
    }

    ChatTranscript transcriptForTest() {
        return transcript;
    }

    ChatHistory historyForTest() {
        return history;
    }

    JTextArea inputForTest() {
        return input;
    }

    void sendForTest() {
        sendOrStop();
    }

    boolean busyForTest() {
        return busy;
    }

    JComboBox<ChatEngine.Model> modelForTest() {
        return model;
    }

    JComboBox<String> effortForTest() {
        return effort;
    }

    String creditsForTest() {
        return credits.getText();
    }

    String statusForTest() {
        return status.getText();
    }

    String titleForTest() {
        return title.getText();
    }

    JPanel chipsForTest() {
        return chips;
    }

    void showHistoryForTest() {
        showHistory();
    }

    String usageForTest() {
        return usageHtml(store, quota, chat == null ? null : store.chat(chat.id()));
    }

    ChatInfo chatForTest() {
        return chat;
    }

    /** The questions the welcome offers. */
    List<String> examplesForTest() {
        List<String> l = new ArrayList<>();
        for (Component c : suggestions.getComponents()) {
            if (c instanceof JButton b && "example".equals(b.getName())) {
                l.add(b.getText());
            }
        }
        return l;
    }

    /** What the welcome offers to set up. */
    List<String> settingsForTest() {
        List<String> l = new ArrayList<>();
        for (Component c : suggestions.getComponents()) {
            if (c.getName() != null && c.getName().startsWith("setting:")) {
                l.add(c.getName().substring("setting:".length()));
            }
        }
        return l;
    }

    void askExampleForTest(String q) {
        for (Component c : suggestions.getComponents()) {
            if (c instanceof JButton b && q.equals(b.getText())) {
                b.doClick();
                return;
            }
        }
        throw new IllegalArgumentException("no example " + q);
    }

    void refreshContextForTest() {
        lastContextKey = "";
        refreshContext();
    }

    /** HTML escaping for labels. */
    static final class ChatMarkdownEsc {
        static String esc(String s) {
            return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}
