package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Policy;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.viewers.util.DefaultPolicy;

/**
 * Task T243: {@link ChildClassPath} starts a child JVM with a class path in an
 * argument file of the {@code java} launcher. A class path longer than the
 * 131,072 bytes that Linux takes for one argument or one environment string
 * of an {@code exec} reaches the child whole, also with the characters the
 * argument file escapes or quotes; the {@code CLASSPATH} variable stays out of
 * the child; and the folder of the argument file is gone once the child has
 * ended, also under the security manager the engine installs at the first case
 * a JVM opens, or at once when the child cannot start.
 */
class ChildClassPathTest {

    /** {@code MAX_ARG_STRLEN} of Linux: the most bytes of one argument or environment string. */
    private static final int LINUX_MAX_ARG_STRLEN = 131_072;

    /** The synthetic class path is padded up to at least these many bytes. */
    private static final int SYNTHETIC_BYTES = 200_000;

    private static final long CHILD_TIMEOUT_SECONDS = 120;
    private static final long DELETE_TIMEOUT_MILLIS = 30_000;

    @Test
    void aChildGetsWholeAClassPathLongerThanLinuxTakesForOneString(@TempDir Path tmp) throws Exception {
        String separator = File.separator;
        String base = tmp.resolve("synthetic").toString() + separator;
        List<String> entries = new ArrayList<>(List.of(System.getProperty("java.class.path"),
                base + "folder with spaces" + separator + "a b.jar",
                base + "double\"quote.jar",
                base + "single'quote.jar",
                base + "hash#mark.jar",
                base + "@at.jar",
                base + "tab\there.jar",
                base + "line\r\nbreak.jar",
                base + "back\\slash\\new\\table\\"));
        String accented = base + "a\u00e7\u00e3o.jar";
        boolean accentedIncluded = ChildClassPath.launcherCharset().newEncoder().canEncode(accented);
        if (accentedIncluded) {
            entries.add(accented);
        }
        int total = bytes(String.join(File.pathSeparator, entries));
        for (int padding = 0; total < SYNTHETIC_BYTES; padding++) {
            // long names: fewer entries for the child to canonicalize when it starts
            String entry = base + "padding" + separator + "entry-" + padding + "-" + "p".repeat(80) + ".jar";
            entries.add(entry);
            total += bytes(File.pathSeparator + entry);
        }
        String classPath = String.join(File.pathSeparator, entries);
        int classPathBytes = bytes(classPath);
        assertTrue(classPathBytes > LINUX_MAX_ARG_STRLEN, "the synthetic class path is too short: " + classPathBytes);

        List<String> lines = echo(tmp, classPath);
        System.out.println("T243 child class path: " + classPathBytes + " bytes in "
                + ChildClassPath.launcherCharset() + " (the class path of this JVM plus " + (entries.size() - 1)
                + " synthetic entries with spaces, quotes, #, @, a tab, a line break and backslashes"
                + (accentedIncluded ? ", accented letters too" : "") + ") received whole by the child ("
                + value(lines, Echo.LENGTH) + " characters, same SHA-256), without the CLASSPATH variable; "
                + "the argument folder was deleted once the child ended ("
                + (securityManagerInstalled() ? "under a security manager" : "no security manager") + ")");
    }

    /**
     * The engine installs a security manager at the first case a JVM opens
     * ({@code Configuration.loadConfigurables}); from then on, the threads of
     * the common fork-join pool, where the stages of {@code Process.onExit}
     * complete, have no permission to delete a file. The folder of the
     * argument file still goes once the child ended. When no case was opened
     * in this JVM yet, the test installs that security manager, with the
     * policy of the engine, for the time of the leg.
     */
    @Test
    @SuppressWarnings("removal")
    void theArgumentFolderAlsoGoesUnderTheSecurityManagerOfTheEngine(@TempDir Path tmp) throws Exception {
        Policy policy = Policy.getPolicy();
        boolean installed = false;
        if (!securityManagerInstalled()) {
            Policy.setPolicy(new DefaultPolicy());
            try {
                System.setSecurityManager(new SecurityManager());
                installed = true;
            } catch (UnsupportedOperationException e) {
                Policy.setPolicy(policy);
                assumeTrue(false, "this JVM does not allow a security manager (-Djava.security.manager=allow)");
            }
        }
        try {
            echo(tmp, System.getProperty("java.class.path"));
        } finally {
            if (installed) {
                System.setSecurityManager(null);
                Policy.setPolicy(policy);
            }
        }
        System.out.println("T243 child class path under the security manager of the engine ("
                + (installed ? "installed by the test" : "already installed in this JVM")
                + "): the argument folder was deleted once the child ended");
    }

    @Test
    void theArgumentLineEscapesWhatTheLauncherReadsInsideQuotes() {
        assertEquals("\"C:\\\\new\\\\table\\\\\"", ChildClassPath.quote("C:\\new\\table\\"),
                "backslashes, a trailing one too");
        assertEquals("\"a\\\"b\"", ChildClassPath.quote("a\"b"), "a double quote");
        assertEquals("\"a\\r\\nb\"", ChildClassPath.quote("a\r\nb"), "line breaks");
        assertEquals("\"a b\tc'd#e@f\"", ChildClassPath.quote("a b\tc'd#e@f"), "kept inside the quotes");
        assertEquals("-cp \"/x/a.jar:/y/b.jar\"" + System.lineSeparator(),
                ChildClassPath.argumentLine("/x/a.jar:/y/b.jar"));
    }

    @Test
    void aChildThatCannotStartLeavesNoArgumentFile(@TempDir Path tmp) throws IOException {
        Path argumentRoot = Files.createDirectory(tmp.resolve("arguments"));
        List<String> command = List.of(tmp.resolve("no-such-java").toString(), Echo.class.getName());
        ProcessBuilder builder = new ProcessBuilder(command);
        assertThrows(IOException.class, () -> ChildClassPath.start(builder, "a.jar", argumentRoot));
        assertEquals(List.of(), list(argumentRoot), "the folder of the argument file of a child that did not start");
        assertEquals(command, builder.command(), "the builder keeps its own command");
    }

    /**
     * Runs {@link Echo} with {@code classPath} through {@link ChildClassPath},
     * with a {@code CLASSPATH} variable in the environment of the builder,
     * checks that the child got that class path whole and no such variable,
     * and that the folder of the argument file is gone once the child ended.
     *
     * @return the output lines of the child
     */
    private static List<String> echo(Path tmp, String classPath) throws Exception {
        Path argumentRoot = Files.createDirectory(tmp.resolve("arguments"));
        Path output = tmp.resolve("echo.txt");
        List<String> command = List.of(java(), "-Xmx64m", Echo.class.getName());
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(output.toFile());
        // an inherited variable must not reach the child
        builder.environment().put("CLASSPATH", "not-the-class-path-of-the-child");
        Process child = ChildClassPath.start(builder, classPath, argumentRoot);
        assertEquals(command, builder.command(), "the builder keeps its own command");
        if (!child.waitFor(CHILD_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            child.waitFor(30, TimeUnit.SECONDS);
            throw new AssertionError("the child did not end in " + CHILD_TIMEOUT_SECONDS + " s: " + read(output));
        }
        // the protocol lines are ASCII; whatever else the JVM printed must not fail the read
        List<String> lines = Files.readAllLines(output, StandardCharsets.ISO_8859_1);
        assertEquals(0, child.exitValue(), "the child failed: " + lines);
        assertEquals(Integer.toString(classPath.length()), value(lines, Echo.LENGTH),
                "length of the java.class.path of the child");
        assertEquals(sha256(classPath), value(lines, Echo.SHA256), "content of the java.class.path of the child");
        assertEquals("absent", value(lines, Echo.VARIABLE), "the CLASSPATH variable in the child");

        long deadline = System.currentTimeMillis() + DELETE_TIMEOUT_MILLIS;
        while (!list(argumentRoot).isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
        }
        assertEquals(List.of(), list(argumentRoot), "the folder of the argument file of an ended child");
        return lines;
    }

    @SuppressWarnings("removal")
    private static boolean securityManagerInstalled() {
        return System.getSecurityManager() != null;
    }

    private static String java() {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", exe).toString();
    }

    private static int bytes(String classPath) {
        return classPath.getBytes(ChildClassPath.launcherCharset()).length;
    }

    private static String sha256(String text) throws NoSuchAlgorithmException {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String value(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).map(line -> line.substring(prefix.length()))
                .findFirst().orElseThrow(() -> new AssertionError("no " + prefix.trim() + " line: " + lines));
    }

    private static List<Path> list(Path folder) throws IOException {
        try (Stream<Path> children = Files.list(folder)) {
            return children.toList();
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            return "(no output: " + e + ")";
        }
    }

    /**
     * Main class of the child: prints the length and the SHA-256 of its
     * {@code java.class.path} and whether it has a {@code CLASSPATH} variable.
     * It refers to nothing outside the JDK, so it runs from the class path
     * of this JVM alone.
     */
    static final class Echo {

        static final String LENGTH = "T243-CLASSPATH-LENGTH ";
        static final String SHA256 = "T243-CLASSPATH-SHA256 ";
        static final String VARIABLE = "T243-CLASSPATH-VARIABLE ";

        public static void main(String[] args) throws NoSuchAlgorithmException {
            String classPath = System.getProperty("java.class.path", "");
            System.out.println(LENGTH + classPath.length());
            System.out.println(SHA256 + HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(classPath.getBytes(StandardCharsets.UTF_8))));
            System.out.println(VARIABLE + (System.getenv("CLASSPATH") == null ? "absent" : "present"));
        }
    }
}
