package logsift.code;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Two builds of a program compared method by method: the methods whose bytecode changed (line
 * numbers aside, so a method that only moved isn't counted), those added and those removed, and
 * the libraries whose versions changed. Where to look first when a new release misbehaves.
 */
public final class JarDiff {
    private JarDiff() {}

    /** A method in one build or both. */
    public record Change(String className, ClassFile.Method before, ClassFile.Method after) {
        public String name() {
            ClassFile.Method m = after != null ? after : before;
            return JavaProgram.name(className, m);
        }
    }

    /**
     * What differs.
     *
     * @param classes how many classes each has: before, after
     */
    public record Result(List<Change> changed, List<Change> added, List<Change> removed, int classesBefore,
                         int classesAfter, int classesChanged, List<String> libraries) {}

    /** Compares the programs' own classes (only those whose name has {@code filter}, when given) and their libraries. */
    public static Result compare(JavaProgram before, JavaProgram after, String filter) {
        String f = filter == null ? "" : filter.strip().replace('/', '.').toLowerCase(Locale.ROOT);
        List<Change> changed = new ArrayList<>();
        List<Change> added = new ArrayList<>();
        List<Change> removed = new ArrayList<>();
        int classesChanged = 0;
        Map<String, CodeIndex.Cls> all = new LinkedHashMap<>();
        for (CodeIndex.Cls c : before.index().all()) {
            all.put(c.name(), c);
        }
        for (CodeIndex.Cls c : after.index().all()) {
            all.putIfAbsent(c.name(), c);
        }
        for (String name : all.keySet().stream().sorted().toList()) {
            if (!f.isEmpty() && !ClassFile.dotted(name).toLowerCase(Locale.ROOT).contains(f)) {
                continue;
            }
            CodeIndex.Cls b = before.index().get(name);
            CodeIndex.Cls a = after.index().get(name);
            int was = changed.size() + added.size() + removed.size();
            Map<String, ClassFile.Method> bm = methods(b);
            Map<String, ClassFile.Method> am = methods(a);
            for (Map.Entry<String, ClassFile.Method> e : bm.entrySet()) {
                ClassFile.Method x = am.get(e.getKey());
                if (x == null) {
                    removed.add(new Change(name, e.getValue(), null));
                } else if (!x.fingerprint().equals(e.getValue().fingerprint())) {
                    changed.add(new Change(name, e.getValue(), x));
                }
            }
            for (Map.Entry<String, ClassFile.Method> e : am.entrySet()) {
                if (!bm.containsKey(e.getKey())) {
                    added.add(new Change(name, null, e.getValue()));
                }
            }
            if (changed.size() + added.size() + removed.size() > was) {
                classesChanged++;
            }
        }
        return new Result(changed, added, removed, before.index().size(), after.index().size(), classesChanged,
                libraries(before.deployed().libraries(), after.deployed().libraries()));
    }

    /** A class's methods by name and descriptor; lambdas' bodies count as part of the method they are in. */
    private static Map<String, ClassFile.Method> methods(CodeIndex.Cls c) {
        Map<String, ClassFile.Method> out = new LinkedHashMap<>();
        if (c != null) {
            for (ClassFile.Method m : c.file().methods()) {
                if (m.lambdaOf() != null) {
                    continue;
                }
                StringBuilder fp = new StringBuilder(m.fingerprint());
                c.file().methods().stream().filter(x -> m.name().equals(x.lambdaOf())).map(ClassFile.Method::fingerprint)
                        .sorted().forEach(x -> fp.append('|').append(x));
                out.put(m.name() + m.descriptor(), new ClassFile.Method(m.name(), m.descriptor(), m.access(), m.lines(),
                        m.strings(), m.calls(), fp.toString()));
            }
        }
        return out;
    }

    /** "spring-core 6.1.12 → 6.1.13", "added jackson-core 2.17.1", "removed guava 33.0". */
    static List<String> libraries(List<Deployed.Library> before, List<Deployed.Library> after) {
        Map<String, Deployed.Library> b = new LinkedHashMap<>();
        for (Deployed.Library l : before) {
            b.put(l.name(), l);
        }
        Map<String, Deployed.Library> a = new LinkedHashMap<>();
        for (Deployed.Library l : after) {
            a.put(l.name(), l);
        }
        List<String> out = new ArrayList<>();
        for (Deployed.Library l : after) {
            Deployed.Library was = b.get(l.name());
            if (was == null) {
                out.add("added " + l.name() + (l.version().isEmpty() ? "" : " " + l.version()));
            } else if (!was.version().equals(l.version())) {
                out.add(l.name() + " " + (was.version().isEmpty() ? "?" : was.version()) + " → "
                        + (l.version().isEmpty() ? "?" : l.version()));
            }
        }
        for (Deployed.Library l : before) {
            if (!a.containsKey(l.name())) {
                out.add("removed " + l.name() + (l.version().isEmpty() ? "" : " " + l.version()));
            }
        }
        return out;
    }
}
