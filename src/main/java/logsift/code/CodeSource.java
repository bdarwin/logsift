package logsift.code;

import java.io.IOException;

/**
 * Deployed code a stack frame or log line can be traced to. Java programs ({@link JavaProgram}:
 * jars, read and decompiled) are the first kind; native code (C++ frames like {@code
 * orders.dll!Book::add+0x1c}, through a symbol store's PDB files) can be another, behind the
 * same tools.
 */
public interface CodeSource extends AutoCloseable {

    /** For people: "orders.jar (a Spring Boot jar)". */
    String label();

    /** The language of its code: "Java". */
    String language();

    /** Whether a frame, as a stack trace writes it, is of this kind of code. */
    boolean understands(String frameText);

    /**
     * The code a frame names, for people: the method with the frame's line marked; null when the
     * frame's code isn't in this program.
     */
    String codeFor(String frameText, int maxLines) throws IOException;

    @Override
    void close();
}
