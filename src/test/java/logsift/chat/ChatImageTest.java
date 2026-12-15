package logsift.chat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pictures that go with a question: made smaller when big, PNG or JPEG, refused with a reason
 * when they can't go, kept with the chat and found again, removed with it; and what each engine is
 * sent for them.
 */
class ChatImageTest {
    @TempDir
    Path dir;

    /** A screenshot-like picture: flat colours and a few bars of "text". */
    static BufferedImage screenshot(int w, int h, Color fill) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(fill);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.DARK_GRAY);
        for (int y = 20; y < h - 20; y += 40) {
            g.fillRect(20, y, w / 2, 8);
        }
        g.dispose();
        return img;
    }

    /** A photo-like picture: noise all over, which PNG can't make small. */
    static BufferedImage noise(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Random r = new Random(7);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, r.nextInt(0xFFFFFF));
            }
        }
        return img;
    }

    @Test
    void aSmallPictureGoesAsItIsAsPng() throws Exception {
        ChatImage i = ChatImage.of(screenshot(320, 200, Color.GREEN), "Pasted image");
        assertEquals("image/png", i.mime());
        assertEquals(320, i.width());
        assertEquals(200, i.height());
        BufferedImage back = ImageIO.read(new java.io.ByteArrayInputStream(i.data()));
        assertEquals(320, back.getWidth());
        assertEquals(Color.GREEN.getRGB(), back.getRGB(300, 190), "the same pixels");
        assertArrayEquals(i.data(), Base64.getDecoder().decode(i.base64()));
        assertEquals("png", i.ending());
        assertTrue(i.describe().startsWith("Pasted image · 320×200 · "), i.describe());
    }

    @Test
    void aBigScreenshotIsMadeSmallerToTheLongestSide() throws Exception {
        ChatImage wide = ChatImage.of(screenshot(3840, 2160, Color.WHITE), "4k");
        assertEquals(ChatImage.MAX_SIDE, wide.width(), "the long side fits");
        assertEquals(Math.round(2160 * (double) ChatImage.MAX_SIDE / 3840), wide.height(), "kept its shape");
        BufferedImage back = wide.decode();
        assertEquals(wide.width(), back.getWidth());
        assertEquals(wide.height(), back.getHeight());
        ChatImage tall = ChatImage.of(screenshot(900, 5000, Color.WHITE), "tall");
        assertEquals(ChatImage.MAX_SIDE, tall.height());
        assertTrue(tall.width() < 900);
        assertTrue(wide.data().length <= ChatImage.MAX_BYTES);
    }

    @Test
    void aPhotoGoesAsJpegWhenPngWouldBeBig() throws Exception {
        ChatImage photo = ChatImage.of(noise(1400, 1000), "photo");
        assertEquals("image/jpeg", photo.mime(), "noise is big as PNG: JPEG is smaller");
        assertEquals("jpg", photo.ending());
        assertTrue(photo.data().length <= ChatImage.MAX_BYTES);
        assertNotNull(photo.decode());
        // see-through pictures stay PNG (JPEG has no transparency)
        BufferedImage clear = new BufferedImage(1400, 1000, BufferedImage.TYPE_INT_ARGB);
        Random r = new Random(3);
        for (int y = 0; y < 1000; y++) {
            for (int x = 0; x < 1400; x++) {
                clear.setRGB(x, y, (r.nextInt(255) << 24) | r.nextInt(0xFFFFFF));
            }
        }
        try {
            assertEquals("image/png", ChatImage.of(clear, "clear").mime());
        } catch (ChatImage.Refused e) {
            assertTrue(e.getMessage().contains("MB"), "too big to send, and said so: " + e.getMessage());
        }
    }

    @Test
    void picturesAreReadFromFilesAndOthersAreRefusedWithAReason() throws Exception {
        Path png = dir.resolve("shot.PNG");
        ImageIO.write(screenshot(200, 100, Color.RED), "png", png.toFile());
        ChatImage i = ChatImage.read(png);
        assertEquals("shot.PNG", i.name());
        assertEquals(200, i.width());
        Path jpg = dir.resolve("photo.jpeg");
        ImageIO.write(screenshot(300, 100, Color.BLUE), "jpg", jpg.toFile());
        assertEquals(300, ChatImage.read(jpg).width());

        Path text = Files.writeString(dir.resolve("notes.txt"), "hello");
        assertFalse(ChatImage.isPicture(text));
        assertTrue(assertThrows(ChatImage.Refused.class, () -> ChatImage.read(text)).getMessage()
                .contains("notes.txt isn't a picture"));
        Path broken = Files.writeString(dir.resolve("broken.png"), "not a png");
        assertTrue(assertThrows(ChatImage.Refused.class, () -> ChatImage.read(broken)).getMessage()
                .contains("couldn't be read as a picture"));
        Path huge = dir.resolve("huge.png");
        try (RandomAccessFile f = new RandomAccessFile(huge.toFile(), "rw")) {
            f.setLength(ChatImage.MAX_FILE_BYTES + 1);
        }
        String why = assertThrows(ChatImage.Refused.class, () -> ChatImage.read(huge)).getMessage();
        assertTrue(why.contains("huge.png") && why.contains("20 MB"), why);
    }

    @Test
    void aQuestionKeepsItsPicturesInTheChatsFolderAndTheyGoWithTheChat() throws Exception {
        Path chats = dir.resolve("chat");
        ChatImage red = ChatImage.of(screenshot(64, 32, Color.RED), "red.png");
        ChatImage blue = ChatImage.of(screenshot(48, 48, Color.BLUE), "Pasted image");
        String id;
        long seq;
        try (ChatStore store = ChatStore.open(chats)) {
            ChatInfo c = store.create("Pictures", "m", null);
            id = c.id();
            List<ChatImage.Ref> refs = store.keepImages(id, List.of(red, blue));
            assertEquals(2, refs.size());
            ChatMessage q = store.append(ChatMessage.user(id, "What colour is the error banner?",
                    ChatHandles.record(Map.of("log:1", "/var/log/app.log"), refs)));
            seq = q.seq();
            assertEquals("/var/log/app.log", ChatHandles.in(q, "log:1"), "the logs are kept as before");
            try (var files = Files.list(chats.resolve("images").resolve(id))) {
                assertEquals(2, files.count(), "a file for each, beside the chats' file");
            }
        }
        try (ChatStore store = ChatStore.open(chats)) {
            ChatMessage q = store.last(id, 10).get(0);
            assertEquals(seq, q.seq());
            assertEquals(List.of(red, blue), store.images(q), "the same pictures, after Logsift starts again");
            List<ChatImage.Ref> refs = ChatImage.refs(q);
            assertEquals("red.png", refs.get(0).name());
            assertEquals(64, refs.get(0).width());
            assertEquals(red.data().length, refs.get(0).bytes());
            // search reads the words only
            assertEquals(1, store.search("error banner", 10).size());
            assertEquals(0, store.search("red.png", 10).size(), "a picture's name isn't in the question's words");
            // the audit says the question carried pictures
            ChatAudit.Turn t = ChatAudit.turn(store, id, seq, ChatAudit.Settings.DEFAULT);
            assertEquals(2, t.images());
            assertTrue(ChatAudit.details(store, t).contains("- Pictures: 2 pictures went to the model with the question"));
            assertEquals(2, ChatAudit.turns(store, 0, 10, ChatAudit.Settings.DEFAULT).get(0).images());

            store.delete(id);
            assertFalse(Files.exists(chats.resolve("images").resolve(id)), "deleting the chat deletes its pictures");
            assertTrue(store.images(q).isEmpty());
        }
    }

    @Test
    void aQuestionWithoutPicturesKeepsWhatItDid() {
        assertEquals(ChatHandles.record(Map.of("log:1", "/a.log")), ChatHandles.record(Map.of("log:1", "/a.log"), List.of()));
        assertEquals(null, ChatHandles.record(null, List.of()));
        assertTrue(ChatImage.refs(ChatMessage.user("c", "hi", ChatHandles.record(Map.of("log:1", "/a.log")))).isEmpty());
        assertTrue(ChatImage.refs(ChatMessage.note("c", "x")).isEmpty());
        assertTrue(ChatImage.refs("{not json").isEmpty());
    }

    @Test
    void inMemoryPicturesGoWhenTheStoreCloses() throws Exception {
        Path where;
        try (ChatStore store = ChatStore.inMemory()) {
            ChatInfo c = store.create("x", "m", null);
            store.keepImages(c.id(), List.of(ChatImage.of(screenshot(10, 10, Color.RED), "r")));
            where = store.imagesDir();
            assertTrue(Files.isDirectory(where.resolve(c.id())));
        }
        assertFalse(Files.exists(where), "a folder of its own, removed");
    }

    @Test
    void aPictureNameCantLeaveTheChatsFolder() throws Exception {
        try (ChatStore store = ChatStore.open(dir.resolve("chat"))) {
            ChatInfo c = store.create("x", "m", null);
            Files.writeString(dir.resolve("secret.png"), "x");
            assertEquals(null, store.image(c.id(), new ChatImage.Ref("../../secret.png", "s", "image/png", 1, 1, 1)));
            assertThrows(IllegalArgumentException.class, () -> store.keepImages("../x",
                    List.of(ChatImage.of(screenshot(10, 10, Color.RED), "r"))));
        }
    }

    // ---------------------------------------------------------------- what each engine is sent

    @Test
    void claudeCodeGetsAUserMessageWithImageBlocks() throws Exception {
        ChatImage red = ChatImage.of(screenshot(20, 10, Color.RED), "red.png");
        String line = ClaudeEngine.userMessage("What colour?", List.of(red), "sess-1");
        assertTrue(line.endsWith("\n") && line.indexOf('\n') == line.length() - 1, "one JSON line");
        Map<String, Object> m = logsift.core.Json.parseObject(line.strip());
        assertEquals("user", m.get("type"));
        assertEquals("sess-1", m.get("session_id"));
        @SuppressWarnings("unchecked")
        Map<String, Object> message = (Map<String, Object>) m.get("message");
        assertEquals("user", message.get("role"));
        List<?> content = (List<?>) message.get("content");
        assertEquals(2, content.size(), "the picture, then the words");
        Map<?, ?> image = (Map<?, ?>) content.get(0);
        assertEquals("image", image.get("type"));
        Map<?, ?> source = (Map<?, ?>) image.get("source");
        assertEquals("base64", source.get("type"));
        assertEquals("image/png", source.get("media_type"));
        assertArrayEquals(red.data(), Base64.getDecoder().decode(source.get("data").toString()));
        Map<?, ?> words = (Map<?, ?>) content.get(1);
        assertEquals("text", words.get("type"));
        assertEquals("What colour?", words.get("text"));
        assertEquals("", logsift.core.Json.parseObject(ClaudeEngine.userMessage("x", List.of(red), null).strip())
                .get("session_id"));
    }

    @Test
    void claudeCodeReadsJsonOnItsInputOnlyWhenPicturesGo(@TempDir Path work) {
        ClaudeEngine e = new ClaudeEngine(Path.of("claude"), work);
        List<String> plain = e.command("claude-code/haiku", "low", work.resolve("i.md"), "{}", null);
        assertFalse(plain.contains("--input-format"), "a question of words goes in as it did");
        List<String> json = e.command("claude-code/haiku", "low", work.resolve("i.md"), "{}", "s", true);
        assertEquals("stream-json", json.get(json.indexOf("--input-format") + 1));
        for (ChatEngine.Model m : e.models()) {
            assertTrue(m.images() > 0, m.name() + " sees pictures");
        }
    }

    @Test
    void copilotGetsEachPictureAsABlobAttachment() throws Exception {
        ChatImage red = ChatImage.of(screenshot(20, 10, Color.RED), "red.png");
        ChatImage photo = ChatImage.of(noise(1400, 1000), "photo.jpg");
        com.microsoft.copilot.rpc.MessageOptions o = CopilotEngine.message("What colour?", List.of(red, photo));
        assertEquals("What colour?", o.getPrompt());
        assertEquals(2, o.getAttachments().size());
        var a = (com.microsoft.copilot.rpc.BlobAttachment) o.getAttachments().get(0);
        assertEquals("blob", a.getType());
        assertEquals("image/png", a.getMimeType());
        assertEquals("red.png", a.getDisplayName());
        assertArrayEquals(red.data(), Base64.getDecoder().decode(a.getData()));
        assertEquals("image/jpeg", ((com.microsoft.copilot.rpc.BlobAttachment) o.getAttachments().get(1)).getMimeType());
        // as it goes to Copilot's runtime: {"type":"blob","data":…,"mimeType":…}
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(a);
        assertTrue(json.contains("\"type\":\"blob\"") && json.contains("\"mimeType\":\"image/png\"")
                && json.contains("\"data\":\""), json);
    }

    @Test
    void copilotSaysWhichModelsSeePictures() {
        var sees = new com.microsoft.copilot.generated.rpc.ModelCapabilities(
                new com.microsoft.copilot.generated.rpc.ModelCapabilitiesSupports(true, true, true, true, null),
                new com.microsoft.copilot.generated.rpc.ModelCapabilitiesLimits(1000L, 100L, 2000L,
                        new com.microsoft.copilot.generated.rpc.ModelCapabilitiesLimitsVision(
                                List.of("image/png", "image/jpeg"), 1L, 3_145_728L)));
        assertEquals(1, CopilotEngine.images(sees), "as many as it takes");
        var blind = new com.microsoft.copilot.generated.rpc.ModelCapabilities(
                new com.microsoft.copilot.generated.rpc.ModelCapabilitiesSupports(true, false, true, true, null), null);
        assertEquals(0, CopilotEngine.images(blind));
        var noLimit = new com.microsoft.copilot.generated.rpc.ModelCapabilities(
                new com.microsoft.copilot.generated.rpc.ModelCapabilitiesSupports(null, true, null, null, null), null);
        assertEquals(ChatImage.MAX_COUNT, CopilotEngine.images(noLimit));
        assertEquals(ChatEngine.Model.IMAGES_UNKNOWN, CopilotEngine.images(null));
        assertTrue(new ChatEngine.Model("m", "M", 0, 0, 0, List.of(), null, true, 0).blind());
        assertFalse(new ChatEngine.Model("m", "M", 0, 0, 0, List.of(), null, true).blind(), "unknown: sent, and the model says");
    }
}
