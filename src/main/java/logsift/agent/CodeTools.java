package logsift.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import logsift.code.Deployed;
import logsift.code.Frame;
import logsift.code.GitRepo;
import logsift.code.JavaProgram;
import logsift.jvm.SshJvms;

/**
 * From logs to code: the deployed program's jar is its version (no commit hash or sources jar
 * needed). Which jar (and its libraries and build), the method at a stack frame decompiled with
 * the line marked and compared with a branch of the repository, and the code that wrote a log
 * line. The jar is found where the person points, from a running JVM's class path, or copied from
 * a server, as they allow; the repository is only read ({@code git show}, {@code git ls-tree}).
 */
public final class CodeTools {
    private CodeTools() {}

    public static List<Tool> all() {
        return List.of(JAR_INFO, CODE_FOR, LOG_ORIGIN, REGRESSION_FOR, CODE_HOTSPOTS);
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

    /** The arguments that say which program: a jar here, a jar on a server, or a running JVM. */
    private static Tool.Schema programArgs() {
        return new Tool.Schema()
                .string("jar", "The deployed program: its jar (a Spring Boot jar, a plain jar with lib/ beside it), "
                        + "WAR, or folder of jars. With server: the full path there.", false)
                .string("jvm", "Instead of jar: a running JVM (a handle from list_jvms, a service or a program); its "
                        + "jars are found from its class path, as the person allows.", false)
                .string("server", "Only for a jar on a server: how to reach it over SSH (deploy@prod-7, prod-7:2222). "
                        + "The jar is copied to Logsift's folder here, as the person allows.", false);
    }

    private static final String AGAIN = " A big jar takes a moment the first time (then it is cached): call again "
            + "when told.";

    static final Tool JAR_INFO = new Def("jar_info", "What a deployed jar is",
            "What a deployed Java program is, from its jar (the jar is the version; no commit needed): Spring Boot "
                    + "jar, WAR or plain jar with lib/, when it was built and its version, its own classes by package, "
                    + "and its libraries with versions (from inside the jars). Start here for code_for and log_origin."
                    + AGAIN,
            programArgs().bool("libraries", "List every library (default: the first 25).")
                    .string("filter", "Only libraries whose name has this text (spring, jackson).", false)
                    .string("repo", "A git repository here with the program's source: finds the commit it was built "
                            + "from, by comparing its methods with the commits made before its build.", false)
                    .string("branch", "With repo: the branch to look on (default: the one checked out).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int max = LogTools.maxChars(a);
                if (a.has("branch") && !a.has("repo")) {
                    throw new Tool.Failure("branch needs repo: the git repository (a folder here) with the source.");
                }
                GitRepo repo = a.has("repo") ? repo(a, w) : null;
                JavaProgram p = program(a, w);
                w.await("code-libs:" + p.deployed().key(), "looking through the libraries of " + p.deployed().label(),
                        () -> {
                            p.scanLibraries();
                            return Boolean.TRUE;
                        });
                String built = "";
                if (repo != null) {
                    String branch = a.has("branch") ? a.string("branch").strip() : repo.current();
                    try {
                        built = "\n\n" + w.await("code-built:" + p.deployed().key() + ":" + repo.dir() + ":"
                                        + repo.resolve(branch), "comparing " + p.deployed().label() + " with the commits of "
                                        + branch, () -> p.builtFrom(repo, branch, () -> Thread.currentThread().isInterrupted()));
                    } catch (IOException e) {
                        throw new Tool.Failure(e.getMessage());
                    }
                }
                return w.finish(p.info(a.bool("libraries", false), a.string("filter", "")) + built + "\n\ncode_for "
                        + "(a stack frame) and log_origin (a log line) look into its code.", max);
            });

    static final Tool CODE_FOR = new Def("code_for", "The code at a stack frame",
            "The deployed code at a stack frame, decompiled from the jar (the version that ran), with the frame's line "
                    + "marked: give frame (a line like `at com.x.Orders.total(Orders.java:118)`, or a whole stack trace: "
                    + "its first frame in the program's own code), or class with method and/or line. With repo (a git "
                    + "repository here) and branch: whether that method looks unchanged, moved, changed or gone on the "
                    + "branch, matched by class, name and parameters, with its source there. Says when the line doesn't "
                    + "fit the jar (another build). Decompiled code is not the source: local names and layout differ."
                    + AGAIN,
            programArgs().string("frame", "A stack frame (`at com.x.Orders.total(Orders.java:118)`) or a stack trace.",
                            false)
                    .string("class", "Instead of frame: the class (com.x.Orders, or Orders when only one is).", false)
                    .string("method", "With class: the method (total, <init> for a constructor).", false)
                    .integer("line", "With class: the source line to mark (and to find the method by).", false)
                    .string("repo", "A git repository here with the program's source, to compare with a branch.", false)
                    .string("branch", "With repo: a branch, tag or commit (default: the one checked out).", false)
                    .integer("lines", "Most lines of code shown per method (default 40, at most 300).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int max = LogTools.maxChars(a);
                int lines = (int) a.number("lines", 40, 5, 300);
                if (!a.has("frame") && !a.has("class")) {
                    throw new Tool.Failure("Give frame (a stack frame like `at com.x.Orders.total(Orders.java:118)`, or a "
                            + "stack trace) or class (with method and/or line).");
                }
                if (a.has("branch") && !a.has("repo")) {
                    throw new Tool.Failure("branch needs repo: the git repository (a folder here) with the source.");
                }
                GitRepo repo = a.has("repo") ? repo(a, w) : null;
                JavaProgram p = program(a, w);
                JavaProgram.Located l;
                int mark;
                String intro = "";
                try {
                    if (a.has("frame")) {
                        List<Frame> frames = Frame.parseAll(a.string("frame"));
                        if (frames.isEmpty()) {
                            throw new Tool.Failure("No stack frame in frame. Give one like `at com.x.Orders.total(Orders"
                                    + ".java:118)`, or class, method and line.");
                        }
                        Frame f = p.pick(frames);
                        if (f == null) {
                            throw new Tool.Failure("None of the " + frames.size() + (frames.size() == 1 ? " frame is"
                                    : " frames are") + " in " + p.deployed().label() + " (its own classes or its "
                                    + "libraries): " + String.join(", ", frames.stream().limit(5).map(Frame::toString)
                                    .toList()) + ". Is it the right jar?");
                        }
                        if (frames.size() > 1) {
                            intro = "The first frame in the program's code" + (f.equals(frames.get(0)) ? "" : " (frame "
                                    + (frames.indexOf(f) + 1) + " of " + frames.size() + ")") + ": " + f + "\n";
                        }
                        l = p.locate(f.internalName(), f.method(), f.line());
                        mark = f.line();
                    } else {
                        String cls = p.resolveClass(a.string("class"));
                        mark = (int) a.number("line", 0, 0, 10_000_000);
                        String method = a.string("method", null);
                        if (method == null && mark == 0) {
                            throw new Tool.Failure("With class, give method or line (or both).");
                        }
                        l = p.locate(cls, method, mark);
                    }
                } catch (JavaProgram.NotFound e) {
                    throw new Tool.Failure(e.getMessage());
                }
                StringBuilder b = new StringBuilder(intro).append(p.code(l, mark, lines));
                if (repo != null) {
                    String branch = a.has("branch") ? a.string("branch").strip() : repo.current();
                    b.append("\n\n");
                    try {
                        b.append(p.branch(l, repo, branch, mark, lines));
                    } catch (IOException e) {
                        throw new Tool.Failure(e.getMessage());
                    }
                } else {
                    b.append("\nWith repo (and branch), the same method on a branch of the source.");
                }
                return w.finish(b.toString(), max);
            });

    static final Tool LOG_ORIGIN = new Def("log_origin", "Which code wrote a log line",
            "Which code wrote a log line: the methods of the deployed program whose strings make up the message (format "
                    + "placeholders like {} and %s, and string concatenation, match any value), best first, with the "
                    + "logging call's line, and the first one's code decompiled with that line marked. Give the message "
                    + "(the whole line is fine). Then code_for with repo and branch for the source." + AGAIN,
            programArgs().string("message", "The log line or its message.", true)
                    .integer("limit", "How many candidates (default 5, at most 30).", false)
                    .bool("code", "Show the first candidate's code (default true).")
                    .integer("lines", "Most lines of code shown (default 40, at most 300).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int max = LogTools.maxChars(a);
                String message = a.string("message");
                int limit = (int) a.number("limit", 5, 1, 30);
                int lines = (int) a.number("lines", 40, 5, 300);
                JavaProgram p = program(a, w);
                return w.finish(p.origin(message, limit, a.bool("code", true), lines), max);
            });

    static final Tool REGRESSION_FOR = new Def("regression_for", "What changed between two builds",
            "Two builds of a Java program compared method by method, from their jars: the methods whose bytecode "
                    + "changed (line numbers aside: a method that only moved doesn't count), those added and removed, by "
                    + "class, and the libraries whose versions changed. Where to look first when a new release "
                    + "misbehaves; then code_for on a changed method." + AGAIN,
            new Tool.Schema().string("before", "The older build: its jar, WAR or folder.", true)
                    .string("after", "The newer build: its jar, WAR or folder.", true)
                    .string("filter", "Only classes whose name has this text (com.acme.orders, Service).", false)
                    .integer("limit", "Most methods listed per kind (default 40, at most 500).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int max = LogTools.maxChars(a);
                int limit = (int) a.number("limit", 40, 1, 500);
                Path pb = w.check(jarPath(a.string("before"), w), "read the program");
                Path pa = w.check(jarPath(a.string("after"), w), "read the program");
                boolean same = name(pb).equals(name(pa)); // two builds of orders.jar: say which folder
                JavaProgram before = open(List.of(pb), same ? pb.toString() : name(pb), w);
                JavaProgram after = open(List.of(pa), same ? pa.toString() : name(pa), w);
                w.await("code-libs:" + before.deployed().key() + "|" + after.deployed().key(), "looking through the "
                        + "libraries of both", () -> {
                            before.scanLibraries();
                            after.scanLibraries();
                            return Boolean.TRUE;
                        });
                return w.finish(regressionText(before, after, logsift.code.JarDiff.compare(before, after,
                        a.string("filter", "")), limit), max);
            });

    static String regressionText(JavaProgram before, JavaProgram after, logsift.code.JarDiff.Result r, int limit) {
        StringBuilder b = new StringBuilder();
        b.append(before.deployed().label()).append(" → ").append(after.deployed().label()).append(": ");
        int n = r.changed().size() + r.added().size() + r.removed().size();
        if (n == 0) {
            b.append("the same code in their own ").append(r.classesAfter()).append(" classes (by their bytecode, line "
                    + "numbers aside).\n");
        } else {
            b.append(r.classesChanged()).append(" of ").append(Math.max(r.classesBefore(), r.classesAfter()))
                    .append(" classes differ: ").append(r.changed().size()).append(" methods changed, ")
                    .append(r.added().size()).append(" added, ").append(r.removed().size())
                    .append(" removed (by their bytecode, line numbers aside).\n");
        }
        changes(b, "Changed", r.changed(), limit, true);
        changes(b, "Added", r.added(), limit, false);
        changes(b, "Removed", r.removed(), limit, false);
        if (r.libraries().isEmpty()) {
            b.append("\nLibraries: the same versions.\n");
        } else {
            b.append("\nLibraries that changed:\n");
            r.libraries().forEach(l -> b.append("- ").append(l).append('\n'));
        }
        if (!r.changed().isEmpty()) {
            b.append("\ncode_for jar=<either build> class=<class> method=<method> shows one.");
        }
        return b.toString().stripTrailing();
    }

    private static void changes(StringBuilder b, String title, List<logsift.code.JarDiff.Change> l, int limit,
                                boolean both) {
        if (l.isEmpty()) {
            return;
        }
        b.append('\n').append(title).append(":\n");
        if (both) {
            b.append("| method | lines before | lines after |\n|---|---|---|\n");
        }
        for (int i = 0; i < Math.min(limit, l.size()); i++) {
            logsift.code.JarDiff.Change c = l.get(i);
            if (both) {
                b.append("| ").append(c.name()).append(" | ").append(lines(c.before())).append(" | ")
                        .append(lines(c.after())).append(" |\n");
            } else {
                logsift.code.ClassFile.Method m = c.after() != null ? c.after() : c.before();
                b.append("- ").append(c.name()).append(m.lines().length == 0 ? "" : ", " + lines(m)).append('\n');
            }
        }
        if (l.size() > limit) {
            b.append("… ").append(l.size() - limit).append(" more (limit=").append(l.size()).append(", or a filter).\n");
        }
    }

    private static String lines(logsift.code.ClassFile.Method m) {
        return m.lines().length == 0 ? "?" : m.firstLine() == m.lastLine() ? "line " + m.firstLine()
                : "lines " + m.firstLine() + "–" + m.lastLine();
    }

    static final Tool CODE_HOTSPOTS = new Def("code_hotspots", "The program's own hottest code",
            "The program's own methods that a profile (a .jfr recording or collapsed stacks) spends the most in, "
                    + "matched to the deployed jar: each with its share of the time (of its own, and with what it calls), "
                    + "where it is in the jar and its lines, and the hottest one's code, decompiled. Library and JDK "
                    + "methods are left out. analyze_profile explains the whole profile." + AGAIN,
            programArgs().string("profile", "The profile: a .jfr file or collapsed stacks.", true)
                    .integer("limit", "How many methods (default 10, at most 100).", false)
                    .bool("code", "Show the hottest method's code (default true).")
                    .integer("lines", "Most lines of code shown (default 40, at most 300).", false)
                    .integer("max_chars", "Longest answer (default 24000).", false).build(),
            (a, w) -> {
                int max = LogTools.maxChars(a);
                int limit = (int) a.number("limit", 10, 1, 100);
                int lines = (int) a.number("lines", 40, 5, 300);
                Path file = w.check(Workspace.path(a.string("profile")), "read the profile");
                if (!Files.isRegularFile(file)) {
                    throw new Tool.Failure("Not a file: " + file + ". Give a .jfr or collapsed-stack file.");
                }
                List<logsift.jvm.Profile> profiles;
                try {
                    profiles = w.await("profile:" + file + ":" + Files.getLastModifiedTime(file).toMillis(),
                            "reading " + file.getFileName(), () -> logsift.jvm.Profiler.open(file));
                } catch (IOException e) {
                    throw new Tool.Failure(e.getMessage());
                }
                JavaProgram p = program(a, w);
                return w.finish(hotspotsText(p, profiles, limit, a.bool("code", true), lines), max);
            });

    static String hotspotsText(JavaProgram p, List<logsift.jvm.Profile> profiles, int limit, boolean code, int lines)
            throws IOException {
        StringBuilder b = new StringBuilder();
        JavaProgram.Located hottest = null;
        for (logsift.jvm.Profile prof : profiles) {
            long total = Math.max(1, prof.total());
            List<String[]> rows = new ArrayList<>();
            for (logsift.jvm.Profile.Method m : prof.hottest(5_000)) {
                String name = m.name().replace('/', '.');
                int dot = name.lastIndexOf('.');
                if (dot <= 0) {
                    continue;
                }
                String cls = name.substring(0, dot).replace('.', '/');
                if (p.index().get(cls) == null) {
                    continue; // a library's or the JDK's
                }
                JavaProgram.Located l;
                try {
                    l = p.locate(cls, name.substring(dot + 1), 0);
                } catch (JavaProgram.NotFound e) {
                    continue;
                }
                if (hottest == null) {
                    hottest = l;
                }
                rows.add(new String[] {JavaProgram.name(cls, l.method()), pct(m.self(), total), pct(m.total(), total),
                        lines(l.method())});
                if (rows.size() == limit) {
                    break;
                }
            }
            b.append(prof.title()).append(" (").append(prof.amount(prof.total())).append("): ");
            if (rows.isEmpty()) {
                b.append("none of ").append(p.deployed().label()).append("'s own methods appear in it.\n\n");
                continue;
            }
            b.append("the program's own hottest methods in ").append(p.deployed().label()).append(":\n")
                    .append("| method | own time | with what it calls | lines |\n|---|---|---|---|\n");
            for (String[] r : rows) {
                b.append("| ").append(String.join(" | ", r)).append(" |\n");
            }
            b.append('\n');
        }
        if (code && hottest != null) {
            b.append("The hottest:\n").append(p.code(hottest, 0, lines)).append('\n');
        }
        return b.toString().stripTrailing();
    }

    private static String pct(long part, long whole) {
        return String.format(Locale.ROOT, "%.1f%%", 100.0 * part / whole);
    }

    private static String name(Path p) {
        return p.getFileName() + (Files.isDirectory(p) ? " (folder)" : "");
    }

    // ---------------------------------------------------------------- the program and the repository

    /** The program the arguments name, read once per session (its index cached in Logsift's folder). */
    static JavaProgram program(Tool.Args a, Workspace w) throws Exception {
        int given = (a.has("jar") ? 1 : 0) + (a.has("jvm") ? 1 : 0);
        if (given == 0) {
            throw new Tool.Failure("Give jar (the deployed program's jar, WAR or folder; with server, its path there) or "
                    + "jvm (a running JVM from list_jvms).");
        }
        if (a.has("jvm") && (a.has("jar") || a.has("server"))) {
            throw new Tool.Failure("Give jvm, or jar (with server for one on a server), not both.");
        }
        if (a.has("jvm")) {
            return fromJvm(a.string("jvm"), w);
        }
        if (a.has("server")) {
            return fromServer(a.string("server").strip(), a.string("jar").strip(), w);
        }
        Path p = w.check(jarPath(a.string("jar"), w), "read the program");
        return open(List.of(p), name(p), w);
    }

    /** A jar's path, or a service from the log locations: the one jar or WAR in its folders or just above them. */
    private static Path jarPath(String given, Workspace w) throws Exception {
        Path p = Workspace.path(given);
        if (p.isAbsolute() || Files.exists(p)) {
            return p;
        }
        LogCatalog.Entry e = w.catalog().entry(given.strip());
        if (e == null) {
            return p;
        }
        List<Path> found = new ArrayList<>();
        for (String folder : e.service().folders()) {
            Path f = Workspace.path(folder);
            for (Path d : new Path[] {f, f.getParent()}) {
                if (d != null && Files.isDirectory(d) && w.options().scope().allows(d)) {
                    try (var s = Files.list(d)) {
                        s.filter(x -> {
                            String n = x.getFileName().toString().toLowerCase(Locale.ROOT);
                            return (n.endsWith(".jar") || n.endsWith(".war")) && Files.isRegularFile(x);
                        }).forEach(x -> {
                            if (!found.contains(x)) {
                                found.add(x);
                            }
                        });
                    }
                }
            }
        }
        if (found.size() == 1) {
            return found.get(0);
        }
        throw new Tool.Failure(found.isEmpty() ? "No jar or WAR in the folders of the service " + e.service().name()
                + " (or just above them). Give jar=<its path>, or jvm=" + e.service().name() + " when it runs."
                : "The service " + e.service().name() + " has several jars: " + String.join(", ", found.stream()
                .limit(10).map(Path::toString).toList()) + ". Give jar=<one of them>.");
    }

    /** Opens (or finds open) the program made of these jars and folders. */
    private static JavaProgram open(List<Path> paths, String name, Workspace w) throws Exception {
        StringBuilder key = new StringBuilder("code:");
        for (Path p : paths) {
            key.append(p).append(':');
            if (Files.isRegularFile(p)) {
                key.append(Files.size(p)).append(':').append(Files.getLastModifiedTime(p).toMillis());
            }
            key.append('|');
        }
        Path cache = w.logsiftHome().resolve("cache").resolve("code");
        try {
            return w.await(key.toString(), "reading the classes of " + name, () -> w.code().register(key.toString(),
                    JavaProgram.open((paths.size() == 1 ? Deployed.open(paths.get(0)) : Deployed.classpath(paths))
                                    .labelled(name), cache,
                            () -> Thread.currentThread().isInterrupted())));
        } catch (IOException e) {
            throw new Tool.Failure("Could not read " + name + ": " + e.getMessage());
        }
    }

    private static GitRepo repo(Tool.Args a, Workspace w) throws Exception {
        Path dir = w.check(Workspace.path(a.string("repo")), "read the repository");
        if (!Files.isDirectory(dir)) {
            throw new Tool.Failure("repo must be the repository's folder, not a file: " + dir);
        }
        if (!GitRepo.looksLikeRepo(dir)) {
            throw new Tool.Failure("Not a git repository: " + dir + ".");
        }
        try {
            GitRepo r = GitRepo.open(dir);
            w.options().scope().check(r.dir()); // its top folder is where git reads
            return r;
        } catch (IOException e) {
            throw new Tool.Failure(e.getMessage());
        }
    }

    // ---------------------------------------------------------------- a running JVM, a server

    /** Where copies of jars from servers go: Logsift's own folder here. */
    static Path serverCopies(Workspace w) {
        return w.logsiftHome().resolve("cache").resolve("code-jars");
    }

    /**
     * The program a running JVM runs: its class path (asked of the JVM, after the person's OK),
     * read here for a JVM here, or its jars copied from the server (asked again, with their sizes).
     */
    private static JavaProgram fromJvm(String jvm, Workspace w) throws Exception {
        JvmReach.Place p = w.jvms().find(jvm);
        boolean ssh = p.kind() == logsift.jvm.JvmLink.Kind.SSH;
        w.approve("read the class path of " + p.label() + " to find its jars", "code:jvm:" + p.id(),
                "Logsift asks the JVM for its system properties (the class path); nothing is paused or changed. Then "
                        + (ssh ? "its jars are copied to Logsift's folder on this computer (asked next, with their sizes)"
                        : "its jars are read here") + ".");
        JvmReach.Target t = w.jvms().connect(p);
        Properties props = new Properties();
        props.load(new java.io.StringReader(t.diagnostic("VM.system_properties")));
        List<String> entries = classPath(props);
        if (entries.isEmpty()) {
            throw new Tool.Failure(t.label() + " has no class path Logsift can read (java.class.path is empty).");
        }
        return switch (p.kind()) {
            case LOCAL -> {
                List<Path> paths = new ArrayList<>();
                for (String e : entries) {
                    Path x = Path.of(e);
                    if (Files.exists(x)) {
                        paths.add(x.toAbsolutePath().normalize());
                        w.made(x); // the person allowed reading this JVM's jars
                    }
                }
                if (paths.isEmpty()) {
                    throw new Tool.Failure("None of " + t.label() + "'s class path is on this computer: "
                            + String.join(", ", entries.stream().limit(5).toList()));
                }
                yield open(paths, t.label(), w);
            }
            case SSH -> {
                String server = (p.user().isEmpty() ? "" : p.user() + "@") + p.host() + (p.port() > 0 ? ":" + p.port() : "");
                List<String> app = appJars(entries);
                if (app.isEmpty()) {
                    throw new Tool.Failure(t.label() + "'s class path has no jar: " + String.join(", ", entries.stream()
                            .limit(5).toList()));
                }
                yield fromServer(server, app.get(0), w);
            }
            case JMX -> throw new Tool.Failure("Over JMX, Logsift can't copy " + t.label() + "'s jars. They are: "
                    + String.join(", ", appJars(entries).stream().limit(5).toList()) + ". Give jar= with server= (SSH to "
                    + "that machine), or a copy here.");
        };
    }

    /** The class path's entries, relative ones against the JVM's working folder. */
    static List<String> classPath(Properties props) {
        String cp = props.getProperty("java.class.path", "");
        String sep = props.getProperty("path.separator", java.io.File.pathSeparator);
        String dir = props.getProperty("user.dir", "");
        String fileSep = props.getProperty("file.separator", "/");
        List<String> out = new ArrayList<>();
        for (String e : cp.split(java.util.regex.Pattern.quote(sep))) {
            String s = e.strip();
            if (s.isEmpty()) {
                continue;
            }
            boolean abs = s.startsWith("/") || s.startsWith("\\") || s.matches("^[A-Za-z]:[\\\\/].*");
            out.add(abs || dir.isEmpty() ? s : dir + (dir.endsWith(fileSep) ? "" : fileSep) + s);
        }
        return out;
    }

    /** The program's own jars on a class path (not those in a lib folder), first the first. */
    static List<String> appJars(List<String> entries) {
        List<String> jars = entries.stream().filter(e -> e.toLowerCase(Locale.ROOT).endsWith(".jar")
                || e.toLowerCase(Locale.ROOT).endsWith(".war")).toList();
        List<String> app = jars.stream().filter(e -> !e.replace('\\', '/').matches(".*/(lib|libs|lib-provided)/[^/]+$"))
                .toList();
        return app.isEmpty() ? jars : app;
    }

    /**
     * A jar on a server: copied (once; again when its size changed) to Logsift's folder here after
     * the person's OK, then read here. Nothing on the server is changed or removed; libraries
     * beside a plain jar stay there.
     */
    private static JavaProgram fromServer(String server, String path, Workspace w) throws Exception {
        LogCatalog.JvmPlace at = new LogCatalog.JvmPlace("", server, "");
        if (at.host().isEmpty() || server.matches(".*[\\s/].*")) {
            throw new Tool.Failure("server must be like deploy@prod-7 or prod-7:2222, not " + server);
        }
        if (!path.startsWith("/") && !path.matches("^[A-Za-z]:[\\\\/].*")) {
            throw new Tool.Failure("Give the jar's full path on " + at.host() + " (starting with /), not " + path + ".");
        }
        String name = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
        String folder = path.substring(0, Math.max(0, Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'))));
        Path local = serverCopies(w).resolve(safe(at.host().toLowerCase(Locale.ROOT) + "-" + at.port()))
                .resolve(safe(folder.isEmpty() ? "root" : folder)).resolve(safe(name));
        w.approve("connect to " + at.host() + " over SSH to look at the jar " + path,
                "code:ssh:" + at.host().toLowerCase(Locale.ROOT),
                "Logsift signs in over SSH and only looks at the jar's size. Nothing is copied, started or removed there "
                        + "yet: copying is asked next.");
        try (SshJvms ssh = w.jvms().sshTo(at, "the jar " + name)) {
            long size = ssh.fileSize(path);
            if (size < 0) {
                throw new Tool.Failure("No file " + path + " on " + at.host() + " that can be read.");
            }
            if (!Files.isRegularFile(local) || Files.size(local) != size) {
                w.approve("copy the jar " + name + " (" + JvmTools.gb(size) + ") from " + at.host()
                                + " to this computer", "code:copy:" + at.host().toLowerCase(Locale.ROOT) + ":" + path,
                        "It is read from the server's disk and sent over the network; the copy is kept in Logsift's "
                                + "folder here (" + serverCopies(w) + ") to read its classes. The jar stays on the server.");
                Files.createDirectories(local.getParent());
                Path part = local.resolveSibling(local.getFileName() + ".part");
                try {
                    ssh.download(path, part, null, () -> Thread.currentThread().isInterrupted());
                    Files.move(part, local, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(part); // a copy that didn't finish, here (nothing on the server is removed)
                }
            }
        }
        w.made(local);
        return open(List.of(local), name + " from " + at.host(), w);
    }

    /** A path as one safe file name. */
    private static String safe(String s) {
        String t = s.replaceAll("[^A-Za-z0-9._-]+", "_").replaceAll("^_+", "");
        return t.length() > 120 ? t.substring(t.length() - 120) : t.isEmpty() ? "jar" : t;
    }
}
