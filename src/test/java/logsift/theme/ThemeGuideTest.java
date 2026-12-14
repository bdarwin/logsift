package logsift.theme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.swing.JTextArea;
import javax.swing.LookAndFeel;
import javax.swing.UIManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The quick start in docs/guide/theme.md compiles with only the theme jar and FlatLaf, and does what it says. */
class ThemeGuideTest {
    @Test
    void theQuickStartCompilesWithTheThemeAlone(@TempDir Path tmp) throws Exception {
        String guide = Files.readString(Path.of("docs/guide/theme.md")).replace("\r\n", "\n"); // Windows checkouts have CRLF
        int from = guide.indexOf("## Quick start");
        assertTrue(from >= 0, "the guide has a Quick start");
        int open = guide.indexOf("```java\n", from);
        int close = guide.indexOf("\n```", open + 8);
        String code = guide.substring(open + 8, close);
        assertTrue(code.contains("public class ThemeQuickStart"), "the first Java block of the quick start is the program");

        Path src = tmp.resolve("ThemeQuickStart.java");
        Files.writeString(src, code);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        StringWriter out = new StringWriter();
        try (StandardJavaFileManager files = javac.getStandardFileManager(null, null, null)) {
            Iterable<? extends JavaFileObject> units = files.getJavaFileObjects(src);
            boolean ok = javac.getTask(out, files, null,
                    List.of("-proc:none", "-d", tmp.toString(), "-cp", System.getProperty("logsift.themeClasspath")),
                    null, units).call();
            assertTrue(ok, "the quick start compiles:\n" + out);
        }
        assertTrue(Files.exists(tmp.resolve("ThemeQuickStart.class")));
    }

    @Test
    void aStyleNamingTheKeysFollowsASwitch() throws Exception {
        LookAndFeel was = UIManager.getLookAndFeel();
        try {
            LogsiftTheme.install(true);
            JTextArea log = new JTextArea("09:00:41.517 ERROR payment timed out");
            log.putClientProperty("FlatLaf.style", "background: $Logsift.log.background; font: $Logsift.log.font");
            assertEquals(new Color(0x0E0E11), log.getBackground());
            assertEquals("JetBrains Mono", log.getFont().getFamily());
            LogsiftTheme.install(false);
            log.updateUI(); // what FlatLaf.updateUI() does for a shown window
            assertEquals(Color.WHITE, log.getBackground());
        } finally {
            UIManager.setLookAndFeel(was);
        }
    }
}
