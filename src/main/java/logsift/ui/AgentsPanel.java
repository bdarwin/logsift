package logsift.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import logsift.agent.AgentSettings;
import logsift.agent.Masking;

/**
 * Settings → Agents: how to let a coding agent (GitHub Copilot…) use Logsift's analyses, what
 * is masked in what goes to it, and which folders it may read.
 */
final class AgentsPanel extends JPanel {
    private final JCheckBox secrets = new JCheckBox("Secrets: passwords, tokens, keys, card numbers");
    private final JCheckBox emails = new JCheckBox("Email addresses");
    private final JCheckBox ips = new JCheckBox("IP addresses");
    private final JCheckBox changes = new JCheckBox("Let agents change things: save new files (exported lines, "
            + "merge results), bookmarks, log formats, log locations");
    private final JTextArea custom = new JTextArea(3, 30);
    private final DefaultListModel<Path> roots = new DefaultListModel<>();
    private final JComboBox<AgentSettings.Agent> agent = new JComboBox<>(AgentSettings.Agent.values());
    private final JTextArea snippet = new JTextArea(11, 50);
    private final JLabel where = new JLabel();
    private final JLabel saveError = new JLabel(" ");
    private final Path launcher;
    private final Runnable openActivity;

    /**
     * @param launcher     {@code logsift-mcp} on this computer, or null (not installed: a build)
     * @param openActivity opens the log of what agents asked
     */
    AgentsPanel(Path launcher, Runnable openActivity) {
        this(launcher, openActivity, null);
    }

    /** {@code openLocations}: opens Log Locations for Agents (null: no button). */
    AgentsPanel(Path launcher, Runnable openActivity, Runnable openLocations) {
        super(new BorderLayout(0, 10));
        this.openLocations = openLocations;
        this.launcher = launcher;
        this.openActivity = openActivity;
        setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
        JLabel intro = new JLabel("<html>Coding agents such as <b>GitHub Copilot</b> can use Logsift: you ask in the "
                + "agent's chat (<i>why is orders.log full of timeouts?</i>), the agent calls Logsift, and Logsift "
                + "reads the logs, GC logs and thread dumps on this computer and answers with short summaries and "
                + "line numbers. Agents can only read: they can't change files, and look into a running JVM only as you "
                + "allow below.<br><br>"
                + "<b>What Logsift answers goes to the agent's AI provider</b>, under your agreement with them. "
                + "Mask what must not leave this computer below.</html>");
        add(intro, BorderLayout.NORTH);

        JPanel center = new FitsWidth();
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        center.add(setup());
        center.add(Box.createVerticalStrut(12));
        if (openLocations != null) {
            center.add(locations());
            center.add(Box.createVerticalStrut(12));
        }
        center.add(rules());
        center.add(Box.createVerticalStrut(12));
        center.add(jvms());
        add(new JScrollPane(center, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
            {
                setBorder(BorderFactory.createEmptyBorder());
            }
        }, BorderLayout.CENTER);
        load();
    }

    private final Runnable openLocations;
    private final JLabel locationsText = new JLabel();

    /** Where the logs are: what agents know, and the button to tell them more. */
    private JPanel locations() {
        JPanel p = section("Where your logs are");
        locationsText.setAlignmentX(LEFT_ALIGNMENT);
        p.add(locationsText);
        p.add(Box.createVerticalStrut(6));
        JButton open = new JButton("Log Locations…", Icons.of("folder-open"));
        open.setName("agentLocations");
        open.setToolTipText("Tell agents where each service writes its logs and what each file holds");
        open.addActionListener(e -> {
            openLocations.run();
            showLocations();
        });
        open.setAlignmentX(LEFT_ALIGNMENT);
        p.add(open);
        showLocations();
        return p;
    }

    void showLocations() {
        logsift.agent.LogCatalog c = logsift.agent.LogCatalog.load(AppState.home(), null,
                AppState.logLocationProjects());
        List<String> names = new java.util.ArrayList<>();
        c.entries().forEach(e -> names.add(e.service().name()));
        locationsText.setText("<html>" + (names.isEmpty()
                ? "Agents don't know where your logs are yet, so you name a file in each question. Describe your "
                + "services' log folders, and ask “why did orders fail last night?” instead."
                : "Agents know the logs of " + names.size() + (names.size() == 1 ? " service: " : " services: ")
                + LogLocationsDialog.esc(String.join(", ", names.subList(0, Math.min(8, names.size()))))
                + (names.size() > 8 ? ", …" : "") + ". They find them with <b>list_logs</b>.") + "</html>");
    }

    // ---------------------------------------------------------------- set up an agent

    private JPanel setup() {
        JPanel p = section("Set up your agent");
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.add(new JLabel("Agent"), BorderLayout.WEST);
        row.add(agent, BorderLayout.CENTER);
        row.setAlignmentX(LEFT_ALIGNMENT);
        row.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        p.add(row);
        p.add(Box.createVerticalStrut(6));
        where.setAlignmentX(LEFT_ALIGNMENT);
        p.add(where);
        p.add(Box.createVerticalStrut(6));
        snippet.setEditable(false);
        snippet.setFont(new Font(Font.MONOSPACED, Font.PLAIN, snippet.getFont().getSize()));
        snippet.setLineWrap(false);
        JScrollPane sp = new JScrollPane(snippet);
        sp.setAlignmentX(LEFT_ALIGNMENT);
        p.add(sp);
        p.add(Box.createVerticalStrut(6));
        JButton copy = new JButton("Copy", Icons.of("copy"));
        copy.setName("agentCopy");
        copy.setEnabled(launcher != null);
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(snippet.getText()), null));
        JButton activity = new JButton("What Agents Asked…");
        activity.setToolTipText("Opens the list of every call agents made: when, which agent, which tool, how big "
                + "the answer was and how much was masked (never the answers themselves)");
        activity.addActionListener(e -> openActivity.run());
        install.setName("agentInstallSkill");
        install.setToolTipText("Saves the skill in " + logsift.agent.Skill.personalDir() + ", where GitHub Copilot "
                + "finds it");
        install.addActionListener(e -> installSkill());
        JPanel left = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        left.add(copy);
        left.add(Box.createHorizontalStrut(6));
        left.add(install);
        left.add(Box.createHorizontalStrut(8));
        left.add(installed);
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(left, BorderLayout.WEST);
        buttons.add(activity, BorderLayout.EAST);
        buttons.setAlignmentX(LEFT_ALIGNMENT);
        p.add(buttons);
        agent.addActionListener(e -> showSnippet());
        showSnippet();
        return p;
    }

    private final JButton install = new JButton("Install for Me", Icons.of("download"));
    private final JLabel installed = new JLabel();

    /** Saves the skill where Copilot finds a person's skills. */
    private void installSkill() {
        try {
            Path f = logsift.agent.Skill.install(logsift.agent.Skill.personalDir(), snippet.getText());
            installed.setText("Saved as " + f + ". Start the agent again.");
        } catch (IOException e) {
            installed.setText("Can't save it: " + e.getMessage());
        }
    }

    private void showSnippet() {
        AgentSettings.Agent a = (AgentSettings.Agent) agent.getSelectedItem();
        install.setVisible(a == AgentSettings.Agent.SKILL);
        install.setEnabled(launcher != null);
        installed.setText("");
        if (launcher == null) {
            where.setText("<html>logsift-mcp comes with the installed app (and the zip that runs on any Java). "
                    + "This Logsift runs from a build, so there is nothing to point an agent at.</html>");
            snippet.setText("");
            return;
        }
        where.setText("<html>" + AgentSettings.where(a) + "</html>");
        snippet.setText(AgentSettings.snippet(a, launcher, logsift.agent.LogCatalog.load(AppState.home(), null,
                AppState.logLocationProjects())));
        snippet.setCaretPosition(0);
    }

    String snippetText() {
        return snippet.getText();
    }

    JButton installButton() {
        return install;
    }

    String installedText() {
        return installed.getText();
    }

    void selectAgent(AgentSettings.Agent a) {
        agent.setSelectedItem(a);
    }

    // ---------------------------------------------------------------- masking and folders

    private JPanel rules() {
        JPanel p = section("What agents get");
        p.add(note("Mask in answers (applies the next time the agent starts Logsift):"));
        for (JCheckBox c : List.of(secrets, emails, ips)) {
            c.setAlignmentX(LEFT_ALIGNMENT);
            c.addActionListener(e -> save());
            p.add(c);
        }
        p.add(Box.createVerticalStrut(4));
        p.add(note("Your own patterns, one regular expression per line (customer numbers, host names…):"));
        custom.setFont(new Font(Font.MONOSPACED, Font.PLAIN, custom.getFont().getSize()));
        custom.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                save();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                save();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {}
        });
        JScrollPane cs = new JScrollPane(custom);
        cs.setAlignmentX(LEFT_ALIGNMENT);
        p.add(cs);
        p.add(Box.createVerticalStrut(10));

        p.add(note("Folders agents may read (none listed: your home folder). Keys and passwords (~/.ssh, ~/.aws, "
                + "*.pem…) are never read:"));
        JList<Path> list = new JList<>(roots);
        list.setVisibleRowCount(3);
        JButton add = new JButton("Add Folder…", Icons.of("folder-open"));
        JButton remove = new JButton("Remove");
        remove.setEnabled(false);
        list.addListSelectionListener(e -> remove.setEnabled(list.getSelectedIndex() >= 0));
        add.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle("A folder agents may read");
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
                roots.addElement(fc.getSelectedFile().toPath().toAbsolutePath().normalize());
                save();
            }
        });
        remove.addActionListener(e -> {
            for (Path q : list.getSelectedValuesList()) {
                roots.removeElement(q);
            }
            save();
        });
        JPanel buttons = new JPanel();
        buttons.setLayout(new BoxLayout(buttons, BoxLayout.Y_AXIS));
        buttons.add(add);
        buttons.add(Box.createVerticalStrut(6));
        buttons.add(remove);
        JPanel folders = new JPanel(new BorderLayout(8, 0));
        folders.add(new JScrollPane(list), BorderLayout.CENTER);
        folders.add(buttons, BorderLayout.EAST);
        folders.setAlignmentX(LEFT_ALIGNMENT);
        p.add(folders);
        p.add(Box.createVerticalStrut(10));
        changes.setAlignmentX(LEFT_ALIGNMENT);
        changes.addActionListener(e -> save());
        p.add(changes);
        p.add(note("Only in the folders above. Agents never replace or remove a file; without this they only read."));
        saveError.setForeground(Theme.color("Logsift.level.error", 0xDC2626));
        saveError.setAlignmentX(LEFT_ALIGNMENT);
        p.add(saveError);
        return p;
    }

    private boolean loading;

    private void load() {
        loading = true;
        try {
            AgentSettings s = AgentSettings.load(AppState.home());
            secrets.setSelected(s.masking().secrets());
            emails.setSelected(s.masking().emails());
            ips.setSelected(s.masking().ips());
            changes.setSelected(s.allowChanges());
            custom.setText(String.join("\n", s.masking().custom()));
            roots.clear();
            s.roots().forEach(roots::addElement);
        } finally {
            loading = false;
        }
    }

    /** Saves the choices in agent.properties (read by logsift-mcp when an agent starts it). */
    private void save() {
        if (loading) {
            return;
        }
        List<String> patterns = new ArrayList<>();
        for (String line : custom.getText().split("\n")) {
            if (!line.isBlank()) {
                patterns.add(line.strip());
            }
        }
        AgentSettings s = new AgentSettings(new Masking.Options(secrets.isSelected(), emails.isSelected(),
                ips.isSelected(), patterns), Collections.list(roots.elements()), changes.isSelected());
        List<String> bad = new Masking(s.masking()).badPatterns();
        try {
            s.save(AppState.home());
            saveError.setText(bad.isEmpty() ? " " : "Not a valid regular expression (not used): " + bad.get(0));
        } catch (IOException e) {
            saveError.setText("Can't save " + AgentSettings.file(AppState.home()) + ": " + e.getMessage());
        }
    }

    JCheckBox changesBox() {
        return changes;
    }

    JCheckBox secretsBox() {
        return secrets;
    }

    // ---------------------------------------------------------------- running JVMs

    static final String[] ASK_ALLOW_NEVER = {"Ask each time", "Allow without asking", "Never"};
    static final String[] ASK_NEVER = {"Ask each time", "Never"};
    private final java.util.Map<logsift.agent.JvmRules.Action, javax.swing.JComboBox<String>> jvmBoxes =
            new java.util.EnumMap<>(logsift.agent.JvmRules.Action.class);
    private javax.swing.JSpinner maxHeap;

    /** What agents may do to a running JVM: thread dumps, histograms, heap dumps, and how big a heap. */
    private JPanel jvms() {
        JPanel p = section("Running JVMs");
        p.add(note("<div style='width:600px'>What an agent may do to a JVM you named in Log Locations (its JVMs) or "
                + "one running here. Your agent's own chat asks when it can; otherwise Logsift asks in its window "
                + "(open it first).</div>"));
        p.add(Box.createVerticalStrut(6));
        logsift.agent.JvmRules r = logsift.agent.JvmRules.load(AppState.home());
        JPanel grid = new JPanel(new java.awt.GridBagLayout());
        grid.setAlignmentX(LEFT_ALIGNMENT);
        java.awt.GridBagConstraints l = new java.awt.GridBagConstraints();
        l.gridx = 0;
        l.anchor = java.awt.GridBagConstraints.WEST;
        l.insets = new java.awt.Insets(3, 0, 3, 12);
        java.awt.GridBagConstraints f = new java.awt.GridBagConstraints();
        f.gridx = 1;
        f.anchor = java.awt.GridBagConstraints.WEST;
        f.insets = new java.awt.Insets(3, 0, 3, 12);
        java.awt.GridBagConstraints n = new java.awt.GridBagConstraints();
        n.gridx = 2;
        n.anchor = java.awt.GridBagConstraints.WEST;
        n.weightx = 1;
        n.insets = new java.awt.Insets(3, 0, 3, 0);
        Object[][] rows = {
            {logsift.agent.JvmRules.Action.THREAD_DUMP, "Thread dumps", "The JVM pauses for a moment."},
            {logsift.agent.JvmRules.Action.HISTOGRAM, "Heap histograms", "Objects counted by class, without a full "
                    + "GC; about a second's pause per GB."},
            {logsift.agent.JvmRules.Action.HEAP_DUMP, "Heap dumps", "A full GC, then seconds per GB. Saved in "
                    + tilde(AppState.home().resolve("heap-dumps")) + "."},
            {logsift.agent.JvmRules.Action.PROFILE, "Recordings", "Flight Recorder for up to a minute, a few percent "
                    + "slower meanwhile. Saved in " + tilde(AppState.home().resolve("profiles")) + "."},
        };
        for (Object[] row : rows) {
            logsift.agent.JvmRules.Action a = (logsift.agent.JvmRules.Action) row[0];
            String[] choices = a == logsift.agent.JvmRules.Action.HEAP_DUMP || a == logsift.agent.JvmRules.Action.PROFILE
                    ? ASK_NEVER : ASK_ALLOW_NEVER;
            javax.swing.JComboBox<String> box = new javax.swing.JComboBox<>(choices);
            box.setName("jvm." + a.name());
            logsift.agent.JvmRules.Rule now = r.rule(a);
            box.setSelectedIndex(now == logsift.agent.JvmRules.Rule.NEVER ? choices.length - 1
                    : now == logsift.agent.JvmRules.Rule.ALLOW ? 1 : 0);
            box.addActionListener(e -> saveJvms());
            jvmBoxes.put(a, box);
            grid.add(new JLabel((String) row[1]), l);
            grid.add(box, f);
            JLabel help = new JLabel("<html>" + row[2] + "</html>");
            help.setForeground(Theme.uiColor("Label.disabledForeground", java.awt.Color.GRAY));
            grid.add(help, n);
        }
        maxHeap = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(r.maxHeapGb(), 1, 1024, 1));
        maxHeap.setName("jvm.maxHeapGb");
        maxHeap.addChangeListener(e -> saveJvms());
        JPanel heapRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        heapRow.add(maxHeap);
        heapRow.add(Box.createHorizontalStrut(6));
        heapRow.add(new JLabel("GB in use"));
        grid.add(new JLabel("Largest heap"), l);
        grid.add(heapRow, f);
        JLabel heapHelp = new JLabel("<html>Bigger heaps are refused for histograms and heap dumps.</html>");
        heapHelp.setForeground(Theme.uiColor("Label.disabledForeground", java.awt.Color.GRAY));
        grid.add(heapHelp, n);
        p.add(grid);
        return p;
    }

    /** A path under the home folder as ~/… */
    private static String tilde(Path p) {
        String home = System.getProperty("user.home");
        String s = p.toString();
        return home != null && s.startsWith(home + java.io.File.separator) ? "~" + s.substring(home.length()) : s;
    }

    private void saveJvms() {
        logsift.agent.JvmRules r = logsift.agent.JvmRules.DEFAULT.withMaxHeapGb((Integer) maxHeap.getValue());
        for (var e : jvmBoxes.entrySet()) {
            int i = e.getValue().getSelectedIndex();
            boolean last = i == e.getValue().getItemCount() - 1;
            r = r.with(e.getKey(), last ? logsift.agent.JvmRules.Rule.NEVER
                    : i == 1 ? logsift.agent.JvmRules.Rule.ALLOW : logsift.agent.JvmRules.Rule.ASK);
        }
        try {
            r.save(AppState.home());
        } catch (IOException e) {
            saveError.setText("Can't save " + logsift.agent.JvmRules.file(AppState.home()) + ": " + e.getMessage());
        }
    }

    javax.swing.JComboBox<String> jvmBoxForTest(logsift.agent.JvmRules.Action a) {
        return jvmBoxes.get(a);
    }

    javax.swing.JSpinner maxHeapForTest() {
        return maxHeap;
    }

    // ---------------------------------------------------------------- layout

    /** As wide as the tab, never wider: buttons at the right stay in view. */
    private static final class FitsWidth extends JPanel implements javax.swing.Scrollable {
        @Override
        public java.awt.Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle r, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle r, int orientation, int direction) {
            return Math.max(16, r.height - 32);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    private static JPanel section(String title) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder(title),
                BorderFactory.createEmptyBorder(4, 8, 8, 8)));
        p.setAlignmentX(LEFT_ALIGNMENT);
        return p;
    }

    private static JLabel note(String text) {
        JLabel l = new JLabel("<html>" + text + "</html>");
        l.setAlignmentX(LEFT_ALIGNMENT);
        return l;
    }
}
