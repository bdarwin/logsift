package logsift.heap;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * A Java heap dump (.hprof), read into an object graph: which object references which, which
 * object holds which (dominators: freeing the holder frees everything it holds), how many bytes
 * each object keeps alive (retained size), and the shortest chain of references from a GC root
 * to each object (why it is alive).
 *
 * <p>Weak, soft and phantom references don't keep objects alive here (as in the JVM when memory
 * runs low); what only they reach is counted as not strongly reachable.
 *
 * <p>Sizes are what the JVM uses: object headers of 12 bytes and references of 4 (compressed
 * pointers, the default for heaps under 32 GB), objects aligned to 8 bytes.
 */
public final class HeapDump implements HeapModel {
    static final int T_OBJECT = 2;
    static final int T_BOOLEAN = 4;
    static final int T_CHAR = 5;
    static final int T_FLOAT = 6;
    static final int T_DOUBLE = 7;
    static final int T_BYTE = 8;
    static final int T_SHORT = 9;
    static final int T_INT = 10;
    static final int T_LONG = 11;

    private static final String[] PRIM_NAMES = {null, null, null, null, "boolean", "char", "float", "double", "byte",
        "short", "int", "long"};

    /** Reports what is being done and how far it is (0..1). */
    public interface Listener {
        void progress(String stage, double fraction);
    }

    /** Where a GC root comes from. */
    enum RootKind { UNKNOWN, JNI_GLOBAL, JNI_LOCAL, JAVA_FRAME, NATIVE_STACK, STICKY_CLASS, THREAD_BLOCK,
        MONITOR, THREAD_OBJECT }

    static final class Root {
        private final RootKind kind;
        private final int threadSerial;
        private final int frame;

        Root(RootKind kind, int threadSerial, int frame) {
            this.kind = kind;
            this.threadSerial = threadSerial;
            this.frame = frame;
        }

        public RootKind kind() {
            return kind;
        }

        public int threadSerial() {
            return threadSerial;
        }

        public int frame() {
            return frame;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Root)) {
                return false;
            }
            Root x = (Root) o;
            return java.util.Objects.equals(kind, x.kind)
                    && threadSerial == x.threadSerial
                    && frame == x.frame;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(kind, threadSerial, frame);
        }

        @Override
        public String toString() {
            return "Root[" + "kind=" + kind + ", " + "threadSerial=" + threadSerial + ", " + "frame=" + frame + "]";
        }
    }

    /** A class in the dump (or a made-up one for primitive arrays). */
    static final class ClassInfo {
        long id;
        String name;
        long superId;
        long loaderId;
        long[] staticNames = new long[0];
        int[] staticTypes = new int[0];
        long[] staticValues = new long[0];
        long[] fieldNames = new long[0];
        int[] fieldTypes = new int[0];
        int superIdx = -1;
        int node = -1;
        int primType; // for primitive arrays
        // the layout of an instance's data in the dump (this class's fields first, then its super's)
        int[] refPos;
        String[] refNames;
        int shallow;
        int referentPos = -1; // java.lang.ref.Reference.referent, not a strong reference
        long count;
        long shallowSum;
        long retainedSum;

        boolean isArray() {
            return name.endsWith("[]");
        }
    }

    static final class Frame {
        private final String method;
        private final String className;
        private final String file;
        private final int line;

        Frame(String method, String className, String file, int line) {
            this.method = method;
            this.className = className;
            this.file = file;
            this.line = line;
        }

        public String method() {
            return method;
        }

        public String className() {
            return className;
        }

        public String file() {
            return file;
        }

        public int line() {
            return line;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Frame)) {
                return false;
            }
            Frame x = (Frame) o;
            return java.util.Objects.equals(method, x.method)
                    && java.util.Objects.equals(className, x.className)
                    && java.util.Objects.equals(file, x.file)
                    && line == x.line;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(method, className, file, line);
        }

        @Override
        public String toString() {
            return "Frame[" + "method=" + method + ", " + "className=" + className + ", " + "file=" + file + ", " + "line=" + line + "]";
        }
    }

    /** One class: its objects and their sizes. */
    public static final class ClassStat {
        private final String name;
        private final long count;
        private final long shallow;
        private final long retained;

        public ClassStat(String name, long count, long shallow, long retained) {
            this.name = name;
            this.count = count;
            this.shallow = shallow;
            this.retained = retained;
        }

        public String name() {
            return name;
        }

        public long count() {
            return count;
        }

        public long shallow() {
            return shallow;
        }

        public long retained() {
            return retained;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ClassStat)) {
                return false;
            }
            ClassStat x = (ClassStat) o;
            return java.util.Objects.equals(name, x.name)
                    && count == x.count
                    && shallow == x.shallow
                    && retained == x.retained;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(name, count, shallow, retained);
        }

        @Override
        public String toString() {
            return "ClassStat[" + "name=" + name + ", " + "count=" + count + ", " + "shallow=" + shallow + ", " + "retained=" + retained + "]";
        }
    }

    /** One link in a chain of references: an object and how the previous one refers to it. */
    public static final class Step {
        private final int node;
        private final String via;

        public Step(int node, String via) {
            this.node = node;
            this.via = via;
        }

        public int node() {
            return node;
        }

        public String via() {
            return via;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Step)) {
                return false;
            }
            Step x = (Step) o;
            return node == x.node
                    && java.util.Objects.equals(via, x.via);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(node, via);
        }

        @Override
        public String toString() {
            return "Step[" + "node=" + node + ", " + "via=" + via + "]";
        }
    }

    private final Path file;
    private final Store store;
    private final FileChannel channel;
    private int idSize;
    private long timestamp;
    private boolean compressed = true;
    private int header = 12;
    private int arrayHeader = 16; // before the elements (for 8-byte elements: rounded up to 8)
    private int refSize = 4;
    // the first objects in dump order, to work out the JVM's object layout: id, and what it is
    // (an instance: its class id; an array: -(type << 33 | length)); 0: a class in between
    private long[] sampleIds = new long[1 << 20];
    private long[] sampleKinds = new long[1 << 20];
    private int samples;
    private Layout layout = new Layout(true, 12, 16, 4);

    private final Map<Long, String> strings = new HashMap<>();
    private final Map<Long, Long> classNameIds = new HashMap<>();
    private final Map<Integer, Long> classSerials = new HashMap<>();
    private final Map<Long, Frame> frameById = new HashMap<>();
    private final Map<Integer, long[]> traces = new HashMap<>();
    private final Map<Integer, long[]> threads = new HashMap<>(); // serial -> {object id, stack serial}
    final List<ClassInfo> classes = new ArrayList<>();
    private final Map<Long, Integer> classById = new HashMap<>();
    private final Map<Integer, ClassInfo> classByNode = new HashMap<>();
    private final int[] primClass = new int[12];
    private int classClass = -1;
    private final List<Long> rootIds = new ArrayList<>();
    private final List<Root> rootInfos = new ArrayList<>();
    private final Map<Integer, Root> rootOf = new HashMap<>();

    int n; // objects; node n is the made-up root that refers to every GC root
    private Store.Longs ids; // while loading
    private Store.Rising offsets;
    private Store.Ints classOf;
    private Store.Ints shallow;
    private Store.Rising succStart;
    private Store.Ints succ;
    private Store.Ints idom;
    private Store.Sizes retained;
    private Store.Ints bfsParent; // node + 1; 0: not reached
    private Store.Ints domStart;
    private Store.Ints domKids;
    private long totalBytes;
    private long reachableBytes;
    private int reachableCount;
    private IdIndex idMap;
    private long minId = Long.MAX_VALUE;
    private long maxId;
    private HprofReader random;

    // reading on more than one thread: how many at most, and the fewest objects worth a part of their own
    private final int workers;
    private final int minPart;

    private HeapDump(Path file, Store store, int threads, int minPart) throws IOException {
        this.file = file;
        this.store = store;
        this.workers = threads;
        this.minPart = minPart;
        this.channel = FileChannel.open(file, StandardOpenOption.READ);
    }

    /**
     * Reads a heap dump and works out who holds what. With {@code workDir}, the index goes to
     * files there (for dumps too big for memory); null: in memory.
     */
    public static HeapDump open(Path file, Path workDir, Listener listener, BooleanSupplier cancel)
            throws IOException {
        return open(file, workDir, listener, cancel, Parallel.defaultThreads(), 1 << 16);
    }

    /**
     * As {@link #open(Path, Path, Listener, BooleanSupplier)}, on at most {@code threads} threads,
     * with parts of at least {@code minPart} objects (small for tests: many parts of small dumps).
     */
    static HeapDump open(Path file, Path workDir, Listener listener, BooleanSupplier cancel, int threads,
                         int minPart) throws IOException {
        Store store = workDir == null ? Store.inMemory() : Store.onDisk(workDir);
        HeapDump d = new HeapDump(file, store, threads, Math.max(1, minPart));
        try {
            d.load(throttled(listener), cancel == null ? () -> false : cancel);
            return d;
        } catch (IOException | RuntimeException e) {
            d.close();
            throw e;
        }
    }

    /** Passes progress on at most every 0.5% (or when the stage changes). */
    private static Listener throttled(Listener l) {
        if (l == null) {
            return (s, f) -> { };
        }
        return new Listener() {
            private String stage;
            private double last = -1;

            @Override
            public void progress(String s, double f) {
                if (!s.equals(stage) || f - last >= 0.005 || f >= 1) {
                    stage = s;
                    last = f;
                    l.progress(s, f);
                }
            }
        };
    }

    /** True when the index of a dump this big had better be on disk than in memory. */
    public static boolean needsDisk(long fileBytes) {
        if (Boolean.getBoolean("logsift.heap.onDisk")) {
            return true;
        }
        // at most about a byte of index per byte of dump
        return fileBytes > Runtime.getRuntime().maxMemory() / 3;
    }

    /** Disk space for the index of a dump this big, at the most (12 GB of dump took 11 GB). */
    public static long diskNeeded(long fileBytes) {
        return fileBytes + (256L << 20);
    }

    /**
     * Null when there is room in {@code dir}'s disk for the indexes of dumps this big; else what to
     * tell the person.
     */
    public static String roomProblem(Path dir, long... fileBytes) {
        long need = 0;
        for (long b : fileBytes) {
            if (needsDisk(b)) {
                need += diskNeeded(b);
            }
        }
        if (need == 0) {
            return null;
        }
        try {
            Path p = dir;
            while (p != null && !Files.exists(p)) {
                p = p.getParent();
            }
            if (p == null) {
                return null;
            }
            long free = Files.getFileStore(p).getUsableSpace();
            if (free >= need) {
                return null;
            }
            return "Reading this needs about " + HeapFindings.bytes(need) + " of free disk space for its index (in "
                    + dir + "), and there is only " + HeapFindings.bytes(free) + " free. Free up some space and try"
                    + " again.";
        } catch (IOException e) {
            return null; // can't tell: try
        }
    }

    @Override
    public void close() {
        try {
            channel.close();
        } catch (IOException e) {
            // closing
        }
        store.close();
    }

    // ---------------------------------------------------------------- loading

    private void load(Listener l, BooleanSupplier cancel) throws IOException {
        long size = channel.size();
        HprofReader r = new HprofReader(channel, 0);
        StringBuilder head = new StringBuilder();
        int c;
        while ((c = r.u1()) != 0) {
            head.append((char) c);
            if (head.length() > 40) {
                throw new IOException("not a heap dump (.hprof)");
            }
        }
        if (!head.toString().startsWith("JAVA PROFILE")) {
            throw new IOException("not a heap dump (.hprof): it starts with \"" + head + "\"");
        }
        idSize = r.u4();
        if (idSize != 4 && idSize != 8) {
            throw new IOException("not a heap dump: ids of " + idSize + " bytes");
        }
        r.idSize = idSize;
        timestamp = r.u8();
        if (idSize == 4) { // a 32-bit JVM
            compressed = false;
            header = 8;
            arrayHeader = 12;
            refSize = 4;
        }
        ids = store.longs("ids");
        offsets = store.rising("offsets");

        // pass 1: names, classes, roots; number the objects
        l.progress("Reading the heap dump", 0);
        while (!r.atEnd()) {
            int tag = r.u1();
            r.u4(); // time
            long len = r.u4u();
            long start = r.position();
            switch (tag) {
                case 0x01:
                    {
                        long id = r.id();
                        byte[] b = new byte[(int) (len - idSize)];
                        r.bytes(b, 0, b.length);
                        strings.put(id, new String(b, StandardCharsets.UTF_8));
                    }
                    break;
                case 0x02:
                    {
                        int serial = r.u4();
                        long classId = r.id();
                        r.u4();
                        classNameIds.put(classId, r.id());
                        classSerials.put(serial, classId);
                    }
                    break;
                case 0x04:
                    {
                        long frameId = r.id();
                        long method = r.id();
                        r.id(); // signature
                        long source = r.id();
                        int classSerial = r.u4();
                        int line = r.u4();
                        Long cid = classSerials.get(classSerial);
                        frameById.put(frameId, new Frame(name(method), cid == null ? "?" : javaName(cid),
                                source == 0 ? null : strings.get(source), line));
                    }
                    break;
                case 0x05:
                    {
                        int serial = r.u4();
                        r.u4(); // thread serial
                        int k = r.u4();
                        long[] frames = new long[k];
                        for (int i = 0; i < k; i++) {
                            frames[i] = r.id();
                        }
                        traces.put(serial, frames);
                    }
                    break;
                case 0x0C: case 0x1C:
                    {
                        scanSegment(r, start + len, cancel);
                    }
                    break;
                default:
                    r.skip(len);
                    break;
            }
            r.seek(start + len);
            l.progress("Reading the heap dump", (double) r.position() / size);
        }
        if (n == 0) {
            throw new IOException("this .hprof file has no heap in it");
        }
        // class names and layouts
        for (ClassInfo ci : classes) {
            Long nameId = classNameIds.get(ci.id);
            ci.name = nameId == null ? "class@" + Long.toHexString(ci.id) : readable(name(nameId));
        }
        for (int i = 0; i < classes.size(); i++) {
            ClassInfo ci = classes.get(i);
            Integer s = classById.get(ci.superId);
            ci.superIdx = s == null ? -1 : s;
            if (ci.name.equals("java.lang.Class")) {
                classClass = i;
            }
        }
        if (idSize == 8) {
            objectLayout();
        }
        dropSamples();
        for (ClassInfo ci : classes) {
            layout(ci);
            classByNode.put(ci.node, ci);
        }

        // id → node
        l.progress("Linking objects", 0);
        Parallel par = new Parallel(workers, cancel);
        idMap = IdIndex.of(store, ids, n, par, minPart);
        ids.free();
        ids = null;

        // pass 2: the references between objects (parts of the dump read side by side)
        classOf = store.ints("class-of").size(n + 1);
        shallow = store.ints("shallow").size(n + 1);
        succStart = store.rising("succ-start").size(n + 2);
        succ = store.ints("succ");
        long[] edges = {link(par, l)};
        // the made-up root: every class, and every GC root
        int root = n;
        succStart.set(root, edges[0]);
        BitSet seen = new BitSet(n);
        for (ClassInfo ci : classes) {
            if (ci.node >= 0 && !seen.get(ci.node)) {
                seen.set(ci.node);
                succ.set(edges[0]++, ci.node);
            }
        }
        for (int i = 0; i < rootIds.size(); i++) {
            int v = idMap.get(rootIds.get(i));
            if (v < 0) {
                continue;
            }
            rootOf.putIfAbsent(v, rootInfos.get(i));
            if (!seen.get(v)) {
                seen.set(v);
                succ.set(edges[0]++, v);
            }
        }
        succStart.set(root + 1, edges[0]);
        idMap.free();
        idMap = null;

        // predecessors
        l.progress("Finding what holds what", 0);
        // each thread takes the objects of a range of numbers, and goes through all the references
        // for the ones to them (so the lists come out as they would on one thread)
        long[] range = Parallel.split(n + 1, par.threads(), minPart);
        int ranges = range.length - 1;
        Store.Ints count = store.ints("pred-count").size(n + 1);
        long allEdges = edges[0];
        par.run(ranges, k -> {
            int lo = (int) range[k];
            int hi = (int) range[k + 1];
            for (long e = 0; e < allEdges; e++) {
                int w = succ.get(e);
                if (w >= lo && w < hi) {
                    count.add(w, 1);
                }
                if ((e & 0xFFFFF) == 0) {
                    par.check();
                }
            }
        }, null);
        Store.Rising predStart = store.rising("pred-start").size(n + 2);
        long sum = 0;
        for (int v = 0; v <= n; v++) {
            predStart.set(v, sum);
            sum += count.get(v);
            count.set(v, 0); // from now: how many are filled in
        }
        predStart.set(n + 1, sum);
        Store.Ints pred = store.ints("pred").size(Math.max(1, edges[0]));
        par.run(ranges, k -> {
            int lo = (int) range[k];
            int hi = (int) range[k + 1];
            for (int v = 0; v <= n; v++) {
                for (long e = succStart.get(v), end = succStart.get(v + 1); e < end; e++) {
                    int w = succ.get(e);
                    if (w >= lo && w < hi) {
                        int f = count.get(w);
                        pred.set(predStart.get(w) + f, v);
                        count.set(w, f + 1);
                    }
                }
                if ((v & 0xFFFF) == 0) {
                    par.check();
                }
            }
        }, null);
        count.free();

        // dominators and retained sizes
        Dominators.Result dom = Dominators.compute(store, n + 1, root, succStart, succ, predStart, pred,
                f -> l.progress("Finding what holds what", f * 0.9));
        pred.free();
        predStart.free();
        idom = dom.idom;
        reachableCount = dom.reached - 1;
        // shortest paths from the roots (why an object is alive): they need only the references, so
        // they are worked out on a thread of their own meanwhile (not sooner: the dominators take the
        // most memory)
        java.util.concurrent.atomic.AtomicLong pathsDone = new java.util.concurrent.atomic.AtomicLong();
        try (Parallel.Background paths = par.background(b -> shortestPaths(root, b, pathsDone))) {
            retained = store.sizes("retained").size(n + 1);
            for (int i = dom.reached - 1; i > 0; i--) {
                int v = dom.order.get(i);
                long rv = retained.get(v) + shallow.get(v);
                retained.set(v, rv);
                retained.add(idom.get(v), rv);
            }
            reachableBytes = retained.get(root);
            // the dominator tree, as lists of children
            // (as for the predecessors: each thread takes the holders in a range of numbers)
            domStart = store.ints("dom-start").size(n + 2);
            par.run(ranges, k -> {
                int lo = (int) range[k];
                int hi = (int) range[k + 1];
                for (int v = 0; v < n; v++) {
                    int d = idom.get(v);
                    if (d >= lo && d < hi) {
                        domStart.add(d + 1, 1);
                    }
                    if ((v & 0xFFFFF) == 0) {
                        par.check();
                    }
                }
            }, null);
            for (int v = 1; v <= n + 1; v++) {
                domStart.add(v, domStart.get(v - 1));
            }
            domKids = store.ints("dom-kids").size(Math.max(1, reachableCount));
            Store.Ints at = store.ints("dom-fill").size(n + 1);
            par.run(ranges, k -> {
                int lo = (int) range[k];
                int hi = (int) range[k + 1];
                for (int v = lo; v < hi; v++) {
                    at.set(v, domStart.get(v));
                }
                for (int v = 0; v < n; v++) {
                    int d = idom.get(v);
                    if (d >= lo && d < hi) {
                        int f = at.get(d);
                        domKids.set(f, v);
                        at.set(d, f + 1);
                    }
                    if ((v & 0xFFFFF) == 0) {
                        par.check();
                    }
                }
            }, null);
            at.free();
            dom.order.free();

            l.progress("Finding why objects are alive", 0);
            paths.join(() -> l.progress("Finding why objects are alive", Math.min(1, (double) pathsDone.get() / n)));
        }

        // per class (sums per thread, then added up)
        int kinds = classes.size();
        long[] objects = Parallel.split(n, par.threads(), minPart);
        long[][] sums = new long[objects.length - 1][];
        par.run(objects.length - 1, k -> {
            long[] t = new long[3 * kinds]; // count, shallow, retained
            for (int v = (int) objects[k], end = (int) objects[k + 1]; v < end; v++) {
                int ck = classOf.get(v);
                t[3 * ck]++;
                t[3 * ck + 1] += shallow.get(v);
                int d = idom.get(v);
                // retained by the class: objects not held by another object of the same class (a
                // class's static fields count for that class, not for java.lang.Class)
                if (d >= 0 && (d == root || classOf.get(d) != ck) && !classByNode.containsKey(v)) {
                    t[3 * ck + 2] += retained.get(v);
                }
                if ((v & 0xFFFFF) == 0) {
                    par.check();
                }
            }
            sums[k] = t;
        }, null);
        for (long[] t : sums) {
            for (int ck = 0; ck < kinds; ck++) {
                ClassInfo ci = classes.get(ck);
                ci.count += t[3 * ck];
                ci.shallowSum += t[3 * ck + 1];
                ci.retainedSum += t[3 * ck + 2];
            }
        }
        random = new HprofReader(channel, 0, 64 << 10);
        random.idSize = idSize;
        l.progress("Done", 1);
    }


    /** Breadth first from the made-up root: for each object, the one through which it is first reached. */
    private void shortestPaths(int root, Parallel.Background self, java.util.concurrent.atomic.AtomicLong done) {
        Store.Ints parent = store.ints("bfs-parent").size(n + 1);
        Store.Ints queue = store.ints("bfs-queue").size(n + 1);
        long head0 = 0;
        long tail = 0;
        queue.set(tail++, root);
        parent.set(root, root + 1);
        while (head0 < tail) {
            int v = queue.get(head0++);
            for (long e = succStart.get(v), end = succStart.get(v + 1); e < end; e++) {
                int w = succ.get(e);
                if (parent.get(w) == 0) {
                    parent.set(w, v + 1);
                    queue.set(tail++, w);
                }
            }
            if ((head0 & 0xFFFFF) == 0) {
                self.check();
                done.set(head0);
            }
        }
        queue.free();
        bfsParent = parent;
    }

    private static void check(BooleanSupplier cancel, long i) {
        if ((i & 0xFFFF) == 0 && cancel.getAsBoolean()) {
            throw new CancellationException();
        }
    }

    /** Pass 1 over a heap segment: classes, roots, and a node number for every object. */
    private void scanSegment(HprofReader r, long end, BooleanSupplier cancel) throws IOException {
        while (r.position() < end) {
            long at = r.position();
            int sub = r.u1();
            switch (sub) {
                case 0xFF:
                    root(r.id(), RootKind.UNKNOWN, 0, 0);
                    break;
                case 0x01:
                    {
                        root(r.id(), RootKind.JNI_GLOBAL, 0, 0);
                        r.id();
                    }
                    break;
                case 0x02:
                    root(r.id(), RootKind.JNI_LOCAL, r.u4(), r.u4());
                    break;
                case 0x03:
                    root(r.id(), RootKind.JAVA_FRAME, r.u4(), r.u4());
                    break;
                case 0x04:
                    root(r.id(), RootKind.NATIVE_STACK, r.u4(), -1);
                    break;
                case 0x05:
                    root(r.id(), RootKind.STICKY_CLASS, 0, 0);
                    break;
                case 0x06:
                    root(r.id(), RootKind.THREAD_BLOCK, r.u4(), -1);
                    break;
                case 0x07:
                    root(r.id(), RootKind.MONITOR, 0, 0);
                    break;
                case 0x08:
                    {
                        long id = r.id();
                        int serial = r.u4();
                        int stack = r.u4();
                        threads.put(serial, new long[] {id, stack});
                        root(id, RootKind.THREAD_OBJECT, serial, -1);
                    }
                    break;
                case 0x20:
                    {
                        ClassInfo ci = readClass(r);
                        ci.node = n;
                        classById.put(ci.id, classes.size());
                        classes.add(ci);
                        sample(ci.id, 0);
                        object(ci.id, at);
                    }
                    break;
                case 0x21:
                    {
                        long id = r.id();
                        r.u4();
                        long cid = r.id();
                        r.skip(r.u4u());
                        sample(id, cid);
                        object(id, at);
                    }
                    break;
                case 0x22:
                    {
                        long id = r.id();
                        r.u4();
                        long len = r.u4u();
                        r.id();
                        r.skip(len * idSize);
                        sample(id, -((long) T_OBJECT << 33 | len));
                        object(id, at);
                    }
                    break;
                case 0x23:
                    {
                        long id = r.id();
                        r.u4();
                        long len = r.u4u();
                        int type = r.u1();
                        r.skip(len * sizeOf(type, idSize));
                        sample(id, -((long) type << 33 | len));
                        object(id, at);
                    }
                    break;
                default:
                    throw new IOException("unsupported heap dump record 0x" + Integer.toHexString(sub)
                        + " at byte " + at);
            }
            check(cancel, n);
        }
    }

    /** An array's size in the JVM. */
    long arraySize(int type, long len) {
        if (idSize == 4) {
            return align(arrayHeader + len * (type == T_OBJECT ? refSize : sizeOf(type, idSize)));
        }
        return layout.array(type, len);
    }

    private void sample(long id, long kind) {
        if (sampleIds != null && samples < sampleIds.length) {
            sampleIds[samples] = id;
            sampleKinds[samples++] = kind;
        }
    }

    /** One way the JVM lays out objects. */
    private static final class Layout {
        private final boolean compressed;
        private final int header;
        private final int arrayHeader;
        private final int refSize;

        Layout(boolean compressed, int header, int arrayHeader, int refSize) {
            this.compressed = compressed;
            this.header = header;
            this.arrayHeader = arrayHeader;
            this.refSize = refSize;
        }

        public boolean compressed() {
            return compressed;
        }

        public int header() {
            return header;
        }

        public int arrayHeader() {
            return arrayHeader;
        }

        public int refSize() {
            return refSize;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Layout)) {
                return false;
            }
            Layout x = (Layout) o;
            return compressed == x.compressed
                    && header == x.header
                    && arrayHeader == x.arrayHeader
                    && refSize == x.refSize;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(compressed, header, arrayHeader, refSize);
        }

        @Override
        public String toString() {
            return "Layout[" + "compressed=" + compressed + ", " + "header=" + header + ", " + "arrayHeader=" + arrayHeader + ", " + "refSize=" + refSize + "]";
        }

        long instance(long refs, long prims) {
            return align(header + refs * refSize + prims);
        }

        long array(int type, long len) {
            int each = type == T_OBJECT ? refSize : sizeOf(type, 8);
            int at = each >= 8 ? (arrayHeader + 7) & ~7 : arrayHeader;
            return align(at + len * each);
        }
    }

    /**
     * Works out how the JVM laid out objects (compressed pointers or not, the header size) from
     * the dump itself: objects next to each other in dump order are mostly next to each other in
     * memory, so the step from one address to the next is an object's size. The layout that gives
     * those steps most often wins.
     */
    private void objectLayout() {
        Layout[] all = {
            new Layout(true, 12, 16, 4), // compressed pointers (heaps under 32 GB)
            new Layout(false, 12, 16, 8), // no compressed pointers (big heaps, ZGC), compressed class pointers (JDK 15+)
            new Layout(false, 16, 24, 8), // no compressed pointers at all (JDK 8 and 11 big heaps)
            new Layout(true, 8, 12, 4), // compact object headers (JDK 24+)
            new Layout(false, 8, 12, 8),
        };
        Map<Long, long[]> fields = new HashMap<>(); // class id → {references, other bytes}
        for (ClassInfo ci : classes) {
            long refs = 0;
            long prims = 0;
            for (ClassInfo c = ci; c != null; c = c.superIdx < 0 ? null : classes.get(c.superIdx)) {
                for (int t : c.fieldTypes) {
                    if (t == T_OBJECT) {
                        refs++;
                    } else {
                        prims += sizeOf(t, idSize);
                    }
                }
            }
            fields.put(ci.id, new long[] {refs, prims});
        }
        int[] score = new int[all.length];
        for (int i = 0; i + 1 < samples; i++) {
            long kind = sampleKinds[i];
            long step = sampleIds[i + 1] - sampleIds[i];
            if (kind == 0 || sampleKinds[i + 1] == 0 || step <= 0 || step > 1 << 20) {
                continue;
            }
            long[] f = kind > 0 ? fields.get(kind) : null;
            if (kind > 0 && f == null) {
                continue;
            }
            for (int k = 0; k < all.length; k++) {
                long size = kind > 0 ? all[k].instance(f[0], f[1])
                        : all[k].array((int) ((-kind) >>> 33), (-kind) & ((1L << 33) - 1));
                if (size == step) {
                    score[k]++;
                }
            }
        }
        int best = 0;
        for (int k = 1; k < all.length; k++) {
            if (score[k] > score[best]) {
                best = k;
            }
        }
        if (score[best] < Math.max(10, samples / 100)) {
            // too few steps to tell: objects over more than 32 GB of addresses, or far up (ZGC),
            // can't use compressed pointers
            best = maxId - minId > 32L << 30 || minId >= 1L << 40 ? 1 : 0;
        }
        Layout l = all[best];
        compressed = l.compressed();
        header = l.header();
        arrayHeader = l.arrayHeader();
        refSize = l.refSize();
        layout = l;
    }

    private void dropSamples() {
        sampleIds = null;
        sampleKinds = null;
    }

    private void object(long id, long at) {
        ids.set(n, id);
        if (id < minId) {
            minId = id;
        }
        if (id > maxId) {
            maxId = id;
        }
        offsets.set(n, at);
        n++;
        if (n == Integer.MAX_VALUE) {
            throw new IllegalStateException("more than 2 billion objects");
        }
    }

    private void root(long id, RootKind kind, int thread, int frame) {
        rootIds.add(id);
        rootInfos.add(new Root(kind, thread, frame));
    }

    private ClassInfo readClass(HprofReader r) throws IOException {
        ClassInfo ci = new ClassInfo();
        ci.id = r.id();
        r.u4();
        ci.superId = r.id();
        ci.loaderId = r.id();
        r.id(); // signers
        r.id(); // protection domain
        r.id();
        r.id();
        r.u4(); // instance size (as in the dump)
        int cp = r.u2();
        for (int i = 0; i < cp; i++) {
            r.u2();
            r.value(r.u1());
        }
        int ns = r.u2();
        ci.staticNames = new long[ns];
        ci.staticTypes = new int[ns];
        ci.staticValues = new long[ns];
        for (int i = 0; i < ns; i++) {
            ci.staticNames[i] = r.id();
            ci.staticTypes[i] = r.u1();
            ci.staticValues[i] = r.value(ci.staticTypes[i]);
        }
        int nf = r.u2();
        ci.fieldNames = new long[nf];
        ci.fieldTypes = new int[nf];
        for (int i = 0; i < nf; i++) {
            ci.fieldNames[i] = r.id();
            ci.fieldTypes[i] = r.u1();
        }
        return ci;
    }

    /** Where the references are in an instance's data, and the instance's size in the JVM. */
    private void layout(ClassInfo ci) {
        List<Integer> pos = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int at = 0;
        int jvm = 0;
        boolean reference = false;
        for (ClassInfo c = ci; c != null; c = c.superIdx < 0 ? null : classes.get(c.superIdx)) {
            if (c.name.equals("java.lang.ref.Reference")) {
                reference = true;
            }
            for (int i = 0; i < c.fieldNames.length; i++) {
                int t = c.fieldTypes[i];
                if (t == T_OBJECT) {
                    String fname = name(c.fieldNames[i]);
                    if (reference && c.name.equals("java.lang.ref.Reference") && fname.equals("referent")) {
                        ci.referentPos = at;
                    } else {
                        pos.add(at);
                        names.add(fname);
                    }
                    jvm += refSize;
                } else {
                    jvm += sizeOf(t, idSize);
                }
                at += sizeOf(t, idSize);
            }
        }
        ci.refPos = pos.stream().mapToInt(Integer::intValue).toArray();
        ci.refNames = names.toArray(new String[0]);
        ci.shallow = align(header + jvm);
    }

    private int classObjectSize(ClassInfo ci) {
        int base = classClass >= 0 ? classes.get(classClass).shallow : 96;
        int statics = 0;
        for (int t : ci.staticTypes) {
            statics += t == T_OBJECT ? refSize : sizeOf(t, idSize);
        }
        return align(base + statics);
    }

    private static int align(long bytes) {
        return (int) Math.min(Integer.MAX_VALUE & ~7, (bytes + 7) & ~7L);
    }

    /**
     * Pass 2: each object's class, size and references. The objects are cut into parts of about the
     * same number of bytes, read side by side, each into an array of its own; then they are put
     * together in order. Returns how many references there are.
     */
    private long link(Parallel par, Listener l) throws IOException {
        long span = Math.max(1, offsets.get(n - 1) - offsets.get(0));
        int[] cut = cut(par.threads());
        int parts = cut.length - 1;
        Store.Ints count = store.ints("succ-count").size(n);
        LinkPart[] all = new LinkPart[parts];
        java.util.concurrent.atomic.AtomicLong done = new java.util.concurrent.atomic.AtomicLong();
        par.run(parts, k -> {
            LinkPart p = new LinkPart(cut[k], cut[k + 1], k == 0 ? succ : store.ints("succ-part"));
            all[k] = p;
            p.run(par, count, done);
        }, () -> l.progress("Linking objects", Math.min(1, (double) done.get() / span)));

        // primitive arrays' made-up classes, numbered in the order they first come (as on one thread)
        int[] firstOf = new int[primClass.length];
        java.util.Arrays.fill(firstOf, Integer.MAX_VALUE);
        for (LinkPart p : all) {
            for (int t = 0; t < firstOf.length; t++) {
                if (p.firstPrim[t] >= 0 && p.firstPrim[t] < firstOf[t]) {
                    firstOf[t] = p.firstPrim[t];
                }
            }
        }
        int[] prim = new int[primClass.length];
        while (true) {
            int t = -1;
            for (int i = 0; i < firstOf.length; i++) {
                if (firstOf[i] != Integer.MAX_VALUE && (t < 0 || firstOf[i] < firstOf[t])) {
                    t = i;
                }
            }
            if (t < 0) {
                break;
            }
            prim[t] = primClass(t);
            firstOf[t] = Integer.MAX_VALUE;
        }
        // where each object's references start
        long sum = 0;
        for (int v = 0; v < n; v++) {
            succStart.set(v, sum);
            sum += count.get(v);
            par.checkCancel(v);
        }
        count.free();
        long edges = sum;
        if (edges > 0) {
            succ.size(edges);
        }
        // the parts' references into place, and their primitive arrays' classes
        par.run(parts, k -> {
            LinkPart p = all[k];
            if (k > 0) {
                long base = succStart.get(p.from);
                for (long i = 0; i < p.edges; i++) {
                    succ.set(base + i, p.out.get(i));
                    if ((i & 0xFFFFF) == 0) {
                        par.check();
                    }
                }
                p.out.free();
            }
            if (p.prims) {
                for (int v = p.from; v < p.to; v++) {
                    int c = classOf.get(v);
                    if (c < 0) {
                        classOf.set(v, prim[-1 - c]);
                    }
                    if ((v & 0xFFFFF) == 0) {
                        par.check();
                    }
                }
            }
        }, null);
        for (LinkPart p : all) {
            totalBytes += p.bytes;
        }
        return edges;
    }

    /**
     * Objects {@code 0 .. n} cut into parts of about the same number of bytes in the dump, a few
     * for each of {@code threads} (none smaller than {@code minPart} objects): the first object of
     * each part, then n.
     */
    int[] cut(int threads) {
        long first = offsets.get(0);
        long span = Math.max(1, offsets.get(n - 1) - first);
        int want = (int) Math.max(1, Math.min(threads * 4L, n / minPart));
        int[] cut = new int[want + 1];
        int parts = 0;
        for (int k = 1; k < want; k++) {
            int v = firstAtOrAfter(first + span * k / want);
            if (v > cut[parts] && v < n) {
                cut[++parts] = v;
            }
        }
        cut[++parts] = n;
        return java.util.Arrays.copyOf(cut, parts + 1);
    }

    /** For work on the index on more than one thread (as many as reading it used). */
    Parallel parallel(BooleanSupplier cancel) {
        return new Parallel(workers, cancel);
    }

    /** The fewest objects worth a part of their own. */
    int minPart() {
        return minPart;
    }

    /** The first object at or after this file position (n: none). */
    private int firstAtOrAfter(long pos) {
        int lo = 0;
        int hi = n;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (offsets.get(mid) < pos) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /** Objects {@code from .. to} of pass 2, read on one thread. */
    private final class LinkPart {
        final int from;
        final int to;
        final Store.Ints out; // the references, from this part's first
        long edges;
        long bytes; // the objects' sizes in the JVM
        final int[] firstPrim = new int[primClass.length]; // by type: the first primitive array, or -1
        boolean prims;

        LinkPart(int from, int to, Store.Ints out) {
            this.from = from;
            this.to = to;
            this.out = out;
            java.util.Arrays.fill(firstPrim, -1);
        }

        void run(Parallel par, Store.Ints count, java.util.concurrent.atomic.AtomicLong done) throws IOException {
            HprofReader r = new HprofReader(channel, offsets.get(from), 1 << 20);
            r.idSize = idSize;
            byte[] data = new byte[256];
            long reported = offsets.get(from);
            for (int v = from; v < to; v++) {
                long start = edges;
                r.seek(offsets.get(v));
                int sub = r.u1();
                int size;
                switch (sub) {
                    case 0x20:
                        {
                            ClassInfo ci = readClass(r);
                            classOf.set(v, classClass >= 0 ? classClass : classById.get(ci.id));
                            ClassInfo me = classes.get(classById.get(ci.id));
                            size = classObjectSize(me);
                            for (int i = 0; i < ci.staticTypes.length; i++) {
                                if (ci.staticTypes[i] == T_OBJECT) {
                                    edge(v, ci.staticValues[i]);
                                }
                            }
                            edge(v, ci.superId);
                            edge(v, ci.loaderId);
                        }
                        break;
                    case 0x21:
                        {
                            r.id();
                            r.u4();
                            long cid = r.id();
                            int len = (int) r.u4u();
                            if (len > data.length) {
                                data = new byte[Math.max(len, data.length * 2)];
                            }
                            r.bytes(data, 0, len);
                            Integer cix = classById.get(cid);
                            if (cix == null) {
                                throw new IOException("an object of a class that isn't in the dump (0x"
                                        + Long.toHexString(cid) + ")");
                            }
                            ClassInfo ci = classes.get(cix);
                            classOf.set(v, cix);
                            size = ci.shallow;
                            for (int p0 : ci.refPos) {
                                if (p0 + idSize <= len) {
                                    edge(v, idAt(data, p0));
                                }
                            }
                        }
                        break;
                    case 0x22:
                        {
                            r.id();
                            r.u4();
                            long len = r.u4u();
                            long cid = r.id();
                            Integer cix = classById.get(cid);
                            if (cix == null) {
                                prim(v, T_OBJECT);
                            } else {
                                classOf.set(v, cix);
                            }
                            size = (int) arraySize(T_OBJECT, len);
                            for (long i = 0; i < len; i++) {
                                edge(v, r.id());
                            }
                        }
                        break;
                    case 0x23:
                        {
                            r.id();
                            r.u4();
                            long len = r.u4u();
                            int type = r.u1();
                            prim(v, type);
                            size = (int) arraySize(type, len);
                        }
                        break;
                    default:
                        throw new IOException("unsupported heap dump record 0x" + Integer.toHexString(sub));
                }
                shallow.set(v, size);
                bytes += size;
                count.set(v, (int) (edges - start));
                if ((v & 0xFFFF) == 0) {
                    par.check();
                    long at = offsets.get(v);
                    done.addAndGet(at - reported);
                    reported = at;
                }
            }
            done.addAndGet((to < n ? offsets.get(to) : offsets.get(n - 1)) - reported);
        }

        /** Its class comes later: the made-up class of primitive arrays of this type. */
        private void prim(int v, int type) {
            classOf.set(v, -1 - type);
            if (firstPrim[type] < 0) {
                firstPrim[type] = v;
            }
            prims = true;
        }

        private void edge(int from, long id) {
            if (id == 0) {
                return;
            }
            int to = idMap.get(id);
            if (to >= 0 && to != from) {
                out.set(edges++, to);
            }
        }
    }

    private long idAt(byte[] b, int p) {
        long v = 0;
        for (int i = 0; i < idSize; i++) {
            v = (v << 8) | (b[p + i] & 0xFF);
        }
        return v;
    }

    /** The made-up class of primitive arrays of this type (or Object[] when a class is missing). */
    private int primClass(int type) {
        if (primClass[type] == 0) {
            ClassInfo ci = new ClassInfo();
            ci.name = type == T_OBJECT ? "java.lang.Object[]" : PRIM_NAMES[type] + "[]";
            ci.primType = type;
            ci.refPos = new int[0];
            ci.refNames = new String[0];
            classes.add(ci);
            primClass[type] = classes.size(); // 1-based
        }
        return primClass[type] - 1;
    }

    static int sizeOf(int type, int idSize) {
        switch (type) {
            case T_OBJECT:
                return idSize;
            case T_BOOLEAN: case T_BYTE:
                return 1;
            case T_CHAR: case T_SHORT:
                return 2;
            case T_FLOAT: case T_INT:
                return 4;
            case T_DOUBLE: case T_LONG:
                return 8;
            default:
                throw new IllegalArgumentException("unknown value type " + type);
        }
    }

    private String name(long id) {
        String s = strings.get(id);
        return s == null ? "?" : s;
    }

    private String javaName(long classId) {
        Long nameId = classNameIds.get(classId);
        return nameId == null ? "?" : readable(name(nameId));
    }

    /** "java/util/HashMap" → "java.util.HashMap", "[[I" → "int[][]", "[Ljava/lang/String;" → "java.lang.String[]". */
    static String readable(String internal) {
        int dims = 0;
        while (dims < internal.length() && internal.charAt(dims) == '[') {
            dims++;
        }
        String base = internal.substring(dims);
        if (dims > 0) {
            switch (base) {
                case "Z":
                    base = "boolean";
                    break;
                case "C":
                    base = "char";
                    break;
                case "F":
                    base = "float";
                    break;
                case "D":
                    base = "double";
                    break;
                case "B":
                    base = "byte";
                    break;
                case "S":
                    base = "short";
                    break;
                case "I":
                    base = "int";
                    break;
                case "J":
                    base = "long";
                    break;
                default:
                    base = base.startsWith("L") && base.endsWith(";") ? base.substring(1, base.length() - 1) : base;
                    break;
            }
        }
        StringBuilder dimsText = new StringBuilder();
        for (int i = 0; i < dims; i++) {
            dimsText.append("[]");
        }
        return base.replace('/', '.') + dimsText;
    }

    // ---------------------------------------------------------------- what the UI asks

    public Path file() {
        return file;
    }

    @Override
    public String fileName() {
        return file.getFileName().toString();
    }

    @Override
    public String location() {
        return file.toAbsolutePath().toString();
    }

    @Override
    public long fileBytes() {
        try {
            return channel.size();
        } catch (IOException e) {
            return 0;
        }
    }

    @Override
    public List<HeapFindings.Finding> findings() throws IOException {
        return HeapFindings.of(this);
    }

    @Override
    public HeapWaste.Report waste(Listener listener, BooleanSupplier cancel) throws IOException {
        return HeapWaste.of(this, listener, cancel);
    }

    @Override
    public HeapMap.Box map(int focus) throws IOException {
        return HeapMap.read(this, focus);
    }

    /** When the dump was taken (ms since 1970). */
    public long timestamp() {
        return timestamp;
    }

    public boolean isOnDisk() {
        return store.isOnDisk();
    }

    /** True when sizes assume compressed pointers (12-byte headers, 4-byte references). */
    public boolean compressedPointers() {
        return compressed;
    }

    public int objectCount() {
        return n;
    }

    public int reachableCount() {
        return reachableCount;
    }

    /** Bytes of all objects in the dump. */
    public long totalBytes() {
        return totalBytes;
    }

    /** Bytes of the objects reachable through strong references (what can't be freed). */
    public long reachableBytes() {
        return reachableBytes;
    }

    /** The made-up node that refers to all GC roots. */
    public int root() {
        return n;
    }

    public long shallow(int node) {
        return node == n ? 0 : shallow.get(node);
    }

    public long retained(int node) {
        return retained.get(node);
    }

    /** The object that holds this one (its immediate dominator), or -1. */
    public int holder(int node) {
        return node == n ? -1 : idom.get(node);
    }

    public boolean isReachable(int node) {
        return node == n || bfsParent.get(node) != 0;
    }

    public long objectId(int node) {
        if (node == n) {
            return 0;
        }
        try {
            synchronized (random) {
                random.seek(offsets.get(node));
                random.u1(); // the record's kind
                return random.id();
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public String className(int node) {
        return node == n ? "" : classes.get(classOf.get(node)).name;
    }

    public boolean isClassObject(int node) {
        return classByNode.containsKey(node);
    }

    /** The objects this one holds (dominates), the biggest first; at most {@code max}. */
    public int[] held(int node, int max) {
        long a = domStart.get(node);
        long b = domStart.get(node + 1);
        int k = (int) (b - a);
        Integer[] kids = new Integer[k];
        for (int i = 0; i < k; i++) {
            kids[i] = domKids.get(a + i);
        }
        java.util.Arrays.sort(kids, (x, y) -> Long.compare(retained.get(y), retained.get(x)));
        int m = Math.min(max, k);
        int[] out = new int[m];
        for (int i = 0; i < m; i++) {
            out[i] = kids[i];
        }
        return out;
    }

    /** Calls {@code f} with each object this one holds directly (its children in the dominator tree). */
    public void eachHeld(int node, java.util.function.IntConsumer f) {
        for (int e = domStart.get(node), end = domStart.get(node + 1); e < end; e++) {
            f.accept(domKids.get(e));
        }
    }

    /** Totals for one class among the objects an object holds. */
    public static final class Tally {
        public long count;
        /** Bytes of the objects not held by another object of the same class (no double counting). */
        public long retained;
        public long shallow;
        public int sample = -1;
    }

    /**
     * Everything this object holds (its dominator subtree), by class; stops after {@code limit}
     * objects (returns null then).
     */
    public Map<String, Tally> heldByClass(int node, long limit) {
        Map<Integer, Tally> by = new HashMap<>();
        Store.Ints stack = store.ints("subtree-stack");
        try {
            long sp = 0;
            for (long e = domStart.get(node), end = domStart.get(node + 1); e < end; e++) {
                stack.set(sp++, domKids.get(e));
            }
            long seen = 0;
            while (sp > 0) {
                int v = stack.get(--sp);
                if (++seen > limit) {
                    return null;
                }
                int c = classOf.get(v);
                Tally t = by.computeIfAbsent(c, k -> new Tally());
                t.count++;
                t.shallow += shallow.get(v);
                int h = idom.get(v);
                if (h == node || classOf.get(h) != c) {
                    t.retained += retained.get(v);
                    if (t.sample < 0 || retained.get(v) > retained.get(t.sample)) {
                        t.sample = v;
                    }
                }
                for (long e = domStart.get(v), end = domStart.get(v + 1); e < end; e++) {
                    stack.set(sp++, domKids.get(e));
                }
            }
        } finally {
            stack.free();
        }
        Map<String, Tally> out = new HashMap<>();
        by.forEach((c, t) -> out.merge(classes.get(c).name, t, (a, b) -> {
            a.count += b.count;
            a.retained += b.retained;
            a.shallow += b.shallow;
            return a;
        }));
        return out;
    }

    /** How many objects this one holds directly (dominator tree children). */
    public int heldCount(int node) {
        return domStart.get(node + 1) - domStart.get(node);
    }

    /** Every class with objects, the most retained first. */
    public List<ClassStat> classes() {
        List<ClassStat> out = new ArrayList<>();
        for (ClassInfo ci : classes) {
            if (ci.count > 0) {
                out.add(new ClassStat(ci.name, ci.count, ci.shallowSum, ci.retainedSum));
            }
        }
        out.sort((x, y) -> Long.compare(y.retained(), x.retained()));
        return out;
    }

    /** The objects of a class, the biggest (retained) first; at most {@code max}. */
    public int[] objectsOf(String className, int max) {
        int cix = -1;
        for (int i = 0; i < classes.size(); i++) {
            if (classes.get(i).name.equals(className)) {
                cix = i;
                break;
            }
        }
        if (cix < 0) {
            return new int[0];
        }
        java.util.PriorityQueue<Integer> top = new java.util.PriorityQueue<>(
                (x, y) -> Long.compare(retained.get(x), retained.get(y)));
        for (int v = 0; v < n; v++) {
            if (classOf.get(v) == cix && !classByNode.containsKey(v)) {
                top.add(v);
                if (top.size() > max) {
                    top.poll();
                }
            }
        }
        int[] out = new int[top.size()];
        for (int i = out.length - 1; i >= 0; i--) {
            out[i] = top.poll();
        }
        return out;
    }

    /** The class whose Class object this node is, or null. */
    private ClassInfo classOfClassObject(int node) {
        return classByNode.get(node);
    }

    /**
     * Why this object is alive: the shortest chain of strong references from a GC root to it.
     * The first step is the root (its {@code via} says what kind of root); empty when nothing
     * strong reaches it.
     */
    public List<Step> pathFromRoot(int node) throws IOException {
        List<Integer> chain = new ArrayList<>();
        int v = node;
        if (bfsParent.get(v) == 0) {
            return java.util.Collections.emptyList();
        }
        while (v != n) {
            chain.add(v);
            v = bfsParent.get(v) - 1;
            if (chain.size() > 100_000) {
                break;
            }
        }
        java.util.Collections.reverse(chain);
        List<Step> out = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            int w = chain.get(i);
            out.add(new Step(w, i == 0 ? rootText(w) : via(chain.get(i - 1), w)));
        }
        return out;
    }

    /** What kind of GC root this is, in words. */
    public String rootText(int node) {
        ClassInfo c = classOfClassObject(node);
        if (c != null) {
            return "a loaded class (its static fields)";
        }
        Root r = rootOf.get(node);
        if (r == null) {
            return "a GC root";
        }
        switch (r.kind()) {
            case JAVA_FRAME:
                {
                    Frame f = frame(r.threadSerial(), r.frame());
                    return "a local variable" + (f == null ? "" : " in " + shortClass(f.className()) + "." + f.method() + "()")
                            + " of thread " + threadName(r.threadSerial());
                }
            case THREAD_OBJECT:
                return "a running thread";
            case JNI_GLOBAL:
                return "a JNI global reference (native code)";
            case JNI_LOCAL:
                return "a JNI local reference in thread " + threadName(r.threadSerial());
            case NATIVE_STACK:
                return "native code in thread " + threadName(r.threadSerial());
            case THREAD_BLOCK:
                return "thread " + threadName(r.threadSerial());
            case MONITOR:
                return "a lock in use (synchronized)";
            case STICKY_CLASS:
                return "a class the JVM keeps";
            default:
                return "the JVM";
        }
    }

    private Frame frame(int threadSerial, int frameNo) {
        long[] t = threads.get(threadSerial);
        if (t == null || frameNo < 0) {
            return null;
        }
        long[] frames = traces.get((int) t[1]);
        if (frames == null || frameNo >= frames.length) {
            return null;
        }
        return frameById.get(frames[frameNo]);
    }

    private String threadName(int serial) {
        long[] t = threads.get(serial);
        if (t == null) {
            return "#" + serial;
        }
        try {
            int v = nodeOf(t[0]);
            String name = v < 0 ? null : stringField(v, "name");
            return name == null ? "#" + serial : "\"" + name + "\"";
        } catch (IOException e) {
            return "#" + serial;
        }
    }

    /** How many threads the dump has (with their stacks). */
    public int threadCount() {
        return threads.size();
    }

    /**
     * The dump's threads as a thread dump (jstack's format): names, states and stacks. A heap dump
     * doesn't say which locks threads hold, so there are none.
     */
    public String threadDumpText() throws IOException {
        StringBuilder sb = new StringBuilder();
        if (timestamp > 0) {
            sb.append(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                    .format(java.time.Instant.ofEpochMilli(timestamp).atZone(java.time.ZoneId.systemDefault())))
                    .append('\n');
        }
        sb.append("Full thread dump (the threads in ").append(file.getFileName()).append("):\n\n");
        List<Integer> serials = new ArrayList<>(threads.keySet());
        java.util.Collections.sort(serials);
        for (int serial : serials) {
            long[] t = threads.get(serial);
            int v = nodeOf(t[0]);
            Map<String, Long> f = v < 0 ? java.util.Collections.emptyMap() : primitiveFields(v);
            Map<String, Long> h = f;
            if (v >= 0 && !f.containsKey("threadStatus")) { // JDK 19 and later: in Thread.holder
                int holderNode = refField(v, "holder");
                if (holderNode >= 0) {
                    h = primitiveFields(holderNode);
                }
            }
            String name = v < 0 ? null : stringField(v, "name");
            long tid = f.getOrDefault("tid", (long) serial);
            sb.append('"').append(name == null ? "Thread-" + serial : name).append("\" #").append(tid);
            if (h.getOrDefault("daemon", 0L) != 0) {
                sb.append(" daemon");
            }
            sb.append(" prio=").append(h.getOrDefault("priority", 5L)).append(" tid=0x0 nid=0x0\n");
            sb.append("   java.lang.Thread.State: ").append(state(h.getOrDefault("threadStatus", 5L))).append('\n');
            long[] frames = traces.get((int) t[1]);
            if (frames != null) {
                for (long fid : frames) {
                    Frame fr = frameById.get(fid);
                    if (fr == null) {
                        continue;
                    }
                    sb.append("\tat ").append(fr.className()).append('.').append(fr.method()).append('(');
                    if (fr.line() == -3) {
                        sb.append("Native Method");
                    } else if (fr.file() == null || fr.file().isEmpty()) {
                        sb.append("Unknown Source");
                    } else {
                        sb.append(fr.file());
                        if (fr.line() > 0) {
                            sb.append(':').append(fr.line());
                        }
                    }
                    sb.append(")\n");
                }
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** A thread's state from its threadStatus (JVMTI flags), as Thread.State names it. */
    static String state(long status) {
        if ((status & 0x4) != 0) {
            return "RUNNABLE";
        }
        if ((status & 0x400) != 0) {
            return "BLOCKED (on object monitor)";
        }
        if ((status & 0x10) != 0) {
            return (status & 0x200) != 0 ? "WAITING (parking)" : "WAITING (on object monitor)";
        }
        if ((status & 0x20) != 0) {
            return (status & 0x40) != 0 ? "TIMED_WAITING (sleeping)"
                    : (status & 0x200) != 0 ? "TIMED_WAITING (parking)" : "TIMED_WAITING (on object monitor)";
        }
        if ((status & 0x2) != 0) {
            return "TERMINATED";
        }
        return (status & 0x1) == 0 ? "NEW" : "RUNNABLE";
    }

    private int nodeOf(long id) {
        // ids are in node order only by chance: search the thread objects' roots instead
        for (Map.Entry<Integer, Root> e : rootOf.entrySet()) {
            if (objectId(e.getKey()) == id) {
                return e.getKey();
            }
        }
        return -1;
    }

    static String shortClass(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? name : name.substring(i + 1);
    }

    /** How {@code from} refers to {@code to}: a field name, "[3]", "static NAME". */
    public String via(int from, int to) throws IOException {
        long target = objectId(to);
        synchronized (random) {
            random.seek(offsets.get(from));
            int sub = random.u1();
            switch (sub) {
                case 0x20:
                    {
                        ClassInfo ci = readClass(random);
                        for (int i = 0; i < ci.staticNames.length; i++) {
                            if (ci.staticTypes[i] == T_OBJECT && ci.staticValues[i] == target) {
                                return "static " + name(ci.staticNames[i]);
                            }
                        }
                        if (ci.superId == target) {
                            return "super class";
                        }
                        return "class loader";
                    }
                case 0x21:
                    {
                        random.id();
                        random.u4();
                        long cid = random.id();
                        int len = (int) random.u4u();
                        byte[] data = new byte[len];
                        random.bytes(data, 0, len);
                        ClassInfo ci = classes.get(classById.get(cid));
                        for (int i = 0; i < ci.refPos.length; i++) {
                            if (idAt(data, ci.refPos[i]) == target) {
                                return ci.refNames[i];
                            }
                        }
                        return "?";
                    }
                case 0x22:
                    {
                        random.id();
                        random.u4();
                        long len = random.u4u();
                        random.id();
                        for (long i = 0; i < len; i++) {
                            if (random.id() == target) {
                                return "[" + i + "]";
                            }
                        }
                        return "[?]";
                    }
                default:
                    {
                        return "?";
                    }
            }
        }
    }

    /**
     * A short description: "HashMap (20,000 entries)", "String \"hello\"", "byte[512]",
     * "class LeakApp".
     */
    public String describe(int node) {
        if (node == n) {
            return "GC roots";
        }
        try {
            ClassInfo c = classOfClassObject(node);
            if (c != null) {
                return "class " + c.name;
            }
            String cls = className(node);
            if (cls.equals("java.lang.String")) {
                String s = stringValue(node, 80);
                return s == null ? cls : "String \"" + s + "\"";
            }
            if (cls.endsWith("[]")) {
                long len = arrayLength(node);
                return cls.substring(0, cls.length() - 2) + "[" + String.format("%,d", len) + "]";
            }
            Map<String, Long> f = primitiveFields(node);
            Long size = f.get("size");
            if (size == null) {
                size = f.get("count");
            }
            if (size != null && f.containsKey("size")) {
                return cls + " (" + String.format("%,d", size.intValue()) + (cls.contains("Map") ? " entries)" : " items)");
            }
            if (cls.equals("java.lang.Thread")) {
                String name = stringField(node, "name");
                if (name != null) {
                    return "Thread \"" + name + "\"";
                }
            }
            return cls;
        } catch (IOException e) {
            return className(node);
        }
    }

    private long arrayLength(int node) throws IOException {
        synchronized (random) {
            random.seek(offsets.get(node));
            random.u1();
            random.id();
            random.u4();
            return random.u4u();
        }
    }

    /** The int, long, short, byte, char and boolean fields of an instance, by name. */
    Map<String, Long> primitiveFields(int node) throws IOException {
        Map<String, Long> out = new HashMap<>();
        synchronized (random) {
            random.seek(offsets.get(node));
            if (random.u1() != 0x21) {
                return out;
            }
            random.id();
            random.u4();
            long cid = random.id();
            random.u4();
            for (ClassInfo c = classes.get(classById.get(cid)); c != null;
                 c = c.superIdx < 0 ? null : classes.get(c.superIdx)) {
                for (int i = 0; i < c.fieldNames.length; i++) {
                    long val = random.value(c.fieldTypes[i]);
                    if (c.fieldTypes[i] != T_OBJECT) {
                        out.putIfAbsent(name(c.fieldNames[i]), val);
                    }
                }
            }
        }
        return out;
    }

    /** The object a reference field points to, or -1. */
    int refField(int node, String field) throws IOException {
        long target = 0;
        synchronized (random) {
            random.seek(offsets.get(node));
            if (random.u1() != 0x21) {
                return -1;
            }
            random.id();
            random.u4();
            long cid = random.id();
            random.u4();
            outer:
            for (ClassInfo c = classes.get(classById.get(cid)); c != null;
                 c = c.superIdx < 0 ? null : classes.get(c.superIdx)) {
                for (int i = 0; i < c.fieldNames.length; i++) {
                    long val = random.value(c.fieldTypes[i]);
                    if (c.fieldTypes[i] == T_OBJECT && name(c.fieldNames[i]).equals(field)) {
                        target = val;
                        break outer;
                    }
                }
            }
        }
        if (target == 0) {
            return -1;
        }
        // the referenced object is one of this node's successors
        for (long e = succStart.get(node), end = succStart.get(node + 1); e < end; e++) {
            int w = succ.get(e);
            if (objectId(w) == target) {
                return w;
            }
        }
        return -1;
    }

    private String stringField(int node, String field) throws IOException {
        int s = refField(node, field);
        return s < 0 ? null : stringValue(s, 200);
    }

    /** The text of a java.lang.String (Latin-1 or UTF-16 bytes, or chars), cut at {@code max}. */
    public String stringValue(int node, int max) throws IOException {
        int arr = refField(node, "value");
        if (arr < 0) {
            return null;
        }
        Long coder = primitiveFields(node).get("coder");
        synchronized (random) {
            random.seek(offsets.get(arr));
            if (random.u1() != 0x23) {
                return null;
            }
            random.id();
            random.u4();
            long len = random.u4u();
            int type = random.u1();
            StringBuilder sb = new StringBuilder();
            if (type == T_CHAR) {
                for (long i = 0; i < len && sb.length() < max; i++) {
                    sb.append((char) random.u2());
                }
            } else if (type == T_BYTE && coder != null && coder == 1) { // UTF-16, little-endian on x86 and ARM
                for (long i = 0; i + 1 < len && sb.length() < max; i += 2) {
                    int lo = random.u1();
                    int hi = random.u1();
                    sb.append((char) (lo | hi << 8));
                }
            } else if (type == T_BYTE) {
                for (long i = 0; i < len && sb.length() < max; i++) {
                    sb.append((char) random.u1());
                }
            }
            if (sb.length() >= max) {
                sb.append('…');
            }
            return sb.toString();
        }
    }

    // ---------------------------------------------------------------- for reports in this package

    Store store() {
        return store;
    }

    int arrayHeader() {
        return arrayHeader;
    }

    int refSize() {
        return refSize;
    }

    /** The index of a node's class in {@link #classes}. */
    int classIndex(int node) {
        return classOf.get(node);
    }

    /** The index of the class with this name, or -1. */
    int classIndex(String name) {
        for (int i = 0; i < classes.size(); i++) {
            if (name.equals(classes.get(i).name)) {
                return i;
            }
        }
        return -1;
    }

    /** True when the class (by index) is this class or extends it. */
    boolean extendsClass(int classIdx, String name) {
        for (int c = classIdx; c >= 0; c = classes.get(c).superIdx) {
            if (name.equals(classes.get(c).name)) {
                return true;
            }
        }
        return false;
    }

    /** The objects this one refers to (strongly). */
    int[] refs(int node) {
        long a = succStart.get(node);
        long b = succStart.get(node + 1);
        int[] out = new int[(int) (b - a)];
        for (int i = 0; i < out.length; i++) {
            out[i] = succ.get(a + i);
        }
        return out;
    }

    /** The object through which the shortest path from a GC root reaches this one; root() for a root, -1 when unreachable. */
    int parent(int node) {
        return node == n ? -1 : bfsParent.get(node) - 1;
    }

    /** Where a field of this type is in an instance's data (as in the dump), or -1. */
    int fieldPos(int classIdx, String field, int type) {
        int at = 0;
        for (int c = classIdx; c >= 0; c = classes.get(c).superIdx) {
            ClassInfo ci = classes.get(c);
            for (int i = 0; i < ci.fieldNames.length; i++) {
                if (ci.fieldTypes[i] == type && name(ci.fieldNames[i]).equals(field)) {
                    return at;
                }
                at += sizeOf(ci.fieldTypes[i], idSize);
            }
        }
        return -1;
    }

    /**
     * Called for each wanted object in a pass over the dump, with the reader at the object's data:
     * an instance's field values ({@code length} bytes), or an array's elements ({@code length} of
     * them). Called on several threads at once, for different parts (see {@link #cut}); within a
     * part, in object order.
     */
    interface Visitor {
        void visit(int part, int node, int record, HprofReader r, long length) throws IOException;
    }

    /**
     * One pass over the dump's objects for the nodes in {@code wanted} (instances and arrays), the
     * parts {@code cut} read side by side.
     */
    void scan(BitSet wanted, int[] cut, Visitor visitor, Parallel par, Listener l) throws IOException {
        Listener listener = throttled(l);
        long all = Math.max(1, wanted.cardinality());
        java.util.concurrent.atomic.AtomicLong done = new java.util.concurrent.atomic.AtomicLong();
        par.run(cut.length - 1, k -> {
            HprofReader r = new HprofReader(channel, offsets.get(cut[k]), 1 << 20);
            r.idSize = idSize;
            long seen = 0;
            for (int v = wanted.nextSetBit(cut[k]); v >= 0 && v < cut[k + 1]; v = wanted.nextSetBit(v + 1)) {
                r.seek(offsets.get(v));
                int sub = r.u1();
                switch (sub) {
                    case 0x20:
                        break; // a class: not an instance or array
                    case 0x21:
                        {
                            r.id();
                            r.u4();
                            r.id();
                            long len = r.u4u();
                            visitor.visit(k, v, sub, r, len);
                        }
                        break;
                    case 0x22:
                        {
                            r.id();
                            r.u4();
                            long len = r.u4u();
                            r.id();
                            visitor.visit(k, v, sub, r, len);
                        }
                        break;
                    case 0x23:
                        {
                            r.id();
                            r.u4();
                            long len = r.u4u();
                            int type = r.u1();
                            visitor.visit(k, v, sub, r, len * sizeOf(type, idSize));
                        }
                        break;
                    default:
                        throw new IOException("unsupported heap dump record 0x" + Integer.toHexString(sub));
                }
                if ((++seen & 0xFFFF) == 0) {
                    par.check();
                    done.addAndGet(0x10000);
                }
            }
        }, () -> listener.progress("", Math.min(1, (double) done.get() / all)));
    }

    /** Reads an int (4 bytes, big-endian) at {@code p} of an instance's data. */
    static int intAt(byte[] b, int p) {
        return (b[p] & 0xFF) << 24 | (b[p + 1] & 0xFF) << 16 | (b[p + 2] & 0xFF) << 8 | (b[p + 3] & 0xFF);
    }

    /** Deletes index folders left by earlier runs (a crash, or Windows keeping mapped files). */
    public static void cleanUp(Path parent) {
        if (!Files.isDirectory(parent)) {
            return;
        }
        try (java.util.stream.Stream<Path> s = Files.list(parent)) {
            for (Path d : s.collect(java.util.stream.Collectors.toList())) {
                try (java.util.stream.Stream<Path> w = Files.walk(d)) {
                    for (Path p : w.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList())) {
                        Files.deleteIfExists(p);
                    }
                } catch (IOException e) {
                    // in use by another window
                }
            }
        } catch (IOException e) {
            // nothing to clean
        }
    }
}
