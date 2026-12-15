package logsift.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Compare tab's owner when the tab is a {@link CompareView} in another program: what Logsift's
 * window does for its Compare tabs, done here or handed to the program's {@link CompareViewHost}.
 * A feature is offered when the program's host overrides its method.
 */
final class CompareHostAdapter implements FileCompareTab.Host {
    private final CompareViewHost host;
    private final boolean opensLines;
    private final boolean opensFiles;
    private final boolean comparesFiles;
    /** Files in zips and .gz files unpacked for this view, by where they are and when they changed. */
    private final Map<String, Path> unpacked = new ConcurrentHashMap<>();
    private FileCompareTab tab;

    CompareHostAdapter(CompareViewHost host) {
        this.host = host;
        Class<?> c = host.getClass();
        opensLines = overrides(c, "openLine", Path.class, long.class);
        opensFiles = overrides(c, "openFile", Path.class);
        comparesFiles = overrides(c, "compareFiles", Path.class, Path.class);
    }

    void attach(FileCompareTab t) {
        this.tab = t;
    }

    private static boolean overrides(Class<?> c, String name, Class<?>... params) {
        try {
            return c.getMethod(name, params).getDeclaringClass() != CompareViewHost.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    @Override
    public void openLine(Path file, long line) {
        if (opensLines) {
            host.openLine(file, line + 1); // the tabs count from 0, the program from 1
        }
    }

    @Override
    public boolean opensLines() {
        return opensLines;
    }

    @Override
    public void openFile(Path file) {
        if (opensFiles) {
            host.openFile(file);
        }
    }

    @Override
    public boolean opensFiles() {
        return opensFiles;
    }

    @Override
    public void compareFiles(Path left, Path right) {
        if (comparesFiles) {
            host.compareFiles(left, right);
        } else if (tab != null) {
            tab.compare(left, right);
        }
    }

    @Override
    public CsvCompareTab.Side sideFor(Path p) throws IOException {
        return FileCompareTab.sideOf(p, this::unpack);
    }

    private Path unpack(Path archive, String entry) throws IOException {
        String key = archive + "!" + entry + "@" + Files.getLastModifiedTime(archive).toMillis();
        Path done = unpacked.get(key);
        if (done != null && Files.exists(done)) {
            return done;
        }
        Path out = logsift.core.Archives.unpackToTemp(archive, entry, -1, null, () -> false);
        if (out == null) {
            throw new IOException("Couldn't unpack " + archive.getFileName());
        }
        unpacked.put(key, out);
        return out;
    }

    @Override
    public void titleChanged(FileCompareTab t) {
        // the view tells its listeners itself
    }
}
