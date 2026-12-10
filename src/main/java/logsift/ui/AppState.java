package logsift.ui;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.prefs.Preferences;

/**
 * Where Logsift keeps its settings and memory: preferences (window size, font, toggles,
 * recent files, last session) and per-file state under {@code ~/.logsift} (filters,
 * position, bookmarks). Tests point both elsewhere with the system properties
 * {@code logsift.prefs} and {@code logsift.home}, so they never touch the user's own.
 *
 * <p>What a log viewer remembers goes through its {@link LogsiftContext}; this is the Logsift
 * application's view of {@link LogsiftContext#standard()}, plus what only the application keeps
 * (recent files, the last session, log location projects).
 */
final class AppState {
    private AppState() {}

    private static final int MAX_RECENT = 15;

    /** Logsift's own context: AppState is the application's view of it. */
    private static LogsiftContext standard() {
        return LogsiftContext.standard();
    }

    static Preferences prefs() {
        return standard().prefs();
    }

    static {
        // a table's header and ignored rows, as chosen in its tab: everything that reads it uses them
        LogsiftContext.useStandard();
    }

    /** The header and ignored rows chosen for a table, or none. */
    static logsift.core.CsvLayout csvLayout(Path file) {
        return standard().csvLayout(file);
    }

    /** Keeps the header and ignored rows chosen for a table (none: forgets them). */
    static void setCsvLayout(Path file, logsift.core.CsvLayout layout) {
        standard().setCsvLayout(file, layout);
    }

    /** The folder for Logsift's files ({@code ~/.logsift}). */
    static Path home() {
        return standard().home();
    }

    /** A short stable name for a file path (for per-file storage). */
    static String key(Path file) {
        return logsift.core.BookmarkStore.key(file);
    }

    // ---------------------------------------------------------------- log formats

    /** Where the user's log formats are saved (a file that can be copied to another computer). */
    /** Projects' log location files the person has used (.logsift/logs.json), newest first. */
    static List<Path> logLocationProjects() {
        List<Path> out = new java.util.ArrayList<>();
        for (String l : prefs().get("logLocations.projects", "").split("\n")) {
            if (!l.isBlank()) {
                try {
                    Path p = Path.of(l.strip());
                    if (java.nio.file.Files.isRegularFile(p) && !out.contains(p)) {
                        out.add(p);
                    }
                } catch (RuntimeException e) {
                    // not a path here any more
                }
            }
        }
        return out;
    }

    static void addLogLocationProject(Path file) {
        List<Path> all = new java.util.ArrayList<>(List.of(file.toAbsolutePath().normalize()));
        for (Path p : logLocationProjects()) {
            if (!all.contains(p) && all.size() < 20) {
                all.add(p);
            }
        }
        StringBuilder b = new StringBuilder();
        all.forEach(p -> b.append(p).append('\n'));
        try {
            prefs().put("logLocations.projects", b.toString());
        } catch (RuntimeException e) {
            // remembered next time if it can be
        }
    }

    static Path formatsFile() {
        return standard().formatsFile();
    }

    /** The user's own log formats. */
    static List<logsift.core.CustomFormat> customFormats() {
        return standard().customFormats();
    }

    static void saveCustomFormats(List<logsift.core.CustomFormat> list) throws IOException {
        standard().saveCustomFormats(list);
    }

    // ---------------------------------------------------------------- recent files

    static List<Path> recentFiles() {
        List<Path> out = new ArrayList<>();
        for (String s : prefs().get("recent", "").split("\n")) {
            if (!s.isBlank()) {
                out.add(Path.of(s));
            }
        }
        return out;
    }

    static void addRecent(Path file) {
        List<Path> list = recentFiles();
        Path abs = file.toAbsolutePath().normalize();
        list.remove(abs);
        list.add(0, abs);
        while (list.size() > MAX_RECENT) {
            list.remove(list.size() - 1);
        }
        prefs().put("recent", String.join("\n", list.stream().map(Path::toString).toList()));
    }

    static void removeRecent(Path file) {
        List<Path> list = recentFiles();
        if (list.remove(file.toAbsolutePath().normalize())) {
            prefs().put("recent", String.join("\n", list.stream().map(Path::toString).toList()));
        }
    }

    static void clearRecent() {
        prefs().remove("recent");
    }

    // ---------------------------------------------------------------- session

    /** Files open when Logsift was closed, and which one was selected. */
    record Session(List<Path> files, int selected) {}

    static void saveSession(List<Path> files, int selected) {
        prefs().put("session", String.join("\n", files.stream().map(Path::toString).toList()));
        prefs().putInt("sessionSelected", selected);
    }

    static Session lastSession() {
        List<Path> files = new ArrayList<>();
        for (String s : prefs().get("session", "").split("\n")) {
            if (!s.isBlank()) {
                files.add(Path.of(s));
            }
        }
        return new Session(files, prefs().getInt("sessionSelected", 0));
    }

    // ---------------------------------------------------------------- per-file state

    /** What was remembered about a file (filters, position...), or null. */
    static Properties loadFileState(Path file) {
        return standard().loadFileState(file);
    }

    static void saveFileState(Path file, Properties props) {
        standard().saveFileState(file, props);
    }
}
