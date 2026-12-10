package logsift.ui;

import java.awt.Color;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Colors a whole line when it matches its pattern (or, for a filter on a column, passes its
 * test). The first matching rule wins. Colors may be null to keep the default.
 */
record HighlightRule(String name, Pattern pattern, java.util.function.Predicate<String> test,
                     Color fgLight, Color bgLight, Color fgDark, Color bgDark) {

    HighlightRule(String name, Pattern pattern, Color fgLight, Color bgLight, Color fgDark, Color bgDark) {
        this(name, pattern, null, fgLight, bgLight, fgDark, bgDark);
    }

    /** Whether a line gets this rule's colors ({@code m}: a matcher of the pattern, or null). */
    boolean matches(String line, java.util.regex.Matcher m) {
        return test != null ? test.test(line) : m.reset(line).find();
    }

    Color foreground() {
        return Theme.orNone(Theme.isDark() ? fgDark : fgLight);
    }

    Color background() {
        return Theme.orNone(Theme.isDark() ? bgDark : bgLight);
    }

    /** The look's color for a default rule (fully transparent in a look: none). */
    private static Color look(String key, int classic) {
        return Theme.color(key, classic);
    }

    static List<HighlightRule> defaults() {
        return List.of(
                new HighlightRule("Error", Pattern.compile("\\b(ERROR|FATAL|SEVERE|CRITICAL)\\b"),
                        look("Logsift.rule.error.foreground", 0x9B1C1C), look("Logsift.rule.error.background", 0xFDE2E2),
                        look("Logsift.rule.error.foreground", 0xFFB4B4), look("Logsift.rule.error.background", 0x4A2327)),
                new HighlightRule("Warning", Pattern.compile("\\bWARN(ING)?\\b"),
                        look("Logsift.rule.warn.foreground", 0x7A5300), look("Logsift.rule.warn.background", 0xFFF3C4),
                        look("Logsift.rule.warn.foreground", 0xF5D98B), look("Logsift.rule.warn.background", 0x413818)),
                new HighlightRule("Stack trace",
                        Pattern.compile("^\\s+at |^Caused by:|^\\s+\\.\\.\\. \\d+ more|^[\\w.$]+(Exception|Error)(: |$)"),
                        look("Logsift.rule.stack.foreground", 0xB4372F), null,
                        look("Logsift.rule.stack.foreground", 0xE58C84), null),
                new HighlightRule("Debug", Pattern.compile("\\b(DEBUG|TRACE)\\b"),
                        look("Logsift.rule.debug.foreground", 0x8A8F98), null,
                        look("Logsift.rule.debug.foreground", 0x7C828A), null));
    }
}
