package iped.rcp.core.processing;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.Version;

/**
 * Launches a processing job out-of-process by spawning the same
 * {@code Bootstrap}/{@code iped.jar} the CLI uses (feature 005, research R1,
 * contracts/processing-launch.contract.md). The RCP (Equinox) process only
 * builds the command, starts the subprocess and observes its lifecycle —
 * {@code Bootstrap} owns classpath assembly, the child JVM, the JVM module
 * opens and the SWT progress window (feature 004). This preserves process
 * isolation (Princípio V) with zero engine changes (FR-028).
 *
 * <p>
 * Registered as an OSGi Declarative Service so e4 handlers can inject it.
 * Toolkit-free; the install-layout resolution and command assembly are
 * package-visible static methods so they can be unit-tested without spawning a
 * real process.
 *
 * <p>
 * Rule (task T123, FR-026/FR-031): the launched command never carries
 * {@code -Djava.awt.headless}, whatever this UI runs with. {@code Bootstrap}
 * forwards every JVM argument and system property of its command to the
 * processing JVM, where the progress window and the startup error dialog
 * open; the flag would make the legacy AWT checks of that JVM report no
 * display on a desktop that has one. The headless parity test that passes it
 * to keep its processing run without a window is the only exception (research
 * R17).
 */
@Component(service = ProcessingLaunchService.class)
public class ProcessingLaunchService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProcessingLaunchService.class);

    /**
     * Explicit install-root override (release root containing {@code iped.jar});
     * tests/dev. A blank value is ignored.
     */
    public static final String INSTALL_DIR_PROP = "iped.install.dir";

    /**
     * Test/dev override of the file the engine records its install root in
     * (default {@code <user.home>/.iped/ipedRoot.txt}), so a UI test can drive
     * the {@code ipedRoot.txt} fallback without touching the real home folder.
     * Only changes where this UI reads the record; processing runs keep writing
     * the real one. A blank value is ignored.
     */
    public static final String IPED_ROOT_FILE_PROP = "iped.rcp.ipedroot.file";

    private static final String OSGI_INSTALL_AREA_PROP = "osgi.install.area";
    private static final String IPED_JAR = "iped.jar";
    static final String PROFILES_DIR = "profiles";

    /**
     * Where every regular processing run records the install root it ran from
     * ({@code iped.app.processing.Main} calls {@code Configuration.saveIpedRoot}):
     * {@code <user.home>/.iped/ipedRoot.txt}, a UTF-8 path. Only read here.
     */
    private static final String[] IPED_ROOT_FILE = { ".iped", "ipedRoot.txt" };

    /** Engine jar of an install, named {@code lib/iped-engine-<version>.jar}. */
    private static final String LIB_DIR = "lib";
    private static final String ENGINE_JAR_PREFIX = "iped-engine-";
    private static final String JAR_SUFFIX = ".jar";

    /**
     * Bundled Java runtime of an install ({@code <root>/jre}) and its
     * {@code release} file, which every JDK/JRE image carries
     * ({@code JAVA_VERSION="21.0.11"}).
     */
    private static final String JRE_DIR = "jre";
    private static final String JRE_RELEASE_FILE = "release";
    private static final String JAVA_VERSION_KEY = "JAVA_VERSION=";

    /**
     * Default log folder and file naming of the processing JVM
     * ({@code iped.app.config.LogConfiguration}: {@code <root>/log/IPED-<date>.log},
     * or the base temporary folder of the JVM when that folder is not writable,
     * see {@link #processingTempDir()}).
     */
    private static final String LOG_DIR = "log";
    private static final String LOG_PREFIX = "IPED-";
    private static final String LOG_SUFFIX = ".log";
    private static final String LOG_FILE_ARG = "-log";

    /** File-time granularity margin when matching a log file to a launch. */
    private static final long LOG_TIME_MARGIN_SECONDS = 2;

    /** Output folders with an active job — the FR-024 same-output conflict guard. */
    private final Set<Path> activeOutputs = ConcurrentHashMap.newKeySet();

    /** Jobs started by this service whose subprocess is still running, by output folder. */
    private final Map<Path, ProcessingJobHandle> runningJobs = new ConcurrentHashMap<>();

    /**
     * Validates {@code request}, looks up the installation ({@link #lookUpInstall()})
     * and spawns the processing subprocess from it. Reads the file system: never
     * call it on the UI thread.
     *
     * @return a handle to the running job (state {@code RUNNING})
     * @throws LaunchException if the request is invalid, the layout cannot be
     *             resolved, an output conflict exists (FR-024), or the OS fails
     *             to start the process
     */
    public ProcessingJobHandle launch(NewCaseRequest request) throws LaunchException {
        return start(request, prepareProcess(request));
    }

    /**
     * Validates {@code request} and spawns the processing subprocess from
     * {@code installRoot}, the installation the caller resolved once with
     * {@link #lookUpInstall()} and showed to the user (the New Case wizard
     * lists its profiles and names it on the Summary page), so the job always
     * runs the installation that was reviewed. Spawning reads the file system:
     * never call it on the UI thread.
     *
     * @param installRoot the folder holding {@code iped.jar}
     * @return a handle to the running job (state {@code RUNNING})
     * @throws LaunchException if the request is invalid, {@code installRoot}
     *             holds no {@code iped.jar}, an output conflict exists (FR-024),
     *             or the OS fails to start the process
     */
    public ProcessingJobHandle launch(NewCaseRequest request, Path installRoot) throws LaunchException {
        return start(request, prepareProcess(request, installRoot));
    }

    /** Starts the prepared process under the FR-024 output-conflict guard. */
    private ProcessingJobHandle start(NewCaseRequest request, ProcessBuilder pb) throws LaunchException {
        Path outputKey = request.outputDir().toAbsolutePath().normalize();
        if (!activeOutputs.add(outputKey)) {
            throw new LaunchException("A processing job is already running for this output folder: " + outputKey);
        }

        List<String> command = pb.command();
        try {
            // Bootstrap manages its own logging and progress window; drop the
            // parent-side streams so the launcher never blocks on a full pipe.
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            LOGGER.info("Launching processing for {} ({} args)", outputKey, command.size());
            Process process = pb.start();
            ProcessingJobHandle handle = new ProcessingJobHandle(request.outputDir(), request.caseDir(), command,
                    process, pb.directory().toPath());
            runningJobs.put(outputKey, handle);
            process.onExit().whenComplete((p, t) -> {
                runningJobs.remove(outputKey, handle);
                activeOutputs.remove(outputKey);
            });
            return handle;
        } catch (IOException e) {
            activeOutputs.remove(outputKey);
            throw new LaunchException("Failed to start the processing subprocess: " + e.getMessage(), e);
        }
    }

    /** Best-effort cancellation of a running job. */
    public void cancel(ProcessingJobHandle handle) {
        if (handle != null) {
            handle.cancel();
        }
    }

    /**
     * @return a snapshot of the jobs launched by this service whose subprocess
     *         is still running (the state behind the FR-024 conflict guard)
     */
    public List<ProcessingJobHandle> runningJobs() {
        return List.copyOf(runningJobs.values());
    }

    /**
     * Best-effort location of the log written by the processing run of
     * {@code handle}, to point the user to it when the run fails: the explicit
     * {@code -log} file when one was passed; otherwise the newest
     * {@code IPED-*.log} written since the launch in the default log folder of
     * the processing JVM ({@code <root>/log} of the installation the job was
     * launched from, falling back to the base temporary folder like
     * {@code LogConfiguration}, see {@link #processingTempDir()}); otherwise
     * the {@code <root>/log} folder itself. Reads the file system.
     *
     * @return the log file or folder, or {@code null} when the job's
     *         installation is unknown and no matching log was found
     */
    public Path processingLog(ProcessingJobHandle handle) {
        List<String> command = handle.commandLine();
        int logArg = command.indexOf(LOG_FILE_ARG);
        if (logArg >= 0 && logArg + 1 < command.size()) {
            return Path.of(command.get(logArg + 1));
        }
        // the installation the job runs, not a new lookup: ipedRoot.txt may name another one by now
        Path root = handle.installRoot();
        Path logDir = root == null ? null : root.resolve(LOG_DIR);
        Optional<Path> log = logDir == null ? Optional.empty() : newestLogSince(logDir, handle.startedAt());
        if (log.isEmpty()) {
            log = newestLogSince(processingTempDir(), handle.startedAt());
        }
        return log.orElse(logDir);
    }

    /**
     * @return the base temporary folder of the processing JVM, where
     *         {@code LogConfiguration} writes its log when {@code <root>/log}
     *         cannot be written (a read-only installation). Bootstrap starts the
     *         processing JVM with the temporary folder of the run
     *         ({@code iped-temp<n>}, deleted at the end of the run) as its
     *         {@code java.io.tmpdir} and its own {@code java.io.tmpdir}, the JVM
     *         default, as its {@code java.io.basetmpdir}, where that log goes
     *         (T213): the base folder of this UI too. This UI's
     *         {@code java.io.tmpdir} may not be it: opening a case runs
     *         {@code LocalConfig}, which moves it to an {@code iped-temp<n>}
     *         subfolder and keeps the original in {@code java.io.basetmpdir},
     *         and a launcher of the fork starts this UI with its run folder as
     *         {@code java.io.tmpdir} and that base folder as
     *         {@code java.io.basetmpdir} (T229).
     */
    static Path processingTempDir() {
        String base = System.getProperty("java.io.basetmpdir");
        return Path.of(base != null && !base.isBlank() ? base : System.getProperty("java.io.tmpdir"));
    }

    /**
     * @return the most recently modified {@code IPED-*.log} of {@code dir}
     *         modified at or after {@code since} (minus a small file-time
     *         margin). Pure apart from reading the folder — testable.
     */
    static Optional<Path> newestLogSince(Path dir, Instant since) {
        if (!Files.isDirectory(dir)) {
            return Optional.empty();
        }
        FileTime threshold = FileTime.from(since.minusSeconds(LOG_TIME_MARGIN_SECONDS));
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(ProcessingLaunchService::isLogFileName).filter(Files::isRegularFile)
                    .filter(p -> lastModified(p).compareTo(threshold) >= 0)
                    .max(Comparator.comparing(ProcessingLaunchService::lastModified));
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not list processing logs in {}", dir, e);
            return Optional.empty();
        }
    }

    private static boolean isLogFileName(Path path) {
        Path name = path.getFileName();
        return name != null && name.toString().startsWith(LOG_PREFIX) && name.toString().endsWith(LOG_SUFFIX);
    }

    private static FileTime lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path);
        } catch (IOException e) {
            return FileTime.fromMillis(0);
        }
    }

    /**
     * Looks up the IPED installation processing is launched from, in the order
     * of {@link #resolveInstallRoot(Path)}, with its engine version. The UI
     * calls it once per New Case wizard or Manage Profiles session and uses that
     * result for the profile list, the Summary page and the launch
     * ({@link #launch(NewCaseRequest, Path)}).
     *
     * <p>
     * Reads the file system, possibly a network share recorded in
     * {@code ~/.iped/ipedRoot.txt} that may not answer for the length of a
     * network timeout: never call it on the UI thread.
     *
     * @return the lookup outcome; never {@code null}
     */
    public InstallLookup lookUpInstall() {
        return lookUpInstall(defaultIpedRootFile());
    }

    /**
     * @return the release {@code profiles/} folder (built-in + user profiles,
     *         where {@code -profile <name>} resolves; research R3), or
     *         {@code null} when no usable installation can be found. Never a
     *         folder of a case: cases hold no {@code profiles/} (004 FR-004).
     *         Shorthand for {@link #lookUpInstall()}: never call it on the UI
     *         thread.
     */
    public Path profilesDir() {
        return lookUpInstall().profilesDir();
    }

    /**
     * @return the install root processing is launched from (the folder holding
     *         {@code iped.jar}; see {@link #resolveInstallRoot(Path)}), or
     *         {@code null} when no usable installation can be found. Shorthand
     *         for {@link #lookUpInstall()}: never call it on the UI thread.
     */
    public Path installRoot() {
        return lookUpInstall().root();
    }

    /**
     * @return the engine version of the install at {@code root}, read from the
     *         name of its {@code lib/iped-engine-<version>.jar}, or {@code null}
     *         when it cannot be told. Only reads the folder listing.
     */
    public static String engineVersion(Path root) {
        Path lib = root == null ? null : root.resolve(LIB_DIR);
        if (lib == null || !Files.isDirectory(lib)) {
            return null;
        }
        try (Stream<Path> files = Files.list(lib)) {
            return files.map(ProcessingLaunchService::fileName).filter(ProcessingLaunchService::isEngineJarName)
                    .sorted().findFirst()
                    .map(n -> n.substring(ENGINE_JAR_PREFIX.length(), n.length() - JAR_SUFFIX.length()))
                    .orElse(null);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not list the engine jar of {}", root, e);
            return null;
        }
    }

    /** @return the engine version this UI process runs ({@code iped.engine.Version}). */
    public static String runningEngineVersion() {
        return Version.APP_VERSION;
    }

    private static boolean isEngineJarName(String name) {
        return name.startsWith(ENGINE_JAR_PREFIX) && name.endsWith(JAR_SUFFIX)
                && name.length() > ENGINE_JAR_PREFIX.length() + JAR_SUFFIX.length()
                && Character.isDigit(name.charAt(ENGINE_JAR_PREFIX.length()));
    }

    private static String fileName(Path path) {
        Path name = path.getFileName();
        return name == null ? "" : name.toString();
    }

    /**
     * Validates {@code request}, looks up the installation
     * ({@link #lookUpInstall(Path)}) and prepares the Bootstrap subprocess from
     * it: see {@link #prepareProcess(NewCaseRequest, Path)}. Spawns nothing.
     *
     * @throws LaunchException if the request is invalid or no usable
     *             installation can be found
     */
    static ProcessBuilder prepareProcess(NewCaseRequest request) throws LaunchException {
        validate(request);
        Path ipedRootFile = defaultIpedRootFile();
        InstallLookup install = lookUpInstall(ipedRootFile);
        if (!install.isFound()) {
            throw new LaunchException(describeMissingInstall(ipedRootFile, install));
        }
        return processFor(request, install.root());
    }

    /**
     * Validates {@code request} and prepares the Bootstrap subprocess of the
     * installation at {@code installRoot}: the full command line
     * ({@link #buildFullCommand}) and its working directory (the install
     * root). Stream handling and the FR-024 output-conflict guard stay in
     * {@link #launch(NewCaseRequest, Path)}.
     *
     * <p>
     * This is the single source of the launch command: the engine-equivalence
     * test (feature 005, T012) runs exactly this process builder, only adding
     * headless test options. Anything that shapes the child process (command,
     * working directory, environment) belongs here, not in {@code launch}.
     * Spawns nothing.
     *
     * @throws LaunchException if the request is invalid, {@code installRoot}
     *             is {@code null} or holds no {@code iped.jar}
     */
    static ProcessBuilder prepareProcess(NewCaseRequest request, Path installRoot) throws LaunchException {
        validate(request);
        if (installRoot == null) {
            throw new LaunchException("No IPED installation to launch the processing from");
        }
        return processFor(request, installRoot);
    }

    private static void validate(NewCaseRequest request) throws LaunchException {
        List<String> errors = BootstrapCommandBuilder.validate(request);
        if (!errors.isEmpty()) {
            throw new LaunchException("Invalid case-creation request: " + String.join("; ", errors));
        }
    }

    private static ProcessBuilder processFor(NewCaseRequest request, Path root) throws LaunchException {
        Path ipedJar = root.resolve(IPED_JAR);
        if (!Files.isRegularFile(ipedJar)) {
            throw new LaunchException(IPED_JAR + " not found in install folder: " + root);
        }
        ProcessBuilder pb = new ProcessBuilder(buildFullCommand(resolveJava(root), ipedJar, request));
        pb.directory(root.toFile());
        return pb;
    }

    /**
     * Assembles the full command line: {@code <java> -jar <iped.jar> <args>}
     * (the {@code <args>} from {@link BootstrapCommandBuilder}). Pure — testable.
     * Never adds {@code -Djava.awt.headless} (class comment, task T123).
     */
    static List<String> buildFullCommand(Path javaExe, Path ipedJar, NewCaseRequest request) {
        List<String> command = new ArrayList<>();
        command.add(javaExe.toString());
        // Required on Java 21+: the engine installs a SecurityManager (see
        // Configuration.loadConfigurables) to sandbox the HTML viewers, and
        // System.setSecurityManager throws UnsupportedOperationException without
        // this flag. iped.bat / iped.exe pass it to the Bootstrap JVM, which
        // forwards it to the forked processing JVM (Bootstrap.getCurrentJVMArgs);
        // we bypass those launchers (java -jar iped.jar), so we must pass it.
        command.add("-Djava.security.manager=allow");
        command.add("-jar");
        command.add(ipedJar.toString());
        command.addAll(BootstrapCommandBuilder.buildArgs(request));
        return command;
    }

    /**
     * Resolves the release root (the folder containing {@code iped.jar}),
     * reading the install root the engine records in
     * {@code ~/.iped/ipedRoot.txt} as the last resort. See
     * {@link #resolveInstallRoot(Path)}.
     *
     * @return the install root, or {@code null} when it cannot be resolved
     */
    static Path resolveInstallRoot() {
        return resolveInstallRoot(defaultIpedRootFile());
    }

    /**
     * Resolves the release root (the folder containing {@code iped.jar}) from,
     * in order:
     * <ol>
     * <li>the {@link #INSTALL_DIR_PROP} override (tests/dev). It is
     * authoritative: a folder that does not exist resolves to {@code null},
     * never to a fallback;</li>
     * <li>the Equinox {@code osgi.install.area}: the release UI lives at
     * {@code <root>/ui/}, so the root is the area's parent or the area itself,
     * whichever holds {@code iped.jar};</li>
     * <li>the install root recorded in {@code ipedRootFile} by the last
     * processing run (feature 005, T032). This is how the analysis UI copied
     * into a case ({@code <case>/iped/ui}, started by {@code IPED-SearchApp})
     * finds an installation: cases hold neither {@code iped.jar} nor
     * {@code profiles/} ({@code Manager.prepareOutputFolder} does not copy
     * them). The recorded folder is accepted only when it is absolute and holds
     * both, so the resolution can never land on a case folder (004 FR-004),
     * and only when this window can launch processing from it
     * ({@link #checkRecordedInstall}): every processing run of any IPED
     * installation rewrites that file, older or other builds included.</li>
     * </ol>
     * Package-visible so tests pass their own file and never read the real
     * home folder.
     *
     * @param ipedRootFile the engine's {@code ipedRoot.txt} (may be absent)
     * @return the install root, or {@code null} when it cannot be resolved
     */
    static Path resolveInstallRoot(Path ipedRootFile) {
        return lookUpInstall(ipedRootFile).root();
    }

    /**
     * {@link #resolveInstallRoot(Path)} with the engine version of the root
     * found, or the recorded installation that was rejected.
     *
     * @param ipedRootFile the engine's {@code ipedRoot.txt} (may be absent)
     * @return the lookup outcome; never {@code null}
     */
    static InstallLookup lookUpInstall(Path ipedRootFile) {
        String override = System.getProperty(INSTALL_DIR_PROP);
        if (override != null && !override.isBlank()) {
            // authoritative (tests/dev): no fallback, no compatibility check. Made
            // absolute so the command line still names it from the install root,
            // the working directory of the launched process
            Path dir = absolutePath(override);
            return dir != null && Files.isDirectory(dir) ? InstallLookup.found(dir, engineVersion(dir))
                    : InstallLookup.notFound();
        }
        Path fromArea = installRootFromArea(System.getProperty(OSGI_INSTALL_AREA_PROP));
        if (fromArea != null) {
            // the release this UI was installed with: same engine by construction
            return InstallLookup.found(fromArea, engineVersion(fromArea));
        }
        Path recorded = installRootFromFile(ipedRootFile);
        return recorded == null ? InstallLookup.notFound() : checkRecordedInstall(recorded);
    }

    /**
     * Accepts an installation recorded in {@code ipedRoot.txt} only when this
     * window can launch processing from it. The launch command
     * ({@link #buildFullCommand}) is specific to this engine: the
     * {@code Bootstrap} command line, the case layout the near-live open
     * probes, and {@code -Djava.security.manager=allow}, which needs Java 12 to
     * 23 while this engine is built for Java 21. So the installation must have:
     * <ul>
     * <li>the same engine version ({@code lib/iped-engine-<version>.jar},
     * compared ignoring case with {@code iped.engine.Version}): an older
     * release is rejected (upstream releases bundle Java 11, on which that flag
     * aborts the JVM), and so is an installation whose version cannot be
     * told;</li>
     * <li>when it bundles a Java runtime ({@code <root>/jre}, which the launch
     * runs, see {@link #resolveJava}), the Java feature release this window
     * runs on, which is known to run this engine with that flag. A build of
     * another branch can carry the same version string (upstream
     * {@code 4.4.0-snapshot} still bundles Java 11). Without a bundled runtime
     * the launch runs this window's own Java.</li>
     * </ul>
     *
     * @param root an installation ({@link #isInstallRoot}) recorded by the
     *            engine
     * @return the lookup outcome for {@code root}
     */
    static InstallLookup checkRecordedInstall(Path root) {
        String running = runningEngineVersion();
        String version = engineVersion(root);
        if (version == null || !version.equalsIgnoreCase(running)) {
            LOGGER.info("Not using the recorded IPED installation {}: engine version {}, this window runs {}", root,
                    version, running);
            return InstallLookup.rejected(
                    new InstallLookup.Rejected(root, InstallLookup.Reason.ENGINE_VERSION, version, running));
        }
        if (bundledJava(root) != null) {
            String javaVersion = bundledJavaVersion(root);
            int required = Runtime.version().feature();
            if (javaVersion == null || javaFeature(javaVersion) != required) {
                LOGGER.info("Not using the recorded IPED installation {}: bundled Java {}, this window runs Java {}",
                        root, javaVersion, required);
                return InstallLookup.rejected(new InstallLookup.Rejected(root, InstallLookup.Reason.JAVA_VERSION,
                        javaVersion, Integer.toString(required)));
            }
        }
        return InstallLookup.found(root, version);
    }

    /** @return {@code path} as an absolute path, or {@code null} when it is not a valid path */
    private static Path absolutePath(String path) {
        try {
            return Path.of(path).toAbsolutePath();
        } catch (InvalidPathException e) {
            LOGGER.debug("Invalid -D{}: {}", INSTALL_DIR_PROP, path, e);
            return null;
        }
    }

    /** The product lives at {@code <root>/ui/}: checks the area's parent first, then the area. */
    private static Path installRootFromArea(String area) {
        File areaDir = area == null ? null : areaUrlToFile(area);
        if (areaDir == null) {
            return null;
        }
        for (File candidate : new File[] { areaDir.getParentFile(), areaDir }) {
            if (candidate != null && new File(candidate, IPED_JAR).isFile()) {
                return candidate.toPath();
            }
        }
        return null;
    }

    /**
     * Reads the install root recorded by the engine ({@code ipedRoot.txt}: the
     * UTF-8 path of the folder the last processing run started from).
     *
     * @return the recorded folder when it is an IPED installation
     *         ({@link #isInstallRoot}), otherwise {@code null}
     */
    static Path installRootFromFile(Path ipedRootFile) {
        if (ipedRootFile == null || !Files.isRegularFile(ipedRootFile)) {
            return null;
        }
        String recorded;
        try {
            recorded = Files.readString(ipedRootFile, StandardCharsets.UTF_8).replace("\uFEFF", "").strip();
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read the recorded IPED install root {}", ipedRootFile, e);
            return null;
        }
        if (recorded.isEmpty()) {
            return null;
        }
        try {
            Path root = Path.of(recorded);
            if (!root.isAbsolute()) {
                // the engine records an absolute path; a relative one would depend on this UI's working folder
                LOGGER.debug("{} names a relative path, which is not trusted: {}", ipedRootFile, root);
            } else if (isInstallRoot(root)) {
                return root;
            } else {
                LOGGER.debug("{} names {}, which is not an IPED installation (no {} and {}/)", ipedRootFile, root,
                        IPED_JAR, PROFILES_DIR);
            }
        } catch (InvalidPathException e) {
            LOGGER.debug("{} does not hold a valid path: {}", ipedRootFile, recorded, e);
        }
        return null;
    }

    /**
     * @return true when {@code dir} is an IPED installation: it holds
     *         {@code iped.jar} and a {@code profiles/} folder. A case never
     *         does, so this never accepts a case folder.
     */
    static boolean isInstallRoot(Path dir) {
        return dir != null && Files.isRegularFile(dir.resolve(IPED_JAR))
                && Files.isDirectory(dir.resolve(PROFILES_DIR));
    }

    /**
     * @return the engine's record of its last install root:
     *         {@code <user.home>/.iped/ipedRoot.txt}, or the file named by
     *         {@link #IPED_ROOT_FILE_PROP} (tests/dev)
     */
    static Path defaultIpedRootFile() {
        String override = System.getProperty(IPED_ROOT_FILE_PROP);
        if (override != null && !override.isBlank()) {
            try {
                return Path.of(override);
            } catch (InvalidPathException e) {
                LOGGER.debug("Invalid -D{}: {}", IPED_ROOT_FILE_PROP, override, e);
            }
        }
        return Path.of(System.getProperty("user.home"), IPED_ROOT_FILE);
    }

    /**
     * Describes why {@link #resolveInstallRoot(Path)} found no installation,
     * naming what was actually checked (for the {@link LaunchException}).
     */
    static String describeMissingInstall(Path ipedRootFile) {
        return describeMissingInstall(ipedRootFile, null);
    }

    /**
     * Describes why {@code lookup} found no installation, naming what was
     * actually checked and, when the recorded installation was rejected, which
     * one and why (for the {@link LaunchException}).
     */
    static String describeMissingInstall(Path ipedRootFile, InstallLookup lookup) {
        String override = System.getProperty(INSTALL_DIR_PROP);
        if (override != null && !override.isBlank()) {
            return "The IPED install folder set by -D" + INSTALL_DIR_PROP + " does not exist: " + override;
        }
        String area = System.getProperty(OSGI_INSTALL_AREA_PROP);
        String checkedArea = area == null ? OSGI_INSTALL_AREA_PROP + " is not set"
                : IPED_JAR + " is neither in the application folder (" + OSGI_INSTALL_AREA_PROP + "=" + area
                        + ") nor in its parent folder";
        InstallLookup.Rejected rejected = lookup == null ? null : lookup.rejected();
        String recorded;
        if (rejected == null) {
            recorded = ipedRootFile + " does not name a folder holding " + IPED_JAR + " and " + PROFILES_DIR + "/";
        } else if (rejected.reason() == InstallLookup.Reason.JAVA_VERSION) {
            String java = rejected.found() != null ? "bundled Java " + rejected.found()
                    : "bundled Java of unreadable version (no " + JRE_DIR + "/" + JRE_RELEASE_FILE + ")";
            recorded = ipedRootFile + " names " + rejected.root() + ", whose " + java
                    + " cannot run the processing launched from this window (it needs Java " + rejected.required()
                    + ")";
        } else {
            String version = rejected.found() != null ? "an IPED " + rejected.found() + " installation"
                    : "an IPED installation of unknown version (no " + LIB_DIR + "/" + ENGINE_JAR_PREFIX + "<version>"
                            + JAR_SUFFIX + ")";
            recorded = ipedRootFile + " names " + rejected.root() + ", " + version + ", but this window runs IPED "
                    + rejected.required() + " and only launches processing from the same version";
        }
        return "No IPED installation found: " + checkedArea + ", and " + recorded
                + ". Start ui/iped-ui from the IPED installation folder, or set -D" + INSTALL_DIR_PROP + ".";
    }

    /**
     * Resolves the java launcher: the bundled JRE ({@code <root>/jre/bin/java}),
     * falling back to the JVM running the UI ({@code java.home}).
     */
    static Path resolveJava(Path root) {
        Path bundled = bundledJava(root);
        return bundled != null ? bundled : Path.of(System.getProperty("java.home"), "bin", javaExecutable());
    }

    /** @return the java launcher of the JRE bundled with the install at {@code root}, or {@code null} without one */
    private static Path bundledJava(Path root) {
        Path bundled = root.resolve(JRE_DIR).resolve("bin").resolve(javaExecutable());
        return Files.isRegularFile(bundled) ? bundled : null;
    }

    private static String javaExecutable() {
        return isWindows() ? "java.exe" : "java";
    }

    /**
     * @return the {@code JAVA_VERSION} of the JRE bundled with the install at
     *         {@code root} (its {@code jre/release} file, e.g.
     *         {@code "21.0.11"}), or {@code null} when it cannot be read
     */
    static String bundledJavaVersion(Path root) {
        Path release = root.resolve(JRE_DIR).resolve(JRE_RELEASE_FILE);
        try (Stream<String> lines = Files.lines(release, StandardCharsets.UTF_8)) {
            return lines.map(String::strip).filter(l -> l.startsWith(JAVA_VERSION_KEY))
                    .map(l -> l.substring(JAVA_VERSION_KEY.length()).replace("\"", "").strip())
                    .filter(v -> !v.isEmpty()).findFirst().orElse(null);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read the Java version of {}", release, e);
            return null;
        }
    }

    /**
     * @return the feature release of a {@code JAVA_VERSION} value ({@code 21}
     *         for {@code 21.0.11}, {@code 8} for {@code 1.8.0_392}), or -1 when
     *         it does not start with a number
     */
    static int javaFeature(String version) {
        String value = version.startsWith("1.") ? version.substring(2) : version;
        int end = 0;
        while (end < value.length() && end < 9 && Character.isDigit(value.charAt(end))) {
            end++;
        }
        return end == 0 ? -1 : Integer.parseInt(value.substring(0, end));
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    /**
     * Converts an Equinox area URL ({@code osgi.install.area}) to a directory.
     * Mirrors {@code iped.rcp.core.i18n.Messages#areaUrlToFile} — Equinox does
     * not URL-encode these values.
     */
    private static File areaUrlToFile(String areaUrl) {
        String path = areaUrl.trim();
        if (path.startsWith("file:")) {
            path = path.substring("file:".length());
        }
        if (path.length() > 2 && path.charAt(0) == '/' && path.charAt(2) == ':') {
            path = path.substring(1);
        }
        File file = new File(path);
        return file.isDirectory() ? file : null;
    }
}
