package logsift.forms;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The quick start in docs/guide/forms.md compiles with only the forms jar, the theme jar and FlatLaf. */
class FormsGuideTest {
    @Test
    void theQuickStartCompilesWithTheFormsAlone(@TempDir Path tmp) throws Exception {
        String guide = Files.readString(Path.of("docs/guide/forms.md")).replace("\r\n", "\n"); // Windows checkouts have CRLF
        int from = guide.indexOf("## Quick start");
        assertTrue(from >= 0, "the guide has a Quick start");
        int open = guide.indexOf("```java\n", from);
        int close = guide.indexOf("\n```", open + 8);
        String code = guide.substring(open + 8, close);
        assertTrue(code.contains("public class FormsQuickStart"), "the first Java block of the quick start is the program");

        Path src = tmp.resolve("FormsQuickStart.java");
        Files.writeString(src, code);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        StringWriter out = new StringWriter();
        try (StandardJavaFileManager files = javac.getStandardFileManager(null, null, null)) {
            Iterable<? extends JavaFileObject> units = files.getJavaFileObjects(src);
            boolean ok = javac.getTask(out, files, null,
                    List.of("-proc:none", "-Xlint:all", "-Werror", "-d", tmp.toString(), "-cp", System.getProperty("logsift.formsClasspath")),
                    null, units).call();
            assertTrue(ok, "the quick start compiles:\n" + out);
        }
        assertTrue(Files.exists(tmp.resolve("FormsQuickStart.class")));
    }
}
