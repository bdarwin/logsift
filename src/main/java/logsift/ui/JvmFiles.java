package logsift.ui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.regex.Pattern;
import logsift.core.LogDocument;
import logsift.jvm.DumpParser;
import logsift.jvm.GcLog;
import logsift.jvm.GcReport;
import logsift.jvm.ThreadDump;

/**
 * Reading a Java program's files for the thread dump, GC and profile views: what Logsift's window
 * does before it opens one of their tabs, and what a {@link JvmView} does in another program.
 * Called in the background.
 */
final class JvmFiles {
    private JvmFiles() {}

    /** What a file is, as a {@link JvmView} shows it: NONE when it isn't one of its kinds. */
    static JvmView.Kind kindOf(Path file) {
        return switch (FileKind.of(file)) {
            case HEAP_DUMP -> JvmView.Kind.HEAP_DUMP;
            case PROFILE -> JvmView.Kind.PROFILE;
            case THREAD_DUMP -> JvmView.Kind.THREADS;
            case GC_LOG -> JvmView.Kind.GC;
            case LOG -> looksCollapsed(file) ? JvmView.Kind.PROFILE : JvmView.Kind.NONE;
            default -> JvmView.Kind.NONE;
        };
    }

    private static final Pattern STACK_LINE = Pattern.compile("\\S.*\\s\\d+");

    /** Whether a text file starts like collapsed stacks ("frame;frame;frame 42" lines). */
    static boolean looksCollapsed(Path file) {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(64 * 1024);
        } catch (IOException e) {
            return false;
        }
        String text = new String(head, StandardCharsets.UTF_8);
        String[] lines = text.split("\r?\n");
        int checked = 0;
        boolean stacks = false;
        for (int i = 0; i < lines.length && checked < 20; i++) {
            if (i == lines.length - 1 && head.length == 64 * 1024) {
                break; // cut short
            }
            String l = lines[i].strip();
            if (l.isEmpty()) {
                continue;
            }
            if (!STACK_LINE.matcher(l).matches()) {
                return false;
            }
            stacks |= l.indexOf(';') > 0;
            checked++;
        }
        return stacks;
    }

    /** The thread dumps in a file (jstack, jcmd, kill -3 output, their JSON; Python's), maybe none. */
    static List<ThreadDump> threadDumps(Path file, DoubleConsumer progress, BooleanSupplier cancelled)
            throws Exception {
        try (LogDocument doc = LogDocument.open(file)) {
            waitIndexed(doc, cancelled);
            return DumpParser.scan(doc, progress, cancelled);
        }
    }

    /** A GC log read and explained (no events: none Logsift can read). */
    static GcReport gcReport(Path file, DoubleConsumer progress, BooleanSupplier cancelled) throws Exception {
        try (LogDocument doc = LogDocument.open(file)) {
            return gcReport(doc, progress, cancelled);
        }
    }

    /** The GC lines of a log (open in a tab), read once it is indexed, and explained. */
    static GcReport gcReport(LogDocument doc, DoubleConsumer progress, BooleanSupplier cancelled) throws Exception {
        waitIndexed(doc, cancelled);
        GcLog log = GcLog.parse(GcLog.of(doc), progress, cancelled);
        if (cancelled.getAsBoolean()) {
            throw new CancellationException();
        }
        return GcReport.of(log);
    }

    private static void waitIndexed(LogDocument doc, BooleanSupplier cancelled) throws InterruptedException {
        while (doc.isIndexing()) {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            Thread.sleep(50);
        }
    }
}
