package logsift.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import logsift.core.CustomFormat;
import logsift.core.LogAnalysis;

/**
 * What one agent session has open, and the rules for what goes back to it: masking, size and
 * where it may read. Lives as long as the agent's connection.
 */
public final class Workspace implements AutoCloseable {

    /**
     * How the workspace behaves.
     *
     * @param scope     where files may be read
     * @param masking   what is hidden in answers
     * @param maxChars  the longest answer, unless a call asks for less
     * @param waitMillis how long a call waits for slow work before saying "still working"
     * @param formats   the user's own log formats
     * @param auditLog  where each call is recorded (null: nowhere)
     * @param logsiftHome Logsift's folder, for settings such as where crash dumps find names (null: none)
     * @param allowChanges whether tools that change something (save a file, add a bookmark, a log format)
     *                     may run: off unless the person turned it on (Settings → Agents) or the host did
     */
    public record Options(Scope scope, Masking.Options masking, int maxChars, long waitMillis,
                          List<CustomFormat> formats, Path auditLog, Path logsiftHome, boolean allowChanges) {
        public Options(Scope scope, Masking.Options masking, int maxChars, long waitMillis, List<CustomFormat> formats,
                       Path auditLog, Path logsiftHome) {
            this(scope, masking, maxChars, waitMillis, formats, auditLog, logsiftHome, false);
        }

        public Options(Scope scope, Masking.Options masking, int maxChars, long waitMillis, List<CustomFormat> formats,
                       Path auditLog) {
            this(scope, masking, maxChars, waitMillis, formats, auditLog, null);
        }

        /** The same, with changes allowed or not. */
        public Options withChanges(boolean allowed) {
            return new Options(scope, masking, maxChars, waitMillis, formats, auditLog, logsiftHome, allowed);
        }
    }

    /** What a tool that changes something says when changes are off. */
    public static final String CHANGES_OFF = "Changing things is off. The person can turn it on in Logsift "
            + "(Settings → Agents → Let agents change things), or the program running Logsift's tools can "
            + "(logsift-mcp --allow-changes). Until then, tell the person what you would change.";

    private volatile Boolean changes;

    /** Whether tools that change something may run. */
    public boolean changesAllowed() {
        Boolean c = changes;
        return c != null ? c : options.allowChanges();
    }

    /** Turns changes on or off from now (the person changed Settings → Agents). */
    public void setChangesAllowed(boolean allowed) {
        changes = allowed;
    }

    /**
     * Where a tool may save a new file: changes allowed, inside the folders agents may read, and
     * nothing there yet (a tool never replaces or removes a file). Asks the person first in the
     * window, as for reading. Gives the real path; the file is then readable by the tools.
     *
     * @param what what the tool would do, for the question: "save the lines to"
     */
    public Path checkNew(Path p, String what) throws java.io.IOException, Tool.Failure, InterruptedException {
        if (!changesAllowed()) {
            throw new Tool.Failure(CHANGES_OFF);
        }
        Path abs = p.toAbsolutePath().normalize();
        if (Files.exists(abs, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new Tool.Failure("There is a file there already: " + abs + ". Logsift never replaces files: "
                    + "choose a new name.");
        }
        Path parent = abs.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            throw new Tool.Failure("No such folder: " + parent + ". Save into a folder that exists.");
        }
        Path realParent = options.scope().check(parent);
        Path real = realParent.resolve(abs.getFileName());
        Gate g = gate();
        if (g != null) {
            g.allowChange(what + " " + abs.getFileName(), real);
        }
        made(real);
        return real;
    }

    /**
     * Before a change to Logsift's own records (a bookmark, a log format, a service's log
     * locations): changes allowed, and the person asked in the window.
     *
     * @param what the change, for the question: "add a bookmark at line 12 of app.log"
     */
    public void checkChange(String what) throws Tool.Failure, InterruptedException {
        if (!changesAllowed()) {
            throw new Tool.Failure(CHANGES_OFF);
        }
        Gate g = gate();
        if (g != null) {
            g.allowChange(what, null);
        }
    }

    /** The most an answer may be, whatever is asked (about 20,000 tokens). */
    public static final int HARD_MAX_CHARS = 80_000;
    public static final int DEFAULT_MAX_CHARS = 24_000;

    /**
     * Asks the person before a tool reads a file or folder they didn't open or name: the window's
     * assistant asks in its chat. Throws {@link Tool.Failure} with the answer for the model when
     * they say no.
     */
    public interface Gate {
        /**
         * @param what  in a few words: "open app.log", "search the folder logs"
         * @param where the file or folder
         */
        void allow(String what, Path where) throws Tool.Failure, InterruptedException;

        /** A web address to download (asked as a file is: the person didn't open it). */
        default void allowUrl(String what, String url) throws Tool.Failure, InterruptedException {
        }

        /**
         * Something that touches a running program (a thread dump, a heap histogram, a heap dump).
         *
         * @param key    what "for this chat" allows again without asking; null: asked every time
         * @param detail what it does to the program, for the person
         */
        default void approve(String what, String key, String detail) throws Tool.Failure, InterruptedException {
            throw new Tool.Failure(CANT_ASK + what + ".");
        }

        /**
         * A change: a new file saved ({@code where}), or one of Logsift's own records ({@code where}
         * null). The person allowed changes already; the window may still ask. Allowed by default.
         */
        default void allowChange(String what, Path where) throws Tool.Failure, InterruptedException {
        }
    }

    private volatile Gate gate;
    /** Files and folders the person opened or named: read without asking. */
    private final java.util.Set<Path> known = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** The longest answer, whatever a tool is asked for (the window's assistant: shorter, to spend less). */
    private volatile int answerCap = HARD_MAX_CHARS;

    /** Asks before reading what the person didn't open or name (null: never asks, as for MCP agents). */
    public void setGate(Gate g) {
        gate = g;
    }

    /** A caller's own gate and answer cap, for its calls only (an assistant sharing a program's tools). */
    private final ThreadLocal<Gate> callerGate = new ThreadLocal<>();
    private final ThreadLocal<Integer> callerCap = new ThreadLocal<>();

    private Gate gate() {
        Gate own = callerGate.get();
        return own != null ? own : gate;
    }

    /**
     * Runs {@code call} on this thread with its own gate and answer cap, leaving the workspace's
     * for everyone else's calls: an assistant asks in its chat, the program's own model as before.
     */
    public <T> T callAs(Gate g, int cap, java.util.function.Supplier<T> call) {
        Gate gateWas = callerGate.get();
        Integer capWas = callerCap.get();
        callerGate.set(g);
        callerCap.set(Math.max(500, Math.min(cap, HARD_MAX_CHARS)));
        try {
            return call.get();
        } finally {
            callerGate.set(gateWas);
            callerCap.set(capWas);
        }
    }

    /** Said when nobody can be asked. */
    public static final String CANT_ASK = "This needs the person's OK, and they can't be asked here (their agent "
            + "can't show Logsift's question, and Logsift's window isn't open): ask them to open Logsift, which then "
            + "asks in its window, and try again. Not done: ";

    /** Where the person sets what agents may do to a running JVM. */
    public static final String JVM_SETTING = "Settings → Agents → Running JVMs";

    /** Asks the person's OK for something that touches a running program; a no is a {@link Tool.Failure}. */
    public void approve(String what, String key, String detail) throws Tool.Failure, InterruptedException {
        Gate g = gate();
        if (g == null) {
            throw new Tool.Failure(CANT_ASK + what + ".");
        }
        g.approve(what, key, detail);
    }

    /**
     * As the person's rules for agents say ({@link JvmRules}): asked (a heap dump each time),
     * allowed, or refused.
     */
    public void approve(JvmRules.Action action, String what, String key, String detail)
            throws Tool.Failure, InterruptedException {
        JvmRules r = rules();
        switch (r.rule(action)) {
            case NEVER -> throw new Tool.Failure("The person doesn't let agents " + action.words() + " (" + JVM_SETTING
                    + "). Not done: " + what + ". Don't ask again; work from the logs.");
            case ALLOW -> {
                // allowed without asking: the agent log still lists the call
            }
            // heap dumps and recordings: asked every time, never "for this chat"
            case ASK -> approve(what, action == JvmRules.Action.HEAP_DUMP || action == JvmRules.Action.PROFILE
                    ? null : key, detail);
        }
    }

    /** What agents may do to running JVMs, as set now. */
    public JvmRules rules() {
        return JvmRules.load(logsift.core.CacheSettings.home());
    }

    /** Files Logsift wrote for the agent (a heap dump it took): read without asking. */
    private final java.util.Set<Path> made = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public void made(Path p) {
        made.add(p.toAbsolutePath().normalize());
    }

    private JvmReach jvms;

    /** The JVMs agents may look into (the window gives one that can ask for passwords). */
    public synchronized JvmReach jvms() {
        if (jvms == null) {
            jvms = new JvmReach(this);
        }
        return jvms;
    }

    public synchronized void setJvms(JvmReach r) {
        if (jvms != null && jvms != r) {
            jvms.close();
        }
        jvms = r;
    }

    /** A file or folder the person named or opened: read without asking. */
    public void know(Path p) {
        if (p != null) {
            known.add(p.toAbsolutePath().normalize());
        }
    }

    public void setAnswerCap(int chars) {
        answerCap = Math.max(500, Math.min(chars, HARD_MAX_CHARS));
    }

    public int answerCap() {
        Integer own = callerCap.get();
        return own != null ? own : answerCap;
    }

    /**
     * Checks that a tool may read {@code p}: inside the folders agents may read and, when the person
     * is asked first, opened or named by them (or allowed). Gives the real path.
     *
     * @param what what the tool would do, for the question: "open", "search the folder", "compare"
     */
    public Path check(Path p, String what) throws java.io.IOException, Tool.Failure, InterruptedException {
        if (fetched.containsValue(p.toAbsolutePath().normalize()) || made.contains(p.toAbsolutePath().normalize())) {
            return p.toAbsolutePath().normalize(); // downloaded or written for this session, in Logsift's own folder
        }
        Path real = options.scope().check(p);
        Gate g = gate();
        if (g != null && !isKnown(p) && !isKnown(real)) {
            Path abs = p.toAbsolutePath().normalize();
            String name = abs.getFileName() == null ? abs.toString() : abs.getFileName().toString();
            g.allow(what + " " + name, abs);
        }
        return real;
    }

    /** Web addresses downloaded for this session, and where. */
    private final Map<String, Path> fetched = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * A web address an agent gave ({@code https://…/app.log}): downloaded once into Logsift's
     * temporary folder, then read like a file. The window asks first, as for a file not opened.
     */
    Path fetch(String url) throws Exception {
        Path got = fetched.get(url);
        if (got != null) {
            return got;
        }
        java.net.URI u = logsift.core.UrlFetch.parse(url);
        Gate g = gate();
        if (g != null) {
            g.allowUrl("download " + u.getHost() + (u.getPath() == null ? "" : u.getPath()), url);
        }
        Path dir = Files.createTempDirectory("logsift-url-");
        dir.toFile().deleteOnExit();
        Path f = await("fetch:" + url, "downloading " + u.getHost(), () -> logsift.core.UrlFetch.download(u,
                logsift.core.UrlFetch.Auth.NONE, dir, null, () -> Thread.currentThread().isInterrupted()));
        if (f == null) {
            throw new InterruptedException();
        }
        f.toFile().deleteOnExit();
        Path abs = f.toAbsolutePath().normalize();
        fetched.put(url, abs);
        return abs;
    }

    private boolean isKnown(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        synchronized (this) {
            if (shown.containsValue(abs)) {
                return true;
            }
        }
        for (Path k : known) {
            if (abs.startsWith(k)) {
                return true; // the file, or one in a folder named or allowed
            }
        }
        return false;
    }

    private final Options options;
    private final Masking masking;
    private final Map<String, LogAnalysis> logs = new LinkedHashMap<>();
    private final Map<String, Path> shown = new LinkedHashMap<>();
    private final Map<String, Future<?>> work = new LinkedHashMap<>();
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "logsift-agent-work");
        t.setDaemon(true);
        return t;
    });
    private int nextLog = 1;
    private logsift.core.Sql sql;
    private final Map<String, logsift.core.Sql.LogTable> sqlTables = new LinkedHashMap<>();
    private volatile String client = "agent";
    private volatile java.util.function.Supplier<LogCatalog> catalog = () -> LogCatalog.EMPTY;
    private volatile List<CustomFormat> formats;

    /** The person's own log formats, as they are now (a tool may have added one). */
    public List<CustomFormat> formats() {
        List<CustomFormat> f = formats;
        return f != null ? f : options.formats();
    }

    /** Logs opened from now on are read with these formats (one was added or changed). */
    public void setFormats(List<CustomFormat> f) {
        formats = List.copyOf(f);
    }

    /** Logsift's own folder: settings, bookmarks, log formats, log locations. */
    public Path logsiftHome() {
        return options.logsiftHome() != null ? options.logsiftHome() : logsift.core.CacheSettings.home();
    }

    public Workspace(Options options) {
        this.options = options;
        this.masking = new Masking(options.masking());
    }

    public Options options() {
        return options;
    }

    public Masking masking() {
        return masking;
    }

    /** Where the person's logs are (read again on each use, so edits count at once). */
    public void setCatalog(java.util.function.Supplier<LogCatalog> c) {
        catalog = c == null ? () -> LogCatalog.EMPTY : c;
    }

    public LogCatalog catalog() {
        try {
            return catalog.get();
        } catch (RuntimeException e) {
            return LogCatalog.EMPTY;
        }
    }

    /**
     * A path from what an agent gave: a path, or a name from the log locations ("orders/app":
     * the newest file of that log). A name that is neither stays a path (and fails as one).
     */
    public Path pathOf(String pathOrName) throws Exception {
        String s = expandHome(pathOrName.strip());
        if (s.regionMatches(true, 0, "http://", 0, 7) || s.regionMatches(true, 0, "https://", 0, 8)) {
            return fetch(s);
        }
        try {
            Path p = Path.of(s);
            if (p.isAbsolute() || Files.exists(p)) {
                return p;
            }
        } catch (RuntimeException e) {
            // not a path: maybe a name
        }
        Path named = catalog().resolve(s);
        return named != null ? named : Path.of(s);
    }

    /**
     * {@code ~} or {@code ~/…} as the home folder: a shell doesn't expand it inside quotes or
     * JSON, and agents write it often.
     */
    public static String expandHome(String s) {
        if (s.equals("~") || s.startsWith("~/") || s.startsWith("~\\")) {
            return System.getProperty("user.home") + s.substring(1);
        }
        return s;
    }

    /** A path an agent gave ({@code ~} is the home folder). */
    public static Path path(String s) {
        return Path.of(expandHome(s.strip()));
    }

    /** The agent's name and version, as it said ("Visual Studio Code 1.106"). */
    public void setClient(String name) {
        client = name == null || name.isBlank() ? "agent" : name;
    }

    public String client() {
        return client;
    }

    // ---------------------------------------------------------------- logs

    /**
     * Opens a log (or finds it already open) and gives its handle, like {@code log:1}. A .gz
     * file, or a file in a zip ({@code logs.zip/app/app.log}), is unpacked to a temporary copy
     * first, as the window does.
     */
    public String open(Path path) throws Exception {
        Path abs = path.toAbsolutePath().normalize();
        synchronized (this) {
            for (Map.Entry<String, Path> e : shown.entrySet()) {
                if (e.getValue().equals(abs)) {
                    return e.getKey();
                }
            }
        }
        logsift.core.Archives.Located in = logsift.core.Archives.locate(abs);
        Path read;
        if (in != null && !Files.isRegularFile(abs)) {
            Path zip = check(in.zip(), "open");
            read = await("unpack:" + abs, "unpacking " + in.entry() + " from " + zip.getFileName(),
                    () -> unpack(zip, in.entry()));
        } else {
            Path real = check(abs, "open");
            if (Files.isDirectory(real)) {
                throw new IOException("That is a folder: " + real + ". Use search_folder to search it.");
            }
            if (logsift.core.Archives.isZip(real)) {
                throw new IOException("That is a zip. Use search_folder on it, or open a file in it: "
                        + real.resolve("name-in-the-zip.log"));
            }
            read = logsift.core.Archives.isGzip(real)
                    ? await("unpack:" + abs, "unpacking " + real.getFileName(), () -> unpack(real, null)) : real;
        }
        synchronized (this) {
            for (Map.Entry<String, Path> e : shown.entrySet()) {
                if (e.getValue().equals(abs)) {
                    return e.getKey(); // opened meanwhile
                }
            }
            String h = "log:" + nextLog++;
            logs.put(h, LogAnalysis.open(read, formats()));
            shown.put(h, abs);
            return h;
        }
    }

    /**
     * A log open in the window, for an assistant in the same window: tools read the window's own
     * document, so there is nothing to read again and line numbers are the ones on screen. {@code
     * shown} is what it goes by (its path, or for a remote log its name). Gives its handle; the
     * same document again gives the same one.
     */
    public String adopt(Path shown, logsift.core.LogDocument doc) {
        Path abs = shown.toAbsolutePath().normalize();
        synchronized (this) {
            for (Map.Entry<String, LogAnalysis> e : logs.entrySet()) {
                if (e.getValue().document() == doc) {
                    return e.getKey();
                }
            }
            String h = "log:" + nextLog++;
            logs.put(h, LogAnalysis.borrowed(doc, abs, formats()));
            this.shown.put(h, abs);
            return h;
        }
    }

    /** Forgets a log the window closed (one it {@linkplain #adopt adopted}). */
    public void forget(logsift.core.LogDocument doc) {
        LogAnalysis gone = null;
        BigTable big = null;
        synchronized (this) {
            for (var it = logs.entrySet().iterator(); it.hasNext();) {
                var e = it.next();
                if (e.getValue().document() == doc) {
                    gone = e.getValue();
                    shown.remove(e.getKey());
                    big = bigTables.remove(e.getKey());
                    logsift.core.Sql.LogTable t = sqlTables.remove(e.getKey());
                    if (t != null && sql != null) {
                        try {
                            sql.drop(t);
                        } catch (java.sql.SQLException ignored) {
                            // gone with the session at the latest
                        }
                    }
                    it.remove();
                    break;
                }
            }
        }
        if (big != null) {
            big.close();
        }
        if (gone != null) {
            gone.close(); // leaves the document open: it's the window's
        }
    }

    /** Files Logsift wrote for this session (merged logs): removed when it ends. */
    private final List<Path> generated = new ArrayList<>();

    /**
     * Opens a file Logsift itself wrote for this session (a merge of logs, in its temporary
     * folder, so outside the agent's folders) and gives its handle.
     */
    public String openGenerated(Path file) throws IOException {
        Path abs = file.toAbsolutePath().normalize();
        synchronized (this) {
            String h = "log:" + nextLog++;
            logs.put(h, LogAnalysis.open(abs, formats()));
            shown.put(h, abs);
            generated.add(abs);
            return h;
        }
    }

    /** The path a log was opened by (the .gz or zip entry, not the copy read). */
    public synchronized Path shownPath(String handle) {
        return shown.get(handle);
    }

    private static Path unpack(Path archive, String entry) throws IOException, InterruptedException {
        String name = logsift.core.Archives.gunzippedName(entry != null
                ? logsift.core.Archives.baseName(entry) : archive.getFileName().toString());
        Path dir = Files.createTempDirectory("logsift-agent-");
        dir.toFile().deleteOnExit();
        Path out = dir.resolve(name.isBlank() ? "entry.log" : name);
        out.toFile().deleteOnExit();
        if (!logsift.core.Archives.extract(archive, entry, -1, out, null,
                () -> Thread.currentThread().isInterrupted())) {
            throw new InterruptedException();
        }
        return out;
    }

    /** The log of a handle ({@code log:1}) or a path (opened if needed). */
    public LogAnalysis log(String handleOrPath) throws Exception {
        String h = handleOrPath.strip();
        synchronized (this) {
            LogAnalysis a = logs.get(h);
            if (a != null) {
                return a;
            }
            if (h.matches("log:\\d+")) {
                throw new Tool.Failure("No open log " + h + ". Open it with open_log, or pass its path.");
            }
        }
        String opened = open(pathOf(h));
        synchronized (this) {
            return logs.get(opened);
        }
    }

    /** The handle of an open log. */
    public synchronized String handleOf(LogAnalysis a) {
        for (Map.Entry<String, LogAnalysis> e : logs.entrySet()) {
            if (e.getValue() == a) {
                return e.getKey();
            }
        }
        return "?";
    }

    public synchronized Map<String, LogAnalysis> logs() {
        return new LinkedHashMap<>(logs);
    }

    // ---------------------------------------------------------------- slow work

    /** Thrown when work goes on after the call's wait: the agent should call again. */
    public static final class StillWorking extends Exception {
        public StillWorking(String message) {
            super(message);
        }
    }

    /** Whether {@link #await} has work under {@code key}: running, or done and kept. */
    public synchronized boolean hasWork(String key) {
        Future<?> f = work.get(key);
        return f != null && !f.isCancelled();
    }

    /** Drops the work under {@code key} (stopping it if it still runs): the next {@link #await} starts it again. */
    public void forget(String key) {
        Future<?> f;
        synchronized (this) {
            f = work.remove(key);
        }
        if (f != null && !f.isDone()) {
            f.cancel(true);
        }
    }

    private OpenHeaps heaps;
    private OpenCode code;

    /** The deployed programs agents look into in this session, each read once for all the code tools. */
    synchronized OpenCode code() {
        if (code == null) {
            code = new OpenCode(this);
        }
        return code;
    }

    /** The heap dumps agents read in this session, kept open so each is read once for all heap tools. */
    synchronized OpenHeaps heaps() {
        if (heaps == null) {
            heaps = new OpenHeaps(this);
        }
        return heaps;
    }

    /**
     * Runs slow work once per key in the background and waits for it a while. Calling again
     * with the same key waits for the same work, so an agent can poll.
     */
    @SuppressWarnings("unchecked")
    public <T> T await(String key, String what, Callable<T> job) throws Exception {
        Future<T> f;
        synchronized (this) {
            f = (Future<T>) work.get(key);
            if (f == null || f.isCancelled()) {
                f = pool.submit(job);
                work.put(key, f);
            }
        }
        try {
            return f.get(options.waitMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new StillWorking("Still " + what + ". Call the same tool again in a few seconds.");
        } catch (ExecutionException e) {
            synchronized (this) {
                work.remove(key);
            }
            Throwable c = e.getCause();
            throw c instanceof Exception ex ? ex : new IOException(c);
        }
    }

    // ---------------------------------------------------------------- answers

    /**
     * Masks an answer and cuts it to {@code maxChars}, saying how much was cut and how much
     * was masked.
     */
    public String finish(String text, int maxChars) {
        AtomicLong masked = new AtomicLong();
        String s = masking.mask(text, masked);
        int max = Math.max(500, Math.min(maxChars, answerCap()));
        StringBuilder out = new StringBuilder();
        if (s.length() > max) {
            int cut = s.lastIndexOf('\n', max);
            if (cut < max / 2) {
                cut = max;
            }
            out.append(s, 0, cut).append("\n… cut here: ").append(String.format("%,d", s.length() - cut))
                    .append(" more characters. Ask for less (a smaller limit, a line or time range) to see the rest.");
        } else {
            out.append(s);
        }
        if (masked.get() > 0) {
            out.append("\n(Logsift masked ").append(masked.get()).append(masked.get() == 1 ? " value" : " values")
                    .append(" that looked like ").append(options.masking().describe()).append(".)");
        }
        return out.toString();
    }

    /** Records a call in the audit log: when, who, what, how big the answer was. Never the content. */
    public void audit(String tool, String args, int chars, String outcome) {
        Path f = options.auditLog();
        if (f == null) {
            return;
        }
        String line = java.time.OffsetDateTime.now().withNano(0) + "\t" + client + "\t" + tool + "\t"
                + masking.mask(args, null) + "\t" + chars + " chars\t" + outcome + "\n";
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(f, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // an audit log that can't be written doesn't stop the work
        }
    }

    /**
     * The SQL table of an open log (made and loaded the first time, brought up to date after):
     * read by Logsift itself, so SQL never reads a file (DuckDB gets no file access at all).
     */
    public synchronized logsift.core.Sql.LogTable sqlTable(String handle, LogAnalysis log, BooleanSupplierEx loader)
            throws Exception {
        if (sql == null) {
            sql = logsift.core.Sql.open(new logsift.core.Sql.Options(List.of(), null));
        }
        logsift.core.Sql.LogTable t = sqlTables.get(handle);
        if (t == null || t.format() != (log.formats() == null ? null : log.formats().columns())) {
            t = loader.make(sql);
            sqlTables.put(handle, t);
        }
        return t;
    }

    public synchronized logsift.core.Sql sql() {
        return sql;
    }

    // ---------------------------------------------------------------- big tables

    /**
     * A big table's cache of columns (the one the app uses, in {@code ~/.logsift/cache/pivot}),
     * for SQL and pivots that read only the columns they need.
     */
    public static final class BigTable implements AutoCloseable {
        final logsift.core.PivotCache cache;
        final logsift.core.LogFormat format;
        final logsift.core.Pivot.Fields fields;
        final logsift.core.TableQuery query;
        final logsift.core.LogDocument doc;

        BigTable(logsift.core.PivotCache cache, logsift.core.TableQuery query, logsift.core.LogDocument doc,
                 logsift.core.LogFormat format, logsift.core.Pivot.Fields fields) {
            this.cache = cache;
            this.query = query;
            this.doc = doc;
            this.format = format;
            this.fields = fields;
        }

        /** The table as it is now: another when the file grew or was written again (answers kept by it). */
        String key() {
            return cache.key() + "|" + doc.generation() + "|" + doc.lineCount();
        }

        /** The table's columns as SQL names them. */
        public List<String> sqlColumns() {
            List<String> out = new ArrayList<>(List.of("line"));
            out.addAll(logsift.core.Sql.tableColumns(fields.titles()));
            return out;
        }

        /** A query's answer from the cache (storing the columns it reads first); null: ask the usual way. */
        public logsift.core.Sql.Result query(String sql, int maxRows, java.util.function.BooleanSupplier stop)
                throws java.sql.SQLException {
            return query.query(sql, maxRows, logsift.core.CsvRows.reader(doc, format), doc.lineCount(), stop, null, null);
        }

        /** How many columns the table has. */
        public int width() {
            return fields.titles().size();
        }

        /** Why the cache can't answer this query; null when it can. */
        public String whyNot(String sql) throws java.sql.SQLException {
            return query.whyNot(sql);
        }

        /**
         * A pivot from the cache, storing the columns it needs first (one read of the file); null
         * when the cache can't answer it (it's added up from the file then).
         */
        public logsift.core.Pivot.Result pivot(logsift.core.Pivot.Spec spec, logsift.core.Pivot.Fields fields,
                                               java.util.function.BooleanSupplier stop) {
            if (!logsift.core.PivotCache.canCache(spec)) {
                return null;
            }
            cache.feed(logsift.core.CsvRows.reader(doc, format), doc.lineCount());
            if (!cache.has(spec) && !cache.build(spec, fields, logsift.core.CsvRows.reader(doc, format), doc.lineCount(),
                    stop, null)) {
                return null;
            }
            // log times are kept as written, as UTC (as the Pivot tab groups them)
            return cache.compute(spec, fields, java.time.ZoneOffset.UTC, doc.lineCount());
        }

        /** Throws DuckDB's refusal of a mistake in the query, reading nothing. */
        public void tryOnEmpty(String sql) throws java.sql.SQLException {
            query.tryOnEmpty(sql);
        }

        @Override
        public void close() {
            query.close();
            cache.close();
        }
    }

    private final Map<String, BigTable> bigTables = new LinkedHashMap<>();

    /**
     * The cache of an open table big enough for one (a CSV or TSV from 200 MB, as in the app),
     * opened the first time and again when the file changed; null when it's smaller, caches are
     * off (Settings → General → Pivot cache), or the cache can't be used.
     */
    public synchronized BigTable bigTable(String handle, LogAnalysis log) {
        var formats = log.formats();
        logsift.core.LogFormat f = formats == null ? null : formats.columns();
        logsift.core.LogDocument doc = log.document();
        if (f == null || !f.isCsv() || !logsift.core.CacheSettings.enabled()
                || doc.fileSize() < logsift.core.CacheSettings.minBytes() || doc.isIndexing()) {
            return null;
        }
        String read = doc.charset().name();
        BigTable t = bigTables.get(handle);
        if (t != null && (t.format != f || !t.cache.isFor(log.path(), f, read))) {
            t.close(); // read another way
            bigTables.remove(handle);
            t = null;
        }
        if (t == null) {
            logsift.core.PivotCache c = null;
            try {
                c = logsift.core.PivotCache.open(log.path(), f, read, logsift.core.CacheSettings.dir(),
                        logsift.core.CacheSettings.limit());
                c.feed(logsift.core.CsvRows.reader(doc, f), doc.lineCount());
                logsift.core.Pivot.Fields fields = logsift.core.Pivot.fields(f, doc.lineCount(),
                        logsift.core.CsvRows.reader(doc, f), java.time.Year.now().getValue());
                logsift.core.TableQuery q = logsift.core.TableQuery.open(log.path(), f, read, fields,
                        logsift.core.CacheSettings.dir(), logsift.core.CacheSettings.limit());
                t = new BigTable(c, q, doc, f, fields);
            } catch (IOException | java.sql.SQLException | RuntimeException e) {
                if (c != null) {
                    c.close();
                }
                return null; // read the usual way
            }
            bigTables.put(handle, t);
        }
        return t;
    }

    /** Makes a log's table. */
    @FunctionalInterface
    public interface BooleanSupplierEx {
        logsift.core.Sql.LogTable make(logsift.core.Sql sql) throws Exception;
    }

    @Override
    public void close() {
        JvmReach j;
        OpenHeaps h;
        OpenCode c;
        synchronized (this) {
            j = jvms;
            jvms = null;
            h = heaps;
            heaps = null;
            c = code;
            code = null;
        }
        if (c != null) {
            c.close(); // the jars read for agents
        }
        if (h != null) {
            h.close(); // the heap dumps read for agents (and readers this session started on servers)
        }
        if (j != null) {
            j.close(); // the connections to JVMs this session opened
        }
        synchronized (this) {
            if (sql != null) {
                sql.close();
                sql = null;
            }
            bigTables.values().forEach(BigTable::close);
            bigTables.clear();
        }
        pool.shutdownNow();
        List<LogAnalysis> all;
        synchronized (this) {
            all = new ArrayList<>(logs.values());
            logs.clear();
            shown.clear();
        }
        all.forEach(LogAnalysis::close);
        List<Path> files;
        synchronized (this) {
            files = new ArrayList<>(generated);
            generated.clear();
        }
        for (Path f : files) {
            try {
                Files.deleteIfExists(f);
                Path dir = f.getParent();
                if (dir != null && dir.getFileName().toString().startsWith("logsift-agent-")) {
                    Files.deleteIfExists(dir); // only our own folder, and only if empty
                }
            } catch (IOException e) {
                // left for the system's temp cleanup
            }
        }
    }
}
