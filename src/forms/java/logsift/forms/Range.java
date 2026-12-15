package logsift.forms;

/** A rectangle of cells, rows and columns from first to last (inclusive). */
record Range(int r0, int c0, int r1, int c1) {
    Range {
        if (r1 < r0) {
            int t = r0;
            r0 = r1;
            r1 = t;
        }
        if (c1 < c0) {
            int t = c0;
            c0 = c1;
            c1 = t;
        }
    }

    static Range cell(int r, int c) {
        return new Range(r, c, r, c);
    }

    int height() {
        return r1 - r0 + 1;
    }

    int width() {
        return c1 - c0 + 1;
    }

    boolean single() {
        return r0 == r1 && c0 == c1;
    }

    boolean contains(int r, int c) {
        return r >= r0 && r <= r1 && c >= c0 && c <= c1;
    }
}
