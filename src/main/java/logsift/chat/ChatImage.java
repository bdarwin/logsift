package logsift.chat;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Transparency;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * A picture that goes with a question (a screenshot pasted, an image file dropped): made smaller
 * when it is big, as PNG (or JPEG when that is much smaller), ready to send to the model and to
 * keep with the chat. Pictures cost tokens only when the person adds them.
 *
 * @param name   its name for people (the file's, or "Pasted image")
 * @param mime   {@code image/png} or {@code image/jpeg}
 * @param width  its width in pixels, as sent
 * @param height its height in pixels, as sent
 * @param data   the encoded picture
 */
public record ChatImage(String name, String mime, int width, int height, byte[] data) {

    /** The most pictures one question takes. */
    public static final int MAX_COUNT = 5;
    /** The biggest picture file read (bigger ones are refused before they're read). */
    public static final long MAX_FILE_BYTES = 20L * 1024 * 1024;
    /** The longest side a picture is sent with: bigger ones are made smaller (models scale them down anyway). */
    public static final int MAX_SIDE = 1568;
    /** The most a picture may be once made smaller (models refuse much more). */
    public static final int MAX_BYTES = 3 * 1024 * 1024;
    /** A PNG bigger than this is sent as JPEG if that's smaller (a photo, a busy screenshot). */
    static final int PNG_SOFT_LIMIT = 1024 * 1024;

    /** The picture files that can be added, by their ending. */
    public static final Set<String> ENDINGS = Set.of("png", "jpg", "jpeg", "gif", "bmp", "webp", "heic", "heif",
            "tif", "tiff");

    /** Why a picture wasn't added, for people. */
    public static final class Refused extends Exception {
        private static final long serialVersionUID = 1L;

        public Refused(String why) {
            super(why);
        }
    }

    /** Whether this file looks like a picture (by its name). */
    public static boolean isPicture(Path file) {
        String n = file.getFileName() == null ? "" : file.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot > 0 && ENDINGS.contains(n.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** A picture file, made ready to send. */
    public static ChatImage read(Path file) throws Refused {
        String name = file.getFileName() == null ? file.toString() : file.getFileName().toString();
        if (!isPicture(file)) {
            throw new Refused(name + " isn't a picture (PNG, JPEG, GIF or BMP).");
        }
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            throw new Refused(name + " couldn't be read: " + e.getMessage());
        }
        if (size > MAX_FILE_BYTES) {
            throw new Refused(name + " is " + mb(size) + ": pictures up to " + mb(MAX_FILE_BYTES) + " can be added.");
        }
        BufferedImage img;
        try {
            img = ImageIO.read(file.toFile());
        } catch (IOException | RuntimeException e) {
            img = null;
        }
        if (img == null) {
            throw new Refused(name + " couldn't be read as a picture. Save it as PNG or JPEG and add it again.");
        }
        return of(img, name);
    }

    /** A picture (pasted), made ready to send: smaller when big, as PNG or JPEG. */
    public static ChatImage of(Image image, String name) throws Refused {
        BufferedImage img = buffered(image);
        if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) {
            throw new Refused("The picture couldn't be read.");
        }
        BufferedImage small = fit(img, MAX_SIDE);
        boolean opaque = small.getColorModel().getTransparency() == Transparency.OPAQUE || !hasAlpha(small);
        byte[] png = encode(small, "png", 0);
        String mime = "image/png";
        byte[] data = png;
        if (png.length > PNG_SOFT_LIMIT && opaque) {
            byte[] jpg = encode(rgb(small), "jpg", 0.85f);
            if (jpg.length < png.length) {
                data = jpg;
                mime = "image/jpeg";
            }
        }
        if (data.length > MAX_BYTES) {
            throw new Refused(name + " is still " + mb(data.length) + " made smaller: up to " + mb(MAX_BYTES) + " can be sent.");
        }
        return new ChatImage(name, mime, small.getWidth(), small.getHeight(), data);
    }

    /** The picture as Java draws it. */
    public BufferedImage decode() {
        try {
            return ImageIO.read(new ByteArrayInputStream(data));
        } catch (IOException e) {
            return null;
        }
    }

    /** The picture in base64, as models take it. */
    public String base64() {
        return Base64.getEncoder().encodeToString(data);
    }

    /** Its file ending: png or jpg. */
    public String ending() {
        return "image/jpeg".equals(mime) ? "jpg" : "png";
    }

    /** "Pasted image · 1280×720 · 220 KB", for a tooltip or the audit. */
    public String describe() {
        return name + " · " + width + "×" + height + " · " + size(data.length);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ChatImage c && c.name.equals(name) && c.mime.equals(mime) && c.width == width
                && c.height == height && java.util.Arrays.equals(c.data, data);
    }

    @Override
    public int hashCode() {
        return java.util.Arrays.hashCode(data);
    }

    @Override
    public String toString() {
        return "ChatImage[" + describe() + "]";
    }

    // ---------------------------------------------------------------- kept with the question

    /**
     * A picture as a question keeps it: its file in the chat's folder of pictures and what it is.
     *
     * @param file   its file's name (in {@code images/<chat>/})
     * @param name   its name for people
     * @param mime   its type
     * @param width  pixels
     * @param height pixels
     * @param bytes  its size
     */
    public record Ref(String file, String name, String mime, int width, int height, long bytes) {
        Map<String, Object> json() {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("file", file);
            m.put("name", name);
            m.put("mime", mime);
            m.put("w", width);
            m.put("h", height);
            m.put("bytes", bytes);
            return m;
        }
    }

    /** The pictures a question went with (none for other entries, or questions without). */
    public static List<Ref> refs(ChatMessage m) {
        return m == null || m.kind() != ChatMessage.Kind.USER ? List.of() : refs(m.args());
    }

    /** The pictures in what a question was asked with ({@link ChatHandles#record}). */
    public static List<Ref> refs(String args) {
        if (args == null || !args.contains("\"images\"")) {
            return List.of();
        }
        try {
            Map<String, Object> a = logsift.core.Json.parseObject(args);
            if (a == null || !(a.get("images") instanceof List<?> l)) {
                return List.of();
            }
            List<Ref> out = new ArrayList<>();
            for (Object o : l) {
                if (o instanceof Map<?, ?> r && r.get("file") != null) {
                    out.add(new Ref(r.get("file").toString(), str(r.get("name"), "Image"), str(r.get("mime"), "image/png"),
                            (int) num(r.get("w")), (int) num(r.get("h")), num(r.get("bytes"))));
                }
            }
            return out;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String str(Object o, String or) {
        return o == null ? or : o.toString();
    }

    private static long num(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        if (o instanceof logsift.core.Json.Num n) {
            try {
                return (long) Double.parseDouble(n.text());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        try {
            return o == null ? 0 : (long) Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- pictures

    /** "2.4 MB", "220 KB". */
    public static String size(long bytes) {
        return bytes >= 1024 * 1024 ? mb(bytes) : Math.max(1, (bytes + 512) / 1024) + " KB";
    }

    private static String mb(long bytes) {
        double m = bytes / (1024.0 * 1024.0);
        return (m == Math.rint(m) ? String.valueOf((long) m) : String.format(Locale.ROOT, "%.1f", m)) + " MB";
    }

    /** Any image as a BufferedImage (a pasted one may be a toolkit image still loading). */
    static BufferedImage buffered(Image image) {
        if (image == null) {
            return null;
        }
        if (image instanceof java.awt.image.MultiResolutionImage mr) {
            List<Image> variants = mr.getResolutionVariants();
            Image best = null;
            for (Image v : variants) {
                if (best == null || v.getWidth(null) > best.getWidth(null)) {
                    best = v;
                }
            }
            if (best != null && best != image) {
                image = best;
            }
        }
        if (image instanceof BufferedImage b) {
            return b;
        }
        image = new javax.swing.ImageIcon(image).getImage(); // waits until it's loaded
        int w = image.getWidth(null);
        int h = image.getHeight(null);
        if (w <= 0 || h <= 0) {
            return null;
        }
        BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = b.createGraphics();
        g.drawImage(image, 0, 0, null);
        g.dispose();
        return b;
    }

    /** The picture no bigger than {@code side} on its longest side (the same one when it fits). */
    public static BufferedImage fit(BufferedImage img, int side) {
        int w = img.getWidth();
        int h = img.getHeight();
        if (Math.max(w, h) <= side) {
            return img;
        }
        double scale = (double) side / Math.max(w, h);
        int tw = Math.max(1, (int) Math.round(w * scale));
        int th = Math.max(1, (int) Math.round(h * scale));
        int type = hasAlpha(img) ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage cur = img;
        int cw = w;
        int ch = h;
        // halved a step at a time, then to the size: a screenshot's text stays readable
        while (cw / 2 >= tw && ch / 2 >= th) {
            cw /= 2;
            ch /= 2;
            cur = draw(cur, cw, ch, type);
        }
        return cw == tw && ch == th ? cur : draw(cur, tw, th, type);
    }

    private static BufferedImage draw(BufferedImage from, int w, int h, int type) {
        BufferedImage to = new BufferedImage(w, h, type);
        Graphics2D g = to.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(from, 0, 0, w, h, null);
        g.dispose();
        return to;
    }

    private static boolean hasAlpha(BufferedImage img) {
        if (!img.getColorModel().hasAlpha()) {
            return false;
        }
        // a pasted screenshot often has an alpha channel that is opaque all over
        int w = img.getWidth();
        int h = img.getHeight();
        int step = Math.max(1, Math.max(w, h) / 200);
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                if ((img.getRGB(x, y) >>> 24) != 0xFF) {
                    return true;
                }
            }
        }
        return (img.getRGB(w - 1, h - 1) >>> 24) != 0xFF;
    }

    private static BufferedImage rgb(BufferedImage img) {
        if (img.getType() == BufferedImage.TYPE_INT_RGB) {
            return img;
        }
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.drawImage(img, 0, 0, null);
        g.dispose();
        return out;
    }

    private static byte[] encode(BufferedImage img, String format, float quality) throws Refused {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if ("jpg".equals(format)) {
                Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName("jpg");
                if (!it.hasNext()) {
                    throw new Refused("The picture couldn't be made into a JPEG.");
                }
                ImageWriter w = it.next();
                ImageWriteParam p = w.getDefaultWriteParam();
                p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                p.setCompressionQuality(quality);
                try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
                    w.setOutput(ios);
                    w.write(null, new IIOImage(img, null, null), p);
                } finally {
                    w.dispose();
                }
            } else if (!ImageIO.write(img, format, out)) {
                throw new Refused("The picture couldn't be made into a " + format.toUpperCase(Locale.ROOT) + ".");
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new Refused("The picture couldn't be made ready to send: " + e.getMessage());
        }
    }
}
