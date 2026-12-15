package logsift.forms;

import java.util.ArrayList;
import java.util.List;

/**
 * Cells as tab-separated text, as spreadsheets copy and paste them: tabs between cells, a line
 * per row (CRLF, LF or CR), a cell with a tab, a line break or a quote inside put in quotes with
 * its quotes doubled, and the newline after the last row left out.
 */
final class Tsv {
    private Tsv() {}

    /** The rows and cells of {@code text}; rows may have different lengths. */
    static List<List<String>> parse(String text) {
        List<List<String>> rows = parse(text, true);
        return rows != null ? rows : parse(text, false);
    }

    /** Null when a quote opened a cell and never closed it (then quotes are read as they are). */
    private static List<List<String>> parse(String text, boolean quotes) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean atStart = true;   // at the start of a cell
        boolean inQuotes = false;
        boolean wasQuoted = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char ch = text.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else if (ch == '\r') {
                    cell.append('\n');                         // a line break inside a cell: LF
                    if (i + 1 < n && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                } else {
                    cell.append(ch);
                }
                continue;
            }
            if (atStart && quotes && ch == '"') {
                inQuotes = true;
                wasQuoted = true;
                atStart = false;
                continue;
            }
            atStart = false;
            if (ch == '\t') {
                row.add(cell.toString());
                cell.setLength(0);
                atStart = true;
                wasQuoted = false;
            } else if (ch == '\r' || ch == '\n') {
                if (ch == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(cell.toString());
                rows.add(row);
                row = new ArrayList<>();
                cell.setLength(0);
                atStart = true;
                wasQuoted = false;
            } else {
                cell.append(ch);
            }
        }
        if (inQuotes) {
            return null;
        }
        // the last row, unless the text ended with a newline
        if (!atStart || !row.isEmpty() || wasQuoted || rows.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }

    /** {@code rows} as text a spreadsheet pastes. */
    static String write(List<List<String>> rows) {
        StringBuilder b = new StringBuilder();
        for (int r = 0; r < rows.size(); r++) {
            if (r > 0) {
                b.append('\n');
            }
            List<String> row = rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                if (c > 0) {
                    b.append('\t');
                }
                String s = row.get(c) == null ? "" : row.get(c);
                if (s.indexOf('\t') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0 || s.indexOf('"') >= 0) {
                    b.append('"').append(s.replace("\"", "\"\"")).append('"');
                } else {
                    b.append(s);
                }
            }
        }
        return b.toString();
    }
}
