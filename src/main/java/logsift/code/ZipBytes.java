package logsift.code;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * A zip (a jar) held in memory, such as a library jar inside a Spring Boot jar: its entries read
 * from its central directory, one entry unpacked when asked. Nothing is written to disk.
 */
final class ZipBytes {
    private record Entry(int method, int compressed, int size, int localHeader) {}

    private final byte[] b;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    ZipBytes(byte[] bytes) throws IOException {
        this.b = bytes;
        int eocd = -1;
        for (int i = b.length - 22; i >= Math.max(0, b.length - 22 - 65_535); i--) {
            if (u4(i) == 0x06054b50) {
                eocd = i;
                break;
            }
        }
        if (eocd < 0) {
            throw new IOException("not a zip");
        }
        int count = u2(eocd + 10);
        long cd = u4(eocd + 16) & 0xffffffffL;
        if (count == 0xffff || cd == 0xffffffffL) {
            throw new IOException("a zip64 jar inside a jar: not read");
        }
        int p = (int) cd;
        for (int i = 0; i < count; i++) {
            if (p + 46 > b.length || u4(p) != 0x02014b50) {
                throw new IOException("damaged zip directory");
            }
            int method = u2(p + 10);
            int compressed = u4(p + 20);
            int size = u4(p + 24);
            int nameLen = u2(p + 28);
            int extra = u2(p + 30);
            int comment = u2(p + 32);
            int local = u4(p + 42);
            String name = new String(b, p + 46, nameLen, StandardCharsets.UTF_8);
            entries.put(name, new Entry(method, compressed, size, local));
            p += 46 + nameLen + extra + comment;
        }
    }

    private int u2(int at) {
        return (b[at] & 0xff) | ((b[at + 1] & 0xff) << 8);
    }

    private int u4(int at) {
        return (b[at] & 0xff) | ((b[at + 1] & 0xff) << 8) | ((b[at + 2] & 0xff) << 16) | ((b[at + 3] & 0xff) << 24);
    }

    List<String> names() {
        return new ArrayList<>(entries.keySet());
    }

    boolean has(String name) {
        return entries.containsKey(name);
    }

    /** An entry's bytes, or null when there is no such entry. */
    byte[] read(String name) throws IOException {
        Entry e = entries.get(name);
        if (e == null) {
            return null;
        }
        int h = e.localHeader();
        if (u4(h) != 0x04034b50) {
            throw new IOException("damaged zip entry " + name);
        }
        int data = h + 30 + u2(h + 26) + u2(h + 28);
        if (e.method() == 0) {
            byte[] out = new byte[e.size()];
            System.arraycopy(b, data, out, 0, e.size());
            return out;
        }
        if (e.method() != 8) {
            throw new IOException("zip entry " + name + " packed in a way not read (" + e.method() + ")");
        }
        Inflater inf = new Inflater(true);
        try {
            inf.setInput(b, data, e.compressed());
            byte[] out = new byte[e.size()];
            int n = 0;
            while (n < out.length && !inf.finished()) {
                int k = inf.inflate(out, n, out.length - n);
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) {
                    break;
                }
                n += k;
            }
            return out;
        } catch (DataFormatException ex) {
            throw new IOException("damaged zip entry " + name + ": " + ex.getMessage(), ex);
        } finally {
            inf.end();
        }
    }
}
