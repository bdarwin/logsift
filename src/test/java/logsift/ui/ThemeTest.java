package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Classic looks as Logsift did before its own look (the same colors, to the bit); Logsift's look
 * gives the theme's colors; and switching between them changes colors already handed out.
 */
class ThemeTest {

    @AfterEach
    void classicLight() {
        Theme.apply(Theme.Style.CLASSIC, false);
    }

    /** A color and what it was in light and dark before Logsift's look. */
    private record Was(String what, Supplier<Color> now, int light, int dark) {}

    private static final List<Was> CLASSIC = List.of(
            new Was("log background", Theme::background, 0xFFFFFF, 0x1E1F22),
            new Was("log text", Theme::foreground, 0x1F1F1F, 0xD4D4D4),
            new Was("gutter", Theme::gutterBackground, 0xF3F3F3, 0x26282B),
            new Was("line numbers", Theme::gutterForeground, 0x9A9A9A, 0x6E7277),
            new Was("selection", Theme::selection, 0xC9DDFB, 0x2F4B73),
            new Was("selected characters", Theme::textSelection, 0xC9DDFB, 0x2F4B73),
            new Was("selection, unfocused", Theme::selectionInactive, 0xD5DEEA, 0x3A3F47),
            new Was("dimmed", Theme::dimmedForeground, 0xB4B8BE, 0x55595F),
            new Was("error", Theme::errorMark, 0xE5484D, 0xE5484D),
            new Was("warning", Theme::warningMark, 0xF5A524, 0xF5A524),
            new Was("find mark", Theme::findMark, 0xC99700, 0xFFD54F),
            new Was("stripe", Theme::stripe, 0xF5F7FA, 0x232529),
            new Was("current line", Theme::currentLine, 0xEEF4FD, 0x262B33),
            new Was("group header", Theme::groupHeaderForeground, 0x1D4ED8, 0x93C5FD),
            new Was("group header background", Theme::groupHeaderBackground, 0xEEF2F7, 0x2A2E35),
            new Was("match", Theme::match, 0xFFD54F, 0x8A6A00),
            new Was("match (light's)", Theme::matchLight, 0xFFD54F, 0xFFD54F),
            new Was("match (dark's)", Theme::matchDark, 0x8A6A00, 0x8A6A00),
            new Was("marker", Theme::marker, 0x3B82F6, 0x60A5FA),
            new Was("assistant", ChatColors::accent, 0x7C3AED, 0xA78BFA),
            new Was("assistant wash", ChatColors::accentWash, 0xF1ECFE, 0x2F2A44),
            new Was("assistant ok", ChatColors::ok, 0x16A34A, 0x4ADE80),
            new Was("assistant code", ChatColors::code, 0xB4235A, 0xF38BA8),
            new Was("search tool", () -> ChatColors.tool("search").color(), 0x2F6FDB, 0x6CA4F8),
            new Was("crash tool", () -> ChatColors.tool("analyze_crash").color(), 0xDC2626, 0xF87171),
            new Was("text diff added", () -> DiffPane.background(DiffPane.Kind.ADDED, false), 0xE3F6E8, 0x22362A),
            new Was("text diff changed words", () -> DiffPane.background(DiffPane.Kind.CHANGED, true), 0xBCD2FB, 0x2F4670),
            new Was("text diff conflict edge", () -> DiffPane.edge(DiffPane.Kind.CONFLICT), 0xE58A8A, 0x9A4444),
            new Was("table diff added", CsvCompareTab::addedColor, 0x15803D, 0x4ADE80),
            new Was("table diff duplicate", CsvCompareTab::duplicateColor, 0x7C3AED, 0xC4B5FD),
            new Was("thread runnable", () -> ThreadStackView.stateColor(logsift.jvm.JThread.State.RUNNABLE), 0x16A34A, 0x4ADE80),
            new Was("thread timed waiting", () -> ThreadStackView.stateColor(logsift.jvm.JThread.State.TIMED_WAITING), 0x0284C7, 0x7DD3FC),
            new Was("chart series 1", () -> PivotChart.color(1), 0xF28E2B, 0xF28E2B),
            new Was("error rule text", () -> HighlightRule.defaults().get(0).foreground(), 0x9B1C1C, 0xFFB4B4),
            new Was("error rule background", () -> HighlightRule.defaults().get(0).background(), 0xFDE2E2, 0x4A2327),
            new Was("warning rule background", () -> HighlightRule.defaults().get(1).background(), 0xFFF3C4, 0x413818));

    @Test
    void classicIsTheLookBefore() {
        for (boolean dark : new boolean[] {false, true}) {
            Theme.apply(Theme.Style.CLASSIC, dark);
            for (Was w : CLASSIC) {
                assertEquals(0xFF000000 | (dark ? w.dark : w.light), w.now.get().getRGB(),
                        w.what + (dark ? ", dark" : ", light"));
            }
            assertNull(UIManager.get("Logsift.log.background"), "Classic sets no Logsift keys");
            assertEquals(13f, Theme.defaultFontSize());
            assertSame(Theme.Style.CLASSIC, Theme.style());
        }
    }

    @Test
    void logsiftsLookGivesTheThemesColors() {
        Theme.apply(Theme.Style.LOGSIFT, true);
        assertEquals(0xFF0E0E11, Theme.background().getRGB());
        assertEquals(0xFFEDEDF0, Theme.foreground().getRGB());
        assertEquals(0xFFFF6369, Theme.errorMark().getRGB());
        assertEquals(0xFF9B8AFF, ChatColors.accent().getRGB(), "violet is the assistant's");
        assertEquals(0xFFB7AAFF, ChatColors.tool("search").color().getRGB(), "tool names in the assistant's violet");
        assertNull(HighlightRule.defaults().get(0).foreground(), "error lines keep the text color");
        assertNull(HighlightRule.defaults().get(0).background(), "and get no tint");
        assertTrue(Theme.flag("Logsift.log.ticks"), "a tick in the gutter instead");
        assertEquals(12f, Theme.defaultFontSize());
        assertEquals("JetBrains Mono", Theme.monoFont(12).getFamily());
        for (String kind : List.of("java", "jdk", "inlined", "native", "kernel", "thread")) {
            assertNotNull(UIManager.getColor("Logsift.flame." + kind), kind);
        }
        for (int i = 0; i < PivotChart.PALETTE.length; i++) {
            assertNotNull(UIManager.getColor("Logsift.chart.series." + i), "series " + i);
        }
        Theme.apply(Theme.Style.LOGSIFT, false);
        assertEquals(0xFFFFFFFF, Theme.background().getRGB());
        assertEquals(0xFF6E56F8, ChatColors.accent().getRGB());
    }

    @Test
    void colorsHandedOutFollowASwitchOfLook() {
        Theme.apply(Theme.Style.CLASSIC, false);
        Color bg = Theme.background();
        Color accent = ChatColors.accent();
        Color rule = HighlightRule.defaults().get(0).bgLight();
        assertEquals(0xFFFFFFFF, bg.getRGB());
        Theme.apply(Theme.Style.LOGSIFT, true);
        assertEquals(0xFF0E0E11, bg.getRGB(), "the same color object, now Logsift's dark sheet");
        assertEquals(0xFF9B8AFF, accent.getRGB());
        assertEquals(0, rule.getAlpha(), "none");
        Theme.apply(Theme.Style.CLASSIC, true);
        assertEquals(0xFF1E1F22, bg.getRGB(), "and back");
        assertEquals(0xFFA78BFA, accent.getRGB());
    }

    @Test
    void styleSavedByName() {
        assertSame(Theme.Style.CLASSIC, Theme.Style.of("classic"));
        assertSame(Theme.Style.LOGSIFT, Theme.Style.of("logsift"));
        assertSame(Theme.Style.LOGSIFT, Theme.Style.of(null), "Logsift's look unless Classic was chosen");
        assertSame(Theme.Style.LOGSIFT, Theme.Style.of("something else"));
    }

    @Test
    void hexForStylesAndHtml() {
        assertEquals("#1e1f22", Theme.hex(new Color(0x1E1F22)));
        assertEquals("#ffffff0f", Theme.hex(new Color(0x0FFFFFFF, true)));
    }

    @Test
    void symbolsTheLooksFontLacks() {
        Theme.apply(Theme.Style.LOGSIFT, false);
        java.awt.Font label = javax.swing.UIManager.getFont("Label.font");
        // macOS draws only Inter's own symbols, so ▾ is swapped; Windows and Linux borrow it from another font.
        assertEquals(label.canDisplay('▾') ? "Ignore ▾" : "Ignore ⌄", Theme.glyphs("Ignore ▾"), "Label.font: " + label);
        assertTrue(label.canDisplayUpTo(Theme.glyphs("Ignore ▾ ✕")) < 0, "what's drawn can be drawn in " + label);
        Theme.apply(Theme.Style.CLASSIC, false);
        assertEquals("Ignore ▾", Theme.glyphs("Ignore ▾"), "Classic: unchanged");
        assertEquals("a ∗ b", Theme.glyphs("a ∗ b", new java.awt.Font("JetBrains Mono", java.awt.Font.PLAIN, 12)));
    }

    @Test
    void monospacedFontsAreMeasuredOncePerRun() {
        List<String> first = Theme.monospacedFamilies();
        long t0 = System.nanoTime();
        List<String> again = Theme.monospacedFamilies();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertSame(first, again, "Settings reuses the list instead of measuring every font again");
        assertTrue(ms < 50, "the second time takes no measuring: " + ms + " ms");
        assertTrue(first.stream().noneMatch(f -> f.equals("Dialog")), "proportional fonts left out: " + first);
    }
}
