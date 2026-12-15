package logsift.forms;

import java.awt.BorderLayout;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.plaf.metal.MetalLookAndFeel;
import logsift.theme.LogsiftTheme;

/**
 * Logsift's forms in a plain window: services to fill in, the grid's actions in the window's
 * Edit menu, and Logsift's look light or dark, or Swing's own (View).
 *
 * <pre>
 *   ./gradlew formsDemo           (-Pdark=true, -Plook=metal)
 * </pre>
 */
public final class FormsDemo {
    private FormsDemo() {}

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            if ("metal".equals(System.getProperty("look"))) {
                try {
                    UIManager.setLookAndFeel(new MetalLookAndFeel());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            } else {
                LogsiftTheme.install(Boolean.getBoolean("dark"));
            }
            LogsiftGrid grid = FormsSample.services();
            JFrame frame = new JFrame("Services");
            JMenuBar bar = new JMenuBar();
            JMenu edit = new JMenu("Edit");
            GridActions a = grid.actions();
            edit.add(a.undo());
            edit.add(a.redo());
            edit.addSeparator();
            edit.add(a.cut());
            edit.add(a.copy());
            edit.add(a.paste());
            edit.addSeparator();
            edit.add(a.fillDown());
            edit.add(a.fillRight());
            edit.add(a.clear());
            edit.addSeparator();
            edit.add(a.insertRowAbove());
            edit.add(a.insertRowBelow());
            edit.add(a.deleteRows());
            bar.add(edit);
            JMenu view = new JMenu("View");
            JMenuItem light = new JMenuItem("Logsift Light");
            light.addActionListener(e -> LogsiftTheme.install(false));
            JMenuItem dark = new JMenuItem("Logsift Dark");
            dark.addActionListener(e -> LogsiftTheme.install(true));
            JMenuItem metal = new JMenuItem("Metal");
            metal.addActionListener(e -> {
                try {
                    UIManager.setLookAndFeel(new MetalLookAndFeel());
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
                SwingUtilities.updateComponentTreeUI(frame);
            });
            view.add(light);
            view.add(dark);
            view.add(metal);
            bar.add(view);
            JMenuItem problems = new JMenuItem("Print Problems");
            problems.addActionListener(e -> grid.problems().forEach(System.out::println));
            view.addSeparator();
            view.add(problems);
            frame.setJMenuBar(bar);
            frame.add(grid, BorderLayout.CENTER);
            frame.setSize(1240, 520);
            frame.setLocationRelativeTo(null);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.setVisible(true);
        });
    }
}
