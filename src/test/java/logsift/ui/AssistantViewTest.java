package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.prefs.Preferences;
import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import logsift.chat.ChatMessage;
import logsift.chat.ChatService;
import logsift.embed.LogsiftTools;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The assistant as another program uses it (without a display, with a scripted assistant: no
 * model is asked anything): what it keeps stays in its own context, Logsift's own keeps its old
 * places, what the host overrides is offered, its actions follow its state, and a line link in an
 * answer goes to the host's viewer.
 */
class AssistantViewTest {
    @TempDir
    Path dir;
    Path log;
    private final ScriptedAssistant engine = new ScriptedAssistant();
    private final List<AssistantView> views = new ArrayList<>();
    private final List<LogViewer> viewers = new ArrayList<>();
    private final List<LogsiftTools> tools = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        log = dir.resolve("logs").resolve("app.log");
        Files.createDirectories(log.getParent());
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 60; i++) {
            b.append(String.format("2026-12-01 10:42:%02d %s db connection %s%n", i % 60, i == 3 || i == 4 ? "ERROR" : "INFO ",
                    i == 3 || i == 4 ? "refused" : "ok"));
        }
        Files.writeString(log, b);
        ChatService.useFactory((settings, home) -> engine);
    }

    @AfterEach
    void tearDown() throws Exception {
        onEdt(() -> {
            views.forEach(AssistantView::close);
            viewers.forEach(LogViewer::close);
            return null;
        });
        tools.forEach(LogsiftTools::close);
        ChatService.useFactory(null);
    }

    private static <T> T onEdt(Callable<T> c) throws Exception {
        AtomicReference<T> out = new AtomicReference<>();
        AtomicReference<Exception> err = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                out.set(c.call());
            } catch (Exception e) {
                err.set(e);
            }
        });
        if (err.get() != null) {
            throw err.get();
        }
        return out.get();
    }

    private static void waitFor(BooleanSupplier onEdtCheck, String what) throws Exception {
        long end = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < end) {
            if (onEdt(onEdtCheck::getAsBoolean)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private LogsiftTools tools(Path home) {
        LogsiftTools t = LogsiftTools.builder().home(home).root(log.getParent()).client("test host").build();
        tools.add(t);
        return t;
    }

    private ChatPanel view(LogsiftContext ctx, LogsiftTools t, AssistantViewHost host) throws Exception {
        ChatPanel v = (ChatPanel) onEdt(() -> AssistantView.builder(ctx).tools(t).host(host).build());
        views.add(v);
        return v;
    }

    /** Connected (a view connects when first shown; here, without a display, it's told to). */
    private static void connect(ChatPanel v) throws Exception {
        onEdt(() -> {
            v.connect();
            return null;
        });
        waitFor(v::isReady, "connected");
    }

    private LogViewer viewer(LogsiftContext ctx, LogsiftTools t) throws Exception {
        LogViewer v = onEdt(() -> LogViewer.opener(ctx).open(log));
        viewers.add(v);
        waitFor(() -> !v.isReading() && v.lineCount() >= 60, "the log read");
        onEdt(() -> v.shareWith(t));
        return v;
    }

    private static List<JButton> buttons(Container c, List<JButton> out) {
        for (Component k : c.getComponents()) {
            if (k instanceof JButton b) {
                out.add(b);
            }
            if (k instanceof Container inner) {
                buttons(inner, out);
            }
        }
        return out;
    }

    private static JButton named(Container c, String name) {
        return buttons(c, new ArrayList<>()).stream().filter(b -> name.equals(b.getName())).findFirst().orElse(null);
    }

    @Test
    void twoContextsKeepTheirOwnChatsAndChoices() throws Exception {
        Path homeA = dir.resolve("programA");
        Path homeB = dir.resolve("programB");
        LogsiftContext a = LogsiftContext.of(homeA);
        LogsiftContext b = LogsiftContext.of(homeB);
        LogsiftTools toolsA = tools(homeA);
        ChatPanel va = view(a, toolsA, new AssistantViewHost() {});
        ChatPanel vb = view(b, tools(homeB), new AssistantViewHost() {});
        connect(va);
        connect(vb);
        assertNotSame(va.serviceForTest(), vb.serviceForTest(), "each context has its own assistant");
        assertNotSame(ChatService.get(), va.serviceForTest(), "and neither is Logsift's own");
        assertEquals(homeA, va.serviceForTest().home());
        // a chat asked in A is kept in A
        onEdt(() -> va.ask("What went wrong?"));
        waitFor(() -> !va.isAnswering() && va.chatForTest() != null, "A's answer");
        String chatA = onEdt(() -> va.chatForTest().id());
        assertNotNull(va.serviceForTest().store().chat(chatA));
        assertNull(vb.serviceForTest().store().chat(chatA), "B doesn't see A's chats");
        assertTrue(Files.isDirectory(homeA.resolve("chat")), "A's chats are in A's folder");
        // the box's height, the panels' choices: in each program's own preferences
        onEdt(() -> {
            va.resizeBox(200);
            return null;
        });
        assertTrue(a.chatPrefs().getInt("boxHeight", 0) > 0);
        assertEquals(0, b.chatPrefs().getInt("boxHeight", 0), "B's box as it was");
        a.preferences().flush();
        assertTrue(Files.readString(homeA.resolve("settings.properties")).contains("boxHeight"),
                "A's choices are in a file in its folder");
        // the text size is each program's own too
        onEdt(() -> {
            va.stepText(2);
            return null;
        });
        assertEquals(va.serviceForTest().options().textSize(), vb.serviceForTest().options().textSize() + 2);
        // two views of one context share its assistant; it goes when the last one closes
        ChatPanel va2 = view(a, toolsA, new AssistantViewHost() {});
        assertSame(va.serviceForTest(), va2.serviceForTest());
        onEdt(() -> {
            va2.close();
            return null;
        });
        assertNotNull(va.serviceForTest().store().chat(chatA), "still open for the other view");
    }

    @Test
    void logsiftsOwnKeepsItsPlaces() throws Exception {
        LogsiftContext std = LogsiftContext.standard();
        // the assistant's preferences: the node Logsift always used (AppState's "chat")
        Preferences app = Preferences.userRoot().node(System.getProperty("logsift.prefs", "/logsift/ui")).node("chat");
        assertEquals(app.absolutePath(), std.chatPrefs().absolutePath());
        assertEquals(AppState.prefs().node("chat").absolutePath(), std.chatPrefs().absolutePath());
        // its chats and settings: Logsift's own service, in Logsift's own folder
        assertSame(ChatService.get(), std.chat(h -> {
            throw new AssertionError("Logsift's own is never made anew");
        }));
        assertEquals(AppState.home(), ChatService.get().home());
        assertEquals(logsift.core.CacheSettings.home(), ChatService.get().home());
        // the window's panel, made as Logsift's window makes it, uses them
        ChatPanel p = onEdt(() -> new ChatPanel(new ChatPanel.Host() {
            @Override
            public List<ChatPanel.OpenLog> openLogs() {
                return List.of();
            }

            @Override
            public long[] chosenLines() {
                return null;
            }

            @Override
            public void showLines(String handle, long from, long to) {
            }

            @Override
            public void find(String handle, String text) {
            }

            @Override
            public void query(String handle, String sql) {
            }

            @Override
            public logsift.agent.Workspace workspace() {
                return null;
            }

            @Override
            public logsift.agent.LogCatalog catalog() {
                return null;
            }

            @Override
            public void closeChat() {
            }
        }, ChatService.get()));
        try {
            assertSame(std, p.context());
            assertSame(ChatService.get(), p.serviceForTest());
            assertNotNull(named(p, "closeChat"));
            assertTrue(named(p, "closeChat").isVisible(), "Logsift's window offers everything");
        } finally {
            onEdt(() -> {
                p.close();
                return null;
            });
        }
        assertFalse(ChatService.get().store() == null, "closing the window's panel keeps Logsift's assistant");
    }

    @Test
    void whatTheHostOverridesIsOffered() throws Exception {
        Path home = dir.resolve("host");
        LogsiftContext ctx = LogsiftContext.of(home);
        LogsiftTools t = tools(home);
        ChatPanel bare = view(ctx, t, new AssistantViewHost() {});
        assertFalse(named(bare, "closeChat").isVisible(), "no × without hide");
        assertFalse(bare.moveButtonForTest().isVisible(), "no move without move");
        AssistantHostAdapter none = new AssistantHostAdapter(new AssistantViewHost() {}, ctx, null, null, null);
        assertFalse(none.offers(ChatPanel.CLOSE));
        assertFalse(none.offers(ChatPanel.MOVE));
        assertFalse(none.offers(ChatPanel.OPEN_FILE));
        assertFalse(none.offers(ChatPanel.LOCATIONS), "Logsift's Log Locations aren't another program's");
        assertFalse(none.offers(ChatPanel.GC_CHARTS));
        assertFalse(none.knowsShown());

        List<String> hidden = new ArrayList<>();
        ChatPanel full = view(ctx, t, new AssistantViewHost() {
            @Override
            public void hide(AssistantView view) {
                hidden.add("hidden");
            }

            @Override
            public void move(AssistantView view, AssistantView.Placement to) {
            }

            @Override
            public void openFile(Path file, long line) {
            }

            @Override
            public LogViewer shownViewer() {
                return null;
            }
        });
        assertTrue(named(full, "closeChat").isVisible());
        assertTrue(full.moveButtonForTest().isVisible());
        onEdt(() -> {
            named(full, "closeChat").doClick();
            return null;
        });
        assertEquals(List.of("hidden"), hidden, "the × asks the host to hide it");
        // a tool's actions: Open Heap Dump with openFile; Show GC Charts never (no GC tab here)
        ChatMessage heap = ChatMessage.tool("c", "analyze_heap_dump", "{\"path\": \"/tmp/x.hprof\"}");
        ChatMessage gc = ChatMessage.tool("c", "analyze_gc", "{\"log\": \"log:1\"}");
        assertTrue(full.toolActionsForTest(heap).contains(ChatEntryView.OPEN_HEAP));
        assertFalse(bare.toolActionsForTest(heap).contains(ChatEntryView.OPEN_HEAP));
        assertFalse(full.toolActionsForTest(gc).contains(ChatEntryView.SHOW_GC));
        assertThrows(IllegalStateException.class, () -> onEdt(() -> AssistantView.builder(ctx).build()),
                "an assistant needs its tools");
        assertThrows(IllegalStateException.class, () -> AssistantView.builder(ctx).tools(t).build(),
                "made on the Swing thread");
    }

    @Test
    void actionsFollowItsState() throws Exception {
        Path home = dir.resolve("host");
        LogsiftContext ctx = LogsiftContext.of(home);
        ChatPanel v = view(ctx, tools(home), new AssistantViewHost() {});
        AssistantViewActions a = v.actions();
        List<String> names = a.all().stream().map(x -> (String) x.getValue(Action.NAME)).toList();
        assertEquals(List.of("Ask", "Stop", "New Chat", "Chats", "Ask the Assistant…", "Assistant Settings…",
                "Assistant Audit", "Bigger Text", "Smaller Text"), names);
        assertFalse(a.ask().isEnabled(), "not connected yet");
        assertFalse(a.stop().isEnabled());
        assertTrue(a.newChat().isEnabled());
        assertTrue(a.focusInput().isEnabled());
        connect(v);
        assertFalse(onEdt(() -> a.ask().isEnabled()), "nothing in the box");
        onEdt(() -> {
            v.prefill("please wait for it");
            return null;
        });
        waitFor(() -> a.ask().isEnabled(), "a question to send");
        onEdt(() -> {
            a.ask().actionPerformed(null);
            return null;
        });
        waitFor(v::isAnswering, "answering");
        assertTrue(onEdt(() -> a.stop().isEnabled()), "Stop while it answers");
        assertFalse(onEdt(() -> a.ask().isEnabled()));
        assertFalse(onEdt(() -> a.newChat().isEnabled()), "no new chat while it answers");
        engine.go.countDown();
        waitFor(() -> !v.isAnswering(), "the answer done");
        assertFalse(onEdt(() -> a.stop().isEnabled()));
        assertTrue(onEdt(() -> a.newChat().isEnabled()));
        // asking from the program, and the listener hears it
        List<Boolean> heard = new ArrayList<>();
        onEdt(() -> {
            v.addListener(new AssistantView.Listener() {
                @Override
                public void answering(AssistantView view, boolean on) {
                    heard.add(on);
                }
            });
            return null;
        });
        assertTrue(onEdt(() -> v.ask("What went wrong?")));
        waitFor(() -> !v.isAnswering() && heard.size() == 2, "asked and answered");
        assertEquals(List.of(true, false), heard);
        onEdt(() -> {
            v.close();
            return null;
        });
        assertTrue(v.isClosed());
        for (Action x : a.all()) {
            assertFalse(x.isEnabled(), x.getValue(Action.NAME) + " once closed");
        }
        assertFalse(onEdt(() -> v.ask("again?")), "a closed view asks nothing");
    }

    @Test
    void aLineLinkInAnAnswerOpensTheHostsViewer() throws Exception {
        Path home = dir.resolve("host");
        LogsiftContext ctx = LogsiftContext.of(home);
        LogsiftTools t = tools(home);
        LogViewer shown = viewer(ctx, t);
        List<String> opened = new ArrayList<>();
        List<String> answered = new ArrayList<>();
        ChatPanel v = view(ctx, t, new AssistantViewHost() {
            @Override
            public LogViewer shownViewer() {
                return shown;
            }

            @Override
            public void openLine(LogViewer viewer, long from, long to) {
                opened.add((viewer == shown ? "shown" : "other") + ":" + from + "-" + to);
            }

            @Override
            public void answered(AssistantView view, String chat) {
                answered.add(chat);
            }
        });
        connect(v);
        onEdt(() -> v.ask("What went wrong?"));
        waitFor(() -> !v.isAnswering() && !answered.isEmpty(), "the answer");
        // it was told the log shown, by the handle the tools gave it
        assertTrue(engine.asked.get(0).contains("Shown: log:1 = app.log"), engine.asked.get(0));
        assertTrue(engine.told.get(0).contains("logsift:log:1"), "the usual instructions");
        // its answer cites lines 3-4 as a link; a click on it selects them in the host's viewer
        ChatMessage answer = onEdt(() -> {
            List<ChatMessage> all = v.serviceForTest().store().last(v.chatForTest().id(), 100);
            return all.stream().filter(m -> m.kind() == ChatMessage.Kind.ASSISTANT).reduce((x, y) -> y).orElseThrow();
        });
        assertTrue(answer.text().contains("(logsift:log:1:3-4)"), answer.text());
        onEdt(() -> {
            v.linkForTest(answer, "logsift:log:1:3-4");
            return null;
        });
        assertEquals(List.of("shown:3-4"), opened, "host.openLine with the viewer and the lines");
        waitFor(() -> java.util.Arrays.equals(((LogTab) shown).chosenLines(), new long[] {2, 3}),
                "lines 3-4 chosen in the viewer");
        // a tool's Show these lines does the same
        onEdt(() -> {
            v.toolActionForTest(ChatMessage.tool(v.chatForTest().id(), "read_lines",
                    "{\"log\": \"log:1\", \"from\": 10, \"count\": 3}"), ChatEntryView.SHOW_LINES);
            return null;
        });
        assertEquals("shown:10-12", opened.get(opened.size() - 1));
    }
}
