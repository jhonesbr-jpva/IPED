package iped.rcp.core.session;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.ConfigurationManager;
import iped.engine.config.LocalConfig;
import iped.engine.sleuthkit.SleuthkitClient;

/**
 * The temporary folder of the engine in this JVM (task T156, inventory
 * CI-03): the first case opened in the process loads {@code LocalConfig},
 * which creates an {@code iped-temp<n>} folder (in the {@code indexTemp} of
 * {@code LocalConfig.txt}, or in the temporary folder of the system) and makes
 * it the {@code java.io.tmpdir} of the JVM. Nothing in the engine deletes it:
 * in the legacy UI the parent {@code Bootstrap} deleted the folder of its
 * child JVM when the child ended ({@code cleanTempFolder}, by the
 * {@code SUB_PROCESS_TEMP_FOLDER} line, {@code Bootstrap.java:45,211-216}).
 *
 * <p>
 * The RCP runs in one process, and the folder holds the native libraries this
 * JVM loaded (sqlite-jdbc, the sleuthkit bindings), which Windows keeps locked
 * until the process ends. So {@link #deleteAfterExit()} starts a small helper
 * process ({@link TempFolderReaper}) that waits for this process to end and
 * then deletes the folder as the legacy {@code cleanTempFolder} does. Only
 * that folder: never another {@code iped-temp*} folder, which may belong to a
 * processing or to another UI running at the same time. The case session
 * starts it as soon as the folder exists, once per process, when a case open
 * has loaded the engine configuration (review of the wave 3 integration;
 * before, only when the UI exited), as the legacy parent waited for its child
 * however the child ended: so the folder also goes when the process ends
 * without the exit of the UI, as a second launch on a case whose workspace is
 * locked, Ctrl+C on the console launcher or a kill of the UI process alone.
 * A kill of the process tree, which also kills the helper, leaves the folder
 * behind, as the legacy UI did when its parent was killed.
 *
 * <p>
 * A process this JVM starts to work in a subfolder of the folder (the office
 * of the Office viewer, task T095) is recorded there
 * ({@link #recordProcesses}): a kill of the UI process alone runs neither the
 * exit nor the shutdown hook that stop it, and it would keep its files in use,
 * so the helper stops the recorded processes that still run before it deletes
 * the folder.
 *
 * <p>
 * The exit of the UI, and the end of a test JVM that opened a case, call
 * {@link #releaseAtExit()} (task T221): the {@code SleuthkitServer} processes
 * this JVM started stop first, while it still runs, so none of them holds files
 * of the folder when the helper deletes it.
 *
 * <p>
 * Task T241: the class path of the helper is the name of the folder of its
 * class, relative to its working folder, the folder that holds the engine
 * folder. It was the absolute path of that folder, which the class path
 * separator of the system splits: on Linux the {@code indexTemp} of a case
 * processed on Windows ({@code C:\iped\temp}) is a folder relative to the
 * working folder of the UI there, with a {@code :} in its path, and the helper
 * ended at once without its class, so nothing deleted the folders. A helper
 * that ends while this process still runs is logged as a WARN, with its exit
 * code and the folder that stays.
 *
 * <p>
 * Task T229 (inventory CI-12; research R18): the launchers of the fork that
 * start the UI of a case (the {@code IPED-SearchApp} shims at the root of the
 * case and the "open analysis" button of the progress window) create the
 * folder of the run before the JVM of the UI starts, as the {@code Bootstrap}
 * does for the processing JVM (task T213), and give it on the command line
 * ({@code -Djava.io.tmpdir}, {@code -Djava.io.basetmpdir} and
 * {@value #RUN_TEMP_DIR_PROPERTY}): since JDK 17 the temporary files of the JDK
 * and of the libraries only go to a folder given there, and the
 * {@code LocalConfig} of the session adopts it. Nothing else deletes that
 * folder when the UI ends before a case open loads the engine configuration
 * (a case path that does not exist, a workspace that is locked, an open that
 * fails), so the boot of the UI hands it over at once
 * ({@link #deleteRunFolderOfTheLauncherAfterExit()}), with or without a case.
 * A folder is handed over once: the case open that adopted it finds it
 * handed over already, and a folder the engine created in its place (the run
 * folder was gone) gets a helper of its own.
 */
public final class EngineTempFolder {

    private static final Logger LOGGER = LoggerFactory.getLogger(EngineTempFolder.class);

    /** The name {@code LocalConfig} gives the folder: {@code iped-temp} and a random long. */
    private static final Pattern NAME = Pattern.compile("iped-temp-?\\d+"); //$NON-NLS-1$

    /**
     * The name of the file the engine maps to each {@code SleuthkitServer} it
     * starts, in this folder ({@code SleuthkitClient}: {@code pipe-<n>}): it
     * exists from the start of the server until {@code shutDownServers}
     * deletes it.
     */
    private static final Pattern SERVER_PIPE = Pattern.compile("pipe-\\d+"); //$NON-NLS-1$

    /** How long {@link #stopSleuthkitServers()} waits for the servers to stop (task T221). */
    static final long STOP_SERVERS_TIMEOUT_MILLIS = 15_000;

    /** Prefix of the folder that holds the class of the helper process while it runs. */
    static final String REAPER_DIR_PREFIX = "iped-rcp-reaper"; //$NON-NLS-1$

    /**
     * Name of the thread that waits for the end of a helper process, followed
     * by the pid of the helper (task T241).
     */
    static final String WATCHER_THREAD_PREFIX = "iped-rcp-temp-folder-helper-"; //$NON-NLS-1$

    /**
     * The system property with which a launcher of the fork gives the JVM of
     * the UI the run folder it created ({@code LocalConfig.SYS_PROP_RUN_TEMP_DIR},
     * task T213): the folder is then the {@code java.io.tmpdir} of the JVM
     * (task T229).
     */
    static final String RUN_TEMP_DIR_PROPERTY = "iped.runTempDir"; //$NON-NLS-1$

    private static final Object LOCK = new Object();

    /** The folders the helper processes of this JVM delete, in the order they were handed over. */
    private static final Set<Path> HANDED_OVER = new LinkedHashSet<>();

    private EngineTempFolder() {
    }

    /**
     * @return the engine temporary folder of this JVM, or empty when no case
     *         was opened in it (the engine configuration is not loaded) or the
     *         folder is not there
     */
    public static Optional<Path> ofThisJvm() {
        ConfigurationManager configuration = ConfigurationManager.get();
        LocalConfig local = configuration != null ? configuration.findObject(LocalConfig.class) : null;
        File folder = local != null ? local.getIndexerTemp() : null;
        if (folder == null) {
            return Optional.empty();
        }
        Path path = folder.toPath().toAbsolutePath().normalize();
        return isEngineTempFolder(path) ? Optional.of(path) : Optional.empty();
    }

    /**
     * Whether {@code folder} is a folder named as the engine names its
     * temporary folders ({@code iped-temp<n>}).
     */
    static boolean isEngineTempFolder(Path folder) {
        Path name = folder.getFileName();
        return name != null && NAME.matcher(name.toString()).matches()
                && Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * Has the engine temporary folder of this JVM deleted once this process
     * ends: starts the helper process that waits for the end and deletes it,
     * once per folder (a later call for a folder already handed over returns
     * it, without another helper; {@link #deleteAfterExit(Path)}). No-op while
     * no case open loaded the engine configuration in this JVM. Called by the
     * case session after each open, and when the UI exits.
     *
     * @return the folder that will be deleted, or empty when there is none or
     *         the helper process could not be started (logged)
     */
    public static Optional<Path> deleteAfterExit() {
        return ofThisJvm().flatMap(EngineTempFolder::deleteAfterExit);
    }

    /**
     * Has {@code folder} deleted once this process ends, as the engine
     * temporary folder of this JVM (task T229): the run folder a launcher of
     * the fork created and gave this JVM, which the session adopts as its
     * engine temporary folder. Starts the helper process that waits for the
     * end of this process and deletes the folder, once per folder: a later
     * call for the same folder returns it without another helper.
     *
     * @param folder an engine temporary folder ({@code iped-temp<n>}, that
     *               exists)
     * @return the folder that will be deleted, or empty when {@code folder} is
     *         no engine temporary folder or the helper process could not be
     *         started (logged)
     */
    public static Optional<Path> deleteAfterExit(Path folder) {
        if (folder == null) {
            return Optional.empty();
        }
        Path path = folder.toAbsolutePath().normalize();
        synchronized (LOCK) {
            if (HANDED_OVER.contains(path)) {
                return Optional.of(path);
            }
            if (!isEngineTempFolder(path)) {
                LOGGER.warn("Not an engine temporary folder, not deleted at exit: {}", path);
                return Optional.empty();
            }
            try {
                Process helper = startReaper(ProcessHandle.current().pid(), path);
                HANDED_OVER.add(path);
                LOGGER.info("Engine temporary folder {} is deleted once this process ends (helper process {})", path,
                        helper.pid());
                return Optional.of(path);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Engine temporary folder {} will not be deleted: {}", path, e.toString());
                return Optional.empty();
            }
        }
    }

    /**
     * The run folder a launcher of the fork gave this JVM (task T229): its
     * {@code java.io.tmpdir} when {@value #RUN_TEMP_DIR_PROPERTY} is set and
     * the folder is named as the engine names its temporary folders
     * ({@code iped-temp<n>}) and exists, as {@code LocalConfig} adopts it.
     *
     * @return the folder, or empty when this JVM was started without one (the
     *         {@code ui/iped-ui} launcher run directly, the test harness)
     */
    public static Optional<Path> runFolderOfTheLauncher() {
        return runFolderOf(System.getProperty(RUN_TEMP_DIR_PROPERTY), System.getProperty("java.io.tmpdir")); //$NON-NLS-1$
    }

    /**
     * {@link #runFolderOfTheLauncher()} for the given values of
     * {@value #RUN_TEMP_DIR_PROPERTY} and {@code java.io.tmpdir}.
     */
    static Optional<Path> runFolderOf(String runTempDir, String tmpDir) {
        if (runTempDir == null || tmpDir == null || tmpDir.isBlank()) {
            return Optional.empty();
        }
        Path folder;
        try {
            folder = Path.of(tmpDir).toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        return isEngineTempFolder(folder) ? Optional.of(folder) : Optional.empty();
    }

    /**
     * Hands the run folder a launcher of the fork gave this JVM
     * ({@link #runFolderOfTheLauncher()}) to the helper process that deletes it
     * once this process ends (task T229). Called first by the boot of the UI,
     * before anything that can end it: the case open that adopts the folder
     * would hand it over too, but a boot that ends before the open (a case path
     * that does not exist, a workspace that is locked, an open that fails
     * before it loads the engine configuration) would leave it in the
     * {@code indexTemp}. No-op without such a folder.
     *
     * @return the folder that will be deleted, or empty when there is none or
     *         the helper process could not be started (logged)
     */
    public static Optional<Path> deleteRunFolderOfTheLauncherAfterExit() {
        return runFolderOfTheLauncher().flatMap(EngineTempFolder::deleteAfterExit);
    }

    /**
     * The exit of a JVM that opened a case (task T221, inventory CI-03): the
     * exit of the UI ({@code LifeCycle}: {@code @PreSave} and the failed boot)
     * and the end of the test plans of the parity module. Stops the
     * {@code SleuthkitServer} processes this JVM started
     * ({@link #stopSleuthkitServers()}), then has the engine temporary folder
     * deleted once this process ends ({@link #deleteAfterExit()}, a no-op when
     * the case open already handed it over).
     *
     * @return the folder that will be deleted, as {@link #deleteAfterExit()}
     */
    public static Optional<Path> releaseAtExit() {
        stopSleuthkitServers();
        return deleteAfterExit();
    }

    /**
     * Stops the {@code SleuthkitServer} processes this JVM started to read the
     * content of the items of a Sleuthkit image (the robust image reading of
     * the engine), through {@code SleuthkitClient.shutDownServers()}, public,
     * which the processing calls when it ends ({@code Manager}) and no UI did:
     * it kills each server and deletes the file mapped to it. A server ends
     * anyway when its standard input ends, with this JVM, but its
     * {@code tsk-server-<n>} folder (task T213) and its mapped file are in the
     * engine temporary folder: stopped before this JVM ends, no server holds
     * files of the folder when the helper process deletes it (task T221).
     *
     * <p>
     * No-op when this JVM started no server: no case loaded the engine
     * configuration, the content of no image item was read, or the robust
     * image reading was off (task T220). A server has a mapped file
     * ({@code pipe-<n>}) in the folder from its start until it is stopped, so
     * the engine classes of the servers are only touched when there is one.
     * The stop runs on a daemon thread and this method waits for it at most
     * {@link #STOP_SERVERS_TIMEOUT_MILLIS}: a reader stuck on a server (task
     * T165) holds the lock of the server's client, and the exit must not wait
     * for it; the servers then end with this process, as before.
     *
     * @return whether no mapped file of a server is left in the folder
     */
    public static boolean stopSleuthkitServers() {
        Optional<Path> folder = ofThisJvm();
        List<Path> pipes = folder.map(EngineTempFolder::serverPipes).orElse(List.of());
        if (pipes.isEmpty()) {
            return true;
        }
        long start = System.nanoTime();
        Thread stopper = new Thread(EngineTempFolder::shutDownServers, "iped-rcp-sleuthkit-servers-stop"); //$NON-NLS-1$
        stopper.setDaemon(true);
        stopper.start();
        try {
            stopper.join(STOP_SERVERS_TIMEOUT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        List<Path> left = serverPipes(folder.get());
        if (stopper.isAlive()) {
            LOGGER.warn("The SleuthkitServer processes of this JVM did not stop in {} ms; they end with this process",
                    millis);
        } else if (left.isEmpty()) {
            LOGGER.info("Stopped the SleuthkitServer processes of this JVM in {} ms ({} mapped file(s) deleted)",
                    millis, pipes.size());
        } else {
            LOGGER.warn("Stopped the SleuthkitServer processes of this JVM in {} ms; mapped file(s) left: {}", millis,
                    left);
        }
        return left.isEmpty();
    }

    /**
     * Records {@code processes}, which this JVM started to work in
     * {@code folder}, a direct subfolder of its engine temporary folder, for the
     * helper process that deletes the engine folder once this JVM ended: it
     * stops the ones that still run then, with their descendants
     * ({@link TempFolderReaper#stopRecordedProcesses}). Whoever starts them
     * stops them itself when the UI exits; the record is for a UI that was
     * killed. It is a file of {@code folder}, which goes with it
     * ({@link TempFolderReaper#PROCESSES_FILE}), and each call adds to it. A
     * process whose start the system does not tell is not recorded: its pid
     * alone could be the one of another process later. A failure is only
     * logged.
     */
    public static void recordProcesses(Path folder, Collection<ProcessHandle> processes) {
        StringBuilder lines = new StringBuilder();
        for (ProcessHandle process : processes) {
            Optional<Instant> start = process.info().startInstant();
            if (start.isPresent()) {
                lines.append(process.pid()).append(' ').append(start.get().toEpochMilli()).append('\n');
            }
        }
        if (lines.length() == 0) {
            return;
        }
        try {
            Files.writeString(folder.resolve(TempFolderReaper.PROCESSES_FILE), lines, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not record the processes of {}: {}", folder, e.toString());
        }
    }

    /** The engine call of {@link #stopSleuthkitServers()}, on its thread: a failure is only logged. */
    private static void shutDownServers() {
        try {
            SleuthkitClient.shutDownServers();
        } catch (RuntimeException | LinkageError e) {
            LOGGER.warn("Could not stop the SleuthkitServer processes of this JVM: {}", e.toString());
        }
    }

    /**
     * The files mapped to the {@code SleuthkitServer} processes this JVM
     * started that were not stopped yet: the {@code pipe-<n>} files of
     * {@code folder}, its engine temporary folder.
     */
    static List<Path> serverPipes(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> SERVER_PIPE.matcher(file.getFileName().toString()).matches()
                    && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)).toList();
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not list the engine temporary folder {}", folder, e);
            return List.of();
        }
    }

    /**
     * Starts the helper process that deletes {@code folder} once process
     * {@code pid} ended: a JVM of the Java runtime of this one running
     * {@link TempFolderReaper}. Its class is copied to a folder of its own
     * next to {@code folder} (a plain JVM cannot read the class path of an
     * OSGi bundle), which the helper deletes last. The helper writes nothing
     * and reads nothing. Its working folder is the one that holds
     * {@code folder}, and its class path the name of the folder of its class,
     * relative to it (task T241): no class path separator in the path of that
     * folder can split it. A helper that ends while process {@code pid} still
     * runs is logged as a WARN ({@link #warnIfEndsFirst}).
     *
     * <p>
     * {@code BrowserDataFolder.startReaper} of {@code iped.rcp.core.web} starts
     * the helper of the data of the web engine (task T208) the same way, with
     * copies of {@link #warnIfEndsFirst} and {@link #javaExecutable}: a fix to
     * how one starts or watches its helper goes to the other too (the class
     * path separator and the early end have legs for both, in
     * {@code EngineTempFolderTest} and {@code BrowserDataCleanupTest}).
     */
    static Process startReaper(long pid, Path folder) throws IOException {
        if (!isEngineTempFolder(folder)) {
            throw new IOException("Not an engine temporary folder: " + folder);
        }
        // taken before the helper starts: with its start time, a pid reused once that process ended is not it
        Optional<ProcessHandle> watched = ProcessHandle.of(pid);
        Path engineFolder = folder.toAbsolutePath();
        Path base = engineFolder.getParent();
        Path classes = Files.createTempDirectory(base, REAPER_DIR_PREFIX);
        String resource = TempFolderReaper.class.getSimpleName() + ".class"; //$NON-NLS-1$
        Path classFile = classes.resolve(TempFolderReaper.class.getName().replace('.', File.separatorChar) + ".class"); //$NON-NLS-1$
        Files.createDirectories(classFile.getParent());
        try (InputStream in = TempFolderReaper.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Class of the helper process not found: " + resource);
            }
            Files.copy(in, classFile);
        } catch (IOException | RuntimeException e) {
            TempFolderReaper.deleteTree(classes);
            throw e;
        }

        List<String> command = new ArrayList<>();
        command.add(javaExecutable().toString());
        // a small JVM, without the performance data file of the system temporary folder
        command.add("-Xmx16m"); //$NON-NLS-1$
        command.add("-XX:+UseSerialGC"); //$NON-NLS-1$
        command.add("-XX:TieredStopAtLevel=1"); //$NON-NLS-1$
        command.add("-XX:-UsePerfData"); //$NON-NLS-1$
        // the folder of the class by its name, relative to the working folder below (task T241): its
        // absolute path was split at a class path separator in the path of the base folder (':' on Linux,
        // where the indexTemp C:\iped\temp of a case processed on Windows is a relative folder; ';' on
        // Windows), and the helper ended at once, unable to load its class
        command.add("-cp"); //$NON-NLS-1$
        command.add(classes.getFileName().toString());
        command.add(TempFolderReaper.class.getName());
        command.add(Long.toString(pid));
        command.add(engineFolder.toString());
        command.add(classes.toString());
        ProcessBuilder builder = new ProcessBuilder(command);
        // never the working folder of this process, nor the folders it deletes
        builder.directory(base.toFile());
        builder.redirectInput(ProcessBuilder.Redirect.from(new File(isWindows() ? "NUL" : "/dev/null"))); //$NON-NLS-1$ //$NON-NLS-2$
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process helper;
        try {
            helper = builder.start();
        } catch (IOException | RuntimeException e) {
            TempFolderReaper.deleteTree(classes);
            throw e;
        }
        watched.ifPresent(process -> warnIfEndsFirst(helper, process, engineFolder, classes));
        return helper;
    }

    /**
     * Logs a WARN when {@code helper} ends while {@code watched}, the process
     * it waits for, still runs (task T241): nothing deletes {@code folder}
     * once that process ends. In the UI that process is this JVM, so it is
     * every end of the helper this JVM sees: a helper that could not load its
     * class, or that was killed. The output of the helper is discarded, so the
     * exit code is all there is to tell why.
     *
     * <p>
     * A daemon thread started here waits for the end, with the permissions of
     * the caller, and not a stage of {@code Process.onExit}: those complete in
     * threads of the common fork-join pool, which have no permission once the
     * engine installed its security manager (at the first case a JVM opens,
     * {@code Configuration.loadConfigurables}), as the class path argument
     * files of the parity harness found (task T243).
     */
    private static void warnIfEndsFirst(Process helper, ProcessHandle watched, Path folder, Path classes) {
        Thread thread = new Thread(() -> {
            int exitCode;
            try {
                exitCode = helper.waitFor();
            } catch (InterruptedException e) {
                // nobody interrupts this thread
                Thread.currentThread().interrupt();
                return;
            }
            if (watched.isAlive()) {
                List<Path> left = Stream.of(folder, classes)
                        .filter(path -> Files.exists(path, LinkOption.NOFOLLOW_LINKS)).toList();
                LOGGER.warn("The helper process {} ended with exit code {} while process {} still runs: the engine "
                        + "temporary folder {} stays after that process ends (left now: {})", helper.pid(), exitCode,
                        watched.pid(), folder, left);
            }
        }, WATCHER_THREAD_PREFIX + helper.pid());
        thread.setDaemon(true);
        thread.start();
    }

    /** The {@code java} of the runtime of this JVM ({@code javaw} on Windows: no console window). */
    static Path javaExecutable() throws IOException {
        Path bin = Path.of(System.getProperty("java.home"), "bin"); //$NON-NLS-1$ //$NON-NLS-2$
        List<String> names = isWindows() ? List.of("javaw.exe", "java.exe") : List.of("java"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        for (String name : names) {
            Path java = bin.resolve(name);
            if (Files.isRegularFile(java)) {
                return java;
            }
        }
        throw new IOException("No java executable in " + bin);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }
}
