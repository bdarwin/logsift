package logsift.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import logsift.chat.ChatImage;

/**
 * Pictures in the assistant: taken from a paste or a drop on the question box (a screenshot, or
 * picture files copied in a file manager), shown as small pictures with × before they're sent,
 * and in the question once asked, where a click shows one bigger.
 */
final class ChatImages {
    private ChatImages() {
    }

    /** How tall a picture is shown above the box and in a question. */
    static final int THUMB = 56;

    /**
     * What a paste or drop brought: pictures, picture files, and files that aren't pictures.
     *
     * @param images  pictures (a screenshot pasted)
     * @param files   picture files
     * @param refused files that aren't pictures
     */
    record Incoming(List<Image> images, List<Path> files, List<Path> refused) {
        boolean isEmpty() {
            return images.isEmpty() && files.isEmpty() && refused.isEmpty();
        }
    }

    /** Linux file managers copy files as a list of their URIs. */
    static final DataFlavor URI_LIST = uriList();

    private static DataFlavor uriList() {
        try {
            return new DataFlavor("text/uri-list;class=java.lang.String");
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    /**
     * What a paste or drop brings that the box takes as pictures, or null when it is for the box
     * as it was (words: text that came with a picture, as office programs copy, stays text).
     */
    static Incoming read(Transferable t) {
        return read(t, false);
    }

    /**
     * The same; {@code drop}: files dropped that aren't pictures are refused (and said so), where
     * a paste of them gives their names as words, as it did.
     */
    static Incoming read(Transferable t, boolean drop) {
        if (t == null) {
            return null;
        }
        List<Path> files = files(t);
        if (files != null && !files.isEmpty()) {
            List<Path> pictures = new ArrayList<>();
            List<Path> other = new ArrayList<>();
            for (Path f : files) {
                (ChatImage.isPicture(f) ? pictures : other).add(f);
            }
            // a paste of files with no picture among them: the box does what it did with them
            return pictures.isEmpty() && !drop ? null : new Incoming(List.of(), pictures, other);
        }
        if (t.isDataFlavorSupported(DataFlavor.imageFlavor)) {
            if (t.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                try {
                    Object s = t.getTransferData(DataFlavor.stringFlavor);
                    if (s instanceof String text && !text.isBlank()) {
                        return null; // words with a picture of them: the words
                    }
                } catch (Exception e) {
                    // no words to be had: the picture
                }
            }
            try {
                Object o = t.getTransferData(DataFlavor.imageFlavor);
                if (o instanceof Image img) {
                    return new Incoming(List.of(img), List.of(), List.of());
                }
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /** Whether it brings pictures (without reading them: for a drag passing over). */
    static boolean offersPictures(TransferHandler.TransferSupport s) {
        if (s.isDataFlavorSupported(DataFlavor.imageFlavor) && !s.isDataFlavorSupported(DataFlavor.stringFlavor)) {
            return true;
        }
        if (s.isDrop()) {
            // a drag's files can't be read before the drop on every system: files are taken, and sorted then
            return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                    || (URI_LIST != null && s.isDataFlavorSupported(URI_LIST));
        }
        return read(s.getTransferable()) != null;
    }

    /** The files it brings (a file list, or Linux's list of URIs), or null. */
    static List<Path> files(Transferable t) {
        try {
            if (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                @SuppressWarnings("unchecked")
                List<File> l = (List<File>) t.getTransferData(DataFlavor.javaFileListFlavor);
                return l.stream().map(File::toPath).toList();
            }
            if (URI_LIST != null && t.isDataFlavorSupported(URI_LIST)) {
                return uris((String) t.getTransferData(URI_LIST));
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /** The files in a list of URIs (one a line, # comments); null when a line isn't a file's. */
    static List<Path> uris(String list) {
        if (list == null) {
            return null;
        }
        List<Path> out = new ArrayList<>();
        for (String line : list.replace("\r\n", "\n").split("\n")) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            if (!l.startsWith("file:")) {
                return null; // web addresses: text
            }
            try {
                out.add(Path.of(new URI(l)));
            } catch (Exception e) {
                return null;
            }
        }
        return out.isEmpty() ? null : out;
    }

    /**
     * The question box's paste and drop: pictures go to {@code taken}; words, and anything else,
     * to what the box did before, so text pastes and copies exactly as it did.
     */
    static final class Handler extends TransferHandler {
        private static final long serialVersionUID = 1L;
        private final transient TransferHandler previous;
        private final transient Consumer<Incoming> taken;

        Handler(TransferHandler previous, Consumer<Incoming> taken) {
            this.previous = previous;
            this.taken = taken;
        }

        @Override
        public boolean canImport(TransferSupport s) {
            if (offersPictures(s)) {
                if (s.isDrop() && (s.getSourceDropActions() & COPY) != 0) {
                    s.setDropAction(COPY);
                }
                return true;
            }
            return previous != null && previous.canImport(s);
        }

        @Override
        public boolean importData(TransferSupport s) {
            Incoming in = read(s.getTransferable(), s.isDrop());
            if (in != null) {
                taken.accept(in);
                return true;
            }
            return previous != null && previous.importData(s);
        }

        @Override
        public int getSourceActions(JComponent c) {
            return previous != null ? previous.getSourceActions(c) : NONE;
        }

        @Override
        public void exportToClipboard(JComponent comp, Clipboard clip, int action) {
            if (previous != null) {
                previous.exportToClipboard(comp, clip, action);
            }
        }

        @Override
        public void exportAsDrag(JComponent comp, InputEvent e, int action) {
            if (previous != null) {
                previous.exportAsDrag(comp, e, action);
            }
        }

        @Override
        public Icon getVisualRepresentation(Transferable tr) {
            return previous != null ? previous.getVisualRepresentation(tr) : null;
        }
    }

    // ---------------------------------------------------------------- showing them

    /** A picture drawn small, its corners rounded; a click shows it bigger. */
    static final class Thumb extends JComponent {
        private static final long serialVersionUID = 1L;
        private final transient BufferedImage small;
        private final transient ChatImage image;

        Thumb(ChatImage image, int height) {
            this.image = image;
            BufferedImage full = image.decode();
            BufferedImage s = null;
            int w = height;
            if (full != null) {
                int fit = Math.max(height, Math.min(height * 3, (int) Math.round(height * (double) full.getWidth()
                        / Math.max(1, full.getHeight()))));
                s = ChatImage.fit(full, Math.max(fit, height) * 2); // drawn at twice for sharp HiDPI screens
                w = Math.min(height * 3, Math.max(24, (int) Math.round(height * (double) full.getWidth()
                        / Math.max(1, full.getHeight()))));
            }
            small = s;
            setPreferredSize(new Dimension(w, height));
            setMinimumSize(getPreferredSize());
            setMaximumSize(getPreferredSize());
            setToolTipText("<html>" + esc(image.describe()) + "<br>Click to see it bigger</html>");
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        view(Thumb.this, image);
                    }
                }
            });
        }

        ChatImage image() {
            return image;
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D r = new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, 8, 8);
            g.setColor(Theme.color("Logsift.chip.background", 0xE8EDF5, 0x33383F));
            g.fill(r);
            if (small != null) {
                g.clip(r);
                // covers the box, centred: a wide screenshot shows its middle
                double scale = Math.max((double) w / small.getWidth(), (double) h / small.getHeight());
                int dw = (int) Math.ceil(small.getWidth() * scale);
                int dh = (int) Math.ceil(small.getHeight() * scale);
                g.drawImage(small, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
                g.setClip(null);
            }
            g.setColor(Theme.uiColor("Component.borderColor", Theme.pick(new Color(0xC9CED6), new Color(0x4A4F57))));
            g.draw(r);
            g.dispose();
        }
    }

    /** A picture waiting to be sent: small, with × to take it out. */
    static JComponent chip(ChatImage image, Runnable remove) {
        Thumb t = new Thumb(image, THUMB - 12);
        JButton[] close = new JButton[1];
        JPanel p = new JPanel(null) {
            @Override
            public void doLayout() {
                Dimension td = t.getPreferredSize();
                t.setBounds(0, 4, td.width, td.height);
                Dimension xd = close[0].getPreferredSize();
                close[0].setBounds(td.width - xd.width + 6, 0, xd.width, xd.height);
            }

            @Override
            public Dimension getPreferredSize() {
                Dimension td = t.getPreferredSize();
                return new Dimension(td.width + 6, td.height + 4);
            }
        };
        p.setName("imageChip");
        p.setOpaque(false);
        JButton x = new JButton("×") {
            @Override
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(new Color(0, 0, 0, getModel().isRollover() ? 200 : 150));
                int d = Math.min(getWidth(), getHeight()) - 4;
                g.fillOval((getWidth() - d) / 2, (getHeight() - d) / 2, d, d);
                g.setColor(Color.WHITE);
                g.setFont(getFont());
                var fm = g.getFontMetrics();
                g.drawString("×", (getWidth() - fm.stringWidth("×")) / 2,
                        (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                g.dispose();
            }
        };
        x.setName("removeImage");
        x.setContentAreaFilled(false);
        x.setBorderPainted(false);
        x.setFocusable(false);
        x.setPreferredSize(new Dimension(20, 20));
        x.setToolTipText("Leave this picture out of the question");
        x.getAccessibleContext().setAccessibleName("Remove picture " + image.name());
        x.addActionListener(e -> remove.run());
        close[0] = x;
        p.add(t);
        p.add(x);
        p.setComponentZOrder(x, 0);
        return p;
    }

    /** The pictures of a question in the chat, in a row. */
    static JComponent row(List<ChatImage> images) {
        JPanel p = new JPanel(new WrapLayout(java.awt.FlowLayout.LEFT, 4, 2));
        p.setName("questionImages");
        p.setOpaque(false);
        for (ChatImage i : images) {
            p.add(new Thumb(i, THUMB));
        }
        return p;
    }

    /** Shows a picture bigger, in a window of its own (Esc or a click closes it). */
    static void view(Component from, ChatImage image) {
        BufferedImage full = image.decode();
        if (full == null) {
            return;
        }
        java.awt.Window owner = SwingUtilities.getWindowAncestor(from);
        JDialog d = new JDialog(owner, image.name(), java.awt.Dialog.ModalityType.MODELESS);
        d.setName("imageViewer");
        java.awt.Rectangle screen = owner != null ? owner.getGraphicsConfiguration().getBounds()
                : new java.awt.Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        int maxW = (int) (screen.width * 0.8);
        int maxH = (int) (screen.height * 0.8);
        double scale = Math.min(1.0, Math.min((double) maxW / full.getWidth(), (double) maxH / full.getHeight()));
        BufferedImage shown = scale < 1 ? ChatImage.fit(full, (int) Math.round(Math.max(full.getWidth(),
                full.getHeight()) * scale)) : full;
        JLabel pic = new JLabel(new javax.swing.ImageIcon(shown));
        pic.setToolTipText(image.describe());
        JScrollPane sp = new JScrollPane(pic);
        sp.setBorder(BorderFactory.createEmptyBorder());
        JPanel content = new JPanel(new BorderLayout());
        content.add(sp, BorderLayout.CENTER);
        JLabel about = new JLabel(image.describe());
        about.setForeground(Theme.dimmedForeground());
        about.setBorder(BorderFactory.createEmptyBorder(4, 8, 6, 8));
        content.add(about, BorderLayout.SOUTH);
        d.setContentPane(content);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        pic.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                d.dispose();
            }
        });
        d.pack();
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
