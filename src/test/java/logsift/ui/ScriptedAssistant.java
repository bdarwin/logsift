package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.awt.Graphics2D;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.IntStream;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import logsift.core.FilterResult;
import logsift.core.Pivot;
import logsift.core.LogDocument;
import logsift.core.SearchQuery;
import logsift.core.SearchSession;
import logsift.tools.LogGenerator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/** An assistant that answers by a script: Logsift's real tools on the log, then words with line links. */
final class ScriptedAssistant implements logsift.chat.ChatEngine {
    final List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** The pictures each question went with (none: an empty list), in the order asked. */
    final List<List<logsift.chat.ChatImage>> pictures = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** What each conversation was told before its first question. */
    final List<String> told = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** What the tools answered (calls the script makes on "please open …"). */
    final List<String> results = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Which assistant it plays. */
    volatile String name = "GitHub Copilot";
    /** "please wait": a search that answers when the test lets it go. */
    final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);

    @Override
    public String name() {
        return name;
    }

    @Override
    public void start() {
    }

    /** Who is signed in: null until a sign-in in the "browser" finishes ({@link #signedIn}). */
    volatile String user = "tester";
    /** Set by the test as the person finishes signing in on the page. */
    final java.util.concurrent.CountDownLatch signedIn = new java.util.concurrent.CountDownLatch(1);
    final java.util.concurrent.atomic.AtomicBoolean signInClosed = new java.util.concurrent.atomic.AtomicBoolean();
    /** A question Copilot asks before it finishes the sign-in (keep it in a file?), or null. */
    volatile String signInQuestion;
    /** The person's answer to it, once given. */
    volatile Boolean signInAnswer;

    @Override
    public String user() {
        return user;
    }

    @Override
    public boolean canSignIn() {
        return true;
    }

    @Override
    public SignIn signIn() {
        return new SignIn() {
            @Override
            public String url() {
                return "https://github.com/login/oauth/authorize?client_id=test";
            }

            @Override
            public String await(java.util.function.BooleanSupplier stop,
                                java.util.function.Predicate<String> ask) throws Exception {
                if (signInQuestion != null) {
                    signInAnswer = ask.test(signInQuestion);
                    if (!signInAnswer) {
                        throw new Exception("Not signed in: the sign-in wasn't kept.");
                    }
                }
                return await(stop);
            }

            @Override
            public String await(java.util.function.BooleanSupplier stop) throws Exception {
                while (!signedIn.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    if (stop.getAsBoolean()) {
                        return null;
                    }
                }
                user = "tester";
                return user;
            }

            @Override
            public void close() {
                signInClosed.set(true);
            }
        };
    }

    @Override
    public List<Model> models() {
        return List.of(new Model("auto", "Auto", 0, 0, 0, List.of(), null, true),
                new Model("claude-haiku-5.5", "Claude Haiku 5.5", 10, 50, 1_000_000, List.of("low", "medium", "high"),
                        "medium", true),
                new Model("claude-sonnet-5.5", "Claude Sonnet 5.5", 200, 1000, 1_000_000,
                        List.of("low", "medium", "high"), "medium", true),
                new Model("grok-4.6", "Grok 4.6", 200, 600, 500_000, List.of(), null, false));
    }

    @Override
    public Quota quota() {
        return new Quota(12, 1500, false, 99.2, "2026-12-01T00:00:00Z");
    }

    @Override
    public Conversation open(Setup setup, Listener l) {
        told.add(setup.instructions());
        return new Conversation() {
            @Override
            public String id() {
                return "scripted-1";
            }

            @Override
            public void send(String text, List<logsift.chat.ChatImage> images) {
                pictures.add(List.copyOf(images));
                asked.add(text);
                answer(text);
            }

            @Override
            public void send(String text) {
                pictures.add(List.of());
                asked.add(text);
                answer(text);
            }

            private void answer(String text) {
                java.util.regex.Matcher heap = java.util.regex.Pattern.compile("please explain heap (\\S+)").matcher(text);
                if (heap.find()) {
                    String path = heap.group(1);
                    new Thread(() -> {
                        try {
                            l.on(new logsift.chat.ChatEvent.ToolStarted("h1", "analyze_heap_dump", "{\"path\": " + VisualTest.jsonString(path) + "}"));
                            var t = setup.tools().stream().filter(x -> x.name().equals("analyze_heap_dump")).findFirst().orElseThrow();
                            var r = t.handler().call("h1", Map.of("path", path));
                            results.add(r.text());
                            l.on(new logsift.chat.ChatEvent.ToolFinished("h1", !r.failed()));
                            l.on(new logsift.chat.ChatEvent.Text("h2", "The session cache keeps every session."));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        } catch (Exception e) {
                            l.on(new logsift.chat.ChatEvent.Failed(e.toString()));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        }
                    }).start();
                    return;
                }
                if (text.contains("please wait")) {
                    new Thread(() -> {
                        try {
                            l.on(new logsift.chat.ChatEvent.ToolStarted("w1", "search",
                                    "{\"log\": \"log:1\", \"query\": \"timeout\"}"));
                            go.await(30, java.util.concurrent.TimeUnit.SECONDS);
                            l.on(new logsift.chat.ChatEvent.ToolFinished("w1", true));
                            l.on(new logsift.chat.ChatEvent.Text("w2", "No timeouts."));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        } catch (Exception e) {
                            l.on(new logsift.chat.ChatEvent.Failed(e.toString()));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        }
                    }).start();
                    return;
                }
                java.util.regex.Matcher gc = java.util.regex.Pattern.compile("please chart gc (\\S+)").matcher(text);
                if (gc.find()) {
                    String path = gc.group(1);
                    new Thread(() -> {
                        try {
                            l.on(new logsift.chat.ChatEvent.ToolStarted("g1", "analyze_gc", "{\"log\": " + VisualTest.jsonString(path) + "}"));
                            var t = setup.tools().stream().filter(x -> x.name().equals("analyze_gc")).findFirst().orElseThrow();
                            var r = t.handler().call("g1", Map.of("log", path));
                            results.add(r.text());
                            l.on(new logsift.chat.ChatEvent.ToolFinished("g1", !r.failed()));
                            l.on(new logsift.chat.ChatEvent.Text("g2", "The heap after GC keeps growing: see the chart."));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        } catch (Exception e) {
                            l.on(new logsift.chat.ChatEvent.Failed(e.toString()));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        }
                    }).start();
                    return;
                }
                java.util.regex.Matcher open = java.util.regex.Pattern.compile("please open (\\S+)").matcher(text);
                if (open.find()) {
                    String path = open.group(1);
                    new Thread(() -> {
                        try {
                            l.on(new logsift.chat.ChatEvent.ToolStarted("o1", "open_log", "{\"path\": " + VisualTest.jsonString(path) + "}"));
                            var t = setup.tools().stream().filter(x -> x.name().equals("open_log")).findFirst().orElseThrow();
                            var r = t.handler().call("o1", Map.of("path", path));
                            results.add(r.text());
                            l.on(new logsift.chat.ChatEvent.ToolFinished("o1", !r.failed()));
                            l.on(new logsift.chat.ChatEvent.Text("o2", r.failed() ? "I'll stay with the open logs." : "Opened."));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        } catch (Exception e) {
                            l.on(new logsift.chat.ChatEvent.Failed(e.toString()));
                            l.on(new logsift.chat.ChatEvent.Idle(false));
                        }
                    }).start();
                    return;
                }
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("Shown: (log:\\d+) = (\\S+)").matcher(text);
                boolean shown = m.find();
                String h = shown ? m.group(1) : "log:1";
                String name = shown ? m.group(2) : "app.log";
                new Thread(() -> {
                    try {
                        l.on(new logsift.chat.ChatEvent.Usage("claude-haiku-5.5", 3500, 40, 0, 4.0e7, 900));
                        l.on(new logsift.chat.ChatEvent.ToolStarted("c1", "read_lines",
                                "{\"log\": \"" + h + "\", \"from\": 3, \"count\": 2}"));
                        var read = setup.tools().stream().filter(t -> t.name().equals("read_lines")).findFirst()
                                .orElseThrow();
                        read.handler().call("c1", Map.of("log", h, "from", 3, "count", 2));
                        l.on(new logsift.chat.ChatEvent.ToolFinished("c1", true));
                        for (String part : List.of("**The database refused connections** from 10:42:01: ",
                                "[" + name + ":3-4](logsift:" + h + ":3-4).\n\n",
                                "| time | error |\n|---|---|\n| 10:42:01 | connection refused |\n",
                                "| 10:42:02 | connection refused |\n\n",
                                "It recovered at [10:43](logsift:" + h + ":5).")) {
                            l.on(new logsift.chat.ChatEvent.Text("m2", part));
                            Thread.sleep(30);
                        }
                        l.on(new logsift.chat.ChatEvent.Usage("claude-haiku-5.5", 3700, 60, 3500, 1.2e7, 800));
                        l.on(new logsift.chat.ChatEvent.Idle(false));
                    } catch (Exception e) {
                        l.on(new logsift.chat.ChatEvent.Failed(e.toString()));
                        l.on(new logsift.chat.ChatEvent.Idle(false));
                    }
                }).start();
            }

            @Override
            public void abort() {
                l.on(new logsift.chat.ChatEvent.Idle(true));
            }

            @Override
            public void setModel(String model, String effort) {
            }

            @Override
            public void close() {
            }
        };
    }

    @Override
    public void close() {
    }
}
