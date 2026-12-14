package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JFrame;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.metal.MetalLookAndFeel;
import javax.swing.text.AttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import logsift.chat.ChatService;
import logsift.embed.LogsiftTools;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Logsift's assistant in a plain window of another program, beside a log viewer: in Logsift's
 * look (light and dark) and under Swing's own look (Metal). A scripted assistant answers (no
 * model is asked); a click on a line link in its answer goes to the viewer. Screenshots go to
 * {@code build/screenshots-embed}.
 */
@Tag("visual")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EmbedAssistantVisualTest {
    private final Path shots = Path.of(System.getProperty("logsift.screenshots", "build/screenshots"))
            .resolveSibling("screenshots-embed");
    private final ScriptedAssistant engine = new ScriptedAssistant();
    private Path dir;
    private Path log;
    private LogsiftContext context;
    private LogsiftTools tools;
    private JFrame frame;
    private LogViewer viewer;
    private ChatPanel assistant;
    private final List<String> opened = new CopyOnWriteArrayList<>();

    @BeforeAll
    void setUp() throws Exception {
        Files.createDirectories(shots);
        dir = Files.createTempDirectory("logsift-embed-assistant");
        log = dir.resolve("app.log");
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 2000; i++) {
            boolean refused = i == 3 || i == 4;
            b.append(String.format("2026-12-01 10:%02d:%02d.%03d %s [pool-%d] Db - %s%n", 41 + i / 60 % 2, i % 60,
                    (i * 37) % 1000, refused ? "ERROR" : "INFO ", i % 3,
                    refused ? "connection refused to orders-db:5432" : "query done in " + (3 + i % 40) + " ms"));
        }
        Files.writeString(log, b);
        context = LogsiftContext.of(dir.resolve("host-home"));
        tools = LogsiftTools.builder().home(context.home()).root(dir).client("visual test").build();
        ChatService.useFactory((settings, home) -> engine);
    }

    @AfterAll
    void tearDown() throws Exception {
        onEdt(() -> {
            closeAll();
            Theme.apply(Theme.Style.CLASSIC, false); // as the other visual tests expect
            return null;
        });
        tools.close();
        ChatService.useFactory(null);
    }

    private void closeAll() {
        if (assistant != null) {
            assistant.close();
        }
        if (viewer != null) {
            viewer.close();
        }
        if (frame != null) {
            frame.dispose();
        }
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

    private static void waitFor(BooleanSupplier check, String what) throws Exception {
        long end = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < end) {
            if (onEdt(check::getAsBoolean)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            onEdt(() -> null);
            Thread.sleep(150);
        }
    }

    /** A plain window, as another program has it: its log at the left, the assistant at the right. */
    private void showBoth() throws Exception {
        LogViewer v = onEdt(() -> LogViewer.opener(context).open(log));
        waitFor(() -> !v.isReading() && v.lineCount() >= 2000, "the log read");
        onEdt(() -> v.shareWith(tools));
        viewer = v;
        AssistantViewHost host = new AssistantViewHost() {
            @Override
            public LogViewer shownViewer() {
                return viewer;
            }

            @Override
            public void openLine(LogViewer at, long from, long to) {
                opened.add((at == viewer ? "viewer" : "other") + ":" + from + "-" + to);
            }

            @Override
            public void hide(AssistantView view) {
                frame.dispose();
            }

            @Override
            public AssistantView.Placement placement() {
                return AssistantView.Placement.SIDE;
            }
        };
        onEdt(() -> {
            assistant = (ChatPanel) AssistantView.builder(context).tools(tools).host(host).build();
            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, viewer, assistant);
            split.setResizeWeight(1);
            frame = new JFrame("Host program");
            frame.add(split);
            frame.setSize(1280, 760);
            frame.setLocation(60, 60);
            frame.setVisible(true);
            split.setDividerLocation(1280 - 470);
            return null;
        });
        waitFor(assistant::isReady, "the assistant connected when shown");
    }

    private void askAndWait() throws Exception {
        onEdt(() -> {
            viewer.goToLine(3);
            return null;
        });
        waitFor(() -> viewer.selectedLine() == 3, "line 3");
        assertTrue(onEdt(() -> assistant.ask("What went wrong?")), "asked");
        waitFor(() -> !assistant.isAnswering() && answer() != null && answer().bodyTextForTest().contains("recovered"),
                "the answer");
        settle();
    }

    /** The last answer's entry in the chat. */
    private ChatEntryView answer() {
        List<ChatEntryView> views = assistant.transcriptForTest().viewsForTest();
        for (int i = views.size() - 1; i >= 0; i--) {
            if (views.get(i).message().kind() == logsift.chat.ChatMessage.Kind.ASSISTANT) {
                return views.get(i);
            }
        }
        return null;
    }

    private BufferedImage shot(String name) throws Exception {
        settle();
        BufferedImage img = onEdt(() -> {
            JComponent root = frame.getRootPane();
            BufferedImage im = new BufferedImage(root.getWidth(), root.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = im.createGraphics();
            root.printAll(g);
            g.dispose();
            return im;
        });
        Path out = shots.resolve(name + ".png");
        ImageIO.write(img, "png", out.toFile());
        System.out.println("Screenshot: " + out);
        return img;
    }

    private Rectangle onScreen(JComponent c) throws Exception {
        return onEdt(() -> {
            Point p = SwingUtilities.convertPoint(c, 0, 0, frame.getRootPane());
            return new Rectangle(p.x, p.y, c.getWidth(), c.getHeight());
        });
    }

    /**
     * Text shows in {@code r}: pixel rows where several pixels differ clearly from the
     * background (taken at the area's bottom right corner, where no text reaches).
     */
    private static void assertInk(BufferedImage img, Rectangle r, int minRows, String what) {
        Color bg = new Color(img.getRGB(r.x + r.width - 3, r.y + r.height - 3));
        int rows = 0;
        for (int y = r.y; y < r.y + r.height; y++) {
            int inRow = 0;
            for (int x = r.x; x < r.x + r.width; x++) {
                Color c = new Color(img.getRGB(x, y));
                if (Math.abs(c.getRed() - bg.getRed()) + Math.abs(c.getGreen() - bg.getGreen())
                        + Math.abs(c.getBlue() - bg.getBlue()) > 200) {
                    inRow++;
                }
            }
            if (inRow >= 3) {
                rows++;
            }
        }
        assertTrue(rows >= minRows, what + ": text shows (" + rows + " pixel rows with text, at least " + minRows + ")");
    }

    /** The answer's words and the log's lines can both be read. */
    private void assertTextVisible(BufferedImage img, String look) throws Exception {
        // the answer: several lines of words and a table
        assertInk(img, onScreen(answer().bodyForTest()), 30, look + ", the answer");
        // the log beside it: most of its visible lines
        JComponent canvas = onEdt(() -> ((LogTab) viewer).mainView().canvasForTest());
        Rectangle r = onScreen(canvas);
        assertInk(img, r, r.height / 18 * 2, look + ", the log");
    }

    /** Clicks the answer's link to lines 3-4, as the person would. */
    private void clickLineLink() throws Exception {
        JEditorPane body = answer().bodyForTest();
        Point at = onEdt(() -> {
            HTMLDocument doc = (HTMLDocument) body.getDocument();
            for (HTMLDocument.Iterator it = doc.getIterator(HTML.Tag.A); it.isValid(); it.next()) {
                AttributeSet a = it.getAttributes();
                Object href = a.getAttribute(HTML.Attribute.HREF);
                if (href != null && href.toString().endsWith(":3-4")) {
                    Rectangle r = body.modelToView2D((it.getStartOffset() + it.getEndOffset()) / 2).getBounds();
                    return new Point(r.x + 1, r.y + r.height / 2);
                }
            }
            return null;
        });
        assertNotNull(at, "the answer has a link to lines 3-4");
        onEdt(() -> {
            long now = System.currentTimeMillis();
            for (int id : new int[] {MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED}) {
                body.dispatchEvent(new MouseEvent(body, id, now, InputEvent.BUTTON1_DOWN_MASK, at.x, at.y, 1, false,
                        MouseEvent.BUTTON1));
            }
            return null;
        });
    }

    @Test
    @Order(1)
    void besideTheViewerInLogsiftsLook() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(false);
            return null;
        });
        showBoth();
        askAndWait();
        assertTrue(engine.asked.get(engine.asked.size() - 1).contains("Shown: log:1 = app.log"),
                "told the log shown, by its handle");
        // violet means AI: the theme's color
        assertEquals(new Color(UIManager.getColor("Logsift.ai").getRGB()), onEdt(ChatColors::accent));
        assertTextVisible(shot("embed-assistant-logsift-light"), "Logsift's look, light");
        // a click on the line link in the answer: the viewer shows lines 3-4, and the host is told
        onEdt(() -> {
            viewer.goToLine(1500);
            return null;
        });
        waitFor(() -> viewer.selectedLine() == 1500, "away from the lines");
        clickLineLink();
        waitFor(() -> java.util.Arrays.equals(((LogTab) viewer).chosenLines(), new long[] {2, 3}),
                "lines 3-4 chosen in the viewer by the link");
        assertEquals(List.of("viewer:3-4"), opened);
        shot("embed-assistant-link-followed");
    }

    @Test
    @Order(2)
    void darkInLogsiftsDarkLook() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(true);
            return null;
        });
        settle();
        assertTrue(Theme.isDark());
        assertTrue(onEdt(() -> Theme.background().getRed() < 80), "the log's background is dark");
        assertTextVisible(shot("embed-assistant-logsift-dark"), "Logsift's look, dark");
    }

    @Test
    @Order(3)
    void inTheProgramsOwnLook() throws Exception {
        onEdt(() -> {
            closeAll();
            UIManager.setLookAndFeel(new MetalLookAndFeel());
            return null;
        });
        List<String> wasOpened = new ArrayList<>(opened);
        showBoth();
        assertTrue(onEdt(() -> UIManager.getLookAndFeel() instanceof MetalLookAndFeel), "the assistant set no look");
        // violet means AI, in Logsift's Classic violet when the look has no such key
        assertEquals(new Color(0x7C3AED), onEdt(ChatColors::accent));
        askAndWait();
        assertTextVisible(shot("embed-assistant-metal"), "Metal");
        clickLineLink();
        waitFor(() -> opened.size() > wasOpened.size(), "the link followed under Metal too");
        assertEquals("viewer:3-4", opened.get(opened.size() - 1));
    }
}
