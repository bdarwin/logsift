package logsift.ui;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Supplier;
import java.util.prefs.Preferences;

/**
 * Where Logsift's views keep what they remember: a folder (bookmarks, each file's filters and
 * position, log formats) and preferences (view choices, recent searches). A program that embeds
 * a {@link LogViewer} makes one for its own folder, once, and gives it to every viewer:
 *
 * <pre>{@code
 * LogsiftContext logsift = LogsiftContext.builder()
 *         .home(Path.of(System.getProperty("user.home"), ".office-tool", "logsift"))
 *         .build();   // preferences: a file in that folder, unless .preferences(node) says otherwise
 * }</pre>
 *
 * Viewers of different contexts share nothing they remember. {@link #standard()} is Logsift's
 * own ({@code ~/.logsift} and its preferences node), as the Logsift application uses it.
 */
public final class LogsiftContext {

    /** Builds a {@link LogsiftContext}. */
    public static final class Builder {
        private Path home;
        private Preferences preferences;

        private Builder() {}

        /** The folder for Logsift's files (created when something is first saved). Required. */
        public Builder home(Path folder) {
            this.home = Objects.requireNonNull(folder, "folder").toAbsolutePath().normalize();
            return this;
        }

        /**
         * The preferences node for view choices and recent searches (for example your program's
         * own {@code Preferences.userRoot().node("/com/example/office/logsift")}). Default: the
         * file {@code settings.properties} in the home folder, so nothing goes to the system's
         * preferences.
         */
        public Builder preferences(Preferences node) {
            this.preferences = Objects.requireNonNull(node, "node");
            return this;
        }

        public LogsiftContext build() {
            if (home == null) {
                throw new IllegalStateException("A context needs a home folder: builder().home(folder)");
            }
            Path h = home;
            Preferences p = preferences != null ? preferences : FilePreferences.root(h.resolve("settings.properties"));
            return new LogsiftContext(() -> h, () -> p, false);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A context for this folder, with its preferences in a file there. */
    public static LogsiftContext of(Path home) {
        return builder().home(home).build();
    }

    private static final LogsiftContext STANDARD = new LogsiftContext(
            () -> {
                String h = System.getProperty("logsift.home");
                return h != null ? Path.of(h) : Path.of(System.getProperty("user.home"), ".logsift");
            },
            () -> Preferences.userRoot().node(System.getProperty("logsift.prefs", "/logsift/ui")),
            true);

    /**
     * Logsift's own: {@code ~/.logsift} and Logsift's preferences (the system properties {@code
     * logsift.home} and {@code logsift.prefs} point them elsewhere). Viewers in another program
     * that use it share bookmarks, filters and choices with the Logsift application.
     */
    public static LogsiftContext standard() {
        return STANDARD;
    }

    private final Supplier<Path> home;
    private final Supplier<Preferences> prefs;
    private final boolean standard;
    private final SearchHistory findHistory;
    private volatile List<logsift.core.CustomFormat> formats;

    private LogsiftContext(Supplier<Path> home, Supplier<Preferences> prefs, boolean standard) {
        this.home = home;
        this.prefs = prefs;
        this.standard = standard;
        this.findHistory = standard ? SearchHistory.FIND : new SearchHistory("find", prefs);
    }

    /** The folder for Logsift's files. */
    public Path home() {
        return home.get();
    }

    /** The preferences node for view choices and recent searches. */
    public Preferences preferences() {
        return prefs.get();
    }

    boolean isStandard() {
        return standard;
    }

    Preferences prefs() {
        return prefs.get();
    }

    /** The find bar's recent searches (shared by every log of this context). */
    SearchHistory findHistory() {
        return findHistory;
    }

    // ---------------------------------------------------------------- log formats

    /** Where the person's log formats are saved (a file that can be copied to another computer). */
    Path formatsFile() {
        return home().resolve("formats.properties");
    }

    /** The person's own log formats. */
    List<logsift.core.CustomFormat> customFormats() {
        List<logsift.core.CustomFormat> f = formats;
        if (f == null) {
            f = List.copyOf(logsift.core.CustomFormat.load(formatsFile()));
            formats = f;
        }
        return f;
    }

    /** Reads the formats from disk again next time (tests that start from an empty folder). */
    void forgetFormatsForTest() {
        formats = null;
    }

    void saveCustomFormats(List<logsift.core.CustomFormat> list) throws IOException {
        formats = List.copyOf(list);
        logsift.core.CustomFormat.save(formatsFile(), list);
    }

    // ---------------------------------------------------------------- per-file state

    private Path stateFile(Path file) {
        return home().resolve("files").resolve(logsift.core.BookmarkStore.key(file) + ".properties");
    }

    /** What was remembered about a file (filters, position...), or null. */
    Properties loadFileState(Path file) {
        Path p = stateFile(file);
        if (!Files.exists(p)) {
            return null;
        }
        Properties props = new Properties();
        try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
            props.load(r);
            return props;
        } catch (IOException e) {
            return null;
        }
    }

    void saveFileState(Path file, Properties props) {
        Path p = stateFile(file);
        try {
            Files.createDirectories(p.getParent());
            try (Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
                props.store(w, "Logsift: " + file.toAbsolutePath());
            }
        } catch (IOException e) {
            // not fatal: the file just won't be remembered
        }
    }

    // ---------------------------------------------------------------- the assistant

    /** The assistant's preferences: its panels and the audit's choices (Logsift's own: the same node as ever). */
    Preferences chatPrefs() {
        return prefs().node("chat");
    }

    private logsift.chat.ChatService chat;
    private int chatUsers;

    /**
     * The assistant of this context (its chats, settings and connection), shared by its views:
     * Logsift's own for {@link #standard()}, else one in this home, made by {@code make} for the
     * first view and closed when the last one goes ({@link #releaseChat}).
     */
    synchronized logsift.chat.ChatService chat(java.util.function.Function<Path, logsift.chat.ChatService> make) {
        if (standard) {
            return logsift.chat.ChatService.get();
        }
        if (chat == null) {
            chat = make.apply(home());
        }
        chatUsers++;
        return chat;
    }

    synchronized void releaseChat(logsift.chat.ChatService s) {
        if (standard || s != chat || chatUsers == 0) {
            return;
        }
        if (--chatUsers == 0) {
            chat.close();
            chat = null;
        }
    }

    // ---------------------------------------------------------------- a table's header rows

    private static String csvLayoutKey(Path file) {
        return "csvLayout." + Integer.toHexString(file.toAbsolutePath().normalize().toString().hashCode());
    }

    /** The header and ignored rows chosen for a table, or none. */
    logsift.core.CsvLayout csvLayout(Path file) {
        try {
            return logsift.core.CsvLayout.decode(prefs().get(csvLayoutKey(file), ""));
        } catch (RuntimeException e) {
            return logsift.core.CsvLayout.NONE;
        }
    }

    /** Keeps the header and ignored rows chosen for a table (none: forgets them). */
    void setCsvLayout(Path file, logsift.core.CsvLayout layout) {
        try {
            if (layout == null || !layout.isSet()) {
                prefs().remove(csvLayoutKey(file));
            } else {
                prefs().put(csvLayoutKey(file), layout.encode());
            }
        } catch (RuntimeException e) {
            // kept next time if it can be
        }
    }

    /*
     * Logsift's readers ask for a table's layout by its path alone (CsvLayout.of). A file open in a
     * viewer answers from that viewer's context; any other from Logsift's own, once the Logsift
     * application uses it (a program that only embeds viewers never reads Logsift's settings).
     */
    private static final Map<Path, List<LogsiftContext>> OPEN = new HashMap<>();
    private static volatile boolean standardInUse;

    static {
        logsift.core.CsvLayout.setStore(LogsiftContext::csvLayoutOf);
    }

    /** The Logsift application runs here: files not open in a viewer use its settings. */
    static void useStandard() {
        standardInUse = true;
    }

    private static logsift.core.CsvLayout csvLayoutOf(Path file) {
        LogsiftContext c;
        synchronized (OPEN) {
            List<LogsiftContext> l = OPEN.get(file.toAbsolutePath().normalize());
            c = l == null || l.isEmpty() ? null : l.get(l.size() - 1);
        }
        if (c == null) {
            c = standardInUse ? STANDARD : null;
        }
        return c == null ? logsift.core.CsvLayout.NONE : c.csvLayout(file);
    }

    /** A viewer of this context shows {@code file} (until {@link #closed}). */
    void opened(Path file) {
        synchronized (OPEN) {
            OPEN.computeIfAbsent(file.toAbsolutePath().normalize(), k -> new ArrayList<>()).add(this);
        }
    }

    void closed(Path file) {
        synchronized (OPEN) {
            Path k = file.toAbsolutePath().normalize();
            List<LogsiftContext> l = OPEN.get(k);
            if (l != null) {
                l.remove(this);
                if (l.isEmpty()) {
                    OPEN.remove(k);
                }
            }
        }
    }

    @Override
    public String toString() {
        return standard ? "LogsiftContext[standard]" : "LogsiftContext[" + home() + "]";
    }
}
