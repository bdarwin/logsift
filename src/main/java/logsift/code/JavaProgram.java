package logsift.code;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/**
 * A deployed Java program for the code tools: what it is ({@link #info}), the code at a stack
 * frame, decompiled, with the line marked ({@link #code}), the same method on a branch of the
 * repository ({@link #branch}), and the code that wrote a log line ({@link #origin}). Its own
 * classes are indexed (and cached); its libraries are read only when a frame is in one.
 */
public final class JavaProgram implements CodeSource {
    private final Deployed deployed;
    private final CodeIndex index;
    private final Path cacheDir;
    private final Map<String, Decompiler.Text> decompiled = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Decompiler.Text> e) {
            return size() > 16;
        }
    };

    private JavaProgram(Deployed deployed, CodeIndex index, Path cacheDir) {
        this.deployed = deployed;
        this.index = index;
        this.cacheDir = cacheDir;
    }

    /**
     * Reads a program's own classes (from the cache in {@code cacheDir} when the same jar was
     * read before; null: no cache). It owns {@code d} from now and closes it.
     */
    public static JavaProgram open(Deployed d, Path cacheDir, BooleanSupplier stop) throws IOException,
            InterruptedException {
        try {
            return new JavaProgram(d, CodeIndex.load(d, cacheDir, stop), cacheDir);
        } catch (IOException | InterruptedException | RuntimeException e) {
            d.close();
            throw e;
        }
    }

    public Deployed deployed() {
        return deployed;
    }

    public CodeIndex index() {
        return index;
    }

    @Override
    public String label() {
        return deployed.label() + " (" + deployed.layout().words() + ")";
    }

    @Override
    public String language() {
        return "Java";
    }

    @Override
    public boolean understands(String frameText) {
        return Frame.parse(frameText) != null;
    }

    @Override
    public String codeFor(String frameText, int maxLines) throws IOException {
        Frame f = Frame.parse(frameText);
        Located l = f == null ? null : locate(f);
        return l == null ? null : code(l, f.line(), maxLines);
    }

    /** Looks through the libraries (names and versions) and stores what was found with the index. */
    public void scanLibraries() throws IOException {
        if (!deployed.librariesScanned()) {
            deployed.libraryIndex();
            CodeIndex.saveLibraries(index, deployed, cacheDir);
        }
    }

    // ---------------------------------------------------------------- what it is

    /**
     * What the program is: how it's packed, its build information, its own classes by package,
     * and its libraries with versions ({@code all}: every one, else the first few; {@code filter}:
     * only those whose name has it).
     */
    public String info(boolean all, String filter) throws IOException {
        StringBuilder b = new StringBuilder();
        b.append(deployed.label()).append(": ").append(article(deployed.layout().words())).append(' ')
                .append(deployed.layout().words());
        if (Files.isRegularFile(deployed.path())) {
            b.append(", ").append(size(Files.size(deployed.path())));
        }
        b.append(".\n");
        Map<String, String> bi = deployed.buildInfo();
        long built = deployed.buildTime();
        if (built > 0) {
            b.append("Built: ").append(java.time.Instant.ofEpochMilli(built)).append(" (").append(deployed.buildTimeFrom())
                    .append(")\n");
        }
        String version = first(bi, "build.version", "Implementation-Version");
        if (version != null) {
            b.append("Version: ").append(version).append('\n');
        }
        String commit = first(bi, "git.commit.id", "git.commit.id.abbrev", "SCM-Revision", "Git-Commit");
        b.append(commit != null ? "Commit (as the jar says): " + commit + "\n"
                : "No commit is recorded in it: code_for with repo and branch compares its methods with a branch.\n");
        // own classes
        Map<String, Integer> packages = new TreeMap<>();
        int withLines = 0;
        int major = 0;
        for (CodeIndex.Cls c : index.all()) {
            String n = c.name();
            String pkg = n.contains("/") ? n.substring(0, n.lastIndexOf('/')).replace('/', '.') : "(no package)";
            packages.merge(pkg, 1, Integer::sum);
            if (c.file().methods().stream().anyMatch(m -> m.lines().length > 0)) {
                withLines++;
            }
            major = Math.max(major, c.file().major());
        }
        b.append("\nIts own classes: ").append(index.size());
        if (!index.all().isEmpty()) {
            CodeIndex.Cls any = index.all().iterator().next();
            String where = any.where();
            String tail = "/" + any.name() + ".class";
            b.append(" (in ").append(where.endsWith(tail) ? where.substring(0, where.length() - tail.length()) : where)
                    .append(')');
            b.append(", compiled for ").append(ClassFile.javaVersion(major)).append(", ")
                    .append(withLines == index.size() ? "all with line numbers"
                            : withLines == 0 ? "without line numbers (frames can't be matched to lines)"
                            : withLines + " with line numbers");
        }
        b.append(".\n");
        List<Map.Entry<String, Integer>> pk = new ArrayList<>(packages.entrySet());
        pk.sort((x, y) -> y.getValue() - x.getValue());
        if (!pk.isEmpty()) {
            b.append("Packages: ");
            for (int i = 0; i < Math.min(12, pk.size()); i++) {
                b.append(i == 0 ? "" : ", ").append(pk.get(i).getKey()).append(" (").append(pk.get(i).getValue()).append(')');
            }
            if (pk.size() > 12) {
                b.append(" and ").append(pk.size() - 12).append(" more");
            }
            b.append(".\n");
        }
        // libraries
        List<Deployed.Library> libs = deployed.libraries();
        String f = filter == null ? "" : filter.strip().toLowerCase(Locale.ROOT);
        List<Deployed.Library> shown = libs.stream().filter(l -> f.isEmpty()
                || l.name().toLowerCase(Locale.ROOT).contains(f) || l.file().toLowerCase(Locale.ROOT).contains(f)).toList();
        b.append("\nLibraries: ").append(libs.size());
        if (!f.isEmpty()) {
            b.append(", ").append(shown.size()).append(" with \"").append(filter.strip()).append("\" in the name");
        }
        b.append(libs.isEmpty() ? ".\n" : ":\n");
        int limit = all || !f.isEmpty() ? shown.size() : Math.min(25, shown.size());
        if (limit > 0) {
            b.append("| library | version | jar |\n|---|---|---|\n");
            for (int i = 0; i < limit; i++) {
                Deployed.Library l = shown.get(i);
                b.append("| ").append(l.name()).append(" | ").append(l.version().isEmpty() ? "?" : l.version())
                        .append(" | ").append(l.location()).append(" |\n");
            }
            if (limit < shown.size()) {
                b.append("… ").append(shown.size() - limit).append(" more (libraries=true for all, or a filter).\n");
            }
        }
        if (!bi.isEmpty()) {
            b.append("\nBuild information in the jar:\n");
            for (Map.Entry<String, String> e : bi.entrySet()) {
                b.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
            }
        }
        return b.toString().stripTrailing();
    }

    private static String article(String w) {
        return "aeiou".indexOf(Character.toLowerCase(w.charAt(0))) >= 0 ? "an" : "a";
    }

    private static String first(Map<String, String> m, String... keys) {
        for (String k : keys) {
            String v = m.get(k);
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    static String size(long bytes) {
        if (bytes >= 1 << 20) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (double) (1 << 20));
        }
        return String.format(Locale.ROOT, "%,d KB", Math.max(1, bytes / 1024));
    }

    // ---------------------------------------------------------------- finding a method

    /**
     * A method of the program.
     *
     * @param where   the class file ({@code orders.jar!BOOT-INF/classes/com/x/Orders.class})
     * @param library the library it is in, or null for the program's own
     * @param note    what doesn't fit (the line isn't one of the method's), or ""
     */
    public record Located(String internal, ClassFile cls, ClassFile.Method method, String where,
                          Deployed.Library library, String note) {}

    /** A class name as given ({@code com.x.Orders}, {@code com/x/Orders}, {@code Orders.Line}, {@code Orders}). */
    public String resolveClass(String given) throws IOException, NotFound {
        String g = given.strip().replaceAll("\\.class$", "").replaceAll("\\.java$", "");
        String internal = g.replace('.', '/');
        if (index.get(internal) != null) {
            return internal;
        }
        // Orders.Line: an inner class written with a dot
        String s = internal;
        while (s.contains("/")) {
            int i = s.lastIndexOf('/');
            s = s.substring(0, i) + "$" + s.substring(i + 1);
            if (index.get(s) != null) {
                return s;
            }
        }
        if (deployed.find(internal, true) != null) {
            return internal;
        }
        List<String> hits = new ArrayList<>();
        String simple = g.replace('/', '.');
        for (CodeIndex.Cls c : index.all()) {
            String dotted = ClassFile.dotted(c.name());
            if (dotted.endsWith("." + simple) || dotted.replace('$', '.').endsWith("." + simple) || dotted.equals(simple)) {
                hits.add(c.name());
            }
        }
        if (hits.size() == 1) {
            return hits.get(0);
        }
        if (hits.isEmpty()) {
            throw new NotFound("No class " + given + " in " + deployed.label() + " (its own classes or its libraries).");
        }
        throw new NotFound("Several classes are called " + given + ": " + String.join(", ", hits.stream()
                .limit(10).map(ClassFile::dotted).toList()) + ". Give the full name.");
    }

    /** Something the agent asked for that isn't there; its message says what is. */
    public static final class NotFound extends Exception {
        public NotFound(String message) {
            super(message);
        }
    }

    /** The method at a frame (its class in the program or a library); null when the class isn't there. */
    public Located locate(Frame f) throws IOException {
        try {
            return locate(f.internalName(), f.method(), f.line());
        } catch (NotFound e) {
            return null;
        }
    }

    /**
     * A method: of {@code internal}, named {@code method} (null: the one on {@code line}), with
     * code on {@code line} (0: any).
     */
    public Located locate(String internal, String method, int line) throws IOException, NotFound {
        CodeIndex.Cls own = index.get(internal);
        ClassFile cf;
        String where;
        Deployed.Library lib = null;
        if (own != null) {
            cf = own.file();
            where = own.where();
        } else {
            Deployed.Found found = deployed.find(internal, true);
            if (found == null) {
                throw new NotFound("No class " + ClassFile.dotted(internal) + " in " + deployed.label()
                        + (internal.startsWith("java/") || internal.startsWith("jdk/") || internal.startsWith("sun/")
                        ? ": it is the JDK's, not the program's." : " (its own classes or its libraries)."));
            }
            cf = ClassFile.read(found.bytes());
            where = found.where();
            lib = found.lib();
        }
        String simpleName = ClassFile.dotted(internal);
        ClassFile.Method m = CodeIndex.methodAt(cf, method, line);
        String note = "";
        if (m == null && method != null) {
            List<ClassFile.Method> named = CodeIndex.methods(cf, method);
            if (named.isEmpty()) {
                throw new NotFound("No method " + method + " in " + simpleName + ". Its methods: " + String.join(", ",
                        cf.methods().stream().filter(x -> !x.isSynthetic()).map(x -> x.name() + ClassFile.params(
                                x.descriptor())).distinct().limit(30).toList()) + ".");
            }
            m = named.get(0);
            if (line > 0) {
                note = "Line " + line + " isn't a line of " + method + " in this jar (its lines: " + lineRange(named)
                        + "): the stack trace or log may come from another build of " + ClassFile.outerSimple(internal)
                        + " than " + deployed.label() + ".";
            }
        }
        if (m == null) {
            throw new NotFound("No method of " + simpleName + " has code on line " + line + " in " + deployed.label()
                    + " (its methods span lines " + lineRange(cf.methods()) + "): another build?");
        }
        return new Located(internal, cf, m, where, lib, note);
    }

    private static String lineRange(List<ClassFile.Method> ms) {
        int lo = Integer.MAX_VALUE;
        int hi = 0;
        for (ClassFile.Method m : ms) {
            if (m.lines().length > 0) {
                lo = Math.min(lo, m.firstLine());
                hi = Math.max(hi, m.lastLine());
            }
        }
        return hi == 0 ? "none recorded" : lo + "–" + hi;
    }

    /**
     * The frame to show from a stack trace: the first of the program's own classes, else the first
     * in one of its libraries, else null.
     */
    public Frame pick(List<Frame> frames) throws IOException {
        for (Frame f : frames) {
            if (index.get(f.internalName()) != null) {
                return f;
            }
        }
        for (Frame f : frames) {
            if (!f.isJdk() && deployed.find(f.internalName(), true) != null) {
                return f;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- the code

    /** The decompiled class (kept for the next questions). */
    public synchronized Decompiler.Text decompiled(String internal, boolean library) throws IOException {
        String outer = internal.contains("$") ? internal.substring(0, internal.indexOf('$')) : internal;
        Decompiler.Text t = decompiled.get(outer);
        if (t == null) {
            Map<String, byte[]> classes = deployed.withNested(outer, true);
            if (classes.isEmpty()) {
                classes = deployed.withNested(internal, true);
            }
            if (classes.isEmpty()) {
                throw new IOException("the class file of " + ClassFile.dotted(internal) + " can't be read");
            }
            t = Decompiler.decompile(outer, classes);
            decompiled.put(outer, t);
        }
        return t;
    }

    /** Names a method for people: {@code com.x.Orders.total(List, String)}. */
    public static String name(String internal, ClassFile.Method m) {
        return ClassFile.dotted(internal) + "." + m.name() + ClassFile.params(m.descriptor());
    }

    /**
     * The deployed method, decompiled, with {@code mark} (a source line; 0: none) marked: a header
     * saying where it is and that it is decompiled, then its lines with the source line each came from.
     */
    public String code(Located l, int mark, int maxLines) throws IOException {
        StringBuilder b = new StringBuilder();
        b.append(name(l.internal(), l.method()));
        if (mark > 0) {
            b.append(", line ").append(mark);
        }
        b.append(", in ").append(l.where());
        if (l.library() != null) {
            b.append(" (library ").append(l.library().name()).append(l.library().version().isEmpty() ? ""
                    : " " + l.library().version()).append(')');
        }
        b.append(". Source file ").append(l.cls().sourceFile() == null ? "not recorded" : l.cls().sourceFile());
        if (l.method().lines().length > 0) {
            b.append(l.method().firstLine() == l.method().lastLine() ? ", method on line " + l.method().firstLine()
                    : ", method on lines " + l.method().firstLine() + "–" + l.method().lastLine());
        }
        b.append(".\n");
        if (!l.note().isEmpty()) {
            b.append(l.note()).append('\n');
        }
        Decompiler.Text t;
        try {
            t = decompiled(l.internal(), l.library() != null);
        } catch (IOException e) {
            return b.append("It can't be decompiled: ").append(e.getMessage()).toString();
        }
        Decompiler.Span span = Decompiler.find(t, l.internal(), l.method());
        if (span == null) {
            return b.append("The decompiled class doesn't show this method on its own (it may be generated by the "
                    + "compiler).").toString();
        }
        b.append("Deployed code, decompiled by Vineflower (not the source: local names, layout and some constructs "
                + "differ). Left: the source line each line came from");
        if (mark > 0 && t.toText().containsKey(mark)) {
            b.append("; >> marks line ").append(mark);
        } else if (mark > 0) {
            b.append("; line ").append(mark).append(" has no code of its own in the decompiled text");
        }
        b.append(".\n```java\n").append(Decompiler.excerpt(t, span, mark, maxLines)).append("```");
        return b.toString();
    }

    // ---------------------------------------------------------------- the commit it was built from

    /**
     * Which commit on {@code rev} the jar was built from, tried on the commits made up to its build
     * time: the deployed methods compared with the source at each. Says "no match" when none fits.
     */
    public String builtFrom(GitRepo repo, String rev, BooleanSupplier stop) throws IOException, InterruptedException {
        long built = deployed.buildTime();
        BuiltCommit.Result r = BuiltCommit.find(index, repo, rev, built, stop);
        StringBuilder b = new StringBuilder("Built from, on ").append(rev).append(" of ").append(repo.dir()).append(": ");
        if (r.tried() == 0) {
            return b.append("no commits ").append(built > 0 ? "up to its build time (" + java.time.Instant.ofEpochMilli(
                    built) + ")" : "").append(" to compare with.").toString();
        }
        if (r.methods() == 0) {
            return b.append("can't tell: none of its classes has a source file on ").append(rev).append('.').toString();
        }
        String span = r.tried() + (r.tried() == 1 ? " commit" : " commits") + (built > 0 ? " made in the 30 days up to its "
                + "build (" + java.time.Instant.ofEpochMilli(built) + ")" : " (its build time is unknown: the latest)");
        if (r.exact()) {
            GitRepo.Commit c = r.best().get(0);
            b.append(r.best().size() == 1 ? "commit " + describe(c) : "one of " + r.best().size() + " commits with the "
                    + "same code for its classes, from " + describe(r.best().get(r.best().size() - 1)) + " to "
                    + describe(c));
            b.append(". All ").append(r.methods()).append(" methods compared fit (").append(r.files())
                    .append(r.files() == 1 ? " source file" : " source files").append(" that tell the ").append(span)
                    .append(" apart).");
        } else if (r.matched() * 10 >= r.methods() * 9) {
            b.append("no exact match. Closest: ").append(describe(r.best().get(0))).append(", where ").append(r.matched())
                    .append(" of ").append(r.methods()).append(" methods fit (of ").append(span)
                    .append("): built from changes not committed, or from another branch?");
        } else {
            b.append("no match among the ").append(span).append(": at best ").append(r.matched()).append(" of ")
                    .append(r.methods()).append(" methods fit. Built from another branch or older code?");
        }
        return b.toString();
    }

    private static String describe(GitRepo.Commit c) {
        return c.id().substring(0, Math.min(10, c.id().length())) + " (" + java.time.Instant.ofEpochSecond(c.time())
                + ", \"" + (c.subject().length() > 60 ? c.subject().substring(0, 60) + "…" : c.subject()) + "\")";
    }

    // ---------------------------------------------------------------- the branch

    /**
     * The same method on a branch (or tag, or commit) of the repository: whether it looks
     * unchanged, moved, changed or gone, and its source there with the deployed line marked.
     */
    public String branch(Located l, GitRepo repo, String rev, int mark, int maxLines) throws IOException {
        String commit = repo.resolve(rev);
        StringBuilder b = new StringBuilder("On ").append(rev).append(" (").append(commit, 0, 10).append(") of ")
                .append(repo.dir()).append(": ");
        String path = repo.sourceOf(commit, l.internal(), l.cls().sourceFile());
        if (path == null) {
            return b.append(BranchCheck.State.NO_FILE.words()).append(": no ").append(l.internal().contains("/")
                    ? l.internal().substring(0, l.internal().lastIndexOf('/') + 1) : "")
                    .append(l.cls().sourceFile() == null ? ClassFile.outerSimple(l.internal()) + ".java"
                            : l.cls().sourceFile()).append(" there (the class was moved, renamed or removed).").toString();
        }
        JavaSource src = JavaSource.parse(repo.show(commit, path));
        JavaSource.Method sm = src.find(l.internal(), l.method().name(), l.method().descriptor());
        if (sm == null) {
            b.append(BranchCheck.State.GONE.words()).append(": ").append(path).append(" has no ")
                    .append(l.method().name().equals("<init>") ? "such constructor" : l.method().name()
                            + ClassFile.params(l.method().descriptor()));
            List<String> same = src.methods().stream().filter(m -> m.name().equals(l.method().name()))
                    .map(m -> m.name() + "(" + String.join(", ", m.params()) + ") at line " + m.from()).toList();
            if (!same.isEmpty()) {
                b.append("; it has ").append(String.join(", ", same));
            }
            return b.append('.').toString();
        }
        List<ClassFile.Method> deployedParts = new ArrayList<>();
        deployedParts.add(l.method());
        for (ClassFile.Method m : l.cls().methods()) {
            if (l.method().name().equals(m.lambdaOf())) {
                deployedParts.add(m);
            }
        }
        BranchCheck.Result r = BranchCheck.compare(deployedParts, sm);
        b.append(r.state().words());
        if (!r.reasons().isEmpty()) {
            b.append(": ").append(String.join("; ", r.reasons()));
        }
        b.append(".\n");
        int at = mark <= 0 ? 0 : switch (r.state()) {
            case SAME -> mark;
            case MOVED -> mark + r.shift();
            default -> 0;
        };
        b.append("Source on ").append(rev).append(": ").append(path).append(", lines ").append(sm.from()).append('–')
                .append(sm.to());
        if (at > 0) {
            b.append("; >> marks line ").append(at).append(", where the deployed line ").append(mark).append(" is");
        } else if (mark > 0 && r.state() == BranchCheck.State.CHANGED) {
            b.append("; the deployed line ").append(mark).append(" may be other code here");
        }
        b.append(".\n```java\n").append(sourceExcerpt(src, sm, at, maxLines)).append("```");
        return b.toString();
    }

    /** A method's source lines with numbers, {@code mark} marked, cut around it when long. */
    static String sourceExcerpt(JavaSource src, JavaSource.Method m, int mark, int maxLines) {
        int from = m.from();
        while (from > 1 && src.lines().get(from - 2).strip().startsWith("@")) {
            from--;
        }
        int to = Math.min(m.to(), src.lines().size());
        int winFrom = from;
        int winTo = to;
        if (to - from + 1 > maxLines) {
            int center = mark > 0 ? mark : from;
            winFrom = Math.max(from, center - maxLines / 2);
            winTo = Math.min(to, winFrom + maxLines - 1);
            winFrom = Math.max(from, winTo - maxLines + 1);
        }
        int width = String.valueOf(to).length();
        int base = Integer.MAX_VALUE;
        for (int i = from; i <= to; i++) {
            String s = src.lines().get(i - 1);
            if (!s.isBlank()) {
                int k = 0;
                while (k < s.length() && (s.charAt(k) == ' ' || s.charAt(k) == '\t')) {
                    k++;
                }
                base = Math.min(base, k);
            }
        }
        base = base == Integer.MAX_VALUE ? 0 : base;
        StringBuilder b = new StringBuilder();
        if (winFrom > from) {
            sourceLine(b, src, m.from(), mark, width, base);
            b.append("   ").append(" ".repeat(width)).append(" | …\n");
        }
        for (int i = winFrom; i <= winTo; i++) {
            sourceLine(b, src, i, mark, width, base);
        }
        if (winTo < to) {
            b.append("   ").append(" ".repeat(width)).append(" | …\n");
            sourceLine(b, src, to, mark, width, base);
        }
        return b.toString();
    }

    private static void sourceLine(StringBuilder b, JavaSource src, int i, int mark, int width, int base) {
        String s = src.lines().get(i - 1);
        b.append(i == mark ? ">> " : "   ").append(String.format("%" + width + "d", i)).append(" | ")
                .append(s.length() >= base && s.substring(0, Math.min(base, s.length())).isBlank() ? s.substring(base)
                        : s.strip()).append('\n');
    }

    // ---------------------------------------------------------------- log lines

    /**
     * Where a log line was written: the best candidates, the first one's code with its line marked
     * ({@code code}).
     */
    public String origin(String message, int limit, boolean code, int maxLines) throws IOException {
        List<LogCallFinder.Candidate> found = LogCallFinder.find(index.all(), message, limit);
        StringBuilder b = new StringBuilder();
        if (found.isEmpty()) {
            return b.append("No method of ").append(deployed.label()).append("'s own ").append(index.size())
                    .append(" classes has strings that make up this message. It may be written by a library, built "
                            + "from values only, or come from another program.").toString();
        }
        b.append("Where this was written, best first (from the strings of ").append(deployed.label()).append("'s own ")
                .append(index.size()).append(" classes; ").append(message.strip().length())
                .append(" characters in the message):\n");
        int i = 0;
        for (LogCallFinder.Candidate c : found) {
            b.append(++i).append(". ").append(name(c.cls().name(), c.method())).append(" line ").append(c.line())
                    .append(": \"").append(oneLine(c.pattern())).append("\"");
            if (!c.call().isEmpty()) {
                b.append(", logged with ").append(c.call());
            } else if (!c.thrown().isEmpty()) {
                b.append(", the message of a ").append(c.thrown()).append(" it makes");
            }
            b.append(" (covers ").append(c.covered()).append(" characters)\n");
        }
        if (code) {
            LogCallFinder.Candidate top = found.get(0);
            Located l = new Located(top.cls().name(), top.cls().file(), top.method(), top.cls().where(), null, "");
            b.append("\nThe first:\n").append(code(l, top.line(), maxLines)).append('\n');
        }
        b.append("\ncode_for class=<class> method=<method> line=<line> shows another; with repo and branch it "
                + "compares it with the source there.");
        return b.toString();
    }

    private static String oneLine(String s) {
        String t = s.replace("\n", "\\n");
        return t.length() <= 160 ? t : t.substring(0, 160) + "…";
    }

    @Override
    public void close() {
        deployed.close();
    }
}
