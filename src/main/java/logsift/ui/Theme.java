package logsift.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import logsift.theme.LogsiftDarkLaf;
import logsift.theme.LogsiftLightLaf;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.Set;
import java.util.function.Supplier;
import javax.swing.UIManager;

/** Colors and fonts for the log views, for light and dark mode. */
final class Theme {
    private Theme() {}

    /** Logsift's own look (the default), or the look Logsift had before it (Classic). */
    enum Style {
        LOGSIFT("Logsift"), CLASSIC("Classic");

        final String label;

        Style(String label) {
            this.label = label;
        }

        /** The style saved as {@code name} (Logsift's when unknown). */
        static Style of(String name) {
            for (Style s : values()) {
                if (s.name().equalsIgnoreCase(name)) {
                    return s;
                }
            }
            return LOGSIFT;
        }
    }

    private static volatile Style style = Style.LOGSIFT;

    static Style style() {
        return style;
    }

    /** Sets the look: its style, light or dark; open windows follow. */
    static void apply(Style s, boolean dark) {
        style = s;
        if (s == Style.LOGSIFT) {
            if (dark) {
                LogsiftDarkLaf.setup();
            } else {
                LogsiftLightLaf.setup();
            }
        } else if (dark) {
            FlatDarkLaf.setup();
        } else {
            FlatLightLaf.setup();
        }
        FlatLaf.updateUI();
    }

    /** Light or dark, in the style chosen last. */
    static void apply(boolean dark) {
        apply(style, dark);
    }

    static boolean isDark() {
        return lafIsDark();
    }

    /** Set by a program embedding a log viewer: whether its look is dark (null: worked out from the look). */
    private static volatile java.util.function.BooleanSupplier darkOverride;

    static void setDarkOverride(java.util.function.BooleanSupplier isDark) {
        darkOverride = isDark;
        refresh();
    }

    /** Reads light or dark again (after the program embedding a viewer switched its look). */
    static void refresh() {
        dark = lafIsDark();
        switches++;
    }

    /**
     * Whether the look is dark: FlatLaf says so; another look (a program embedding a viewer) is
     * dark when its panels are.
     */
    private static boolean lafIsDark() {
        java.util.function.BooleanSupplier o = darkOverride;
        if (o != null) {
            return o.getAsBoolean();
        }
        if (UIManager.getLookAndFeel() instanceof FlatLaf) {
            return FlatLaf.isLafDark();
        }
        Color bg = UIManager.getColor("Panel.background");
        return bg != null && (0.299 * bg.getRed() + 0.587 * bg.getGreen() + 0.114 * bg.getBlue()) < 128;
    }

    // ---------------------------------------------------------------- colors that follow the theme

    /** Dark now, and how many times light and dark were switched: read when a color is painted. */
    private static volatile boolean dark = lafIsDark();
    private static volatile int switches;

    static {
        UIManager.addPropertyChangeListener(e -> {
            if ("lookAndFeel".equals(e.getPropertyName())) {
                dark = lafIsDark();
                switches++;
            }
        });
    }

    /**
     * A color that follows the theme: its value is read when it's painted, as a {@link
     * java.awt.SystemColor}'s is. A label, border or icon given one stays right after a switch
     * between light and dark, without being set again.
     */
    private static final class Live extends Color {
        private final transient Supplier<Color> now;
        /** The value, and the switch it was read after (high 32 bits). */
        private transient volatile long seen;

        Live(Supplier<Color> now) {
            super(now.get().getRGB(), true);
            this.now = now;
            this.seen = ((long) switches << 32) | (now.get().getRGB() & 0xFFFFFFFFL);
        }

        @Override
        public int getRGB() {
            long s = seen;
            int at = switches;
            if ((int) (s >>> 32) != at) {
                s = ((long) at << 32) | (now.get().getRGB() & 0xFFFFFFFFL);
                seen = s;
            }
            return (int) s;
        }
    }

    /** The light or the dark color, whichever the theme is (now and after a switch). */
    static Color pick(Color light, Color dark) {
        return new Live(() -> Theme.dark ? dark : light);
    }

    /**
     * The look's color for a {@code Logsift.*} key, now and after a switch; without one (Classic,
     * or a program's own look) the light or dark color given here, which is Classic's.
     */
    static Color color(String key, Color light, Color dark) {
        return new Live(() -> {
            Color c = UIManager.getColor(key);
            return c != null ? c : Theme.dark ? dark : light;
        });
    }

    static Color color(String key, int light, int dark) {
        return color(key, new Color(light), new Color(dark));
    }

    /** As {@link #color(String, Color, Color)}, with one Classic color for light and dark. */
    static Color color(String key, Color classic) {
        return color(key, classic, classic);
    }

    static Color color(String key, int classic) {
        return color(key, new Color(classic));
    }

    /** A color with another alpha (0-255), following its own color's switches. */
    static Color alpha(Color c, int alpha) {
        return new Live(() -> new Color(c.getRGB() & 0xFFFFFF | (c.getAlpha() * alpha / 255) << 24, true));
    }

    /** "#rrggbb", or "#rrggbbaa" when not opaque (as FlatLaf's styles take them). */
    static String hex(Color c) {
        int rgb = c.getRGB();
        String s = String.format("#%06x", rgb & 0xFFFFFF);
        int a = rgb >>> 24;
        return a == 255 ? s : s + String.format("%02x", a);
    }

    /** Null for a color the look made fully transparent ("none": keep the default). */
    static Color orNone(Color c) {
        return c == null || c.getAlpha() == 0 ? null : c;
    }

    /** Text for a label or button: symbols the look's font lacks swapped for ones it has. */
    static String glyphs(String s) {
        return glyphs(s, UIManager.getFont("Label.font"));
    }

    /** The same, for text in {@code font}; only in Logsift's look (Classic keeps its symbols). */
    static String glyphs(String s, Font font) {
        return UIManager.get("Logsift.log.font") == null ? s : logsift.theme.LogsiftTheme.displayable(s, font);
    }

    /** Whether the look sets {@code key} to true (Logsift's look's touches; off in Classic). */
    static boolean flag(String key) {
        return UIManager.getBoolean(key);
    }

    static Color background() {
        return color("Logsift.log.background", 0xFFFFFF, 0x1E1F22);
    }

    static Color foreground() {
        return color("Logsift.log.foreground", 0x1F1F1F, 0xD4D4D4);
    }

    static Color gutterBackground() {
        return color("Logsift.log.gutterBackground", 0xF3F3F3, 0x26282B);
    }

    static Color gutterForeground() {
        return color("Logsift.log.gutterForeground", 0x9A9A9A, 0x6E7277);
    }

    static Color selection() {
        return color("Logsift.selection", 0xC9DDFB, 0x2F4B73);
    }

    /** Selected characters (in Classic the same as a selected line). */
    static Color textSelection() {
        return color("Logsift.selection.text", 0xC9DDFB, 0x2F4B73);
    }

    /** Selected characters in a view without focus (in Classic the same as an unfocused line). */
    static Color textSelectionInactive() {
        return color("Logsift.selection.text.inactive", 0xD5DEEA, 0x3A3F47);
    }

    static Color selectionInactive() {
        return color("Logsift.selection.inactive", 0xD5DEEA, 0x3A3F47);
    }

    static Color dimmedForeground() {
        return color("Logsift.log.dimmed", 0xB4B8BE, 0x55595F);
    }

    static Color errorMark() {
        return color("Logsift.level.error", 0xE5484D);
    }

    static Color warningMark() {
        return color("Logsift.level.warn", 0xF5A524);
    }

    static Color findMark() {
        return color("Logsift.match.mark", 0xC99700, 0xFFD54F);
    }

    /** Background of every other line: barely visible, just enough to separate lines. */
    static Color stripe() {
        return color("Logsift.log.stripe", 0xF5F7FA, 0x232529);
    }

    static Color currentLine() {
        return color("Logsift.log.currentLine", 0xEEF4FD, 0x262B33);
    }

    /** Header rows of foldable groups (folder search files, Find results searches). */
    static Color groupHeaderForeground() {
        return color("Logsift.group.foreground", 0x1D4ED8, 0x93C5FD);
    }

    static Color groupHeaderBackground() {
        return color("Logsift.group.background", 0xEEF2F7, 0x2A2E35);
    }

    static Color matchLight() {
        return color("Logsift.match", 0xFFD54F);
    }

    static Color matchDark() {
        return color("Logsift.match", 0x8A6A00);
    }

    /**
     * Colors for several searches at once: {highlight light, highlight dark, mark}. The first
     * is the usual yellow.
     */
    static final Color[][] SEARCH_COLORS = {
        {matchLight(), matchDark(), color("Logsift.match.mark", 0xD4A800)},
        {new Color(0xA5E6A9), new Color(0x2F6E3B), new Color(0x2FA84F)},
        {new Color(0xA9CDFF), new Color(0x2E5A94), new Color(0x3B82F6)},
        {new Color(0xFFB8D4), new Color(0x7D3558), new Color(0xEC4899)},
        {new Color(0xFFCC99), new Color(0x80501F), new Color(0xF97316)},
        {new Color(0xD5BEFF), new Color(0x5E4396), new Color(0x8B5CF6)},
        {new Color(0x9FE8E0), new Color(0x1F6B66), new Color(0x14B8A6)}};

    static Color match() {
        return color("Logsift.match", 0xFFD54F, 0x8A6A00);
    }

    static Color marker() {
        return color("Logsift.marker", 0x3B82F6, 0x60A5FA);
    }

    /** Lines between parts: the look's separator color, a hairline in Logsift's look. */
    static Color hairline() {
        return uiColor("Separator.foreground", Color.LIGHT_GRAY);
    }

    private static final String[] MONO_FONTS = {"JetBrains Mono", "Cascadia Mono", "Consolas",
        "Menlo", "SF Mono", "DejaVu Sans Mono", "Liberation Mono", "Ubuntu Mono"};

    private static volatile String fontFamily; // chosen in Settings; null: the first one available

    /** The font for logs (null: pick a good monospaced one). */
    static void setFontFamily(String family) {
        fontFamily = family;
    }

    static String fontFamily() {
        return fontFamily;
    }

    static Font monoFont(float size) {
        String chosen = fontFamily;
        if (chosen != null && fontFamilies().contains(chosen)) {
            return new Font(chosen, Font.PLAIN, 12).deriveFont(size);
        }
        Font look = UIManager.getFont("Logsift.log.font");
        if (look != null) {
            return look.deriveFont(Font.PLAIN, size);
        }
        return new Font(autoFontFamily(), Font.PLAIN, 12).deriveFont(size);
    }

    /** The log font's size when none is chosen: smaller in Logsift's look, as its font is wider. */
    static float defaultFontSize() {
        return UIManager.getFont("Logsift.log.font") != null ? 12f : 13f;
    }

    /** The monospaced font used when none is chosen (the look's, if it has one). */
    static String autoFontFamily() {
        Font look = UIManager.getFont("Logsift.log.font");
        if (look != null) {
            return look.getFamily();
        }
        Set<String> available = fontFamilies();
        for (String name : MONO_FONTS) {
            if (available.contains(name)) {
                return name;
            }
        }
        return Font.MONOSPACED;
    }

    private static Set<String> families;

    private static synchronized Set<String> fontFamilies() {
        if (families == null) {
            families = Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        }
        return families;
    }

    private static java.util.List<String> monospaced;

    /** Finds {@link #monospacedFamilies()} in the background, so Settings opens at once. */
    static void findMonospacedFamiliesInBackground() {
        Thread t = new Thread(Theme::monospacedFamilies, "logsift-fonts");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /**
     * Installed fonts whose letters all have the same width (for the Settings list). Measuring
     * every font takes seconds on a computer with many, so it's done once per run.
     */
    static synchronized java.util.List<String> monospacedFamilies() {
        if (monospaced == null) {
            monospaced = java.util.List.copyOf(measureMonospacedFamilies());
        }
        return monospaced;
    }

    private static java.util.List<String> measureMonospacedFamilies() {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = img.createGraphics();
        for (String f : new java.util.TreeSet<>(fontFamilies())) {
            java.awt.FontMetrics fm = g.getFontMetrics(new Font(f, Font.PLAIN, 12));
            if (fm.charWidth('i') == fm.charWidth('W') && fm.charWidth('i') > 0
                    && new Font(f, Font.PLAIN, 12).canDisplay('a')) {
                out.add(f);
            }
        }
        g.dispose();
        return out;
    }

    /** The look's color for {@code key} (now and after a switch between light and dark). */
    static Color uiColor(String key, Color fallback) {
        return new Live(() -> {
            Color c = UIManager.getColor(key);
            return c != null ? c : fallback;
        });
    }
}
