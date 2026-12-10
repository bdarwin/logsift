package logsift.code;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A deployed Java program, read where it is: a Spring Boot jar (its classes in BOOT-INF/classes,
 * its libraries as jars inside it in BOOT-INF/lib), a web application (WEB-INF), a plain jar with
 * its libraries beside it (lib/, or its manifest's Class-Path), a folder of jars, or a running
 * JVM's class path. The jar is the version: no commit or sources jar is needed. Jars inside the
 * jar are read in memory, never unpacked to disk; nothing is changed.
 */
public final class Deployed implements AutoCloseable {

    /** How the program is packed. */
    public enum Layout {
        SPRING_BOOT("Spring Boot jar"), WAR("web application (WAR)"), JAR("jar"), FOLDER("folder"),
        CLASSPATH("class path");

        private final String words;

        Layout(String words) {
            this.words = words;
        }

        public String words() {
            return words;
        }
    }

    /** Somewhere classes are: a folder in the jar, a jar in the jar, a jar or folder on disk. */
    abstract static class Unit {
        /** For people: "BOOT-INF/classes", "BOOT-INF/lib/foo-1.2.jar", "/opt/app/lib/foo.jar". */
        final String label;
        private List<String> entries;

        Unit(String label) {
            this.label = label;
        }

        abstract List<String> list() throws IOException;

        /** An entry's bytes, or null. */
        abstract byte[] read(String entry) throws IOException;

        synchronized List<String> entries() throws IOException {
            if (entries == null) {
                entries = List.copyOf(list());
            }
            return entries;
        }

        void release() {
        }
    }

    /**
     * A library of the program.
     *
     * @param file     its jar's name ({@code spring-core-6.1.2.jar})
     * @param name     {@code group:artifact} when the jar says, else the name from the file
     * @param version  its version (from the jar's pom.properties, manifest or name), or ""
     * @param location where it is ({@code BOOT-INF/lib/spring-core-6.1.2.jar}, a path)
     */
    public record Library(String file, String name, String version, String location) {}

    private final Path path;
    private final Layout layout;
    private String label;
    private final Manifest manifest;
    private final List<Unit> app;
    private final List<Unit> libs;
    private final List<ZipFile> zips;
    private final Map<String, String> buildInfo = new LinkedHashMap<>();
    private Map<String, Integer> libraryOfClass;
    private final Map<Integer, Library> scanned = new LinkedHashMap<>();

    private Deployed(Path path, Layout layout, String label, Manifest manifest, List<Unit> app, List<Unit> libs,
                     List<ZipFile> zips) {
        this.path = path;
        this.layout = layout;
        this.label = label;
        this.manifest = manifest;
        this.app = app;
        this.libs = libs;
        this.zips = zips;
    }

    /** The jar, WAR or folder (for a class path: its first entry). */
    public Path path() {
        return path;
    }

    public Layout layout() {
        return layout;
    }

    /** For people: "orders.jar", "/opt/orders (folder)". */
    public String label() {
        return label;
    }

    /** Names it otherwise for people ("orders.jar from prod-7"). */
    public Deployed labelled(String l) {
        label = l;
        return this;
    }

    // ---------------------------------------------------------------- opening

    /** Opens a jar, WAR or folder. */
    public static Deployed open(Path p) throws IOException {
        Path abs = p.toAbsolutePath().normalize();
        if (Files.isDirectory(abs)) {
            return folder(abs);
        }
        ZipFile z;
        try {
            z = new ZipFile(abs.toFile());
        } catch (IOException e) {
            throw new IOException(abs.getFileName() + " isn't a jar or WAR (" + e.getMessage() + ")", e);
        }
        try {
            return jar(abs, z);
        } catch (IOException | RuntimeException e) {
            z.close();
            throw e;
        }
    }

    /**
     * A running JVM's class path (as it said, read on this computer): one jar is opened as {@link
     * #open} does; several are the program's jars and folders, those in a lib folder its libraries.
     */
    public static Deployed classpath(List<Path> entries) throws IOException {
        List<Path> there = entries.stream().map(e -> e.toAbsolutePath().normalize()).filter(Files::exists).toList();
        if (there.isEmpty()) {
            throw new IOException("none of the class path's jars is on this computer");
        }
        if (there.size() == 1) {
            return open(there.get(0));
        }
        List<Unit> app = new ArrayList<>();
        List<Unit> libs = new ArrayList<>();
        List<ZipFile> zips = new ArrayList<>();
        try {
            for (Path e : there) {
                String parent = e.getParent() == null || e.getParent().getFileName() == null ? ""
                        : e.getParent().getFileName().toString().toLowerCase(Locale.ROOT);
                if (Files.isDirectory(e)) {
                    app.add(new DirUnit(e));
                } else if (parent.equals("lib") || parent.equals("libs") || parent.equals("lib-provided")) {
                    libs.add(new FileJarUnit(e));
                } else {
                    app.add(new FileJarUnit(e));
                }
            }
            if (app.isEmpty()) {
                app.add(libs.remove(0));
            }
            Manifest m = null;
            if (app.get(0) instanceof FileJarUnit f) {
                m = manifestOf(f.read("META-INF/MANIFEST.MF"));
            }
            Deployed d = new Deployed(there.get(0), Layout.CLASSPATH, "the class path (" + there.size() + " entries)", m,
                    app, libs, zips);
            d.readBuildInfo();
            return d;
        } catch (IOException | RuntimeException ex) {
            app.forEach(Unit::release);
            libs.forEach(Unit::release);
            throw ex;
        }
    }

    private static Deployed jar(Path abs, ZipFile z) throws IOException {
        Manifest m = manifestOf(readEntry(z, "META-INF/MANIFEST.MF"));
        boolean boot = z.getEntry("BOOT-INF/classes/") != null || z.getEntry("BOOT-INF/lib/") != null
                || has(z, "BOOT-INF/");
        boolean war = !boot && (z.getEntry("WEB-INF/") != null || has(z, "WEB-INF/"));
        List<Unit> app = new ArrayList<>();
        List<Unit> libs = new ArrayList<>();
        String name = abs.getFileName().toString();
        Layout layout;
        if (boot || war) {
            String root = boot ? "BOOT-INF/" : "WEB-INF/";
            layout = boot ? Layout.SPRING_BOOT : Layout.WAR;
            app.add(new ZipDirUnit(z, root + "classes/", name));
            List<String> nested = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                String n = en.nextElement().getName();
                if (n.startsWith(root) && n.endsWith(".jar") && n.indexOf('/', root.length()) > 0
                        && n.lastIndexOf('/') == n.indexOf('/', root.length())) {
                    nested.add(n);
                }
            }
            for (String n : nested) {
                libs.add(new NestedJarUnit(z, n, name));
            }
        } else {
            layout = Layout.JAR;
            app.add(new ZipDirUnit(z, "", name));
            Path dir = abs.getParent();
            java.util.Set<Path> seen = new java.util.LinkedHashSet<>();
            String cp = m == null ? null : m.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
            if (cp != null && dir != null) {
                for (String s : cp.trim().split("\\s+")) {
                    if (s.endsWith(".jar") && !s.contains(":")) {
                        Path lib = dir.resolve(s).normalize();
                        if (Files.isRegularFile(lib)) {
                            seen.add(lib);
                        }
                    }
                }
            }
            if (dir != null) {
                for (String folder : new String[] {"lib", "libs"}) {
                    seen.addAll(jarsIn(dir.resolve(folder)));
                }
            }
            for (Path lib : seen) {
                libs.add(new FileJarUnit(lib));
            }
        }
        List<ZipFile> zips = new ArrayList<>();
        zips.add(z);
        Deployed d = new Deployed(abs, layout, name, m, app, libs, zips);
        d.readBuildInfo();
        return d;
    }

    private static Deployed folder(Path dir) throws IOException {
        List<Unit> app = new ArrayList<>();
        List<Unit> libs = new ArrayList<>();
        for (String root : new String[] {"BOOT-INF", "WEB-INF"}) {
            if (Files.isDirectory(dir.resolve(root))) {
                // a Spring Boot jar or a WAR unpacked
                if (Files.isDirectory(dir.resolve(root).resolve("classes"))) {
                    app.add(new DirUnit(dir.resolve(root).resolve("classes")));
                }
                for (Path j : jarsIn(dir.resolve(root).resolve("lib"))) {
                    libs.add(new FileJarUnit(j));
                }
                Manifest m = Files.isRegularFile(dir.resolve("META-INF/MANIFEST.MF"))
                        ? manifestOf(Files.readAllBytes(dir.resolve("META-INF/MANIFEST.MF"))) : null;
                Deployed d = new Deployed(dir, Layout.FOLDER, dir + " (folder)", m, app, libs, new ArrayList<>());
                d.readBuildInfo();
                return d;
            }
        }
        List<Path> top = jarsIn(dir);
        for (Path j : top) {
            app.add(new FileJarUnit(j));
        }
        for (String folder : new String[] {"lib", "libs"}) {
            for (Path j : jarsIn(dir.resolve(folder))) {
                libs.add(new FileJarUnit(j));
            }
        }
        if (app.isEmpty()) {
            boolean classes;
            try (Stream<Path> s = Files.walk(dir, 12)) {
                classes = s.anyMatch(f -> f.toString().endsWith(".class"));
            }
            if (!classes) {
                throw new IOException("no jars or classes in " + dir);
            }
            app.add(new DirUnit(dir)); // compiled classes
        }
        Manifest m = null;
        if (app.get(0) instanceof FileJarUnit f) {
            m = manifestOf(f.read("META-INF/MANIFEST.MF"));
        }
        Deployed d = new Deployed(dir, Layout.FOLDER, dir + " (folder)", m, app, libs, new ArrayList<>());
        d.readBuildInfo();
        return d;
    }

    private static boolean has(ZipFile z, String prefix) {
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            if (en.nextElement().getName().startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static List<Path> jarsIn(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(f -> f.getFileName().toString().endsWith(".jar") && Files.isRegularFile(f)).sorted().toList();
        }
    }

    private static Manifest manifestOf(byte[] b) {
        if (b == null) {
            return null;
        }
        try {
            return new Manifest(new ByteArrayInputStream(b));
        } catch (IOException e) {
            return null;
        }
    }

    static byte[] readEntry(ZipFile z, String name) throws IOException {
        ZipEntry e = z.getEntry(name);
        if (e == null || e.isDirectory()) {
            return null;
        }
        try (InputStream in = z.getInputStream(e)) {
            return in.readAllBytes();
        }
    }

    // ---------------------------------------------------------------- units

    /** A folder inside a jar on disk ("" for the jar's root). */
    static final class ZipDirUnit extends Unit {
        private final ZipFile z;
        private final String prefix;

        ZipDirUnit(ZipFile z, String prefix, String jarName) {
            super(prefix.isEmpty() ? jarName : jarName + "!" + prefix.substring(0, prefix.length() - 1));
            this.z = z;
            this.prefix = prefix;
        }

        @Override
        List<String> list() {
            List<String> out = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!e.isDirectory() && n.startsWith(prefix)) {
                    String rel = n.substring(prefix.length());
                    if (prefix.isEmpty() && (rel.startsWith("BOOT-INF/") || rel.startsWith("WEB-INF/"))) {
                        continue;
                    }
                    out.add(rel);
                }
            }
            return out;
        }

        @Override
        byte[] read(String entry) throws IOException {
            return readEntry(z, prefix + entry);
        }
    }

    /** A jar inside a jar: read into memory when first needed. */
    static final class NestedJarUnit extends Unit {
        private final ZipFile z;
        final String entry;
        private ZipBytes zip;

        NestedJarUnit(ZipFile z, String entry, String jarName) {
            super(jarName + "!" + entry);
            this.z = z;
            this.entry = entry;
        }

        private synchronized ZipBytes zip() throws IOException {
            if (zip == null) {
                byte[] b = readEntry(z, entry);
                if (b == null) {
                    throw new IOException("no " + entry);
                }
                zip = new ZipBytes(b);
            }
            return zip;
        }

        @Override
        List<String> list() throws IOException {
            return zip().names().stream().filter(n -> !n.endsWith("/")).toList();
        }

        @Override
        byte[] read(String e) throws IOException {
            return zip().read(e);
        }

        /** Frees the jar's bytes (read again when needed). */
        @Override
        synchronized void release() {
            zip = null;
        }
    }

    /** A jar on disk (beside the program, or on a class path). */
    static final class FileJarUnit extends Unit {
        final Path file;
        private ZipFile z;

        FileJarUnit(Path file) {
            super(file.toString());
            this.file = file;
        }

        private synchronized ZipFile zip() throws IOException {
            if (z == null) {
                z = new ZipFile(file.toFile());
            }
            return z;
        }

        @Override
        List<String> list() throws IOException {
            List<String> out = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> en = zip().entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                if (!e.isDirectory()) {
                    out.add(e.getName());
                }
            }
            return out;
        }

        @Override
        byte[] read(String entry) throws IOException {
            return readEntry(zip(), entry);
        }

        @Override
        synchronized void release() {
            if (z != null) {
                try {
                    z.close();
                } catch (IOException e) {
                    // closing a jar we only read
                }
                z = null;
            }
        }
    }

    /** A folder of compiled classes on disk. */
    static final class DirUnit extends Unit {
        private final Path dir;

        DirUnit(Path dir) {
            super(dir.toString());
            this.dir = dir;
        }

        @Override
        List<String> list() throws IOException {
            try (Stream<Path> s = Files.walk(dir, 32)) {
                return s.filter(Files::isRegularFile).map(f -> dir.relativize(f).toString().replace('\\', '/')).sorted()
                        .toList();
            }
        }

        @Override
        byte[] read(String entry) throws IOException {
            Path f = dir.resolve(entry).normalize();
            return f.startsWith(dir) && Files.isRegularFile(f) ? Files.readAllBytes(f) : null;
        }
    }

    // ---------------------------------------------------------------- what it holds

    /** The program's own classes (not its libraries), as {@code com/x/Orders}, with where each is. */
    public Map<String, String> appClasses() throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (Unit u : app) {
            for (String e : u.entries()) {
                if (isClass(e)) {
                    out.putIfAbsent(e.substring(0, e.length() - 6), u.label);
                }
            }
        }
        return out;
    }

    private static boolean isClass(String entry) {
        return entry.endsWith(".class") && !entry.startsWith("META-INF/") && !entry.endsWith("module-info.class")
                && !entry.endsWith("package-info.class");
    }

    /** A class found in the program. */
    public record Found(String className, byte[] bytes, String where, boolean library, Library lib) {}

    /**
     * A class of the program ({@code com/x/Orders}): its own classes first, then (when {@code
     * libraries}) its libraries, which are looked through the first time one is asked for.
     */
    public Found find(String internal, boolean libraries) throws IOException {
        String entry = internal + ".class";
        for (Unit u : app) {
            byte[] b = u.read(entry);
            if (b != null) {
                return new Found(internal, b, u.label + "/" + entry, false, null);
            }
        }
        if (!libraries) {
            return null;
        }
        Integer i = libraryIndex().get(internal);
        if (i == null) {
            return null;
        }
        Unit u = libs.get(i);
        byte[] b = u.read(entry);
        return b == null ? null : new Found(internal, b, u.label + "/" + entry, true, library(i));
    }

    /**
     * The class and the classes written inside it ({@code Orders$Line}, {@code Orders$1}) from the
     * same place, for decompiling them together.
     */
    public Map<String, byte[]> withNested(String internal, boolean libraries) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        String outer = internal.contains("$") ? internal.substring(0, internal.indexOf('$')) : internal;
        Unit where = null;
        for (Unit u : app) {
            if (u.entries().contains(outer + ".class") || u.entries().contains(internal + ".class")) {
                where = u;
                break;
            }
        }
        if (where == null && libraries) {
            Integer i = libraryIndex().get(internal);
            if (i == null) {
                i = libraryIndex().get(outer);
            }
            where = i == null ? null : libs.get(i);
        }
        if (where == null) {
            return out;
        }
        for (String e : where.entries()) {
            if (e.endsWith(".class") && (e.equals(outer + ".class") || e.startsWith(outer + "$"))) {
                byte[] b = where.read(e);
                if (b != null) {
                    out.put(e.substring(0, e.length() - 6), b);
                }
            }
        }
        return out;
    }

    /** The libraries, with versions from their names (see {@link #scanLibraries} for what they say). */
    public List<Library> libraries() {
        List<Library> out = new ArrayList<>();
        for (int i = 0; i < libs.size(); i++) {
            Library s;
            synchronized (this) {
                s = scanned.get(i);
            }
            out.add(s != null ? s : fromName(libs.get(i)));
        }
        return out;
    }

    private Library library(int i) {
        synchronized (this) {
            Library s = scanned.get(i);
            if (s != null) {
                return s;
            }
        }
        return fromName(libs.get(i));
    }

    private static final Pattern VERSIONED = Pattern.compile("(.+?)-(\\d[\\w.+\\-]*)\\.jar");

    private static String fileName(Unit u) {
        String l = u.label;
        return l.substring(Math.max(l.lastIndexOf('/'), l.lastIndexOf('\\')) + 1);
    }

    private static Library fromName(Unit u) {
        String f = fileName(u);
        Matcher m = VERSIONED.matcher(f);
        return m.matches() ? new Library(f, m.group(1), m.group(2), location(u))
                : new Library(f, f.replaceAll("\\.jar$", ""), "", location(u));
    }

    private static String location(Unit u) {
        return u instanceof NestedJarUnit n ? n.entry : u.label;
    }

    /**
     * Looks through every library once: which classes each has, and its name and version from its
     * own {@code META-INF/maven/…/pom.properties} or manifest. Jars inside the jar are read one at
     * a time in memory and let go.
     */
    public synchronized Map<String, Integer> libraryIndex() throws IOException {
        if (libraryOfClass == null) {
            Map<String, Integer> idx = new java.util.HashMap<>();
            for (int i = 0; i < libs.size(); i++) {
                Unit u = libs.get(i);
                List<String> entries;
                try {
                    entries = u.entries();
                } catch (IOException e) {
                    continue; // a damaged library: the others still count
                }
                for (String e : entries) {
                    if (isClass(e)) {
                        idx.putIfAbsent(e.substring(0, e.length() - 6), i);
                    }
                }
                scanned.put(i, describe(u, entries));
                u.release();
            }
            libraryOfClass = idx;
        }
        return libraryOfClass;
    }

    /** Sets what a scan found before (from the cache), so it isn't looked through again. */
    synchronized void restoreLibraries(Map<String, Integer> index, List<Library> found) {
        libraryOfClass = index;
        for (int i = 0; i < found.size() && i < libs.size(); i++) {
            scanned.put(i, found.get(i));
        }
    }

    /** Whether the libraries were looked through. */
    synchronized boolean librariesScanned() {
        return libraryOfClass != null;
    }

    private static Library describe(Unit u, List<String> entries) {
        Library byName = fromName(u);
        try {
            List<String> poms = entries.stream().filter(e -> e.startsWith("META-INF/maven/")
                    && e.endsWith("/pom.properties")).toList();
            if (poms.size() == 1) {
                Properties p = props(u.read(poms.get(0)));
                String g = p.getProperty("groupId", "");
                String a = p.getProperty("artifactId", "");
                String v = p.getProperty("version", "");
                if (!a.isEmpty()) {
                    return new Library(byName.file(), g.isEmpty() ? a : g + ":" + a, v.isEmpty() ? byName.version() : v,
                            byName.location());
                }
            }
            if (byName.version().isEmpty()) {
                Manifest m = manifestOf(u.read("META-INF/MANIFEST.MF"));
                if (m != null) {
                    Attributes at = m.getMainAttributes();
                    String v = first(at, "Implementation-Version", "Bundle-Version", "Specification-Version");
                    String n = first(at, "Bundle-SymbolicName", "Implementation-Title", "Automatic-Module-Name");
                    if (v != null) {
                        return new Library(byName.file(), n != null ? n.replaceAll(";.*", "") : byName.name(), v,
                                byName.location());
                    }
                }
            }
        } catch (IOException e) {
            // its name says enough
        }
        return byName;
    }

    private static String first(Attributes at, String... names) {
        for (String n : names) {
            String v = at.getValue(n);
            if (v != null && !v.isBlank()) {
                return v.strip();
            }
        }
        return null;
    }

    private static Properties props(byte[] b) {
        Properties p = new Properties();
        if (b != null) {
            try {
                p.load(new java.io.InputStreamReader(new ByteArrayInputStream(b), StandardCharsets.ISO_8859_1));
            } catch (IOException e) {
                // empty
            }
        }
        return p;
    }

    // ---------------------------------------------------------------- build information

    /**
     * What the program says about its build: the manifest's title, version, build time and JDK,
     * Spring Boot's {@code build-info.properties}, a {@code git.properties} when there is one, and
     * the newest time of its classes in the jar.
     */
    public Map<String, String> buildInfo() {
        return buildInfo;
    }

    private void readBuildInfo() {
        if (manifest != null) {
            Attributes at = manifest.getMainAttributes();
            for (String n : new String[] {"Implementation-Title", "Implementation-Version", "Implementation-Vendor",
                    "Build-Time", "Build-Timestamp", "Build-Date", "Built-Date", "Bnd-LastModified", "Build-Jdk",
                    "Build-Jdk-Spec", "Created-By", "Built-By", "Main-Class", "Start-Class", "Spring-Boot-Version",
                    "Implementation-Build", "SCM-Revision", "Git-Commit", "Git-Branch"}) {
                String v = at.getValue(n);
                if (v != null && !v.isBlank()) {
                    buildInfo.put(n, v.strip());
                }
            }
        }
        for (Unit u : app) {
            try {
                for (String f : new String[] {"META-INF/build-info.properties", "git.properties",
                        "META-INF/git.properties"}) {
                    byte[] b = u.read(f);
                    if (b != null) {
                        Properties p = props(b);
                        for (String k : p.stringPropertyNames().stream().sorted().toList()) {
                            if (k.startsWith("build.") || k.startsWith("git.commit.id") || k.equals("git.branch")
                                    || k.equals("git.build.time") || k.equals("git.commit.time")) {
                                buildInfo.putIfAbsent(k, p.getProperty(k));
                            }
                        }
                    }
                }
            } catch (IOException e) {
                // nothing more said
            }
        }
        long newest = newestClassTime();
        if (newest > 0) {
            buildInfo.put("newest class in the jar", java.time.Instant.ofEpochMilli(newest).toString());
        }
    }

    /** The newest modification time of the program's classes in its jar (0: unknown, or a reproducible build's fixed time). */
    private long newestClassTime() {
        long newest = 0;
        for (Unit u : app) {
            if (u instanceof ZipDirUnit zu) {
                for (Enumeration<? extends ZipEntry> en = zu.z.entries(); en.hasMoreElements(); ) {
                    ZipEntry e = en.nextElement();
                    if (e.getName().startsWith(zu.prefix) && e.getName().endsWith(".class")) {
                        newest = Math.max(newest, e.getTime());
                    }
                }
            }
        }
        // 1980-02-01 and similar: a reproducible build's fixed time, not when it was built
        return newest < 347_155_200_000L ? 0 : newest;
    }

    private static final String[] TIME_KEYS = {"build.time", "git.build.time", "Build-Time", "Build-Timestamp",
        "Build-Date", "Built-Date", "Bnd-LastModified", "newest class in the jar"};

    /** When the program was built, as best it says (epoch millis), or 0. */
    public long buildTime() {
        String k = buildTimeFrom();
        return k == null ? 0 : parseTime(buildInfo.get(k));
    }

    /** Where {@link #buildTime} comes from: "build.time", "newest class in the jar"…; null when nothing says. */
    public String buildTimeFrom() {
        for (String k : TIME_KEYS) {
            String v = buildInfo.get(k);
            if (v != null && parseTime(v) > 0) {
                return k;
            }
        }
        return null;
    }

    static long parseTime(String v) {
        String s = v.strip();
        if (s.matches("\\d{12,14}")) {
            return Long.parseLong(s); // Bnd-LastModified
        }
        for (java.time.format.DateTimeFormatter f : List.of(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME,
                java.time.format.DateTimeFormatter.ISO_INSTANT)) {
            try {
                return java.time.Instant.from(f.parse(s)).toEpochMilli();
            } catch (java.time.DateTimeException e) {
                // the next way
            }
        }
        for (String pattern : new String[] {"yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd HH:mm", "yyyyMMdd-HHmm", "yyyy-MM-dd"}) {
            try {
                java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern(pattern, Locale.ROOT);
                java.time.temporal.TemporalAccessor t = f.parseBest(s, java.time.ZonedDateTime::from,
                        java.time.LocalDateTime::from, java.time.LocalDate::from);
                if (t instanceof java.time.ZonedDateTime z) {
                    return z.toInstant().toEpochMilli();
                }
                if (t instanceof java.time.LocalDateTime l) {
                    return l.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
                }
                if (t instanceof java.time.LocalDate d) {
                    return d.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
                }
            } catch (java.time.DateTimeException e) {
                // the next way
            }
        }
        return 0;
    }

    // ---------------------------------------------------------------- identity

    /**
     * What this program is, for the cache: its path, size and time, and a hash of its start and
     * end (where a jar keeps its directory: every entry's name, size and checksum).
     */
    public String key() throws IOException {
        StringBuilder b = new StringBuilder(path.toString());
        List<Path> files = new ArrayList<>();
        if (Files.isRegularFile(path)) {
            files.add(path);
        }
        for (Unit u : app) {
            if (u instanceof FileJarUnit f) {
                files.add(f.file);
            } else if (u instanceof DirUnit) {
                b.append('|').append(u.label).append(':').append(u.entries().size());
            }
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (Path f : files) {
                long size = Files.size(f);
                b.append('|').append(f).append(':').append(size).append(':').append(Files.getLastModifiedTime(f).toMillis());
                try (RandomAccessFile r = new RandomAccessFile(f.toFile(), "r")) {
                    byte[] head = new byte[(int) Math.min(size, 65_536)];
                    r.readFully(head);
                    md.update(head);
                    long tailStart = Math.max(0, size - (1 << 20));
                    byte[] tail = new byte[(int) (size - tailStart)];
                    r.seek(tailStart);
                    r.readFully(tail);
                    md.update(tail);
                }
            }
            md.update(b.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(md.digest(), 0, 16);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many libraries it has. */
    public int libraryCount() {
        return libs.size();
    }

    @Override
    public void close() {
        app.forEach(Unit::release);
        libs.forEach(Unit::release);
        for (ZipFile z : zips) {
            try {
                z.close();
            } catch (IOException e) {
                // only read
            }
        }
    }
}
