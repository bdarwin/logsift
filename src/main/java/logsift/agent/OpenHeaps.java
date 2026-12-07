package logsift.agent;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import logsift.heap.HeapModel;
import logsift.heap.HeapWaste;

/**
 * The heap dumps agents read in one session, kept open so that every heap tool on the same dump
 * reads it once: opened in the background ({@link Workspace#await}: "call again"), then shared.
 * At most {@link #keep} stay open (the least recently used is closed first) and one not asked
 * about for {@link #IDLE_MILLIS} is closed; closing removes its index on this computer, or stops
 * the reader this session started on a server (never anything else there).
 */
final class OpenHeaps implements AutoCloseable {
    /** A dump not used for this long is closed (its memory or disk index freed). */
    static final long IDLE_MILLIS = 10 * 60_000L;

    /** One open dump. */
    static final class Open {
        final String key;
        final HeapModel model;
        /** Says where it was read, for answers: "" here, " (read on prod-7)". */
        final String note;
        private final Runnable closer;
        private int busy;
        private long used = System.currentTimeMillis();
        private volatile boolean closed;

        Open(String key, HeapModel model, String note, Runnable closer) {
            this.key = key;
            this.model = model;
            this.note = note;
            this.closer = closer;
        }

        boolean isClosed() {
            return closed;
        }

        private void close() {
            if (!closed) {
                closed = true;
                try {
                    closer.run();
                } catch (RuntimeException e) {
                    // closing is best effort: a temporary folder, a connection
                }
            }
        }
    }

    private final Workspace w;
    private final Map<String, Open> open = new LinkedHashMap<>(8, 0.75f, true);
    private boolean closed;
    private java.util.concurrent.ScheduledExecutorService timer;
    /** How many dumps stay open at most (tests change it). */
    int keep = 2;

    OpenHeaps(Workspace w) {
        this.w = w;
    }

    private static String workKey(String key) {
        return "heap:" + key;
    }

    private static String wasteKey(String key) {
        return "heapwaste:" + key;
    }

    /** Whether the dump under {@code key} is open or being read. */
    boolean has(String key) {
        return w.hasWork(workKey(key));
    }

    /**
     * The dump under {@code key}: opened by {@code job} the first time (which ends with
     * {@link #register}), waited for a while ({@link Workspace.StillWorking} when it isn't read yet).
     * Give it back with {@link #release} when done.
     */
    Open use(String key, String what, Callable<Open> job) throws Exception {
        for (int attempt = 0; ; attempt++) {
            Open o = w.await(workKey(key), what, job);
            synchronized (this) {
                if (!o.isClosed()) {
                    o.busy++;
                    o.used = System.currentTimeMillis();
                    open.get(o.key); // the most recently used now
                    return o;
                }
            }
            w.forget(workKey(key)); // closed meanwhile (idle, or too many open): read it again
            if (attempt > 0) {
                throw new java.io.IOException("the heap dump was closed while it was read; ask again");
            }
        }
    }

    synchronized void release(Open o) {
        o.busy = Math.max(0, o.busy - 1);
        o.used = System.currentTimeMillis();
        trim();
    }

    /** Keeps a dump just read (closes it at once when the session ended meanwhile). */
    Open register(Open o) {
        synchronized (this) {
            if (!closed) {
                open.put(o.key, o);
                trim();
                startTimer();
                return o;
            }
        }
        o.close();
        throw new java.util.concurrent.CancellationException("the session ended");
    }

    /** What is spent for nothing in a dump: worked out once (in the background), kept with the dump. */
    HeapWaste.Report waste(Open o) throws Exception {
        return w.await(wasteKey(o.key), "looking for wasted memory in " + o.model.fileName(),
                () -> o.model.waste(null, () -> Thread.currentThread().isInterrupted() || o.isClosed()));
    }

    /** The keys of the dumps open now, the least recently used first. */
    synchronized List<String> openKeys() {
        return new ArrayList<>(open.keySet());
    }

    /** Closes what is over {@link #keep} or idle, least recently used first; never one in use. */
    private void trim() {
        long now = System.currentTimeMillis();
        int over = open.size() - keep;
        List<Open> gone = new ArrayList<>();
        for (Iterator<Open> it = open.values().iterator(); it.hasNext(); ) {
            Open o = it.next();
            if (o.busy == 0 && (over > 0 || now - o.used > IDLE_MILLIS)) {
                it.remove();
                gone.add(o);
                over--;
            }
        }
        for (Open o : gone) {
            drop(o);
        }
    }

    private void drop(Open o) {
        w.forget(wasteKey(o.key));
        w.forget(workKey(o.key));
        Thread t = new Thread(o::close, "logsift-heap-close"); // a server's reader is stopped over the network
        t.setDaemon(true);
        t.start();
    }

    private void startTimer() {
        if (timer == null) {
            timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "logsift-heap-idle");
                t.setDaemon(true);
                return t;
            });
            timer.scheduleWithFixedDelay(() -> {
                synchronized (OpenHeaps.this) {
                    trim();
                }
            }, 1, 1, java.util.concurrent.TimeUnit.MINUTES);
        }
    }

    @Override
    public void close() {
        List<Open> all;
        synchronized (this) {
            closed = true;
            all = new ArrayList<>(open.values());
            open.clear();
            if (timer != null) {
                timer.shutdownNow();
            }
        }
        for (Open o : all) {
            o.close();
        }
    }
}
