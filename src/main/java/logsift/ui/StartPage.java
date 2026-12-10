package logsift.ui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.UIManager;

/**
 * What the window shows with nothing open: big buttons for the ways to start (open a log, a
 * folder, a remote log, a JVM...) and the files opened recently.
 */
final class StartPage extends JPanel {

    /** What the buttons do. */
    interface Host {
        void openLogs();

        void openFolder();

        /** Searches every log in a folder (Search in Folder). */
        default void searchFolder() {}

        void openRemote();

        void attachJvm();

        void openThreadDump();

        void openProfile();

        void openHeapDump();

        void openUrl();

        void openRecent(Path file);

        void reopenSession();

        /** A Compare tab: two files chosen side by side. */
        default void compareFiles() {}

        /** The assistant (View → Assistant). */
        default void askAssistant() {}
    }

    private final Host host;
    private final JPanel recent = new JPanel();
    private final List<JButton> actions = new ArrayList<>();

    StartPage(Host host) {
        super(new GridBagLayout());
        this.host = host;
        JPanel col = new JPanel();
        col.setOpaque(false);
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));

        JLabel title = new JLabel("Logsift");
        JLabel tag = new JLabel("Find out what your app did, from its logs to its threads.");
        tag.setFont(UIManager.getFont("Label.font").deriveFont(15f));
        title.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD, 26f));
        JLabel drop = new JLabel("Drop log files, folders or zips anywhere in this window, or:");
        drop.setForeground(Theme.uiColor("Label.disabledForeground", Color.GRAY));
        col.add(left(title));
        col.add(Box.createVerticalStrut(2));
        col.add(left(tag));
        col.add(Box.createVerticalStrut(10));
        col.add(left(drop));
        col.add(Box.createVerticalStrut(18));

        boolean mac = System.getProperty("os.name", "").toLowerCase().contains("mac"); // as UiKit.isMac(), without the window
        String m = mac ? "⌘" : "Ctrl+";
        String sm = mac ? "⇧⌘" : "Ctrl+Shift+";
        // the assistant first, across the width: asking is the quickest way in
        JButton ask = action("sparkles", "Ask the Assistant…", m + "I",
                "GitHub Copilot or Claude Code reads your logs, dumps and JVMs with you", host::askAssistant);
        ask.setIcon(Icons.of("sparkles", ChatColors.accent(), 26));
        ask.setPreferredSize(new Dimension(3 * 268 + 2 * 12, 64));
        ask.setMaximumSize(ask.getPreferredSize());
        col.add(left(ask));
        col.add(Box.createVerticalStrut(12));
        JPanel grid = new JPanel(new GridLayout(0, 3, 12, 12));
        grid.setOpaque(false);
        grid.add(action("folder-open", "Open Log…", m + "O", "Files, zips, .gz", host::openLogs));
        grid.add(action("folder-open", "Open Folder…", null, "Its files: open, merge, find in all", host::openFolder));
        grid.add(action("server", "Open Remote…", sm + "O", "A log on another machine (SSH)", host::openRemote));
        grid.add(action("globe", "Open URL…", sm + "U", "A log on a web server", host::openUrl));
        grid.add(action("cpu", "Attach to a JVM…", sm + "J", "Threads, profiles, heap, its logs",
                host::attachJvm));
        grid.add(action("memory-stick", "Open Heap Dump…", null, "What fills the memory, and why",
                host::openHeapDump));
        grid.add(action("activity", "Open Thread Dump…", null, "jstack, jcmd or kill -3 output",
                host::openThreadDump));
        grid.add(action("flame", "Open Profile…", null, "A JFR recording, or saved stacks", host::openProfile));
        grid.add(action("git-compare", "Compare Files…", null, "Two files or folders, side by side", host::compareFiles));
        col.add(left(grid));
        col.add(Box.createVerticalStrut(10));
        // searching a folder without opening it: the same as File → Search in Folder…
        searchFolder.setText("<html>Or <u>Search in Folder…</u> (" + sm + "F): every log in a folder, zips too</html>");
        searchFolder.putClientProperty("JButton.buttonType", "borderless");
        searchFolder.setForeground(Theme.uiColor("Component.accentColor", new Color(0x2563EB)));
        searchFolder.setFocusable(false);
        searchFolder.setIcon(Icons.of("folder-search", Theme.color("Logsift.icon", Theme.uiColor("Component.accentColor", new Color(0x2563EB))), 16));
        searchFolder.addActionListener(e -> host.searchFolder());
        col.add(left(searchFolder));
        col.add(Box.createVerticalStrut(16));

        recent.setOpaque(false);
        recent.setLayout(new BoxLayout(recent, BoxLayout.Y_AXIS));
        col.add(left(recent));
        add(col, new GridBagConstraints());
        refresh();
    }

    private static JComponent left(JComponent c) {
        c.setAlignmentX(LEFT_ALIGNMENT);
        return c;
    }

    private JButton action(String icon, String name, String key, String detail, Runnable r) {
        String sub = Theme.hex(Theme.color("Logsift.html.muted", 0x858B94)); // readable on light and dark
        JButton b = new JButton("<html><b style='font-size:1.1em'>" + name + "</b>"
                + (key == null ? "" : "&nbsp;&nbsp;<span style='color:" + sub + "'>" + key + "</span>")
                + "<br><span style='color:" + sub + "'>" + detail + "</span></html>",
                Icons.of(icon, Theme.color("Logsift.icon", Theme.uiColor("Component.accentColor", new Color(0x2563EB))), 26));
        b.setHorizontalAlignment(SwingConstants.LEFT);
        b.setIconTextGap(14);
        b.setFocusable(false);
        b.putClientProperty("FlatLaf.style", "arc: 14; margin: 14,16,14,18");
        b.setPreferredSize(new Dimension(268, 72));
        b.addActionListener(e -> r.run());
        actions.add(b);
        return b;
    }

    /** Shows the files opened recently (call when the page is shown). */
    void refresh() {
        recent.removeAll();
        List<Path> files = AppState.recentFiles();
        AppState.Session s = AppState.lastSession();
        if (!files.isEmpty() || !s.files().isEmpty()) {
            JLabel h = new JLabel("Recent");
            h.setFont(h.getFont().deriveFont(Font.BOLD));
            recent.add(left(h));
            recent.add(Box.createVerticalStrut(6));
        }
        if (!s.files().isEmpty()) {
            int n = s.files().size();
            recent.add(left(link("Reopen last session (" + n + (n == 1 ? " file" : " files") + ")", null,
                    "rotate-ccw", host::reopenSession)));
        }
        for (Path p : files.subList(0, Math.min(8, files.size()))) {
            Path parent = p.getParent();
            recent.add(left(link(String.valueOf(p.getFileName()), parent == null ? null : parent.toString(), "file-text",
                    () -> host.openRecent(p))));
        }
        recent.revalidate();
        recent.repaint();
    }

    private static JButton link(String name, String where, String icon, Runnable r) {
        String dim = "#858b94";
        JButton b = new JButton("<html>" + escape(name)
                + (where == null ? "" : "&nbsp;&nbsp;<span style='color:" + dim + "'>" + escape(shorten(where))
                + "</span>") + "</html>", Icons.of(icon));
        b.putClientProperty("JButton.buttonType", "borderless");
        b.setHorizontalAlignment(SwingConstants.LEFT);
        b.setFocusable(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setBorder(BorderFactory.createEmptyBorder(3, 2, 3, 6));
        if (where != null) {
            b.setToolTipText(where);
        }
        b.addActionListener(e -> r.run());
        return b;
    }

    private static String shorten(String path) {
        String home = System.getProperty("user.home");
        if (home != null && path.startsWith(home)) {
            path = "~" + path.substring(home.length());
        }
        return path.length() > 70 ? "…" + path.substring(path.length() - 69) : path;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The big buttons' names, for tests. */
    List<String> actionsForTest() {
        List<String> out = new ArrayList<>();
        for (JButton b : actions) {
            out.add(b.getText().replaceAll("<[^>]+>", "|").replaceAll("\\|+", "|").split("\\|")[1]);
        }
        return out;
    }

    private final JButton searchFolder = new JButton();

    JButton searchFolderForTest() {
        return searchFolder;
    }

    JButton actionForTest(String name) {
        for (JButton b : actions) {
            if (b.getText().contains(">" + name + "<")) {
                return b;
            }
        }
        return null;
    }
}
