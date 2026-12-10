package logsift.code;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Whether a deployed method is still the same on a branch, judged by what both say about it
 * without compiling anything: the lines it has code on, the strings it writes and the methods it
 * calls. "Looks unchanged" means all three agree, not that the code is byte for byte the same.
 */
public final class BranchCheck {
    private BranchCheck() {}

    public enum State {
        /** On the same lines, with the same strings and calls. */
        SAME("looks unchanged"),
        /** The same strings and calls, its lines moved by {@link Result#shift}. */
        MOVED("moved"),
        CHANGED("changed"),
        /** No such method in the class on the branch. */
        GONE("gone"),
        /** No source file for the class on the branch. */
        NO_FILE("not on the branch");

        private final String words;

        State(String words) {
            this.words = words;
        }

        public String words() {
            return words;
        }
    }

    /**
     * What was found.
     *
     * @param shift   how many lines the method moved (branch line = deployed line + shift)
     * @param reasons what differs, for people
     */
    public record Result(State state, int shift, List<String> reasons) {}

    /** Calls the compiler adds or that a source rarely spells out. */
    private static final Set<String> IMPLICIT = Set.of("<init>", "<clinit>", "valueOf", "intValue", "longValue",
            "doubleValue", "floatValue", "booleanValue", "shortValue", "byteValue", "charValue", "append", "toString",
            "hashCode", "equals", "iterator", "hasNext", "next", "ordinal", "values", "requireNonNull", "getClass",
            "close", "addSuppressed", "makeConcatWithConstants", "length", "get", "set", "desiredAssertionStatus",
            "metafactory", "$values", "name", "compareTo", "stream", "of", "builder", "build");

    /**
     * Compares a deployed method (with the lambdas written in it) with the method on the branch.
     *
     * @param deployed the method, then its lambdas' bodies
     */
    public static Result compare(List<ClassFile.Method> deployed, JavaSource.Method source) {
        Set<Integer> lines = new java.util.TreeSet<>();
        Set<String> strings = new LinkedHashSet<>();
        List<String> recipes = new ArrayList<>();
        Set<String> calls = new LinkedHashSet<>();
        for (ClassFile.Method m : deployed) {
            for (int l : m.lines()) {
                lines.add(l);
            }
            for (ClassFile.Str s : m.strings()) {
                if (s.kind() == ClassFile.StringKind.CONSTANT) {
                    strings.add(s.text());
                } else {
                    recipes.add(s.text());
                }
            }
            for (ClassFile.Call c : m.calls()) {
                if (!c.name().startsWith("lambda$") && !c.name().startsWith("access$")) {
                    calls.add(c.name());
                }
            }
        }
        List<String> reasons = new ArrayList<>();
        // strings
        Set<String> srcStrings = source.strings();
        String allSource = String.join("\u0000", srcStrings);
        for (String s : strings) {
            if (!srcStrings.contains(s) && !allSource.contains(s)) {
                reasons.add("the deployed method has the string \"" + cut(s) + "\", the branch's doesn't");
            }
        }
        for (String r : recipes) {
            for (String part : r.split("[\u0001\u0002]")) {
                if (!part.isBlank() && !allSource.contains(part)) {
                    reasons.add("the deployed method has the text \"" + cut(part) + "\", the branch's doesn't");
                }
            }
        }
        String deployedText = String.join("\u0000", strings) + "\u0000" + String.join("\u0000", recipes);
        for (String s : srcStrings) {
            if (!s.isEmpty() && !strings.contains(s) && !deployedText.contains(s)) {
                reasons.add("the branch's method has the string \"" + cut(s) + "\", the deployed one doesn't");
            }
        }
        // calls
        Set<String> constructors = new HashSet<>();
        for (ClassFile.Method m : deployed) {
            for (ClassFile.Call c : m.calls()) {
                if (c.name().equals("<init>")) {
                    constructors.add(ClassFile.simple(ClassFile.dotted(c.owner())));
                }
            }
        }
        for (String c : calls) {
            if (!IMPLICIT.contains(c) && !source.words().contains(c)) {
                reasons.add("the deployed method calls " + c + "(), the branch's doesn't");
            }
        }
        for (String c : source.calls()) {
            if (c.startsWith("new ")) {
                String type = c.substring(4);
                if (!constructors.contains(type)) {
                    reasons.add("the branch's method makes a new " + type + ", the deployed one doesn't");
                }
            } else if (!calls.contains(c) && !IMPLICIT.contains(c)) {
                reasons.add("the branch's method calls " + c + "(), the deployed one doesn't");
            }
        }
        // lines
        Set<Integer> code = source.codeLines();
        int shift = 0;
        boolean linesFit = fits(lines, code, 0, source);
        if (!linesFit && !lines.isEmpty()) {
            int first = lines.iterator().next();
            Integer firstCode = code.stream().filter(l -> l > source.from()).findFirst()
                    .orElse(code.isEmpty() ? null : code.iterator().next());
            for (int candidate : candidates(first, firstCode, source)) {
                if (candidate != 0 && fits(lines, code, candidate, source)) {
                    shift = candidate;
                    break;
                }
            }
        }
        if (!reasons.isEmpty()) {
            if (!linesFit && shift == 0 && !lines.isEmpty()) {
                reasons.add("its lines don't match the branch's (deployed " + range(lines) + ", branch " + source.from()
                        + "–" + source.to() + ")");
            }
            return new Result(State.CHANGED, shift, reasons);
        }
        if (linesFit || lines.isEmpty()) {
            return new Result(State.SAME, 0, List.of());
        }
        if (shift != 0) {
            return new Result(State.MOVED, shift, List.of("the same code " + (shift > 0 ? shift + " lines lower"
                    : -shift + " lines higher") + " in the file"));
        }
        return new Result(State.CHANGED, 0, List.of("the same strings and calls, but its lines don't match the "
                + "branch's (deployed " + range(lines) + ", branch " + source.from() + "–" + source.to()
                + "): statements were added, removed or rearranged"));
    }

    private static List<Integer> candidates(int first, Integer firstCode, JavaSource.Method source) {
        List<Integer> out = new ArrayList<>();
        if (firstCode != null) {
            out.add(firstCode - first);
        }
        out.add(source.from() + 1 - first);
        return out;
    }

    /** Every deployed line (shifted) is a line with code in the branch's method. */
    private static boolean fits(Set<Integer> lines, Set<Integer> code, int shift, JavaSource.Method source) {
        for (int l : lines) {
            int at = l + shift;
            if (at < source.from() || at > source.to() || (!code.contains(at) && at != source.from() && at != source.to())) {
                return false;
            }
        }
        return true;
    }

    private static String range(Set<Integer> lines) {
        List<Integer> l = new ArrayList<>(lines);
        return l.isEmpty() ? "no lines" : l.size() == 1 ? "line " + l.get(0) : "lines " + l.get(0) + "–" + l.get(l.size() - 1);
    }

    private static String cut(String s) {
        String t = s.replace("\n", "\\n");
        return t.length() <= 60 ? t : t.substring(0, 60) + "…";
    }
}
