package logsift.ui;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.prefs.AbstractPreferences;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * Preferences kept in one properties file (for a log viewer in another program, in that
 * program's own folder): nothing goes to the system's preferences. Every change is written
 * through, so nothing is lost when the program ends without flushing.
 */
final class FilePreferences extends AbstractPreferences {

    /** Every node's keys, by the node's path ("" for the root). */
    private static final class Store {
        private final Path file;
        private final TreeMap<String, TreeMap<String, String>> nodes = new TreeMap<>();

        Store(Path file) {
            this.file = file;
            load();
        }

        synchronized void load() {
            nodes.clear();
            if (!Files.isRegularFile(file)) {
                return;
            }
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException | IllegalArgumentException e) {
                return; // unreadable: start empty
            }
            for (String k : p.stringPropertyNames()) {
                int tab = k.indexOf('\t');
                if (tab >= 0) {
                    nodes.computeIfAbsent(k.substring(0, tab), x -> new TreeMap<>())
                            .put(k.substring(tab + 1), p.getProperty(k));
                }
            }
        }

        synchronized void save() {
            Properties p = new Properties();
            nodes.forEach((node, keys) -> keys.forEach((k, v) -> p.setProperty(node + "\t" + k, v)));
            try {
                Files.createDirectories(file.toAbsolutePath().getParent());
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                    p.store(w, "Logsift settings");
                }
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | RuntimeException e) {
                // not fatal: the settings just won't be remembered
            }
        }

        synchronized String get(String node, String key) {
            TreeMap<String, String> m = nodes.get(node);
            return m == null ? null : m.get(key);
        }

        synchronized void put(String node, String key, String value) {
            nodes.computeIfAbsent(node, x -> new TreeMap<>()).put(key, value);
            save();
        }

        synchronized void remove(String node, String key) {
            TreeMap<String, String> m = nodes.get(node);
            if (m != null && m.remove(key) != null) {
                if (m.isEmpty()) {
                    nodes.remove(node);
                }
                save();
            }
        }

        synchronized void removeNode(String node) {
            boolean changed = nodes.keySet().removeIf(n -> n.equals(node) || n.startsWith(node + "/"));
            if (changed) {
                save();
            }
        }

        synchronized String[] keys(String node) {
            TreeMap<String, String> m = nodes.get(node);
            return m == null ? new String[0] : m.keySet().toArray(String[]::new);
        }

        synchronized String[] children(String node) {
            String prefix = node + "/";
            Set<String> out = new LinkedHashSet<>();
            for (String n : nodes.keySet()) {
                if (n.startsWith(prefix)) {
                    String rest = n.substring(prefix.length());
                    int slash = rest.indexOf('/');
                    out.add(slash < 0 ? rest : rest.substring(0, slash));
                }
            }
            return out.toArray(String[]::new);
        }
    }

    private final Store store;

    /** The root of the preferences kept in {@code file}. */
    static Preferences root(Path file) {
        return new FilePreferences(null, "", new Store(file));
    }

    private FilePreferences(FilePreferences parent, String name, Store store) {
        super(parent, name);
        this.store = store;
    }

    /** The node's place in the file: "" for the root, "/chat/audit" below it. */
    private String node() {
        String p = absolutePath();
        return p.equals("/") ? "" : p;
    }

    @Override
    protected void putSpi(String key, String value) {
        store.put(node(), key, value);
    }

    @Override
    protected String getSpi(String key) {
        return store.get(node(), key);
    }

    @Override
    protected void removeSpi(String key) {
        store.remove(node(), key);
    }

    @Override
    protected void removeNodeSpi() {
        store.removeNode(node());
    }

    @Override
    protected String[] keysSpi() {
        return store.keys(node());
    }

    @Override
    protected String[] childrenNamesSpi() {
        return store.children(node());
    }

    @Override
    protected AbstractPreferences childSpi(String name) {
        return new FilePreferences(this, name, store);
    }

    @Override
    protected void syncSpi() throws BackingStoreException {
        if (parent() == null) {
            store.load();
        }
    }

    @Override
    protected void flushSpi() throws BackingStoreException {
        if (parent() == null) {
            store.save();
        }
    }
}
