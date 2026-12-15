package logsift.embed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A program that embeds Logsift calls its tools in-process, as logsift-mcp offers them. */
class LogsiftToolsTest {
    @TempDir
    Path dir;
    Path logs;
    Path home;
    Path app;

    @BeforeEach
    void files() throws Exception {
        logs = Files.createDirectories(dir.resolve("logs"));
        home = Files.createDirectories(dir.resolve("home"));
        app = logs.resolve("app.log");
        Files.writeString(app, """
                2026-11-26 10:00:00 INFO  started
                2026-11-26 10:00:01 ERROR order 17 timed out
                2026-11-26 10:00:02 INFO  order 18 done
                2026-11-26 10:00:03 ERROR order 19 timed out
                """);
    }

    private LogsiftTools.Builder builder() {
        return LogsiftTools.builder().home(home).root(logs).workingDir(dir).waitMillis(30_000).client("test host");
    }

    @Test
    void callsToolsByNameWithAMapOrJson() {
        try (LogsiftTools t = builder().build()) {
            LogsiftTools.Result open = t.call("open_log", Map.of("path", app.toString()));
            assertFalse(open.error(), open.text());
            assertTrue(open.text().contains("log:1"), open.text());
            LogsiftTools.Result found = t.callJson("search", "{\"log\": \"log:1\", \"query\": \"timed out\"}");
            assertFalse(found.error(), found.text());
            assertTrue(found.text().startsWith("2 lines match"), found.text());
            assertTrue(found.text().contains("2: 2026-11-26 10:00:01 ERROR order 17 timed out"), found.text());
            assertEquals("ok", found.outcome());

            LogsiftTools.Result missing = t.call("search", Map.of("log", "log:1"));
            assertTrue(missing.error() && missing.text().contains("query"), missing.text());
            LogsiftTools.Result unknown = t.call("make_coffee", Map.of());
            assertTrue(unknown.error() && unknown.text().contains("search"), "names the tools: " + unknown.text());
            assertTrue(t.callJson("search", "[1, 2]").error(), "arguments must be an object");
        }
    }

    @Test
    void explainsAJavaProgramsFilesAsTheJvmViewDoes() throws Exception {
        Path jvm = logsift.tools.EmbedDemo.sampleJvmFiles(logs.resolve("jvm"));
        try (LogsiftTools t = builder().build()) {
            for (String name : List.of("analyze_threads", "analyze_gc", "analyze_profile", "analyze_heap_dump",
                    "heap_threads", "compare_heap_dumps")) {
                assertTrue(t.tools().stream().anyMatch(x -> x.name().equals(name)), name + " is offered");
            }
            LogsiftTools.ToolInfo profile = t.tools().stream().filter(x -> x.name().equals("analyze_profile"))
                    .findFirst().orElseThrow();
            assertTrue(profile.inputSchemaJson().contains("\"method\"") && profile.inputSchemaJson().contains("\"focus\""),
                    profile.inputSchemaJson());
            LogsiftTools.ToolInfo heapThreads = t.tools().stream().filter(x -> x.name().equals("heap_threads"))
                    .findFirst().orElseThrow();
            assertTrue(heapThreads.inputSchemaJson().contains("\"stacks\""), heapThreads.inputSchemaJson());

            LogsiftTools.Result threads = t.call("analyze_threads",
                    Map.of("log", jvm.resolve("orders-threads.txt").toString()));
            assertFalse(threads.error(), threads.text());
            assertTrue(threads.text().contains("Deadlock: 2 threads wait for each other"), threads.text());
            LogsiftTools.Result gc = t.call("analyze_gc", Map.of("log", jvm.resolve("orders-gc.log").toString()));
            assertFalse(gc.error(), gc.text());
            assertTrue(gc.text().contains("Pauses: "), gc.text());
            LogsiftTools.Result callers = t.call("analyze_profile", Map.of("path",
                    jvm.resolve("orders-cpu.collapsed").toString(), "method", "Pricing.compute", "focus", "callers"));
            assertFalse(callers.error(), callers.text());
            assertTrue(callers.text().contains("com.example.orders.Pricing.compute, with what it calls:")
                    && callers.text().contains("← com.example.orders.Jobs.nightly"), callers.text());
        }
    }

    @Test
    void comparesFilesAndFoldersAsTheCompareViewDoes() throws Exception {
        Path v1 = Files.createDirectories(logs.resolve("v1"));
        Path v2 = Files.createDirectories(logs.resolve("v2"));
        Files.writeString(v1.resolve("prices.csv"), "sku,price,updated\nA-1,10,2026-12-01\nA-2,20,2026-12-01\n");
        Files.writeString(v2.resolve("prices.csv"), "sku,price,updated\nA-2,21,2026-12-14\nA-1,10,2026-12-14\n");
        Files.writeString(v1.resolve("app.conf"), "port=8080\nmode=fast\n");
        Files.writeString(v2.resolve("app.conf"), "port=8081\nmode=fast\n");
        Files.writeString(v2.resolve("new.txt"), "only here\n");
        try (LogsiftTools t = builder().build()) {
            for (String name : List.of("compare_files", "compare_folders")) {
                assertTrue(t.tools().stream().anyMatch(x -> x.name().equals(name)), name + " is offered");
            }
            LogsiftTools.ToolInfo files = t.tools().stream().filter(x -> x.name().equals("compare_files")).findFirst()
                    .orElseThrow();
            assertTrue(files.inputSchemaJson().contains("\"leave_out\"")
                    && files.inputSchemaJson().contains("\"ignore_row_order\""), files.inputSchemaJson());

            LogsiftTools.Result table = t.call("compare_files", Map.of("left", v1.resolve("prices.csv").toString(),
                    "right", v2.resolve("prices.csv").toString(), "keys", "sku", "leave_out", "updated"));
            assertFalse(table.error(), table.text());
            assertTrue(table.text().contains("Changed: 1   Same: 1") && table.text().contains("price: 20 → 21"),
                    table.text());
            LogsiftTools.Result text = t.call("compare_files", Map.of("left", v1.resolve("app.conf").toString(),
                    "right", v2.resolve("app.conf").toString()));
            assertFalse(text.error(), text.text());
            assertTrue(text.text().contains("port=8081"), text.text());
            LogsiftTools.Result folders = t.call("compare_folders", Map.of("left", v1.toString(), "right",
                    v2.toString()));
            assertFalse(folders.error(), folders.text());
            assertTrue(folders.text().contains("new.txt") && folders.text().contains("app.conf"), folders.text());
        }
        // saving the differences to a file is a change: offered when changes are allowed
        try (LogsiftTools t = builder().allowChanges(true).build()) {
            LogsiftTools.ToolInfo export = t.tools().stream().filter(x -> x.name().equals("export_diff")).findFirst()
                    .orElseThrow();
            assertTrue(export.inputSchemaJson().contains("\"leave_out\""), export.inputSchemaJson());
        }
    }

    @Test
    void readsOnlyInsideItsFolders() throws Exception {
        Path outside = Files.writeString(dir.resolve("secret.log"), "2026-11-26 10:00:00 INFO no\n");
        try (LogsiftTools t = builder().build()) {
            LogsiftTools.Result r = t.call("open_log", Map.of("path", outside.toString()));
            assertTrue(r.error(), r.text());
        }
    }

    @Test
    void offersEveryToolWithItsSchemaAndTheGuideFirst() {
        try (LogsiftTools t = builder().build()) {
            List<LogsiftTools.ToolInfo> tools = t.tools();
            assertEquals("guide", tools.get(0).name());
            assertTrue(tools.stream().anyMatch(x -> x.name().equals("search")));
            assertTrue(tools.stream().noneMatch(LogsiftTools.ToolInfo::changesThings), "changes off by default");
            LogsiftTools.ToolInfo search = tools.stream().filter(x -> x.name().equals("search")).findFirst().orElseThrow();
            assertTrue(search.inputSchemaJson().startsWith("{\"type\":\"object\""), search.inputSchemaJson());
            assertTrue(t.toolsJson().contains("\"input_schema\""));
            String guide = t.guide();
            assertTrue(guide.contains("## The seven rules") && guide.contains("### search\n"), guide);
            assertEquals(guide, t.call("guide", Map.of()).text(), "the guide tool gives the same");
        }
    }

    @Test
    void theHostCanAllowChangesAndAskThePerson() {
        try (LogsiftTools t = builder().allowChanges(true).approver((what, detail) -> false).build()) {
            assertTrue(t.changesAllowed());
            t.setChangesAllowed(false);
            assertFalse(t.changesAllowed());
        }
    }

    @Test
    void heapToolsAndADumpOnAServerOnlyAsTheApproverSays() {
        Map<String, Object> remote = Map.of("path", "/var/dumps/orders.hprof", "server", "deploy@127.0.0.1:1");
        try (LogsiftTools t = builder().build()) {
            List<String> names = t.tools().stream().map(LogsiftTools.ToolInfo::name).toList();
            assertTrue(names.containsAll(List.of("analyze_heap_dump", "heap_why_alive", "heap_objects", "heap_waste",
                    "heap_classes", "heap_map")), names.toString());
            assertTrue(t.guide().contains("**A heap dump file (.hprof)"), "the guide's heap recipe");
            LogsiftTools.Result r = t.call("heap_classes", remote);
            assertTrue(r.error() && r.text().startsWith("This needs the person's OK"), "no approver: " + r.text());
        }
        List<String> asked = new java.util.ArrayList<>();
        try (LogsiftTools t = builder().approver((what, detail) -> {
            asked.add(what);
            return false;
        }).build()) {
            LogsiftTools.Result r = t.call("heap_classes", remote);
            assertTrue(r.error() && r.text().startsWith("The person said no to: connect to 127.0.0.1 over SSH"),
                    r.text());
            assertEquals(List.of("connect to 127.0.0.1 over SSH to look at the heap dump /var/dumps/orders.hprof"), asked);
        }
    }

    @Test
    void speaksMcpOverStreams() throws Exception {
        String in = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{}}}
                {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                """;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (LogsiftTools t = builder().build()) {
            t.serveMcp(new ByteArrayInputStream(in.getBytes(StandardCharsets.UTF_8)), out);
        }
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("\"id\":1") && text.contains("Call the guide tool first"), text);
        assertTrue(text.contains("\"id\":2") && text.contains("\"name\":\"search\""), text);
    }
}
