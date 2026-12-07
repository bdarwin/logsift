package logsift.heap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import org.junit.jupiter.api.Test;

class ParallelTest {
    @Test
    void everyPartRunsOnce() throws Exception {
        AtomicIntegerArray runs = new AtomicIntegerArray(500);
        new Parallel(6, null).run(500, runs::incrementAndGet, null);
        for (int i = 0; i < 500; i++) {
            assertEquals(1, runs.get(i), "part " + i);
        }
    }

    @Test
    void theFirstFailingPartByNumberIsThrownAfterEveryPartStopped() throws Exception {
        CountDownLatch both = new CountDownLatch(2);
        AtomicInteger running = new AtomicInteger();
        Parallel par = new Parallel(4, null);
        IOException e = assertThrows(IOException.class, () -> par.run(100, k -> {
            running.incrementAndGet();
            try {
                if (k == 1 || k == 2) {
                    both.countDown();
                    both.await(5, TimeUnit.SECONDS);
                    if (k == 1) {
                        Thread.sleep(50); // fails after part 2
                    }
                    throw new IOException("part " + k);
                }
                while (!par.stopped()) {
                    Thread.sleep(1);
                }
                par.check();
            } catch (InterruptedException x) {
                throw new IllegalStateException(x);
            } finally {
                running.decrementAndGet();
            }
        }, null));
        assertEquals("part 1", e.getMessage());
        assertEquals(0, running.get(), "no part still running");
    }

    @Test
    void cancelIsAskedOnTheCallersThreadAndStopsTheParts() {
        Thread me = Thread.currentThread();
        AtomicBoolean elsewhere = new AtomicBoolean();
        AtomicInteger running = new AtomicInteger();
        long start = System.nanoTime();
        Parallel par = new Parallel(4, () -> {
            if (Thread.currentThread() != me) {
                elsewhere.set(true);
            }
            return System.nanoTime() - start > 100_000_000L;
        });
        assertThrows(CancellationException.class, () -> par.run(8, k -> {
            running.incrementAndGet();
            try {
                while (true) {
                    par.check(); // until cancelled
                    Thread.yield();
                }
            } finally {
                running.decrementAndGet();
            }
        }, null));
        assertEquals(0, running.get());
        assertTrue(!elsewhere.get(), "asked only on the caller's thread");
    }

    @Test
    void oneThreadRunsThePartsInOrderOnTheCallersThread() throws Exception {
        Thread me = Thread.currentThread();
        StringBuilder order = new StringBuilder();
        new Parallel(1, null).run(5, k -> {
            assertSame(me, Thread.currentThread());
            order.append(k);
        }, null);
        assertEquals("01234", order.toString());
    }

    @Test
    void splitsIntoRangesOfAtLeastTheSmallestPart() {
        assertArrayEquals(new long[] {0, 25, 50, 75, 100}, Parallel.split(100, 4, 10));
        assertArrayEquals(new long[] {0, 50, 100}, Parallel.split(100, 8, 50));
        assertArrayEquals(new long[] {0, 7}, Parallel.split(7, 8, 10));
    }
}
