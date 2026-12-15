package iped.rcp.tests.parity;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs the {@code main} method of a test class in a child JVM, with the class
 * path of this JVM (in an argument file of the {@code java} launcher,
 * {@link ChildClassPath}, task T243) and the launch flags of the surefire
 * {@code argLine} of this module, within a hard time bound (the export tests
 * of task T115).
 *
 * <p>
 * The tests of this module share one JVM, and the engine configuration of a
 * JVM is the one of the first case it opens (iped-rcp/CLAUDE.md §4.3). Its
 * {@code appRoot} also gives the class path of the out-of-process
 * {@code SleuthkitServer} that reads the content of the items of a TSK image
 * ({@code appRoot/lib/*}). In the full suite that first case is the temporary
 * case of {@code NearLiveProcessingTest}, deleted when it ends: a later read of
 * item content starts the server from the deleted folder, the server dies
 * before it signals, and {@code SleuthkitClient.start} waits for it forever. A
 * child JVM opens only the case of its test, and a child that does not end in
 * time is killed together with the processes it started (the Sleuthkit servers
 * among them), so the suite fails instead of hanging.
 */
final class ChildJvm {

    private ChildJvm() {
    }

    /**
     * Runs {@code mainClass} with {@code args} and returns its output lines
     * (standard output and standard error).
     *
     * @throws AssertionError when the child does not end within
     *                        {@code timeout} (it is killed, with its
     *                        descendants) or ends with a status other than 0
     */
    static List<String> run(Class<?> mainClass, Duration timeout, String... args)
            throws IOException, InterruptedException {
        return run(mainClass, timeout, Map.of(), args);
    }

    /**
     * Runs {@code mainClass} with {@code args} and the variables of
     * {@code environment} added to the environment of this JVM, and returns its
     * output lines (standard output and standard error).
     *
     * @throws AssertionError when the child does not end within
     *                        {@code timeout} (it is killed, with its
     *                        descendants) or ends with a status other than 0
     */
    static List<String> run(Class<?> mainClass, Duration timeout, Map<String, String> environment, String... args)
            throws IOException, InterruptedException {
        return run(mainClass, timeout, environment, List.of(), args);
    }

    /**
     * Runs {@code mainClass} with {@code args}, the variables of
     * {@code environment} added to the environment of this JVM and
     * {@code jvmOptions} after the launch flags (a {@code -Duser.timezone} of
     * the legacy time chart oracle, task T140), and returns its output lines
     * (standard output and standard error).
     *
     * @throws AssertionError when the child does not end within
     *                        {@code timeout} (it is killed, with its
     *                        descendants) or ends with a status other than 0
     */
    static List<String> run(Class<?> mainClass, Duration timeout, Map<String, String> environment,
            List<String> jvmOptions, String... args) throws IOException, InterruptedException {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                "-Xmx2g",
                "-Djava.security.manager=allow",
                "-Dfile.encoding=UTF-8",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.math=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
                // the patched PNG reader of the engine reaches into java.desktop
                // internals: without these exports ImageIO reads no PNG (the PNG
                // icons of the legacy Swing panels of FacetPanelParityTest, task
                // T109; the PNG references of the similarity searches, task T107)
                "--add-exports=java.desktop/com.sun.imageio.plugins.common=ALL-UNNAMED",
                "--add-exports=java.desktop/sun.awt.image=ALL-UNNAMED"));
        command.addAll(jvmOptions);
        command.add(mainClass.getName());
        command.addAll(List.of(args));

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(environment);
        builder.redirectErrorStream(true);
        // the class path goes in an argument file of the java launcher (T243):
        // it overflows the Windows command line (error=206), and once this JVM
        // has opened three cases it is longer than Linux takes for one argument
        // or environment string (E2BIG), so neither -cp nor CLASSPATH would do
        Process process = ChildClassPath.start(builder);
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    lines.add(line);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, mainClass.getSimpleName() + " output");
        reader.setDaemon(true);
        reader.start();
        if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            // the processes the child started (Sleuthkit servers) would outlive it
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(30, TimeUnit.SECONDS);
            throw new AssertionError(mainClass.getSimpleName() + " did not end in " + timeout.toMinutes()
                    + " min and was killed with its child processes:\n" + String.join("\n", new ArrayList<>(lines)));
        }
        reader.join(TimeUnit.SECONDS.toMillis(30));
        List<String> output = new ArrayList<>(lines);
        int exit = process.exitValue();
        if (exit != 0) {
            throw new AssertionError(mainClass.getSimpleName() + " failed (exit " + exit + "):\n"
                    + String.join("\n", output));
        }
        return output;
    }
}
