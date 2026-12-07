package logsift.heap;

/**
 * Object id (its address in the dump) → node number. A JVM writes the objects of its heap mostly
 * in address order, so the ids come in a few hundred increasing runs: merged, they give a sorted
 * list to search (12 bytes per object, read in order). A dump in no order gets a hash table
 * ({@link IdMap}) instead.
 */
final class IdIndex {
    /** More runs than this: a hash table. */
    static final int MAX_RUNS = 1 << 16;
    private static final int BLOCK = 256;

    private Store.Longs sortedIds;
    private Store.Ints sortedNodes;
    private long[] firstOfBlock; // sortedIds[k * BLOCK]
    private long count;
    private IdMap map;

    /**
     * The index of {@code ids[0 .. n)} (ids[v] is node v's id), the runs merged on the threads of {@code par} (each a range
     * of ids; parts of at least {@code minPart} ids).
     */
    static IdIndex of(Store store, Store.Longs ids, int n, Parallel par, int minPart) throws java.io.IOException {
        IdIndex x = new IdIndex();
        // the runs of increasing ids
        int runs = 0;
        long prev = Long.MIN_VALUE;
        for (int v = 0; v < n; v++) {
            long id = ids.get(v);
            if (id <= prev) {
                runs++;
                if (runs >= MAX_RUNS) {
                    break;
                }
            }
            prev = id;
        }
        runs++;
        if (runs >= MAX_RUNS) {
            x.map = new IdMap(store, n);
            for (int v = 0; v < n; v++) {
                x.map.put(ids.get(v), v);
            }
            return x;
        }
        int[] start = new int[runs + 1];
        int r = 0;
        prev = Long.MIN_VALUE;
        for (int v = 0; v < n; v++) {
            long id = ids.get(v);
            if (v > 0 && id <= prev) {
                start[++r] = v;
            }
            prev = id;
        }
        start[runs] = n;
        x.sortedIds = store.longs("id-sorted").size(Math.max(1, n));
        x.sortedNodes = store.ints("id-nodes").size(Math.max(1, n));
        x.firstOfBlock = new long[(n + BLOCK - 1) / BLOCK];
        x.count = n;
        int parts = (int) Math.min(par.threads(), n / Math.max(1L, minPart));
        if (parts > 1 && mergeInParts(x, ids, n, start, runs, parts, par)) {
            return x;
        }
        merge(x, ids, start, runs, par);
        return x;
    }

    /**
     * Merges the runs in parts side by side, each part the ids between two splitters (taken from
     * a sample of the ids). False when two objects have the same id: which comes first then depends
     * on how the runs are merged, so they are merged in one go, as always.
     */
    private static boolean mergeInParts(IdIndex x, Store.Longs ids, int n, int[] start, int runs, int parts,
                                        Parallel par) throws java.io.IOException {
        long[] sample = new long[parts * 64];
        for (int i = 0; i < sample.length; i++) {
            sample[i] = ids.get((int) ((long) n * i / sample.length));
        }
        java.util.Arrays.sort(sample);
        long[] split = new long[parts + 1]; // part k: ids in [split[k], split[k + 1])
        split[0] = Long.MIN_VALUE;
        for (int k = 1; k < parts; k++) {
            split[k] = sample[sample.length * k / parts];
        }
        // (the last part takes Long.MAX_VALUE too)
        int[][] from = new int[parts + 1][runs]; // where each part starts in each run
        long[] out = new long[parts + 1]; // where each part starts in the merged list
        for (int k = 0; k <= parts; k++) {
            for (int r = 0; r < runs; r++) {
                from[k][r] = k == 0 ? start[r] : k == parts ? start[r + 1] : firstAtLeast(ids, start[r], start[r + 1], split[k]);
                out[k] += from[k][r] - start[r];
            }
        }
        boolean[] same = new boolean[parts];
        par.run(parts, k -> {
            same[k] = mergeRanges(x, ids, from[k], from[k + 1], runs, out[k], par);
        }, null);
        for (boolean b : same) {
            if (b) {
                return false;
            }
        }
        return true;
    }

    /** The first index in {@code [a, b)} of a run (increasing ids) whose id is at least {@code id}. */
    private static int firstAtLeast(Store.Longs ids, int a, int b, long id) {
        while (a < b) {
            int mid = (a + b) >>> 1;
            if (ids.get(mid) < id) {
                a = mid + 1;
            } else {
                b = mid;
            }
        }
        return a;
    }

    /**
     * Merges the runs {@code lo[r] .. hi[r]} into the sorted list from {@code k}; true when two ids
     * are the same.
     */
    private static boolean mergeRanges(IdIndex x, Store.Longs ids, int[] lo, int[] hi, int runs, long k,
                                       Parallel par) {
        int[] at = lo.clone();
        long[] head = new long[runs];
        int[] heap = new int[runs];
        int size = 0;
        for (int i = 0; i < runs; i++) {
            if (at[i] < hi[i]) {
                head[i] = ids.get(at[i]);
                heap[size] = i;
                up(heap, head, size++);
            }
        }
        long prev = 0;
        boolean first = true;
        boolean same = false;
        while (size > 0) {
            int i = heap[0];
            long id = head[i];
            if (!first && id == prev) {
                same = true;
            }
            first = false;
            prev = id;
            if ((k & (BLOCK - 1)) == 0) {
                x.firstOfBlock[(int) (k / BLOCK)] = id;
            }
            x.sortedIds.set(k, id);
            x.sortedNodes.set(k, at[i]);
            k++;
            if (++at[i] < hi[i]) {
                head[i] = ids.get(at[i]);
            } else {
                heap[0] = heap[--size];
            }
            down(heap, head, size);
            if ((k & 0xFFFFF) == 0) {
                par.check();
            }
        }
        return same;
    }

    /** Merges the runs in one go: a binary heap of runs by their next id. */
    private static void merge(IdIndex x, Store.Longs ids, int[] start, int runs, Parallel par) {
        int[] at = new int[runs];
        long[] head = new long[runs];
        int[] heap = new int[runs];
        int size = 0;
        for (int i = 0; i < runs; i++) {
            at[i] = start[i];
            if (at[i] < start[i + 1]) {
                head[i] = ids.get(at[i]);
                heap[size] = i;
                up(heap, head, size++);
            }
        }
        long k = 0;
        while (size > 0) {
            int i = heap[0];
            long id = head[i];
            if ((k & (BLOCK - 1)) == 0) {
                x.firstOfBlock[(int) (k / BLOCK)] = id;
            }
            x.sortedIds.set(k, id);
            x.sortedNodes.set(k, at[i]);
            k++;
            if (++at[i] < start[i + 1]) {
                head[i] = ids.get(at[i]);
            } else {
                heap[0] = heap[--size];
            }
            down(heap, head, size);
            if ((k & 0xFFFFF) == 0) {
                par.checkCancel(0);
            }
        }
    }

    private static void up(int[] heap, long[] head, int i) {
        while (i > 0) {
            int p = (i - 1) >>> 1;
            if (head[heap[p]] <= head[heap[i]]) {
                return;
            }
            int t = heap[p];
            heap[p] = heap[i];
            heap[i] = t;
            i = p;
        }
    }

    private static void down(int[] heap, long[] head, int size) {
        int i = 0;
        while (true) {
            int a = 2 * i + 1;
            if (a >= size) {
                return;
            }
            int b = a + 1;
            int m = b < size && head[heap[b]] < head[heap[a]] ? b : a;
            if (head[heap[i]] <= head[heap[m]]) {
                return;
            }
            int t = heap[m];
            heap[m] = heap[i];
            heap[i] = t;
            i = m;
        }
    }

    /** The node for this id, or -1. */
    int get(long id) {
        if (id == 0) {
            return -1;
        }
        if (map != null) {
            return map.get(id);
        }
        // the block: the last one that starts at or before id
        int lo = 0;
        int hi = firstOfBlock.length - 1;
        if (hi < 0 || id < firstOfBlock[0]) {
            return -1;
        }
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (firstOfBlock[mid] <= id) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        long a = (long) lo * BLOCK;
        long b = Math.min(count, a + BLOCK) - 1;
        while (a <= b) {
            long mid = (a + b) >>> 1;
            long m = sortedIds.get(mid);
            if (m < id) {
                a = mid + 1;
            } else if (m > id) {
                b = mid - 1;
            } else {
                return sortedNodes.get(mid);
            }
        }
        return -1;
    }

    void free() {
        if (map != null) {
            map.free();
        } else {
            sortedIds.free();
            sortedNodes.free();
            firstOfBlock = null;
        }
    }
}
