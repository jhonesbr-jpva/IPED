package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ClassRefs;
import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ScannedClass;

/**
 * T148 (Principle IV, finding C4): the production code of the RCP logs through
 * SLF4J and never writes on the console — no {@code printStackTrace()} (any
 * overload, through any exception type) and no {@code System.out} or
 * {@code System.err}. The constitution allows them only in the CLI bootstrap,
 * which is not RCP code.
 *
 * <p>
 * Reads the same production classes as the toolkit guard
 * ({@link RcpToolkitFreeBytecodeTest#rcpClasses()}: the {@code iped.rcp.*}
 * bundles, the {@code iped.rcp.progress} jar and the drop-in sample) and looks
 * for the member references in their constant pools, so a call in any form
 * (a lambda, a method reference, a nested class) is found.
 */
class RcpConsoleOutputFreeTest {

    @Test
    void productionClassesNeverWriteOnTheConsole() throws IOException {
        List<ScannedClass> classes = RcpToolkitFreeBytecodeTest.rcpClasses();
        TreeSet<String> offenders = new TreeSet<>();
        for (ScannedClass scanned : classes) {
            ClassRefs refs = scanned.refs();
            for (String member : refs.members()) {
                if (writesOnTheConsole(member)) {
                    offenders.add(refs.name() + " [" + scanned.module() + "] -> " + member);
                }
            }
        }
        assertTrue(classes.size() > 100, "the scan must read the RCP production classes: " + classes.size());
        assertEquals(List.of(), List.copyOf(offenders),
                "log through SLF4J instead (constitution, Principle IV): " + offenders);
    }

    @Test
    void theCheckFindsEveryFormOfConsoleOutput() {
        assertTrue(writesOnTheConsole("java/lang/Throwable#printStackTrace()V"));
        assertTrue(writesOnTheConsole("java/io/IOException#printStackTrace()V"), "through a subclass");
        assertTrue(writesOnTheConsole("java/lang/Exception#printStackTrace(Ljava/io/PrintStream;)V"));
        assertTrue(writesOnTheConsole("java/lang/System#out:Ljava/io/PrintStream;"));
        assertTrue(writesOnTheConsole("java/lang/System#err:Ljava/io/PrintStream;"));
        assertTrue(!writesOnTheConsole("org/slf4j/Logger#warn(Ljava/lang/String;Ljava/lang/Throwable;)V"));
        assertTrue(!writesOnTheConsole("java/lang/System#getProperty(Ljava/lang/String;)Ljava/lang/String;"));
    }

    /** A method reference to {@code printStackTrace} or a field reference to {@code System.out/err}. */
    static boolean writesOnTheConsole(String member) {
        return member.contains("#printStackTrace(") || member.startsWith("java/lang/System#out:")
                || member.startsWith("java/lang/System#err:");
    }
}
