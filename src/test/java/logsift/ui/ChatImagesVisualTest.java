package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.metal.MetalLookAndFeel;
import logsift.chat.ChatService;
import logsift.embed.LogsiftTools;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * A picture pasted into the assistant: its chip above the box, then the question with its
 * picture in the chat; in Logsift's look, light and dark, and in Swing's own (Metal). A scripted
 * assistant answers (no model is asked). Screenshots {@code chat-image-*.png}.
 */
@Tag("visual")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ChatImagesVisualTest {
    private final Path shots = Path.of(System.getProperty("logsift.screenshots", "build/screenshots"));
    private final ScriptedAssistant engine = new ScriptedAssistant();
    private Path dir;
    private LogsiftTools tools;
    private JFrame frame;
    private ChatPanel assistant;

    @BeforeAll
    void setUp() throws Exception {
        Files.createDirectories(shots);
        dir = Files.createTempDirectory("logsift-chat-images");
        ChatService.useFactory((settings, home) -> engine);
    }

    @AfterEach
    void closeFrame() throws Exception {
        onEdt(() -> {
            if (assistant != null) {
                assistant.close();
            }
            if (frame != null) {
                frame.dispose();
            }
            return null;
        });
        if (tools != null) {
            tools.close();
            tools = null;
        }
    }

    @AfterAll
    void tearDown() throws Exception {
        onEdt(() -> {
            Theme.apply(Theme.Style.CLASSIC, false); // as the other visual tests expect
            return null;
        });
        ChatService.useFactory(null);
    }

    /** What a person would paste: a screenshot of an error page, a red banner with words. */
    static BufferedImage errorScreenshot() {
        BufferedImage img = new BufferedImage(1600, 900, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 1600, 900);
        g.setColor(new Color(0xDC2626));
        g.fillRect(0, 0, 1600, 260);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 120));
        g.drawString("502 Bad Gateway", 80, 180);
        g.setColor(new Color(0x374151));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 56));
        g.drawString("checkout-api: upstream timed out", 80, 420);
        g.drawString("request id 7f3a-19c2 · 10:42:01", 80, 520);
        g.dispose();
        return img;
    }

    private void show(String home) throws Exception {
        LogsiftContext context = LogsiftContext.of(dir.resolve(home));
        tools = LogsiftTools.builder().home(context.home()).root(dir).client("visual test").build();
        onEdt(() -> {
            assistant = (ChatPanel) AssistantView.builder(context).tools(tools).build();
            frame = new JFrame("Host program");
            frame.add(assistant);
            frame.setSize(560, 720);
            frame.setLocation(60, 60);
            frame.setVisible(true);
            return null;
        });
        waitFor(assistant::isReady, "the assistant connected when shown");
    }

    /** Pastes the screenshot, shoots the box with its chip, asks, and shoots the question with its picture. */
    private void pasteAndAsk(String look) throws Exception {
        onEdt(() -> {
            // as Ctrl/⌘+V does: the box's paste, with a picture on the clipboard
            javax.swing.TransferHandler h = assistant.inputForTest().getTransferHandler();
            h.importData(new javax.swing.TransferHandler.TransferSupport(assistant.inputForTest(),
                    ChatImagesTest.offering(java.util.Map.of(java.awt.datatransfer.DataFlavor.imageFlavor,
                            errorScreenshot()))));
            assistant.inputForTest().setText("What does this error page say, and which log shows it?");
            return null;
        });
        waitFor(() -> assistant.imagesForTest().size() == 1 && assistant.imageChipsForTest().isShowing(), "the chip");
        BufferedImage box = shot("chat-image-chip-" + look);
        JComponent chip = onEdt(() -> (JComponent) assistant.imageChipsForTest().getComponent(0));
        assertRed(box, onScreen(chip), look + ": the picture shows in its chip");

        onEdt(() -> {
            assistant.sendForTest();
            return null;
        });
        waitFor(() -> !assistant.isAnswering() && assistant.transcriptForTest().viewsForTest().size() >= 3
                && !assistant.imageChipsForTest().isVisible(), "the answer");
        assertEquals(1, engine.pictures.get(engine.pictures.size() - 1).size(), "the picture went with the question");
        BufferedImage asked = shot("chat-image-question-" + look);
        ChatEntryView q = onEdt(() -> assistant.transcriptForTest().viewsForTest().get(0));
        JComponent row = onEdt(() -> find(q, "questionImages"));
        assertTrue(row != null, "the question has its pictures");
        assertRed(asked, onScreen(row), look + ": the picture shows in the question");
    }

    @Test
    @Order(1)
    void inLogsiftsLookLight() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(false);
            return null;
        });
        show("light");
        pasteAndAsk("logsift-light");
    }

    @Test
    @Order(2)
    void inLogsiftsLookDark() throws Exception {
        onEdt(() -> {
            logsift.theme.LogsiftTheme.install(true);
            return null;
        });
        show("dark");
        assertTrue(Theme.isDark());
        pasteAndAsk("logsift-dark");
    }

    @Test
    @Order(3)
    void inSwingsOwnLook() throws Exception {
        onEdt(() -> {
            UIManager.setLookAndFeel(new MetalLookAndFeel());
            return null;
        });
        show("metal");
        assertTrue(onEdt(() -> UIManager.getLookAndFeel() instanceof MetalLookAndFeel), "the assistant set no look");
        pasteAndAsk("metal");
    }

    private static JComponent find(java.awt.Container c, String name) {
        for (java.awt.Component k : c.getComponents()) {
            if (name.equals(k.getName()) && k instanceof JComponent j) {
                return j;
            }
            if (k instanceof java.awt.Container inner) {
                JComponent f = find(inner, name);
                if (f != null) {
                    return f;
                }
            }
        }
        return null;
    }

    /** The banner's red shows in {@code r}: enough clearly red pixels (loose: scaling and looks differ). */
    private static void assertRed(BufferedImage img, Rectangle r, String what) {
        int red = 0;
        for (int y = Math.max(0, r.y); y < Math.min(img.getHeight(), r.y + r.height); y++) {
            for (int x = Math.max(0, r.x); x < Math.min(img.getWidth(), r.x + r.width); x++) {
                Color c = new Color(img.getRGB(x, y));
                if (c.getRed() > 160 && c.getGreen() < 110 && c.getBlue() < 110) {
                    red++;
                }
            }
        }
        assertTrue(red >= 60, what + " (" + red + " red pixels in " + r + ")");
    }

    private Rectangle onScreen(JComponent c) throws Exception {
        return onEdt(() -> {
            Point p = SwingUtilities.convertPoint(c, 0, 0, frame.getRootPane());
            return new Rectangle(p.x, p.y, c.getWidth(), c.getHeight());
        });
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

    private static void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            onEdt(() -> null);
            Thread.sleep(150);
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
}
