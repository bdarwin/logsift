package logsift.ui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;

/**
 * Notes when the window stops answering: a thread posts a tiny task to the window's thread every
 * half second, and when one waits longer than the limit, writes what the window's thread is doing
 * to {@code ui-stalls.log} in Logsift's folder: at once (a window that never answers again is
 * killed), every 30 s while it stays stopped, and how long it lasted once it answers. Nothing
 * from the logs is in it: only Logsift's own code. With it a "Logsift hung" report says where.
 */
final class UiStalls {
    /** The file keeps its last part only: older stops are dropped past this size. */
    static final long MAX_BYTES = 512 * 1024;

    private UiStalls() {}

    private static volatile Thread watcher;

    /** Starts watching (once), writing stops longer than {@code limitMs} to {@code file}. */
    static synchronized void start(Path file, long limitMs) {
        if (watcher != null) {
            return;
        }
        Thread edt = edt();
        if (edt == null) {
            return;
        }
        Thread t = new Thread(() -> watch(edt, file, limitMs), "logsift-ui-stalls");
        t.setDaemon(true);
        t.setPriority(Thread.MAX_PRIORITY);
        watcher = t;
        t.start();
    }

    /** Stops watching (tests). */
    static synchronized void stop() {
        if (watcher != null) {
            watcher.interrupt();
            watcher = null;
        }
    }

    private static Thread edt() {
        Thread[] t = new Thread[1];
        try {
            if (SwingUtilities.isEventDispatchThread()) {
                return Thread.currentThread();
            }
            SwingUtilities.invokeAndWait(() -> t[0] = Thread.currentThread());
        } catch (Exception e) {
            return null;
        }
        return t[0];
    }

    private static void watch(Thread edt, Path file, long limitMs) {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                long start = System.nanoTime();
                CountDownLatch ran = new CountDownLatch(1);
                SwingUtilities.invokeLater(ran::countDown);
                if (!ran.await(limitMs, TimeUnit.MILLISECONDS)) {
                    // written at once: a window that never answers again is killed, and this is all there is
                    write(file, "Logsift " + logsift.core.Version.current() + ", " + LocalDateTime.now().format(
                            DateTimeFormatter.ISO_LOCAL_DATE_TIME) + ": the window hasn't answered for " + limitMs
                            + " ms. It is at:" + stackOf(edt) + "\n");
                    while (!ran.await(30, TimeUnit.SECONDS)) {
                        long ms = (System.nanoTime() - start) / 1_000_000;
                        write(file, "  still not answering after " + ms / 1000 + " s, at:" + stackOf(edt) + "\n");
                    }
                    write(file, "  it answered again after " + (System.nanoTime() - start) / 1_000_000 + " ms\n\n");
                }
                Thread.sleep(500);
            }
        } catch (InterruptedException e) {
            // stopped
        }
    }

    static String stackOf(Thread t) {
        StringBuilder b = new StringBuilder();
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 60; i++) {
            b.append("\n    at ").append(st[i]);
        }
        return b.toString();
    }

    private static void write(Path file, String entry) {
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file) && Files.size(file) > MAX_BYTES) {
                String all = Files.readString(file, StandardCharsets.UTF_8);
                Files.writeString(file, all.substring(all.length() / 2), StandardCharsets.UTF_8);
            }
            Files.writeString(file, entry, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            // not fatal: only a note
        }
    }
}
