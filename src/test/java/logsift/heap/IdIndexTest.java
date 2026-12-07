package logsift.heap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IdIndexTest {
    @ParameterizedTest(name = "{0} ids in {1} runs, ids repeated: {2}")
    @CsvSource({
        "50000, 1, false",
        "50000, 300, false",
        "50000, 300, true",
        "20000, 20000, true",
        "200000, 0, false", // more runs than a merge takes: a hash table
    })
    void mergedOnManyThreadsFindsTheSameNodes(int n, int runs, boolean repeats) throws Exception {
        Random r = new Random(n + runs);
        // addresses 16 bytes apart, in runs of increasing address (a dump's regions), the runs in any order
        java.util.List<Long> all = new java.util.ArrayList<>();
        for (int v = 0; v < n; v++) {
            all.add(0x7_0000_0000L + 16L * v);
        }
        if (runs == 0) {
            java.util.Collections.shuffle(all, r);
        } else {
            java.util.List<java.util.List<Long>> blocks = new java.util.ArrayList<>();
            for (int i = 0; i < n; i += (n + runs - 1) / runs) {
                blocks.add(new java.util.ArrayList<>(all.subList(i, Math.min(n, i + (n + runs - 1) / runs))));
            }
            java.util.Collections.shuffle(blocks, r);
            all.clear();
            blocks.forEach(all::addAll);
        }
        Store store = Store.inMemory();
        Store.Longs ids = store.longs("ids").size(n);
        for (int v = 0; v < n; v++) {
            ids.set(v, all.get(v));
        }
        if (repeats) { // the same id for two objects now and then (not in a dump from a JVM)
            for (int i = 0; i < n / 50; i++) {
                ids.set(r.nextInt(n), ids.get(r.nextInt(n)));
            }
        }
        IdIndex one = IdIndex.of(store, ids, n, new Parallel(1, null), Integer.MAX_VALUE);
        for (int threads : new int[] {2, 4, 7}) {
            IdIndex many = IdIndex.of(store, ids, n, new Parallel(threads, null), 10);
            for (int v = 0; v < n; v++) {
                long x = ids.get(v);
                assertEquals(one.get(x), many.get(x), "id " + x + " (node " + v + "), " + threads + " threads");
                assertEquals(one.get(x + 8), many.get(x + 8), "no such id");
            }
            many.free();
        }
        one.free();
        store.close();
    }
}
