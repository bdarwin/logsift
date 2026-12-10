package logsift.theme;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.fonts.inter.FlatInterFont;
import com.formdev.flatlaf.fonts.jetbrains_mono.FlatJetBrainsMonoFont;
import javax.swing.LookAndFeel;
import javax.swing.UIManager;

/**
 * Logsift's look for any Swing program: {@link #install(boolean)} sets it up, light or dark.
 * It is a plain FlatLaf theme ({@link LogsiftLightLaf}, {@link LogsiftDarkLaf}); besides
 * FlatLaf's own keys it sets the {@code Logsift.*} colors named here, which Logsift's views
 * read. Violet ({@link #AI}) is only for what a model wrote or did.
 */
public final class LogsiftTheme {
    private LogsiftTheme() {}

    /** The window around the sheets. */
    public static final String CHROME = "Logsift.chrome";
    /** A log's sheet. */
    public static final String LOG_BACKGROUND = "Logsift.log.background";
    /** Side panels' sheets (the assistant, details). */
    public static final String PANEL = "Logsift.panel";
    /** Chips, a selected tab, a user's message. */
    public static final String RAISED = "Logsift.raised";
    /** Text. */
    public static final String TEXT = "Logsift.text";
    /** Secondary text. */
    public static final String MUTED = "Logsift.muted";
    /** Hints, line numbers, icons at rest. */
    public static final String FAINT = "Logsift.faint";
    /** The thin lines between parts, instead of borders. */
    public static final String HAIRLINE = "Logsift.hairline";
    /** Errors, and only errors (and bad things). */
    public static final String ERROR = "Logsift.level.error";
    /** Warnings. */
    public static final String WARN = "Logsift.level.warn";
    /** Fine. */
    public static final String OK = "Logsift.ok";
    /** What a model wrote or did: the assistant, its tool steps, its links, the ask box. */
    public static final String AI = "Logsift.ai";
    /** The assistant's links and tool names. */
    public static final String AI_TEXT = "Logsift.ai.text";
    /** The assistant's hairlines: its tool steps' trail, the ask box's edge. */
    public static final String AI_LINE = "Logsift.ai.line";
    /** Search matches. */
    public static final String MATCH = "Logsift.match";
    /** A selected line or row: neutral. */
    public static final String SELECTION = "Logsift.selection";
    /** The font of logs (its family; the size is the program's). */
    public static final String LOG_FONT = "Logsift.log.font";

    /**
     * Installs Logsift's look, light or dark, and updates open windows. Call it on the Swing
     * thread; calling it again switches between light and dark.
     */
    public static void install(boolean dark) {
        if (dark) {
            LogsiftDarkLaf.setup();
        } else {
            LogsiftLightLaf.setup();
        }
        FlatLaf.updateUI();
    }

    /** Whether Logsift's look (light or dark) is the current look and feel. */
    public static boolean isInstalled() {
        LookAndFeel laf = UIManager.getLookAndFeel();
        return laf instanceof LogsiftDarkLaf || laf instanceof LogsiftLightLaf;
    }

    /**
     * Text to draw in {@code font}: symbols it lacks swapped for near ones it has (Inter has no ▾
     * or ✕). The theme's labels and buttons do this themselves; use it for text you paint.
     */
    public static String displayable(String text, java.awt.Font font) {
        return Symbols.fix(text, font);
    }

    private static boolean fontsRegistered;

    /** Inter and JetBrains Mono, loaded when first used. */
    static synchronized void registerFonts() {
        if (!fontsRegistered) {
            fontsRegistered = true;
            FlatInterFont.installLazy();
            FlatJetBrainsMonoFont.installLazy();
        }
    }
}
