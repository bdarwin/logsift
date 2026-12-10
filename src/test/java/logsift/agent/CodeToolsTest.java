package logsift.agent;

import static logsift.code.CodeFixtures.ORDERS_V1;
import static logsift.code.CodeFixtures.lineOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import logsift.code.CodeFixtures;
import logsift.core.RemoteMirror;
import logsift.embed.LogsiftTools;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/**
 * The code tools as an agent calls them: what a jar is, the code at a stack frame (with a branch
 * of the repository), the code that wrote a log line; inside the folders agents may read, masked,
 * a running JVM's jar and a jar on a server only after the person's yes; through MCP and the
 * embedding API too.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CodeToolsTest {
    static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");

    @TempDir
    static Path dir;
    Path home;
    Path jar;
    Path repo;
    CodeFixtures.Built built;
    Workspace w;
    final List<String> asked = new ArrayList<>();

    static final int WARN = lineOf(ORDERS_V1, "LOG.warn(");

    @BeforeAll
    void build() throws Exception {
        built = CodeFixtures.build(dir.resolve("work"));
        jar = built.springBoot();
        repo = CodeFixtures.repo(dir.resolve("work"));
        home = Files.createDirectories(dir.resolve("home"));
    }

    @BeforeEach
    void start() {
        asked.clear();
        w = workspace(List.of(dir.resolve("work")));
    }

    private Workspace workspace(List<Path> roots) {
        return new Workspace(new Workspace.Options(new Scope(roots, dir), Masking.Options.DEFAULT,
                Workspace.DEFAULT_MAX_CHARS, 120_000, List.of(), null, home));
    }

    @AfterEach
    void stop() {
        w.close();
    }

    private String call(Tool t, Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        ToolCall c = ToolCall.run(t, new Tool.Args(m), w);
        return (c.failed() ? "FAILED " : "") + c.text();
    }

    private void saying(boolean yes) {
        w.setGate(new Workspace.Gate() {
            @Override
            public void allow(String what, Path where) {
            }

            @Override
            public void approve(String what, String key, String detail) throws Tool.Failure {
                asked.add(what + " | " + detail);
                if (!yes) {
                    throw new Tool.Failure("The person said no to: " + what + ".");
                }
            }
        });
    }

    /** Whether {@code code} marks source line {@code line}. */
    private static boolean marks(String code, int line) {
        return Pattern.compile("(?m)^>> +" + line + " \\| ").matcher(code).find();
    }

    @Test
    void offeredReadOnlyAndInEveryList() {
        List<String> names = LogTools.all().stream().map(Tool::name).toList();
        for (Tool t : CodeTools.all()) {
            assertTrue(t.readOnly(), t.name());
            assertTrue(names.contains(t.name()), t.name());
            assertTrue(Guide.EXAMPLES.containsKey(t.name()), "a guide example for " + t.name());
        }
        assertEquals(List.of("jar_info", "code_for", "log_origin", "regression_for", "code_hotspots"),
                CodeTools.all().stream().map(Tool::name).toList());
    }

    @Test
    void jarInfoSaysWhatTheJarIs() throws Exception {
        String r = call(CodeTools.JAR_INFO, "jar", jar.toString());
        assertTrue(r.startsWith("orders.jar: a Spring Boot jar, "), r);
        assertTrue(r.contains("Built: 2026-11-30T10:12:00Z (build.time)\nVersion: 1.4.2\nNo commit is recorded in it"), r);
        assertTrue(r.contains("Its own classes: 4 (in orders.jar!BOOT-INF/classes), compiled for Java 21, all with line "
                + "numbers."), r);
        assertTrue(r.contains("Packages: com.acme.orders (3), com.acme.log (1)."), r);
        assertTrue(r.contains("| com.acme:greeting | 1.2.3 | BOOT-INF/lib/greeting-1.2.3.jar |"), r);
        assertTrue(r.contains("| acme-util | 0.9.1 | BOOT-INF/lib/acme-util.jar |"), r);
        assertTrue(r.contains("- Spring-Boot-Version: 3.3.4"), r);
        String filtered = call(CodeTools.JAR_INFO, "jar", jar.toString(), "filter", "util");
        assertTrue(filtered.contains("Libraries: 2, 1 with \"util\" in the name") && !filtered.contains("greeting-1.2.3"),
                filtered);
        // the index is cached in Logsift's folder
        try (var s = Files.list(home.resolve("cache/code"))) {
            assertTrue(s.anyMatch(f -> f.toString().endsWith(".idx")));
        }
    }

    @Test
    void codeForAFrameAndAWholeStackTrace() {
        String trace = "java.lang.IllegalStateException: order too big for bob\n"
                + "\tat com.acme.orders.OrderService.total(OrderService.java:" + (WARN + 1) + ")\n"
                + "\tat com.acme.orders.Main.main(Main.java:5)\n";
        String r = call(CodeTools.CODE_FOR, "jar", jar.toString(), "frame", trace);
        assertTrue(r.startsWith("The first frame in the program's code: com.acme.orders.OrderService.total("
                + "OrderService.java:" + (WARN + 1) + ")\n"), r);
        assertTrue(marks(r, WARN + 1), r);
        assertTrue(r.contains("throw new IllegalStateException(\"order too big for \" + customer);"), r);
        assertTrue(r.contains("With repo (and branch), the same method on a branch of the source."), r);
        String byClass = call(CodeTools.CODE_FOR, "jar", jar.toString(), "class", "OrderService", "method", "cancel");
        assertTrue(byClass.startsWith("com.acme.orders.OrderService.cancel(String, int), in "), byClass);
        String missing = call(CodeTools.CODE_FOR, "jar", jar.toString());
        assertTrue(missing.startsWith("FAILED Give frame"), missing);
        String noClass = call(CodeTools.CODE_FOR, "jar", jar.toString(), "class", "Nope", "line", 3);
        assertTrue(noClass.startsWith("FAILED No class Nope in orders.jar"), noClass);
        String other = call(CodeTools.CODE_FOR, "jar", jar.toString(), "frame", "at org.other.Thing.run(Thing.java:3)");
        assertTrue(other.startsWith("FAILED None of the 1 frame is in orders.jar"), other);
    }

    @Test
    void codeForWithABranch() {
        assumeTrue(repo != null, "git isn't installed here");
        String r = call(CodeTools.CODE_FOR, "jar", jar.toString(), "frame",
                "at com.acme.orders.OrderService.total(OrderService.java:" + WARN + ")", "repo", repo.toString(),
                "branch", "next");
        assertTrue(r.contains("On next ("), r);
        assertTrue(r.contains(": changed: "), r);
        assertTrue(r.contains("validate()"), r);
        String current = call(CodeTools.CODE_FOR, "jar", jar.toString(), "class", "com.acme.orders.OrderService",
                "method", "total", "line", WARN, "repo", repo.toString());
        assertTrue(current.contains("On main (") && current.contains("looks unchanged"), "the checked-out branch: " + current);
        String noRepo = call(CodeTools.CODE_FOR, "jar", jar.toString(), "class", "OrderService", "method", "total",
                "branch", "next");
        assertTrue(noRepo.startsWith("FAILED branch needs repo"), noRepo);
    }

    @Test
    void logOriginFindsTheLoggingCall() {
        String r = call(CodeTools.LOG_ORIGIN, "jar", jar.toString(), "message",
                "2026-11-30 10:15:01 WARN com.acme.orders.OrderService - Order for bob too big: 120");
        assertTrue(r.contains("1. com.acme.orders.OrderService.total(List, String) line " + WARN
                + ": \"Order for {} too big: {}\", logged with com.acme.log.Log.warn"), r);
        assertTrue(marks(r, WARN), r);
        String missing = call(CodeTools.LOG_ORIGIN, "jar", jar.toString());
        assertEquals("FAILED Missing argument: message", missing);
    }

    @Test
    void jarInfoFindsTheCommitItWasBuiltFrom() throws Exception {
        assumeTrue(repo != null, "git isn't installed here");
        String r = call(CodeTools.JAR_INFO, "jar", jar.toString(), "repo", repo.toString(), "branch", "next");
        assertTrue(r.contains("Built from, on next of "), r);
        assertTrue(r.contains("\"Orders as released\""), r);
    }

    @Test
    void regressionForTwoBuilds() throws Exception {
        CodeFixtures.Built v2 = CodeFixtures.build(dir.resolve("work/v2"), CodeFixtures.ORDERS_V2);
        Path after = v2.springBoot();
        String r = call(CodeTools.REGRESSION_FOR, "before", jar.toString(), "after", after.toString());
        assertTrue(r.startsWith(jar.toRealPath() + " → " + after.toRealPath() + ": 1 of 4 classes differ: 1 methods "
                + "changed, 1 added, 1 removed"), r);
        assertTrue(r.contains("| com.acme.orders.OrderService.total(List, String) | lines 10–18 | lines 10–19 |"), r);
        assertTrue(r.contains("- com.acme.orders.OrderService.validate(List), lines "), r);
        assertTrue(r.contains("Removed:\n- com.acme.orders.OrderService.remove(String), line 27"), r);
        assertTrue(r.contains("Libraries: the same versions."), r);
        String missing = call(CodeTools.REGRESSION_FOR, "before", jar.toString());
        assertEquals("FAILED Missing argument: after", missing);
    }

    @Test
    void hotspotsOfAProfileInTheProgramsOwnCode() throws Exception {
        Path profile = Files.writeString(dir.resolve("work/orders.collapsed"), """
                java.lang.Thread.run;com.acme.orders.Main.main;com.acme.orders.OrderService.total 70
                java.lang.Thread.run;com.acme.orders.Main.main;com.acme.orders.OrderService.cancel;com.acme.log.Log.info;java.io.PrintStream.println 25
                java.lang.Thread.run;org.other.Lib.work 5
                """);
        String r = call(CodeTools.CODE_HOTSPOTS, "jar", jar.toString(), "profile", profile.toString());
        assertTrue(r.contains("| com.acme.orders.OrderService.total(List, String) | 70.0% | 70.0% | lines 10–18 |"), r);
        assertTrue(r.contains("| com.acme.orders.OrderService.cancel(String, int) | 0.0% | 25.0% |"), r);
        assertFalse(r.contains("org.other") || r.contains("Thread.run"), "only the program's own: " + r);
        assertTrue(r.contains("The hottest:\ncom.acme.orders.OrderService.total(List, String), in "), r);
    }

    @Test
    void secretsInCodeAreMasked() {
        int describe = lineOf(ORDERS_V1, "password=hunter2secret");
        String r = call(CodeTools.CODE_FOR, "jar", jar.toString(), "class", "OrderService.Line", "method", "describe");
        assertTrue(r.contains("describe(int qty)"), r);
        assertFalse(r.contains("hunter2secret"), r);
        assertTrue(r.contains("Logsift masked"), r);
        String origin = call(CodeTools.LOG_ORIGIN, "jar", jar.toString(), "message", "3 x A-1 (password=hunter2secret)");
        assertFalse(origin.contains("hunter2secret"), origin);
        assertTrue(origin.contains("describe(int) line " + describe), origin);
    }

    @Test
    void onlyInsideTheFoldersAgentsMayRead() {
        w.close();
        w = workspace(List.of(home));
        String r = call(CodeTools.JAR_INFO, "jar", jar.toString());
        assertTrue(r.startsWith("FAILED Outside the folders Logsift may read for agents"), r);
        if (repo != null) {
            w.close();
            w = workspace(List.of(jar.getParent()));
            String rr = call(CodeTools.CODE_FOR, "jar", jar.toString(), "class", "OrderService", "method", "total",
                    "repo", repo.toString());
            assertTrue(rr.startsWith("FAILED Outside the folders"), rr);
        }
        String nothing = call(CodeTools.JAR_INFO);
        assertTrue(nothing.startsWith("FAILED Give jar"), nothing);
    }

    @Test
    void aJarFoundByTheServicesLogLocations() throws Exception {
        Path svc = built.plain().getParent();
        Path logs = Files.createDirectories(svc.resolve("logs"));
        LogCatalog.Service orders = new LogCatalog.Service("orders", "Takes orders", List.of(logs.toString()), List.of(),
                "UTC", "");
        LogCatalog c = LogCatalog.of(List.of(new LogCatalog.Entry(orders, dir.resolve("logs.json"), false)));
        w.setCatalog(() -> c);
        String r = call(CodeTools.JAR_INFO, "jar", "orders");
        assertTrue(r.startsWith("orders.jar: a jar, "), r);
        assertTrue(r.contains("| com.acme:greeting | 1.2.3 | " + svc.resolve("lib/greeting-1.2.3.jar").toRealPath() + " |"), r);
    }

    @Test
    void aRunningJvmsJarOnlyWithThePersonsYes() throws Exception {
        assumeTrue(logsift.jvm.LocalJvms.canAttach(), "attaching to JVMs isn't possible here");
        Path plain = built.plain();
        String java = Path.of(System.getProperty("java.home"), "bin", WINDOWS ? "java.exe" : "java").toString();
        Process p = new ProcessBuilder(java, "-Xmx32m", "-jar", plain.toString(), "120000").redirectErrorStream(true)
                .start();
        try {
            java.io.BufferedReader out = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
            assertEquals("Hello, orders", out.readLine());
            String list = call(JvmTools.LIST_JVMS);
            Matcher m = Pattern.compile("(jvm:\\d+) .*\\(pid " + p.pid() + "\\)").matcher(list);
            assertTrue(m.find(), list);
            String handle = m.group(1);
            String nobody = call(CodeTools.JAR_INFO, "jvm", handle);
            assertTrue(nobody.startsWith("FAILED") && nobody.contains("can't be asked here"), nobody);
            saying(false);
            String no = call(CodeTools.JAR_INFO, "jvm", handle);
            assertTrue(no.contains("The person said no to: read the class path of"), no);
            saying(true);
            String r = call(CodeTools.CODE_FOR, "jvm", handle, "frame", "at com.acme.greeting.Greeter.greet(Greeter.java:8)");
            assertTrue(r.contains("Greeter.greet(String), line 8, in " + plain.getParent().resolve("lib")
                    .resolve("greeting-1.2.3.jar")), r);
            assertTrue(marks(r, 8), r);
            assertTrue(asked.get(asked.size() - 1).contains("nothing is paused or changed"), asked.toString());
        } finally {
            p.destroy();
            p.waitFor();
        }
    }

    @Test
    void aJarOnAServerIsCopiedOnlyWithThePersonsYesAndLeftThere() throws Exception {
        assumeFalse(WINDOWS, "the test's SSH server runs a Unix shell");
        Path serverRoot = Files.createTempDirectory(dir, "server-");
        Path there = Files.copy(jar, serverRoot.resolve("orders.jar"));
        SshServer server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0);
        server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider(serverRoot.resolve("hostkey.ser")));
        server.setPasswordAuthenticator((user, password, session) -> user.equals("ops") && password.equals("pw"));
        server.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
        server.setCommandFactory((channel, command) -> new org.apache.sshd.server.shell.ProcessShellFactory(command,
                "/bin/sh", "-c", command).createShell(channel));
        server.start();
        try {
            w.setJvms(new JvmReach(w) {
                @Override
                protected RemoteMirror.Target sshSignIn(Place p) {
                    return new RemoteMirror.Target(p.host(), p.port(), p.user(), "", "pw", null, null);
                }

                @Override
                protected boolean trustHost(String message) {
                    return true;
                }

                @Override
                protected Path knownHosts() {
                    return null;
                }
            });
            String address = "ops@127.0.0.1:" + server.getPort();
            String nobody = call(CodeTools.JAR_INFO, "jar", there.toString(), "server", address);
            assertTrue(nobody.startsWith("FAILED") && nobody.contains("can't be asked here"), nobody);
            saying(true);
            String r = call(CodeTools.LOG_ORIGIN, "jar", there.toString(), "server", address, "message",
                    "Cancelling order A-17 because of reason 3", "code", false);
            assertTrue(r.contains("1. com.acme.orders.OrderService.cancel(String, int)"), r);
            assertTrue(r.contains("the strings of orders.jar from 127.0.0.1's own 4 classes"), r);
            assertEquals(2, asked.size(), asked.toString());
            assertTrue(asked.get(0).startsWith("connect to 127.0.0.1 over SSH to look at the jar"), asked.toString());
            assertTrue(asked.get(1).startsWith("copy the jar orders.jar ("), asked.toString());
            assertTrue(Files.exists(there), "the jar stays on the server");
            Path copies = home.resolve("cache/code-jars");
            try (var s = Files.walk(copies)) {
                assertTrue(s.anyMatch(f -> f.getFileName().toString().endsWith("orders.jar")), "kept in Logsift's folder");
            }
            // the same jar again: not copied again
            asked.clear();
            call(CodeTools.JAR_INFO, "jar", there.toString(), "server", address);
            assertTrue(asked.stream().noneMatch(a -> a.startsWith("copy")), asked.toString());
            String relative = call(CodeTools.JAR_INFO, "jar", "orders.jar", "server", address);
            assertTrue(relative.startsWith("FAILED Give the jar's full path"), relative);
        } finally {
            server.stop(true);
        }
    }

    @Test
    void throughMcpAndTheEmbeddingApi() throws Exception {
        try (LogsiftTools t = LogsiftTools.builder().home(home).root(dir.resolve("work")).waitMillis(60_000).build()) {
            assertTrue(t.tools().stream().anyMatch(x -> x.name().equals("code_for")));
            LogsiftTools.Result r = t.call("log_origin", Map.of("jar", jar.toString(), "message",
                    "Order for bob too big: 120", "code", false));
            assertFalse(r.error(), r.text());
            assertTrue(r.text().contains("OrderService.total(List, String) line " + WARN), r.text());
            LogsiftTools.Result j = t.callJson("code_for", "{\"jar\": \"" + jar.toString().replace("\\", "\\\\")
                    + "\", \"class\": \"OrderService\", \"line\": " + WARN + "}");
            assertFalse(j.error(), j.text());
            assertTrue(marks(j.text(), WARN), j.text());
            assertTrue(t.guide().contains("### code_for"), "the guide teaches it");
            // over MCP, in the same process
            String req = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"jar_info\","
                    + "\"arguments\":{\"jar\":\"" + jar.toString().replace("\\", "\\\\") + "\"}}}\n";
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            t.serveMcp(new java.io.ByteArrayInputStream(req.getBytes(java.nio.charset.StandardCharsets.UTF_8)), out);
            String answer = out.toString(java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(answer.contains("orders.jar: a Spring Boot jar"), answer);
            assertTrue(answer.contains("\"isError\":false"), answer);
        }
    }
}
