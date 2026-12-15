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
import logsift.ui.CompareView;
import logsift.ui.CompareViewActions;
import logsift.ui.CompareViewHost;
import logsift.ui.LogViewer;
import logsift.ui.LogViewerActions;
import logsift.ui.LogViewerHost;
import logsift.ui.LogsiftContext;

/**
 * A program of its own that shows logs with Logsift's viewer: a plain window in Swing's own look
 * (Metal), its own folder for what the viewers remember, the viewer's actions in its menus and
 * toolbar, Logsift's tools seeing the same logs, and Logsift's assistant beside them (asking the
 * person's own GitHub Copilot or Claude Code only when they ask a question). Compare opens
 * Logsift's comparison of two files or folders in a tab (two sample tables to start with).
 *
 * <pre>
 *   ./gradlew embedDemo                                 (a sample log)
 *   ./gradlew embedDemo --args="/var/log/app.log"
 * </pre>
 */
public final class EmbedDemo {
    private EmbedDemo() {}

    private static final List<LogViewer> viewers = new ArrayList<>();
    private static final List<CompareView> comparisons = new ArrayList<>();
    private static Path samples;
    private static JTabbedPane tabs;
    private static LogsiftContext context;
    private static LogsiftTools tools;
    private static AssistantView assistant;
    private static JSplitPane withAssistant;
    private static final JLabel status = new JLabel(" ");

    public static void main(String[] args) throws Exception {
        Path home = Path.of(args.length > 1 ? args[1] : "build/embed-demo/home").toAbsolutePath();
        Path log = args.length > 0 ? Path.of(args[0]) : sample(home.resolveSibling("sample.log"));
        samples = sampleTables(home.resolveSibling("tables"));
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
                    new ArrayList<>(comparisons).forEach(CompareView::close);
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
                } else if (tabs.getSelectedComponent() instanceof CompareView c) {
                    f.setJMenuBar(compareMenus(c.actions(), assistant.actions()));
                    if (bar[0] != null) {
                        f.remove(bar[0]);
                        bar[0] = null;
                    }
                    status.setText(c.statusText());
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

    /** What a comparison may ask of this program: a file at a line, a file, two files in a tab of their own. */
    private static final CompareViewHost COMPARE_HOST = new CompareViewHost() {
        @Override
        public void openLine(Path file, long line) {
            LogViewer v = openTab(file);
            if (v != null) {
                v.goToLine(line);
            }
        }

        @Override
        public void openFile(Path file) {
            openTab(file);
        }

        @Override
        public void compareFiles(Path left, Path right) {
            openCompare(left, right);
        }
    };

    /** A comparison in a tab: two files or folders, or (both null) the file browsers to choose them. */
    private static void openCompare(Path left, Path right) {
        CompareView.Builder b = CompareView.builder(context).host(COMPARE_HOST).near(samples);
        if (left != null) {
            b.compare(left, right);
        }
        CompareView c = b.build();
        comparisons.add(c);
        c.addListener(new CompareView.Listener() {
            @Override
            public void statusChanged(CompareView view) {
                int i = tabs.indexOfComponent(view);
                if (i >= 0) {
                    tabs.setTitleAt(i, view.title());
                }
                if (tabs.getSelectedComponent() == view) {
                    status.setText(view.statusText());
                }
            }

            @Override
            public void closed(CompareView view) {
                comparisons.remove(view);
            }
        });
        tabs.addTab(c.title(), c);
        tabs.setSelectedComponent(c);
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
        bar.add(compareMenu(null));
        return bar;
    }

    /** The menus while a comparison is shown: its own actions, with their keys. */
    private static JMenuBar compareMenus(CompareViewActions c, AssistantViewActions ai) {
        JMenuBar bar = new JMenuBar();
        JMenu edit = new JMenu("Edit");
        edit.add(c.find());
        edit.add(c.findNext());
        edit.add(c.findPrevious());
        bar.add(edit);
        JMenu go = new JMenu("Go");
        go.add(c.nextDifference());
        go.add(c.previousDifference());
        bar.add(go);
        JMenu chat = new JMenu("Assistant");
        chat.add(ai.newChat());
        chat.add(ai.chats());
        bar.add(chat);
        bar.add(compareMenu(c));
        return bar;
    }

    private static JMenu compareMenu(CompareViewActions shown) {
        JMenu m = new JMenu("Compare");
        javax.swing.JMenuItem tables = new javax.swing.JMenuItem("Compare the Sample Tables");
        tables.addActionListener(e -> openCompare(samples.resolve("prices-old.csv"), samples.resolve("prices-new.csv")));
        m.add(tables);
        javax.swing.JMenuItem folders = new javax.swing.JMenuItem("Compare the Sample Folders");
        folders.addActionListener(e -> openCompare(samples.resolve("release-1"), samples.resolve("release-2")));
        m.add(folders);
        javax.swing.JMenuItem choose = new javax.swing.JMenuItem("Compare Files…");
        choose.addActionListener(e -> openCompare(null, null));
        m.add(choose);
        if (shown != null) {
            m.addSeparator();
            m.add(new JCheckBoxMenuItem(shown.chooseFiles()));
            javax.swing.JMenuItem close = new javax.swing.JMenuItem("Close This Comparison");
            close.addActionListener(e -> {
                if (tabs.getSelectedComponent() instanceof CompareView c) {
                    tabs.remove(c);
                    c.close();
                }
            });
            m.add(close);
        }
        return m;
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

    /** Two versions of a table (rows in another order, a price changed, a row added) and of a folder. */
    public static Path sampleTables(Path dir) throws java.io.IOException {
        Files.createDirectories(dir);
        StringBuilder a = new StringBuilder("sku,name,price,stock\n");
        StringBuilder b = new StringBuilder("sku,name,price,stock\n");
        String[] names = {"Tea", "Coffee", "Cake", "Milk", "Sugar", "Bread", "Jam", "Honey", "Rice", "Oats"};
        for (int i = 0; i < 200; i++) {
            String row = "A-" + (100 + i) + "," + names[i % names.length] + " " + (i / names.length + 1) + ","
                    + (2 + i % 17) + "." + (i % 10) + "0," + (i * 7 % 50);
            a.append(row).append('\n');
        }
        for (int i = 199; i >= 0; i--) {
            if (i == 42) {
                continue; // removed
            }
            String price = (2 + i % 17) + "." + (i % 10) + "0";
            if (i % 31 == 0) {
                price = (3 + i % 17) + ".49"; // changed
            }
            b.append("A-").append(100 + i).append(',').append(names[i % names.length]).append(' ')
                    .append(i / names.length + 1).append(',').append(price).append(',').append(i * 7 % 50).append('\n');
        }
        b.append("A-900,Pepper 1,4.20,12\n"); // added
        Files.writeString(dir.resolve("prices-old.csv"), a);
        Files.writeString(dir.resolve("prices-new.csv"), b);
        for (String v : List.of("release-1", "release-2")) {
            Path r = Files.createDirectories(dir.resolve(v).resolve("conf"));
            Files.writeString(r.resolve("app.properties"), "port=" + (v.endsWith("1") ? 8080 : 8081) + "\nmode=fast\n");
            Files.writeString(r.getParent().resolve("README.txt"), "The orders service.\n");
        }
        Files.writeString(dir.resolve("release-2").resolve("CHANGES.txt"), "Port 8081.\n");
        return dir;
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
