package logsift.forms;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import javax.swing.Icon;

/** Small shapes drawn rather than taken from a font, so they look the same in every look and font. */
final class Glyphs {
    private Glyphs() {}

    /** A chevron pointing down, {@code w} wide, centered at (cx, cy). */
    static void chevron(Graphics2D g, double cx, double cy, double w, Color color) {
        Path2D p = new Path2D.Double();
        p.moveTo(cx - w / 2, cy - w / 4);
        p.lineTo(cx, cy + w / 4);
        p.lineTo(cx + w / 2, cy - w / 4);
        g.setColor(color);
        g.setStroke(new BasicStroke((float) Math.max(1.2, w / 6), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(p);
    }

    /** A plus, {@code w} wide, centered at (cx, cy). */
    static void plus(Graphics2D g, double cx, double cy, double w, Color color) {
        Path2D p = new Path2D.Double();
        p.moveTo(cx - w / 2, cy);
        p.lineTo(cx + w / 2, cy);
        p.moveTo(cx, cy - w / 2);
        p.lineTo(cx, cy + w / 2);
        g.setColor(color);
        g.setStroke(new BasicStroke((float) Math.max(1.2, w / 7), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(p);
    }

    /** A small triangle in a cell's top right corner: something is wrong there. */
    static void corner(Graphics2D g, int right, int top, int size, Color color) {
        Path2D p = new Path2D.Double();
        p.moveTo(right - size, top);
        p.lineTo(right, top);
        p.lineTo(right, top + size);
        p.closePath();
        g.setColor(color);
        g.fill(p);
    }

    /** Three dots: choose a file. */
    static final class Dots implements Icon {
        private final int size;
        private final Color color;

        Dots(int size, Color color) {
            this.size = size;
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            Palette.hints(g2);
            g2.setColor(color);
            double d = Math.max(2.4, size / 5.5);
            double gap = (size - 3 * d) / 2;
            for (int i = 0; i < 3; i++) {
                g2.fill(new Ellipse2D.Double(x + i * (d + gap), y + size / 2.0 - d / 2, d, d));
            }
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }

    /** A chevron as an icon: open the list. */
    static final class Chevron implements Icon {
        private final int size;
        private final Color color;

        Chevron(int size, Color color) {
            this.size = size;
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            Palette.hints(g2);
            chevron(g2, x + size / 2.0, y + size / 2.0, size * 0.62, color);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }

    /** A dot, for the problems in the status line. */
    static final class Dot implements Icon {
        private final int size;
        private final Color color;

        Dot(int size, Color color) {
            this.size = size;
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            Palette.hints(g2);
            g2.setColor(color);
            g2.fill(new Ellipse2D.Double(x, y, size, size));
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }
}
