package logsift.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import logsift.core.RemoteMirror;
import logsift.heap.LeakApp;
import logsift.jvm.RemoteHeaps;
import logsift.jvm.SshJvms;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.forward.AcceptAllForwardingFilter;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.server.shell.ProcessShellFactory;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/**
 * The heap dump tools as an agent uses them on the dump of a program with a known leak (LeakApp):
 * why an object is alive, what it holds, the waste, the classes, the map; one reading of the dump
 * for all of them; and a dump on a "server" (an SSH server in the test, running commands here with
 * its own HOME), read there or copied here only after the person's yes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HeapToolsTest {
    static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");

    @TempDir
    static Path dir;
    Path dump;
    Path other;
    Workspace w;
    final List<String> asked = new ArrayList<>();

    @BeforeAll
    void dumps() throws Exception {
        dump = dir.resolve("shop.hprof");
        LeakApp.run(dump, dir.resolve("shop-histogram.txt"));
        other = dir.resolve("small.hprof");
        LeakApp.run(other, dir.resolve("small-histogram.txt"), 2_000);
    }

    @BeforeEach
    void start() {
        asked.clear();
        w = new Workspace(new Workspace.Options(new Scope(List.of(dir), dir), Masking.Options.DEFAULT,
                Workspace.DEFAULT_MAX_CHARS, 120_000, List.of(), null));
    }

    @AfterEach
    void stop() {
        w.close();
    }

    private String call(Tool t, Map<String, Object> args) {
        ToolCall c = ToolCall.run(t, new Tool.Args(args), w);
        return (c.failed() ? "FAILED " : "") + c.text();
    }

    private String call(Tool t, Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return call(t, m);
    }

    private void saying(boolean yes) {
        w.setGate(new Workspace.Gate() {
            @Override
            public void allow(String what, Path where) {
            }

            @Override
            public void approve(String what, String key, String detail) throws Tool.Failure {
                asked.add(what + " | key=" + key + " | " + detail);
                if (!yes) {
                    throw new Tool.Failure("The person said no to: " + what + ".");
                }
            }
        });
    }

    private static String first(String regex, String text) {
        Matcher m = Pattern.compile(regex).matcher(text);
        assertTrue(m.find(), regex + " in " + text);
        return m.group(1);
    }

    @Test
    void offeredReadOnlyWithTheDumpArguments() {
        List<String> names = LogTools.all().stream().map(Tool::name).toList();
        for (Tool t : HeapTools.all()) {
            assertTrue(names.contains(t.name()), t.name());
            assertTrue(t.readOnly(), t.name());
            @SuppressWarnings("unchecked")
            Map<String, Object> props = (Map<String, Object>) t.inputSchema().get("properties");
            for (String p : List.of("path", "server", "on_server", "index_folder", "max_chars")) {
                assertTrue(props.containsKey(p), t.name() + " takes " + p);
            }
        }
        assertEquals(List.of("analyze_heap_dump", "heap_why_alive", "heap_objects", "heap_waste", "heap_classes",
                "heap_map", "heap_threads"), HeapTools.all().stream().map(Tool::name).toList());
    }

    @Test
    void theThreadsInTheDumpExplainedWithTheirStacks() {
        String all = call(HeapTools.HEAP_THREADS, "path", dump.toString());
        assertFalse(all.startsWith("FAILED"), all);
        assertTrue(all.matches("(?s)\\d+ threads? in shop\\.hprof\\..*"), all);
        assertTrue(all.contains("thread dump. "), "explained as analyze_threads explains a dump: " + all);
        assertTrue(all.contains("\nThe threads:\n"), all);
        assertTrue(all.contains("LeakApp.main"), "the main thread's stack, in the dump when it was written: " + all);

        String brief = call(HeapTools.HEAP_THREADS, "path", dump.toString(), "stacks", false);
        assertFalse(brief.contains("The threads:"), brief);
        assertFalse(brief.contains("LeakApp.main("), "no stacks: " + brief);
        assertTrue(brief.length() < all.length());
    }

    @Test
    void whyTheLeakIsAliveFromAnIdTheSummaryGave() {
        String summary = call(HeapTools.ANALYZE_HEAP_DUMP, "path", dump.toString(), "classes", 3);
        assertTrue(summary.contains("1. One HashMap (20,000 entries) in static LeakApp.CACHE holds"), summary);
        String map = first("1\\. One HashMap \\(20,000 entries\\) in static LeakApp\\.CACHE holds [^\\n]* \\((obj:\\d+)\\)",
                summary);
        assertTrue(summary.contains("More with the same path: heap_why_alive"), summary);

        String why = call(HeapTools.HEAP_WHY_ALIVE, "path", dump.toString(), "object", map);
        assertTrue(why.startsWith("java.util.HashMap (20,000 entries) " + map + ": holds "), why);
        assertTrue(why.contains("GC root: a loaded class (its static fields)"), why);
        assertTrue(why.contains("  ↓ static CACHE\n  java.util.HashMap (20,000 entries) " + map), why);
        assertTrue(why.contains("Who holds it (freeing one of these would free it too)"), why);

        // by class: its biggest object, with the next ones to look at
        String session = call(HeapTools.HEAP_WHY_ALIVE, "path", dump.toString(), "class", "LeakApp.Session");
        assertTrue(session.startsWith("The biggest of 20,000 logsift.heap.LeakApp$Session objects (by what it holds); "
                + "the next: obj:"), session);
        assertTrue(session.contains("↓ static CACHE"), session);
        assertTrue(session.contains("HashMap (20,000 entries) " + map), "held by the map: " + session);
        String bySimple = call(HeapTools.HEAP_WHY_ALIVE, "path", dump.toString(), "class", "Session");
        assertFalse(bySimple.startsWith("FAILED"), bySimple);
    }

    @Test
    void drillsIntoWhatObjectsHold() {
        String top = call(HeapTools.HEAP_OBJECTS, "path", dump.toString(), "limit", 5);
        assertTrue(top.startsWith("The biggest objects of shop.hprof ("), top);
        assertTrue(top.contains("| object | id | holds | share | itself | holds directly |"), top);
        assertEquals(5, top.lines().filter(l -> l.matches("\\| .* \\| obj:\\d+ \\| .*")).count(), top);
        assertTrue(top.contains("smaller (skip=5 for the next)"), top);
        String biggest = first("\\| [^|]* \\| (obj:\\d+) \\|", top);

        String held = call(HeapTools.HEAP_OBJECTS, "path", dump.toString(), "object", biggest, "limit", 3);
        assertTrue(held.contains("What it holds, biggest first ("), held);
        assertTrue(held.contains("Held by "), held);
        String page2 = call(HeapTools.HEAP_OBJECTS, "path", dump.toString(), "limit", 5, "skip", 5);
        assertFalse(page2.contains("| " + biggest + " |"), page2);
        assertTrue(page2.contains("smaller (skip=10 for the next)"), page2);
        String past = call(HeapTools.HEAP_OBJECTS, "path", dump.toString(), "skip", 9_000_000);
        assertTrue(past.contains("Nothing after skip=9000000"), past);
    }

    @Test
    void theWasteAsTheTabShowsIt() {
        String waste = call(HeapTools.HEAP_WASTE, "path", dump.toString(), "limit", 5);
        assertTrue(waste.contains("is spent for nothing in shop.hprof"), waste);
        assertTrue(waste.contains("Copies of the same strings, most wasted first:"), waste);
        assertTrue(waste.matches("(?s).*\\| \"ACTIVE\" \\| 20,00\\d \\| .*"), waste);
        assertTrue(waste.contains("Empty and mostly empty collections, most wasted first:"), waste);
        assertTrue(waste.contains("ArrayDeque"), waste);
        String sample = first("\\| \"ACTIVE\" \\|[^\\n]*\\| (obj:\\d+) \\|", waste);
        String why = call(HeapTools.HEAP_WHY_ALIVE, "path", dump.toString(), "object", sample);
        assertTrue(why.startsWith("String \"ACTIVE\" " + sample), why);
    }

    @Test
    void classesFilteredAndSorted() {
        String c = call(HeapTools.HEAP_CLASSES, "path", dump.toString(), "filter", "leakapp", "sort", "count");
        assertTrue(c.contains("with \"leakapp\" in the name, by count."), c);
        List<String> rows = c.lines().filter(l -> l.startsWith("| logsift")).toList();
        assertTrue(rows.get(0).startsWith("| logsift.heap.LeakApp$Session | 20,000 | "), c);
        assertTrue(rows.stream().allMatch(l -> l.toLowerCase().contains("leakapp")), c);
        String byRetained = call(HeapTools.HEAP_CLASSES, "path", dump.toString(), "limit", 3);
        assertTrue(byRetained.contains("more (a filter, or a bigger limit)"), byRetained);
        assertTrue(call(HeapTools.HEAP_CLASSES, "path", dump.toString(), "sort", "colour").startsWith("FAILED sort must"));
        assertTrue(call(HeapTools.HEAP_CLASSES, "path", dump.toString(), "filter", "NoSuchThing").endsWith("None."));
    }

    @Test
    void theMapInWords() {
        String map = call(HeapTools.HEAP_MAP, "path", dump.toString());
        assertTrue(map.startsWith("Map of shop.hprof: "), map);
        assertTrue(map.contains("HashMap (20,000 entries) (obj:"), map);
        assertTrue(map.contains("20,000 × LeakApp.Session (e.g. obj:"), "a group of one class, nested: " + map);
        String mapId = first("HashMap \\(20,000 entries\\) \\((obj:\\d+)\\)", map);
        String inside = call(HeapTools.HEAP_MAP, "path", dump.toString(), "object", mapId, "limit", 2);
        assertTrue(inside.startsWith("Map of what HashMap (20,000 entries) " + mapId + " holds: "), inside);
    }

    @Test
    void badArgumentsAndUnknownIds() {
        String p = dump.toString();
        fails("FAILED Give object", HeapTools.HEAP_WHY_ALIVE, "path", p);
        fails("FAILED Give object", HeapTools.HEAP_WHY_ALIVE, "path", p, "object", "obj:1", "class", "X");
        fails("FAILED No object obj:999999999 in shop.hprof (its ids go from obj:0 to obj:", HeapTools.HEAP_WHY_ALIVE,
                "path", p, "object", "obj:999999999");
        fails("FAILED object must be an id like obj:1234", HeapTools.HEAP_OBJECTS, "path", p, "object", "the map");
        fails("FAILED No class NoSuchClass has objects", HeapTools.HEAP_WHY_ALIVE, "path", p, "class", "NoSuchClass");
        fails("FAILED Several classes match Node: ", HeapTools.HEAP_WHY_ALIVE, "path", p, "class", "Node");
        fails("FAILED limit must be between", HeapTools.HEAP_OBJECTS, "path", p, "limit", 0);
        fails("FAILED Not found", HeapTools.HEAP_MAP, "path", dir.resolve("none.hprof").toString());
        fails("FAILED Could not read shop-histogram.txt as a heap dump", HeapTools.HEAP_WASTE, "path",
                dir.resolve("shop-histogram.txt").toString());
        fails("FAILED on_server is only for a dump on a server", HeapTools.HEAP_WASTE, "path", p, "on_server",
                "copy_here");
        Path outside = dir.getParent().resolve("elsewhere-" + System.nanoTime() + ".hprof");
        fails("FAILED", HeapTools.HEAP_CLASSES, "path", outside.toString());
        fails("FAILED Give the dump's full path on prod-7", HeapTools.HEAP_CLASSES, "server", "prod-7", "path",
                "relative.hprof");
        fails("FAILED server must be", HeapTools.HEAP_CLASSES, "path", "/x.hprof", "server", "a b");
        fails("FAILED on_server must be read_there or copy_here", HeapTools.HEAP_CLASSES, "path", "/x.hprof", "server",
                "prod-7", "on_server", "fly");
    }

    private void fails(String prefix, Tool t, Object... kv) {
        String r = call(t, kv);
        assertTrue(r.startsWith(prefix), prefix + " … but: " + r);
    }

    @Test
    void oneReadingForEveryToolAndOldOnesClosed() throws Exception {
        OpenHeaps.Open a = HeapTools.dump(new Tool.Args(Map.of("path", dump.toString())), w);
        w.heaps().release(a);
        call(HeapTools.HEAP_CLASSES, "path", dump.toString());
        call(HeapTools.HEAP_WASTE, "path", dump.toString());
        call(HeapTools.ANALYZE_HEAP_DUMP, "path", dump.toString(), "classes", 2);
        OpenHeaps.Open b = HeapTools.dump(new Tool.Args(Map.of("path", dump.toString())), w);
        w.heaps().release(b);
        assertSame(a.model, b.model, "read once for all the tools");
        assertEquals(1, w.heaps().openKeys().size());

        w.heaps().keep = 1;
        String small = call(HeapTools.HEAP_CLASSES, "path", other.toString(), "limit", 1);
        assertTrue(small.contains("small.hprof"), small);
        assertEquals(1, w.heaps().openKeys().size(), "the least recently used one is closed");
        long until = System.currentTimeMillis() + 10_000;
        while (!a.isClosed() && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertTrue(a.isClosed());
        OpenHeaps.Open again = HeapTools.dump(new Tool.Args(Map.of("path", dump.toString())), w);
        w.heaps().release(again);
        assertNotSame(a.model, again.model, "read again after it was closed");
        String why = call(HeapTools.HEAP_WHY_ALIVE, "path", dump.toString(), "class", "java.util.HashMap");
        assertFalse(why.startsWith("FAILED"), why);
    }

    @Test
    void aBigDumpSaysCallAgain() throws Exception {
        Workspace quick = new Workspace(new Workspace.Options(new Scope(List.of(dir), dir), Masking.Options.DEFAULT,
                Workspace.DEFAULT_MAX_CHARS, 0, List.of(), null));
        try {
            ToolCall c = ToolCall.run(HeapTools.HEAP_CLASSES, new Tool.Args(Map.of("path", dump.toString())), quick);
            String r = c.text();
            for (int i = 0; i < 600 && r.startsWith("Still "); i++) {
                assertTrue(r.equals("Still reading the heap dump shop.hprof. Call the same tool again in a few seconds."),
                        r);
                Thread.sleep(50);
                r = ToolCall.run(HeapTools.HEAP_CLASSES, new Tool.Args(Map.of("path", dump.toString())), quick).text();
            }
            assertTrue(r.contains("classes with objects in shop.hprof"), r);
        } finally {
            quick.close();
        }
    }

    // ---------------------------------------------------------------- a dump on a server

    @Test
    void aDumpOnAServerIsReadThereOnlyAfterTheyAgree() throws Exception {
        assumeFalse(WINDOWS, "needs a Unix shell");
        try (Server s = new Server()) {
            s.reach(w);
            String remote = s.dump.toString();
            // nobody to ask: no connection at all
            String refused = call(HeapTools.HEAP_CLASSES, "path", remote, "server", s.address());
            assertTrue(refused.startsWith("FAILED This needs the person's OK"), refused);
            assertEquals(0, s.logins, "not even connected");

            saying(false);
            String no = call(HeapTools.HEAP_CLASSES, "path", remote, "server", s.address());
            assertTrue(no.startsWith("FAILED The person said no to: connect to 127.0.0.1 over SSH"), no);
            assertEquals(0, s.logins);

            asked.clear();
            saying(true);
            String summary = call(HeapTools.ANALYZE_HEAP_DUMP, "path", remote, "server", s.address());
            assertTrue(summary.startsWith("app.hprof (read on 127.0.0.1): "), summary);
            assertTrue(summary.contains("in static LeakApp.CACHE"), summary);
            assertTrue(summary.contains("Kept alive in static LeakApp.CACHE"), summary);
            assertEquals(2, asked.size(), asked.toString());
            assertTrue(asked.get(0).startsWith("connect to 127.0.0.1 over SSH to look at the heap dump " + remote
                    + " | key=heap:ssh:127.0.0.1"), asked.get(0));
            assertTrue(asked.get(1).startsWith("read the heap dump app.hprof ("), asked.get(1));
            assertTrue(asked.get(1).contains("| key=null | Logsift's heap reader runs there at low priority"),
                    "asked every time, with what it takes: " + asked.get(1));
            assertTrue(Files.exists(s.home.resolve(".logsift/heap")), "the reader runs as that user");

            String map = first("\\((obj:\\d+)\\)", summary);
            String why = call(HeapTools.HEAP_WHY_ALIVE, "path", remote, "server", s.address(), "object", map);
            assertTrue(why.contains("↓ static CACHE"), why);
            String waste = call(HeapTools.HEAP_WASTE, "path", remote, "server", s.address());
            assertTrue(waste.matches("(?s).*\\| \"ACTIVE\" \\| 20,00\\d \\| .*"), waste);
            assertTrue(call(HeapTools.HEAP_MAP, "path", remote, "server", s.address()).contains("20,000 × LeakApp.Session"));
            assertEquals(2, asked.size(), "read once: not asked again " + asked);

            w.close(); // the session ends: the reader it started is stopped, the dump stays
            try (SshJvms look = s.connect()) {
                assertNull(RemoteHeaps.plan(look, remote, null).running(), "stopped");
            }
            assertTrue(Files.exists(s.dump), "nothing removed on the server");
        }
    }

    @Test
    void aDumpOnAServerCanBeCopiedHereInstead() throws Exception {
        assumeFalse(WINDOWS, "needs a Unix shell");
        try (Server s = new Server()) {
            s.reach(w);
            saying(true);
            String missing = call(HeapTools.HEAP_CLASSES, "path", "/no/such.hprof", "server", s.address(),
                    "on_server", "copy_here");
            assertTrue(missing.startsWith("FAILED No file /no/such.hprof on 127.0.0.1"), missing);
            asked.clear();
            String r = call(HeapTools.ANALYZE_HEAP_DUMP, "path", s.dump.toString(), "server", s.address(), "on_server",
                    "copy_here", "classes", 2);
            assertTrue(r.startsWith("app.hprof (copied from 127.0.0.1 to "), r);
            assertTrue(r.contains("in static LeakApp.CACHE"), r);
            assertEquals(2, asked.size(), asked.toString());
            assertTrue(asked.get(1).startsWith("copy the heap dump app.hprof ("), asked.get(1));
            assertTrue(asked.get(1).contains("| key=null | It is read from that server's disk"), asked.get(1));
            assertFalse(Files.exists(s.home.resolve(".logsift/heap")), "no reader started there");
            assertTrue(Files.exists(s.dump), "the dump stays on the server");
        }
    }

    @Test
    void notEnoughRoomThereIsSaidBeforeAnythingStarts() throws Exception {
        assumeFalse(WINDOWS, "needs a Unix shell");
        try (Server s = new Server()) {
            s.reach(w);
            saying(true);
            String r = call(HeapTools.HEAP_CLASSES, "path", s.dump.toString(), "server", s.address(), "index_folder",
                    "relative/folder");
            assertTrue(r.startsWith("FAILED index_folder must be a full path"), r);
            assertEquals(0, s.logins);
        }
    }

    /** An SSH server in the test, with its own HOME, and the dump of LeakApp on it. */
    final class Server implements AutoCloseable {
        final SshServer server;
        final Path home;
        final Path dump;
        int logins;

        Server() throws Exception {
            Path root = Files.createTempDirectory(dir, "server-");
            home = Files.createDirectories(root.resolve("home"));
            dump = root.resolve("app.hprof");
            Files.copy(HeapToolsTest.this.dump, dump);
            server = SshServer.setUpDefaultServer();
            server.setHost("127.0.0.1");
            server.setPort(0);
            server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider(root.resolve("hostkey.ser")));
            server.setPasswordAuthenticator((user, password, session) -> {
                logins++;
                return user.equals("ops") && password.equals("pw");
            });
            server.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
            server.setForwardingFilter(AcceptAllForwardingFilter.INSTANCE);
            String java = Path.of(System.getProperty("java.home"), "bin").toString();
            server.setCommandFactory((channel, command) -> new ProcessShellFactory(command, "/bin/sh", "-c",
                    "HOME=" + home + "; PATH=" + java + ":/usr/bin:/bin; export HOME PATH; " + command)
                    .createShell(channel));
            server.start();
        }

        String address() {
            return "ops@127.0.0.1:" + server.getPort();
        }

        SshJvms connect() throws Exception {
            return SshJvms.connect(new RemoteMirror.Target("127.0.0.1", server.getPort(), "ops", "", "pw", null, null),
                    null, h -> true);
        }

        /** Signs in as the window would after asking: with the password, this server trusted. */
        void reach(Workspace ws) {
            ws.setJvms(new JvmReach(ws) {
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
        }

        @Override
        public void close() throws java.io.IOException {
            server.stop(true);
        }
    }
}
