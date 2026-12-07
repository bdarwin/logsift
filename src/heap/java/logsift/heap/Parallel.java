package logsift.heap;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Runs the parts of a step on several threads. The caller's thread waits, asks {@code cancel}
 * (which may only be asked on that thread: it can be "this thread is interrupted") and reports
 * progress; the parts see {@link #stopped()} instead. When anything fails or is cancelled, every
 * part has stopped before this returns or throws, so nothing writes to arrays that are being freed.
 */
final class Parallel {
    /** Parts run on this many threads at most: one per processor, or -Dlogsift.heap.threads. */
    static int defaultThreads() {
        int t = Integer.getInteger("logsift.heap.threads", 0);
        return t > 0 ? t : Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    /** One part of the work. */
    interface Part {
        void run(int part) throws IOException;
    }

    private final int threads;
    private final BooleanSupplier cancel;
    private final AtomicBoolean stop = new AtomicBoolean();

    Parallel(int threads, BooleanSupplier cancel) {
        this.threads = Math.max(1, threads);
        this.cancel = cancel == null ? () -> false : cancel;
    }

    int threads() {
        return threads;
    }

    /** True when the parts should stop (cancelled, or another part failed). */
    boolean stopped() {
        return stop.get();
    }

    /** Throws when the parts should stop: for a part to call now and then. */
    void check() {
        if (stop.get()) {
            throw new CancellationException();
        }
    }

    /** For the caller's thread, between runs: throws when cancelled (asked every 64K steps). */
    void checkCancel(long i) {
        if ((i & 0xFFFF) == 0 && cancel.getAsBoolean()) {
            throw new CancellationException();
        }
    }

    /**
     * Runs parts {@code 0 .. parts-1}, each once, and calls {@code tick} on this thread now and then
     * (for progress). When a part fails, the first failing part's exception is thrown (by part number,
     * so the same one as when the parts run one after another).
     */
    void run(int parts, Part part, Runnable tick) throws IOException {
        if (parts <= 0) {
            return;
        }
        stop.set(false);
        if (threads == 1 || parts == 1) {
            for (int i = 0; i < parts; i++) {
                if (cancel.getAsBoolean()) {
                    throw new CancellationException();
                }
                part.run(i);
                if (tick != null) {
                    tick.run();
                }
            }
            return;
        }
        int t = Math.min(threads, parts);
        Throwable[] failed = new Throwable[parts];
        AtomicInteger next = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(t, r -> {
            Thread th = new Thread(r, "logsift-heap");
            th.setDaemon(true);
            return th;
        });
        try {
            List<Future<?>> all = new ArrayList<>();
            for (int k = 0; k < t; k++) {
                all.add(pool.submit(() -> {
                    int i;
                    while (!stop.get() && (i = next.getAndIncrement()) < parts) {
                        try {
                            part.run(i);
                        } catch (Throwable e) {
                            failed[i] = e;
                            stop.set(true);
                        }
                    }
                }));
            }
            boolean cancelled = false;
            boolean interrupted = false;
            try {
                for (Future<?> f : all) {
                    while (true) {
                        try {
                            f.get(50, TimeUnit.MILLISECONDS);
                            break;
                        } catch (TimeoutException e) {
                            if (!cancelled && cancel.getAsBoolean()) {
                                cancelled = true;
                                stop.set(true);
                            }
                            if (tick != null) {
                                tick.run();
                            }
                        } catch (InterruptedException e) {
                            // stop the parts and wait for them (they stop soon), then say so
                            interrupted = true;
                            cancelled = true;
                            stop.set(true);
                        } catch (ExecutionException e) {
                            throw new IllegalStateException(e.getCause()); // parts catch their own
                        }
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            for (Throwable e : failed) {
                if (e != null && !(e instanceof CancellationException)) {
                    throwAs(e);
                }
            }
            if (cancelled || stop.get() || cancel.getAsBoolean()) {
                throw new CancellationException();
            }
            if (tick != null) {
                tick.run();
            }
        } finally {
            stop.set(true);
            pool.shutdown();
            boolean interrupted = false;
            while (true) {
                try {
                    if (pool.awaitTermination(1, TimeUnit.SECONDS)) {
                        break;
                    }
                } catch (InterruptedException e) {
                    interrupted = true; // the parts must end before their arrays go
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Work for a thread of its own. */
    interface Task {
        void run(Background self) throws IOException;
    }

    /**
     * Starts {@code task} on a thread of its own while the caller goes on (on one thread: it runs
     * when joined, on the caller's thread). Close it in a finally: that stops it if it is still going
     * and waits until it has.
     */
    Background background(Task task) {
        Background b = new Background();
        if (threads == 1) {
            b.inline = task;
            return b;
        }
        b.pool = Executors.newSingleThreadExecutor(r -> {
            Thread th = new Thread(r, "logsift-heap");
            th.setDaemon(true);
            return th;
        });
        b.future = b.pool.submit(() -> {
            task.run(b);
            return null;
        });
        return b;
    }

    /** Work going on on a thread of its own (see {@link #background}). */
    final class Background implements AutoCloseable {
        private final AtomicBoolean halt = new AtomicBoolean();
        private ExecutorService pool;
        private Future<?> future;
        private Task inline; // to run on the caller's thread when joined
        private Runnable tick;

        /** For the task to call now and then: throws when it should stop. */
        void check() {
            if (halt.get()) {
                throw new CancellationException();
            }
            if (inline != null) { // on the caller's thread: it may ask and say how far it is
                if (cancel.getAsBoolean()) {
                    throw new CancellationException();
                }
                if (tick != null) {
                    tick.run();
                }
            }
        }

        /** Waits until the task is done (asking cancel and calling tick meanwhile); throws what it threw. */
        void join(Runnable tick) throws IOException {
            if (inline != null) {
                this.tick = tick;
                inline.run(this);
                return;
            }
            boolean interrupted = false;
            try {
                while (true) {
                    try {
                        future.get(50, TimeUnit.MILLISECONDS);
                        break;
                    } catch (TimeoutException e) {
                        if (cancel.getAsBoolean()) {
                            halt.set(true);
                        }
                        if (tick != null) {
                            tick.run();
                        }
                    } catch (InterruptedException e) {
                        interrupted = true;
                        halt.set(true);
                    } catch (ExecutionException e) {
                        throwAs(e.getCause());
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            if (halt.get() || cancel.getAsBoolean()) {
                throw new CancellationException();
            }
        }

        @Override
        public void close() {
            if (pool == null) {
                return;
            }
            halt.set(true);
            pool.shutdown();
            boolean interrupted = false;
            while (true) {
                try {
                    if (pool.awaitTermination(1, TimeUnit.SECONDS)) {
                        break;
                    }
                } catch (InterruptedException e) {
                    interrupted = true; // it must end before its arrays go
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void throwAs(Throwable e) throws IOException {
        if (e instanceof IOException) {
            throw (IOException) e;
        }
        if (e instanceof RuntimeException) {
            throw (RuntimeException) e;
        }
        if (e instanceof Error) {
            throw (Error) e;
        }
        throw new UncheckedIOException(new IOException(e));
    }

    /**
     * Splits {@code 0 .. n} into at most {@code parts} ranges of at least {@code min} each:
     * returns the starts, and n at the end.
     */
    static long[] split(long n, int parts, long min) {
        int k = (int) Math.max(1, Math.min(parts, n / Math.max(1, min)));
        long[] at = new long[k + 1];
        for (int i = 0; i <= k; i++) {
            at[i] = n * i / k;
        }
        return at;
    }
}
