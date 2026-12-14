package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

/** The quick start in docs/guide/embedding.md compiles against Logsift as it is now. */
class EmbeddingGuideTest {
    @Test
    void theQuickStartCompiles(@TempDir Path tmp) throws Exception {
        String guide = Files.readString(Path.of("docs/guide/embedding.md")).replace("\r\n", "\n"); // Windows checkouts have CRLF
        int from = guide.indexOf("## Quick start");
        assertTrue(from >= 0, "the guide has a Quick start");
        int open = guide.indexOf("```java\n", from);
        int close = guide.indexOf("\n```", open + 8);
        String code = guide.substring(open + 8, close);
        assertTrue(code.contains("public class QuickStart"), "the first Java block of the quick start is the program");

        Path src = tmp.resolve("QuickStart.java");
        Files.writeString(src, code);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        StringWriter out = new StringWriter();
        try (StandardJavaFileManager files = javac.getStandardFileManager(null, null, null)) {
            Iterable<? extends JavaFileObject> units = files.getJavaFileObjects(src);
            boolean ok = javac.getTask(out, files, null,
                    List.of("-proc:none", "-d", tmp.toString(), "-cp", System.getProperty("java.class.path")),
                    null, units).call();
            assertTrue(ok, "the quick start compiles:\n" + out);
        }
        assertEquals(true, Files.exists(tmp.resolve("QuickStart.class")));
    }
}
