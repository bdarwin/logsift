package logsift.code;

import static logsift.code.CodeFixtures.ORDERS_V1;
import static logsift.code.CodeFixtures.ORDERS_V2;
import static logsift.code.CodeFixtures.lineOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/**
 * From logs to code on small programs built here: reading class files, Spring Boot jars (with
 * jars inside), plain jars with lib/, WARs; the index and its cache; the decompiled method with
 * the line marked; the same method on two branches of a repository; and the code that wrote a
 * log line.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CodeLinksTest {
    @TempDir
    static Path dir;
    CodeFixtures.Built built;

    static final int WARN = lineOf(ORDERS_V1, "LOG.warn(");
    static final int THROW = lineOf(ORDERS_V1, "throw new IllegalStateException");
    static final int CANCEL_INFO = lineOf(ORDERS_V1, "Cancelling order");

    @BeforeAll
    void build() throws Exception {
        built = CodeFixtures.build(dir.resolve("built"));
    }

    private ClassFile orderService() throws Exception {
        return ClassFile.read(built.app.get("com/acme/orders/OrderService.class"));
    }

    private static ClassFile.Method method(ClassFile c, String name) {
        return c.methods().stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- class files

    @Test
    void aClassFileGivesMethodsLinesStringsAndCalls() throws Exception {
        ClassFile c = orderService();
        assertEquals("com/acme/orders/OrderService", c.name());
        assertEquals("OrderService.java", c.sourceFile());
        assertEquals("Java 21", ClassFile.javaVersion(c.major()));
        ClassFile.Method total = method(c, "total");
        assertEquals("(Ljava/util/List;Ljava/lang/String;)I", total.descriptor());
        assertEquals("(List, String)", ClassFile.params(total.descriptor()));
        assertTrue(total.hasLine(WARN) && total.hasLine(THROW), java.util.Arrays.toString(total.lines()));
        assertEquals(lineOf(ORDERS_V1, "int sum = 0"), total.firstLine());
        // a concatenation is kept as its recipe, a constant as it is
        assertTrue(total.strings().contains(new ClassFile.Str("Order for \u0001 too big: \u0001",
                ClassFile.StringKind.CONCAT, WARN)), total.strings().toString());
        ClassFile.Method cancel = method(c, "cancel");
        assertTrue(cancel.strings().contains(new ClassFile.Str("Cancelling order {} because of reason {}",
                ClassFile.StringKind.CONSTANT, CANCEL_INFO)), cancel.strings().toString());
        assertTrue(total.calls().stream().anyMatch(k -> k.owner().equals("com/acme/log/Log") && k.name().equals("warn")
                && k.line() == WARN), total.calls().toString());
        assertTrue(total.calls().stream().anyMatch(k -> k.owner().equals("java/lang/IllegalStateException")
                && k.name().equals("<init>")), total.calls().toString());
        // the lambda in later: its own method, written in later
        ClassFile.Method lambda = c.methods().stream().filter(m -> m.name().startsWith("lambda$later$")).findFirst()
                .orElseThrow();
        assertEquals("later", lambda.lambdaOf());
        assertTrue(lambda.isSynthetic());
        assertTrue(lambda.strings().stream().anyMatch(s -> s.text().equals("Later for {}")));
        // the same bytecode gives the same fingerprint, other code another
        assertEquals(total.fingerprint(), method(orderService(), "total").fingerprint());
        assertFalse(total.fingerprint().equals(cancel.fingerprint()));
        assertThrows(java.io.IOException.class, () -> ClassFile.read(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));
    }

    @Test
    void framesAreReadAsStackTracesWriteThem() {
        Frame f = Frame.parse("\tat com.acme.orders.OrderService.total(OrderService.java:15)");
        assertEquals(new Frame("com.acme.orders.OrderService", "total", "OrderService.java", 15), f);
        assertEquals("com/acme/orders/OrderService", f.internalName());
        assertEquals(new Frame("com.acme.orders.OrderService$Line", "<init>", "OrderService.java", 40),
                Frame.parse("at app//com.acme.orders.OrderService$Line.<init>(OrderService.java:40)"));
        assertEquals(new Frame("java.lang.Thread", "run", "Thread.java", 1583),
                Frame.parse("at java.base/java.lang.Thread.run(Thread.java:1583)"));
        assertEquals(new Frame("com.acme.X", "lambda$go$0", "", 0), Frame.parse("com.acme.X.lambda$go$0(Unknown Source)"));
        List<Frame> all = Frame.parseAll("""
                java.lang.IllegalStateException: order too big for bob
                \tat com.acme.orders.OrderService.total(OrderService.java:16)
                \tat com.acme.orders.Main.main(Main.java:5)
                \tat java.base/jdk.internal.reflect.DirectMethodHandleAccessor.invoke(DirectMethodHandleAccessor.java:103)
                """);
        assertEquals(3, all.size());
        assertTrue(all.get(2).isJdk());
        assertNull(Frame.parse("no frame here (really)"));
    }

    // ---------------------------------------------------------------- jars

    @Test
    void aSpringBootJarIsReadWithItsLibrariesInsideWithoutUnpacking() throws Exception {
        Path jar = built.springBoot();
        try (Deployed d = Deployed.open(jar)) {
            assertEquals(Deployed.Layout.SPRING_BOOT, d.layout());
            Map<String, String> own = d.appClasses();
            assertTrue(own.containsKey("com/acme/orders/OrderService"), own.toString());
            assertTrue(own.containsKey("com/acme/orders/OrderService$Line"));
            assertFalse(own.containsKey("org/springframework/boot/loader/launch/JarLauncher"), "the loader isn't the app");
            assertFalse(own.containsKey("com/acme/greeting/Greeter"), "a library's class isn't the program's own");
            assertEquals("orders.jar!BOOT-INF/classes", own.get("com/acme/orders/OrderService"));
            // libraries: by name first, then from inside them
            assertEquals(List.of(new Deployed.Library("greeting-1.2.3.jar", "greeting", "1.2.3",
                    "BOOT-INF/lib/greeting-1.2.3.jar"), new Deployed.Library("acme-util.jar", "acme-util", "",
                    "BOOT-INF/lib/acme-util.jar")), d.libraries());
            assertNull(d.find("com/acme/greeting/Greeter", false));
            Deployed.Found g = d.find("com/acme/greeting/Greeter", true);
            assertNotNull(g);
            assertTrue(g.library());
            assertEquals("orders.jar!BOOT-INF/lib/greeting-1.2.3.jar/com/acme/greeting/Greeter.class", g.where());
            assertEquals(List.of(new Deployed.Library("greeting-1.2.3.jar", "com.acme:greeting", "1.2.3",
                    "BOOT-INF/lib/greeting-1.2.3.jar"), new Deployed.Library("acme-util.jar", "acme-util", "0.9.1",
                    "BOOT-INF/lib/acme-util.jar")), d.libraries(), "names and versions as the jars say");
            Map<String, String> bi = d.buildInfo();
            assertEquals("1.4.2", bi.get("build.version"));
            assertEquals("3.3.4", bi.get("Spring-Boot-Version"));
            assertEquals("com.acme.orders.Main", bi.get("Start-Class"));
            assertEquals(java.time.Instant.parse("2026-11-30T10:12:00Z").toEpochMilli(), d.buildTime());
            Map<String, byte[]> nested = d.withNested("com/acme/orders/OrderService", false);
            assertTrue(nested.containsKey("com/acme/orders/OrderService$Line"), nested.keySet().toString());
        }
        try (var s = Files.list(jar.getParent())) {
            assertEquals(List.of(jar), s.toList(), "nothing unpacked beside the jar");
        }
    }

    @Test
    void aPlainJarWithLibBesideItAndAWar() throws Exception {
        try (Deployed d = Deployed.open(built.plain())) {
            assertEquals(Deployed.Layout.JAR, d.layout());
            assertTrue(d.appClasses().containsKey("com/acme/orders/Main"));
            assertEquals(2, d.libraries().size());
            assertTrue(d.libraries().get(0).location().endsWith("greeting-1.2.3.jar"), d.libraries().toString());
            assertNotNull(d.find("com/acme/util/Strings", true));
            assertEquals("1.4.2", d.buildInfo().get("Implementation-Version"));
        }
        try (Deployed d = Deployed.open(built.plain().getParent())) {
            assertEquals(Deployed.Layout.FOLDER, d.layout(), "the folder of a plain jar");
            assertTrue(d.appClasses().containsKey("com/acme/orders/OrderService"));
            assertEquals(2, d.libraries().size());
        }
        try (Deployed d = Deployed.open(built.war())) {
            assertEquals(Deployed.Layout.WAR, d.layout());
            assertTrue(d.appClasses().containsKey("com/acme/orders/OrderService"));
            assertEquals("greeting", d.libraries().get(0).name());
        }
        Path notJar = Files.writeString(dir.resolve("notes.txt"), "hello");
        java.io.IOException e = assertThrows(java.io.IOException.class, () -> Deployed.open(notJar));
        assertTrue(e.getMessage().contains("isn't a jar"), e.getMessage());
    }

    @Test
    void theIndexIsCachedByWhatTheJarIs() throws Exception {
        Path cache = dir.resolve("cache-" + System.nanoTime());
        Path jar = built.springBoot();
        CodeIndex first;
        try (Deployed d = Deployed.open(jar)) {
            first = CodeIndex.load(d, cache, null);
            assertFalse(first.fromCache());
            d.libraryIndex();
            CodeIndex.saveLibraries(first, d, cache);
        }
        try (Deployed d = Deployed.open(jar)) {
            CodeIndex again = CodeIndex.load(d, cache, null);
            assertTrue(again.fromCache());
            assertEquals(first.size(), again.size());
            ClassFile.Method a = method(first.get("com/acme/orders/OrderService").file(), "total");
            ClassFile.Method b = method(again.get("com/acme/orders/OrderService").file(), "total");
            assertEquals(a.fingerprint(), b.fingerprint());
            assertEquals(a.strings(), b.strings());
            assertEquals(a.calls(), b.calls());
            assertTrue(java.util.Arrays.equals(a.lines(), b.lines()));
            assertEquals("0.9.1", d.libraries().get(1).version(), "the libraries from the cache, not looked through");
        }
        // another jar (written again): read again
        Files.setLastModifiedTime(jar, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5_000));
        try (Deployed d = Deployed.open(jar)) {
            assertFalse(CodeIndex.load(d, cache, null).fromCache());
        }
    }

    // ---------------------------------------------------------------- decompiled code

    @Test
    void theDeployedMethodIsDecompiledWithTheLineMarked() throws Exception {
        try (JavaProgram p = JavaProgram.open(Deployed.open(built.springBoot()), null, null)) {
            Frame f = Frame.parse("at com.acme.orders.OrderService.total(OrderService.java:" + WARN + ")");
            JavaProgram.Located l = p.locate(f);
            assertEquals("total", l.method().name());
            String code = p.code(l, WARN, 40);
            assertTrue(code.startsWith("com.acme.orders.OrderService.total(List, String), line " + WARN
                    + ", in orders.jar!BOOT-INF/classes/com/acme/orders/OrderService.class. Source file OrderService.java"),
                    code);
            assertTrue(code.contains("decompiled by Vineflower (not the source"), code);
            assertTrue(code.contains(">> " + WARN + " | "), code);
            String marked = code.lines().filter(s -> s.startsWith(">> ")).findFirst().orElseThrow();
            assertTrue(marked.contains("LOG.warn(\"Order for \" + customer + \" too big: \" + sum"), marked);
            assertTrue(code.contains("public int total(List<Integer> items, String customer) {"), code);
            assertFalse(code.contains("public void cancel"), "only the method: " + code);
            // the frame comes from another build: said
            JavaProgram.Located other = p.locate("com/acme/orders/OrderService", "total", 400);
            assertTrue(other.note().contains("Line 400 isn't a line of total"), other.note());
            JavaProgram.NotFound none = assertThrows(JavaProgram.NotFound.class,
                    () -> p.locate("com/acme/orders/OrderService", null, 400));
            assertTrue(none.getMessage().contains("another build"), none.getMessage());
            // a lambda's frame shows the method it is written in
            int later = lineOf(ORDERS_V1, "Later for");
            String lambda = p.codeFor("at com.acme.orders.OrderService.lambda$later$0(OrderService.java:" + later + ")",
                    40);
            assertTrue(lambda.contains("public Runnable later(String id)") && lambda.contains(">> " + later + " |"),
                    lambda);
            // an inner class's constructor
            int ctor = lineOf(ORDERS_V1, "this.sku = sku");
            String inner = p.codeFor("at com.acme.orders.OrderService$Line.<init>(OrderService.java:" + ctor + ")", 40);
            assertTrue(inner.contains("Line(String sku)") && inner.contains(">> " + ctor + " |"), inner);
            // a library's class: from the jar inside the jar
            String lib = p.codeFor("at com.acme.greeting.Greeter.greet(Greeter.java:6)", 40);
            assertTrue(lib.contains("(library com.acme:greeting 1.2.3)") || lib.contains("(library greeting 1.2.3)"), lib);
            assertTrue(lib.contains(">> 6 | ") && lib.contains("no name to greet"), lib);
            assertNull(p.codeFor("at java.lang.Thread.run(Thread.java:1583)", 40), "not the program's");
        }
    }

    @Test
    void aLongMethodShowsItsDeclarationAndTheLinesAroundTheMark() throws Exception {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 120; i++) {
            body.append("        n += ").append(i).append(";\n");
        }
        String src = "package big;\n\npublic class Big {\n    public int sum(int n) {\n" + body + "        return n;\n    }\n}\n";
        Map<String, byte[]> classes = CodeFixtures.compile(dir, Map.of("big/Big.java", src));
        Path jarFile = dir.resolve("big.jar");
        Files.write(jarFile, CodeFixtures.jar(CodeFixtures.manifest(), classes, false));
        try (JavaProgram p = JavaProgram.open(Deployed.open(jarFile), null, null)) {
            String code = p.codeFor("at big.Big.sum(Big.java:70)", 20);
            assertTrue(code.contains("public int sum(int n) {"), code);
            assertTrue(code.matches("(?s).*\\n>> +70 \\| .*"), code);
            assertTrue(code.contains(" | …"), "cut around the mark: " + code);
            long shown = code.lines().filter(l -> l.matches("^(>>| {2}) .*\\|.*")).count();
            assertTrue(shown <= 24, shown + " lines: " + code);
        }
    }

    @Test
    void decompilingWorksOnThePackagedModules() throws Exception {
        String workflow = Files.readString(Path.of(".github/workflows/snapshot.yml"));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("MODULES=(\\S+)").matcher(workflow);
        assertTrue(m.find(), "the module list");
        Path cls = Files.write(dir.resolve("OrderService.class"), built.app.get("com/acme/orders/OrderService.class"));
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process p = new ProcessBuilder(List.of(java.toString(), "--limit-modules", m.group(1), "-cp",
                System.getProperty("java.class.path"), PackagedDecompile.class.getName(), cls.toString(),
                String.valueOf(WARN))).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()).trim();
        assertEquals(0, p.waitFor(), out);
        // the decompiler looks for its plugins in its own jar as a zip file system (jdk.zipfs): no errors
        assertTrue(out.startsWith(">> " + WARN + " | ") && out.contains("too big: "), out);
        assertFalse(out.contains("Exception"), out);
    }

    // ---------------------------------------------------------------- branches

    @Test
    void javaSourceFindsMethodsByNameAndParameters() {
        JavaSource s = JavaSource.parse(ORDERS_V1);
        JavaSource.Method total = s.find("com/acme/orders/OrderService", "total", "(Ljava/util/List;Ljava/lang/String;)I");
        assertNotNull(total);
        assertEquals(List.of("List", "String"), total.params());
        assertEquals(lineOf(ORDERS_V1, "public int total("), total.from());
        assertTrue(total.strings().contains("Order for ") && total.strings().contains(" too big: "), total.strings().toString());
        assertTrue(total.calls().contains("warn") && total.calls().contains("new IllegalStateException"),
                total.calls().toString());
        assertNull(s.find("com/acme/orders/OrderService", "total", "(Ljava/util/List;)I"), "other parameters");
        assertNotNull(s.find("com/acme/orders/OrderService$Line", "<init>", "(Ljava/lang/String;)V"));
        assertNotNull(s.find("com/acme/orders/OrderService$Line", "describe", "(I)Ljava/lang/String;"));
        assertEquals("later", s.find("com/acme/orders/OrderService", "lambda$later$0",
                "(Ljava/lang/String;)V").name());
        JavaSource g = JavaSource.parse("""
                class G<K> {
                    @Deprecated
                    public <T extends Number> java.util.Map<String, List<T>> pick(final @NotNull T[] xs, K key, int... more)
                            throws java.io.IOException {
                        String s = "a { not a brace";
                        char c = '}';
                        Runnable r = new Runnable() { public void run() { hidden(); } };
                        return null;
                    }
                }
                """);
        JavaSource.Method pick = g.find("G", "pick", "([Ljava/lang/Number;Ljava/lang/Object;[I)Ljava/util/Map;");
        assertNotNull(pick, g.methods().toString());
        assertEquals(List.of("T[]", "K", "int[]"), pick.params());
        assertFalse(pick.calls().contains("hidden"), "an anonymous class's code is its own");
        assertTrue(pick.calls().contains("new Runnable"));
    }

    @Test
    void theDeployedMethodOnTwoBranches() throws Exception {
        Path repoDir = CodeFixtures.repo(dir.resolve("r1"));
        assumeTrue(repoDir != null, "git isn't installed here");
        GitRepo repo = GitRepo.open(repoDir);
        assertEquals("main", repo.current());
        try (JavaProgram p = JavaProgram.open(Deployed.open(built.springBoot()), null, null)) {
            JavaProgram.Located total = p.locate("com/acme/orders/OrderService", "total", WARN);
            String onMain = p.branch(total, repo, "main", WARN, 40);
            assertTrue(onMain.startsWith("On main ("), onMain);
            assertTrue(onMain.contains(": looks unchanged.\nSource on main: src/main/java/com/acme/orders/OrderService.java"),
                    onMain);
            assertTrue(onMain.contains(">> " + WARN + " | "), onMain);

            String onNext = p.branch(total, repo, "next", WARN, 40);
            assertTrue(onNext.contains(": changed: "), onNext);
            assertTrue(onNext.contains("the deployed method has the text \" too big: \", the branch's doesn't"), onNext);
            assertTrue(onNext.contains("the branch's method calls validate(), the deployed one doesn't"), onNext);
            assertTrue(onNext.contains("LOG.warn(\"Order for {} is over the limit: {}\", customer, sum);"), onNext);
            assertFalse(onNext.contains(">> "), "nothing marked on code that changed: " + onNext);

            JavaProgram.Located cancel = p.locate("com/acme/orders/OrderService", "cancel", CANCEL_INFO);
            String moved = p.branch(cancel, repo, "next", CANCEL_INFO, 40);
            int there = lineOf(ORDERS_V2, "Cancelling order");
            assertTrue(moved.contains(": moved: the same code " + (there - CANCEL_INFO) + " lines lower in the file."),
                    moved);
            assertTrue(moved.contains(">> " + there + " | "), moved);

            JavaProgram.Located remove = p.locate("com/acme/orders/OrderService", "remove", 0);
            String gone = p.branch(remove, repo, "next", 0, 40);
            assertTrue(gone.contains(": gone: src/main/java/com/acme/orders/OrderService.java has no remove(String)."),
                    gone);

            java.io.IOException bad = assertThrows(java.io.IOException.class, () -> p.branch(total, repo, "nope", 0, 40));
            assertTrue(bad.getMessage().contains("No branch, tag or commit nope") && bad.getMessage().contains("next"),
                    bad.getMessage());
            assertThrows(java.io.IOException.class, () -> p.branch(total, repo, "--output=/tmp/x", 0, 40),
                    "never an option for git");

            JavaProgram.Located greet = p.locate("com/acme/greeting/Greeter", "greet", 6);
            String noFile = p.branch(greet, repo, "main", 6, 40);
            assertTrue(noFile.contains("not on the branch: no com/acme/greeting/Greeter.java there"), noFile);
        }
        // read only: the repository is as it was
        assertEquals("main", repo.current());
        assertFalse(Files.exists(repoDir.resolve(".git/index.lock")));
    }

    @Test
    void theCommitAJarWasBuiltFrom() throws Exception {
        Path repoDir = CodeFixtures.repo(dir.resolve("r2"));
        assumeTrue(repoDir != null, "git isn't installed here");
        GitRepo repo = GitRepo.open(repoDir);
        String mainCommit = repo.resolve("main");
        String nextCommit = repo.resolve("next");
        // built on 30 November: only the commit on main was made before it, also when looking on next
        try (JavaProgram p = JavaProgram.open(Deployed.open(built.springBoot()), null, null)) {
            String onNext = p.builtFrom(repo, "next", null);
            assertTrue(onNext.contains(": commit " + mainCommit.substring(0, 10) + " ("), onNext);
            assertTrue(onNext.contains("\"Orders as released\""), onNext);
            assertTrue(onNext.contains("methods compared fit"), onNext);
        }
        // a build of next, a day later: both commits were made before it, next's fits
        CodeFixtures.Built v2 = CodeFixtures.build(dir.resolve("built-v2"), ORDERS_V2);
        v2.buildTime = "2026-12-01T10\\:00\\:00Z";
        try (JavaProgram p = JavaProgram.open(Deployed.open(v2.springBoot()), null, null)) {
            String onNext = p.builtFrom(repo, "next", null);
            assertTrue(onNext.contains(": commit " + nextCommit.substring(0, 10)), onNext);
            String onMain = p.builtFrom(repo, "main", null);
            assertTrue(onMain.contains("no exact match") || onMain.contains("no match"), onMain);
            assertFalse(onMain.contains(": commit "), onMain);
        }
    }

    @Test
    void twoBuildsComparedMethodByMethod() throws Exception {
        CodeFixtures.Built v2 = CodeFixtures.build(dir.resolve("built-v2b"), ORDERS_V2);
        try (JavaProgram a = JavaProgram.open(Deployed.open(built.springBoot()), null, null);
             JavaProgram b = JavaProgram.open(Deployed.open(v2.springBoot()), null, null)) {
            JarDiff.Result r = JarDiff.compare(a, b, "");
            assertEquals(List.of("com.acme.orders.OrderService.total(List, String)"),
                    r.changed().stream().map(JarDiff.Change::name).toList(), "cancel only moved: not changed");
            assertEquals(List.of("com.acme.orders.OrderService.validate(List)"),
                    r.added().stream().map(JarDiff.Change::name).toList());
            assertEquals(List.of("com.acme.orders.OrderService.remove(String)"),
                    r.removed().stream().map(JarDiff.Change::name).toList());
            assertEquals(1, r.classesChanged());
            assertEquals(List.of(), r.libraries());
            assertEquals(0, JarDiff.compare(a, b, "com.acme.log").changed().size(), "filtered");
        }
        assertEquals(List.of("greeting 1.2.3 → 1.3.0", "added jackson 2.17", "removed old 1"), JarDiff.libraries(
                List.of(new Deployed.Library("g.jar", "greeting", "1.2.3", ""), new Deployed.Library("o.jar", "old", "1", "")),
                List.of(new Deployed.Library("g.jar", "greeting", "1.3.0", ""), new Deployed.Library("j.jar", "jackson",
                        "2.17", ""))));
    }

    // ---------------------------------------------------------------- log lines

    @Test
    void theCodeThatWroteALogLine() throws Exception {
        try (JavaProgram p = JavaProgram.open(Deployed.open(built.springBoot()), null, null)) {
            String concat = p.origin("2026-11-30 10:15:01 WARN com.acme.orders.OrderService - Order for bob too big: 120",
                    5, true, 40);
            assertTrue(concat.contains("1. com.acme.orders.OrderService.total(List, String) line " + WARN
                    + ": \"Order for {} too big: {}\", logged with com.acme.log.Log.warn"), concat);
            assertTrue(concat.contains(">> " + WARN + " | "), concat);
            assertFalse(concat.contains("Main.main"), "not words that happen to be in it: " + concat);

            String format = p.origin("Cancelling order A-17 because of reason 3", 5, false, 40);
            assertTrue(format.contains("1. com.acme.orders.OrderService.cancel(String, int) line " + CANCEL_INFO
                    + ": \"Cancelling order {} because of reason {}\", logged with com.acme.log.Log.info"), format);
            assertFalse(format.contains("```"), "no code when not asked");

            String printf = p.origin("cancelled A-17 (3)", 5, false, 40);
            assertTrue(printf.contains("1. com.acme.orders.OrderService.cancel(String, int) line "
                    + lineOf(ORDERS_V1, "String.format(") + ": \"cancelled %s (%d)\""), printf);

            String thrown = p.origin("java.lang.IllegalStateException: order too big for bob", 5, false, 40);
            assertTrue(thrown.contains("1. com.acme.orders.OrderService.total(List, String) line " + THROW
                    + ": \"order too big for {}\", the message of a java.lang.IllegalStateException it makes"), thrown);

            String lambda = p.origin("Later for A-17", 5, false, 40);
            assertTrue(lambda.contains("OrderService.lambda$later$0(String) line " + lineOf(ORDERS_V1, "Later for")),
                    lambda);

            String part = p.origin("because of reason", 5, false, 40);
            assertTrue(part.contains("cancel(String, int)"), "part of a message: " + part);

            String none = p.origin("Something nobody wrote at all", 5, true, 40);
            assertTrue(none.startsWith("No method of orders.jar's own"), none);
        }
    }
}
