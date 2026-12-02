package logsift.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import logsift.core.SearchQuery;
import org.junit.jupiter.api.Test;

/** The recent searches of the find bar and Search in Folder (kept in the test preferences). */
class SearchHistoryTest {

    private static SearchQuery q(String text) {
        return SearchQuery.literal(text);
    }

    private static SearchHistory fresh(String name) {
        SearchHistory h = new SearchHistory("test-" + name);
        h.clear();
        return h;
    }

    @Test
    void mostRecentFirstWithoutDuplicates() {
        SearchHistory h = fresh("order");
        assertNull(h.last());
        h.add(q("timeout"));
        h.add(q("declined"));
        h.add(q("timeout")); // again: moves to the top, once
        h.add(null);         // nothing typed: nothing kept
        assertEquals(List.of(q("timeout"), q("declined")), h.entries());
        assertEquals(q("timeout"), h.last());
        // the options are part of a search: the same text as a regex is another one
        SearchQuery rx = new SearchQuery("time.*out", true, true, true);
        h.add(rx);
        assertEquals(rx, h.last());
        assertEquals(3, h.entries().size());
    }

    @Test
    void keepsTheLastFifteen() {
        SearchHistory h = fresh("max");
        for (int i = 1; i <= 20; i++) {
            h.add(q("s" + i));
        }
        List<SearchQuery> l = h.entries();
        assertEquals(SearchHistory.MAX, l.size());
        assertEquals(q("s20"), l.get(0));
        assertEquals(q("s6"), l.get(SearchHistory.MAX - 1));
    }

    @Test
    void survivesARestart() {
        SearchHistory h = fresh("restart");
        h.add(new SearchQuery("ERROR", true, false, true));
        h.add(q("café ☕"));
        // a new one with the same name reads the same preferences, as after a restart
        SearchHistory again = new SearchHistory("test-restart");
        assertEquals(List.of(q("café ☕"), new SearchQuery("ERROR", true, false, true)), again.entries());
        again.clear();
        assertTrue(h.entries().isEmpty());
    }

    @Test
    void encodesTextAndOptions() {
        List<SearchQuery> l = List.of(new SearchQuery("a|b", false, true, false),
                new SearchQuery("010x", true, false, true), q(" spaces "));
        assertEquals(l, SearchHistory.decode(SearchHistory.encode(l)));
        assertEquals(List.of(q("ok")), SearchHistory.decode("junk\n\n000ok\n11x\n000ok"));
        assertEquals("a|b   .*", SearchHistory.label(l.get(0)));
        assertEquals("010x   Aa  W", SearchHistory.label(l.get(1)));
    }

    @Test
    void veryLongSearchesKeepWhatFits() {
        SearchHistory h = fresh("long");
        h.add(q("short"));
        h.add(q("x".repeat(5000)));
        h.add(q("y".repeat(5000))); // both long ones do not fit together
        assertEquals(q("y".repeat(5000)), h.last());
        assertTrue(h.entries().size() < 3);
        h.add(q("line\nbreak"));
        assertEquals(q("y".repeat(5000)), h.last(), "a search over lines is not kept");
    }

    @Test
    void upAndDownStepThroughTheList() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SearchHistory h = fresh("browse");
            h.add(q("one"));
            h.add(q("two"));
            h.add(new SearchQuery("three", true, false, false));
            JTextField f = new JTextField();
            List<SearchQuery> applied = new ArrayList<>();
            boolean[] matchCase = {false};
            SearchHistory.Browser b = h.install(f,
                    () -> f.getText().isEmpty() ? null : new SearchQuery(f.getText(), matchCase[0], false, false), x -> {
                        applied.add(x);
                        matchCase[0] = x.matchCase();
                        f.setText(x.text());
                    });
            assertTrue(f.getClientProperty("JTextField.leadingComponent") == b.button, "the list's button");
            f.setText("draft");
            assertTrue(b.step(1));
            assertEquals("three", f.getText());
            assertTrue(applied.get(0).matchCase(), "the options come back too");
            assertTrue(b.step(1));
            assertEquals("two", f.getText());
            assertTrue(b.step(1));
            assertEquals("one", f.getText());
            assertFalse(b.step(1), "no older ones");
            assertTrue(b.step(-1));
            assertTrue(b.step(-1));
            assertEquals("three", f.getText());
            assertTrue(b.step(-1));
            assertEquals("draft", f.getText(), "back to what was typed");
            assertFalse(b.step(-1));

            // the list under the button: every search, then Clear
            JPopupMenu m = b.menu();
            List<String> items = new ArrayList<>();
            for (var c : m.getComponents()) {
                if (c instanceof JMenuItem mi) {
                    items.add(mi.getText());
                }
            }
            assertEquals(List.of("three   Aa", "two", "one", "Clear Recent Searches"), items);
            ((JMenuItem) m.getComponent(1)).doClick();
            assertEquals("two", f.getText());
            ((JMenuItem) m.getComponent(m.getComponentCount() - 1)).doClick();
            assertTrue(h.entries().isEmpty());
            assertFalse(b.menu().getComponent(0).isEnabled(), "No recent searches");
        });
    }
}
