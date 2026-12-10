package logsift.code;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Which commit a jar was built from, when the jar doesn't say: the commits made shortly before it
 * was built are tried, each by whether the deployed methods fit the source as it was then (on the
 * same lines, with the same strings and calls). Only the files that changed among those commits
 * tell them apart, so only those are read, each version once. "No match" when none fits.
 */
public final class BuiltCommit {
    private BuiltCommit() {}

    /** How far before the build to look. */
    static final long WINDOW_SECONDS = 30L * 24 * 3600;
    /** The most commits tried. */
    static final int MAX_COMMITS = 60;
    /** The most source files compared. */
    static final int MAX_FILES = 80;

    /**
     * What was found.
     *
     * @param best     the commits that fit best, newest first (several when only other files changed between them)
     * @param matched  how many deployed methods fit the best
     * @param methods  how many were compared
     * @param tried    how many commits were tried
     * @param files    how many source files told them apart
     */
    public record Result(List<GitRepo.Commit> best, int matched, int methods, int tried, int files) {
        public boolean exact() {
            return methods > 0 && matched == methods;
        }
    }

    /**
     * Looks for the commit on {@code rev} that {@code index}'s classes were built from, among those made
     * up to the build time ({@code builtMillis}; 0: unknown, the latest commits are tried).
     */
    public static Result find(CodeIndex index, GitRepo repo, String rev, long builtMillis, BooleanSupplier stop)
            throws IOException, InterruptedException {
        long until = builtMillis > 0 ? builtMillis / 1000 + 3600 : System.currentTimeMillis() / 1000;
        long since = builtMillis > 0 ? until - WINDOW_SECONDS : 0;
        List<GitRepo.Commit> commits = repo.log(rev, since, until, MAX_COMMITS);
        if (commits.isEmpty()) {
            return new Result(List.of(), 0, 0, 0, 0);
        }
        // the source file of each class (as on the newest commit tried), and which of them changed
        String newest = commits.get(0).id();
        String oldest = commits.get(commits.size() - 1).id();
        Map<String, List<CodeIndex.Cls>> byFile = new LinkedHashMap<>();
        for (CodeIndex.Cls c : index.all()) {
            if (c.file().methods().stream().noneMatch(m -> m.lines().length > 0)) {
                continue;
            }
            String path = repo.sourceOf(newest, c.name(), c.file().sourceFile());
            if (path != null) {
                byFile.computeIfAbsent(path, k -> new ArrayList<>()).add(c);
            }
        }
        Set<String> changed = new LinkedHashSet<>(commits.size() > 1 ? repo.changed(oldest, newest) : List.of());
        List<String> files = new ArrayList<>();
        for (String f : byFile.keySet()) {
            if (changed.contains(f)) {
                files.add(f);
            }
        }
        if (files.isEmpty()) {
            files.addAll(byFile.keySet()); // nothing tells them apart: check that they fit at all
        }
        if (files.size() > MAX_FILES) {
            files = files.subList(0, MAX_FILES);
        }
        Map<String, int[]> scoreOfBlob = new HashMap<>();
        List<GitRepo.Commit> best = new ArrayList<>();
        int bestScore = -1;
        int methods = 0;
        for (GitRepo.Commit commit : commits) {
            if (stop != null && stop.getAsBoolean()) {
                throw new InterruptedException();
            }
            Map<String, String> blobs = repo.blobs(commit.id(), files);
            int score = 0;
            int counted = 0;
            for (String f : files) {
                String blob = blobs.get(f);
                if (blob == null) {
                    for (CodeIndex.Cls c : byFile.get(f)) {
                        counted += countable(c.file()).size(); // the file isn't there: none fits
                    }
                    continue;
                }
                int[] s = scoreOfBlob.get(blob);
                if (s == null) {
                    s = score(JavaSource.parse(repo.blob(blob)), byFile.get(f));
                    scoreOfBlob.put(blob, s);
                }
                score += s[0];
                counted += s[1];
            }
            if (score > bestScore) {
                bestScore = score;
                methods = counted;
                best.clear();
                best.add(commit);
            } else if (score == bestScore && !best.isEmpty() && best.get(best.size() - 1) == previous(commits, commit)) {
                best.add(commit); // the same code for these classes: older commits with it too
            }
        }
        return new Result(best, Math.max(0, bestScore), methods, commits.size(), files.size());
    }

    private static GitRepo.Commit previous(List<GitRepo.Commit> commits, GitRepo.Commit c) {
        int i = commits.indexOf(c);
        return i > 0 ? commits.get(i - 1) : null;
    }

    /**
     * The methods worth comparing: with lines, not a lambda's body (counted with its method), not a
     * static initializer (field initializers have no method in the source).
     */
    private static List<ClassFile.Method> countable(ClassFile c) {
        return c.methods().stream().filter(m -> m.lines().length > 0 && m.lambdaOf() == null
                && !m.name().startsWith("access$") && !m.name().equals("<clinit>")).toList();
    }

    /** How many of these classes' methods fit this version of their source, and how many were compared. */
    private static int[] score(JavaSource src, List<CodeIndex.Cls> classes) {
        int n = 0;
        int counted = 0;
        for (CodeIndex.Cls c : classes) {
            for (ClassFile.Method m : countable(c.file())) {
                JavaSource.Method sm = src.find(c.name(), m.name(), m.descriptor());
                if (sm == null && m.name().equals("<init>") && m.descriptor().startsWith("()")) {
                    continue; // the constructor the compiler adds: nothing to compare
                }
                counted++;
                if (sm == null) {
                    continue;
                }
                List<ClassFile.Method> parts = new ArrayList<>();
                parts.add(m);
                for (ClassFile.Method x : c.file().methods()) {
                    if (m.name().equals(x.lambdaOf())) {
                        parts.add(x);
                    }
                }
                if (BranchCheck.compare(parts, sm).state() == BranchCheck.State.SAME) {
                    n++;
                }
            }
        }
        return new int[] {n, counted};
    }
}
