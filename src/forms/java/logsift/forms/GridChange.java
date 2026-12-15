package logsift.forms;

import java.util.List;

/**
 * A change to a {@link LogsiftGrid}'s rows, as a {@link GridListener} is told it. One action of
 * a person can make several: a paste that adds rows is told as {@link Kind#ROWS_INSERTED} and
 * then {@link Kind#CELLS}.
 *
 * @param kind     what changed
 * @param firstRow the first row changed, inserted or deleted (0 is the first row)
 * @param lastRow  the last one (inclusive); for {@link Kind#ROWS_DELETED}, row numbers as they
 *                 were before the delete
 * @param columns  the columns whose cells changed, by name, in the grid's order: all of them
 *                 for rows inserted, deleted or replaced
 */
public record GridChange(Kind kind, int firstRow, int lastRow, List<String> columns) {
    /** What changed. */
    public enum Kind {
        /** Values of cells in existing rows. */
        CELLS,
        /** Rows added or inserted, {@code firstRow} to {@code lastRow} as they are now. */
        ROWS_INSERTED,
        /** Rows deleted, {@code firstRow} to {@code lastRow} as they were. */
        ROWS_DELETED,
        /** All rows replaced ({@link LogsiftGrid#setRows}). */
        RESET
    }

    public GridChange {
        columns = List.copyOf(columns);
    }
}
