package logsift.tools;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JToolBar;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.metal.MetalLookAndFeel;
import logsift.embed.LogsiftTools;
import logsift.ui.AssistantView;
import logsift.ui.AssistantViewActions;
import logsift.ui.AssistantViewHost;
import logsift.ui.LogViewer;
import logsift.ui.LogViewerActions;
import logsift.ui.LogViewerHost;
import logsift.ui.LogsiftContext;

/**
 * A program of its own that shows logs with Logsift's viewer: a plain window in Swing's own look
 * (Metal), its own folder for what the viewers remember, the viewer's actions in its menus and
 * toolbar, Logsift's tools seeing the same logs, and Logsift's assistant beside them (asking the
 * person's own GitHub Copilot or Claude Code only when they ask a question).
 *
 * <pre>
 *   ./gradlew embedDemo                                 (a sample log)
 *   ./gradlew embedDemo --args="/var/log/app.log"
 * </pre>
 */
public final class EmbedDemo {
    private EmbedDemo() {}

    private static final List<LogViewer> viewers = new ArrayList<>();
    private static JTabbedPane tabs;
    private static LogsiftContext context;
    private static LogsiftTools tools;
    private static AssistantView assistant;
    private static JSplitPane withAssistant;
    private static final JLabel status = new JLabel(" ");

    public static void main(String[] args) throws Exception {
        Path home = Path.of(args.length > 1 ? args[1] : "build/embed-demo/home").toAbsolutePath();
        Path log = args.length > 0 ? Path.of(args[0]) : sample(home.resolveSibling("sample.log"));
        context = LogsiftContext.of(home);                      // the program's own folder
        tools = LogsiftTools.builder().home(home).root(log.toAbsolutePath().getParent()).client("embed demo").build();
        SwingUtilities.invokeLater(() -> {
            // Logsift's look by default; -Plook=metal shows the viewer in a program's own look
            if ("metal".equals(System.getProperty("look"))) {
                try {
                    UIManager.setLookAndFeel(new MetalLookAndFeel());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            } else {
                logsift.theme.LogsiftTheme.install(Boolean.getBoolean("dark"));
            }
            JFrame f = new JFrame("Office Tool — Logsift viewer demo");
            f.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            tabs = new JTabbedPane();
            // the assistant at the right of the logs, with the same context and tools
            assistant = AssistantView.builder(context).tools(tools).host(ASSISTANT_HOST).build();
            withAssistant = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, tabs, assistant);
            withAssistant.setResizeWeight(1);
            f.add(withAssistant, BorderLayout.CENTER);
            f.add(status, BorderLayout.SOUTH);
            f.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosed(java.awt.event.WindowEvent e) {
                    assistant.close();
                    new ArrayList<>(viewers).forEach(LogViewer::close);
                    tools.close();
                }
            });
            // the menus and toolbar act on the log shown (each viewer has its own actions)
            JToolBar[] bar = {null};
            tabs.addChangeListener(e -> {
                LogViewer shown = shown();
                if (shown != null) {
                    f.setJMenuBar(menus(shown.actions(), assistant.actions()));
                    if (bar[0] != null) {
                        f.remove(bar[0]);
                    }
                    bar[0] = toolbar(shown.actions());
                    f.add(bar[0], BorderLayout.NORTH);
                    f.revalidate();
                }
            });
            openTab(log);
            f.setSize(new Dimension(1500, 860));
            f.setLocationByPlatform(true);
            f.setVisible(true);
            withAssistant.setDividerLocation(1500 - 480);
        });
    }

    /** What the assistant may ask of this program: the log shown, bringing a log forward, hiding. */
    private static final AssistantViewHost ASSISTANT_HOST = new AssistantViewHost() {
        @Override
        public LogViewer shownViewer() {
            return shown();
        }

        @Override
        public void showViewer(LogViewer viewer) {
            for (int i = 0; i < tabs.getTabCount(); i++) {
                java.awt.Component c = tabs.getComponentAt(i);
                if (c == viewer || c instanceof JSplitPane sp && sp.getLeftComponent() == viewer) {
                    tabs.setSelectedIndex(i);
                }
            }
        }

        @Override
        public void openFile(Path file, long line) {
            LogViewer v = openTab(file);
            if (v != null && line > 0) {
                v.goToLine(line);
            }
        }

        @Override
        public void hide(AssistantView view) {
            withAssistant.setDividerLocation(1.0); // folded away; the Assistant menu brings it back
        }

        @Override
        public void answered(AssistantView view, String chat) {
            status.setText("The assistant answered in “" + chat + "”");
        }
    };

    /** What the viewer may ask of this program: here, opening another log, placing a split, the assistant. */
    private static final LogViewerHost HOST = new LogViewerHost() {
        @Override
        public void askAssistant(LogViewer viewer, String question) {
            showAssistant();
            assistant.prefill(question);
        }

        @Override
        public void openAt(Path file, long line) {
            LogViewer v = openTab(file);
            if (v != null) {
                v.goToLine(line);
            }
        }

        @Override
        public List<LogViewer> otherViewers() {
            return List.copyOf(viewers);
        }

        @Override
        public void placeCopy(LogViewer source, LogViewer copy) {
            int i = tabs.indexOfComponent(source);
            if (i < 0) {
                copy.close(); // already split: one copy per tab in this demo
                return;
            }
            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
            tabs.setComponentAt(i, split); // first: moving the viewer out of the tab would close the tab
            split.setLeftComponent(source);
            split.setRightComponent(copy);
            split.setResizeWeight(0.5);
            watch(copy);
        }
    };

    /** The viewer of the selected tab (the left one of a split). */
    private static LogViewer shown() {
        java.awt.Component c = tabs.getSelectedComponent();
        if (c instanceof JSplitPane sp) {
            c = sp.getLeftComponent();
        }
        return c instanceof LogViewer v ? v : null;
    }

    private static LogViewer openTab(Path file) {
        try {
            LogViewer v = LogViewer.opener(context).host(HOST).open(file);
            watch(v);
            tabs.addTab(file.getFileName().toString(), v);
            tabs.setSelectedComponent(v);
            v.shareWith(tools);                                    // the tools see what is shown
            return v;
        } catch (java.io.IOException e) {
            JOptionPane.showMessageDialog(tabs, "Cannot open " + file + ": " + e.getMessage());
            return null;
        }
    }

    private static void watch(LogViewer v) {
        viewers.add(v);
        v.addListener(new LogViewer.Listener() {
            @Override
            public void statusChanged(LogViewer viewer) {
                status.setText(viewer.statusText() + "      " + viewer.positionText());
            }

            @Override
            public void alert(LogViewer viewer, String message, long line) {
                status.setText("Alert: " + message);
            }

            @Override
            public void closed(LogViewer viewer) {
                viewers.remove(viewer);
            }
        });
    }

    /** The assistant back in view, if it was folded away. */
    private static void showAssistant() {
        if (withAssistant.getWidth() - withAssistant.getDividerLocation() < 200) {
            withAssistant.setDividerLocation(withAssistant.getWidth() - 480);
        }
    }

    private static JMenuBar menus(LogViewerActions a, AssistantViewActions ai) {
        JMenuBar bar = new JMenuBar();
        JMenu edit = new JMenu("Edit");
        edit.add(a.find());
        edit.add(a.findNext());
        edit.add(a.findPrevious());
        bar.add(edit);
        JMenu view = new JMenu("View");
        view.add(new JCheckBoxMenuItem(a.follow()));
        view.add(new JCheckBoxMenuItem(a.matchingOnly()));
        view.add(new JCheckBoxMenuItem(a.wrap()));
        view.add(new JCheckBoxMenuItem(a.bottomPanel()));
        view.add(a.split());
        view.add(a.reload());
        bar.add(view);
        JMenu go = new JMenu("Go");
        go.add(a.goToLine());
        go.add(a.goToTime());
        go.add(a.nextError());
        go.add(a.previousError());
        go.addSeparator();
        go.add(a.toggleBookmark());
        go.add(a.nextBookmark());
        go.add(a.previousBookmark());
        bar.add(go);
        JMenu chat = new JMenu("Assistant");
        javax.swing.JMenuItem ask = new javax.swing.JMenuItem("Ask the Assistant…");
        ask.setAccelerator(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_I,
                java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        ask.addActionListener(e -> {
            showAssistant();
            ai.focusInput().actionPerformed(e);
        });
        chat.add(ask);
        chat.add(ai.newChat());
        chat.add(ai.stop());
        chat.add(ai.chats());
        chat.addSeparator();
        chat.add(ai.settings());
        chat.add(ai.audit());
        bar.add(chat);
        return bar;
    }

    private static JToolBar toolbar(LogViewerActions a) {
        JToolBar t = new JToolBar();
        t.setFloatable(false);
        t.add(a.find());
        t.add(a.filters());
        t.add(a.clearAll());
        t.add(a.goToLine());
        JButton ask = new JButton("Tools: list_open");
        ask.addActionListener(e -> {
            JTextArea text = new JTextArea(tools.call("list_open", Map.of()).text(), 8, 60);
            JOptionPane.showMessageDialog(t, new JScrollPane(text), "What Logsift's tools see", JOptionPane.PLAIN_MESSAGE);
        });
        t.add(ask);
        return t;
    }

    /** A small log with errors, a stack trace and times, to try things on. */
    static Path sample(Path file) throws java.io.IOException {
        Files.createDirectories(file.getParent());
        StringBuilder b = new StringBuilder();
        java.time.LocalDateTime t = java.time.LocalDateTime.of(2026, 12, 1, 9, 0);
        String[] users = {"ann", "bob", "cy", "dee"};
        for (int i = 0; i < 5000; i++) {
            t = t.plusNanos(137_000_000L + (i % 7) * 11_000_000L);
            String level = i % 97 == 0 ? "ERROR" : i % 23 == 0 ? "WARN " : "INFO ";
            b.append(t.toString().replace('T', ' ')).append(' ').append(level).append(" [worker-").append(i % 4)
                    .append("] OrderService - order ").append(10_000 + i).append(" for ").append(users[i % 4])
                    .append(i % 97 == 0 ? " failed: timed out after 30000 ms" : " done in " + (20 + i % 80) + " ms")
                    .append('\n');
            if (i % 97 == 0) {
                b.append("java.util.concurrent.TimeoutException: payment service\n")
                        .append("\tat com.example.orders.PaymentClient.charge(PaymentClient.java:88)\n")
                        .append("\tat com.example.orders.OrderService.place(OrderService.java:142)\n");
            }
        }
        Files.writeString(file, b);
        return file;
    }
}
