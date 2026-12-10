package logsift.code;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Small deployed programs for the code tests, made in a temporary folder: an order service and its
 * logger compiled with javac, a greeting library, packed as a Spring Boot jar (classes in
 * BOOT-INF/classes, libraries as jars inside it), as a plain jar with lib/ beside it, and as a
 * WAR; and a git repository with the source on two branches ("main" as deployed, "next" where one
 * method changed and one was removed).
 */
public final class CodeFixtures {
    private CodeFixtures() {}

    public static final String LOG = """
            package com.acme.log;

            /** A logger with {} placeholders. */
            public final class Log {
                private final String name;

                private Log(String name) {
                    this.name = name;
                }

                public static Log get(Class<?> c) {
                    return new Log(c.getName());
                }

                public void info(String format, Object... args) {
                    System.out.println(name + " INFO " + format(format, args));
                }

                public void warn(String format, Object... args) {
                    System.out.println(name + " WARN " + format(format, args));
                }

                static String format(String f, Object... args) {
                    StringBuilder b = new StringBuilder();
                    int a = 0;
                    for (int i = 0; i < f.length(); i++) {
                        if (f.startsWith("{}", i) && a < args.length) {
                            b.append(args[a++]);
                            i++;
                        } else {
                            b.append(f.charAt(i));
                        }
                    }
                    return b.toString();
                }
            }
            """;

    /** The order service as deployed (and on the branch "main"). */
    public static final String ORDERS_V1 = """
            package com.acme.orders;

            import com.acme.log.Log;
            import java.util.List;

            public class OrderService {
                private static final Log LOG = Log.get(OrderService.class);

                public int total(List<Integer> items, String customer) {
                    int sum = 0;
                    for (int item : items) {
                        sum += item;
                    }
                    if (sum > 100) {
                        LOG.warn("Order for " + customer + " too big: " + sum);
                        throw new IllegalStateException("order too big for " + customer);
                    }
                    return sum;
                }

                public void cancel(String id, int reason) {
                    LOG.info("Cancelling order {} because of reason {}", id, reason);
                    System.out.println(String.format("cancelled %s (%d)", id, reason));
                }

                public String remove(String id) {
                    return "removed " + id;
                }

                public Runnable later(String id) {
                    return () -> LOG.info("Later for {}", id);
                }

                static final class Line {
                    private final String sku;

                    Line(String sku) {
                        this.sku = sku;
                    }

                    String describe(int qty) {
                        return qty + " x " + sku + " (password=hunter2secret)";
                    }
                }
            }
            """;

    /** The branch "next": total checks the items first and words its warning otherwise; remove is gone. */
    public static final String ORDERS_V2 = """
            package com.acme.orders;

            import com.acme.log.Log;
            import java.util.List;

            public class OrderService {
                private static final Log LOG = Log.get(OrderService.class);

                public int total(List<Integer> items, String customer) {
                    validate(items);
                    int sum = 0;
                    for (int item : items) {
                        sum += item;
                    }
                    if (sum > 100) {
                        LOG.warn("Order for {} is over the limit: {}", customer, sum);
                        throw new IllegalStateException("order too big for " + customer);
                    }
                    return sum;
                }

                private void validate(List<Integer> items) {
                    if (items.isEmpty()) {
                        throw new IllegalArgumentException("no items");
                    }
                }

                public void cancel(String id, int reason) {
                    LOG.info("Cancelling order {} because of reason {}", id, reason);
                    System.out.println(String.format("cancelled %s (%d)", id, reason));
                }

                public Runnable later(String id) {
                    return () -> LOG.info("Later for {}", id);
                }

                static final class Line {
                    private final String sku;

                    Line(String sku) {
                        this.sku = sku;
                    }

                    String describe(int qty) {
                        return qty + " x " + sku + " (password=hunter2secret)";
                    }
                }
            }
            """;

    public static final String MAIN = """
            package com.acme.orders;

            public class Main {
                public static void main(String[] args) throws Exception {
                    System.out.println(new com.acme.greeting.Greeter().greet("orders"));
                    Thread.sleep(Long.parseLong(args.length > 0 ? args[0] : "600000"));
                }
            }
            """;

    public static final String GREETER = """
            package com.acme.greeting;

            public class Greeter {
                public String greet(String name) {
                    if (name == null) {
                        throw new IllegalArgumentException("no name to greet");
                    }
                    return "Hello, " + name;
                }
            }
            """;

    /** The 1-based line of the first line of {@code source} that has {@code text}. */
    public static int lineOf(String source, String text) {
        List<String> lines = source.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(text)) {
                return i + 1;
            }
        }
        throw new IllegalArgumentException("no " + text);
    }

    /** Compiles sources ({@code com/acme/x/Y.java} → text) with debug information; gives class files by name. */
    public static Map<String, byte[]> compile(Path work, Map<String, String> sources, Path... classpath)
            throws IOException {
        Path src = Files.createTempDirectory(work, "src-");
        Path out = Files.createTempDirectory(work, "classes-");
        List<Path> files = new ArrayList<>();
        for (Map.Entry<String, String> e : sources.entrySet()) {
            Path f = src.resolve(e.getKey());
            Files.createDirectories(f.getParent());
            Files.writeString(f, e.getValue());
            files.add(f);
        }
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        StringWriter msgs = new StringWriter();
        List<String> opts = new ArrayList<>(List.of("-g", "-proc:none", "-d", out.toString()));
        if (classpath.length > 0) {
            opts.add("-cp");
            opts.add(String.join(java.io.File.pathSeparator, Stream.of(classpath).map(Path::toString).toList()));
        }
        try (StandardJavaFileManager fm = javac.getStandardFileManager(null, null, null)) {
            Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromPaths(files);
            if (!javac.getTask(msgs, fm, null, opts, null, units).call()) {
                throw new IOException("compiling failed:\n" + msgs);
            }
        }
        Map<String, byte[]> classes = new LinkedHashMap<>();
        try (Stream<Path> s = Files.walk(out)) {
            for (Path f : s.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
                classes.put(out.relativize(f).toString().replace('\\', '/'), Files.readAllBytes(f));
            }
        }
        return classes;
    }

    /** Writes a jar: entries in order; {@code stored} keeps them unpacked (as Spring Boot keeps nested jars). */
    public static byte[] jar(Manifest m, Map<String, byte[]> entries, boolean stored) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            if (m != null) {
                ByteArrayOutputStream mb = new ByteArrayOutputStream();
                m.write(mb);
                put(z, "META-INF/MANIFEST.MF", mb.toByteArray(), false);
            }
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                put(z, e.getKey(), e.getValue(), stored || e.getKey().endsWith(".jar"));
            }
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream z, String name, byte[] data, boolean stored) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setTime(1_764_497_520_000L); // 2025-11-30 10:12
        if (stored) {
            CRC32 crc = new CRC32();
            crc.update(data);
            e.setMethod(ZipEntry.STORED);
            e.setSize(data.length);
            e.setCompressedSize(data.length);
            e.setCrc(crc.getValue());
        }
        z.putNextEntry(e);
        z.write(data);
        z.closeEntry();
    }

    public static Manifest manifest(String... kv) {
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.getMainAttributes().putValue(kv[i], kv[i + 1]);
        }
        return m;
    }

    /** The programs, compiled once into {@code dir}. */
    public static final class Built {
        public final Path dir;
        public final Map<String, byte[]> app;
        public final byte[] greetingJar;
        public final byte[] utilJar;
        /** build.time in build-info.properties (escaped as properties write it), or null for none. */
        public String buildTime = "2026-11-30T10\\:12\\:00Z";

        Built(Path dir, Map<String, byte[]> app, byte[] greetingJar, byte[] utilJar) {
            this.dir = dir;
            this.app = app;
            this.greetingJar = greetingJar;
            this.utilJar = utilJar;
        }

        /** orders.jar: a Spring Boot jar with build-info.properties and two libraries inside. */
        public Path springBoot() throws IOException {
            Map<String, byte[]> e = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> c : app.entrySet()) {
                e.put("BOOT-INF/classes/" + c.getKey(), c.getValue());
            }
            e.put("BOOT-INF/classes/META-INF/build-info.properties", ("build.artifact=orders\nbuild.group=com.acme\n"
                    + "build.name=orders\n" + (buildTime == null ? "" : "build.time=" + buildTime + "\n")
                    + "build.version=1.4.2\n").getBytes(StandardCharsets.ISO_8859_1));
            e.put("BOOT-INF/lib/greeting-1.2.3.jar", greetingJar);
            e.put("BOOT-INF/lib/acme-util.jar", utilJar);
            e.put("BOOT-INF/classpath.idx", "- \"BOOT-INF/lib/greeting-1.2.3.jar\"\n- \"BOOT-INF/lib/acme-util.jar\"\n"
                    .getBytes(StandardCharsets.UTF_8));
            e.put("org/springframework/boot/loader/launch/JarLauncher.class", new byte[] {(byte) 0xCA, (byte) 0xFE});
            Path f = dir.resolve("boot").resolve("orders.jar");
            Files.createDirectories(f.getParent());
            Files.write(f, jar(manifest("Main-Class", "org.springframework.boot.loader.launch.JarLauncher",
                    "Start-Class", "com.acme.orders.Main", "Spring-Boot-Version", "3.3.4", "Implementation-Title",
                    "orders", "Implementation-Version", "1.4.2", "Build-Jdk-Spec", "21"), e, false));
            return f;
        }

        /** plain/orders.jar with plain/lib/greeting-1.2.3.jar, named in its manifest's Class-Path. */
        public Path plain() throws IOException {
            Path d = dir.resolve("plain");
            Files.createDirectories(d.resolve("lib"));
            Files.write(d.resolve("lib/greeting-1.2.3.jar"), greetingJar);
            Files.write(d.resolve("lib/acme-util.jar"), utilJar);
            Path f = d.resolve("orders.jar");
            Files.write(f, jar(manifest("Main-Class", "com.acme.orders.Main", "Class-Path",
                    "lib/greeting-1.2.3.jar lib/acme-util.jar", "Implementation-Version", "1.4.2"), app, false));
            return f;
        }

        /** orders.war: WEB-INF/classes and WEB-INF/lib. */
        public Path war() throws IOException {
            Map<String, byte[]> e = new LinkedHashMap<>();
            e.put("index.html", "<html></html>".getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, byte[]> c : app.entrySet()) {
                e.put("WEB-INF/classes/" + c.getKey(), c.getValue());
            }
            e.put("WEB-INF/lib/greeting-1.2.3.jar", greetingJar);
            Path f = dir.resolve("web").resolve("orders.war");
            Files.createDirectories(f.getParent());
            Files.write(f, jar(manifest(), e, false));
            return f;
        }
    }

    /** Compiles the order service (as {@link #ORDERS_V1}), its logger, main class and libraries into {@code dir}. */
    public static Built build(Path dir) throws IOException {
        return build(dir, ORDERS_V1);
    }

    /** The same with another order service (as {@link #ORDERS_V2}: a later build). */
    public static Built build(Path dir, String orders) throws IOException {
        Files.createDirectories(dir);
        Map<String, byte[]> greeting = compile(dir, Map.of("com/acme/greeting/Greeter.java", GREETER));
        Map<String, byte[]> lib = new LinkedHashMap<>(greeting);
        lib.put("META-INF/maven/com.acme/greeting/pom.properties",
                "groupId=com.acme\nartifactId=greeting\nversion=1.2.3\n".getBytes(StandardCharsets.ISO_8859_1));
        byte[] greetingJar = jar(manifest(), lib, false);
        Path greetingFile = dir.resolve("greeting-for-javac.jar");
        Files.write(greetingFile, greetingJar);
        Map<String, byte[]> util = compile(dir, Map.of("com/acme/util/Strings.java", """
                package com.acme.util;

                public final class Strings {
                    public static String shout(String s) {
                        return s.toUpperCase() + "!";
                    }
                }
                """));
        byte[] utilJar = jar(manifest("Implementation-Title", "acme-util", "Implementation-Version", "0.9.1"), util, false);
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("com/acme/log/Log.java", LOG);
        sources.put("com/acme/orders/OrderService.java", orders);
        sources.put("com/acme/orders/Main.java", MAIN);
        Map<String, byte[]> app = compile(dir, sources, greetingFile);
        return new Built(dir, app, greetingJar, utilJar);
    }

    // ---------------------------------------------------------------- a repository

    /**
     * A git repository with the source: "main" as deployed, "next" with total changed and remove
     * gone (committed a day later). Null when git can't be run here.
     */
    public static Path repo(Path dir) throws IOException, InterruptedException {
        Path r = dir.resolve("repo");
        Files.createDirectories(r);
        if (!git(r, "2026-11-29T09:00:00Z", "init", "-q", "-b", "main")) {
            return null;
        }
        Path src = r.resolve("src/main/java/com/acme");
        Files.createDirectories(src.resolve("orders"));
        Files.createDirectories(src.resolve("log"));
        Files.writeString(src.resolve("log/Log.java"), LOG);
        Files.writeString(src.resolve("orders/Main.java"), MAIN);
        Files.writeString(src.resolve("orders/OrderService.java"), ORDERS_V1);
        Files.writeString(r.resolve("README.md"), "orders\n");
        check(git(r, "2026-11-30T09:00:00Z", "add", "-A"));
        check(git(r, "2026-11-30T09:00:00Z", "commit", "-q", "-m", "Orders as released"));
        check(git(r, "2026-12-01T09:00:00Z", "checkout", "-q", "-b", "next"));
        Files.writeString(src.resolve("orders/OrderService.java"), ORDERS_V2);
        check(git(r, "2026-12-01T09:00:00Z", "commit", "-q", "-am", "Validate orders; drop remove"));
        check(git(r, "2026-12-01T09:00:00Z", "checkout", "-q", "main"));
        return r;
    }

    private static void check(boolean ok) throws IOException {
        if (!ok) {
            throw new IOException("git failed in the test repository");
        }
    }

    /** Runs git in the test repository only, away from the person's own git settings. */
    static boolean git(Path dir, String date, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toString()));
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("GIT_CONFIG_GLOBAL", nullFile());
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        env.put("GIT_AUTHOR_NAME", "Test");
        env.put("GIT_AUTHOR_EMAIL", "test@example.com");
        env.put("GIT_COMMITTER_NAME", "Test");
        env.put("GIT_COMMITTER_EMAIL", "test@example.com");
        env.put("GIT_AUTHOR_DATE", date);
        env.put("GIT_COMMITTER_DATE", date);
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            return false; // no git here
        }
        p.getInputStream().readAllBytes();
        return p.waitFor() == 0;
    }

    private static String nullFile() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows") ? "NUL"
                : "/dev/null";
    }
}
