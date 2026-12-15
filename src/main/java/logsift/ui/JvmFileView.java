package logsift.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridBagLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import logsift.jvm.DumpParser;
import logsift.jvm.GcReport;
import logsift.jvm.Profile;
import logsift.jvm.Profiler;
import logsift.jvm.ThreadDump;

/**
 * A {@link JvmView}: one of Logsift's thread dump, GC, profile, heap dump and heap comparison
 * views (the same components as the tabs of Logsift's window: {@link ThreadsTab}, {@link GcTab},
 * {@link ProfileTab}, {@link HeapDumpTab}, {@link HeapCompareTab}) with the files read as
 * Logsift reads them ({@link JvmFiles}). It never takes dumps, profiles or connects to a JVM:
 * the tabs are made without a running JVM behind them.
 */
final class JvmFileView extends JvmView {
    private final LogsiftContext ctx;
    private final JvmHostAdapter host;
    private final boolean chooser;
    private JvmViewActions actions;
    private boolean closed;

    private Kind kind = Kind.NONE;
    private List<Path> files = List.of();
    /** The view shown: one of the tabs, or null (reading, or a message). */
    private JComponent shown;
    /** Stops the reading of a thread dump, GC log or profile under way. */
    private AtomicBoolean reading;
    /** Counts what was asked to show: work for something no longer asked is dropped. */
    private int generation;
    private String status = "";

    private final JPanel waitPanel = new JPanel(new GridBagLayout());
    private final JLabel waitText = new JLabel(" ");
    private final JProgressBar bar = new JProgressBar(0, 1000);
    private final JButton cancel = new JButton("Cancel");
    private final JPanel messagePanel = new JPanel(new GridBagLayout());
    private final JLabel message = new JLabel(" ");
    private final JButton openButton = new JButton("Open…", Icons.of("folder-open"));

    JvmFileView(LogsiftContext ctx, JvmHostAdapter host, boolean chooser) {
        this.ctx = ctx;
        this.host = host;
        this.chooser = chooser;

        JPanel col = new JPanel();
        col.setOpaque(false);
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        waitText.setFont(waitText.getFont().deriveFont(15f));
        waitText.setAlignmentX(LEFT_ALIGNMENT);
        bar.setAlignmentX(LEFT_ALIGNMENT);
        bar.setPreferredSize(new Dimension(420, 8));
        bar.setMaximumSize(new Dimension(420, 8));
        cancel.setAlignmentX(LEFT_ALIGNMENT);
        cancel.addActionListener(e -> stopReading("Cancelled."));
        col.add(waitText);
        col.add(Box.createVerticalStrut(10));
        col.add(bar);
        col.add(Box.createVerticalStrut(12));
        col.add(cancel);
        waitPanel.add(col);

        JPanel m = new JPanel();
        m.setOpaque(false);
        m.setLayout(new BoxLayout(m, BoxLayout.Y_AXIS));
        message.setAlignmentX(CENTER_ALIGNMENT);
        message.setHorizontalAlignment(JLabel.CENTER);
        openButton.setAlignmentX(CENTER_ALIGNMENT);
        openButton.addActionListener(e -> openDialog());
        m.add(message);
        m.add(Box.createVerticalStrut(14));
        m.add(openButton);
        messagePanel.add(m);
        openButton.setVisible(chooser);

        showMessage("<html><div style='text-align:center'>Open a thread dump, a GC log, a profile (.jfr or collapsed"
                + " stacks) or a heap dump (.hprof).</div></html>", false, "");
    }

    /** Made by {@link JvmView.Builder}: in another program, its shortcuts work without menus. */
    void embedded() {
        actions().bindKeys(this);
    }

    // ---------------------------------------------------------------- what is shown

    private void setCenter(JComponent c) {
        removeAll();
        add(c, BorderLayout.CENTER);
        revalidate();
        repaint();
    }

    /** Closes the view shown and stops what was being read for it. */
    private void closeShown() {
        generation++;
        AtomicBoolean r = reading;
        reading = null;
        if (r != null) {
            r.set(true);
        }
        if (shown instanceof ThreadsTab t) {
            t.close();
        } else if (shown instanceof ProfileTab p) {
            p.close();
        } else if (shown instanceof HeapDumpTab h) {
            h.close();
        } else if (shown instanceof HeapCompareTab h) {
            h.close();
        }
        shown = null;
    }

    private void showMessage(String html, boolean error, String statusText) {
        message.setText(html);
        message.setForeground(error ? Theme.color("Logsift.level.error", 0xDC2626)
                : Theme.uiColor("Label.disabledForeground", Color.GRAY));
        status = statusText;
        setCenter(messagePanel);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Why a file can't be shown, in the view and its status. */
    private void failed(String text) {
        kind = Kind.NONE;
        showMessage("<html><div style='text-align:center;width:460px'>" + esc(text) + "</div></html>", true, text);
        changed();
    }

    private void showWaiting(String text) {
        waitText.setText(text);
        bar.setValue(0);
        bar.setIndeterminate(true);
        status = text;
        setCenter(waitPanel);
    }

    private void stopReading(String why) {
        if (reading != null) {
            closeShown();
            failed(why);
        }
    }

    /** Shows one of the tabs. */
    private void show(JComponent tab, Kind k, List<Path> shownFiles) {
        shown = tab;
        kind = k;
        files = shownFiles;
        setCenter(tab);
        changed();
    }

    /** What is shown changed: the listeners and the actions hear it. */
    private void changed() {
        fireStatus();
        updateActions();
    }

    private void updateActions() {
        if (actions != null) {
            actions.update();
        }
    }

    // ---------------------------------------------------------------- reading

    /** Reads a thread dump file, a GC log or a profile in the background, then shows it. */
    @Override
    public void open(Path file, Kind wanted) {
        Kind asked = wanted;
        checkOpenKind(asked);
        if (closed) {
            return;
        }
        Path abs = file.toAbsolutePath().normalize();
        closeShown();
        int g = generation;
        files = List.of(abs);
        kind = asked == null ? Kind.NONE : asked;
        String name = abs.getFileName() == null ? abs.toString() : abs.getFileName().toString();
        if (asked == Kind.HEAP_DUMP || asked == null && isHprofName(abs)) {
            openHeapDump(abs);
            return;
        }
        AtomicBoolean stop = new AtomicBoolean();
        reading = stop;
        showWaiting("Reading " + name + "…");
        changed();
        Thread t = new Thread(() -> {
            try {
                if (!Files.isRegularFile(abs)) {
                    throw new IOException(Files.isDirectory(abs) ? name + " is a folder: open a file in it"
                            : "There is no file " + abs);
                }
                Kind k = asked != null ? asked : JvmFiles.kindOf(abs);
                switch (k) {
                    case HEAP_DUMP -> later(g, () -> openHeapDump(abs));
                    case THREADS -> {
                        List<ThreadDump> dumps = JvmFiles.threadDumps(abs, progress(g), stop::get);
                        later(g, () -> {
                            if (dumps.isEmpty()) {
                                failed("There is no Java thread dump in " + name + ".");
                            } else {
                                threads(name, dumps, List.of(abs));
                            }
                        });
                    }
                    case GC -> {
                        GcReport r = JvmFiles.gcReport(abs, progress(g), stop::get);
                        later(g, () -> {
                            if (r.log().events().isEmpty()) {
                                failed("There are no garbage collections in " + name + " that Logsift can read.");
                            } else {
                                GcTab tab = new GcTab(name, r, host.opensLines() ? line -> host.openLine(abs, line) : null);
                                show(tab, Kind.GC, List.of(abs));
                            }
                        });
                    }
                    case PROFILE -> {
                        List<Profile> p = Profiler.open(abs);
                        later(g, () -> {
                            ProfileTab tab = new ProfileTab(name, null, p, ctx);
                            tab.onChanged(this::changed);
                            show(tab, Kind.PROFILE, List.of(abs));
                        });
                    }
                    default -> later(g, () -> failed(name + " isn't a thread dump, a GC log, a profile or a heap dump"
                            + " that Logsift can read."));
                }
            } catch (CancellationException e) {
                // stopped: what stopped it says so
            } catch (Exception | OutOfMemoryError e) {
                if (!(e instanceof OutOfMemoryError) && !stop.get()) {
                    logsift.core.Problems.unexpected(e); // a bug, if not a read failure
                }
                String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                later(g, () -> failed("Could not read " + name + ": " + why));
            }
        }, "logsift-jvm-view");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void open(Path file) {
        open(file, null);
    }

    private static boolean isHprofName(Path p) {
        String n = p.getFileName() == null ? "" : p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".hprof") && Files.isRegularFile(p);
    }

    /** Runs {@code r} on the Swing thread if what it is for is still asked for. */
    private void later(int g, Runnable r) {
        SwingUtilities.invokeLater(() -> {
            if (!closed && g == generation) {
                reading = null;
                r.run();
            }
        });
    }

    /** Progress of a reading, shown at most every half percent. */
    private java.util.function.DoubleConsumer progress(int g) {
        int[] last = {-1};
        return f -> {
            int v = (int) Math.round(Math.max(0, Math.min(1, f)) * 1000);
            if (v - last[0] >= 5 || v == 1000) {
                last[0] = v;
                SwingUtilities.invokeLater(() -> {
                    if (!closed && g == generation && shown == null) {
                        bar.setIndeterminate(false);
                        bar.setValue(v);
                    }
                });
            }
        };
    }

    private void threads(String name, List<ThreadDump> dumps, List<Path> shownFiles) {
        ThreadsTab tab = new ThreadsTab(name, dumps, null, ctx);
        tab.onChanged(this::changed);
        show(tab, Kind.THREADS, shownFiles);
    }

    private void openHeapDump(Path abs) {
        HeapDumpTab tab = new HeapDumpTab(HeapDumpTab.local(abs, ctx.home()));
        tab.offer(chooser, host.showsThreads());
        tab.onChanged(this::changed);
        tab.onCompare(this::compareDialog);
        tab.onShowThreads(text -> host.showThreads(abs.getFileName().toString(), text));
        show(tab, Kind.HEAP_DUMP, List.of(abs));
    }

    @Override
    public void showThreadDump(String name, String text) {
        if (closed) {
            return;
        }
        closeShown();
        int g = generation;
        AtomicBoolean stop = new AtomicBoolean();
        reading = stop;
        kind = Kind.THREADS;
        files = List.of();
        showWaiting("Reading " + name + "…");
        changed();
        Thread t = new Thread(() -> {
            try {
                List<ThreadDump> dumps = DumpParser.parse(text.replace("\r\n", "\n"));
                later(g, () -> {
                    if (dumps.isEmpty()) {
                        failed("There is no Java thread dump in " + name + ".");
                    } else {
                        threads(name, dumps, List.of());
                    }
                });
            } catch (RuntimeException e) {
                logsift.core.Problems.unexpected(e);
                later(g, () -> failed("Could not read " + name + ": " + e.getMessage()));
            }
        }, "logsift-jvm-view");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void compareHeapDumps(Path before, Path after) {
        if (closed) {
            return;
        }
        closeShown();
        HeapCompareTab tab = new HeapCompareTab(before, after, ctx.home());
        tab.onChanged(() -> {
            files = tab.files(); // in order once read
            changed();
        });
        show(tab, Kind.HEAP_COMPARE, tab.files());
    }

    // ---------------------------------------------------------------- the person's commands

    /** Open…: another file, chosen by the person. */
    void openDialog() {
        if (!chooser || closed) {
            return;
        }
        Path f = choose("Open a Thread Dump, GC Log, Profile or Heap Dump");
        if (f != null) {
            open(f);
        }
    }

    /** Test hook: what the file chooser answers (null: ask the person). */
    java.util.function.Function<String, Path> chooseForTest;

    private Path choose(String title) {
        if (chooseForTest != null) {
            return chooseForTest.apply(title);
        }
        JFileChooser ch = new JFileChooser();
        ch.setDialogTitle(title);
        if (!files.isEmpty() && files.get(0).getParent() != null) {
            ch.setCurrentDirectory(files.get(0).getParent().toFile());
        }
        return ch.showOpenDialog(this) == JFileChooser.APPROVE_OPTION ? ch.getSelectedFile().toPath() : null;
    }

    boolean canFind() {
        return shown instanceof ThreadsTab || shown instanceof ProfileTab
                || shown instanceof HeapDumpTab h && h.isLoaded();
    }

    boolean canSave() {
        return shown instanceof ThreadsTab || shown instanceof ProfileTab p && p.profile() != null;
    }

    void saveDialog() {
        if (shown instanceof ThreadsTab t) {
            t.saveDialog();
        } else if (shown instanceof ProfileTab p) {
            p.saveDialog();
        }
    }

    boolean canCompareDumps() {
        return chooser && shown instanceof HeapDumpTab h && h.isLoaded() && h.file() != null;
    }

    /** Compare with Another Dump…: an earlier dump of the same program, chosen by the person. */
    void compareDialog() {
        if (!canCompareDumps()) {
            return;
        }
        Path dump = ((HeapDumpTab) shown).file();
        Path other = choose("Compare with Another Heap Dump of the Same Program");
        if (other == null) {
            return;
        }
        if (other.toAbsolutePath().normalize().equals(dump)) {
            JOptionPane.showMessageDialog(this, "Choose another dump of the same program: this is the one shown.",
                    "Compare with Another Dump", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        host.compareHeapDumps(other.toAbsolutePath().normalize(), dump); // put in order by when they were taken
    }

    boolean canShowDumpThreads() {
        return host.showsThreads() && shown instanceof HeapDumpTab h && h.isLoaded() && h.dumpForTest().threadCount() > 0;
    }

    void showDumpThreads() {
        if (canShowDumpThreads()) {
            ((HeapDumpTab) shown).threads();
        }
    }

    // ---------------------------------------------------------------- the public view (JvmView)

    @Override
    public LogsiftContext context() {
        return ctx;
    }

    @Override
    public Kind kind() {
        return kind;
    }

    @Override
    public List<Path> files() {
        return files;
    }

    @Override
    public boolean isBusy() {
        return reading != null || shown instanceof HeapDumpTab h && h.isLoading()
                || shown instanceof HeapCompareTab c && c.isLoading();
    }

    @Override
    public String title() {
        if (shown instanceof ThreadsTab t) {
            return t.title();
        }
        if (shown instanceof GcTab t) {
            return t.title();
        }
        if (shown instanceof ProfileTab t) {
            return t.title();
        }
        if (shown instanceof HeapDumpTab t) {
            return t.title();
        }
        if (shown instanceof HeapCompareTab t) {
            return t.title();
        }
        return files.isEmpty() ? "JVM" : "JVM: " + files.get(0).getFileName();
    }

    @Override
    public String statusText() {
        String s;
        if (shown instanceof ThreadsTab t) {
            s = t.statusText();
        } else if (shown instanceof GcTab t) {
            s = t.statusText();
        } else if (shown instanceof ProfileTab t) {
            s = t.statusText();
        } else if (shown instanceof HeapDumpTab t) {
            s = t.statusText();
        } else if (shown instanceof HeapCompareTab t) {
            s = t.statusText();
        } else {
            s = status;
        }
        return s == null ? "" : s.strip();
    }

    @Override
    public boolean focusFind() {
        if (shown instanceof ThreadsTab t) {
            t.focusSearch();
            return true;
        }
        if (shown instanceof ProfileTab p) {
            p.focusSearch();
            return true;
        }
        if (shown instanceof HeapDumpTab h && h.isLoaded()) {
            h.focusClassFilter();
            return true;
        }
        return false;
    }

    @Override
    public boolean selectThread(String name) {
        return shown instanceof ThreadsTab t && t.selectThreadNamed(name);
    }

    @Override
    public boolean save(Path file) throws IOException {
        if (shown instanceof ThreadsTab t) {
            t.save(file);
            return true;
        }
        if (shown instanceof ProfileTab p && p.profile() != null) {
            p.save(file);
            return true;
        }
        return false;
    }

    @Override
    public boolean hasChooser() {
        return chooser;
    }

    @Override
    public JvmViewActions actions() {
        if (actions == null) {
            actions = new JvmViewActions(this);
        }
        return actions;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closeShown();
        closed = true;
        kind = Kind.NONE;
        files = List.of();
        updateActions();
        fireClosed();
    }

    // ---------------------------------------------------------------- for tests

    JComponent shownForTest() {
        return shown;
    }
}
