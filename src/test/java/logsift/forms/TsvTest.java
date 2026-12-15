package logsift.forms;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Tab-separated text as spreadsheets copy it, with their quirks, and back. */
class TsvTest {
    @Test
    void rowsAndCells() {
        assertEquals(List.of(List.of("a", "b"), List.of("c", "d")), Tsv.parse("a\tb\nc\td"));
        assertEquals(List.of(List.of("one")), Tsv.parse("one"));
        assertEquals(List.of(List.of("")), Tsv.parse(""), "nothing is one empty cell");
        assertEquals(List.of(List.of("a", "", "c")), Tsv.parse("a\t\tc"));
        assertEquals(List.of(List.of("a", "")), Tsv.parse("a\t"), "a last empty cell");
        assertEquals(List.of(List.of("a", "b"), List.of("c")), Tsv.parse("a\tb\nc"), "rows of different lengths");
    }

    @Test
    void lineEndsOfEverySystem() {
        List<List<String>> two = List.of(List.of("a", "b"), List.of("c", "d"));
        assertEquals(two, Tsv.parse("a\tb\r\nc\td"), "CRLF, as spreadsheets on Windows copy");
        assertEquals(two, Tsv.parse("a\tb\rc\td"), "CR");
        assertEquals(two, Tsv.parse("a\tb\r\nc\td\r\n"), "the newline after the last row");
        assertEquals(two, Tsv.parse("a\tb\nc\td\n"));
        assertEquals(List.of(List.of("a"), List.of(""), List.of("c")), Tsv.parse("a\r\n\r\nc\r\n"), "an empty row in between stays");
        assertEquals(List.of(List.of("a"), List.of("")), Tsv.parse("a\n\n"), "only the very last newline goes");
    }

    @Test
    void quotedCells() {
        assertEquals(List.of(List.of("line 1\nline 2", "x")), Tsv.parse("\"line 1\nline 2\"\tx"), "a line break inside a cell");
        assertEquals(List.of(List.of("line 1\nline 2", "x")), Tsv.parse("\"line 1\r\nline 2\"\tx\r\n"), "CRLF inside a cell becomes LF");
        assertEquals(List.of(List.of("a\tb", "c")), Tsv.parse("\"a\tb\"\tc"), "a tab inside a cell");
        assertEquals(List.of(List.of("say \"hi\"")), Tsv.parse("\"say \"\"hi\"\"\""), "quotes doubled inside");
        assertEquals(List.of(List.of("5\" pipe", "x")), Tsv.parse("5\" pipe\tx"), "a quote not at the start is a quote");
        assertEquals(List.of(List.of("\"open", "x"), List.of("y")), Tsv.parse("\"open\tx\ny"), "a quote never closed is read as it is");
        assertEquals(List.of(List.of(""), List.of("b")), Tsv.parse("\"\"\nb"), "an empty quoted cell");
    }

    @Test
    void writesWhatSpreadsheetsPaste() {
        assertEquals("a\tb\nc\td", Tsv.write(List.of(List.of("a", "b"), List.of("c", "d"))));
        assertEquals("\"two\nlines\"\t\"tab\there\"\t\"5\"\" pipe\"", Tsv.write(List.of(List.of("two\nlines", "tab\there", "5\" pipe"))));
        assertEquals("\t", Tsv.write(List.of(List.of("", ""))));
    }

    @Test
    void roundTrip() {
        List<List<String>> rows = List.of(List.of("plain", "two\nlines", ""), List.of("tab\tin", "\"quoted\"", "end"));
        assertEquals(rows, Tsv.parse(Tsv.write(rows)));
    }
}
