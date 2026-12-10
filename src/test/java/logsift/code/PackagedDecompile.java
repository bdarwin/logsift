package logsift.code;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Run on the packaged app's modules: decompiles a class file and prints its total method's marked line. */
public final class PackagedDecompile {
    private PackagedDecompile() {}

    public static void main(String[] args) throws Exception {
        byte[] b = Files.readAllBytes(Path.of(args[0]));
        ClassFile c = ClassFile.read(b);
        Decompiler.Text t = Decompiler.decompile(c.name(), Map.of(c.name(), b));
        ClassFile.Method m = c.methods().stream().filter(x -> x.name().equals("total")).findFirst().orElseThrow();
        System.out.println(Decompiler.excerpt(t, Decompiler.find(t, c.name(), m), Integer.parseInt(args[1]), 40)
                .lines().filter(l -> l.startsWith(">>")).findFirst().orElse("nothing marked"));
    }
}
