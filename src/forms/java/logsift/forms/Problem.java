package logsift.forms;

/**
 * A cell whose value breaks its column's rules, as {@link LogsiftGrid#problems()} lists it and
 * as the cell's tooltip says it.
 *
 * @param row     the row (0 is the first)
 * @param column  the column's name
 * @param key     the row's value in the key column, to name the row in a message (null with no
 *                key column, or none in this row)
 * @param message what's wrong, for a person: "Required", "Must be from 1 to 65535",
 *                "‘SCTP’ isn't one of TCP or UDP"
 */
public record Problem(int row, String column, Object key, String message) {
    /** "Row 3, port: Must be from 1 to 65535", naming the row by its key when it has one. */
    @Override
    public String toString() {
        return (key != null ? key : "Row " + (row + 1)) + ", " + column + ": " + message;
    }
}
