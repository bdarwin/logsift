package logsift.code;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Java stack frame as a stack trace writes it: {@code at com.x.Orders.total(Orders.java:118)},
 * with or without "at", a module or class loader before the class ({@code app//},
 * {@code java.base/}), {@code Unknown Source} or {@code Native Method} for no line.
 *
 * @param className {@code com.x.Orders$Line}
 * @param method    {@code total}, {@code <init>}, {@code lambda$total$0}
 * @param file      {@code Orders.java}, or "" when not given
 * @param line      the line, or 0 when not given
 */
public record Frame(String className, String method, String file, int line) {

    private static final Pattern FRAME = Pattern.compile(
            "(?:\\bat\\s+)?(?:[\\w.$-]*/)*([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+)\\.([\\w$]+|<init>|<clinit>)"
                    + "\\(([^():]*)(?::(\\d+))?\\)");

    /** {@code com/x/Orders$Line}. */
    public String internalName() {
        return className.replace('.', '/');
    }

    /** The first frame in the text, or null. */
    public static Frame parse(String text) {
        List<Frame> all = parseAll(text);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every frame in the text, in order. */
    public static List<Frame> parseAll(String text) {
        List<Frame> out = new ArrayList<>();
        Matcher m = FRAME.matcher(text == null ? "" : text);
        while (m.find()) {
            String file = m.group(3).strip();
            if (file.equals("Unknown Source") || file.equals("Native Method") || file.equals("Unknown")) {
                file = "";
            }
            int line = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
            out.add(new Frame(m.group(1), m.group(2), file, line));
        }
        return out;
    }

    /** As a stack trace writes it. */
    @Override
    public String toString() {
        String simple = className.substring(className.lastIndexOf('.') + 1);
        return className + "." + method + "(" + (file.isEmpty() ? simple.replaceAll("\\$.*", "") + ".java" : file)
                + (line > 0 ? ":" + line : "") + ")";
    }

    /** Whether it is a class of the JDK (java.*, jdk.*, sun.*), never in a program's jar. */
    public boolean isJdk() {
        return className.startsWith("java.") || className.startsWith("jdk.")
                || className.startsWith("sun.") || className.startsWith("com.sun.");
    }
}
