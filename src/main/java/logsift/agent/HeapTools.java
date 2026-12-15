package logsift.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import logsift.heap.HeapDump;
import logsift.heap.HeapFindings;
import logsift.heap.HeapMap;
import logsift.heap.HeapModel;
import logsift.heap.HeapWaste;

/**
 * Heap dump files (.hprof) for agents, explained as the Heap Dump tab explains them: what fills
 * the memory and what keeps it alive, the biggest objects and what they hold, why an object is
 * alive, memory spent for nothing, the classes and the map. Only the explanation goes back, never
 * the objects' values (strings in the waste are cut short and masked like any answer). A dump is
 * read once per session for all these tools ({@link OpenHeaps}); one on a server is read there or
 * copied here, as the person allows each time ({@link RemoteDumps}). heap_dump takes one, as the
 * person allows.
 */
public final class HeapTools {
    private HeapTools() {}

    public static List<Tool> all() {
        return List.of(ANALYZE_HEAP_DUMP, HEAP_WHY_ALIVE, HEAP_OBJECTS, HEAP_WASTE, HEAP_CLASSES, HEAP_MAP, HEAP_THREADS);
    }

    private record Def(String name, String title, String description, Map<String, Object> inputSchema, Body body)
            implements Tool {
        @Override
        public String run(Args args, Workspace w) throws Exception {
            return body.run(args, w);
        }
    }

    @FunctionalInterface
    private interface Body {
        String run(Tool.Args a, Workspace w) throws Exception;
    }

    /** What a tool does with an open dump. */
    @FunctionalInterface
    private interface OnDump {
        String run(OpenHeaps.Open o, HeapModel m) throws Exception;
    }

    /** The arguments every heap tool takes: the dump, here or on a server. */
    private static Tool.Schema dumpArgs() {
        return new Tool.Schema().string("path", "The heap dump (.hprof): a path here, or the full path on server.", true)
                .string("server", "Only for a dump on a server: how to reach it over SSH, as in Log Locations "
                        + "(deploy@prod-7, prod-7:2222). The person is asked first.", false)
                .choice("on_server", "With server: read_there (default: Logsift's reader runs there at low priority) "
                        + "or copy_here (copied to this computer, then read here).", false, "read_there", "copy_here")
                .string("index_folder", "With server and read_there: a folder there for the reader's index, on a "
                        + "disk with room (default: ~/.logsift/heap there).", false);
    }

    private static final String AGAIN = " A big dump takes a while to read (once for all heap tools): call again "
            + "when told.";

    /** Runs {@code body} on the dump the arguments name, then cuts and masks the answer. */
    private static String onDump(Tool.Args a, Workspace w, OnDump body) throws Exception {
        int max = (int) a.number("max_chars", Workspace.DEFAULT_MAX_CHARS, 500, Workspace.HARD_MAX_CHARS);
        OpenHeaps.Open o = dump(a, w);
        try {
            return w.finish(body.run(o, o.model), max);
        } finally {
            w.heaps().release(o);
        }
    }

    // ---------------------------------------------------------------- the tools

    static final Tool ANALYZE_HEAP_DUMP = new Def("analyze_heap_dump", "Explain a heap dump",
            "Explains a Java heap dump file (.hprof): what fills the memory, in sentences (\"one HashMap in static "
                    + "SessionCache.CACHE holds 1.2 GB: mostly 20,000 sessions\") with the chain of references that keeps "
                    + "it alive, memory that isn't strongly reachable, memory spent on copies of the same strings and "
                    + "empty collections, and the classes with the most memory. Object ids (obj:123) go to heap_why_alive "
                    + "and heap_objects. A dump on a server: give server. heap_dump takes one of a running JVM (always "
                    + "asked); heap_histogram is quicker." + AGAIN,
            dumpArgs().integer("classes", "How many of the biggest classes to list (default 12).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int classes = (int) a.number("classes", 12, 1, 100);
                return onDump(a, w, (o, m) -> text(m, o.note, w.heaps().waste(o), classes));
            });

    static final Tool HEAP_WHY_ALIVE = new Def("heap_why_alive", "Why is it alive?",
            "Why an object in a heap dump is alive: the shortest chain of references from a GC root to it (the reference "
                    + "to cut to free it), and who holds it (the objects whose freeing would free it too). Give object "
                    + "(obj:123 from another heap tool) or class (the biggest object of that class)." + AGAIN,
            dumpArgs().string("object", "An object id from another heap tool: obj:123.", false)
                    .string("class", "A class name (java.util.HashMap, or LeakApp.Session): its biggest object.", false)
                    .integer("steps", "Most links of the chain shown (default 30; a longer one is cut in the middle).",
                            false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                if (a.has("object") == a.has("class")) {
                    throw new Tool.Failure("Give object (an id like obj:123) or class (a class name), one of them.");
                }
                int steps = (int) a.number("steps", 30, 4, 500);
                return onDump(a, w, (o, m) -> {
                    StringBuilder b = new StringBuilder();
                    int v;
                    if (a.has("object")) {
                        v = object(a.string("object"), m);
                    } else {
                        String cls = className(m, a.string("class"));
                        int[] top = m.objectsOf(cls, 6);
                        if (top.length == 0) {
                            throw new Tool.Failure("No object of " + cls + " to look at (only its class).");
                        }
                        v = top[0];
                        long count = m.classes().stream().filter(c -> c.name().equals(cls)).mapToLong(
                                HeapDump.ClassStat::count).sum();
                        b.append("The biggest of ").append(n(count)).append(' ').append(cls)
                                .append(count == 1 ? " object" : " objects").append(" (by what it holds)");
                        if (top.length > 1) {
                            b.append("; the next: ");
                            for (int i = 1; i < top.length; i++) {
                                b.append(i > 1 ? ", " : "").append(id(top[i])).append(" (")
                                        .append(HeapFindings.bytes(m.retained(top[i]))).append(')');
                            }
                        }
                        b.append(".\n");
                    }
                    b.append(whyText(m, v, steps));
                    return b.toString().stripTrailing();
                });
            });

    static final Tool HEAP_OBJECTS = new Def("heap_objects", "Biggest objects and what they hold",
            "The biggest objects of a heap dump, each with what it holds (what freeing it would free), or with object "
                    + "(obj:123), what that object holds, biggest first: drill down with the ids given. Paged with "
                    + "limit and skip." + AGAIN,
            dumpArgs().string("object", "An object id (obj:123): what it holds. Without: the biggest objects of the "
                            + "heap.", false)
                    .integer("limit", "How many objects (default 20, at most 200).", false)
                    .integer("skip", "Objects to skip, for the next page (default 0).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int limit = (int) a.number("limit", 20, 1, 200);
                int skip = (int) a.number("skip", 0, 0, 10_000_000);
                return onDump(a, w, (o, m) -> {
                    int v = a.has("object") ? object(a.string("object"), m) : m.root();
                    return objectsText(m, v, skip, limit);
                });
            });

    static final Tool HEAP_WASTE = new Def("heap_waste", "Wasted memory",
            "Memory a heap dump spends for nothing, as the Wasted memory tab shows it: copies of the same strings (the "
                    + "text, how many copies, where they are kept) and empty or mostly empty collections (by kind and "
                    + "where they are kept), each with a sample object id for heap_why_alive." + AGAIN,
            dumpArgs().integer("limit", "Most rows per table (default 15, at most 100).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int limit = (int) a.number("limit", 15, 1, 100);
                return onDump(a, w, (o, m) -> wasteText(m, w.heaps().waste(o), limit));
            });

    static final Tool HEAP_CLASSES = new Def("heap_classes", "Classes in a heap dump",
            "The classes of a heap dump, as the Classes tab lists them: objects, their size, and what they hold "
                    + "(retained); filtered by name and sorted." + AGAIN,
            dumpArgs().string("filter", "Only classes whose name has this text (any case).", false)
                    .choice("sort", "retained (default), size, count or name.", false, "retained", "size", "count",
                            "name")
                    .integer("limit", "Most classes (default 30, at most 500).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                String filter = a.string("filter", "").strip().toLowerCase(Locale.ROOT);
                String sort = a.string("sort", "retained");
                if (!List.of("retained", "size", "count", "name").contains(sort)) {
                    throw new Tool.Failure("sort must be retained, size, count or name, not " + sort);
                }
                int limit = (int) a.number("limit", 30, 1, 500);
                return onDump(a, w, (o, m) -> classesText(m, filter, sort, limit));
            });

    static final Tool HEAP_MAP = new Def("heap_map", "Map of the heap",
            "The map of a heap dump in words: what fills the heap (or what an object holds) as nested boxes, biggest "
                    + "first, through the insides of collections to what is kept in them, objects of one class together "
                    + "(\"20,000 × Session\"), three levels deep, with object ids to drill into." + AGAIN,
            dumpArgs().string("object", "An object id (obj:123): the map of what it holds. Without: the whole heap.",
                            false)
                    .integer("limit", "Most boxes per level (default 10, at most 60).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int limit = (int) a.number("limit", 10, 1, 60);
                return onDump(a, w, (o, m) -> {
                    int v = a.has("object") ? object(a.string("object"), m) : m.root();
                    return mapText(m, m.map(v), limit);
                });
            });

    static final Tool HEAP_THREADS = new Def("heap_threads", "Threads in a heap dump",
            "The threads in a heap dump with their stacks, as the heap dump view's Threads shows them: explained as "
                    + "analyze_threads explains a thread dump (deadlocks, threads waiting for a lock and who holds "
                    + "it, busy pools), then each thread's stack as jstack writes it. For the dump an "
                    + "OutOfMemoryError wrote: what the threads did when memory ran out." + AGAIN,
            dumpArgs().bool("stacks", "Also each thread's stack (default true); false: only the explanation.")
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                boolean stacks = a.bool("stacks", true);
                return onDump(a, w, (o, m) -> {
                    if (m.threadCount() == 0) {
                        return "No threads in " + m.fileName() + ": the dump holds no stacks (a dump written without "
                                + "them, or by a tool that leaves them out).";
                    }
                    String text = m.threadDumpText();
                    List<logsift.jvm.ThreadDump> dumps = logsift.jvm.DumpParser.parse(text);
                    StringBuilder b = new StringBuilder();
                    b.append(m.threadCount()).append(m.threadCount() == 1 ? " thread" : " threads").append(" in ")
                            .append(m.fileName()).append(".\n");
                    if (!dumps.isEmpty()) {
                        b.append(LogTools.threadsText(dumps)).append('\n');
                    }
                    if (stacks) {
                        b.append("\nThe threads:\n").append(text.strip());
                    }
                    return b.toString().stripTrailing();
                });
            });

    // ---------------------------------------------------------------- the dump an agent names

    /** The dump the arguments name, opened (or being opened) for this session; give it back with release. */
    static OpenHeaps.Open dump(Tool.Args a, Workspace w) throws Exception {
        if (a.has("server")) {
            return RemoteDumps.open(a, w);
        }
        for (String s : new String[] {"on_server", "index_folder"}) {
            if (a.has(s)) {
                throw new Tool.Failure(s + " is only for a dump on a server: give server too.");
            }
        }
        Path file = w.check(Workspace.path(a.string("path")), "read the heap dump");
        if (!Files.isRegularFile(file)) {
            throw new Tool.Failure("No such file: " + file + ". Give a .hprof file.");
        }
        String key = file + ":" + Files.size(file) + ":" + Files.getLastModifiedTime(file).toMillis();
        try {
            return w.heaps().use(key, "reading the heap dump " + file.getFileName(),
                    () -> w.heaps().register(openLocal(key, file, "")));
        } catch (java.io.IOException e) {
            throw new Tool.Failure("Could not read " + file.getFileName() + " as a heap dump: " + e.getMessage());
        }
    }

    /** Reads a dump here (its index in a temporary folder when it is big, removed when it closes). */
    static OpenHeaps.Open openLocal(String key, Path file, String note) throws Exception {
        long size = Files.size(file);
        Path work = null;
        if (HeapDump.needsDisk(size)) {
            Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
            String room = HeapDump.roomProblem(tmp, size);
            if (room != null) {
                throw new java.io.IOException(room);
            }
            work = Files.createTempDirectory(tmp, "logsift-heap-");
        }
        Path index = work;
        try {
            HeapDump d = HeapDump.open(file, work, null, () -> Thread.currentThread().isInterrupted());
            return new OpenHeaps.Open(key, d, note, () -> {
                d.close();
                if (index != null) {
                    deleteAll(index);
                }
            });
        } catch (Exception | Error e) {
            if (work != null) {
                deleteAll(work);
            }
            throw e;
        }
    }

    // ---------------------------------------------------------------- answers

    /** "obj:123": how agents name an object of a dump (its number there, the same each time it is read). */
    static String id(int node) {
        return "obj:" + node;
    }

    /** An object id an agent gave (obj:123, #123 or 123), checked against the dump. */
    static int object(String s, HeapModel m) throws Tool.Failure {
        String t = s.strip();
        String digits = t.startsWith("obj:") ? t.substring(4) : t.startsWith("#") ? t.substring(1) : t;
        int v;
        try {
            v = Integer.parseInt(digits.strip());
        } catch (NumberFormatException e) {
            throw new Tool.Failure("object must be an id like obj:1234 (from another heap tool), not " + s);
        }
        if (v < 0 || v >= m.objectCount()) {
            throw new Tool.Failure("No object " + t + " in " + m.fileName() + " (its ids go from obj:0 to obj:"
                    + (m.objectCount() - 1) + "). Use an id a heap tool gave for this dump.");
        }
        return v;
    }

    /** A class an agent named: its full name, or the end of it ("Session", "LeakApp.Session"). */
    static String className(HeapModel m, String q) throws Tool.Failure {
        String want = q.strip();
        List<HeapDump.ClassStat> all = m.classes();
        for (HeapDump.ClassStat c : all) {
            if (c.name().equals(want)) {
                return c.name();
            }
        }
        String norm = want.replace('$', '.');
        List<String> hits = new ArrayList<>();
        for (HeapDump.ClassStat c : all) {
            String name = c.name().replace('$', '.');
            if (name.equalsIgnoreCase(norm) || name.endsWith("." + norm)) {
                hits.add(c.name());
            }
        }
        if (hits.size() == 1) {
            return hits.get(0);
        }
        if (hits.isEmpty()) {
            throw new Tool.Failure("No class " + want + " has objects in " + m.fileName() + ". heap_classes with a "
                    + "filter lists the classes.");
        }
        throw new Tool.Failure("Several classes match " + want + ": " + String.join(", ", hits.subList(0,
                Math.min(10, hits.size()))) + (hits.size() > 10 ? " …" : "") + ". Give the full name.");
    }

    static String text(HeapModel d, String note, HeapWaste.Report wasteReport, int classLimit) throws Exception {
        StringBuilder b = new StringBuilder();
        b.append(d.fileName()).append(note).append(": ").append(HeapFindings.bytes(d.fileBytes())).append(" file");
        if (d.timestamp() > 0) {
            b.append(", taken ").append(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
                    .format(java.time.Instant.ofEpochMilli(d.timestamp()).atZone(java.time.ZoneId.systemDefault())));
        }
        b.append(", ").append(n(d.objectCount())).append(" objects, ")
                .append(HeapFindings.bytes(d.reachableBytes())).append(" in use (strongly reachable).\n");
        List<HeapFindings.Finding> findings = new ArrayList<>(d.findings());
        HeapFindings.Finding waste = HeapFindings.waste(wasteReport, d.reachableBytes());
        if (waste != null) {
            findings.add(waste);
        }
        b.append("\nWhat fills the heap:\n");
        if (findings.isEmpty()) {
            b.append("Nothing holds a large share of it: the memory is spread over many objects.\n");
        }
        int n = 0;
        for (HeapFindings.Finding f : findings) {
            b.append(++n).append(". ").append(f.title());
            if (f.node() >= 0 && f.kind() != HeapFindings.Kind.WASTE) {
                b.append(" (").append(id(f.node())).append(')');
            }
            b.append('\n');
            if (!f.detail().isEmpty()) {
                b.append("   ").append(f.detail()).append('\n');
            }
            if (f.kind() == HeapFindings.Kind.HOLDER && f.node() >= 0) {
                b.append("   Kept alive ").append(HeapFindings.where(d, f.node())).append(". To free it, that reference "
                        + "(usually the collection that keeps adding) has to let go.\n");
            }
        }
        List<HeapDump.ClassStat> all = new ArrayList<>(d.classes());
        all.sort(Comparator.comparingLong(HeapDump.ClassStat::shallow).reversed());
        b.append("\nThe classes with the most memory (the objects themselves):\n");
        for (int i = 0; i < Math.min(classLimit, all.size()); i++) {
            HeapDump.ClassStat c = all.get(i);
            b.append("- ").append(c.name()).append(": ").append(HeapFindings.bytes(c.shallow())).append(" in ")
                    .append(n(c.count())).append(" objects\n");
        }
        b.append("\nMore with the same path: heap_why_alive (object=obj:…), heap_objects, heap_waste, heap_classes, "
                + "heap_map.");
        return b.toString().stripTrailing();
    }

    /** One object in a line: "HashMap (20,000 entries) obj:12 · holds 2.4 MB (91%)". */
    private static String line(HeapModel m, int v) {
        if (v == m.root()) {
            return "GC roots";
        }
        long r = m.retained(v);
        return m.describe(v) + " " + id(v) + " · holds " + HeapFindings.bytes(r) + share(r, m.reachableBytes());
    }

    /** " (12%)", " (0.4%)", or "" when it's less. */
    private static String share(long part, long whole) {
        double p = whole <= 0 ? 0 : 100.0 * part / whole;
        return p >= 1 ? " (" + Math.round(p) + "%)" : p >= 0.1 ? String.format(Locale.ROOT, " (%.1f%%)", p) : "";
    }

    static String whyText(HeapModel m, int v, int steps) throws java.io.IOException {
        StringBuilder b = new StringBuilder();
        b.append(m.describe(v)).append(' ').append(id(v)).append(": holds ").append(HeapFindings.bytes(m.retained(v)))
                .append(share(m.retained(v), m.reachableBytes())).append(", itself ")
                .append(HeapFindings.bytes(m.shallow(v))).append(".\n");
        List<HeapDump.Step> path = m.pathFromRoot(v);
        if (path.isEmpty()) {
            b.append("Nothing keeps it alive through strong references: only weak or soft references reach it, or it "
                    + "is garbage. It would be freed.\n");
            return b.toString();
        }
        b.append("\nKept alive by this chain of references, from a GC root (").append(n(path.size()))
                .append(path.size() == 1 ? " object" : " objects").append("):\n");
        int head = path.size() <= steps ? path.size() : steps / 2;
        int tail = path.size() <= steps ? 0 : steps - head;
        for (int i = 0; i < path.size(); i++) {
            if (i == head && tail > 0) {
                b.append("  … ").append(n(path.size() - head - tail)).append(" links more (steps=")
                        .append(path.size()).append(" for all) …\n");
                i = path.size() - tail;
            }
            HeapDump.Step s = path.get(i);
            if (i == 0) {
                b.append("GC root: ").append(s.via()).append('\n');
            } else {
                b.append("  ↓ ").append(s.via()).append('\n');
            }
            b.append("  ").append(line(m, s.node())).append('\n');
        }
        b.append("To free it, a reference marked ↓ in this chain has to go: usually the collection that keeps adding "
                + "to it.\n");
        List<Integer> holders = new ArrayList<>();
        for (int x = m.holder(v); x >= 0 && x != m.root() && holders.size() < steps; x = m.holder(x)) {
            holders.add(x);
        }
        b.append("\nWho holds it (freeing one of these would free it too), nearest first:\n");
        if (holders.isEmpty()) {
            b.append("- nothing but the GC roots: no other object holds it all\n");
        }
        for (int x : holders) {
            b.append("- ").append(line(m, x)).append('\n');
        }
        return b.toString();
    }

    static String objectsText(HeapModel m, int v, int skip, int limit) {
        StringBuilder b = new StringBuilder();
        int count = m.heldCount(v);
        if (v == m.root()) {
            b.append("The biggest objects of ").append(m.fileName()).append(" (").append(HeapFindings.bytes(
                    m.reachableBytes())).append(" in use), each with what it holds: freeing it would free all of that.\n");
        } else {
            b.append(line(m, v)).append(", itself ").append(HeapFindings.bytes(m.shallow(v))).append(".\n");
            int h = m.holder(v);
            if (h >= 0) {
                b.append("Held by ").append(h == m.root() ? "the GC roots (no other object)" : line(m, h)).append(".\n");
            }
            b.append("What it holds, biggest first (").append(n(count)).append(count == 1 ? " object" : " objects")
                    .append(" directly):\n");
        }
        if (count == 0) {
            b.append("Nothing: the object itself is all there is.\n");
            return b.toString().stripTrailing();
        }
        if (skip >= count) {
            b.append("Nothing after skip=").append(skip).append(": there are ").append(n(count)).append(".\n");
            return b.toString().stripTrailing();
        }
        int[] kids = m.held(v, (int) Math.min((long) skip + limit, count));
        b.append("| object | id | holds | share | itself | holds directly |\n|---|---|---|---|---|---|\n");
        for (int i = skip; i < kids.length; i++) {
            int k = kids[i];
            long r = m.retained(k);
            b.append("| ").append(cell(m.describe(k), 120)).append(" | ").append(id(k)).append(" | ")
                    .append(HeapFindings.bytes(r)).append(" | ")
                    .append(share(r, m.reachableBytes()).replaceAll("[ ()]", "")).append(" | ")
                    .append(HeapFindings.bytes(m.shallow(k))).append(" | ").append(n(m.heldCount(k))).append(" |\n");
        }
        int more = count - kids.length;
        if (more > 0) {
            b.append("… and ").append(n(more)).append(" smaller (skip=").append(kids.length).append(" for the next).\n");
        }
        return b.toString().stripTrailing();
    }

    static String wasteText(HeapModel m, HeapWaste.Report r, int limit) {
        if (r.total() == 0) {
            return "No memory is spent on copies of strings or on empty collections in " + m.fileName() + ".";
        }
        StringBuilder b = new StringBuilder();
        long heap = Math.max(1, m.reachableBytes());
        String pct = share(r.total(), heap);
        b.append(HeapFindings.bytes(r.total())).append(pct.isEmpty() ? "" : pct.replace(")", " of the heap in use)"))
                .append(" is spent for nothing in ").append(m.fileName()).append(":\n");
        b.append("- ").append(HeapFindings.bytes(r.stringBytes())).append(" on copies of the same strings (")
                .append(n(r.duplicatedTexts())).append(" texts kept more than once). Keep one copy (a constant, an "
                        + "enum, or String.intern()); with the G1 collector, -XX:+UseStringDeduplication does it.\n");
        b.append("- ").append(HeapFindings.bytes(r.collectionBytes())).append(" on empty or mostly empty collections. "
                + "Create them when first needed, or give them a smaller starting size.\n");
        if (!r.strings().isEmpty()) {
            b.append("\nCopies of the same strings, most wasted first:\n| text | copies | wasted | kept in | sample |\n"
                    + "|---|---|---|---|---|\n");
            int i = 0;
            for (HeapWaste.Duplicate x : r.strings()) {
                if (i++ == limit) {
                    b.append("… ").append(r.strings().size() - limit).append(" more (limit=").append(r.strings().size())
                            .append(").\n");
                    break;
                }
                b.append("| \"").append(cell(x.text(), 80)).append("\" | ").append(n(x.copies())).append(" | ")
                        .append(HeapFindings.bytes(x.wasted())).append(" | ").append(cell(x.where(), 160)).append(" | ")
                        .append(id(x.sample())).append(" |\n");
            }
        }
        if (!r.collections().isEmpty()) {
            b.append("\nEmpty and mostly empty collections, most wasted first:\n| collections | how many | wasted | "
                    + "kept in | sample |\n|---|---|---|---|---|\n");
            int i = 0;
            for (HeapWaste.Collections x : r.collections()) {
                if (i++ == limit) {
                    b.append("… ").append(r.collections().size() - limit).append(" more (limit=")
                            .append(r.collections().size()).append(").\n");
                    break;
                }
                b.append("| ").append(cell(x.what(), 120)).append(" | ").append(n(x.count())).append(" | ")
                        .append(HeapFindings.bytes(x.wasted())).append(" | ").append(cell(x.where(), 160)).append(" | ")
                        .append(id(x.sample())).append(" |\n");
            }
        }
        b.append("\nheap_why_alive object=<sample> shows what keeps one alive.");
        return b.toString();
    }

    static String classesText(HeapModel m, String filter, String sort, int limit) {
        List<HeapDump.ClassStat> all = m.classes();
        List<HeapDump.ClassStat> rows = new ArrayList<>();
        for (HeapDump.ClassStat c : all) {
            if (filter.isEmpty() || c.name().toLowerCase(Locale.ROOT).contains(filter)) {
                rows.add(c);
            }
        }
        Comparator<HeapDump.ClassStat> by = switch (sort) {
            case "size" -> Comparator.comparingLong(HeapDump.ClassStat::shallow).reversed();
            case "count" -> Comparator.comparingLong(HeapDump.ClassStat::count).reversed();
            case "name" -> Comparator.comparing(HeapDump.ClassStat::name);
            default -> Comparator.comparingLong(HeapDump.ClassStat::retained).reversed();
        };
        rows.sort(by);
        StringBuilder b = new StringBuilder();
        b.append(n(all.size())).append(" classes with objects in ").append(m.fileName());
        if (!filter.isEmpty()) {
            b.append(", ").append(n(rows.size())).append(" with \"").append(filter).append("\" in the name");
        }
        b.append(", by ").append(sort).append(". Size: the objects themselves; retained: what they hold (freed with "
                + "them).\n");
        if (rows.isEmpty()) {
            return b.append("None.").toString();
        }
        b.append("| class | objects | size | retained |\n|---|---|---|---|\n");
        for (int i = 0; i < Math.min(limit, rows.size()); i++) {
            HeapDump.ClassStat c = rows.get(i);
            b.append("| ").append(c.name()).append(" | ").append(n(c.count())).append(" | ")
                    .append(HeapFindings.bytes(c.shallow())).append(" | ").append(HeapFindings.bytes(c.retained()))
                    .append(" |\n");
        }
        if (rows.size() > limit) {
            b.append("… ").append(n(rows.size() - limit)).append(" more (a filter, or a bigger limit).\n");
        }
        b.append("heap_why_alive class=<name> shows why its biggest object is alive.");
        return b.toString();
    }

    static String mapText(HeapModel m, HeapMap.Box top, int limit) {
        StringBuilder b = new StringBuilder();
        long whole = Math.max(1, top.bytes());
        if (top.node() == m.root()) {
            b.append("Map of ").append(m.fileName()).append(": ").append(HeapFindings.bytes(top.bytes()))
                    .append(" in use");
        } else {
            b.append("Map of what ").append(HeapMap.shortName(top.label())).append(' ').append(id(top.node())).append(" holds: ")
                    .append(HeapFindings.bytes(top.bytes()));
        }
        b.append(". Each box: what it holds, its share of this map, and an object id (for a group of one class, the "
                + "id of one of them).\n");
        if (top.inside().isEmpty()) {
            return b.append("It holds nothing worth a box.").toString();
        }
        boxes(b, top.inside(), whole, "", limit);
        return b.toString().stripTrailing();
    }

    private static void boxes(StringBuilder b, List<HeapMap.Box> in, long whole, String indent, int limit) {
        int shown = 0;
        long rest = 0;
        int restCount = 0;
        for (HeapMap.Box x : in) {
            if (shown == limit) {
                rest += x.bytes();
                restCount++;
                continue;
            }
            shown++;
            b.append(indent).append("- ").append(HeapFindings.bytes(x.bytes())).append(share(x.bytes(), whole))
                    .append(' ').append(x.label());
            if (x.node() >= 0) {
                b.append(x.count() > 1 ? " (e.g. " : " (").append(id(x.node())).append(')');
            }
            b.append('\n');
            if (!x.inside().isEmpty()) {
                boxes(b, x.inside(), whole, indent + "  ", limit);
            }
        }
        if (restCount > 0) {
            b.append(indent).append("- … ").append(restCount).append(restCount == 1 ? " more box, " : " more boxes, ")
                    .append(HeapFindings.bytes(rest)).append('\n');
        }
    }

    /** A table cell: one line, no column bars, cut short. */
    private static String cell(String s, int max) {
        String t = s == null ? "" : s.replace('\n', ' ').replace('\r', ' ').replace("|", "\\|");
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private static String n(long v) {
        return String.format(Locale.ROOT, "%,d", v);
    }

    static void deleteAll(Path dir) {
        try (var s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (java.io.IOException e) {
            // a temporary folder: the system cleans it up too
        }
    }
}
