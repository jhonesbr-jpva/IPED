package iped.rcp.core.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

import iped.rcp.core.web.BrowserDataFolder.Cleanup;
import iped.rcp.tests.parity.ChildClassPath;

/**
 * T208 (user decision DS-06(d) of 2026-12-08; inventory MP-12, DV-91) — the
 * optional cleanup of the data of the web engine, in the mould of the harness
 * of the engine temporary folder ({@code EngineTempFolderTest}): the helper
 * process ({@link BrowserDataReaper}, started as the exit of a UI starts it,
 * {@link BrowserDataFolder#startReaper}) and the shared lock of the data folder
 * ({@code .lock}) that every UI that creates a {@code Browser} holds
 * ({@link BrowserDataFolder#ensureExists()}). The UIs are child JVMs
 * ({@link BrowserDataProbe}, class path by {@link ChildClassPath}) that take
 * the lock as the RCP does; on Windows one of them also runs an Edge WebView2
 * browser with its data in the folder, as a UI with a web part.
 * <ul>
 * <li>the data goes once the UI and its web engine ended, when no other UI
 * uses the folder: the folder, its lock and the folder of the helper class are
 * gone, a folder next to it stays;</li>
 * <li>with another UI open the data stays, a start while it runs logs a WARN,
 * and the next start without it deletes the data
 * ({@link BrowserDataFolder#cleanUpLeftovers});</li>
 * <li>only the data of the engine and the lock go from a folder that holds
 * something else (a data folder given on the command line);</li>
 * <li>the first {@code Browser} waits for the cleanup of another process and
 * takes the lock on the file at the path, also when that cleanup deleted the
 * file it waited on (outside Windows), and goes on without the lock once the
 * wait is over;</li>
 * <li>the helper runs under a folder whose path has the class path separator
 * (as the helper of task T241), and a helper that ends while the UI runs is a
 * WARN;</li>
 * <li>the folders of WebKitGTK are the XDG folders of the program, as GLib
 * gives them, and the processes of the web engine are recognized by their
 * executables.</li>
 * </ul>
 * The folders go under {@code target/}; the system properties of this JVM and
 * its lock are put back after each test.
 */
class BrowserDataCleanupTest {

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT)
            .startsWith("windows");

    /** How long a probe has to report that it is ready. */
    private static final long PROBE_READY_MILLIS = 120_000;

    /** How long a helper has to end once its UI ended: the wait for the engine, the retries and a margin. */
    private static final long HELPER_END_SECONDS = (BrowserDataReaper.ENGINE_WAIT_MILLIS
            + BrowserDataReaper.RETRY_MILLIS) / 1000 + 90;

    /** The program name the RCP gives GLib (the e4 product name). */
    private static final String PROGRAM = "IPED Analysis";

    private Path base;
    private String savedFolder;
    private String savedEdge;
    private final List<Probe> probes = new ArrayList<>();

    @BeforeEach
    void createBase() throws IOException {
        base = Files.createDirectories(
                Path.of("target").toAbsolutePath().normalize().resolve("t208-" + System.nanoTime()));
        savedFolder = System.getProperty(BrowserDataFolder.FOLDER_PROP);
        savedEdge = System.getProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP);
        System.clearProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP);
        BrowserDataFolder.releaseSharedLock();
    }

    @AfterEach
    void deleteBase() throws InterruptedException {
        for (Probe probe : probes) {
            probe.stop();
        }
        BrowserDataFolder.releaseSharedLock();
        restore(BrowserDataFolder.FOLDER_PROP, savedFolder);
        restore(BrowserDataFolder.EDGE_DATA_DIR_PROP, savedEdge);
        if (base != null) {
            BrowserDataReaper.deleteTree(base);
        }
    }

    @Test
    void theDataGoesOnceTheUiAndItsWebEngineEndedWhenNoOtherUiUsesTheFolder() throws Exception {
        Path folder = base.resolve("webview");
        Path lock = folder.resolve(BrowserDataFolder.LOCK_FILE);
        Path next = Files.createDirectories(base.resolve("next-to-it"));
        Files.writeString(next.resolve("keep.txt"), "not of the engine", StandardCharsets.UTF_8);
        List<Path> engine;
        Probe ui;
        if (WINDOWS) {
            // a UI with a web part: WebView2 keeps its data in the folder
            ui = start("--folder", folder.toString(), "--browser", "--swtlib", swtLibrary().toString());
            assertTrue(ui.await("PROBE OK").startsWith("PROBE OK edge"), "the probe UI shows its page: " + ui.lines());
            engine = List.of(folder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER));
        } else {
            // WebKitGTK would write in the XDG folders of the user: the folders of a program are made here
            engine = fakeEngineFolders(base);
            ui = start("--folder", folder.toString());
        }
        assertEquals("PROBE LOCKED true", ui.await("PROBE LOCKED"));
        ui.await("PROBE READY");
        for (Path data : engine) {
            assertTrue(Files.isDirectory(data), "the engine keeps its data in " + data);
        }
        assertTrue(Files.isRegularFile(lock), "the UI holds the lock file of the folder");
        List<ProcessHandle> runtime = BrowserDataReaper.webEngineProcesses(ui.process.toHandle());
        if (WINDOWS) {
            assertFalse(runtime.isEmpty(), "the processes of the WebView2 runtime of the UI are recognized");
        }

        Process helper = BrowserDataFolder.startReaper(ui.process.pid(), lock, engine);
        Thread.sleep(1_000);
        assertTrue(helper.isAlive(), "the helper waits for the UI");
        assertTrue(Files.isDirectory(folder), "the data stays while the UI runs");
        long stop = System.nanoTime();
        ui.stop();
        assertTrue(helper.waitFor(HELPER_END_SECONDS, TimeUnit.SECONDS), "the helper ends once it deleted the data");
        long millis = (System.nanoTime() - stop) / 1_000_000;
        assertEquals(BrowserDataReaper.GONE, helper.exitValue(), "the helper deleted the data");
        assertFalse(Files.exists(folder), "the data folder, with its lock file, is gone");
        for (Path data : engine) {
            assertFalse(Files.exists(data), "the data of the engine is gone: " + data);
        }
        for (ProcessHandle process : runtime) {
            assertFalse(process.isAlive(), "the helper waited for the web engine of the UI: " + process.pid());
        }
        assertTrue(Files.exists(next.resolve("keep.txt")), "a folder next to it stays");
        assertEquals(List.of(), helperClassFolders(base), "the folder of the helper class is gone too");
        System.out.println("T208 cleanup at exit: data of the engine " + engine + " and lock deleted " + millis
                + " ms after the UI was asked to end (" + runtime.size() + " web engine process(es) waited for)");
    }

    @Test
    void withAnotherUiOpenTheDataStaysAndTheNextStartWithoutItDeletesIt() throws Exception {
        Path folder = base.resolve("webview");
        Path lock = folder.resolve(BrowserDataFolder.LOCK_FILE);
        List<Path> engine = WINDOWS ? List.of(folder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER))
                : fakeEngineFolders(base);
        for (Path data : engine) {
            Files.createDirectories(data.resolve("Default").resolve("Cache"));
            Files.writeString(data.resolve("Default").resolve("Cache").resolve("data_1"), "tile",
                    StandardCharsets.UTF_8);
        }
        Probe first = start("--folder", folder.toString());
        Probe other = start("--folder", folder.toString());
        assertEquals("PROBE LOCKED true", first.await("PROBE LOCKED"));
        assertEquals("PROBE LOCKED true", other.await("PROBE LOCKED"), "the lock is shared by the UIs");
        first.await("PROBE READY");
        other.await("PROBE READY");

        Process helper = BrowserDataFolder.startReaper(first.process.pid(), lock, engine);
        first.stop();
        assertTrue(helper.waitFor(HELPER_END_SECONDS, TimeUnit.SECONDS));
        assertEquals(BrowserDataReaper.IN_USE, helper.exitValue(), "another UI uses the folder");
        for (Path data : engine) {
            assertTrue(Files.exists(data.resolve("Default").resolve("Cache").resolve("data_1")),
                    "the data stays while another UI uses it: " + data);
        }
        assertTrue(Files.isRegularFile(lock));
        if (WINDOWS) {
            assertThrows(IOException.class, () -> Files.delete(lock),
                    "a UI holds the lock file open without sharing its deletion");
        }

        Path folderOfLock = lock.getParent();
        try (LogCapture log = new LogCapture(BrowserDataFolder.class)) {
            assertEquals(Cleanup.IN_USE, BrowserDataFolder.cleanUpLeftovers(lock, engine),
                    "a start while the other UI runs");
            List<String> warnings = log.messages(Level.WARN);
            assertEquals(1, warnings.size(), "one warning: " + warnings);
            assertTrue(warnings.get(0).contains(folderOfLock.toString()), "it names the folder: " + warnings);
            System.out.println("T208 start while another UI uses the folder: " + warnings.get(0));
        }
        for (Path data : engine) {
            assertTrue(Files.exists(data), "the data stays: " + data);
        }

        other.stop();
        try (LogCapture log = new LogCapture(BrowserDataFolder.class)) {
            assertEquals(Cleanup.DELETED, BrowserDataFolder.cleanUpLeftovers(lock, engine),
                    "the next start without another UI");
            assertEquals(List.of(), log.messages(Level.WARN));
            assertEquals(1, log.messages(Level.INFO).size(), "one line says what was deleted");
        }
        assertFalse(Files.exists(folder), "the data folder, with its lock file, is gone");
        for (Path data : engine) {
            assertFalse(Files.exists(data), "the data of the engine is gone: " + data);
        }
        assertEquals(Cleanup.NOTHING_THERE, BrowserDataFolder.cleanUpLeftovers(lock, engine));
        assertFalse(Files.exists(folder), "a start with nothing to delete makes nothing");
    }

    @Test
    void onlyTheDataOfTheEngineAndTheLockGoFromAFolderThatHoldsSomethingElse() throws Exception {
        Path folder = Files.createDirectories(base.resolve("given-on-the-command-line"));
        Path profile = Files.createDirectories(folder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER).resolve("Default"));
        Path readOnly = Files.writeString(profile.resolve("Preferences"), "{}", StandardCharsets.UTF_8);
        readOnly.toFile().setReadOnly();
        Path lock = Files.writeString(folder.resolve(BrowserDataFolder.LOCK_FILE), "", StandardCharsets.UTF_8);
        Path notes = Files.writeString(folder.resolve("notes.txt"), "of the user", StandardCharsets.UTF_8);

        Process ended = endedProcess();
        Process helper = BrowserDataFolder.startReaper(ended.pid(), lock,
                List.of(folder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER)));
        assertTrue(helper.waitFor(HELPER_END_SECONDS, TimeUnit.SECONDS));
        assertEquals(BrowserDataReaper.GONE, helper.exitValue());
        assertFalse(Files.exists(folder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER)), "the data of the engine goes");
        assertFalse(Files.exists(lock), "the lock file goes");
        assertTrue(Files.exists(notes), "anything else stays, and the folder with it");
        assertEquals(List.of(), helperClassFolders(base));
    }

    @Test
    void theFirstBrowserWaitsForTheCleanupOfAnotherProcessAndLocksTheFileAtThePath() throws Exception {
        Path folder = base.resolve("webview");
        Path lock = folder.resolve(BrowserDataFolder.LOCK_FILE);
        System.setProperty(BrowserDataFolder.FOLDER_PROP, folder.toString());
        assertEquals(lock, BrowserDataFolder.lockFile().toAbsolutePath().normalize());
        Probe cleanup = start("--folder", folder.toString(), "--exclusive");
        assertEquals("PROBE HELD true", cleanup.await("PROBE HELD"));

        Thread firstBrowser = new Thread(BrowserDataFolder::holdSharedLock, "T208 first Browser");
        long start = System.nanoTime();
        firstBrowser.start();
        Thread.sleep(500);
        assertFalse(BrowserDataFolder.holdsSharedLock(), "the first Browser waits while a cleanup holds the lock");
        // the cleanup deletes the lock file under its lock, as the helper does, and ends
        cleanup.send("delete");
        String deleted = cleanup.await("PROBE DELETED");
        cleanup.await("PROBE END");
        firstBrowser.join(BrowserDataFolder.LOCK_WAIT_MILLIS + 30_000);
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertFalse(firstBrowser.isAlive());
        assertTrue(BrowserDataFolder.holdsSharedLock(), "the lock is taken once the cleanup ended");
        assertTrue(BrowserDataFolder.holdsSharedLockOn(lock));
        assertTrue(Files.isRegularFile(lock), "the lock file is at its path");

        // another process cannot take the exclusive lock: this JVM holds the file at the path
        Process ended = endedProcess();
        Process helper = BrowserDataFolder.startReaper(ended.pid(), lock, List.of());
        assertTrue(helper.waitFor(HELPER_END_SECONDS, TimeUnit.SECONDS));
        assertEquals(BrowserDataReaper.IN_USE, helper.exitValue(), "the lock of this JVM is on the file at the path");
        assertTrue(Files.isRegularFile(lock));

        BrowserDataFolder.releaseSharedLock();
        Process again = BrowserDataFolder.startReaper(endedProcess().pid(), lock, List.of());
        assertTrue(again.waitFor(HELPER_END_SECONDS, TimeUnit.SECONDS));
        assertEquals(BrowserDataReaper.GONE, again.exitValue());
        assertFalse(Files.exists(folder), "released, the lock and its folder go");
        System.out.println("T208 first Browser waited " + millis + " ms for the cleanup of another process, which "
                + "deleted the lock file under its lock (" + deleted + "; false when the waiting UI had the file open "
                + "at that moment, on Windows); the lock was then taken on the file at the path");
    }

    @Test
    void theFirstBrowserGoesOnWithoutTheLockWhenTheWaitIsOverAndALaterOneTakesIt() throws Exception {
        Path folder = base.resolve("webview");
        System.setProperty(BrowserDataFolder.FOLDER_PROP, folder.toString());
        Probe cleanup = start("--folder", folder.toString(), "--exclusive");
        cleanup.await("PROBE HELD");
        try (LogCapture log = new LogCapture(BrowserDataFolder.class)) {
            long start = System.nanoTime();
            BrowserDataFolder.holdSharedLock(400);
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertFalse(BrowserDataFolder.holdsSharedLock(), "no lock while the cleanup holds it");
            assertTrue(millis >= 350 && millis < 10_000, "the wait is bounded: " + millis + " ms");
            List<String> warnings = log.messages(Level.WARN);
            assertEquals(1, warnings.size(), "one warning: " + warnings);
            assertTrue(warnings.get(0).contains("another process cleans the folder"), warnings.get(0));

            // a later Browser tries once, without waiting, and without another warning
            start = System.nanoTime();
            BrowserDataFolder.holdSharedLock(60_000);
            millis = (System.nanoTime() - start) / 1_000_000;
            assertFalse(BrowserDataFolder.holdsSharedLock());
            assertTrue(millis < 5_000, "a later try does not wait: " + millis + " ms");
            assertEquals(1, log.messages(Level.WARN).size(), "one warning for the process");
        }
        cleanup.send("keep");
        cleanup.await("PROBE END");
        assertTrue(cleanup.process.waitFor(60, TimeUnit.SECONDS));
        BrowserDataFolder.holdSharedLock(0);
        assertTrue(BrowserDataFolder.holdsSharedLock(), "once the cleanup ended a later Browser takes the lock");
    }

    /**
     * As the helper of the engine temporary folder (task T241): the folder
     * that holds the data folder has the class path separator of the system in
     * its path, which the relative class path of the helper survives.
     */
    @Test
    void theHelperAlsoRunsWhenThePathOfItsFolderHasTheClassPathSeparator() throws Exception {
        String name = File.pathSeparatorChar == ':' ? "C:\\iped\\temp" : "iped;temp";
        Path separatorBase = Files.createDirectory(base.resolve(name));
        Path folder = Files.createDirectory(separatorBase.resolve("webview"));
        Path profile = Files.createDirectories(folder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER));
        Files.writeString(profile.resolve("Local State"), "{}", StandardCharsets.UTF_8);
        Path lock = Files.writeString(folder.resolve(BrowserDataFolder.LOCK_FILE), "", StandardCharsets.UTF_8);

        Process helper = BrowserDataFolder.startReaper(endedProcess().pid(), lock, List.of(profile));
        assertTrue(helper.waitFor(HELPER_END_SECONDS, TimeUnit.SECONDS));
        assertEquals(BrowserDataReaper.GONE, helper.exitValue(), "exit code 1 would be a class it could not load");
        assertFalse(Files.exists(folder));
        assertEquals(List.of(), helperClassFolders(separatorBase));
    }

    @Test
    void aHelperThatEndsWhileTheUiRunsIsAWarningWithItsExitCodeAndTheFolder() throws Exception {
        Path folder = base.resolve("webview");
        Path lock = folder.resolve(BrowserDataFolder.LOCK_FILE);
        Probe ui = start("--folder", folder.toString());
        ui.await("PROBE READY");
        try (LogCapture log = new LogCapture(BrowserDataFolder.class)) {
            Process helper = BrowserDataFolder.startReaper(ui.process.pid(), lock, List.of());
            helper.destroyForcibly();
            assertTrue(helper.waitFor(60, TimeUnit.SECONDS));
            int exitCode = helper.exitValue();
            awaitWatcher(helper);
            List<String> warnings = log.awaitMessages(Level.WARN, 1, 30_000);
            assertEquals(1, warnings.size(), "one warning: " + warnings);
            assertTrue(warnings.get(0).contains("exit code " + exitCode), warnings.get(0));
            assertTrue(warnings.get(0).contains(folder.toString()), warnings.get(0));
            assertTrue(ui.process.isAlive(), "the UI still runs");
            assertTrue(Files.isRegularFile(lock), "the data stays");
        }
    }

    @Test
    void theHelperRefusesAPathThatIsNotTheLockFileOfADataFolder() throws IOException {
        Path folder = Files.createDirectories(base.resolve("webview"));
        Path other = Files.writeString(folder.resolve("notes.txt"), "", StandardCharsets.UTF_8);
        assertThrows(IOException.class,
                () -> BrowserDataFolder.startReaper(ProcessHandle.current().pid(), other, List.of(folder)));
        assertTrue(Files.exists(other));
        assertEquals(List.of(), helperClassFolders(base), "no folder of the helper is left behind");
        assertTrue(BrowserDataReaper.isLockFile(folder.resolve(".lock")));
        assertFalse(BrowserDataReaper.isLockFile(folder.resolve("x.lock")), "another name");
        assertFalse(BrowserDataReaper.isLockFile(Path.of(".lock")), "no folder");
    }

    @Test
    void nothingThereIsNothingToDo() {
        Path folder = base.resolve("never-made");
        Path lock = folder.resolve(BrowserDataFolder.LOCK_FILE);
        List<Path> engine = List.of(folder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER));
        assertFalse(BrowserDataReaper.hasData(lock, engine));
        assertEquals(BrowserDataReaper.GONE, BrowserDataReaper.cleanUpOnce(lock, engine));
        assertEquals(Cleanup.NOTHING_THERE, BrowserDataFolder.cleanUpLeftovers(lock, engine));
        assertFalse(Files.exists(folder), "nothing is made");
    }

    @Test
    void theFoldersOfWebKitGtkAreTheXdgFoldersOfTheProgramAsGlibGivesThem() {
        assertEquals(List.of(abs("/home/u", ".local", "share", PROGRAM), abs("/home/u", ".cache", PROGRAM)),
                BrowserDataFolder.xdgFolders(Map.of("HOME", "/home/u"), "/ignored", PROGRAM));
        assertEquals(List.of(abs("/x/data", PROGRAM), abs("/x/cache", PROGRAM)), BrowserDataFolder.xdgFolders(
                Map.of("HOME", "/home/u", "XDG_DATA_HOME", "/x/data", "XDG_CACHE_HOME", "/x/cache"), "/ignored",
                PROGRAM));
        assertEquals(List.of(abs("/home/u", ".local", "share", PROGRAM), abs("/x/cache", PROGRAM)),
                BrowserDataFolder.xdgFolders(Map.of("HOME", "/home/u", "XDG_DATA_HOME", "", "XDG_CACHE_HOME", "/x/cache"),
                        "/ignored", PROGRAM),
                "an empty variable is the default");
        assertEquals(List.of(abs("/java/home", ".local", "share", PROGRAM), abs("/java/home", ".cache", PROGRAM)),
                BrowserDataFolder.xdgFolders(Map.of(), "/java/home", PROGRAM), "without HOME, the home of Java");
        for (String name : new String[] { null, "", "  ", ".", "..", "a/b", "a\\b", "SWT" }) {
            assertEquals(List.of(), BrowserDataFolder.xdgFolders(Map.of("HOME", "/home/u"), "/home/u", name),
                    "not the folders of IPED: " + name);
        }
        List<Path> here = BrowserDataFolder.engineFolders(PROGRAM);
        if (WINDOWS) {
            assertEquals(List.of(BrowserDataFolder.folder().resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER)), here);
        } else if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux")) {
            assertEquals(2, here.size(), "the data and the cache folders: " + here);
        }
    }

    @Test
    void theProcessesOfTheWebEngineAreRecognizedByTheirExecutables() {
        assertTrue(BrowserDataReaper.isWebEngineCommand(
                "C:\\Program Files (x86)\\Microsoft\\EdgeWebView\\Application\\158.0.4370.61\\msedgewebview2.exe"));
        assertTrue(BrowserDataReaper.isWebEngineCommand("C:\\X\\MSEDGEWEBVIEW2.EXE"));
        assertTrue(BrowserDataReaper.isWebEngineCommand("/usr/lib/x86_64-linux-gnu/webkit2gtk-4.1/WebKitWebProcess"));
        assertTrue(BrowserDataReaper.isWebEngineCommand("/usr/lib/x86_64-linux-gnu/webkit2gtk-4.1/WebKitNetworkProcess"));
        assertFalse(BrowserDataReaper.isWebEngineCommand("C:\\iped\\jre\\bin\\javaw.exe"), "a helper of the UI");
        assertFalse(BrowserDataReaper.isWebEngineCommand("/usr/bin/java"));
        assertFalse(BrowserDataReaper.isWebEngineCommand("C:\\Program Files\\Microsoft\\Edge\\msedge.exe"),
                "the browser of the user");
    }

    // ------------------------------------------------------------------

    private Probe start(String... arguments) throws IOException {
        Probe probe = Probe.start(arguments);
        probes.add(probe);
        return probe;
    }

    /** The data and cache folders of a program under {@code root}, as WebKitGTK makes them. */
    private static List<Path> fakeEngineFolders(Path root) throws IOException {
        List<Path> folders = new ArrayList<>();
        for (String kind : List.of("xdg-data", "xdg-cache")) {
            Path folder = Files.createDirectories(root.resolve(kind).resolve(PROGRAM).resolve("storage"));
            Files.writeString(folder.resolve("data"), kind, StandardCharsets.UTF_8);
            folders.add(folder.getParent());
        }
        return folders;
    }

    /** The folders of the class of a helper under {@code folder}. */
    private static List<Path> helperClassFolders(Path folder) throws IOException {
        try (Stream<Path> list = Files.list(folder)) {
            return list.filter(path -> path.getFileName().toString().startsWith(BrowserDataFolder.REAPER_DIR_PREFIX))
                    .toList();
        }
    }

    /** A process that already ended. */
    private static Process endedProcess() throws IOException, InterruptedException {
        Process process = new ProcessBuilder(java().toString(), "-version").redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS));
        return process;
    }

    private static Path java() {
        return Path.of(System.getProperty("java.home"), "bin", WINDOWS ? "java.exe" : "java");
    }

    private static Path swtLibrary() throws IOException {
        return Files.createDirectories(Path.of("target", "probe-swtlib").toAbsolutePath().normalize());
    }

    private static Path abs(String first, String... more) {
        return Path.of(first, more).toAbsolutePath().normalize();
    }

    /** Waits for the thread that waits for the end of {@code helper}, which logs right after it ended. */
    private static void awaitWatcher(Process helper) throws InterruptedException {
        String name = BrowserDataFolder.WATCHER_THREAD_PREFIX + helper.pid();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (name.equals(thread.getName())) {
                thread.join(30_000);
                assertFalse(thread.isAlive(), "the thread that waits for the end of the helper is still alive");
            }
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    /** A {@link BrowserDataProbe} in a child JVM, with the lines it wrote. */
    private static final class Probe {

        final Process process;
        private final List<String> lines = Collections.synchronizedList(new ArrayList<>());

        private Probe(Process process) {
            this.process = process;
        }

        static Probe start(String... arguments) throws IOException {
            List<String> command = new ArrayList<>(List.of(java().toString(), "-Xmx256m", "-Dfile.encoding=UTF-8",
                    BrowserDataProbe.class.getName()));
            command.addAll(List.of(arguments));
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
            Probe probe = new Probe(ChildClassPath.start(builder));
            Thread reader = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(
                        new InputStreamReader(probe.process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        probe.lines.add(line);
                    }
                } catch (IOException e) {
                    // the probe ended
                }
            }, "T208 probe output " + probe.process.pid());
            reader.setDaemon(true);
            reader.start();
            return probe;
        }

        List<String> lines() {
            synchronized (lines) {
                return List.copyOf(lines);
            }
        }

        /** The first line that starts with {@code prefix}, once the probe wrote it. */
        String await(String prefix) throws InterruptedException {
            long deadline = System.nanoTime() + PROBE_READY_MILLIS * 1_000_000L;
            while (System.nanoTime() - deadline < 0) {
                for (String line : lines()) {
                    if (line.startsWith(prefix)) {
                        return line;
                    }
                    if (line.startsWith("PROBE FAIL")) {
                        throw new AssertionError("the probe failed: " + lines());
                    }
                }
                if (!process.isAlive() && lines().stream().noneMatch(line -> line.startsWith(prefix))) {
                    Thread.sleep(200);
                    if (lines().stream().noneMatch(line -> line.startsWith(prefix))) {
                        throw new AssertionError("the probe ended without '" + prefix + "': " + lines());
                    }
                }
                Thread.sleep(50);
            }
            throw new AssertionError("no '" + prefix + "' from the probe in " + PROBE_READY_MILLIS + " ms: " + lines());
        }

        void send(String line) throws IOException {
            OutputStream in = process.getOutputStream();
            in.write((line + System.lineSeparator()).getBytes(StandardCharsets.UTF_8));
            in.flush();
        }

        /** Asks the probe to end and waits for it; a probe that does not end is killed with its descendants. */
        void stop() throws InterruptedException {
            if (process.isAlive()) {
                try (OutputStream in = process.getOutputStream()) {
                    in.write(System.lineSeparator().getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // already gone
                }
            }
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(30, TimeUnit.SECONDS);
            }
        }
    }

    /** The events of one logger while it is open, as their messages; the logger stays out of the console. */
    private static final class LogCapture implements AutoCloseable {

        private final String name;
        private final List<LogEvent> events = Collections.synchronizedList(new ArrayList<>());
        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final AbstractAppender appender;

        LogCapture(Class<?> type) {
            name = type.getName();
            appender = new AbstractAppender("T208-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    events.add(event.toImmutable());
                }
            };
            appender.start();
            LoggerConfig logger = new LoggerConfig(name, Level.INFO, false);
            logger.addAppender(appender, Level.INFO, null);
            context.getConfiguration().addLogger(name, logger);
            context.updateLoggers();
        }

        List<String> messages(Level level) {
            synchronized (events) {
                return events.stream().filter(event -> event.getLevel() == level)
                        .map(event -> event.getMessage().getFormattedMessage()).toList();
            }
        }

        List<String> awaitMessages(Level level, int count, long millis) throws InterruptedException {
            long deadline = System.nanoTime() + millis * 1_000_000L;
            List<String> found = messages(level);
            while (found.size() < count && System.nanoTime() - deadline < 0) {
                Thread.sleep(100);
                found = messages(level);
            }
            return found;
        }

        @Override
        public void close() {
            context.getConfiguration().removeLogger(name);
            context.updateLoggers();
            appender.stop();
        }
    }
}
