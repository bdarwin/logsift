package logsift.code;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * The program's own classes, read once: for each, where it is, its source file and its methods
 * (lines, strings, calls, bytecode fingerprint). Kept in Logsift's cache folder by what the jar
 * is (its size, time and a hash), so the same jar is read once; libraries are not indexed, only
 * looked through for their names and versions when asked.
 */
public final class CodeIndex {

    /** One class: its name ({@code com/x/Orders}), where it is, and what was read from it. */
    public record Cls(String name, String where, ClassFile file) {}

    private static final int MAGIC = 0x4c53_4349; // LSCI
    private static final int VERSION = 1;
    /** How many indexes the cache keeps (the oldest go first). */
    static final int KEEP = 24;

    private final Map<String, Cls> classes;
    private final boolean fromCache;

    private CodeIndex(Map<String, Cls> classes, boolean fromCache) {
        this.classes = classes;
        this.fromCache = fromCache;
    }

    public Cls get(String internal) {
        return classes.get(internal);
    }

    public Collection<Cls> all() {
        return classes.values();
    }

    public int size() {
        return classes.size();
    }

    /** Whether it came from the cache (the jar was read before). */
    public boolean fromCache() {
        return fromCache;
    }

    /** Reads the program's own classes. */
    public static CodeIndex build(Deployed d, BooleanSupplier stop) throws IOException, InterruptedException {
        Map<String, Cls> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : d.appClasses().entrySet()) {
            if (stop != null && stop.getAsBoolean()) {
                throw new InterruptedException();
            }
            Deployed.Found f = d.find(e.getKey(), false);
            if (f == null) {
                continue;
            }
            try {
                ClassFile c = ClassFile.read(f.bytes());
                out.put(c.name(), new Cls(c.name(), f.where(), c));
            } catch (IOException ex) {
                // a damaged or odd class: the others still count
            }
        }
        return new CodeIndex(out, false);
    }

    /**
     * The index of {@code d}: from the cache in {@code cacheDir} when the same jar was read
     * before, else read and stored there (and the libraries' names and versions with it, once
     * looked through).
     */
    public static CodeIndex load(Deployed d, Path cacheDir, BooleanSupplier stop) throws IOException, InterruptedException {
        Path f = cacheDir == null ? null : cacheDir.resolve(d.key() + ".idx");
        if (f != null && Files.isRegularFile(f)) {
            try {
                CodeIndex i = read(f, d);
                touch(f);
                return i;
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(f); // our own cache file, unreadable: read the jar again
            }
        }
        CodeIndex i = build(d, stop);
        if (f != null) {
            save(i, d, f);
        }
        return i;
    }

    /** Stores the libraries' names and versions with the index, once they were looked through. */
    public static void saveLibraries(CodeIndex i, Deployed d, Path cacheDir) throws IOException {
        if (cacheDir != null) {
            save(i, d, cacheDir.resolve(d.key() + ".idx"));
        }
    }

    private static void touch(Path f) {
        try {
            Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException e) {
            // only for keeping the most used
        }
    }

    private static void save(CodeIndex i, Deployed d, Path f) throws IOException {
        Files.createDirectories(f.getParent());
        Path tmp = Files.createTempFile(f.getParent(), "index-", ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(i.classes.size());
            for (Cls c : i.classes.values()) {
                ClassFile cf = c.file();
                out.writeUTF(cf.name());
                out.writeUTF(c.where());
                out.writeUTF(cf.superName() == null ? "" : cf.superName());
                out.writeUTF(cf.sourceFile() == null ? "" : cf.sourceFile());
                out.writeShort(cf.major());
                out.writeInt(cf.methods().size());
                for (ClassFile.Method m : cf.methods()) {
                    out.writeUTF(m.name());
                    out.writeUTF(m.descriptor());
                    out.writeInt(m.access());
                    out.writeInt(m.lines().length);
                    for (int l : m.lines()) {
                        out.writeInt(l);
                    }
                    out.writeInt(m.strings().size());
                    for (ClassFile.Str s : m.strings()) {
                        writeLong(out, s.text());
                        out.writeByte(s.kind().ordinal());
                        out.writeInt(s.line());
                    }
                    out.writeInt(m.calls().size());
                    for (ClassFile.Call c2 : m.calls()) {
                        out.writeUTF(c2.owner());
                        out.writeUTF(c2.name());
                        out.writeUTF(c2.descriptor());
                        out.writeInt(c2.line());
                    }
                    out.writeUTF(m.fingerprint());
                }
            }
            boolean libs = d.librariesScanned();
            out.writeBoolean(libs);
            if (libs) {
                List<Deployed.Library> l = d.libraries();
                out.writeInt(l.size());
                for (Deployed.Library x : l) {
                    out.writeUTF(x.file());
                    out.writeUTF(x.name());
                    out.writeUTF(x.version());
                    out.writeUTF(x.location());
                }
                Map<String, Integer> idx = d.libraryIndex();
                out.writeInt(idx.size());
                for (Map.Entry<String, Integer> e : idx.entrySet()) {
                    out.writeUTF(e.getKey());
                    out.writeShort(e.getValue());
                }
            }
        }
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        trim(f.getParent());
    }

    /** A string of any length (writeUTF takes at most 64 KB). */
    private static void writeLong(DataOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    private static String readLong(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 1 << 24) {
            throw new IOException("damaged index");
        }
        return new String(in.readNBytes(n), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static CodeIndex read(Path f, Deployed d) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(f)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) {
                throw new IOException("another index version");
            }
            int n = in.readInt();
            Map<String, Cls> out = new LinkedHashMap<>();
            for (int i = 0; i < n; i++) {
                String name = in.readUTF();
                String where = in.readUTF();
                String sup = in.readUTF();
                String src = in.readUTF();
                int major = in.readShort();
                int mc = in.readInt();
                List<ClassFile.Method> methods = new ArrayList<>(mc);
                for (int k = 0; k < mc; k++) {
                    String mn = in.readUTF();
                    String desc = in.readUTF();
                    int access = in.readInt();
                    int[] lines = new int[in.readInt()];
                    for (int j = 0; j < lines.length; j++) {
                        lines[j] = in.readInt();
                    }
                    int sc = in.readInt();
                    List<ClassFile.Str> strings = new ArrayList<>(sc);
                    for (int j = 0; j < sc; j++) {
                        String text = readLong(in);
                        ClassFile.StringKind kind = ClassFile.StringKind.values()[in.readByte()];
                        strings.add(new ClassFile.Str(text, kind, in.readInt()));
                    }
                    int cc = in.readInt();
                    List<ClassFile.Call> calls = new ArrayList<>(cc);
                    for (int j = 0; j < cc; j++) {
                        calls.add(new ClassFile.Call(in.readUTF(), in.readUTF(), in.readUTF(), in.readInt()));
                    }
                    methods.add(new ClassFile.Method(mn, desc, access, lines, strings, calls, in.readUTF()));
                }
                out.put(name, new Cls(name, where, new ClassFile(name, sup.isEmpty() ? null : sup,
                        src.isEmpty() ? null : src, major, methods)));
            }
            if (in.readBoolean()) {
                int ln = in.readInt();
                List<Deployed.Library> libs = new ArrayList<>(ln);
                for (int i = 0; i < ln; i++) {
                    libs.add(new Deployed.Library(in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF()));
                }
                int cn = in.readInt();
                Map<String, Integer> idx = new java.util.HashMap<>(cn * 2);
                for (int i = 0; i < cn; i++) {
                    idx.put(in.readUTF(), (int) in.readShort());
                }
                if (libs.size() == d.libraryCount()) {
                    d.restoreLibraries(idx, libs);
                }
            }
            return new CodeIndex(out, true);
        }
    }

    /** Keeps the {@link #KEEP} most recently used indexes in Logsift's own cache folder. */
    private static void trim(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> all = s.filter(p -> p.getFileName().toString().endsWith(".idx"))
                    .sorted(Comparator.comparingLong(CodeIndex::mtime).reversed()).toList();
            for (int i = KEEP; i < all.size(); i++) {
                Files.deleteIfExists(all.get(i));
            }
        } catch (IOException e) {
            // a cache: trimmed next time
        }
    }

    private static long mtime(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- looking up

    /** The methods named {@code name} in a class ({@code <init>} for constructors). */
    public static List<ClassFile.Method> methods(ClassFile c, String name) {
        return c.methods().stream().filter(m -> m.name().equals(name)).toList();
    }

    /**
     * The method of a class that has code on {@code line}, preferring one named {@code name}
     * (a lambda's body counts as the method it is written in).
     */
    public static ClassFile.Method methodAt(ClassFile c, String name, int line) {
        ClassFile.Method best = null;
        for (ClassFile.Method m : c.methods()) {
            if (line > 0 && !m.hasLine(line)) {
                continue;
            }
            boolean named = m.name().equals(name);
            if (named) {
                return m;
            }
            if (best == null && (name == null || name.equals(m.lambdaOf()))) {
                best = m;
            }
        }
        if (best == null && line > 0) {
            for (ClassFile.Method m : c.methods()) {
                if (m.name().equals(name) && m.lines().length > 0 && line >= m.firstLine() - 1 && line <= m.lastLine()) {
                    return m;
                }
            }
        }
        return best;
    }
}
