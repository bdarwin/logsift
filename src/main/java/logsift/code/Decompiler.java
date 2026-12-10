package logsift.code;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.Manifest;
import org.jetbrains.java.decompiler.main.Fernflower;
import org.jetbrains.java.decompiler.main.extern.IContextSource;
import org.jetbrains.java.decompiler.main.extern.IFernflowerLogger;
import org.jetbrains.java.decompiler.main.extern.IResultSaver;

/**
 * Deployed classes back to Java text with Vineflower, in memory: a class with the classes written
 * inside it, and which line of the text each source line became, so a method can be shown with
 * the line a stack trace or log names marked. Decompiled code reads like the source but isn't it:
 * local names, formatting and some constructs differ.
 */
public final class Decompiler {
    private Decompiler() {}

    /**
     * A decompiled class.
     *
     * @param lines   the text, one entry per line
     * @param toText  source line → the text lines it became (1-based)
     * @param fromText text line (1-based) → the source line it came from
     */
    public record Text(List<String> lines, Map<Integer, List<Integer>> toText, Map<Integer, Integer> fromText) {}

    /** Decompiles {@code internal} ({@code com/x/Orders}) from these classes (it and those inside it). */
    public static Text decompile(String internal, Map<String, byte[]> classes) throws IOException {
        String outer = internal.contains("$") ? internal.substring(0, internal.indexOf('$')) : internal;
        Map<String, Object> options = new HashMap<>();
        options.put("bytecode-source-mapping", "1");
        options.put("banner", "");
        options.put("thread-count", "1");
        options.put("max-time-per-method", "20");
        options.put("indent-string", "    ");
        options.put("new-line-separator", "1");
        String[] content = new String[1];
        int[][] mapping = new int[1][];
        IContextSource source = new IContextSource() {
            @Override
            public String getName() {
                return "deployed";
            }

            @Override
            public Entries getEntries() {
                List<Entry> e = new ArrayList<>();
                for (String k : classes.keySet()) {
                    e.add(Entry.atBase(k));
                }
                return new Entries(e, List.of(), List.of());
            }

            @Override
            public InputStream getInputStream(String resource) {
                String k = resource.endsWith(CLASS_SUFFIX) ? resource.substring(0, resource.length() - 6) : resource;
                byte[] b = classes.get(k);
                return b == null ? null : new ByteArrayInputStream(b);
            }

            @Override
            public IOutputSink createOutputSink(IResultSaver saver) {
                return new IOutputSink() {
                    @Override
                    public void begin() {
                    }

                    @Override
                    public void acceptClass(String qualifiedName, String fileName, String text, int[] map) {
                        if (qualifiedName.equals(outer) || content[0] == null) {
                            content[0] = text;
                            mapping[0] = map;
                        }
                    }

                    @Override
                    public void acceptDirectory(String directory) {
                    }

                    @Override
                    public void acceptOther(String path) {
                    }

                    @Override
                    public void close() {
                    }
                };
            }
        };
        Fernflower ff = new Fernflower(NO_SAVER, options, IFernflowerLogger.NO_OP);
        try {
            ff.addSource(source);
            ff.decompileContext();
        } catch (RuntimeException | StackOverflowError e) {
            throw new IOException("the decompiler failed on " + ClassFile.dotted(internal) + ": " + e, e);
        } finally {
            ff.clearContext();
        }
        if (content[0] == null) {
            throw new IOException("the decompiler gave nothing for " + ClassFile.dotted(internal));
        }
        List<String> lines = List.of(content[0].replace("\r\n", "\n").split("\n", -1));
        Map<Integer, List<Integer>> to = new TreeMap<>();
        Map<Integer, Integer> from = new TreeMap<>();
        int[] m = mapping[0] == null ? new int[0] : mapping[0];
        for (int i = 0; i + 1 < m.length; i += 2) {
            to.computeIfAbsent(m[i], k -> new ArrayList<>()).add(m[i + 1]);
            from.merge(m[i + 1], m[i], Math::min);
        }
        return new Text(lines, to, from);
    }

    private static final IResultSaver NO_SAVER = new IResultSaver() {
        @Override
        public void saveFolder(String path) {
        }

        @Override
        public void copyFile(String source, String path, String entryName) {
        }

        @Override
        public void saveClassFile(String path, String qualifiedName, String entryName, String content, int[] mapping) {
        }

        @Override
        public void createArchive(String path, String archiveName, Manifest manifest) {
        }

        @Override
        public void saveDirEntry(String path, String archiveName, String entryName) {
        }

        @Override
        public void copyEntry(String source, String path, String archiveName, String entry) {
        }

        @Override
        public void saveClassEntry(String path, String archiveName, String qualifiedName, String entryName,
                                   String content) {
        }

        @Override
        public void closeArchive(String path, String archiveName) {
        }
    };

    // ---------------------------------------------------------------- one method

    /**
     * Where a method is in the decompiled text.
     *
     * @param from first text line (1-based), its declaration
     * @param to   last text line, its closing brace
     */
    public record Span(int from, int to) {}

    /** The method's lines in the text, found by its line numbers (or by its name when it has none). */
    public static Span find(Text t, String className, ClassFile.Method m) {
        int first = Integer.MAX_VALUE;
        for (int l : m.lines()) {
            for (int d : t.toText().getOrDefault(l, List.of())) {
                first = Math.min(first, d);
            }
        }
        String name = declName(className, m);
        int decl = -1;
        if (first != Integer.MAX_VALUE) {
            int indent = indent(t.lines().get(first - 1));
            for (int i = first; i >= Math.max(1, first - 400); i--) {
                String s = t.lines().get(i - 1);
                if (indent(s) < indent && looksDeclared(s, name)) {
                    decl = i;
                    break;
                }
            }
            if (decl < 0) {
                // a lambda or a method with another name in the text: the nearest declaration above
                for (int i = first; i >= Math.max(1, first - 400); i--) {
                    String s = t.lines().get(i - 1);
                    if (indent(s) < indent && s.strip().endsWith("{") && s.contains("(") && !isStatement(s)) {
                        decl = i;
                        break;
                    }
                }
            }
        } else {
            for (int i = 1; i <= t.lines().size(); i++) {
                if (looksDeclared(t.lines().get(i - 1), name)) {
                    decl = i;
                    break;
                }
            }
        }
        if (decl < 0) {
            return null;
        }
        return new Span(decl, closing(t.lines(), decl));
    }

    private static String declName(String className, ClassFile.Method m) {
        if (m.name().equals("<init>")) {
            String s = className.substring(className.lastIndexOf('/') + 1);
            return s.substring(s.lastIndexOf('$') + 1);
        }
        if (m.name().equals("<clinit>")) {
            return "static";
        }
        String of = m.lambdaOf();
        return of != null ? of : m.name();
    }

    private static boolean looksDeclared(String line, String name) {
        String s = line.strip();
        if (name.equals("static")) {
            return s.equals("static {");
        }
        int i = s.indexOf(name + "(");
        if (i < 0) {
            return false;
        }
        boolean wordStart = i == 0 || !Character.isJavaIdentifierPart(s.charAt(i - 1)) && s.charAt(i - 1) != '.';
        return wordStart && !isStatement(s) && !s.startsWith("return ") && !s.contains(" = ") && !s.endsWith(";");
    }

    private static boolean isStatement(String line) {
        String s = line.strip();
        for (String k : new String[] {"if ", "if(", "for ", "for(", "while ", "while(", "switch ", "switch(", "try ",
                "try(", "catch ", "} catch", "} else", "else ", "synchronized ", "synchronized(", "do ", "return "}) {
            if (s.startsWith(k)) {
                return true;
            }
        }
        return s.startsWith("}") || s.contains("->") || s.startsWith("new ");
    }

    private static int indent(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    /** The line of the brace that closes the one opened on line {@code from} (or the line itself). */
    static int closing(List<String> lines, int from) {
        int depth = 0;
        boolean opened = false;
        for (int i = from; i <= lines.size(); i++) {
            String s = lines.get(i - 1);
            boolean str = false;
            char quote = 0;
            for (int k = 0; k < s.length(); k++) {
                char c = s.charAt(k);
                if (str) {
                    if (c == '\\') {
                        k++;
                    } else if (c == quote) {
                        str = false;
                    }
                } else if (c == '"' || c == '\'') {
                    str = true;
                    quote = c;
                } else if (c == '/' && k + 1 < s.length() && s.charAt(k + 1) == '/') {
                    break;
                } else if (c == '{') {
                    depth++;
                    opened = true;
                } else if (c == '}') {
                    depth--;
                    if (opened && depth == 0) {
                        return i;
                    }
                }
            }
            if (!opened && s.strip().endsWith(";")) {
                return i; // no body
            }
        }
        return lines.size();
    }

    /**
     * The method as text: each line with the source line it came from (when known), the line
     * {@code mark} (a source line) marked with {@code >>}; a long method shows its declaration and
     * up to {@code maxLines} lines around the mark.
     */
    public static String excerpt(Text t, Span span, int mark, int maxLines) {
        List<Integer> marked = t.toText().getOrDefault(mark, List.of());
        int from = span.from();
        int to = span.to();
        // annotations just above the declaration
        while (from > 1 && t.lines().get(from - 2).strip().startsWith("@")) {
            from--;
        }
        int width = 1;
        for (int i = from; i <= to; i++) {
            Integer o = t.fromText().get(i);
            if (o != null) {
                width = Math.max(width, String.valueOf(o).length());
            }
        }
        int winFrom = from;
        int winTo = to;
        if (to - from + 1 > maxLines) {
            int center = marked.isEmpty() ? from : marked.stream().filter(x -> x >= span.from() && x <= span.to())
                    .findFirst().orElse(marked.get(0));
            winFrom = Math.max(from, center - maxLines / 2);
            winTo = Math.min(to, winFrom + maxLines - 1);
            winFrom = Math.max(from, winTo - maxLines + 1);
        }
        int base = baseIndent(t.lines(), from, to);
        StringBuilder b = new StringBuilder();
        if (winFrom > from) {
            line(b, t, span.from(), marked, width, base);
            b.append("   ").append(" ".repeat(width)).append(" | …\n");
        }
        for (int i = winFrom; i <= winTo; i++) {
            line(b, t, i, marked, width, base);
        }
        if (winTo < to) {
            b.append("   ").append(" ".repeat(width)).append(" | …\n");
            line(b, t, to, marked, width, base);
        }
        return b.toString();
    }

    private static int baseIndent(List<String> lines, int from, int to) {
        int min = Integer.MAX_VALUE;
        for (int i = from; i <= to; i++) {
            String s = lines.get(i - 1);
            if (!s.isBlank()) {
                min = Math.min(min, indent(s));
            }
        }
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    private static void line(StringBuilder b, Text t, int i, List<Integer> marked, int width, int base) {
        Integer o = t.fromText().get(i);
        String s = t.lines().get(i - 1);
        b.append(marked.contains(i) ? ">> " : "   ")
                .append(String.format("%" + width + "s", o == null ? "" : o.toString())).append(" | ")
                .append(s.length() >= base ? s.substring(base) : s.strip()).append('\n');
    }
}
