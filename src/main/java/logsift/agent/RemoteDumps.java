package logsift.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.Callable;
import logsift.heap.HeapFindings;
import logsift.heap.RemoteHeap;
import logsift.jvm.RemoteHeaps;
import logsift.jvm.SshJvms;

/**
 * Heap dumps on a server, for the heap tools, as the window reads them (JVM → Open Heap Dump on a
 * Server…): read there by Logsift's reader at low priority, or copied here first. Nothing is done
 * without the person: connecting is asked (once per server for a chat), then reading there (what
 * it takes on that machine) or copying (what it takes from the server) is asked each time. Without
 * a window to ask in, it's refused. Nothing on the server is removed; a reader this session started
 * is stopped when the dump is closed, as when the window's tab closes.
 */
final class RemoteDumps {
    private RemoteDumps() {
    }

    static OpenHeaps.Open open(Tool.Args a, Workspace w) throws Exception {
        String server = a.string("server").strip();
        String path = a.string("path").strip();
        LogCatalog.JvmPlace at = new LogCatalog.JvmPlace("", server, "");
        if (at.host().isEmpty() || server.matches(".*[\\s/].*")) {
            throw new Tool.Failure("server must be like deploy@prod-7 or prod-7:2222, not " + server);
        }
        if (!path.startsWith("/")) {
            throw new Tool.Failure("Give the dump's full path on " + at.host() + " (starting with /), not " + path + ".");
        }
        String how = a.string("on_server", "read_there");
        if (!how.equals("read_there") && !how.equals("copy_here")) {
            throw new Tool.Failure("on_server must be read_there or copy_here, not " + how);
        }
        String folder = a.has("index_folder") ? a.string("index_folder").strip() : null;
        if (folder != null && (how.equals("copy_here") || !folder.startsWith("/"))) {
            throw new Tool.Failure(how.equals("copy_here") ? "index_folder is only for on_server=read_there."
                    : "index_folder must be a full path on " + at.host() + " (starting with /), not " + folder + ".");
        }
        String name = path.substring(path.lastIndexOf('/') + 1);
        // the same dump, however it was read: one reading for the session
        String key = "ssh:" + at.user() + "@" + at.host().toLowerCase(Locale.ROOT) + ":" + at.port() + ":" + path;
        String what = (how.equals("copy_here") ? "copying the heap dump " : "reading the heap dump ") + name + " on "
                + at.host();
        Callable<OpenHeaps.Open> job;
        if (w.heaps().has(key)) {
            job = () -> {
                throw new IOException("the heap dump was closed meanwhile; ask again");
            };
        } else {
            w.approve("connect to " + at.host() + " over SSH to look at the heap dump " + path,
                    "heap:ssh:" + at.host().toLowerCase(Locale.ROOT),
                    "Logsift signs in over SSH and only looks: the dump's size"
                            + (how.equals("read_there") ? ", the room on that machine and a Java to read it with" : "")
                            + ". Nothing is started, copied or removed there yet: that is asked next.");
            SshJvms ssh = w.jvms().sshTo(at, "the heap dump " + name);
            try {
                job = how.equals("copy_here") ? copyHere(w, ssh, at, path, name, key)
                        : readThere(w, ssh, at, path, name, key, folder);
            } catch (Exception | Error e) {
                ssh.close();
                throw e;
            }
        }
        try {
            return w.heaps().use(key, what, job);
        } catch (IOException e) {
            throw new Tool.Failure("Could not read " + name + " on " + at.host() + ": " + e.getMessage());
        }
    }

    /** Looks at what reading it there takes, asks the person, and gives the work that starts the reader. */
    private static Callable<OpenHeaps.Open> readThere(Workspace w, SshJvms ssh, LogCatalog.JvmPlace at, String path,
                                                      String name, String key, String folder) throws Exception {
        RemoteHeaps.Plan plan;
        try {
            plan = RemoteHeaps.plan(ssh, path, folder);
        } catch (IOException e) {
            throw new Tool.Failure("Could not look at " + path + " on " + at.host() + ": " + e.getMessage());
        }
        boolean start = plan.running() == null;
        if (start) {
            String problem = plan.problem();
            if (problem != null) {
                throw new Tool.Failure(problem + " Other ways: index_folder=<a folder there on a disk with room>, "
                        + "on_server=copy_here, or the person copies it to another machine in Logsift (JVM → Open Heap "
                        + "Dump on a Server…).");
            }
            w.approve("read the heap dump " + name + " (" + HeapFindings.bytes(plan.dumpBytes()) + ") on " + at.host(),
                    null, planText(plan));
        }
        String note = " (read on " + at.host() + ")";
        return () -> {
            java.util.function.BooleanSupplier stop = () -> Thread.currentThread().isInterrupted();
            RemoteHeap r;
            try {
                r = RemoteHeaps.open(ssh, plan, stop);
            } catch (Exception | Error e) {
                ssh.close();
                throw e;
            }
            try {
                r.awaitReady(null, stop);
            } catch (Exception | Error e) {
                if (start) {
                    r.stopServer(); // not read after all: nothing left running there
                }
                r.close();
                ssh.close();
                throw e;
            }
            return w.heaps().register(new OpenHeaps.Open(key, r, note, () -> {
                if (start) {
                    r.stopServer(); // the reader this session started (one found running is left to end by itself)
                }
                r.close();
                ssh.close();
            }));
        };
    }

    /** What reading a dump there takes on that machine, for the person's question. */
    static String planText(RemoteHeaps.Plan plan) {
        long gb = Math.max(1, plan.dumpBytes() >> 30);
        long minutes = Math.max(1, Math.round(gb * 0.25));
        StringBuilder b = new StringBuilder("Logsift's heap reader runs there at low priority, with Java ")
                .append(plan.javaVersion()).append(" (").append(plan.java()).append("). On that machine it takes: disk, up to ")
                .append(HeapFindings.bytes(plan.diskNeeded())).append(" for its index in ").append(plan.workDir());
        if (plan.freeBytes() >= 0) {
            b.append(" (").append(HeapFindings.bytes(plan.freeBytes())).append(" free)");
        }
        b.append("; memory, 2 GB plus the disk cache for its index");
        if (plan.memoryBytes() >= 0) {
            b.append(" (").append(HeapFindings.bytes(plan.memoryBytes())).append(" available");
            if (plan.memoryBytes() < 3L << 30) {
                b.append(": little to spare");
            }
            b.append(')');
        }
        b.append("; time, about ").append(minutes).append(minutes == 1 ? " minute" : " minutes")
                .append(" on one CPU core; disk reads, the whole dump once (and the wasted-memory report after). It ends "
                        + "when the assistant's session ends or after ").append(RemoteHeaps.IDLE_MINUTES)
                .append(" minutes with no one connected; its index is temporary files that go with it, and nothing "
                        + "else is removed there.");
        return b.toString();
    }

    /** Asks the person before copying it here, and gives the work that copies it and reads it here. */
    private static Callable<OpenHeaps.Open> copyHere(Workspace w, SshJvms ssh, LogCatalog.JvmPlace at, String path,
                                                     String name, String key) throws Exception {
        long size = ssh.fileSize(path);
        if (size < 0) {
            throw new Tool.Failure("No file " + path + " on " + at.host() + " that can be read.");
        }
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        long free = tmp.toFile().getUsableSpace();
        if (free > 0 && free < size + (256L << 20)) {
            throw new Tool.Failure("Not enough room on this computer for a copy: " + HeapFindings.bytes(free)
                    + " free in " + tmp + ", it needs " + HeapFindings.bytes(size) + ". Read it there instead "
                    + "(on_server=read_there).");
        }
        w.approve("copy the heap dump " + name + " (" + HeapFindings.bytes(size) + ") from " + at.host()
                + " to this computer", null, "It is read from that server's disk and sent over the network at full "
                + "speed: on a busy production server that takes disk and network from the service. Copy it at a quiet "
                + "time, or read it on the server instead. The dump stays on the server; the copy here is temporary "
                + "(gone when Logsift ends).");
        return () -> {
            Path local;
            try {
                Path dir = Files.createTempDirectory("logsift-heap-");
                local = dir.resolve(logsift.core.HeapDumpMentions.fileName(path));
                try {
                    ssh.download(path, local, null, () -> Thread.currentThread().isInterrupted());
                } catch (IOException | RuntimeException e) {
                    Files.deleteIfExists(local); // the part copied here (nothing is removed on the server)
                    Files.deleteIfExists(dir);
                    throw e;
                }
                local.toFile().deleteOnExit();
                dir.toFile().deleteOnExit();
            } finally {
                ssh.close();
            }
            w.made(local);
            return w.heaps().register(HeapTools.openLocal(key, local, " (copied from " + at.host() + " to " + local
                    + ")"));
        };
    }
}
