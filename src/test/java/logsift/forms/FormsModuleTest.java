package logsift.forms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Logsift's forms as a jar of their own: it loads with only the theme jar and FlatLaf beside it,
 * holds only its own classes, uses nothing of Logsift's app, and no violet (that's for AI).
 */
class FormsModuleTest {
    private static List<URL> classpath() throws Exception {
        String cp = System.getProperty("logsift.formsClasspath");
        assertNotNull(cp, "the build passes the forms jar, the theme jar and FlatLaf's jars");
        List<URL> urls = new ArrayList<>();
        for (String p : cp.split(File.pathSeparator)) {
            urls.add(new File(p).toURI().toURL());
        }
        return urls;
    }

    @Test
    void loadsWithOnlyTheThemeAndFlatLafBesideIt() throws Exception {
        List<URL> urls = classpath();
        assertTrue(urls.stream().anyMatch(u -> u.getPath().contains("logsift-forms-")), urls.toString());
        assertTrue(urls.stream().anyMatch(u -> u.getPath().contains("logsift-theme-")), urls.toString());
        assertTrue(urls.stream().noneMatch(u -> u.getPath().matches(".*/logsift-\\d.*")), "no Logsift jar: " + urls);
        assertTrue(urls.stream().allMatch(u -> u.getPath().endsWith(".jar")), "jars only, no classes folders: " + urls);
        try (URLClassLoader alone = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            assertThrows(ClassNotFoundException.class, () -> alone.loadClass("logsift.ui.LogViewer"));
            Class<?> grid = alone.loadClass("logsift.forms.LogsiftGrid");
            Object b = grid.getMethod("builder").invoke(null);
            Class<?> bc = b.getClass();
            bc.getMethod("column", String.class).invoke(b, "name");
            bc.getMethod("key").invoke(b);
            bc.getMethod("column", String.class).invoke(b, "port");
            bc.getMethod("number", long.class, long.class).invoke(b, 1L, 65535L);
            bc.getMethod("rows", List.class).invoke(b, List.of(Map.of("name", "orders", "port", "99999")));
            Object g = bc.getMethod("build").invoke(b);
            Method problems = grid.getMethod("problems");
            List<?> p = (List<?>) problems.invoke(g);
            assertEquals(1, p.size());
            assertEquals("orders, port: Must be from 1 to 65535", p.get(0).toString());
        }
    }

    @Test
    void theJarHoldsOnlyTheForms() throws Exception {
        URL jar = classpath().stream().filter(u -> u.getPath().contains("logsift-forms-")).findFirst().orElseThrow();
        TreeSet<String> other = new TreeSet<>();
        try (JarFile f = new JarFile(new File(jar.toURI()))) {
            f.stream().map(e -> e.getName())
                    .filter(n -> !n.startsWith("META-INF/") && !n.startsWith("logsift/forms/") && !n.equals("logsift/"))
                    .forEach(other::add);
            assertEquals("Logsift forms", f.getManifest().getMainAttributes().getValue("Implementation-Title"));
        }
        assertEquals(new TreeSet<String>(), other);
    }

    @Test
    void usesOnlyTheThemeOfLogsifts() throws Exception {
        Pattern imp = Pattern.compile("(?m)^import (?:static )?(logsift\\.[a-z]+)\\.");
        Pattern hex = Pattern.compile("new Color\\(0x([0-9A-Fa-f]{6})\\)");
        try (Stream<Path> files = Files.walk(Path.of("src/forms/java"))) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                String src = Files.readString(f);
                Matcher m = imp.matcher(src);
                while (m.find()) {
                    assertEquals("logsift.theme", m.group(1), f + " imports " + m.group(0));
                }
                Matcher c = hex.matcher(src);
                while (c.find()) {
                    Color color = new Color(Integer.parseInt(c.group(1), 16));
                    float[] hsb = Color.RGBtoHSB(color.getRed(), color.getGreen(), color.getBlue(), null);
                    float hue = hsb[0] * 360;
                    assertTrue(hsb[1] <= 0.25f || hue < 235 || hue > 300, "violet is for AI: " + f + " " + c.group());
                }
            }
        }
    }
}
