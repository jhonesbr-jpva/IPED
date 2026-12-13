package iped.rcp.tests.parity;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Starts a child JVM with a class path given in an argument file of the JDK
 * launcher ({@code java @<file>}), by default the class path of this JVM (task
 * T243). Every launcher of this module that starts a plain JVM with the class
 * path of the surefire JVM ({@link ChildJvm} and the tests that build their
 * own command) starts it through {@link #start(ProcessBuilder)}.
 *
 * <p>
 * That class path fits neither one command-line argument nor one environment
 * variable on every system. It overflows the Windows command line from the
 * start ({@code error=206}). The launchers then passed it in the
 * {@code CLASSPATH} environment variable, which Windows does not limit, but
 * {@code CaseSessionService.open} appends to {@code java.class.path} the jars
 * of {@code <case>/iped/lib} of every case the JVM opens (about 350 a case):
 * once the shared JVM of the full suite has opened its third case, the
 * property is longer than 131,072 bytes, the most Linux takes for one argument
 * or one environment string of an {@code exec} ({@code MAX_ARG_STRLEN}), and
 * every child started after that failed with
 * {@code error: 7 (Argument list too long)}. A {@code -cp} argument has the
 * same limit on Linux; an argument file has none on either system.
 *
 * <p>
 * The file holds one line, {@code -cp "<class path>"}, with the backslashes
 * and the double quotes of the class path escaped as the launcher reads a
 * quoted argument (and line breaks written as {@code \n} and {@code \r}), in
 * the encoding in which the launcher hands its arguments and the
 * {@code CLASSPATH} variable to the JVM ({@code sun.jnu.encoding}): the child
 * gets the same {@code java.class.path} the variable gave it. Each child gets
 * its own folder ({@value #FOLDER_PREFIX}{@code <n>} in
 * {@code java.io.tmpdir}), deleted once the child has ended, else when this
 * JVM exits. The {@code CLASSPATH} variable is taken out of the environment of
 * the child, so the argument file is its only class path.
 *
 * <p>
 * Task T239: outside Windows, the class path of this JVM is followed by the
 * Sleuthkit jar of {@code tskJarPath} of the case copy ({@link TskJarOfCase}),
 * as the legacy {@code Bootstrap} appends it to the class path of the JVM of
 * the Swing UI: the child finds the native library of the Sleuthkit there,
 * whatever {@code org.sleuthkit:sleuthkit} jar the local Maven repository
 * holds.
 */
public final class ChildClassPath {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChildClassPath.class);

    /** Name prefix of the folder of the argument file of each child, in {@code java.io.tmpdir}. */
    public static final String FOLDER_PREFIX = "iped-rcp-child-cp-";

    /** Name of the argument file in its folder. */
    static final String FILE_NAME = "classpath.args";

    /** The environment variable the launchers used before task T243. */
    private static final String CLASSPATH_VARIABLE = "CLASSPATH";

    private ChildClassPath() {
    }

    /**
     * Starts {@code builder} with the class path of this JVM
     * ({@code java.class.path}, followed outside Windows by the Sleuthkit jar
     * of {@code tskJarPath} of the case copy, task T239) in an argument file
     * of the {@code java} launcher.
     *
     * @param builder a builder whose command starts with the {@code java}
     *                launcher and sets no class path itself; it is started
     *                with the argument file right after the launcher and
     *                without the {@code CLASSPATH} variable, and it keeps its
     *                own command
     * @return the started child
     * @throws IOException when the argument file cannot be written (for a
     *                     class path that the encoding of the launcher cannot
     *                     represent too) or the child cannot be started
     */
    public static Process start(ProcessBuilder builder) throws IOException {
        return start(builder, TskJarOfCase.childClassPath(System.getProperty("java.class.path", "")),
                Path.of(System.getProperty("java.io.tmpdir")));
    }

    /**
     * Starts {@code builder} with {@code classPath} in an argument file, in a
     * new folder of {@code tempRoot} that is deleted once the child has ended
     * (at once when it cannot be started).
     */
    static Process start(ProcessBuilder builder, String classPath, Path tempRoot) throws IOException {
        List<String> command = new ArrayList<>(builder.command());
        if (command.isEmpty()) {
            throw new IllegalArgumentException("the command has no java launcher");
        }
        Path folder = Files.createTempDirectory(tempRoot, FOLDER_PREFIX).toAbsolutePath();
        Path file = folder.resolve(FILE_NAME);
        // for a child that outlives this JVM, or a file that could not be
        // deleted when the child ended; registered first, the folder goes last
        folder.toFile().deleteOnExit();
        file.toFile().deleteOnExit();
        try {
            Files.writeString(file, argumentLine(classPath), launcherCharset());
            List<String> withArgumentFile = new ArrayList<>(command.size() + 1);
            withArgumentFile.add(command.get(0));
            withArgumentFile.add("@" + file);
            withArgumentFile.addAll(command.subList(1, command.size()));
            builder.command(withArgumentFile);
            // Windows takes the variable in any case
            builder.environment().keySet().removeIf(CLASSPATH_VARIABLE::equalsIgnoreCase);
            Process process = builder.start();
            // not a stage of Process.onExit: those complete in threads of the
            // common fork-join pool, which have no permission to delete files
            // once the engine installed its security manager (at the first case
            // a JVM opens, Configuration.loadConfigurables); a thread started
            // here has the permissions of the thread that wrote the file
            Thread cleanup = new Thread(() -> deleteOnceEnded(process, folder, file),
                    "class path argument file of child " + process.pid());
            cleanup.setDaemon(true);
            cleanup.start();
            return process;
        } catch (IOException | RuntimeException e) {
            delete(folder, file);
            throw e;
        } finally {
            builder.command(command);
        }
    }

    /**
     * The line of the argument file that gives {@code classPath} to the
     * launcher: {@code -cp} and the quoted class path, ended by a line break.
     */
    static String argumentLine(String classPath) {
        return "-cp " + quote(classPath) + System.lineSeparator();
    }

    /**
     * {@code value} as one quoted argument of an argument file of the
     * {@code java} launcher, which reads a backslash inside quotes as an
     * escape ({@code \n}, {@code \r}, {@code \t} and {@code \f} as the control
     * characters, any other character as itself) and ends the argument at a
     * raw line break: backslashes and double quotes are escaped, and line
     * breaks written as {@code \n} and {@code \r}. Spaces, tabs, single quotes
     * and {@code #} stay as they are inside the quotes.
     */
    static String quote(String value) {
        StringBuilder quoted = new StringBuilder(value.length() + value.length() / 16 + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> quoted.append("\\\\");
                case '"' -> quoted.append("\\\"");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                default -> quoted.append(c);
            }
        }
        return quoted.append('"').toString();
    }

    /**
     * The encoding of the argument file: the launcher hands the bytes of its
     * arguments to the JVM unchanged, and the JVM decodes them, as it decodes
     * the {@code CLASSPATH} variable, in {@code sun.jnu.encoding} (the ANSI
     * code page on Windows, the encoding of the locale on Linux).
     */
    static Charset launcherCharset() {
        for (String property : List.of("sun.jnu.encoding", "native.encoding")) {
            String name = System.getProperty(property);
            if (name != null && !name.isBlank()) {
                try {
                    return Charset.forName(name);
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("The encoding {} of {} is not supported here", name, property, e);
                }
            }
        }
        return StandardCharsets.UTF_8;
    }

    /** Waits for {@code process} to end, then deletes its argument file and the folder of the file. */
    private static void deleteOnceEnded(Process process, Path folder, Path file) {
        try {
            process.waitFor();
        } catch (InterruptedException e) {
            // nobody interrupts this thread; if it happens, the exit of this JVM deletes them
            Thread.currentThread().interrupt();
            return;
        }
        delete(folder, file);
    }

    /** Deletes the argument file of a child and its folder, else leaves them for the exit of this JVM. */
    private static void delete(Path folder, Path file) {
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(folder);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("The class path argument file {} stays until this JVM exits", file, e);
        }
    }
}
