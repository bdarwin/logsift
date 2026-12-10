package logsift.theme;

import java.awt.Font;

/** Symbols Inter lacks (it has no ▾ or ✕), and the ones drawn instead. */
final class Symbols {
    private Symbols() {}

    private static final String[][] SWAPS = {{"▾", "⌄"}, {"▴", "⌃"}, {"▸", "›"}, {"◂", "‹"}, {"✕", "×"},
        {"∗", "*"}, {"⇄", "↔"}, {"⋯", "…"}, {"⚡", "·"}, {"◷", "○"}, {"☑", "■"}, {"☐", "□"}, {"│", "|"}};
    /** Left out, with the space after them. */
    private static final String[] DROPPED = {"▥ ", "▤ ", "⏱ ", "📈 "};

    /** {@code text} with what {@code font} can't show swapped or left out; unchanged when it can. */
    static String fix(String text, Font font) {
        if (text == null || font == null || text.isEmpty() || font.canDisplayUpTo(text) < 0) {
            return text;
        }
        for (String d : DROPPED) {
            if (!font.canDisplay(d.codePointAt(0))) {
                text = text.replace(d, "");
            }
        }
        for (String[] s : SWAPS) {
            if (!font.canDisplay(s[0].codePointAt(0)) && font.canDisplay(s[1].codePointAt(0))) {
                text = text.replace(s[0], s[1]);
            }
        }
        return text;
    }
}
