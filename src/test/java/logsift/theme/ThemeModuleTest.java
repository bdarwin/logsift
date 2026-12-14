package logsift.theme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.swing.LookAndFeel;
import javax.swing.UIDefaults;
import org.junit.jupiter.api.Test;

/**
 * Logsift's look as a jar of its own: it loads with only FlatLaf beside it, its light and dark
 * themes set the same keys, and violet is only for AI.
 */
class ThemeModuleTest {
    private static final Path DIR = Path.of("src/theme/resources/logsift/theme");

    @Test
    void loadsWithOnlyFlatLafBesideIt() throws Exception {
        String cp = System.getProperty("logsift.themeClasspath");
        assertNotNull(cp, "the build passes the theme jar and FlatLaf's jars");
        List<URL> urls = new ArrayList<>();
        for (String p : cp.split(File.pathSeparator)) {
            urls.add(new File(p).toURI().toURL());
        }
        assertTrue(urls.stream().anyMatch(u -> u.getPath().contains("logsift-theme-")), cp);
        assertTrue(urls.stream().noneMatch(u -> u.getPath().matches(".*/logsift-\\d.*")), "no Logsift jar: " + cp);
        try (URLClassLoader alone = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            assertThrows(ClassNotFoundException.class, () -> alone.loadClass("logsift.ui.Theme"));
            for (String name : List.of("logsift.theme.LogsiftDarkLaf", "logsift.theme.LogsiftLightLaf")) {
                Class<?> c = alone.loadClass(name);
                LookAndFeel laf = (LookAndFeel) c.getDeclaredConstructor().newInstance();
                UIDefaults d = laf.getDefaults();
                boolean dark = name.contains("Dark");
                assertEquals(dark ? new Color(0x0E0E11) : Color.WHITE, d.getColor(LogsiftTheme.LOG_BACKGROUND), name);
                assertEquals(dark ? new Color(0x9B8AFF) : new Color(0x6E56F8), d.getColor(LogsiftTheme.AI), name);
                assertEquals(dark ? new Color(0x08080A) : new Color(0xF3F3F5), d.getColor("Panel.background"), name);
                assertTrue(d.getBoolean("Logsift.log.ticks"), name);
                Font mono = d.getFont(LogsiftTheme.LOG_FONT);
                assertNotNull(mono, name);
                assertEquals("JetBrains Mono", mono.getFamily(), name);
                Method setup = c.getMethod("setup");
                assertEquals(boolean.class, setup.getReturnType(), "LogsiftDarkLaf.setup() as FlatLaf's themes have");
            }
        }
    }

    @Test
    void everyKeyResolvesInLightAndDark() throws Exception {
        for (LookAndFeel laf : new LookAndFeel[] {new LogsiftDarkLaf(), new LogsiftLightLaf()}) {
            UIDefaults d = laf.getDefaults();
            for (String key : logsiftKeys(DIR.resolve(laf.getClass().getSimpleName() + ".properties")).keySet()) {
                assertNotNull(d.get(key), laf.getName() + ": " + key);
            }
            for (String key : List.of(LogsiftTheme.CHROME, LogsiftTheme.LOG_BACKGROUND, LogsiftTheme.PANEL,
                    LogsiftTheme.RAISED, LogsiftTheme.TEXT, LogsiftTheme.MUTED, LogsiftTheme.FAINT, LogsiftTheme.HAIRLINE,
                    LogsiftTheme.ERROR, LogsiftTheme.WARN, LogsiftTheme.OK, LogsiftTheme.AI, LogsiftTheme.AI_TEXT,
                    LogsiftTheme.AI_LINE, LogsiftTheme.MATCH, LogsiftTheme.SELECTION)) {
                assertNotNull(d.getColor(key), laf.getName() + ": " + key);
            }
        }
    }

    @Test
    void lightAndDarkSetTheSameKeys() throws Exception {
        Set<String> dark = keys(DIR.resolve("LogsiftDarkLaf.properties"));
        Set<String> light = keys(DIR.resolve("LogsiftLightLaf.properties"));
        assertEquals(dark, light);
    }

    @Test
    void everyKeyLogsiftReadsIsInTheTheme() throws Exception {
        Set<String> used = new TreeSet<>();
        Pattern p = Pattern.compile("\"(Logsift\\.[A-Za-z0-9.]+?)(\"|\\.\" \\+)");
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                Matcher m = p.matcher(Files.readString(f));
                while (m.find()) {
                    if (m.group(2).equals("\"")) {
                        used.add(m.group(1));
                    }
                }
            }
        }
        assertTrue(used.size() > 50, used.toString());
        Set<String> theme = logsiftKeys(DIR.resolve("LogsiftDarkLaf.properties")).keySet();
        Set<String> missing = new TreeSet<>(used);
        missing.removeAll(theme);
        assertEquals(Set.of(), missing, "keys Logsift reads that the theme doesn't set");
    }

    /** Violet (hue 235°-300°) only for keys about AI: the assistant and what a model wrote. */
    @Test
    void violetMeansAi() throws Exception {
        for (String file : List.of("LogsiftDarkLaf.properties", "LogsiftLightLaf.properties")) {
            for (String line : Files.readAllLines(DIR.resolve(file))) {
                if (line.isBlank() || line.startsWith("#") || !line.contains("=")) {
                    continue;
                }
                String key = line.substring(0, line.indexOf('=')).trim();
                boolean ai = key.startsWith("Logsift.ai") || key.endsWith(".aiBox") || key.endsWith(".aiSend");
                Matcher m = Pattern.compile("#([0-9A-Fa-f]{6})([0-9A-Fa-f]{2})?").matcher(line.substring(line.indexOf('=')));
                while (m.find()) {
                    Color c = new Color(Integer.parseInt(m.group(1), 16));
                    if (m.group(2) != null && Integer.parseInt(m.group(2), 16) == 0) {
                        continue; // none
                    }
                    assertTrue(ai || !violet(c), file + ": " + line);
                }
            }
        }
    }

    private static String interFamilies() {
        return java.util.Arrays.stream(java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames())
                .filter(f -> f.toLowerCase(java.util.Locale.ROOT).contains("inter")).toList().toString();
    }

    @Test
    void symbolsInterLacksAreSwapped() throws Exception {
        LookAndFeel was = javax.swing.UIManager.getLookAndFeel();
        Font inter;
        try {
            assertTrue(LogsiftDarkLaf.setup());
            inter = javax.swing.UIManager.getFont("Label.font");
            assertTrue(LogsiftTheme.isInstalled());
        } finally {
            javax.swing.UIManager.setLookAndFeel(was);
        }
        assertEquals("Inter", inter.getFamily(), "Label.font: " + inter + ", fonts: " + interFamilies());
        // The look's font may borrow symbols from other fonts (Windows, Linux) or not (macOS):
        // either way what it's given to draw, it can draw.
        for (String t : List.of("Format: CSV ▾", "id  ✕", "▥ Columns", "a ∗ b ⋯")) {
            String shown = LogsiftTheme.displayable(t, inter);
            assertTrue(inter.canDisplayUpTo(shown) < 0, t + " shows as " + shown + " in " + inter);
        }
        // Inter itself, with no borrowing, lacks ▾ and ✕: they're swapped for ones it has.
        Font bare;
        try (var in = com.formdev.flatlaf.fonts.inter.FlatInterFont.class.getResourceAsStream("Inter-Regular.otf")) {
            bare = Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(12f);
        }
        assertFalse(bare.canDisplay('▾'));
        assertEquals("Format: CSV ⌄", LogsiftTheme.displayable("Format: CSV ▾", bare));
        assertEquals("id  ×", LogsiftTheme.displayable("id  ✕", bare));
        assertEquals("Columns", LogsiftTheme.displayable("▥ Columns", bare));
        Font dialog = new Font(Font.DIALOG, Font.PLAIN, 12);
        String plain = "no symbols here";
        assertEquals(plain, LogsiftTheme.displayable(plain, inter));
        if (dialog.canDisplay('▾')) {
            assertEquals("Format: CSV ▾", LogsiftTheme.displayable("Format: CSV ▾", dialog), "a font with ▾ keeps it");
        }
    }

    private static boolean violet(Color c) {
        float[] hsb = Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null);
        float hue = hsb[0] * 360;
        return hsb[1] > 0.25f && hsb[2] > 0.2f && hue >= 235 && hue <= 300;
    }

    private static Set<String> keys(Path file) throws Exception {
        Set<String> out = new TreeSet<>();
        for (String line : Files.readAllLines(file)) {
            if (!line.isBlank() && !line.startsWith("#") && line.contains("=")) {
                out.add(line.substring(0, line.indexOf('=')).trim());
            }
        }
        return out;
    }

    private static Map<String, String> logsiftKeys(Path file) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : Files.readAllLines(file)) {
            if (line.startsWith("Logsift.")) {
                out.put(line.substring(0, line.indexOf('=')).trim(), line.substring(line.indexOf('=') + 1).trim());
            }
        }
        return out;
    }
}
