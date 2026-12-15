package logsift.forms;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Reading text as a column's type, showing values as text, and checking them against the column's rules. */
final class Values {
    private Values() {}

    /** Text that couldn't be read as the column's type: kept as typed, with the reason. */
    record Invalid(String text, String reason) {
        @Override
        public String toString() {
            return text;
        }
    }

    private static final Set<String> YES = Set.of("true", "yes", "y", "1", "x", "✓", "✔", "on", "checked", "t", "wahr", "ja", "oui", "vrai", "sí", "si");
    private static final Set<String> NO = Set.of("false", "no", "n", "0", "off", "unchecked", "f", "-", "falsch", "nein", "non", "faux");
    private static final Pattern GROUPED_COMMA = Pattern.compile("[+-]?\\d{1,3}(,\\d{3})+");
    private static final Pattern GROUPED_DOT = Pattern.compile("[+-]?\\d{1,3}(\\.\\d{3})+");

    /** {@code text} read as the column's type: a value, null (empty) or {@link Invalid}. */
    static Object parse(Column c, String text, Locale locale) {
        if (text == null) {
            return empty(c);
        }
        if (c.type == Column.Type.TEXT) {
            return text.isEmpty() ? null : text;
        }
        String t = text.strip();
        if (t.isEmpty()) {
            return empty(c);
        }
        return switch (c.type) {
            case NUMBER -> number(c, t, locale);
            case CHOICE -> choice(c, t);
            case DATE -> date(c, t, locale);
            case CHECKBOX -> {
                String l = t.toLowerCase(Locale.ROOT);
                if (YES.contains(l)) {
                    yield Boolean.TRUE;
                }
                if (NO.contains(l)) {
                    yield Boolean.FALSE;
                }
                yield new Invalid(text, quote(t) + " isn't yes or no");
            }
            case FILE -> file(t);
            default -> text;
        };
    }

    /** An empty cell's value: unticked for a checkbox, else null. */
    static Object empty(Column c) {
        return c.type == Column.Type.CHECKBOX ? Boolean.FALSE : null;
    }

    /** A value from the program (typed, or text to read) as the column keeps it. */
    static Object coerce(Column c, Object v, Locale locale) {
        if (v == null) {
            return empty(c);
        }
        if (v instanceof Invalid) {
            return v;
        }
        if (v instanceof CharSequence s) {
            return parse(c, s.toString(), locale);
        }
        switch (c.type) {
            case TEXT:
                return v.toString();
            case NUMBER:
                if (v instanceof Number n) {
                    BigDecimal d = n instanceof BigDecimal b ? b : new BigDecimal(n.toString());
                    return numberOf(c, d, n.toString());
                }
                break;
            case CHOICE:
                if (v instanceof Enum<?> e) {
                    return choice(c, e.name());
                }
                break;
            case DATE:
                if (v instanceof LocalDate d) {
                    return d;
                }
                if (v instanceof LocalDateTime d) {
                    return d.toLocalDate();
                }
                if (v instanceof Date d) {
                    return LocalDate.ofInstant(d.toInstant(), ZoneId.systemDefault());
                }
                if (v instanceof Instant i) {
                    return LocalDate.ofInstant(i, ZoneId.systemDefault());
                }
                break;
            case CHECKBOX:
                if (v instanceof Boolean) {
                    return v;
                }
                break;
            case FILE:
                if (v instanceof Path) {
                    return v;
                }
                if (v instanceof File f) {
                    return f.toPath();
                }
                break;
        }
        return parse(c, v.toString(), locale);
    }

    private static Object number(Column c, String t, Locale locale) {
        String s = t.replace('−', '-').replace(" ", "").replace(" ", "").replace(" ", "").replace("'", "");
        char decimal = DecimalFormatSymbols.getInstance(locale).getDecimalSeparator();
        int comma = s.lastIndexOf(',');
        int dot = s.lastIndexOf('.');
        if (comma >= 0 && dot >= 0) {
            // 1,234.5 or 1.234,5: the last one is the decimal point
            s = comma > dot ? s.replace(".", "").replace(',', '.') : s.replace(",", "");
        } else if (comma >= 0) {
            if (decimal != ',' && GROUPED_COMMA.matcher(s).matches()) {
                s = s.replace(",", "");                      // 8,080
            } else if (s.indexOf(',') == comma) {
                s = s.replace(',', '.');                     // 1,5
            } else {
                return new Invalid(t, quote(t) + " isn't a number");
            }
        } else if (dot >= 0 && decimal == ',' && GROUPED_DOT.matcher(s).matches()) {
            s = s.replace(".", "");                          // 1.234 where the decimal point is a comma
        }
        BigDecimal d;
        try {
            d = new BigDecimal(s);
        } catch (NumberFormatException e) {
            return new Invalid(t, quote(t) + " isn't a number");
        }
        return numberOf(c, d, t);
    }

    private static Object numberOf(Column c, BigDecimal d, String text) {
        if (c.whole) {
            try {
                return d.stripTrailingZeros().longValueExact();
            } catch (ArithmeticException e) {
                return new Invalid(text, quote(text) + " isn't a whole number");
            }
        }
        double v = d.doubleValue();
        if (Double.isInfinite(v)) {
            return new Invalid(text, quote(text) + " is too big");
        }
        return v;
    }

    private static Object choice(Column c, String t) {
        for (String s : c.choices) {
            if (s.equals(t)) {
                return s;
            }
        }
        for (String s : c.choices) {
            if (s.equalsIgnoreCase(t)) {
                return s;
            }
        }
        return new Invalid(t, quote(t) + " isn't one of " + list(c.choices));
    }

    private static String list(List<String> choices) {
        if (choices.size() > 8) {
            return "the " + choices.size() + " choices";
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < choices.size(); i++) {
            if (i > 0) {
                b.append(i == choices.size() - 1 ? " or " : ", ");
            }
            b.append(choices.get(i));
        }
        return b.toString();
    }

    private static Object file(String t) {
        String s = t;
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);              // a path copied with quotes around it
        }
        try {
            return Path.of(s);
        } catch (InvalidPathException e) {
            return new Invalid(t, quote(t) + " isn't a file path");
        }
    }

    // ---- dates

    private static Object date(Column c, String t, Locale locale) {
        for (DateTimeFormatter f : dateFormats(c, locale)) {
            LocalDate d = tryDate(f, t);
            if (d == null && t.length() > 10 && (t.indexOf('T') == 10 || t.indexOf(' ') == 10)) {
                d = tryDate(f, t.substring(0, 10));             // 2026-12-15 08:30:00
            }
            if (d != null) {
                return d;
            }
        }
        return new Invalid(t, quote(t) + " isn't a date (as " + format(c, LocalDate.of(2026, 12, 15)) + ")");
    }

    private static LocalDate tryDate(DateTimeFormatter f, String t) {
        try {
            return LocalDate.parse(t, f);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** The column's own format, then ISO, then the ways dates come from other programs and this locale. */
    static List<DateTimeFormatter> dateFormats(Column c, Locale locale) {
        List<DateTimeFormatter> out = new ArrayList<>();
        out.add(c.dateFormat);
        if (c.datePattern != null) {
            add(out, loose(strictYears(c.datePattern)), locale);
        }
        out.add(DateTimeFormatter.ISO_LOCAL_DATE);
        String shortPattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null, IsoChronology.INSTANCE, locale);
        String mediumPattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.MEDIUM, null, IsoChronology.INSTANCE, locale);
        add(out, loose(shortPattern.replaceAll("y+", "uuuu")), locale);
        add(out, loose(mediumPattern.replaceAll("y+", "uuuu")), locale);
        add(out, "uuuu/M/d", locale);
        add(out, "d.M.uuuu", locale);
        add(out, "d MMM uuuu", Locale.ENGLISH);
        add(out, "d-MMM-uuuu", Locale.ENGLISH);
        add(out, "MMM d, uuuu", Locale.ENGLISH);
        add(out, "d MMMM uuuu", Locale.ENGLISH);
        add(out, "MMMM d, uuuu", Locale.ENGLISH);
        add(out, loose(shortPattern.replaceAll("y+", "uu")), locale); // two-digit years last
        return out;
    }

    private static void add(List<DateTimeFormatter> out, String pattern, Locale locale) {
        out.add(new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(locale)
                .withResolverStyle(ResolverStyle.STRICT));
    }

    /** Days and months of one digit or two: dd.MM.uuuu reads 5.1.2026 too. */
    static String loose(String pattern) {
        return pattern.replaceAll("(?<!d)dd(?!d)", "d").replaceAll("(?<!M)MM(?!M)", "M");
    }

    /** A pattern with its years as 'uuuu', so strict reading needs no era (dd.MM.yyyy reads 31.02.2026 as no date). */
    static String strictYears(String pattern) {
        StringBuilder b = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            if (ch == '\'') {
                quoted = !quoted;
                b.append(ch);
            } else if (!quoted && ch == 'y') {
                int j = i;
                while (j < pattern.length() && pattern.charAt(j) == 'y') {
                    j++;
                }
                b.append(j - i == 2 ? "uu" : "uuuu");
                i = j - 1;
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }

    // ---- as text

    /** The value as the cell shows it (and copies it, but for checkboxes). */
    static String format(Column c, Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof Invalid i) {
            return i.text();
        }
        return switch (c.type) {
            case NUMBER -> number(c, v);
            case DATE -> v instanceof LocalDate d ? c.dateFormat.format(d) : v.toString();
            case CHECKBOX -> Boolean.TRUE.equals(v) ? "Yes" : "No";
            default -> v.toString();
        };
    }

    /** The value as copied: TRUE and FALSE for checkboxes, as spreadsheets have them. */
    static String copyText(Column c, Object v) {
        if (c.type == Column.Type.CHECKBOX && v instanceof Boolean b) {
            return b ? "TRUE" : "FALSE";
        }
        return format(c, v);
    }

    private static String number(Column c, Object v) {
        if (v instanceof Long || v instanceof Integer) {
            return v.toString();
        }
        if (v instanceof Number n) {
            BigDecimal d = new BigDecimal(n.toString());
            if (c.decimals >= 0) {
                return d.setScale(c.decimals, java.math.RoundingMode.HALF_UP).toPlainString();
            }
            String s = d.stripTrailingZeros().toPlainString();
            return s.equals("-0") ? "0" : s;
        }
        return v.toString();
    }

    /** A bound as the message shows it: 65535, 0.5. */
    static String bound(Column c, double b) {
        if (b == Math.rint(b) && Math.abs(b) < 1e15) {
            return Long.toString((long) b);
        }
        return new BigDecimal(Double.toString(b)).stripTrailingZeros().toPlainString();
    }

    // ---- rules

    /** Why the value breaks the column's rules (the key's aside), or null when it doesn't. */
    static String check(Column c, Object v) {
        if (v instanceof Invalid i) {
            return i.reason();
        }
        boolean blank = v == null || (v instanceof String s && s.isBlank())
                || (c.type == Column.Type.CHECKBOX && Boolean.FALSE.equals(v));
        if (blank) {
            if (c.required || c.key) {
                return c.type == Column.Type.CHECKBOX ? "Needs to be ticked" : "Required";
            }
            return null;
        }
        if (c.type == Column.Type.NUMBER && v instanceof Number n) {
            double d = n.doubleValue();
            if ((c.min != null && d < c.min) || (c.max != null && d > c.max)) {
                if (c.min != null && c.max != null) {
                    return "Must be from " + bound(c, c.min) + " to " + bound(c, c.max);
                }
                return c.min != null ? "Must be at least " + bound(c, c.min) : "Must be at most " + bound(c, c.max);
            }
        }
        for (Column.Rule r : c.rules) {
            boolean ok;
            try {
                ok = r.test().test(v);
            } catch (RuntimeException e) {
                ok = false;
            }
            if (!ok) {
                return r.message();
            }
        }
        return null;
    }

    /** The key a row is known by: the value, trimmed when it's text. */
    static Object keyOf(Object v) {
        if (v == null || v instanceof Invalid) {
            return null;
        }
        if (v instanceof String s) {
            String t = s.strip();
            return t.isEmpty() ? null : t;
        }
        return v;
    }

    static String quote(String s) {
        String t = s.length() > 40 ? s.substring(0, 39) + "…" : s;
        return "‘" + t.replace('\n', ' ').replace('\t', ' ') + "’";
    }
}
