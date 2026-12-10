package logsift.theme;

import com.formdev.flatlaf.ui.FlatButtonUI;
import com.formdev.flatlaf.ui.FlatLabelUI;
import com.formdev.flatlaf.ui.FlatToggleButtonUI;
import com.formdev.flatlaf.ui.FlatUIUtils;
import java.awt.Graphics;
import java.awt.Rectangle;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.plaf.ComponentUI;

/**
 * FlatLaf's labels and buttons, drawing symbols Inter lacks (▾, ✕, …) as ones it has. The
 * theme's properties name these; a program doesn't use them itself.
 */
public final class LogsiftUI {
    private LogsiftUI() {}

    public static final class Label extends FlatLabelUI {
        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                    ? FlatUIUtils.createSharedUI(Label.class, () -> new Label(true))
                    : new Label(false);
        }

        private Label(boolean shared) {
            super(shared);
        }

        @Override
        protected void paintEnabledText(JLabel l, Graphics g, String s, int textX, int textY) {
            super.paintEnabledText(l, g, Symbols.fix(s, l.getFont()), textX, textY);
        }

        @Override
        protected void paintDisabledText(JLabel l, Graphics g, String s, int textX, int textY) {
            super.paintDisabledText(l, g, Symbols.fix(s, l.getFont()), textX, textY);
        }
    }

    public static final class Button extends FlatButtonUI {
        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                    ? FlatUIUtils.createSharedUI(Button.class, () -> new Button(true))
                    : new Button(false);
        }

        private Button(boolean shared) {
            super(shared);
        }

        @Override
        protected void paintText(Graphics g, AbstractButton b, Rectangle textRect, String text) {
            super.paintText(g, b, textRect, Symbols.fix(text, b.getFont()));
        }
    }

    public static final class ToggleButton extends FlatToggleButtonUI {
        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                    ? FlatUIUtils.createSharedUI(ToggleButton.class, () -> new ToggleButton(true))
                    : new ToggleButton(false);
        }

        private ToggleButton(boolean shared) {
            super(shared);
        }

        @Override
        protected void paintText(Graphics g, AbstractButton b, Rectangle textRect, String text) {
            super.paintText(g, b, textRect, Symbols.fix(text, b.getFont()));
        }
    }
}
