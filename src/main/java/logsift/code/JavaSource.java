package logsift.code;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A Java source file read just enough to find its methods: each method's name, parameter types,
 * the lines it spans, the lines that have code, the strings it writes and the methods it calls.
 * Not a compiler: it finds methods by name and parameters, which is what a deployed class can be
 * matched by on another branch.
 */
public final class JavaSource {

    /** A token: an identifier or keyword, a string, or one character of punctuation. */
    private record Tok(String text, int line, boolean string) {}

    /**
     * A method (or constructor, or static block as {@code static}) in the file.
     *
     * @param classPath the classes it is in, outermost first ({@code Orders.Line}); "" parts for anonymous ones
     * @param params    the parameters' simple type names, as written (generics dropped)
     * @param from      the line of its name
     * @param to        the line of its closing brace
     * @param codeLines lines of its body with code on them
     * @param strings   the string literals in it (lambdas included, classes inside it not)
     * @param calls     names it calls, {@code new Foo} for constructors
     * @param words     every identifier in it
     */
    public record Method(List<String> classPath, String name, List<String> params, Set<String> typeVars, int from,
                         int to, Set<Integer> codeLines, Set<String> strings, Set<String> calls, Set<String> words) {}

    private final List<Tok> toks = new ArrayList<>();
    private final List<Method> methods = new ArrayList<>();
    private final List<String> lines;

    private JavaSource(String text) {
        lines = List.of(text.replace("\r\n", "\n").split("\n", -1));
        tokenize(text);
        scan();
    }

    public static JavaSource parse(String text) {
        return new JavaSource(text);
    }

    public List<Method> methods() {
        return methods;
    }

    /** The file's lines (1-based: line n is {@code lines().get(n - 1)}). */
    public List<String> lines() {
        return lines;
    }

    // ---------------------------------------------------------------- tokens

    private void tokenize(String s) {
        int line = 1;
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\n') {
                line++;
                i++;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                while (i < n && s.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                line += count(s, i, end);
                i = end;
            } else if (c == '"' && s.startsWith("\"\"\"", i)) {
                int end = s.indexOf("\"\"\"", i + 3);
                end = end < 0 ? n : end + 3;
                String body = s.substring(Math.min(n, i + 3), Math.max(i + 3, end - 3));
                toks.add(new Tok(textBlock(body), line, true));
                line += count(s, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                StringBuilder b = new StringBuilder();
                int k = i + 1;
                while (k < n && s.charAt(k) != c && s.charAt(k) != '\n') {
                    char x = s.charAt(k);
                    if (x == '\\' && k + 1 < n) {
                        k = unescape(s, k, b);
                    } else {
                        b.append(x);
                        k++;
                    }
                }
                if (c == '"') {
                    toks.add(new Tok(b.toString(), line, true));
                } else {
                    toks.add(new Tok("'", line, false));
                }
                i = Math.min(n, k + 1);
            } else if (Character.isJavaIdentifierStart(c)) {
                int k = i + 1;
                while (k < n && Character.isJavaIdentifierPart(s.charAt(k))) {
                    k++;
                }
                toks.add(new Tok(s.substring(i, k), line, false));
                i = k;
            } else if (Character.isDigit(c)) {
                int k = i + 1;
                while (k < n && (Character.isLetterOrDigit(s.charAt(k)) || s.charAt(k) == '.' || s.charAt(k) == '_')) {
                    k++;
                }
                toks.add(new Tok("0", line, false));
                i = k;
            } else if (c == '.' && s.startsWith("...", i)) {
                toks.add(new Tok("...", line, false));
                i += 3;
            } else if (c == ':' && i + 1 < n && s.charAt(i + 1) == ':') {
                toks.add(new Tok("::", line, false));
                i += 2;
            } else if (c == '-' && i + 1 < n && s.charAt(i + 1) == '>') {
                toks.add(new Tok("->", line, false));
                i += 2;
            } else {
                toks.add(new Tok(String.valueOf(c), line, false));
                i++;
            }
        }
    }

    private static int count(String s, int from, int to) {
        int c = 0;
        for (int i = from; i < to && i < s.length(); i++) {
            if (s.charAt(i) == '\n') {
                c++;
            }
        }
        return c;
    }

    private static int unescape(String s, int k, StringBuilder b) {
        char e = s.charAt(k + 1);
        switch (e) {
            case 'n' -> b.append('\n');
            case 't' -> b.append('\t');
            case 'r' -> b.append('\r');
            case 'b' -> b.append('\b');
            case 'f' -> b.append('\f');
            case 's' -> b.append(' ');
            case '0', '1', '2', '3', '4', '5', '6', '7' -> {
                int end = k + 1;
                while (end < s.length() && end < k + 4 && s.charAt(end) >= '0' && s.charAt(end) <= '7') {
                    end++;
                }
                b.append((char) Integer.parseInt(s.substring(k + 1, end), 8));
                return end;
            }
            case 'u' -> {
                int at = k + 1;
                while (at < s.length() && s.charAt(at) == 'u') {
                    at++;
                }
                if (at + 4 <= s.length()) {
                    try {
                        b.append((char) Integer.parseInt(s.substring(at, at + 4), 16));
                        return at + 4;
                    } catch (NumberFormatException ex) {
                        // as written
                    }
                }
                b.append('u');
            }
            default -> b.append(e);
        }
        return k + 2;
    }

    /** A text block's value, roughly: its lines without the common indentation. */
    private static String textBlock(String body) {
        String b = body.startsWith("\n") ? body.substring(1) : body;
        String[] ls = b.split("\n", -1);
        int min = Integer.MAX_VALUE;
        for (String l : ls) {
            if (!l.isBlank()) {
                int k = 0;
                while (k < l.length() && l.charAt(k) == ' ') {
                    k++;
                }
                min = Math.min(min, k);
            }
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ls.length; i++) {
            String l = ls[i];
            out.append(l.length() >= min && min != Integer.MAX_VALUE ? l.substring(min) : l.strip());
            if (i < ls.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- methods

    private static final Set<String> NOT_DECLARED = Set.of("if", "for", "while", "switch", "catch", "synchronized",
            "return", "throw", "else", "do", "try", "assert", "super", "this", "yield", "case", "new", "default");

    private static final Set<String> KEYWORDS = Set.of("if", "for", "while", "switch", "catch", "synchronized",
            "return", "throw", "else", "do", "try", "assert", "super", "this", "yield", "case", "new", "default",
            "class", "interface", "enum", "record", "public", "private", "protected", "static", "final", "abstract",
            "void", "int", "long", "short", "byte", "char", "boolean", "float", "double", "var", "null", "true", "false",
            "instanceof", "throws", "extends", "implements", "import", "package", "finally", "break", "continue",
            "native", "transient", "volatile", "strictfp", "sealed", "permits", "non");

    /** Where each brace block is: a class body (with its name, "" for anonymous) or another block. */
    private void scan() {
        int n = toks.size();
        int[] match = new int[n];
        java.util.Arrays.fill(match, -1);
        java.util.ArrayDeque<Integer> stack = new java.util.ArrayDeque<>();
        java.util.ArrayDeque<Integer> parens = new java.util.ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            Tok t = toks.get(i);
            if (t.string()) {
                continue;
            }
            switch (t.text()) {
                case "{" -> stack.push(i);
                case "}" -> {
                    if (!stack.isEmpty()) {
                        int o = stack.pop();
                        match[o] = i;
                        match[i] = o;
                    }
                }
                case "(" -> parens.push(i);
                case ")" -> {
                    if (!parens.isEmpty()) {
                        int o = parens.pop();
                        match[o] = i;
                        match[i] = o;
                    }
                }
                default -> {
                }
            }
        }
        // class bodies: name (or "") by the index of their {
        java.util.Map<Integer, String> classBody = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) {
            Tok t = toks.get(i);
            if (t.string()) {
                continue;
            }
            if (Set.of("class", "interface", "enum", "record").contains(t.text()) && i + 1 < n
                    && !(i > 0 && (is(i - 1, ".") || is(i - 1, "::"))) && ident(i + 1)) {
                int k = i + 2;
                while (k < n && !is(k, "{")) {
                    if (is(k, "(") && match[k] > k) {
                        k = match[k];
                    }
                    if (is(k, ";")) {
                        break;
                    }
                    k++;
                }
                if (k < n && is(k, "{")) {
                    classBody.put(k, toks.get(i + 1).text());
                }
            } else if (t.text().equals("{") && i > 0 && is(i - 1, ")") && match[i - 1] >= 0) {
                // new Foo(…) { … }: an anonymous class
                int open = match[i - 1];
                int k = open - 1;
                if (k >= 0 && is(k, ">")) {
                    k = skipBack(k);
                }
                while (k >= 2 && ident(k) && is(k - 1, ".") && ident(k - 2)) {
                    k -= 2;
                }
                if (k >= 1 && ident(k) && is(k - 1, "new")) {
                    classBody.put(i, "");
                }
            }
        }
        for (int i = 0; i < n; i++) {
            if (!ident(i) || NOT_DECLARED.contains(toks.get(i).text()) || i + 1 >= n || !is(i + 1, "(")) {
                continue;
            }
            if (i > 0 && (is(i - 1, ".") || is(i - 1, "@") || is(i - 1, "::"))) {
                continue;
            }
            int close = match[i + 1];
            if (close < 0) {
                continue;
            }
            int k = close + 1;
            if (k < n && is(k, "throws")) {
                k++;
                while (k < n && !is(k, "{") && !is(k, ";")) {
                    k++;
                }
            }
            if (k >= n || !is(k, "{") || match[k] < 0) {
                continue;
            }
            int body = enclosing(i, match);
            if (body < 0 || !classBody.containsKey(body)) {
                continue; // not directly in a class
            }
            methods.add(method(i, close, k, match[k], match, classBody));
        }
        // static blocks
        for (int i = 0; i + 1 < n; i++) {
            if (is(i, "static") && is(i + 1, "{") && match[i + 1] > 0) {
                int body = enclosing(i, match);
                if (body >= 0 && classBody.containsKey(body)) {
                    methods.add(method(i, i, i + 1, match[i + 1], match, classBody));
                }
            }
        }
    }

    private int skipBack(int k) {
        int depth = 0;
        for (int j = k; j >= 0; j--) {
            if (is(j, ">")) {
                depth++;
            } else if (is(j, "<")) {
                depth--;
                if (depth == 0) {
                    return j - 1;
                }
            }
        }
        return k;
    }

    /** The index of the { of the block {@code i} is in, or -1. */
    private int enclosing(int i, int[] match) {
        int depth = 0;
        for (int j = i - 1; j >= 0; j--) {
            Tok t = toks.get(j);
            if (t.string()) {
                continue;
            }
            if (t.text().equals("}")) {
                depth++;
            } else if (t.text().equals("{")) {
                if (depth == 0) {
                    return j;
                }
                depth--;
            }
        }
        return -1;
    }

    private Method method(int nameAt, int close, int open, int end, int[] match, java.util.Map<Integer, String> classBody) {
        List<String> path = new ArrayList<>();
        for (int b = enclosing(nameAt, match); b >= 0; b = enclosing(b, match)) {
            String c = classBody.get(b);
            if (c != null) {
                path.add(0, c);
            }
        }
        String name = toks.get(nameAt).text();
        List<String> params = new ArrayList<>();
        if (!name.equals("static") || close != nameAt) {
            params = params(nameAt + 2, close);
        } else {
            name = "static";
        }
        Set<String> typeVars = new HashSet<>();
        // <T, U extends X> before the return type
        for (int j = nameAt - 1; j >= 0 && j > nameAt - 40; j--) {
            if (is(j, ";") || is(j, "{") || is(j, "}")) {
                break;
            }
            if (is(j, "<") && j + 1 < toks.size() && ident(j + 1) && j > 0
                    && (is(j - 1, "public") || is(j - 1, "private") || is(j - 1, "protected") || is(j - 1, "static")
                    || is(j - 1, "final") || is(j - 1, ">") || is(j - 1, "synchronized") || is(j - 1, "abstract")
                    || is(j - 1, "default") || is(j - 1, ")"))) {
                typeVars.add(toks.get(j + 1).text());
            }
        }
        Set<Integer> code = new java.util.TreeSet<>();
        Set<String> strings = new LinkedHashSet<>();
        Set<String> calls = new LinkedHashSet<>();
        Set<String> words = new HashSet<>();
        for (int j = open + 1; j < end; j++) {
            if (classBody.containsKey(j) && match[j] > j) {
                j = match[j]; // a class inside: its code is its own
                continue;
            }
            Tok t = toks.get(j);
            code.add(t.line()); // a brace too: the compiler gives some (a loop's end, a finally) a line
            if (t.string()) {
                strings.add(t.text());
            } else if (ident(j)) {
                words.add(t.text());
                if (j + 1 < end && is(j + 1, "(") && !KEYWORDS.contains(t.text())) {
                    if (madeWithNew(j)) {
                        calls.add("new " + t.text());
                    } else if (!(j > 0 && is(j - 1, "::"))) {
                        calls.add(t.text());
                    }
                }
            }
        }
        return new Method(List.copyOf(path), name, List.copyOf(params), typeVars, toks.get(nameAt).line(),
                toks.get(end).line(), code, strings, calls, words);
    }

    /** Whether the name at {@code j} follows {@code new}, as {@code new Foo(} or {@code new com.x.Foo(}. */
    private boolean madeWithNew(int j) {
        int k = j - 1;
        while (k >= 1 && is(k, ".") && ident(k - 1)) {
            k -= 2;
        }
        return k >= 0 && is(k, "new");
    }

    /** The simple type names of the parameters between {@code from} and {@code close}. */
    private List<String> params(int from, int close) {
        List<String> out = new ArrayList<>();
        List<Tok> cur = new ArrayList<>();
        int depth = 0;
        for (int j = from; j <= close; j++) {
            Tok t = toks.get(j);
            String s = t.text();
            boolean end = j == close;
            if (!t.string() && (s.equals("<") || s.equals("(") || s.equals("["))) {
                depth++;
            } else if (!t.string() && (s.equals(">") || (s.equals(")") && !end) || s.equals("]"))) {
                depth--;
            }
            if (end || (depth == 0 && s.equals(",") && !t.string())) {
                if (!cur.isEmpty()) {
                    out.add(paramType(cur));
                }
                cur = new ArrayList<>();
            } else {
                cur.add(t);
            }
        }
        return out;
    }

    /** "final @NotNull Map<String, List<X>> items[]" as "Map[]". */
    private static String paramType(List<Tok> p) {
        List<String> s = new ArrayList<>();
        int depth = 0;
        for (int i = 0; i < p.size(); i++) {
            String t = p.get(i).text();
            if (t.equals("@")) {
                i++; // the annotation's name
                while (i + 2 < p.size() && p.get(i + 1).text().equals(".")) {
                    i += 2;
                }
                if (i + 1 < p.size() && p.get(i + 1).text().equals("(")) {
                    int d = 0;
                    for (i = i + 1; i < p.size(); i++) {
                        if (p.get(i).text().equals("(")) {
                            d++;
                        } else if (p.get(i).text().equals(")") && --d == 0) {
                            break;
                        }
                    }
                }
                continue;
            }
            if (t.equals("<")) {
                depth++;
                continue;
            }
            if (t.equals(">")) {
                depth--;
                continue;
            }
            if (depth > 0 || t.equals("final")) {
                continue;
            }
            s.add(t);
        }
        // the last identifier is the name; dims may follow it
        int dims = 0;
        while (!s.isEmpty() && (s.get(s.size() - 1).equals("]") || s.get(s.size() - 1).equals("["))) {
            if (s.get(s.size() - 1).equals("]")) {
                dims++;
            }
            s.remove(s.size() - 1);
        }
        if (!s.isEmpty()) {
            s.remove(s.size() - 1); // the name
        }
        StringBuilder type = new StringBuilder();
        String last = "";
        for (String t : s) {
            if (t.equals("[")) {
                continue;
            }
            if (t.equals("]")) {
                dims++;
            } else if (t.equals("...")) {
                dims++;
            } else if (!t.equals(".")) {
                last = t;
            }
        }
        type.append(last).append("[]".repeat(dims));
        return type.toString();
    }

    private boolean is(int i, String text) {
        Tok t = toks.get(i);
        return !t.string() && t.text().equals(text);
    }

    private boolean ident(int i) {
        Tok t = toks.get(i);
        return !t.string() && !t.text().isEmpty() && Character.isJavaIdentifierStart(t.text().charAt(0));
    }

    // ---------------------------------------------------------------- matching a deployed method

    /**
     * The method that a deployed one ({@code internal} class, method name and descriptor) is, or
     * null: matched by its classes, name and parameter types; a lambda's body by the method it is
     * written in; when the types can't tell, by name alone if only one has it.
     */
    public Method find(String internal, String name, String descriptor) {
        List<String> path = classPath(internal);
        String want;
        if (name.equals("<init>")) {
            want = path.isEmpty() ? "" : path.get(path.size() - 1);
        } else if (name.equals("<clinit>")) {
            want = "static";
        } else if (name.startsWith("lambda$") && name.lastIndexOf('$') > 7) {
            want = name.substring(7, name.lastIndexOf('$'));
            if (want.equals("new")) {
                want = path.isEmpty() ? "" : path.get(path.size() - 1);
            } else if (want.equals("static")) {
                want = "static";
            }
        } else {
            want = name;
        }
        List<String> types = ClassFile.paramTypes(descriptor).stream().map(ClassFile::simple).toList();
        boolean lambda = name.startsWith("lambda$");
        List<Method> named = new ArrayList<>();
        for (Method m : methods) {
            if (m.name().equals(want) && samePath(m.classPath(), path)) {
                named.add(m);
            }
        }
        if (named.isEmpty() && path.stream().anyMatch(p -> p.matches("\\d+"))) {
            for (Method m : methods) { // in an anonymous class: by name anywhere in the file
                if (m.name().equals(want)) {
                    named.add(m);
                }
            }
        }
        if (lambda || want.equals("static")) {
            return named.size() == 1 ? named.get(0) : named.isEmpty() ? null : named.get(0);
        }
        for (Method m : named) {
            if (sameTypes(m, types, name.equals("<init>"))) {
                return m;
            }
        }
        return named.size() == 1 && (named.get(0).params().size() == types.size() || name.equals("<init>"))
                ? named.get(0) : null;
    }

    /** {@code com/x/Orders$Line$1} as [Orders, Line, 1]. */
    static List<String> classPath(String internal) {
        String s = internal.substring(internal.lastIndexOf('/') + 1);
        return List.of(s.split("\\$"));
    }

    private static boolean samePath(List<String> source, List<String> deployed) {
        if (source.size() != deployed.size()) {
            return false;
        }
        for (int i = 0; i < source.size(); i++) {
            if (!source.get(i).equals(deployed.get(i)) && !(source.get(i).isEmpty() && deployed.get(i).matches("\\d+"))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameTypes(Method m, List<String> deployed, boolean constructor) {
        List<String> src = m.params();
        List<String> dep = deployed;
        if (constructor && dep.size() > src.size()) {
            // an inner class's outer instance, an enum's name and number: added by the compiler
            dep = dep.subList(dep.size() - src.size(), dep.size());
        }
        if (src.size() != dep.size()) {
            return false;
        }
        for (int i = 0; i < src.size(); i++) {
            String s = src.get(i);
            String d = dep.get(i);
            String base = s.replace("[]", "");
            if (s.equals(d)) {
                continue;
            }
            if (m.typeVars().contains(base) || (base.length() <= 2 && base.equals(base.toUpperCase(java.util.Locale.ROOT))
                    && Character.isLetter(base.charAt(0)))) {
                continue; // a type variable: erased to its bound
            }
            return false;
        }
        return true;
    }
}
