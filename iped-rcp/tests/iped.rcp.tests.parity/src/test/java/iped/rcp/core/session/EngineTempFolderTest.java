package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Policy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.rcp.tests.parity.ChildClassPath;
import iped.viewers.util.DefaultPolicy;

/**
 * T156 (inventory CI-03): the helper process that deletes the engine
 * temporary folder of the UI once the UI process ended
 * ({@link EngineTempFolder}, {@link TempFolderReaper}). It waits for the
 * process it is given, deletes that folder as the legacy
 * {@code Bootstrap.cleanTempFolder} does (everything but an {@code index}
 * subfolder, then the folder unless that subfolder is there), deletes the
 * folder its own class was copied to, and leaves every other folder alone,
 * also one named as the engine names its folders. The folder of a JVM that
 * opened a case is {@code EngineTempFolderExitTest}.
 *
 * <p>
 * T241: the helper also starts when the folder that holds the engine folder
 * has the class path separator of the system in its path (on Linux, the
 * {@code indexTemp} of a case processed on Windows), and a helper that ends
 * while the process it waits for still runs is logged as a WARN, with its exit
 * code and the folder that stays.
 *
 * <p>
 * T229: a run folder a launcher of the fork gave the JVM of the UI is handed
 * over by its path ({@link EngineTempFolder#deleteAfterExit(Path)}), once per
 * folder, only when it is named as the engine names its folders; the boot of
 * the UI finds it by {@code iped.runTempDir} and {@code java.io.tmpdir}
 * ({@link EngineTempFolder#runFolderOfTheLauncher()}).
 *
 * <p>
 * T095: the processes recorded in a subfolder of the folder (the office of the
 * Office viewer) that outlive a UI that was killed are stopped by the helper,
 * with their descendants, before it deletes the folder; a process that got the
 * pid of a recorded one is not ({@link EngineTempFolder#recordProcesses},
 * {@link TempFolderReaper#stopRecordedProcesses}).
 */
class EngineTempFolderTest {

    /** How long a leg waits for the warning of a helper that ended first (T241). */
    private static final long WARN_TIMEOUT_MILLIS = 30_000;

    private Path base;

    @BeforeEach
    void createBase() throws IOException {
        base = Files.createTempDirectory("t156-engine-temp");
    }

    @AfterEach
    void deleteBase() {
        if (base != null) {
            TempFolderReaper.deleteTree(base);
        }
    }

    @Test
    void onlyFoldersNamedAsTheEngineNamesThemAreEngineFolders() throws IOException {
        for (String name : List.of("iped-temp123", "iped-temp-4567890123456789", "iped-temp0")) {
            assertTrue(EngineTempFolder.isEngineTempFolder(Files.createDirectory(base.resolve(name))), name);
        }
        for (String name : List.of("iped-temp", "iped-tempx", "iped-temp12a", "temp123", "iped-temp--1")) {
            assertFalse(EngineTempFolder.isEngineTempFolder(Files.createDirectory(base.resolve(name))), name);
        }
        Path file = Files.writeString(base.resolve("iped-temp99"), "a file", StandardCharsets.UTF_8);
        assertFalse(EngineTempFolder.isEngineTempFolder(file), "a file is no folder");
        assertFalse(EngineTempFolder.isEngineTempFolder(base.resolve("iped-temp77")), "a folder that is not there");
    }

    @Test
    void theHelperRefusesAFolderNotNamedAsTheEngineNamesIt() throws IOException {
        Path other = Files.createDirectory(base.resolve("not-an-engine-folder"));
        assertThrows(IOException.class, () -> EngineTempFolder.startReaper(ProcessHandle.current().pid(), other));
        assertTrue(Files.isDirectory(other));
        try (Stream<Path> left = Files.list(base)) {
            assertEquals(List.of(other), left.toList(), "no folder of the helper is left behind");
        }
    }

    @Test
    void theFolderGoesOnceTheProcessEndedAndNothingElse() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp4242"));
        Files.createDirectories(folder.resolve("tsk-server-1/nested"));
        Files.writeString(folder.resolve("tsk-server-1/nested/lib.dll"), "library", StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("pipe-0"), "pipe", StandardCharsets.UTF_8);
        Path readOnly = Files.writeString(folder.resolve("read-only.txt"), "read only", StandardCharsets.UTF_8);
        readOnly.toFile().setReadOnly();
        Path decoy = Files.createDirectory(base.resolve("iped-temp4343"));
        Files.writeString(decoy.resolve("other.dll"), "another process", StandardCharsets.UTF_8);

        Process watched = sleeper(4_000);
        try {
            Process helper = EngineTempFolder.startReaper(watched.pid(), folder);
            Thread.sleep(1_000);
            if (watched.isAlive()) {
                assertTrue(Files.isDirectory(folder), "the folder stays while the process runs");
                assertTrue(helper.isAlive(), "the helper waits for the process");
            }
            assertTrue(watched.waitFor(60, TimeUnit.SECONDS), "the watched process ends");
            assertTrue(helper.waitFor(90, TimeUnit.SECONDS), "the helper ends once it deleted the folder");
            assertEquals(0, helper.exitValue(), "the helper deleted the folder");
        } finally {
            watched.destroyForcibly();
        }
        assertFalse(Files.exists(folder), "the folder of the ended process is gone");
        assertTrue(Files.exists(decoy.resolve("other.dll")), "another engine folder is left alone");
        try (Stream<Path> left = Files.list(base)) {
            assertEquals(List.of(decoy), left.toList(), "the folder of the helper class is gone too");
        }
    }

    @Test
    void anIndexSubfolderStaysAsInTheLegacyCleanUp() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp5151"));
        Files.createDirectories(folder.resolve("index"));
        Files.writeString(folder.resolve("index/segments_1"), "index", StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("sqlite.dll"), "library", StandardCharsets.UTF_8);

        assertTrue(TempFolderReaper.deleteWithRetries(folder, 0), "nothing else is left");
        assertTrue(Files.exists(folder.resolve("index/segments_1")), "the temporary index is kept");
        assertFalse(Files.exists(folder.resolve("sqlite.dll")));

        // a process that already ended: the helper deletes at once
        Process ended = sleeper(0);
        assertTrue(ended.waitFor(60, TimeUnit.SECONDS));
        Files.writeString(folder.resolve("late.txt"), "late", StandardCharsets.UTF_8);
        Process helper = EngineTempFolder.startReaper(ended.pid(), folder);
        assertTrue(helper.waitFor(90, TimeUnit.SECONDS));
        assertEquals(0, helper.exitValue());
        assertTrue(Files.exists(folder.resolve("index/segments_1")));
        assertFalse(Files.exists(folder.resolve("late.txt")));
    }

    @Test
    void aFolderThatIsGoneIsDeleted() {
        assertTrue(TempFolderReaper.deleteFolder(base.resolve("iped-temp6161")));
    }

    /**
     * T229: the run folder of a launcher is the {@code java.io.tmpdir} of the
     * JVM when {@code iped.runTempDir} is set and the folder is named as the
     * engine names its folders and exists, as {@code LocalConfig} adopts it.
     */
    @Test
    void theRunFolderOfALauncherIsTheTemporaryFolderOfTheJvmNamedAsTheEngineNamesIt() throws IOException {
        Path folder = Files.createDirectory(base.resolve("iped-temp-9876543210"));
        Path other = Files.createDirectory(base.resolve("not a run folder"));
        assertEquals(Optional.of(folder.toAbsolutePath().normalize()),
                EngineTempFolder.runFolderOf("indexTemp", folder.toString()));
        assertEquals(Optional.of(folder.toAbsolutePath().normalize()), EngineTempFolder.runFolderOf("base",
                folder.toString() + File.separator + "." + File.separator));
        assertEquals(Optional.empty(), EngineTempFolder.runFolderOf(null, folder.toString()), "no iped.runTempDir");
        assertEquals(Optional.empty(), EngineTempFolder.runFolderOf("indexTemp", other.toString()));
        assertEquals(Optional.empty(), EngineTempFolder.runFolderOf("indexTemp", base.resolve("iped-temp1").toString()),
                "a folder that is not there");
        assertEquals(Optional.empty(), EngineTempFolder.runFolderOf("indexTemp", null));
        assertEquals(Optional.empty(), EngineTempFolder.runFolderOf("indexTemp", " "));
        // the JVM of the tests was not started by a launcher of the fork
        assertEquals(Optional.empty(), EngineTempFolder.runFolderOfTheLauncher());
    }

    /**
     * T229: in a JVM, {@link EngineTempFolder#deleteAfterExit(Path)} starts the
     * helper for a folder named as the engine names its folders, once (a
     * second call returns it without another helper: one folder of a helper
     * class), refuses another folder, and the folder goes once the JVM ended;
     * another engine folder and the refused one stay. The boot of the UI hands
     * the folder of the launcher over the same way.
     */
    @Test
    void aRunFolderHandedOverByItsPathGoesOnceTheJvmEnded() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp2929"));
        Files.writeString(folder.resolve("apache-tika-1.tmp"), "tika", StandardCharsets.UTF_8);
        Path launcherFolder = Files.createDirectory(base.resolve("iped-temp3030"));
        Path refused = Files.createDirectory(base.resolve("refused"));
        Path decoy = Files.createDirectory(base.resolve("iped-temp3131"));

        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows") ? "java.exe"
                : "java";
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                "-Xmx64m", "-Diped.runTempDir=indexTemp", "-Djava.io.tmpdir=" + launcherFolder,
                HandOverChild.class.getName(), folder.toString(), refused.toString());
        builder.redirectErrorStream(true);
        File output = base.resolve("child.txt").toFile();
        builder.redirectOutput(output);
        Process child = ChildClassPath.start(builder);
        assertTrue(child.waitFor(120, TimeUnit.SECONDS), "the child ends");
        List<String> lines = Files.readAllLines(output.toPath(), StandardCharsets.UTF_8);
        assertEquals(0, child.exitValue(), lines.toString());
        String path = folder.toAbsolutePath().normalize().toString();
        assertTrue(lines.contains("first=" + path), lines.toString());
        assertTrue(lines.contains("second=" + path), lines.toString());
        assertTrue(lines.contains("refused="), lines.toString());
        assertTrue(lines.contains("launcher=" + launcherFolder.toAbsolutePath().normalize()), lines.toString());
        assertTrue(lines.contains("helpers=2"), "one helper per folder: " + lines);

        long deadline = System.currentTimeMillis() + 90_000;
        while ((Files.exists(folder) || Files.exists(launcherFolder) || !reaperFolders().isEmpty())
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
        }
        assertFalse(Files.exists(folder), "the folder goes once the JVM ended");
        assertFalse(Files.exists(launcherFolder), "the folder of the launcher goes once the JVM ended");
        assertEquals(List.of(), reaperFolders(), "the folders of the helper classes go too");
        assertTrue(Files.isDirectory(refused), "a folder not named as the engine names them stays");
        assertTrue(Files.isDirectory(decoy), "another engine folder stays");
    }

    private List<Path> reaperFolders() throws IOException {
        try (Stream<Path> children = Files.list(base)) {
            return children.filter(path -> path.getFileName().toString().startsWith(EngineTempFolder.REAPER_DIR_PREFIX))
                    .toList();
        }
    }

    /**
     * Main class of {@link #aRunFolderHandedOverByItsPathGoesOnceTheJvmEnded}:
     * hands {@code args[0]} over twice, {@code args[1]} once, and the folder of
     * the launcher of its command line, and prints the results and the number
     * of folders of helper classes next to them.
     */
    static final class HandOverChild {

        public static void main(String[] args) throws IOException {
            Path folder = Path.of(args[0]);
            System.out.println("first=" + EngineTempFolder.deleteAfterExit(folder).map(Path::toString).orElse(""));
            System.out.println("second=" + EngineTempFolder.deleteAfterExit(folder).map(Path::toString).orElse(""));
            System.out.println(
                    "refused=" + EngineTempFolder.deleteAfterExit(Path.of(args[1])).map(Path::toString).orElse(""));
            System.out.println("launcher="
                    + EngineTempFolder.deleteRunFolderOfTheLauncherAfterExit().map(Path::toString).orElse(""));
            System.out.println("launcherAgain="
                    + EngineTempFolder.deleteRunFolderOfTheLauncherAfterExit().map(Path::toString).orElse(""));
            try (Stream<Path> children = Files.list(folder.getParent())) {
                System.out.println("helpers=" + children
                        .filter(path -> path.getFileName().toString().startsWith(EngineTempFolder.REAPER_DIR_PREFIX))
                        .count());
            }
        }
    }

    /**
     * T241: the folder that holds the engine folder has the class path
     * separator of the system in its path. On Linux that is the name the
     * engine gives the {@code indexTemp} of a case processed on Windows
     * ({@code C:\iped\temp}, a folder relative to the working folder of the
     * UI there); on Windows a {@code ;}, legal in a folder name. Before T241
     * the class path of the helper was the absolute path of the folder of its
     * class, split at that separator: the helper could not load its class and
     * ended at once (exit code 1), and both folders stayed. Now it waits for
     * the process, deletes the folder and the folder of its class, and leaves
     * another engine folder alone; and no warning is logged, for it ended
     * after the process.
     */
    @Test
    void theHelperAlsoRunsWhenThePathOfTheBaseFolderHasTheClassPathSeparator() throws Exception {
        String name = nameWithTheClassPathSeparator();
        assertTrue(name.indexOf(File.pathSeparatorChar) >= 0, name);
        Path separatorBase = Files.createDirectory(base.resolve(name));
        Path folder = Files.createDirectory(separatorBase.resolve("iped-temp7171"));
        Files.createDirectories(folder.resolve("tsk-server-2"));
        Files.writeString(folder.resolve("tsk-server-2/lib.so"), "library", StandardCharsets.UTF_8);
        Path decoy = Files.createDirectory(separatorBase.resolve("iped-temp7272"));

        try (WarnCapture warnings = new WarnCapture()) {
            Process watched = sleeper(3_000);
            int exitCode;
            try {
                Process helper = EngineTempFolder.startReaper(watched.pid(), folder);
                assertTrue(watched.waitFor(60, TimeUnit.SECONDS), "the watched process ends");
                assertTrue(helper.waitFor(90, TimeUnit.SECONDS), "the helper ends once it deleted the folder");
                exitCode = helper.exitValue();
                awaitWatcher(helper);
            } finally {
                watched.destroyForcibly();
            }
            assertEquals(0, exitCode, "the helper did not delete the folder under " + separatorBase
                    + " (exit code 1: it could not load its class, the class path split at the separator)");
            assertFalse(Files.exists(folder), "the folder of the ended process is gone");
            try (Stream<Path> left = Files.list(separatorBase)) {
                assertEquals(List.of(decoy), left.toList(),
                        "the folder of the helper class is gone too, another engine folder stays");
            }
            assertEquals(List.of(), warnings.warnings(), "no warning: the helper ended after the process");
            System.out.println("T241 helper under a base folder with the class path separator '"
                    + File.pathSeparatorChar + "' (" + separatorBase + "): exit code 0, the folder and the folder "
                    + "of the helper class deleted once the process ended, another engine folder left alone");
        }
    }

    /**
     * T241: a helper that ends while the process it waits for still runs
     * (here killed; in the defect of T241 it could not load its class) leaves
     * the folder to nobody, and is logged as a WARN with its exit code and the
     * folder that stays. Also under the security manager the engine installs
     * at the first case a JVM opens, in which the threads of the common
     * fork-join pool, where the stages of {@code Process.onExit} complete,
     * have no permission (T243): when no case was opened in this JVM yet, the
     * leg installs it, with the policy of the engine, for its time.
     */
    @Test
    @SuppressWarnings("removal")
    void aHelperThatEndsWhileTheProcessRunsIsAWarningWithItsExitCodeAndTheFolder() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp8181"));
        Files.writeString(folder.resolve("in-use.txt"), "in use", StandardCharsets.UTF_8);
        Policy policy = Policy.getPolicy();
        boolean installed = false;
        if (System.getSecurityManager() == null) {
            Policy.setPolicy(new DefaultPolicy());
            try {
                System.setSecurityManager(new SecurityManager());
                installed = true;
            } catch (UnsupportedOperationException e) {
                // the leg runs without it (-Djava.security.manager=allow missing)
                Policy.setPolicy(policy);
            }
        }
        boolean underSecurityManager = System.getSecurityManager() != null;
        Process watched = null;
        try (WarnCapture warnings = new WarnCapture()) {
            watched = sleeper(300_000);
            Process helper = EngineTempFolder.startReaper(watched.pid(), folder);
            helper.destroyForcibly();
            assertTrue(helper.waitFor(60, TimeUnit.SECONDS), "the helper ends once killed");
            int exitCode = helper.exitValue();
            awaitWatcher(helper);
            List<String> logged = warnings.awaitWarnings(1, WARN_TIMEOUT_MILLIS);
            assertEquals(1, logged.size(), "one warning for the helper that ended first: " + logged);
            String warning = logged.get(0);
            assertTrue(warning.contains("exit code " + exitCode), "the exit code " + exitCode + ": " + warning);
            assertTrue(warning.contains(folder.toString()), "the folder that stays: " + warning);
            assertTrue(watched.isAlive(), "the process still runs");
            assertTrue(Files.isDirectory(folder), "the folder stays");
            System.out.println("T241 helper killed while the process runs ("
                    + (underSecurityManager ? "under the security manager of the engine" : "no security manager")
                    + "): " + warning);
        } finally {
            if (watched != null) {
                watched.destroyForcibly();
            }
            if (installed) {
                System.setSecurityManager(null);
                Policy.setPolicy(policy);
            }
        }
    }

    /**
     * T095: a kill of the UI process alone runs neither its exit nor its
     * shutdown hooks, so the office it started goes on and keeps the files of
     * its folder in use. The helper stops the process recorded there and its
     * descendants (as the launcher of the office, which starts the program),
     * and the folder goes. While the UI runs, nothing is stopped.
     */
    @Test
    void theRecordedProcessesThatOutliveAKilledUiAreStoppedAndTheFolderGoes() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp9393"));
        Path office = Files.createDirectory(folder.resolve("office-0a1b2c3d"));
        Path held = office.resolve("held.bin");
        Process ui = sleeper(300_000);
        Process launcher = null;
        List<ProcessHandle> started = new ArrayList<>();
        try {
            launcher = office(held);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (!(Files.exists(held) && Files.size(held) == 1) && System.nanoTime() - deadline < 0) {
                Thread.sleep(100);
            }
            assertTrue(Files.exists(held), "the program of the office holds a file of the folder");
            started.add(launcher.toHandle());
            started.addAll(launcher.descendants().toList());
            assertTrue(started.size() > 1, "the launcher started the program");
            EngineTempFolder.recordProcesses(office, List.of(launcher.toHandle()));

            Process helper = EngineTempFolder.startReaper(ui.pid(), folder);
            Thread.sleep(1_000);
            assertTrue(helper.isAlive(), "the helper waits for the UI");
            assertTrue(launcher.isAlive(), "the office is not stopped while the UI runs");
            assertTrue(Files.exists(held), "the folder stays while the UI runs");

            ui.destroyForcibly();
            assertTrue(helper.waitFor(90, TimeUnit.SECONDS), "the helper ends");
            assertEquals(0, helper.exitValue(), "the helper deleted the folder: " + folder);
            assertEquals(List.of(), started.stream().filter(ProcessHandle::isAlive).map(ProcessHandle::pid).toList(),
                    "processes of the office alive after the helper ended");
            assertFalse(Files.exists(folder), "the folder of the killed UI is gone");
        } finally {
            ui.destroyForcibly();
            if (launcher != null) {
                launcher.descendants().forEach(ProcessHandle::destroyForcibly);
                launcher.destroyForcibly();
            }
            started.forEach(ProcessHandle::destroyForcibly);
            // the folder of the test is only deleted once they let go of its files
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (started.stream().anyMatch(ProcessHandle::isAlive) && System.nanoTime() - end < 0) {
                Thread.sleep(100);
            }
        }
    }

    /**
     * T095: a recorded process is the one with the recorded pid and the
     * recorded start, in the record of a direct subfolder. A process that got
     * the pid of one that ended, a line that is no record (one cut by the end
     * of the UI) and a record anywhere else stop nothing; a process that ended
     * is nothing to stop.
     */
    @Test
    void onlyTheProcessWithTheRecordedStartIsStopped() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp9494"));
        Path office = Files.createDirectory(folder.resolve("office-0a1b2c3d"));
        assertEquals(0, TempFolderReaper.stopRecordedProcesses(folder, 0), "no record");
        assertEquals(0, TempFolderReaper.stopRecordedProcesses(base.resolve("iped-temp9595"), 0), "no folder");
        Process process = sleeper(300_000);
        try {
            long pid = process.pid();
            long start = process.info().startInstant().orElseThrow().toEpochMilli();
            Files.write(office.resolve(TempFolderReaper.PROCESSES_FILE), List.of(pid + " " + (start - 60_000),
                    pid + " " + (start + 1), Long.toString(pid), pid + " ", "x " + start, pid + " " + start + " 1", ""),
                    StandardCharsets.UTF_8);
            List<String> record = List.of(pid + " " + start);
            Files.write(folder.resolve(TempFolderReaper.PROCESSES_FILE), record, StandardCharsets.UTF_8);
            Files.write(Files.createDirectory(office.resolve("u")).resolve(TempFolderReaper.PROCESSES_FILE), record,
                    StandardCharsets.UTF_8);
            assertEquals(0, TempFolderReaper.stopRecordedProcesses(folder, 0));
            assertFalse(process.waitFor(1, TimeUnit.SECONDS), "a process with another start was stopped");

            EngineTempFolder.recordProcesses(office, List.of(process.toHandle()));
            assertTrue(TempFolderReaper.stopRecordedProcesses(folder, 30_000) > 0, "the recorded process still ran");
            assertFalse(process.isAlive(), "the recorded process ended");
            assertEquals(0, TempFolderReaper.stopRecordedProcesses(folder, 0), "a process that ended");
        } finally {
            process.destroyForcibly();
        }
    }

    /**
     * A folder name with the class path separator of this system: on Linux the
     * name of the folder the engine makes there of the {@code indexTemp} of a
     * case processed on Windows ({@code C:\iped\temp}), on Windows a name with
     * a {@code ;}.
     */
    private static String nameWithTheClassPathSeparator() {
        return File.pathSeparatorChar == ':' ? "C:\\iped\\temp" : "iped;temp";
    }

    /**
     * Waits for the thread of {@link EngineTempFolder} that waits for the end
     * of {@code helper} (T241), which logs right after the helper ended, when
     * it logs at all; a thread that already ended is not there.
     */
    private static void awaitWatcher(Process helper) throws InterruptedException {
        String name = EngineTempFolder.WATCHER_THREAD_PREFIX + helper.pid();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (name.equals(thread.getName())) {
                thread.join(WARN_TIMEOUT_MILLIS);
                assertFalse(thread.isAlive(), "the thread that waits for the end of the helper is still alive");
            }
        }
    }

    /** A JVM of the runtime of this one that sleeps {@code millis} milliseconds. */
    private static Process sleeper(long millis) throws IOException {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows") ? "java.exe"
                : "java";
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                "-Xmx16m", Sleeper.class.getName(), Long.toString(millis));
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        // the class path of this JVM goes in an argument file of the java
        // launcher (T243): once this JVM has opened a few cases, it is longer
        // than Linux takes for one argument or environment string
        return ChildClassPath.start(builder);
    }

    /**
     * The office of {@link #theRecordedProcessesThatOutliveAKilledUiAreStoppedAndTheFolderGoes}:
     * a JVM that starts another one, which keeps {@code held} open, and waits
     * for it ({@link Office}). Only classes of the JDK are loaded, so the class
     * path is the folder of the classes of this module.
     */
    private static Process office(Path held) throws Exception {
        Path classes = Path.of(Office.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-Xmx16m", "-cp",
                classes.toString(), Office.class.getName(), held.toString())
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
    }

    /**
     * Main class of {@link #office}: the launcher, given the file, starts the
     * program and waits for it; the program, given a second argument, keeps the
     * file open.
     */
    static final class Office {

        public static void main(String[] args) throws Exception {
            if (args.length > 1) {
                try (FileOutputStream held = new FileOutputStream(args[0])) {
                    held.write(1);
                    Thread.sleep(300_000);
                }
                return;
            }
            new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-Xmx16m", "-cp",
                    System.getProperty("java.class.path"), Office.class.getName(), args[0], "program")
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                            .redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor();
        }
    }

    /** Main class of {@link #sleeper}. */
    static final class Sleeper {

        public static void main(String[] args) throws InterruptedException {
            Thread.sleep(Long.parseLong(args[0]));
        }
    }

    /**
     * The WARN events of the logger of {@link EngineTempFolder}, as their
     * messages, while it is open (T241); the logger stays out of the console.
     */
    private static final class WarnCapture implements AutoCloseable {

        private static final String LOGGER = EngineTempFolder.class.getName();

        private final List<String> warnings = Collections.synchronizedList(new ArrayList<>());
        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final AbstractAppender appender;

        WarnCapture() {
            appender = new AbstractAppender("T241-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    if (event.getLevel() == Level.WARN) {
                        warnings.add(event.getMessage().getFormattedMessage());
                    }
                }
            };
            appender.start();
            LoggerConfig logger = new LoggerConfig(LOGGER, Level.INFO, false);
            logger.addAppender(appender, Level.INFO, null);
            context.getConfiguration().addLogger(LOGGER, logger);
            context.updateLoggers();
        }

        List<String> warnings() {
            synchronized (warnings) {
                return List.copyOf(warnings);
            }
        }

        /** The warnings once there are {@code count} of them, else the ones there are after {@code millis}. */
        List<String> awaitWarnings(int count, long millis) throws InterruptedException {
            long deadline = System.nanoTime() + millis * 1_000_000L;
            List<String> logged = warnings();
            while (logged.size() < count && System.nanoTime() - deadline < 0) {
                Thread.sleep(100);
                logged = warnings();
            }
            return logged;
        }

        @Override
        public void close() {
            context.getConfiguration().removeLogger(LOGGER);
            context.updateLoggers();
            appender.stop();
        }
    }
}
