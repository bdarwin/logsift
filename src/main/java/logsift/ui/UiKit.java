package logsift.ui;

import java.awt.Font;
import javax.swing.JToggleButton;

/**
 * Small helpers shared by the log viewer and the window. They live apart from {@link MainFrame}
 * so a log viewer in another program never loads the window class (and the settings it reads
 * when it loads).
 */
final class UiKit {
    private UiKit() {}

    /** The menu shortcut key (⌘ on macOS, Ctrl elsewhere), also without a display (tests, servers). */
    static int menuMask() {
        return java.awt.GraphicsEnvironment.isHeadless()
                ? (isMac() ? java.awt.event.InputEvent.META_DOWN_MASK : java.awt.event.InputEvent.CTRL_DOWN_MASK)
                : java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
    }

    static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase().contains("mac");
    }

    /** A small bold toggle for a search box's options (Aa, W, .*). */
    static JToggleButton toggle(String text, String tip) {
        JToggleButton b = new JToggleButton(text);
        b.setToolTipText(tip);
        b.setFocusable(false);
        b.putClientProperty("JButton.buttonType", "toolBarButton");
        b.setFont(b.getFont().deriveFont(Font.BOLD, b.getFont().getSize2D() - 1));
        return b;
    }

    /** "Logsift may use 2.0 GB; close other tabs to free some" (after running out of memory). */
    static String memoryAdvice() {
        return "Logsift may use " + humanBytes(Runtime.getRuntime().maxMemory()) + "; close other tabs to free some";
    }

    static String humanBytes(long b) {
        if (b < 1024) {
            return b + " B";
        }
        String[] u = {"KB", "MB", "GB", "TB"};
        double v = b;
        int i = -1;
        while (v >= 1024 && i < u.length - 1) {
            v /= 1024;
            i++;
        }
        return String.format("%.2f %s", v, u[i]);
    }
}
