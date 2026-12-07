package logsift.heap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Reading a heap dump on many threads gives the same answers as on one, and still stops when cancelled. */
class ParallelHeapTest {
    @TempDir
    Path tmp;

    /** On one thread, in one part: as before there were threads. */
    static HeapDump oneThread(Path file, Path work) throws IOException {
        return HeapDump.open(file, work, null, null, 1, Integer.MAX_VALUE);
    }

    @ParameterizedTest(name = "seed {0}: {1} nodes, a chain of {2}, ids in {3} runs, {4} segments, same id {5}")
    @CsvSource({
        "1, 20000, 5000, 7, 3, false", // a random graph, ids in a few runs, three heap segments
        "2, 3000, 40000, 1, 1, false", // mostly one long chain, ids in order
        "3, 8000, 100, 0, 2, false", // ids in no order: thousands of runs to merge
        "4, 110000, 10, 0, 2, false", // so many runs the ids go in a hash table
        "5, 20000, 1000, 5, 2, true", // two objects with the same id: merged in one go
    })
    void manyThreadsGiveTheSameAnswers(long seed, int count, int chain, int runs, int segments, boolean sameId)
            throws Exception {
        Path file = SyntheticDump.varied(seed, count, chain).write(tmp.resolve("g.hprof"), runs, segments, sameId);
        String expected;
        try (HeapDump one = oneThread(file, null)) {
            expected = answers(one);
            assertTrue(one.reachableCount() > count / 2, "most of it is reachable");
            madeUpClassesComeInTheOrderTheirObjectsDo(one);
        }
        for (int[] tm : new int[][] {{2, 1000}, {4, 37}, {8, 1}}) {
            try (HeapDump many = HeapDump.open(file, null, null, null, tm[0], tm[1])) {
                assertSameLines(expected, answers(many), tm[0] + " threads, parts of " + tm[1]);
                madeUpClassesComeInTheOrderTheirObjectsDo(many);
            }
        }
        // the index on disk too
        Path work = Files.createTempDirectory("logsift-heap-test").resolve("index");
        try (HeapDump disk = HeapDump.open(file, work, null, null, 4, 50)) {
            assertTrue(disk.isOnDisk());
            assertSameLines(expected, answers(disk), "on disk, 4 threads");
        }
    }

    @Test
    void aLongChainHoldsEverythingAfterIt() throws Exception {
        int chain = 60_000;
        SyntheticDump g = new SyntheticDump(9);
        SyntheticDump.Obj head = null;
        for (int i = 0; i < chain; i++) {
            SyntheticDump.Obj c = g.instance(g.node);
            c.fields.put("next", head);
            head = c;
        }
        g.roots.add(head);
        g.roots.add(g.instance(g.node)); // another root
        Path file = g.write(tmp.resolve("chain.hprof"), 5, 3, false);
        try (HeapDump d = HeapDump.open(file, null, null, null, 8, 1)) {
            int h = node(d, head.id);
            assertEquals(chain * d.shallow(h), d.retained(h));
            assertEquals(chain, d.pathFromRoot(node(d, g.objects.get(0).id)).size(), "from the head, every link");
            assertSameLines(oneThreadAnswers(file), answers(d), "8 threads");
        }
    }

    private static int node(HeapDump d, long id) {
        for (int v = 0; v < d.objectCount(); v++) {
            if (d.objectId(v) == id) {
                return v;
            }
        }
        throw new AssertionError("no object 0x" + Long.toHexString(id));
    }

    @Test
    void weakReferencesDontKeepObjectsAlive() throws Exception {
        SyntheticDump g = SyntheticDump.varied(11, 2000, 0);
        SyntheticDump.Obj only = g.instance(g.node);
        SyntheticDump.Obj w = g.instance(g.weak);
        w.fields.put("referent", only);
        g.roots.add(w);
        Path file = g.write(tmp.resolve("weak.hprof"), 2, 2, false);
        try (HeapDump d = HeapDump.open(file, null, null, null, 4, 10)) {
            int weakNode = node(d, w.id);
            assertTrue(d.isReachable(weakNode));
            assertFalse(d.isReachable(node(d, only.id)), "only a weak reference reaches it");
            assertEquals(d.shallow(weakNode), d.retained(weakNode), "it holds nothing");
            assertSameLines(oneThreadAnswers(file), answers(d), "4 threads");
        }
    }

    @Test
    void cancellingStopsEveryThread() throws Exception {
        Path file = SyntheticDump.varied(6, 40000, 2000).write(tmp.resolve("c.hprof"), 4, 2, false);
        for (String stage : new String[] {"Linking objects", "Finding what holds what", "Finding why objects are alive"}) {
            AtomicBoolean cancel = new AtomicBoolean();
            Path work = Files.createTempDirectory("logsift-heap-test").resolve("index");
            assertThrows(CancellationException.class, () -> HeapDump.open(file, work, (s, f) -> {
                if (s.equals(stage)) {
                    cancel.set(true);
                }
            }, cancel::get, 4, 10), stage);
            assertFalse(workersAlive(), "no thread is left reading (" + stage + ")");
            if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")) {
                assertFalse(Files.exists(work), "the index files are removed (" + stage + ")");
            }
        }
        // and the report of wasted memory
        try (HeapDump d = HeapDump.open(file, null, null, null, 4, 10)) {
            AtomicBoolean cancel = new AtomicBoolean();
            assertThrows(CancellationException.class, () -> d.waste((s, f) -> cancel.set(true), cancel::get));
            assertFalse(workersAlive());
            assertEquals(oneThreadWaste(file), d.waste(null, null), "it can be worked out again after");
        }
    }

    private static String oneThreadAnswers(Path file) throws IOException {
        try (HeapDump one = oneThread(file, null)) {
            return answers(one);
        }
    }

    private static HeapWaste.Report oneThreadWaste(Path file) throws IOException {
        try (HeapDump one = oneThread(file, null)) {
            return one.waste(null, null);
        }
    }

    @Test
    void anInterruptedReadStops() throws Exception {
        Path file = SyntheticDump.varied(7, 40000, 2000).write(tmp.resolve("i.hprof"), 4, 2, false);
        Thread reader = Thread.currentThread();
        try {
            assertThrows(CancellationException.class, () -> HeapDump.open(file, null, (s, f) -> {
                if (s.equals("Linking objects")) {
                    reader.interrupt(); // as an agent's tool call is stopped
                }
            }, () -> Thread.currentThread().isInterrupted(), 4, 10));
            assertFalse(workersAlive());
        } finally {
            Thread.interrupted();
        }
    }

    /** The classes of primitive arrays are numbered as their first arrays come in the dump (as when read front to back). */
    private static void madeUpClassesComeInTheOrderTheirObjectsDo(HeapDump d) {
        int last = -1;
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int v = 0; v < d.objectCount(); v++) {
            int c = d.classIndex(v);
            if (d.classes.get(c).id == 0 && seen.add(c)) {
                assertTrue(c > last, d.classes.get(c).name + " comes after the class numbered " + last);
                last = c;
            }
        }
        assertTrue(seen.size() >= 8, "arrays of every primitive type: " + seen.size());
    }

    private static boolean workersAlive() {
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().equals("logsift-heap") && t.isAlive()) {
                return true;
            }
        }
        return false;
    }

    /** Everything the views and agents ask of a dump, one line per object and then the reports. */
    static String answers(HeapDump d) throws IOException {
        StringBuilder b = new StringBuilder();
        b.append("objects ").append(d.objectCount()).append(" reachable ").append(d.reachableCount())
                .append(" total ").append(d.totalBytes()).append(" reachable bytes ").append(d.reachableBytes())
                .append(" compressed ").append(d.compressedPointers()).append('\n');
        int n = d.objectCount();
        for (int v = 0; v <= n; v++) {
            b.append(v).append(": ").append(d.className(v)).append(" #").append(v == n ? -1 : d.classIndex(v))
                    .append(" id ").append(Long.toHexString(d.objectId(v)))
                    .append(" shallow ").append(d.shallow(v)).append(" retained ").append(d.retained(v))
                    .append(" holder ").append(d.holder(v)).append(" parent ").append(v == n ? -1 : d.parent(v))
                    .append(" refs ").append(java.util.Arrays.toString(d.refs(v))).append(" holds [");
            d.eachHeld(v, w -> b.append(w).append(' '));
            b.append("]\n");
        }
        b.append(d.classes()).append('\n');
        b.append(d.findings()).append('\n');
        b.append(d.waste(null, null)).append('\n');
        // the last step of the way from a root (the rest is the parents above), for a sample
        for (int v = 0; v < n; v += Math.max(1, n / 200)) {
            if (d.isReachable(v)) {
                int p = d.parent(v);
                b.append(p == d.root() ? d.rootText(v) : d.via(p, v)).append(' ').append(d.describe(v)).append('\n');
            }
        }
        return b.toString();
    }

    /** Equal, or which line differs first (the whole texts are too long to show). */
    static void assertSameLines(String expected, String actual, String what) {
        if (expected.equals(actual)) {
            return;
        }
        String[] a = expected.split("\n", -1);
        String[] b = actual.split("\n", -1);
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            if (!a[i].equals(b[i])) {
                fail(what + ": line " + i + " differs:\n  expected " + cut(a[i]) + "\n  but was  " + cut(b[i]));
            }
        }
        fail(what + ": " + a.length + " lines expected, " + b.length + " found");
    }

    private static String cut(String s) {
        return s.length() > 600 ? s.substring(0, 600) + "…" : s;
    }
}
