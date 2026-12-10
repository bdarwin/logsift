package logsift.code;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * What the code tools need from a compiled Java class, read straight from its bytes: its name,
 * source file, and each method with its line numbers, the strings it uses (with their lines,
 * string concatenations as recipes), the methods it calls, and a fingerprint of its bytecode that
 * ignores line numbers and the constant pool's order. Nothing is loaded or run.
 */
public final class ClassFile {

    /** Where a string or call is in a method. */
    public enum StringKind {
        /** A constant ({@code ldc}). */
        CONSTANT,
        /** A string concatenation's recipe ({@code "order \1 failed"}, \1 where a value goes). */
        CONCAT
    }

    /** A string a method uses, and the line it's on (0: unknown). */
    public record Str(String text, StringKind kind, int line) {}

    /** A method a method calls ({@code owner} as {@code com/x/Y}), and the line of the call (0: unknown). */
    public record Call(String owner, String name, String descriptor, int line) {}

    /**
     * One method.
     *
     * @param lines       the source lines it has code on, sorted, no repeats (empty without line numbers)
     * @param fingerprint its bytecode with the constants it uses, without line numbers ("" for no code)
     */
    public record Method(String name, String descriptor, int access, int[] lines, List<Str> strings, List<Call> calls,
                         String fingerprint) {
        public int firstLine() {
            return lines.length == 0 ? 0 : lines[0];
        }

        public int lastLine() {
            return lines.length == 0 ? 0 : lines[lines.length - 1];
        }

        public boolean hasLine(int line) {
            return Arrays.binarySearch(lines, line) >= 0;
        }

        public boolean isSynthetic() {
            return (access & 0x1000) != 0;
        }

        /** A lambda's body ({@code lambda$process$0}): the method it is written in ({@code process}), or null. */
        public String lambdaOf() {
            if (!name.startsWith("lambda$")) {
                return null;
            }
            int end = name.lastIndexOf('$');
            return end > 7 ? name.substring(7, end) : null;
        }
    }

    private final String name;
    private final String superName;
    private final String sourceFile;
    private final int major;
    private final List<Method> methods;

    public ClassFile(String name, String superName, String sourceFile, int major, List<Method> methods) {
        this.name = name;
        this.superName = superName;
        this.sourceFile = sourceFile;
        this.major = major;
        this.methods = List.copyOf(methods);
    }

    /** {@code com/x/Orders$Line}. */
    public String name() {
        return name;
    }

    public String superName() {
        return superName;
    }

    /** {@code Orders.java}, or null when compiled without it. */
    public String sourceFile() {
        return sourceFile;
    }

    /** The class file version (65: Java 21). */
    public int major() {
        return major;
    }

    public List<Method> methods() {
        return methods;
    }

    /** "Java 21" for the class file version. */
    public static String javaVersion(int major) {
        return major >= 49 ? "Java " + (major - 44) : major >= 45 ? "Java 1." + (major - 44) : "?";
    }

    // ---------------------------------------------------------------- reading

    /** Reads a class file. */
    public static ClassFile read(byte[] b) throws IOException {
        try {
            return new Reader(b).read();
        } catch (RuntimeException e) {
            throw new IOException("not a class file we can read: " + e, e);
        }
    }

    private static final class Reader {
        private final byte[] b;
        private int p;
        private int[] cpOffset;
        private byte[] cpTag;
        private String[] utf;
        private int[][] bootstrap; // per bootstrap method: [method handle index, args…]

        Reader(byte[] b) {
            this.b = b;
        }

        private int u1() {
            return b[p++] & 0xff;
        }

        private int u2() {
            int v = ((b[p] & 0xff) << 8) | (b[p + 1] & 0xff);
            p += 2;
            return v;
        }

        private int u4() {
            int v = ((b[p] & 0xff) << 24) | ((b[p + 1] & 0xff) << 16) | ((b[p + 2] & 0xff) << 8) | (b[p + 3] & 0xff);
            p += 4;
            return v;
        }

        private int u2At(int at) {
            return ((b[at] & 0xff) << 8) | (b[at + 1] & 0xff);
        }

        private int s4At(int at) {
            return ((b[at] & 0xff) << 24) | ((b[at + 1] & 0xff) << 16) | ((b[at + 2] & 0xff) << 8) | (b[at + 3] & 0xff);
        }

        ClassFile read() throws IOException {
            if (b.length < 10 || u4() != 0xCAFEBABE) {
                throw new IOException("not a class file");
            }
            u2(); // minor
            int major = u2();
            int count = u2();
            cpOffset = new int[count];
            cpTag = new byte[count];
            utf = new String[count];
            for (int i = 1; i < count; i++) {
                int tag = u1();
                cpTag[i] = (byte) tag;
                cpOffset[i] = p;
                switch (tag) {
                    case 1 -> {
                        int len = u2();
                        utf[i] = modifiedUtf8(b, p, len);
                        p += len;
                    }
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> p += 4;
                    case 5, 6 -> {
                        p += 8;
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> p += 2;
                    case 15 -> p += 3;
                    default -> throw new IOException("unknown constant " + tag);
                }
            }
            u2(); // access
            String self = className(u2());
            int sup = u2();
            String superName = sup == 0 ? null : className(sup);
            int interfaces = u2();
            p += 2 * interfaces;
            int fields = u2();
            for (int i = 0; i < fields; i++) {
                p += 6;
                skipAttributes();
            }
            int methodCount = u2();
            int[] methodStart = new int[methodCount];
            for (int i = 0; i < methodCount; i++) {
                methodStart[i] = p;
                p += 6;
                skipAttributes();
            }
            String source = null;
            int attrs = u2();
            for (int i = 0; i < attrs; i++) {
                String an = utf[u2()];
                int len = u4();
                int end = p + len;
                if ("SourceFile".equals(an)) {
                    source = utf[u2At(p)];
                } else if ("BootstrapMethods".equals(an)) {
                    int n = u2();
                    bootstrap = new int[n][];
                    for (int k = 0; k < n; k++) {
                        int mh = u2();
                        int argc = u2();
                        int[] e = new int[argc + 1];
                        e[0] = mh;
                        for (int j = 0; j < argc; j++) {
                            e[j + 1] = u2();
                        }
                        bootstrap[k] = e;
                    }
                }
                p = end;
            }
            List<Method> methods = new ArrayList<>(methodCount);
            for (int start : methodStart) {
                p = start;
                methods.add(method());
            }
            return new ClassFile(self, superName, source, major, methods);
        }

        private void skipAttributes() {
            int n = u2();
            for (int i = 0; i < n; i++) {
                p += 2;
                int len = u4();
                p += len;
            }
        }

        private String className(int index) {
            return utf[u2At(cpOffset[index])];
        }

        private Method method() {
            int access = u2();
            String name = utf[u2()];
            String desc = utf[u2()];
            int attrs = u2();
            int codeAt = -1;
            int codeLen = 0;
            int[] lineTable = new int[0]; // pairs: start pc, line
            for (int i = 0; i < attrs; i++) {
                String an = utf[u2()];
                int len = u4();
                int end = p + len;
                if ("Code".equals(an)) {
                    p += 4; // max stack, max locals
                    codeLen = u4();
                    codeAt = p;
                    p += codeLen;
                    int handlers = u2();
                    p += 8 * handlers;
                    int ca = u2();
                    for (int k = 0; k < ca; k++) {
                        String cn = utf[u2()];
                        int clen = u4();
                        int cend = p + clen;
                        if ("LineNumberTable".equals(cn)) {
                            int n = u2();
                            int[] add = new int[n * 2];
                            for (int j = 0; j < n; j++) {
                                add[2 * j] = u2();
                                add[2 * j + 1] = u2();
                            }
                            int[] all = Arrays.copyOf(lineTable, lineTable.length + add.length);
                            System.arraycopy(add, 0, all, lineTable.length, add.length);
                            lineTable = all;
                        }
                        p = cend;
                    }
                }
                p = end;
            }
            int[] lines = Arrays.stream(pairsSecond(lineTable)).distinct().sorted().toArray();
            List<Str> strings = new ArrayList<>();
            List<Call> calls = new ArrayList<>();
            String fingerprint = codeAt < 0 ? "" : walk(codeAt, codeLen, lineTable, strings, calls);
            return new Method(name, desc, access, lines, strings, calls, fingerprint);
        }

        private static int[] pairsSecond(int[] pairs) {
            int[] out = new int[pairs.length / 2];
            for (int i = 0; i < out.length; i++) {
                out[i] = pairs[2 * i + 1];
            }
            return out;
        }

        /** The line of the instruction at {@code pc}: the table's entry with the greatest start at or before it. */
        private static int lineAt(int[] table, int pc) {
            int best = -1;
            int line = 0;
            for (int i = 0; i < table.length; i += 2) {
                if (table[i] <= pc && table[i] > best) {
                    best = table[i];
                    line = table[i + 1];
                }
            }
            return line;
        }

        /** Walks the code: strings and calls with their lines, and the fingerprint. */
        private String walk(int at, int len, int[] lineTable, List<Str> strings, List<Call> calls) {
            MessageDigest md;
            try {
                md = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
            int pc = 0;
            while (pc < len) {
                int op = b[at + pc] & 0xff;
                int size = size(at, pc, op);
                md.update((byte) op);
                switch (op) {
                    case 0x12, 0x13, 0x14 -> { // ldc, ldc_w, ldc2_w
                        int idx = op == 0x12 ? b[at + pc + 1] & 0xff : u2At(at + pc + 1);
                        String c = constant(idx);
                        digest(md, c);
                        if (cpTag[idx] == 8) {
                            strings.add(new Str(utf[u2At(cpOffset[idx])], StringKind.CONSTANT, lineAt(lineTable, pc)));
                        }
                    }
                    case 0xb2, 0xb3, 0xb4, 0xb5, 0xbb, 0xbd, 0xc0, 0xc1 -> // fields, new, anewarray, checkcast, instanceof
                            digest(md, constant(u2At(at + pc + 1)));
                    case 0xc5 -> {
                        digest(md, constant(u2At(at + pc + 1)));
                        md.update(b[at + pc + 3]);
                    }
                    case 0xb6, 0xb7, 0xb8, 0xb9 -> { // invoke virtual, special, static, interface
                        int ref = u2At(at + pc + 1);
                        String owner = className(u2At(cpOffset[ref]));
                        int nat = cpOffset[u2At(cpOffset[ref] + 2)];
                        String mn = utf[u2At(nat)];
                        String md2 = utf[u2At(nat + 2)];
                        digest(md, owner + "." + mn + md2);
                        calls.add(new Call(owner, mn, md2, lineAt(lineTable, pc)));
                    }
                    case 0xba -> { // invokedynamic
                        int ref = u2At(at + pc + 1);
                        int bsm = u2At(cpOffset[ref]);
                        int nat = cpOffset[u2At(cpOffset[ref] + 2)];
                        String mn = utf[u2At(nat)];
                        digest(md, "indy " + mn + utf[u2At(nat + 2)]);
                        if (bootstrap != null && bsm < bootstrap.length) {
                            int[] e = bootstrap[bsm];
                            for (int j = 1; j < e.length; j++) {
                                digest(md, constant(e[j]));
                            }
                            if (mn.equals("makeConcatWithConstants") && e.length > 1 && cpTag[e[1]] == 8) {
                                strings.add(new Str(utf[u2At(cpOffset[e[1]])], StringKind.CONCAT, lineAt(lineTable, pc)));
                            }
                        }
                    }
                    default -> {
                        for (int k = 1; k < size; k++) {
                            md.update(b[at + pc + k]);
                        }
                    }
                }
                pc += size;
            }
            return HexFormat.of().formatHex(md.digest(), 0, 12);
        }

        private static void digest(MessageDigest md, String s) {
            md.update(s.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
        }

        /** A constant as text, the same however the constant pool is ordered. */
        private String constant(int idx) {
            if (idx <= 0 || idx >= cpTag.length) {
                return "?";
            }
            int o = cpOffset[idx];
            return switch (cpTag[idx]) {
                case 1 -> utf[idx];
                case 3 -> "I" + s4At(o);
                case 4 -> "F" + Float.intBitsToFloat(s4At(o));
                case 5 -> "J" + (((long) s4At(o) << 32) | (s4At(o + 4) & 0xffffffffL));
                case 6 -> "D" + Double.longBitsToDouble(((long) s4At(o) << 32) | (s4At(o + 4) & 0xffffffffL));
                case 7 -> "C" + utf[u2At(o)];
                case 8 -> "S" + utf[u2At(o)];
                case 9, 10, 11 -> "R" + className(u2At(o)) + "." + constant(u2At(o + 2));
                case 12 -> utf[u2At(o)] + ":" + utf[u2At(o + 2)];
                case 15 -> "H" + (b[o] & 0xff) + constant(u2At(o + 1));
                case 16 -> "T" + utf[u2At(o)];
                case 17, 18 -> "Y" + constant(u2At(o + 2));
                default -> "?" + cpTag[idx];
            };
        }

        /** How long the instruction at {@code pc} is. */
        private int size(int at, int pc, int op) {
            if (op <= 0x0f) {
                return 1;
            }
            return switch (op) {
                case 0x10, 0x12, 0x15, 0x16, 0x17, 0x18, 0x19, 0x36, 0x37, 0x38, 0x39, 0x3a, 0xa9, 0xbc -> 2;
                case 0x11, 0x13, 0x14, 0x84, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xbb, 0xbd, 0xc0, 0xc1, 0xc6,
                     0xc7 -> 3;
                case 0xc5 -> 4;
                case 0xb9, 0xba, 0xc8, 0xc9 -> 5;
                case 0xc4 -> (b[at + pc + 1] & 0xff) == 0x84 ? 6 : 4;
                case 0xaa -> {
                    int q = (pc + 4) & ~3;
                    int low = s4At(at + q + 4);
                    int high = s4At(at + q + 8);
                    yield q - pc + 12 + 4 * (high - low + 1);
                }
                case 0xab -> {
                    int q = (pc + 4) & ~3;
                    int n = s4At(at + q + 4);
                    yield q - pc + 8 + 8 * n;
                }
                default -> {
                    if (op >= 0x99 && op <= 0xa8) {
                        yield 3;
                    }
                    yield 1;
                }
            };
        }
    }

    /** Java's modified UTF-8, as class files keep text. */
    static String modifiedUtf8(byte[] b, int at, int len) {
        char[] out = new char[len];
        int n = 0;
        int end = at + len;
        int i = at;
        while (i < end) {
            int c = b[i++] & 0xff;
            if (c < 0x80) {
                out[n++] = (char) c;
            } else if ((c & 0xe0) == 0xc0 && i < end) {
                out[n++] = (char) (((c & 0x1f) << 6) | (b[i++] & 0x3f));
            } else if ((c & 0xf0) == 0xe0 && i + 1 < end) {
                out[n++] = (char) (((c & 0x0f) << 12) | ((b[i] & 0x3f) << 6) | (b[i + 1] & 0x3f));
                i += 2;
            } else {
                out[n++] = '?';
            }
        }
        return new String(out, 0, n);
    }

    // ---------------------------------------------------------------- names

    /** {@code (Ljava/util/List;I)V} as {@code (List, int)}: parameters by their simple names. */
    public static String params(String descriptor) {
        return "(" + String.join(", ", paramTypes(descriptor).stream().map(ClassFile::simple).toList()) + ")";
    }

    /** The parameters' types, as Java writes them ({@code java.util.List}, {@code int[]}). */
    public static List<String> paramTypes(String descriptor) {
        List<String> out = new ArrayList<>();
        int i = descriptor.indexOf('(') + 1;
        while (i > 0 && i < descriptor.length() && descriptor.charAt(i) != ')') {
            int dims = 0;
            while (descriptor.charAt(i) == '[') {
                dims++;
                i++;
            }
            String t;
            char c = descriptor.charAt(i);
            if (c == 'L') {
                int end = descriptor.indexOf(';', i);
                t = descriptor.substring(i + 1, end).replace('/', '.');
                i = end + 1;
            } else {
                t = switch (c) {
                    case 'Z' -> "boolean";
                    case 'B' -> "byte";
                    case 'C' -> "char";
                    case 'S' -> "short";
                    case 'I' -> "int";
                    case 'J' -> "long";
                    case 'F' -> "float";
                    case 'D' -> "double";
                    default -> "void";
                };
                i++;
            }
            out.add(t + "[]".repeat(dims));
        }
        return out;
    }

    /** {@code java.util.Map$Entry[]} as {@code Entry[]}. */
    public static String simple(String type) {
        String t = type.substring(type.lastIndexOf('.') + 1);
        return t.substring(t.lastIndexOf('$') + 1);
    }

    /** {@code com/x/Orders$Line} as {@code com.x.Orders$Line}. */
    public static String dotted(String internal) {
        return internal.replace('/', '.');
    }

    /** {@code com/x/Orders$Line} as {@code Orders} (the class its source file is named after). */
    public static String outerSimple(String internal) {
        String s = internal.substring(internal.lastIndexOf('/') + 1);
        int d = s.indexOf('$');
        return d > 0 ? s.substring(0, d) : s;
    }
}
