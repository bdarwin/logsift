package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A window that stops answering is noted, with where it was; one that answers isn't. */
class UiStallsTest {
    @TempDir
    Path dir;

    static void blockTheWindowFor(long ms) throws InterruptedException {
        Thread.sleep(ms);
    }

    @Test
    void aStopIsWrittenWithWhereTheWindowWas() throws Exception {
        Path log = dir.resolve("ui-stalls.log");
        UiStalls.start(log, 300);
        try {
            Thread.sleep(700); // answering: nothing written
            assertFalse(Files.exists(log), "nothing while the window answers");
            SwingUtilities.invokeAndWait(() -> {
                try {
                    blockTheWindowFor(1200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            long until = System.currentTimeMillis() + 5000;
            while ((!Files.exists(log) || !Files.readString(log).contains("answered again")) && System.currentTimeMillis() < until) {
                Thread.sleep(50);
            }
            String s = Files.readString(log);
            assertTrue(s.contains("the window hasn't answered for 300 ms"), s);
            assertTrue(s.contains("it answered again after"), s);
            assertTrue(s.contains("UiStallsTest.blockTheWindowFor"), "where it was: " + s);
            assertTrue(s.lines().filter(l -> l.contains("hasn't answered")).count() == 1, "once per stop: " + s);
        } finally {
            UiStalls.stop();
        }
    }
}
