package logsift.forms;

import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** A column as the builder described it: its name, type and rules. */
final class Column {
    enum Type { TEXT, NUMBER, CHOICE, DATE, CHECKBOX, FILE }

    /** A rule of the program's own: values it says no to show {@code message}. */
    record Rule(Predicate<Object> test, String message) {}

    final String name;
    String title;
    Type type = Type.TEXT;
    boolean typeSet;
    /** Numbers: bounds (null: none), whole numbers only, decimals shown (-1: as they are). */
    Double min;
    Double max;
    boolean whole;
    int decimals = -1;
    List<String> choices = List.of();
    /** Dates: the pattern shown and read first (null: 2026-12-15). */
    String datePattern;
    DateTimeFormatter dateFormat = DateTimeFormatter.ISO_LOCAL_DATE;
    boolean key;
    boolean required;
    boolean readOnly;
    Object defaultValue;
    /** About this many characters wide (0: by type). */
    int widthChars;
    final List<Rule> rules = new ArrayList<>();

    Column(String name) {
        this.name = name;
        this.title = name;
    }

    void datePattern(String pattern) {
        this.datePattern = pattern;
        this.dateFormat = DateTimeFormatter.ofPattern(Values.strictYears(pattern)).withResolverStyle(ResolverStyle.STRICT);
    }

    boolean numeric() {
        return type == Type.NUMBER;
    }

    /** About how many characters wide, by type unless the program said. */
    int chars() {
        if (widthChars > 0) {
            return widthChars;
        }
        int byType = switch (type) {
            case TEXT -> 16;
            case NUMBER -> 8;
            case CHOICE -> Math.max(8, choices.stream().mapToInt(String::length).max().orElse(6) + 4);
            case DATE -> 11;
            case CHECKBOX -> 6;
            case FILE -> 26;
        };
        return Math.max(byType, title.length() + 3);
    }
}
