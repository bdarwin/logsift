package logsift.agent;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import logsift.code.JavaProgram;

/**
 * The deployed programs agents look into in one session, read once for all the code tools: at
 * most {@link #KEEP} stay open (the least recently read is closed first and read again when
 * asked); all close with the session.
 */
final class OpenCode implements AutoCloseable {
    static final int KEEP = 4;

    private final Workspace w;
    private final Map<String, JavaProgram> open = new LinkedHashMap<>(8, 0.75f, true);
    private boolean closed;

    OpenCode(Workspace w) {
        this.w = w;
    }

    /** Keeps a program just read (closes it at once when the session ended meanwhile). */
    JavaProgram register(String key, JavaProgram p) {
        List<Map.Entry<String, JavaProgram>> gone = new ArrayList<>();
        synchronized (this) {
            if (!closed) {
                JavaProgram was = open.put(key, p);
                if (was != null && was != p) {
                    gone.add(Map.entry(key, was));
                }
                for (Iterator<Map.Entry<String, JavaProgram>> it = open.entrySet().iterator(); open.size() > KEEP
                        && it.hasNext(); ) {
                    Map.Entry<String, JavaProgram> e = it.next();
                    if (!e.getKey().equals(key)) {
                        it.remove();
                        gone.add(e);
                    }
                }
            } else {
                p.close();
                throw new java.util.concurrent.CancellationException("the session ended");
            }
        }
        for (Map.Entry<String, JavaProgram> e : gone) {
            w.forget(e.getKey());
            e.getValue().close();
        }
        return p;
    }

    @Override
    public void close() {
        List<JavaProgram> all;
        synchronized (this) {
            closed = true;
            all = new ArrayList<>(open.values());
            open.clear();
        }
        all.forEach(JavaProgram::close);
    }
}
