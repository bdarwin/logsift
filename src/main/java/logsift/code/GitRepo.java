package logsift.code;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * A git repository, read only through the {@code git} program: which files a branch has and a
 * file as it is on a branch or commit ({@code git ls-tree}, {@code git show}), and the commits
 * of a time ({@code git log}). Nothing in the repository is changed: no checkout, no fetch, no
 * lock files ({@code --no-optional-locks}).
 */
public final class GitRepo {
    private final Path dir;
    private final String git;
    private final Map<String, List<String>> trees = new ConcurrentHashMap<>();

    private GitRepo(Path dir, String git) {
        this.dir = dir;
        this.git = git;
    }

    /** The repository at {@code dir} (or a folder in it). */
    public static GitRepo open(Path dir) throws IOException {
        String git = System.getProperty("logsift.git", "git");
        GitRepo r = new GitRepo(dir, git);
        String top;
        try {
            top = r.run(10, "rev-parse", "--show-toplevel").strip();
        } catch (IOException e) {
            throw new IOException("Not a git repository (or git isn't installed): " + dir + ". " + e.getMessage());
        }
        return top.isEmpty() ? r : new GitRepo(Path.of(top), git);
    }

    public Path dir() {
        return dir;
    }

    /** A branch, tag or commit as a commit id; a branch only on the remote ({@code origin/x}) too. */
    public String resolve(String rev) throws IOException {
        check(rev);
        for (String r : new String[] {rev, "origin/" + rev}) {
            try {
                return run(10, "rev-parse", "--verify", "--quiet", r + "^{commit}").strip();
            } catch (IOException e) {
                // the next way
            }
        }
        throw new IOException("No branch, tag or commit " + rev + " in " + dir + ". Branches here: " + branches());
    }

    /** The branch checked out now (or the commit, when none is). */
    public String current() throws IOException {
        String b = run(10, "rev-parse", "--abbrev-ref", "HEAD").strip();
        return b.equals("HEAD") ? run(10, "rev-parse", "HEAD").strip() : b;
    }

    /** The local branches, for a message. */
    public String branches() {
        try {
            List<String> l = run(10, "for-each-ref", "--format=%(refname:short)", "refs/heads", "refs/remotes")
                    .lines().filter(s -> !s.isBlank() && !s.endsWith("/HEAD")).toList();
            return l.size() <= 15 ? String.join(", ", l) : String.join(", ", l.subList(0, 15)) + " and " + (l.size() - 15)
                    + " more";
        } catch (IOException e) {
            return "?";
        }
    }

    /** The files of a commit. */
    public List<String> files(String commit) throws IOException {
        List<String> l = trees.get(commit);
        if (l == null) {
            l = splitZ(run(60, "ls-tree", "-r", "--name-only", "-z", commit));
            trees.put(commit, l);
        }
        return l;
    }

    /**
     * The source file of a class on a commit: {@code com/x/} + the source file's name, the one
     * under {@code src/main/java} first when several modules have one. Null when there is none.
     */
    public String sourceOf(String commit, String internal, String sourceFile) throws IOException {
        String pkg = internal.contains("/") ? internal.substring(0, internal.lastIndexOf('/') + 1) : "";
        String file = sourceFile != null ? sourceFile : ClassFile.outerSimple(internal) + ".java";
        String want = "/" + pkg + file;
        List<String> hits = new ArrayList<>();
        for (String f : files(commit)) {
            if (("/" + f).endsWith(want)) {
                hits.add(f);
            }
        }
        if (hits.isEmpty()) {
            return null;
        }
        hits.sort((a, b) -> Boolean.compare(!a.contains("src/main/java/"), !b.contains("src/main/java/")));
        return hits.get(0);
    }

    /** A file as it is on a commit. */
    public String show(String commit, String path) throws IOException {
        check(path);
        return run(30, "show", commit + ":" + path);
    }

    /** A commit: its id, when it was made (epoch seconds) and its first line. */
    public record Commit(String id, long time, String subject) {}

    /** Commits reachable from {@code rev} made between the times (epoch seconds), newest first. */
    public List<Commit> log(String rev, long since, long until, int max, String... paths) throws IOException {
        check(rev);
        List<String> args = new ArrayList<>(List.of("log", "--format=%H%x09%ct%x09%s", "--max-count=" + max,
                "--since=" + since, "--until=" + until, rev, "--"));
        args.addAll(List.of(paths));
        List<Commit> out = new ArrayList<>();
        for (String line : run(60, args.toArray(String[]::new)).lines().toList()) {
            String[] p = line.split("\t", 3);
            if (p.length >= 2) {
                out.add(new Commit(p[0], Long.parseLong(p[1].strip()), p.length > 2 ? p[2] : ""));
            }
        }
        return out;
    }

    /** The blob id of each of these files on a commit (those it has). */
    public Map<String, String> blobs(String commit, List<String> paths) throws IOException {
        check(commit);
        List<String> args = new ArrayList<>(List.of("ls-tree", "-z", commit, "--"));
        args.addAll(paths);
        Map<String, String> out = new java.util.HashMap<>();
        for (String e : splitZ(run(60, args.toArray(String[]::new)))) {
            int tab = e.indexOf('\t');
            String[] head = tab < 0 ? new String[0] : e.substring(0, tab).split(" ");
            if (head.length == 3 && head[1].equals("blob")) {
                out.put(e.substring(tab + 1), head[2]);
            }
        }
        return out;
    }

    /** A file's content by its blob id. */
    public String blob(String id) throws IOException {
        if (!id.matches("[0-9a-f]{7,64}")) {
            throw new IOException("Not a blob id: " + id);
        }
        return run(30, "cat-file", "blob", id);
    }

    /** The files changed between two commits. */
    public List<String> changed(String from, String to) throws IOException {
        return splitZ(run(60, "diff", "--name-only", "-z", from, to));
    }

    private static List<String> splitZ(String s) {
        return s.isEmpty() ? List.of() : List.of(s.split("\0"));
    }

    /** Refuses what git would take for an option. */
    private static void check(String arg) throws IOException {
        if (arg == null || arg.isBlank() || arg.startsWith("-") || arg.contains("\0") || arg.contains("\n")) {
            throw new IOException("Not a branch, commit or path: " + arg);
        }
    }

    private String run(int seconds, String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of(git, "--no-optional-locks", "-c", "core.fsmonitor=false",
                "-c", "core.quotepath=off", "-C", dir.toString()));
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("GIT_OPTIONAL_LOCKS", "0");
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        pb.environment().put("LC_ALL", "C");
        pb.redirectInput(ProcessBuilder.Redirect.from(nullFile()));
        Process p = pb.start();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread drain = new Thread(() -> {
            try (InputStream e = p.getErrorStream()) {
                e.transferTo(err);
            } catch (IOException ignored) {
                // what git said is only for the message
            }
        }, "logsift-git-err");
        drain.setDaemon(true);
        drain.start();
        byte[] out;
        try (InputStream in = p.getInputStream()) {
            out = in.readAllBytes();
        }
        try {
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("git took too long: git " + String.join(" ", args));
            }
            drain.join(2000);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        if (p.exitValue() != 0) {
            String msg = err.toString(StandardCharsets.UTF_8).strip();
            throw new IOException(msg.isEmpty() ? "git " + args[0] + " failed (" + p.exitValue() + ")" : msg);
        }
        return new String(out, StandardCharsets.UTF_8);
    }

    private static java.io.File nullFile() {
        return new java.io.File(System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows")
                ? "NUL" : "/dev/null");
    }

    /** Whether {@code dir} is inside a git repository (looks for .git, no program run). */
    public static boolean looksLikeRepo(Path dir) {
        for (Path p = dir.toAbsolutePath(); p != null; p = p.getParent()) {
            if (Files.exists(p.resolve(".git"))) {
                return true;
            }
        }
        return false;
    }
}
