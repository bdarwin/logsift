package logsift.theme;

import com.formdev.flatlaf.FlatDarkLaf;

/**
 * Logsift's look, dark: a FlatLaf theme. {@code LogsiftDarkLaf.setup()} installs it, as does
 * {@code UIManager.setLookAndFeel("logsift.theme.LogsiftDarkLaf")}. Its colors are in
 * {@code LogsiftDarkLaf.properties} beside this class.
 */
public class LogsiftDarkLaf extends FlatDarkLaf {
    public static final String NAME = "Logsift Dark";

    static {
        LogsiftTheme.registerFonts();
    }

    /** Installs this look (call {@code FlatLaf.updateUI()} after it to switch open windows). */
    public static boolean setup() {
        return setup(new LogsiftDarkLaf());
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Logsift's look, dark";
    }
}
