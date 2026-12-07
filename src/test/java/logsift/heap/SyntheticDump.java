package logsift.heap;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Writes made-up heap dumps (.hprof, 8-byte ids) of object graphs chosen by a test: random
 * graphs, long chains, weak references, many GC roots, strings and collections, primitive arrays
 * of every type, objects in any address order, more than one heap segment.
 */
final class SyntheticDump {
    static final int T_OBJECT = 2;
    static final int T_BOOLEAN = 4;
    static final int T_CHAR = 5;
    static final int T_FLOAT = 6;
    static final int T_DOUBLE = 7;
    static final int T_BYTE = 8;
    static final int T_SHORT = 9;
    static final int T_INT = 10;
    static final int T_LONG = 11;

    /** A class: its name, super class, instance fields (name, type) and static reference fields. */
    static final class Cls {
        final String name;
        final Cls sup;
        final List<String> fieldNames = new ArrayList<>();
        final List<Integer> fieldTypes = new ArrayList<>();
        final List<String> staticNames = new ArrayList<>();
        final List<Obj> staticValues = new ArrayList<>();
        long id;

        Cls(String name, Cls sup) {
            this.name = name;
            this.sup = sup;
        }

        Cls field(String n, int type) {
            fieldNames.add(n);
            fieldTypes.add(type);
            return this;
        }

        /** All fields as in an instance's data: this class's first, then its super's. */
        List<Object[]> layout() {
            List<Object[]> out = new ArrayList<>();
            for (Cls c = this; c != null; c = c.sup) {
                for (int i = 0; i < c.fieldNames.size(); i++) {
                    out.add(new Object[] {c.fieldNames.get(i), c.fieldTypes.get(i)});
                }
            }
            return out;
        }
    }

    /** An object: an instance, an array of objects, or an array of a primitive type. */
    static final class Obj {
        final Cls cls; // an instance's class, or an object array's class
        final int primType; // a primitive array's type, else 0
        final int length;
        final java.util.Map<String, Object> fields = new java.util.HashMap<>(); // Obj, or a Number
        Obj[] elements;
        byte[] primData;
        long id;

        Obj(Cls cls, int primType, int length) {
            this.cls = cls;
            this.primType = primType;
            this.length = length;
        }
    }

    final Cls object = new Cls("java/lang/Object", null);
    final Cls reference = new Cls("java/lang/ref/Reference", object).field("referent", T_OBJECT)
            .field("queue", T_OBJECT);
    final Cls weak = new Cls("java/lang/ref/WeakReference", reference);
    final Cls string = new Cls("java/lang/String", object).field("value", T_OBJECT).field("hash", T_INT)
            .field("coder", T_BYTE);
    final Cls arrayList = new Cls("java/util/ArrayList", object).field("elementData", T_OBJECT)
            .field("size", T_INT);
    final Cls objectArray = new Cls("[Ljava/lang/Object;", object);
    final Cls node = new Cls("app/Node", object).field("next", T_OBJECT).field("other", T_OBJECT)
            .field("value", T_LONG).field("left", T_OBJECT);
    final Cls holder = new Cls("app/Holder", object);
    final List<Cls> classes = new ArrayList<>();
    final List<Obj> objects = new ArrayList<>();
    final List<Obj> roots = new ArrayList<>();
    final Random rnd;

    SyntheticDump(long seed) {
        rnd = new Random(seed);
        for (Cls c : new Cls[] {object, reference, weak, string, arrayList, objectArray, node, holder}) {
            classes.add(c);
        }
    }

    Obj instance(Cls c) {
        Obj o = new Obj(c, 0, 0);
        objects.add(o);
        return o;
    }

    Obj array(int length) {
        Obj o = new Obj(objectArray, 0, length);
        o.elements = new Obj[length];
        objects.add(o);
        return o;
    }

    Obj prim(int type, int length) {
        Obj o = new Obj(null, type, length);
        o.primData = new byte[length * size(type)];
        rnd.nextBytes(o.primData);
        objects.add(o);
        return o;
    }

    Obj string(String text) {
        Obj s = instance(string);
        Obj value = prim(T_BYTE, text.length());
        value.primData = text.getBytes(StandardCharsets.ISO_8859_1);
        s.fields.put("value", value);
        s.fields.put("coder", 0);
        return s;
    }

    /**
     * A test graph: random references among {@code count} nodes, a chain of {@code chain} nodes,
     * weak references, shared and duplicate strings, empty and half-used lists, arrays of every
     * primitive type (first met in a mixed order), and GC roots of several kinds.
     */
    static SyntheticDump varied(long seed, int count, int chain) {
        SyntheticDump g = new SyntheticDump(seed);
        Random r = g.rnd;
        List<Obj> nodes = new ArrayList<>();
        int[] types = {T_LONG, T_BOOLEAN, T_SHORT, T_CHAR, T_DOUBLE, T_INT, T_FLOAT, T_BYTE};
        for (int i = 0; i < count; i++) {
            Obj n = g.instance(g.node);
            n.fields.put("value", (long) i);
            nodes.add(n);
            if (i % 9 == 0) {
                n.fields.put("left", g.prim(types[(i / 9) % types.length], r.nextInt(20)));
            }
        }
        for (int i = 0; i < count; i++) {
            Obj n = nodes.get(i);
            if (r.nextInt(4) != 0) {
                n.fields.put("next", nodes.get(r.nextInt(count)));
            }
            if (r.nextInt(3) == 0) {
                n.fields.put("other", nodes.get(Math.min(count - 1, i + 1 + r.nextInt(5))));
            }
        }
        // a long chain, held by one node
        Obj head = null;
        for (int i = 0; i < chain; i++) {
            Obj c = g.instance(g.node);
            c.fields.put("value", (long) -i);
            if (head != null) {
                c.fields.put("next", head);
            }
            head = c;
        }
        if (head != null) {
            nodes.get(0).fields.put("other", head);
        }
        // weak references: to nodes held elsewhere, and to nodes only they reach
        for (int i = 0; i < count / 20; i++) {
            Obj w = g.instance(g.weak);
            Obj only = g.instance(g.node);
            only.fields.put("next", nodes.get(r.nextInt(count)));
            w.fields.put("referent", i % 2 == 0 ? only : nodes.get(r.nextInt(count)));
            nodes.get(r.nextInt(count)).fields.put("left", w);
        }
        // strings: some texts many times, some shared
        List<Obj> strings = new ArrayList<>();
        for (int i = 0; i < count / 10; i++) {
            Obj s = i % 3 == 0 && !strings.isEmpty() ? strings.get(r.nextInt(strings.size()))
                    : g.string("text-" + r.nextInt(40));
            strings.add(s);
            Obj holderNode = nodes.get(r.nextInt(count));
            holderNode.fields.put("left", s);
        }
        // lists: empty, mostly empty, full
        for (int i = 0; i < count / 25; i++) {
            Obj list = g.instance(g.arrayList);
            int slots = i % 3 == 0 ? 0 : 10 + r.nextInt(30);
            int used = i % 3 == 1 ? 1 : slots;
            Obj data = g.array(slots);
            for (int k = 0; k < used; k++) {
                data.elements[k] = nodes.get(r.nextInt(count));
            }
            list.fields.put("elementData", data);
            list.fields.put("size", used);
            nodes.get(r.nextInt(count)).fields.put("left", list);
        }
        // a class with static fields
        g.holder.staticNames.add("CACHE");
        g.holder.staticValues.add(nodes.get(r.nextInt(count)));
        g.holder.staticNames.add("FIRST");
        g.holder.staticValues.add(nodes.get(0));
        // roots: a few of each kind, and unreachable garbage
        for (int i = 0; i < Math.max(3, count / 500); i++) {
            g.roots.add(nodes.get(r.nextInt(count)));
        }
        for (int i = 0; i < count / 50; i++) {
            Obj garbage = g.instance(g.node);
            garbage.fields.put("next", nodes.get(r.nextInt(count)));
        }
        return g;
    }

    /**
     * Writes the dump. {@code runs}: how many increasing runs the object ids come in (0: in no
     * order at all); {@code segments}: how many heap dump segments; {@code sameId}: give two
     * objects the same id.
     */
    Path write(Path file, int runs, int segments, boolean sameId) throws IOException {
        // ids: addresses 16 bytes apart, the objects written in runs of increasing address
        List<Obj> order = new ArrayList<>(objects);
        long base = 0x7_0000_0000L;
        List<Long> addresses = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            addresses.add(base + 16L * i);
        }
        if (runs == 0) {
            Collections.shuffle(addresses, rnd);
        } else {
            List<Long> out = new ArrayList<>();
            int each = (addresses.size() + runs - 1) / runs;
            List<List<Long>> blocks = new ArrayList<>();
            for (int i = 0; i < addresses.size(); i += each) {
                blocks.add(addresses.subList(i, Math.min(addresses.size(), i + each)));
            }
            Collections.shuffle(blocks, rnd);
            for (List<Long> b : blocks) {
                out.addAll(b);
            }
            addresses = out;
        }
        for (int i = 0; i < order.size(); i++) {
            order.get(i).id = addresses.get(i);
        }
        if (sameId && order.size() > 10) {
            order.get(order.size() / 2).id = order.get(order.size() / 3).id;
        }
        long classIds = 0x1000;
        for (Cls c : classes) {
            c.id = classIds += 0x100;
        }
        long[] stringIds = {0x10_0000};
        java.util.Map<String, Long> names = new java.util.HashMap<>();
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file), 1 << 16))) {
            out.write("JAVA PROFILE 1.0.2\0".getBytes(StandardCharsets.US_ASCII));
            out.writeInt(8);
            out.writeLong(1_700_000_000_000L);
            int serial = 1;
            for (Cls c : classes) {
                long name = name(out, names, stringIds, c.name);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                DataOutputStream d = new DataOutputStream(b);
                d.writeInt(serial++);
                d.writeLong(c.id);
                d.writeInt(0);
                d.writeLong(name);
                record(out, 0x02, b.toByteArray());
                for (String f : c.fieldNames) {
                    name(out, names, stringIds, f);
                }
                for (String f : c.staticNames) {
                    name(out, names, stringIds, f);
                }
            }
            // the classes and roots in the first segment, the objects spread over the rest
            List<ByteArrayOutputStream> segs = new ArrayList<>();
            for (int i = 0; i < Math.max(1, segments); i++) {
                segs.add(new ByteArrayOutputStream());
            }
            DataOutputStream first = new DataOutputStream(segs.get(0));
            for (Cls c : classes) {
                first.writeByte(0x20);
                first.writeLong(c.id);
                first.writeInt(0);
                first.writeLong(c.sup == null ? 0 : c.sup.id);
                first.writeLong(0); // loader
                first.writeLong(0);
                first.writeLong(0);
                first.writeLong(0);
                first.writeLong(0);
                int size = 0;
                for (Object[] f : c.layout()) {
                    size += size((Integer) f[1]);
                }
                first.writeInt(size);
                first.writeShort(0);
                first.writeShort(c.staticNames.size());
                for (int i = 0; i < c.staticNames.size(); i++) {
                    first.writeLong(names.get(c.staticNames.get(i)));
                    first.writeByte(T_OBJECT);
                    first.writeLong(c.staticValues.get(i).id);
                }
                first.writeShort(c.fieldNames.size());
                for (int i = 0; i < c.fieldNames.size(); i++) {
                    first.writeLong(names.get(c.fieldNames.get(i)));
                    first.writeByte(c.fieldTypes.get(i));
                }
                first.writeByte(0x05); // sticky class
                first.writeLong(c.id);
            }
            for (int i = 0; i < roots.size(); i++) {
                Obj o = roots.get(i);
                switch (i % 3) {
                    case 0:
                        first.writeByte(0xFF);
                        first.writeLong(o.id);
                        break;
                    case 1:
                        first.writeByte(0x01);
                        first.writeLong(o.id);
                        first.writeLong(0);
                        break;
                    default:
                        first.writeByte(0x07);
                        first.writeLong(o.id);
                        break;
                }
            }
            for (int i = 0; i < order.size(); i++) {
                DataOutputStream d = new DataOutputStream(segs.get((int) ((long) i * segs.size() / order.size())));
                writeObject(d, order.get(i));
                if (i % 1000 == 999 && !roots.isEmpty()) {
                    d.writeByte(0xFF); // roots between objects too
                    d.writeLong(roots.get(i % roots.size()).id);
                }
            }
            for (ByteArrayOutputStream s : segs) {
                record(out, 0x1C, s.toByteArray());
            }
            record(out, 0x2C, new byte[0]); // heap dump end
        }
        return file;
    }

    private void writeObject(DataOutputStream d, Obj o) throws IOException {
        if (o.primType != 0) {
            d.writeByte(0x23);
            d.writeLong(o.id);
            d.writeInt(0);
            d.writeInt(o.length);
            d.writeByte(o.primType);
            d.write(o.primData);
        } else if (o.elements != null) {
            d.writeByte(0x22);
            d.writeLong(o.id);
            d.writeInt(0);
            d.writeInt(o.length);
            d.writeLong(o.cls.id);
            for (Obj e : o.elements) {
                d.writeLong(e == null ? 0 : e.id);
            }
        } else {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            DataOutputStream data = new DataOutputStream(b);
            for (Object[] f : o.cls.layout()) {
                Object v = o.fields.get((String) f[0]);
                int type = (Integer) f[1];
                long x = v instanceof Obj ? ((Obj) v).id : v == null ? 0 : ((Number) v).longValue();
                writeValue(data, type, x);
            }
            d.writeByte(0x21);
            d.writeLong(o.id);
            d.writeInt(0);
            d.writeLong(o.cls.id);
            d.writeInt(b.size());
            d.write(b.toByteArray());
        }
    }

    private static void writeValue(DataOutputStream d, int type, long x) throws IOException {
        switch (size(type)) {
            case 1:
                d.writeByte((int) x);
                break;
            case 2:
                d.writeShort((int) x);
                break;
            case 4:
                d.writeInt((int) x);
                break;
            default:
                d.writeLong(x);
                break;
        }
    }

    private static long name(DataOutputStream out, java.util.Map<String, Long> names, long[] next, String s)
            throws IOException {
        Long id = names.get(s);
        if (id != null) {
            return id;
        }
        long nid = next[0]++;
        names.put(s, nid);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(b);
        d.writeLong(nid);
        d.write(s.getBytes(StandardCharsets.UTF_8));
        record(out, 0x01, b.toByteArray());
        return nid;
    }

    private static void record(OutputStream out, int tag, byte[] body) throws IOException {
        DataOutputStream d = new DataOutputStream(out);
        d.writeByte(tag);
        d.writeInt(0);
        d.writeInt(body.length);
        d.write(body);
    }

    static int size(int type) {
        switch (type) {
            case T_OBJECT: case T_DOUBLE: case T_LONG:
                return 8;
            case T_BOOLEAN: case T_BYTE:
                return 1;
            case T_CHAR: case T_SHORT:
                return 2;
            default:
                return 4;
        }
    }
}
