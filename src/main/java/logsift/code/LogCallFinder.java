package logsift.code;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which code wrote a log line: the methods whose strings make up the message. A format's
 * placeholders ({@code {}}, {@code %s}, {@code {0}}) and a concatenation's values match anything,
 * so "Order for {} too big: {}" matches "Order for bob too big: 120"; strings that a method writes
 * in pieces count together. The best are those that cover most of the message, near a call to a
 * logger (or an exception they throw).
 */
public final class LogCallFinder {
    private LogCallFinder() {}

    /**
     * A method that may have written the message.
     *
     * @param pattern the best matching string, values shown as {}
     * @param line    the line of the logging call (or of the string)
     * @param covered how many of the message's characters its strings account for
     * @param call    the logger method it calls there ({@code org.slf4j.Logger.warn}), or "" for none
     * @param thrown  the exception it makes with the message, or ""
     */
    public record Candidate(CodeIndex.Cls cls, ClassFile.Method method, String pattern, int line, int covered,
                            String call, String thrown) {}

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{\\}|\\{\\d+(?:,[^}]*)?\\}|%(?:\\d+\\$)?[-#+ 0,(<]*\\d*(?:\\.\\d+)?[a-zA-Z%]|[\u0001\u0002]");

    private static final Set<String> LOG_METHODS = Set.of("trace", "debug", "info", "warn", "warning", "error",
            "fatal", "severe", "fine", "finer", "finest", "config", "log", "logf", "tracef", "debugf", "infof",
            "warnf", "errorf", "printf", "println", "print", "atInfo", "atWarn", "atError", "atDebug");

    /** The best {@code limit} candidates for {@code message} among these classes. */
    public static List<Candidate> find(Collection<CodeIndex.Cls> classes, String message, int limit) {
        String msg = message.strip();
        List<Candidate> out = new ArrayList<>();
        if (msg.isEmpty()) {
            return out;
        }
        String lower = msg.toLowerCase(Locale.ROOT);
        for (CodeIndex.Cls c : classes) {
            for (ClassFile.Method m : c.file().methods()) {
                BitSet covered = new BitSet(msg.length());
                ClassFile.Str best = null;
                int bestLen = 0;
                for (ClassFile.Str s : m.strings()) {
                    int got = match(s.text(), msg, covered);
                    if (got > bestLen) {
                        bestLen = got;
                        best = s;
                    }
                }
                if (best == null) {
                    continue;
                }
                int score = covered.cardinality();
                int line = best.line();
                String call = "";
                String thrown = "";
                // the call that takes the string: on its line or after it (one written over lines: just before)
                double nearest = Double.MAX_VALUE;
                for (ClassFile.Call k : m.calls()) {
                    if (k.line() < best.line() - 2) {
                        continue;
                    }
                    double dist = k.line() >= best.line() ? k.line() - best.line() : best.line() - k.line() + 0.5;
                    boolean logs = LOG_METHODS.contains(k.name()) && looksLikeLogger(k.owner());
                    boolean makes = k.name().equals("<init>") && (k.owner().endsWith("Exception")
                            || k.owner().endsWith("Error"));
                    if (logs ? dist < nearest || (dist == nearest && call.isEmpty()) : makes && dist < nearest) {
                        nearest = dist;
                        call = logs ? ClassFile.dotted(k.owner()) + "." + k.name() : "";
                        thrown = logs ? "" : ClassFile.dotted(k.owner());
                        line = k.line();
                    }
                }
                out.add(new Candidate(c, m, readable(best.text()), line, score, call, thrown));
            }
        }
        out.sort(Comparator.comparingInt(Candidate::covered).reversed()
                .thenComparing(x -> x.call().isEmpty() && x.thrown().isEmpty())
                .thenComparing(x -> !namedIn(x.cls().name(), lower))
                .thenComparing(x -> x.cls().name())
                .thenComparingInt(Candidate::line));
        // only those that explain about as much as the best: the rest are words that happen to be in it
        int best = out.isEmpty() ? 0 : out.get(0).covered();
        List<Candidate> good = out.stream().filter(x -> x.covered() * 2 >= best).toList();
        return good.size() > limit ? List.copyOf(good.subList(0, limit)) : good;
    }

    /** {@code org/slf4j/Logger}, {@code java/util/logging/Logger}, {@code org/apache/logging/log4j/Logger}… */
    private static boolean looksLikeLogger(String owner) {
        String o = owner.toLowerCase(Locale.ROOT);
        return o.contains("log") || o.equals("java/io/printstream") || o.contains("console");
    }

    /** Whether the message names the class (its logger: the full name, the simple name, or c.x.Orders). */
    private static boolean namedIn(String internal, String lowerMessage) {
        String dotted = ClassFile.dotted(internal).toLowerCase(Locale.ROOT);
        String outer = dotted.contains("$") ? dotted.substring(0, dotted.indexOf('$')) : dotted;
        if (lowerMessage.contains(outer)) {
            return true;
        }
        String[] parts = outer.split("\\.");
        StringBuilder abbrev = new StringBuilder();
        for (int i = 0; i < parts.length - 1; i++) {
            abbrev.append(parts[i].charAt(0)).append('.');
        }
        abbrev.append(parts[parts.length - 1]);
        return lowerMessage.contains(abbrev.toString()) || Pattern.compile("\\b" + Pattern.quote(parts[parts.length - 1])
                + "\\b").matcher(lowerMessage).find();
    }

    /**
     * Matches one string against the message: its pieces between placeholders, in order. Marks
     * what they cover and gives how many characters that is (0: no match).
     */
    static int match(String s, String msg, BitSet covered) {
        String[] pieces = PLACEHOLDER.split(s, -1);
        int letters = 0;
        int total = 0;
        for (String p : pieces) {
            total += p.length();
            for (int i = 0; i < p.length(); i++) {
                if (Character.isLetter(p.charAt(i))) {
                    letters++;
                }
            }
        }
        if (total < 4 || letters < 3) {
            return 0;
        }
        List<int[]> spans = new ArrayList<>();
        int pos = 0;
        boolean ok = true;
        for (String p : pieces) {
            if (p.isEmpty()) {
                continue;
            }
            int at = msg.indexOf(p, pos);
            if (at < 0) {
                ok = false;
                break;
            }
            spans.add(new int[] {at, at + p.length()});
            pos = at + p.length();
        }
        if (!ok) {
            // the message is part of the string: someone gave only part of the line
            if (msg.length() >= 8) {
                for (String p : pieces) {
                    if (p.contains(msg)) {
                        covered.set(0, msg.length());
                        return msg.length();
                    }
                }
            }
            return 0;
        }
        int n = 0;
        for (int[] sp : spans) {
            covered.set(sp[0], sp[1]);
            n += sp[1] - sp[0];
        }
        return n;
    }

    /** A concatenation's recipe with its values as {}: "Order for {} too big: {}". */
    public static String readable(String s) {
        return s.replace('\u0001', '\u0000').replace("\u0000", "{}").replace("\u0002", "{}");
    }
}
