package logsift.ui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import logsift.core.LogAnalysis;
import logsift.agent.Tool;
import logsift.agent.Workspace;
import logsift.core.SearchQuery;
import logsift.embed.LogsiftTools;

/**
 * The assistant's owner when it is an {@link AssistantView} in another program: what Logsift's
 * window does for its chat, done here with the program's viewers and tools, or handed to the
 * program's {@link AssistantViewHost}. A feature is offered when the host overrides its method.
 */
final class AssistantHostAdapter implements ChatPanel.Host {
    private final AssistantViewHost host;
    private final LogsiftContext context;
    private final logsift.chat.ChatService service;
    private final Workspace workspace;
    private final LogsiftTools.Approver approver;
    private final boolean knowsShown;
    private final boolean opensFiles;
    private final boolean hides;
    private final boolean moves;
    private final boolean ownSettings;
    private ChatPanel panel;
    private boolean released;

    AssistantHostAdapter(AssistantViewHost host, LogsiftContext context, logsift.chat.ChatService service,
                         Workspace workspace, LogsiftTools.Approver approver) {
        this.host = host;
        this.context = context;
        this.service = service;
        this.workspace = workspace;
        this.approver = approver;
        Class<?> c = host.getClass();
        knowsShown = overrides(c, "shownViewer");
        opensFiles = overrides(c, "openFile", Path.class, long.class);
        hides = overrides(c, "hide", AssistantView.class);
        moves = overrides(c, "move", AssistantView.class, AssistantView.Placement.class);
        ownSettings = overrides(c, "showSettings", AssistantView.class);
    }

    void attach(ChatPanel p) {
        this.panel = p;
    }

    /** Whether the host's class overrides this method of {@link AssistantViewHost}. */
    static boolean overrides(Class<?> c, String name, Class<?>... params) {
        try {
            return c.getMethod(name, params).getDeclaringClass() != AssistantViewHost.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- what is offered

    @Override
    public boolean embedded() {
        return true;
    }

    @Override
    public boolean offers(String feature) {
        return switch (feature) {
            case ChatPanel.MOVE -> moves;
            case ChatPanel.CLOSE -> hides;
            case ChatPanel.OPEN_FILE -> opensFiles;
            default -> false; // Logsift's window's own: log locations, GC charts
        };
    }

    @Override
    public boolean knowsShown() {
        return knowsShown;
    }

    @Override
    public List<Path> recentFiles() {
        return List.of(); // Logsift's recent files are Logsift's
    }

    // ---------------------------------------------------------------- the logs

    /** The viewers shared with the tools, by handle: the one shown first. */
    @Override
    public List<ChatPanel.OpenLog> openLogs() {
        List<ChatPanel.OpenLog> out = new ArrayList<>();
        LogViewer shown = shown();
        for (Map.Entry<String, LogAnalysis> e : workspace.logs().entrySet()) {
            LogViewer v = LogViewer.shared(e.getValue().document());
            if (v == null) {
                continue; // a log the tools opened themselves
            }
            Path p = v.path();
            ChatPanel.OpenLog o = new ChatPanel.OpenLog(e.getKey(), p.getFileName().toString(), p.toString(),
                    v.lineCount(), v instanceof LogTab t && t.mainView().isGrid());
            if (v == shown) {
                out.add(0, o);
            } else {
                out.add(o);
            }
        }
        return out;
    }

    private LogViewer shown() {
        if (!knowsShown) {
            return null;
        }
        LogViewer v = host.shownViewer();
        return v == null || v.isClosed() ? null : v;
    }

    @Override
    public long[] chosenLines() {
        LogViewer v = shown();
        long[] l = v instanceof LogTab t ? t.chosenLines() : null;
        return l == null ? null : new long[] {l[0] + 1, l[1] + 1};
    }

    /** The viewer of a handle in the tools, or null. */
    private LogViewer viewerOf(String handle) {
        LogAnalysis a = handle == null ? null : workspace.logs().get(handle);
        return a == null ? null : LogViewer.shared(a.document());
    }

    /** An open viewer of this file (as the chat says it was), or null. */
    private LogViewer viewerOfFile(String file) {
        for (LogAnalysis a : workspace.logs().values()) {
            LogViewer v = LogViewer.shared(a.document());
            if (v != null && v.path().toString().equals(file)) {
                return v;
            }
        }
        return null;
    }

    @Override
    public void showLines(String handle, long from, long to) {
        showLines(handle, null, from, to);
    }

    @Override
    public void showLines(String handle, String file, long from, long to) {
        LogViewer v = file != null ? viewerOfFile(file) : null;
        if (v == null) {
            v = viewerOf(handle);
        }
        if (v != null) {
            ((LogTab) v).showLines(from - 1, to - 1);
            host.openLine(v, from, to);
            return;
        }
        Path p = file != null ? logsift.chat.ChatHandles.openable(file) : null;
        if (p == null) {
            Path shownAs = workspace.shownPath(handle);
            p = shownAs == null ? null : logsift.chat.ChatHandles.openable(shownAs.toString());
        }
        if (p != null && opensFiles) {
            host.openFile(p, from);
        } else if (panel != null) {
            panel.say("That log isn't open here any more");
        }
    }

    @Override
    public void openFile(Path file, long line) {
        LogViewer v = viewerOfFile(file.toAbsolutePath().normalize().toString());
        if (v != null) {
            if (line > 0) {
                ((LogTab) v).showLines(line - 1, line - 1);
                host.openLine(v, line, line);
            } else {
                host.showViewer(v);
            }
        } else if (opensFiles) {
            host.openFile(file, line);
        }
    }

    @Override
    public void openHeapDump(Path file) {
        if (opensFiles) {
            host.openFile(file, 0);
        }
    }

    @Override
    public void find(String handle, String text) {
        LogViewer v = viewerOf(handle);
        if (v != null) {
            v.searchAll(SearchQuery.literal(text));
            host.showViewer(v);
        }
    }

    @Override
    public void query(String handle, String sql) {
        LogViewer v = viewerOf(handle);
        if (v instanceof LogTab t) {
            t.showQuery();
            t.queryPanel().runQuery(sql);
            host.showViewer(v);
        }
    }

    @Override
    public Workspace workspace() {
        return workspace;
    }

    @Override
    public logsift.agent.LogCatalog catalog() {
        return workspace.catalog();
    }

    // ---------------------------------------------------------------- the view

    @Override
    public void closeChat() {
        if (hides && panel != null) {
            host.hide(panel);
        }
    }

    @Override
    public void showChat() {
        if (panel != null) {
            host.showAssistant(panel);
        }
    }

    @Override
    public logsift.chat.ChatInstructions.Where where() {
        AssistantView.Placement p = host.placement();
        return (p == null ? AssistantView.Placement.TAB : p).where();
    }

    @Override
    public void moveChat(logsift.chat.ChatInstructions.Where to) {
        if (moves && panel != null) {
            host.move(panel, AssistantView.Placement.of(to));
        }
    }

    @Override
    public void openSettings() {
        if (panel == null) {
            return;
        }
        if (ownSettings) {
            host.showSettings(panel);
            return;
        }
        AssistantPanel page = new AssistantPanel(service, workspace::catalog, null, null, false);
        java.awt.Window owner = javax.swing.SwingUtilities.getWindowAncestor(panel);
        javax.swing.JDialog d = new javax.swing.JDialog(owner, "Assistant Settings",
                java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        d.setName("assistantSettings");
        d.add(page, java.awt.BorderLayout.CENTER);
        javax.swing.JButton close = new javax.swing.JButton("Close");
        close.addActionListener(e -> d.dispose());
        javax.swing.JPanel south = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT));
        south.add(close);
        d.add(south, java.awt.BorderLayout.SOUTH);
        d.getRootPane().setDefaultButton(close);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), javax.swing.KeyStroke.getKeyStroke("ESCAPE"),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setDefaultCloseOperation(javax.swing.WindowConstants.DISPOSE_ON_CLOSE);
        d.setSize(760, 640);
        d.setLocationRelativeTo(owner);
        lastSettingsForTest = d;
        d.setVisible(true);
    }

    /** For tests: the settings dialog shown last. */
    static javax.swing.JDialog lastSettingsForTest;

    @Override
    public void answered(String chat) {
        if (panel != null) {
            host.answered(panel, chat);
        }
    }

    @Override
    public void closed() {
        if (!released) {
            released = true;
            context.releaseChat(service);
        }
    }

    // ---------------------------------------------------------------- asking the person

    /**
     * The gate for the assistant's own calls: files and web addresses it wasn't given are asked
     * in the chat (as its settings say); a running program or a change goes to the program's
     * approver when it gave one, else to the chat too.
     */
    @Override
    public Workspace.Gate gate(Workspace.Gate chat) {
        if (approver == null) {
            return chat;
        }
        return new Workspace.Gate() {
            @Override
            public void allow(String what, Path where) throws Tool.Failure, InterruptedException {
                chat.allow(what, where);
            }

            @Override
            public void allowUrl(String what, String url) throws Tool.Failure, InterruptedException {
                chat.allowUrl(what, url);
            }

            @Override
            public void approve(String what, String key, String detail) throws Tool.Failure, InterruptedException {
                if (!approver.approve(what, detail == null ? "" : detail)) {
                    throw new Tool.Failure("The person said no to: " + what + ". Don't ask again for it in this answer; "
                            + "say what it would have shown, or work from the logs.");
                }
            }

            @Override
            public void allowChange(String what, Path where) throws Tool.Failure, InterruptedException {
                if (!approver.approve(what, where == null ? "" : where.toString())) {
                    throw new Tool.Failure("The person said no to: " + what + ". Tell them what you would have changed.");
                }
            }
        };
    }
}
