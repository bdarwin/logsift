package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import logsift.chat.ChatEngine;
import logsift.chat.ChatImage;
import logsift.chat.ChatMessage;
import logsift.chat.ChatService;
import logsift.embed.LogsiftTools;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pictures pasted or dropped on the question box (without a display; a scripted assistant, no
 * model asked): a screenshot, picture files, Linux's list of file URIs; words paste exactly as
 * before; what can't be added is said; the pictures go with the question, show in it, and come
 * back when the chat is opened again.
 */
class ChatImagesTest {
    @TempDir
    Path dir;
    private final ScriptedAssistant engine = new ScriptedAssistant();
    private final List<AssistantView> views = new ArrayList<>();
    private final List<LogsiftTools> tools = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        onEdt(() -> {
            views.forEach(AssistantView::close);
            return null;
        });
        tools.forEach(LogsiftTools::close);
        ChatService.useFactory(null);
    }

    /** What a clipboard or a drag offers: these flavors, with these values. */
    static Transferable offering(Map<DataFlavor, Object> data) {
        return new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return data.keySet().toArray(new DataFlavor[0]);
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor f) {
                return data.containsKey(f);
            }

            @Override
            public Object getTransferData(DataFlavor f) throws UnsupportedFlavorException {
                if (!data.containsKey(f)) {
                    throw new UnsupportedFlavorException(f);
                }
                return data.get(f);
            }
        };
    }

    static BufferedImage picture(int w, int h, Color c) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }

    private static Map<DataFlavor, Object> flavors(Object... kv) {
        Map<DataFlavor, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((DataFlavor) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void aScreenshotOnTheClipboardIsAPicture() {
        Image shot = picture(40, 30, Color.GREEN);
        ChatImages.Incoming in = ChatImages.read(offering(flavors(DataFlavor.imageFlavor, shot)));
        assertNotNull(in);
        assertEquals(List.of(shot), in.images());
        assertTrue(in.files().isEmpty());
    }

    @Test
    void wordsStayWordsEvenWithAPictureOfThem() {
        assertNull(ChatImages.read(new StringSelection("connection refused")), "plain text: the box's own paste");
        // office programs copy the words and a picture of them: the words win
        assertNull(ChatImages.read(offering(flavors(DataFlavor.stringFlavor, "Q3 numbers", DataFlavor.imageFlavor,
                picture(10, 10, Color.WHITE)))));
        // a picture with no words beside it is a picture
        assertNotNull(ChatImages.read(offering(flavors(DataFlavor.stringFlavor, " ", DataFlavor.imageFlavor,
                picture(10, 10, Color.WHITE)))));
    }

    @Test
    void pictureFilesCopiedOrDroppedArePictures() throws Exception {
        Path png = dir.resolve("error.png");
        Path log = Files.writeString(dir.resolve("app.log"), "x");
        Transferable files = offering(flavors(DataFlavor.javaFileListFlavor, List.of(png.toFile(), log.toFile())));
        ChatImages.Incoming in = ChatImages.read(files);
        assertEquals(List.of(png), in.files());
        assertEquals(List.of(log), in.refused(), "said, not added");
        // files with no picture among them: pasted, their names as before; dropped, refused with a reason
        Transferable logs = offering(flavors(DataFlavor.javaFileListFlavor, List.of(log.toFile())));
        assertNull(ChatImages.read(logs));
        assertEquals(List.of(log), ChatImages.read(logs, true).refused());
    }

    @Test
    void linuxFileManagersCopyAListOfFileUris() throws Exception {
        Path png = dir.resolve("a b.png");
        String list = "# copied\r\n" + png.toUri() + "\r\n";
        ChatImages.Incoming in = ChatImages.read(offering(flavors(ChatImages.URI_LIST, list,
                DataFlavor.stringFlavor, list)));
        assertNotNull(in);
        assertEquals(List.of(png), in.files());
        assertNull(ChatImages.uris("https://example.com/a.png"), "a web address is words");
        assertNull(ChatImages.read(offering(flavors(ChatImages.URI_LIST, "https://example.com/a.png",
                DataFlavor.stringFlavor, "https://example.com/a.png"))));
    }

    @Test
    void theBoxPastesWordsAsBeforeAndTakesPictures() throws Exception {
        List<ChatImages.Incoming> taken = new ArrayList<>();
        JTextArea box = onEdt(() -> {
            JTextArea a = new JTextArea();
            a.setTransferHandler(new ChatImages.Handler(a.getTransferHandler(), taken::add));
            return a;
        });
        onEdt(() -> {
            TransferHandler h = box.getTransferHandler();
            assertTrue(h.importData(new TransferHandler.TransferSupport(box, new StringSelection("refused at 10:42"))));
            assertTrue(h.importData(new TransferHandler.TransferSupport(box, offering(flavors(DataFlavor.imageFlavor,
                    picture(8, 8, Color.RED))))));
            return null;
        });
        assertEquals("refused at 10:42", onEdt(box::getText), "words pasted into the box");
        assertEquals(1, taken.size(), "the picture taken, not pasted as words");
        // copying from the box is the box's own
        onEdt(() -> {
            box.selectAll();
            java.awt.datatransfer.Clipboard clip = new java.awt.datatransfer.Clipboard("test");
            box.getTransferHandler().exportToClipboard(box, clip, TransferHandler.COPY);
            assertEquals("refused at 10:42", clip.getData(DataFlavor.stringFlavor));
            return null;
        });
    }

    @Test
    void aModelThatCantSeePicturesIsSaidBeforeAnythingIsSent() {
        ChatEngine.Model blind = new ChatEngine.Model("o", "Old model", 0, 0, 0, List.of(), null, true, 0);
        ChatEngine.Model one = new ChatEngine.Model("g", "One-picture model", 0, 0, 0, List.of(), null, true, 1);
        ChatEngine.Model unknown = new ChatEngine.Model("u", "Unknown", 0, 0, 0, List.of(), null, true);
        assertNull(ChatPanel.refusedFor(blind, 0), "no pictures: nothing to say");
        assertEquals("Old model can't see pictures. Choose another model, or remove the pictures.",
                ChatPanel.refusedFor(blind, 1));
        assertNull(ChatPanel.refusedFor(one, 1));
        assertEquals("One-picture model takes one picture with a question. Remove one, or choose another model.",
                ChatPanel.refusedFor(one, 2));
        assertNull(ChatPanel.refusedFor(unknown, 5), "sent: the model says if it can't");
    }

    // ---------------------------------------------------------------- in the assistant

    private ChatPanel connectedView() throws Exception {
        Path home = dir.resolve("host");
        ChatService.useFactory((settings, h) -> engine);
        LogsiftContext ctx = LogsiftContext.of(home);
        LogsiftTools t = LogsiftTools.builder().home(home).root(dir).client("test host").build();
        tools.add(t);
        ChatPanel v = (ChatPanel) onEdt(() -> AssistantView.builder(ctx).tools(t).build());
        views.add(v);
        onEdt(() -> {
            v.connect();
            return null;
        });
        waitFor(v::isReady, "connected");
        return v;
    }

    @Test
    void picturesShowAboveTheBoxGoWithTheQuestionAndComeBackWithTheChat() throws Exception {
        ChatPanel v = connectedView();
        Path png = dir.resolve("banner.png");
        ImageIO.write(picture(2400, 1200, Color.RED), "png", png.toFile());
        Path notes = Files.writeString(dir.resolve("notes.txt"), "x");
        onEdt(() -> {
            v.imagesIn(ChatImages.read(offering(flavors(DataFlavor.imageFlavor, picture(64, 48, Color.GREEN)))));
            v.imagesIn(ChatImages.read(offering(flavors(DataFlavor.javaFileListFlavor,
                    List.of(png.toFile(), notes.toFile()))), true));
            return null;
        });
        waitFor(() -> !v.imagesComingForTest() && v.imagesForTest().size() == 2, "two pictures added");
        assertEquals("notes.txt isn't a picture.", onEdt(v::imageNoteForTest), "said why");
        assertEquals(2, onEdt(() -> named(v.imageChipsForTest(), "imageChip").size()), "a chip for each");
        assertTrue(onEdt(() -> v.imageChipsForTest().isVisible()));
        ChatImage big = onEdt(() -> v.imagesForTest().get(1));
        assertEquals("banner.png", big.name());
        assertEquals(ChatImage.MAX_SIDE, big.width(), "made smaller before it is sent");

        // × takes one out
        onEdt(() -> {
            ((javax.swing.JButton) named(v.imageChipsForTest(), "removeImage").get(0)).doClick();
            return null;
        });
        assertEquals(List.of("banner.png"), onEdt(() -> v.imagesForTest().stream().map(ChatImage::name).toList()));

        onEdt(() -> v.ask("What colour is the banner?"));
        waitFor(() -> !v.isAnswering() && !engine.pictures.isEmpty() && v.transcriptForTest().viewsForTest().size() >= 2,
                "answered");
        assertEquals(1, engine.pictures.get(0).size(), "the picture went with the question");
        assertEquals(big, engine.pictures.get(0).get(0));
        assertTrue(onEdt(() -> v.imagesForTest().isEmpty() && !v.imageChipsForTest().isVisible()), "the box is empty again");
        ChatEntryView question = onEdt(() -> v.transcriptForTest().viewsForTest().get(0));
        assertEquals(ChatMessage.Kind.USER, question.message().kind());
        assertEquals(1, onEdt(() -> thumbs(question).size()), "the question shows its picture");

        // a question of words only: nothing more goes with it
        onEdt(() -> v.ask("And the footer?"));
        waitFor(() -> !v.isAnswering() && engine.pictures.size() == 2, "answered again");
        assertEquals(List.of(), engine.pictures.get(1));

        // opened again: the picture is back, read from the chat's folder
        String id = onEdt(() -> v.chatForTest().id());
        onEdt(() -> {
            v.newChat();
            v.openChatForTest(id);
            return null;
        });
        waitFor(() -> !v.transcriptForTest().viewsForTest().isEmpty(), "the chat shown");
        ChatEntryView again = onEdt(() -> v.transcriptForTest().viewsForTest().get(0));
        assertEquals(1, onEdt(() -> thumbs(again).size()));
        assertEquals(big, onEdt(() -> thumbs(again).get(0).image()));
        assertTrue(Files.isDirectory(dir.resolve("host").resolve("chat").resolve("images").resolve(id)),
                "in the program's own folder, never Logsift's");
    }

    @Test
    void aQuestionTakesUpToFivePictures() throws Exception {
        ChatPanel v = connectedView();
        onEdt(() -> {
            for (int i = 0; i < ChatImage.MAX_COUNT + 2; i++) {
                v.addImage(picture(20, 20, Color.BLUE), "p" + i);
            }
            return null;
        });
        waitFor(() -> !v.imagesComingForTest() && v.imagesForTest().size() == ChatImage.MAX_COUNT, "five added");
        assertEquals("A question takes up to 5 pictures: remove one to add another.", onEdt(v::imageNoteForTest));
    }

    private static List<ChatImages.Thumb> thumbs(Container c) {
        List<ChatImages.Thumb> out = new ArrayList<>();
        for (Component k : c.getComponents()) {
            if (k instanceof ChatImages.Thumb t) {
                out.add(t);
            }
            if (k instanceof Container inner) {
                out.addAll(thumbs(inner));
            }
        }
        return out;
    }

    private static List<Component> named(Container c, String name) {
        List<Component> out = new ArrayList<>();
        for (Component k : c.getComponents()) {
            if (name.equals(k.getName())) {
                out.add(k);
            }
            if (k instanceof Container inner) {
                out.addAll(named(inner, name));
            }
        }
        return out;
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

    static File file(Path p) {
        return p.toFile();
    }
}
