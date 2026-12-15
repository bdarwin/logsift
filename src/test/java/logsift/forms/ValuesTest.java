package logsift.forms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Each column type reads text as people type and paste it, shows its values, and checks its rules. */
class ValuesTest {
    private static final Locale US = Locale.US;
    private static final Locale DE = Locale.GERMANY;

    private static Column col(Column.Type type) {
        Column c = new Column("c");
        c.type = type;
        return c;
    }

    private static Column whole() {
        Column c = col(Column.Type.NUMBER);
        c.whole = true;
        return c;
    }

    private static String reason(Object v) {
        return assertInstanceOf(Values.Invalid.class, v).reason();
    }

    @Test
    void text() {
        Column c = col(Column.Type.TEXT);
        assertEquals("  spaced  ", Values.parse(c, "  spaced  ", US), "text is kept as typed");
        assertNull(Values.parse(c, "", US));
        assertEquals("a\nb", Values.parse(c, "a\nb", US));
        assertEquals("42", Values.coerce(c, 42, US));
    }

    @Test
    void numbersAsPeopleWriteThem() {
        Column d = col(Column.Type.NUMBER);
        assertEquals(1234.5, Values.parse(d, "1,234.5", US));
        assertEquals(1234.5, Values.parse(d, "1.234,5", US), "the last mark is the decimal point");
        assertEquals(1234.5, Values.parse(d, "1.234,5", DE));
        assertEquals(1.5, Values.parse(d, "1,5", US), "a single comma with no thousands after it");
        assertEquals(1.5, Values.parse(d, "1,5", DE));
        assertEquals(-5.0, Values.parse(d, "−5", US), "a typographic minus");
        assertEquals(1000.0, Values.parse(d, "1E3", US));
        assertEquals(0.25, Values.parse(d, " .25 ", US));
        assertTrue(reason(Values.parse(d, "abc", US)).contains("isn't a number"));
        assertTrue(reason(Values.parse(d, "1,2,3", DE)).contains("isn't a number"));
        assertNull(Values.parse(d, "   ", US));

        Column w = whole();
        assertEquals(8080L, Values.parse(w, "8,080", US), "thousands");
        assertEquals(8080L, Values.parse(w, "8 080", US));
        assertEquals(8080L, Values.parse(w, "8 080", DE));
        assertEquals(8080L, Values.parse(w, "8'080", US));
        assertEquals(1234L, Values.parse(w, "1.234", DE), "a dot groups thousands where the comma is the decimal point");
        assertEquals(12L, Values.parse(w, "12.0", US));
        assertEquals("‘1.5’ isn't a whole number", reason(Values.parse(w, "1.5", US)));
        assertEquals(7L, Values.coerce(w, 7, US));
        assertEquals(7L, Values.coerce(w, new BigDecimal("7.00"), US));
        assertEquals(2.5, Values.coerce(d, 2.5f, US));
        assertInstanceOf(Values.Invalid.class, Values.coerce(w, 2.5, US));
    }

    @Test
    void numberRangesAndHowNumbersShow() {
        Column w = whole();
        w.min = 1.0;
        w.max = 65535.0;
        assertNull(Values.check(w, 1L));
        assertNull(Values.check(w, 65535L));
        assertEquals("Must be from 1 to 65535", Values.check(w, 0L));
        assertEquals("Must be from 1 to 65535", Values.check(w, 99999L));
        Column d = col(Column.Type.NUMBER);
        d.min = 0.5;
        assertEquals("Must be at least 0.5", Values.check(d, 0.25));
        d.min = null;
        d.max = 2.0;
        assertEquals("Must be at most 2", Values.check(d, 3.0));

        assertEquals("8080", Values.format(w, 8080L), "no thousands mark: ports and ids stay as they are");
        assertEquals("2.5", Values.format(d, 2.5));
        assertEquals("3", Values.format(d, 3.0));
        assertEquals("0.1", Values.format(d, 0.1));
        d.decimals = 2;
        assertEquals("3.00", Values.format(d, 3.0));
        assertEquals("2.35", Values.format(d, 2.345));
    }

    @Test
    void choicesMatchInAnyCase() {
        Column c = col(Column.Type.CHOICE);
        c.choices = List.of("TCP", "UDP", "gRPC");
        assertEquals("UDP", Values.parse(c, "udp", US));
        assertEquals("gRPC", Values.parse(c, " GRPC ", US));
        assertEquals("‘SCTP’ isn't one of TCP, UDP or gRPC", reason(Values.parse(c, "SCTP", US)));
        assertEquals("TCP", Values.coerce(c, Proto.TCP, US), "an enum by its name");
    }

    private enum Proto { TCP }

    @Test
    void datesAsTheyComeFromOtherPrograms() {
        Column c = col(Column.Type.DATE);
        LocalDate d = LocalDate.of(2026, 12, 15);
        for (String s : List.of("2026-12-15", "2026/12/15", "15.12.2026", "15-Dec-2026", "15 Dec 2026", "Dec 15, 2026",
                "December 15, 2026", "2026-12-15 08:30:00", "2026-12-15T08:30", "12/15/2026", "12/15/26", "15-DEC-2026")) {
            assertEquals(d, Values.parse(c, s, US), s);
        }
        assertEquals(d, Values.parse(c, "15.12.26", DE));
        assertEquals(d, Values.parse(c, "15.12.2026", DE));
        assertEquals(LocalDate.of(2026, 3, 4), Values.parse(c, "3/4/2026", US), "the computer's order: month first in the US");
        assertEquals(LocalDate.of(2026, 4, 3), Values.parse(c, "3/4/2026", Locale.UK), "day first in the UK");
        assertTrue(reason(Values.parse(c, "2026-02-31", US)).startsWith("‘2026-02-31’ isn't a date (as 2026-12-15)"));
        assertInstanceOf(Values.Invalid.class, Values.parse(c, "31.02.2026", US));
        assertInstanceOf(Values.Invalid.class, Values.parse(c, "soon", US));
        assertEquals("2026-12-15", Values.format(c, d), "ISO unless the column says");
        assertEquals(d, Values.coerce(c, LocalDateTime.of(2026, 12, 15, 9, 0), US));

        Column dotted = col(Column.Type.DATE);
        dotted.datePattern("dd.MM.yyyy");
        assertEquals("15.12.2026", Values.format(dotted, d));
        assertEquals(d, Values.parse(dotted, "15.12.2026", US));
        assertEquals(d, Values.parse(dotted, "2026-12-15", US), "ISO is read too");
        assertTrue(reason(Values.parse(dotted, "nope", US)).contains("(as 15.12.2026)"));
    }

    @Test
    void checkboxes() {
        Column c = col(Column.Type.CHECKBOX);
        for (String s : List.of("TRUE", "true", "Yes", "y", "1", "x", "X", "✓", "on")) {
            assertEquals(Boolean.TRUE, Values.parse(c, s, US), s);
        }
        for (String s : List.of("FALSE", "no", "n", "0", "off", "", " ")) {
            assertEquals(Boolean.FALSE, Values.parse(c, s, US), s);
        }
        assertEquals("‘maybe’ isn't yes or no", reason(Values.parse(c, "maybe", US)));
        assertEquals(Boolean.FALSE, Values.coerce(c, null, US), "a checkbox is never empty");
        assertEquals("TRUE", Values.copyText(c, true), "copied as spreadsheets have it");
        assertEquals("FALSE", Values.copyText(c, false));
        c.required = true;
        assertEquals("Needs to be ticked", Values.check(c, false));
        assertNull(Values.check(c, true));
    }

    @Test
    void filePaths() {
        Column c = col(Column.Type.FILE);
        assertEquals(Path.of("/etc/orders/api.yaml"), Values.parse(c, "/etc/orders/api.yaml", US));
        assertEquals(Path.of("/tmp/my file.txt"), Values.parse(c, "\"/tmp/my file.txt\"", US), "as a file manager copies a path, quotes around it");
        assertEquals(Path.of("a.txt"), Values.coerce(c, new File("a.txt"), US));
        assertInstanceOf(Values.Invalid.class, Values.parse(c, "bad\u0000path", US));
    }

    @Test
    void requiredAndRulesOfYourOwn() {
        Column c = col(Column.Type.TEXT);
        assertNull(Values.check(c, null), "empty is fine unless required");
        c.required = true;
        assertEquals("Required", Values.check(c, null));
        assertEquals("Required", Values.check(c, "   "));
        c.rules.add(new Column.Rule(v -> !((String) v).contains(" "), "No spaces"));
        assertEquals("No spaces", Values.check(c, "a b"));
        assertNull(Values.check(c, "ab"));
        c.rules.add(new Column.Rule(v -> {
            throw new IllegalStateException("boom");
        }, "Said no"));
        assertEquals("Said no", Values.check(c, "ab"), "a rule that throws says no");
        Values.Invalid bad = new Values.Invalid("x", "why");
        assertEquals("why", Values.check(c, bad), "a value that couldn't be read gives its reason first");
    }

    @Test
    void keysAreTrimmed() {
        assertEquals("orders", Values.keyOf(" orders "));
        assertNull(Values.keyOf("  "));
        assertNull(Values.keyOf(new Values.Invalid("x", "y")));
        assertEquals(5L, Values.keyOf(5L));
    }

    @Test
    void strictYears() {
        assertEquals("dd.MM.uuuu", Values.strictYears("dd.MM.yyyy"));
        assertEquals("M/d/uu", Values.strictYears("M/d/yy"));
        assertEquals("d 'year' uuuu", Values.strictYears("d 'year' y"));
    }
}
