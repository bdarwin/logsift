package logsift.theme;

import com.formdev.flatlaf.FlatLightLaf;

/**
 * Logsift's look, light: a FlatLaf theme. {@code LogsiftLightLaf.setup()} installs it, as does
 * {@code UIManager.setLookAndFeel("logsift.theme.LogsiftLightLaf")}. Its colors are in
 * {@code LogsiftLightLaf.properties} beside this class.
 */
public class LogsiftLightLaf extends FlatLightLaf {
    public static final String NAME = "Logsift Light";

    static {
        LogsiftTheme.registerFonts();
    }

    /** Installs this look (call {@code FlatLaf.updateUI()} after it to switch open windows). */
    public static boolean setup() {
        return setup(new LogsiftLightLaf());
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Logsift's look, light";
    }
}
