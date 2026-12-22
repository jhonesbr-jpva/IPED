package iped.rcp.viewers.office;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.eclipse.core.runtime.FileLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.EngineTempFolder;

/**
 * The {@code soffice} process of the Office viewer and the UNO connection to it
 * (task T095, decision DS-02 (a) of the user, 2026-12-08; spike S3, research
 * R15.11), without any toolkit: no AWT, no NOA, no officebean (FR-031).
 *
 * <ul>
 * <li><b>Folder</b>: a new {@value #FOLDER_PREFIX}{@code <8 hex digits>}
 * folder in the folder given at the start (the session folder of the UI, the
 * engine temporary folder of task T156), with the profile of the process
 * ({@link OfficeProfile}) and the temporary folder of the office, deleted by
 * {@link #close()}; whatever is left goes with the session folder. The names
 * are short on purpose: LibreOffice 6.1 does not handle paths of more than
 * 260 characters, the files of a profile reach about
 * {@value #PROFILE_DEPTH} characters under the profile folder, and with a
 * longer path the office hangs at its first start (spike S3, research
 * R15.11); a start with a deeper folder is logged as a WARN.</li>
 * <li><b>Process</b>: {@code soffice} by {@link ProcessBuilder}
 * ({@link OfficeCommand}); the office restarts itself once on the first start
 * of a new profile (exit code {@value #RESTART_EXIT_CODE}, which the launcher
 * of the office handles), see {@link #launcherFor}.</li>
 * <li><b>Connection</b>: the {@code pipe} connector of the legacy viewer, in
 * the process-wide {@link UnoClassLoader}; the UNO side is the
 * {@link OfficeBridge}.</li>
 * <li><b>End</b>: {@link #close()} stops the process with all its descendants
 * ({@link ProcessTree}), never by name ({@code ProcessUtil.killProcess} needs
 * {@code wmic}); a JVM shutdown hook does the same for the runtimes still
 * open, and the UI calls {@link #close()} when the workbench ends
 * ({@link OfficeHost#closeWith}). A UI that is killed runs neither: the
 * processes are recorded in the folder of the runtime
 * ({@link EngineTempFolder#recordProcesses}), and the helper process that
 * deletes the engine temporary folder stops the ones that still run.</li>
 * </ul>
 *
 * <p>
 * Blocking and UNO calls: {@link #start}, {@link #embed} and the methods of the
 * frames must never run on the UI thread (see {@link OfficeBridge}); they
 * throw {@link IllegalStateException} there. {@link #close()} may run on the UI
 * thread: it stops the process without UNO.
 */
public final class OfficeRuntime implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeRuntime.class);

    /** The prefix of the folder of a runtime. */
    public static final String FOLDER_PREFIX = "office-"; //$NON-NLS-1$

    /** The name of the profile folder (the user installation) in the folder of a runtime. */
    public static final String PROFILE_DIR = "u"; //$NON-NLS-1$

    /** The name of the temporary folder of the office in the folder of a runtime. */
    public static final String TEMP_DIR = "t"; //$NON-NLS-1$

    /**
     * The length of the deepest path of a profile of LibreOffice 6.1 under its
     * folder, with a margin (118 characters measured in the spike S3: the cache
     * files of the OpenCL kernels and of the shaders).
     */
    static final int PROFILE_DEPTH = 125;

    /** The longest path LibreOffice 6.1 handles ({@code MAX_PATH} less the terminator). */
    static final int MAX_OFFICE_PATH = 259;

    /** How long {@link #start} waits for the office to accept the connection, by default. */
    public static final long DEFAULT_START_TIMEOUT_MILLIS = 60_000;

    /** The exit code of an office that asks to be started again ({@code EXITHELPER_NORMAL_RESTART}). */
    static final int RESTART_EXIT_CODE = 81;

    /** How long {@link #close()} waits for the processes to end. */
    static final Duration KILL_TIMEOUT = Duration.ofSeconds(15);

    /** The UNO side, defined by the {@link UnoClassLoader}. */
    static final String BRIDGE_CLASS = "iped.rcp.viewers.office.uno.UnoOfficeBridge"; //$NON-NLS-1$

    /** The class file of the UNO runtime, which gives the UNO runtime jar of the wrapper. */
    static final String UNO_RUNTIME_CLASS_FILE = "com/sun/star/uno/UnoRuntime.class"; //$NON-NLS-1$

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<OfficeRuntime> OPEN = ConcurrentHashMap.newKeySet();
    private static final Object LOADER_LOCK = new Object();
    private static UnoClassLoader unoLoader;
    private static Thread shutdownHook;

    private final OfficeInstallation installation;
    private final Path folder;
    private final Process process;
    private final Set<ProcessHandle> seen = ConcurrentHashMap.newKeySet();
    /** The processes recorded in the folder so far. */
    private final Set<ProcessHandle> recorded = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile OfficeBridge bridge;

    private OfficeRuntime(OfficeInstallation installation, Path folder, Process process) {
        this.installation = installation;
        this.folder = folder;
        this.process = process;
    }

    /**
     * Starts an office and connects to it.
     *
     * @param installation  the office installation
     * @param parent        the folder where the folder of the runtime is created
     *                      (the session folder of the UI)
     * @param timeoutMillis how long to wait for the office to accept the
     *                      connection
     * @return the connected runtime
     * @throws IOException          when the office cannot be started or connected
     * @throws InterruptedException when the calling thread is interrupted
     */
    public static OfficeRuntime start(OfficeInstallation installation, Path parent, long timeoutMillis)
            throws IOException, InterruptedException {
        OfficeUiThread.requireNotUiThread("start the office"); //$NON-NLS-1$
        long started = System.nanoTime();
        Path folder = newFolder(Files.createDirectories(parent));
        String pipe = OfficeCommand.newPipeName();
        Process process;
        try {
            Path profile = Files.createDirectories(folder.resolve(PROFILE_DIR));
            if (profile.toAbsolutePath().toString().length() + 1 + PROFILE_DEPTH > MAX_OFFICE_PATH) {
                LOGGER.warn("The profile folder of LibreOffice {} is too deep for its files (more than {} characters):" //$NON-NLS-1$
                        + " the office may hang at its start; use a shorter indexTemp in LocalConfig.txt", profile, //$NON-NLS-1$
                        MAX_OFFICE_PATH);
            }
            Path temp = Files.createDirectories(folder.resolve(TEMP_DIR));
            OfficeProfile.write(profile, temp);
            List<String> command = OfficeCommand.command(launcherFor(installation), pipe, profile.toUri());
            ProcessBuilder builder = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.environment().putAll(OfficeCommand.environment(temp, OfficeInstallation.isWindows()));
            process = builder.start();
        } catch (IOException | RuntimeException e) {
            deleteTree(folder);
            throw e;
        }
        OfficeRuntime runtime = new OfficeRuntime(installation, folder, process);
        OPEN.add(runtime);
        installShutdownHook();
        runtime.record();
        boolean connected = false;
        try {
            OfficeBridge created = newBridge(installation);
            long left = timeoutMillis - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            created.connect(pipe, Math.max(left, 1), process::isAlive);
            runtime.bridge = created;
            runtime.remember();
            connected = true;
            LOGGER.info("LibreOffice started from {} in {} ms (processes {})", installation, //$NON-NLS-1$
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), ProcessTree.pids(runtime.processes()));
            return runtime;
        } finally {
            if (!connected) {
                runtime.close();
            }
        }
    }

    /** A new folder {@value #FOLDER_PREFIX}{@code <8 hex digits>} in {@code parent}. */
    private static Path newFolder(Path parent) throws IOException {
        for (int attempt = 0;; attempt++) {
            Path folder = parent.resolve(FOLDER_PREFIX + HexFormat.of().toHexDigits(RANDOM.nextInt()));
            try {
                return Files.createDirectory(folder);
            } catch (FileAlreadyExistsException e) {
                if (attempt > 100) {
                    throw e;
                }
            }
        }
    }

    /**
     * The office program the runtime launches: the launcher of the
     * installation ({@code soffice.exe} on Windows, the {@code soffice} script
     * elsewhere), which starts {@code soffice.bin} as a child, waits for it and
     * starts it again when it asks to (exit code {@value #RESTART_EXIT_CODE}),
     * as the office does once on the first start of a new profile, which a
     * profile per process always is (spike S3, research R15.11). The runtime
     * stops the launcher with its descendants.
     */
    static Path launcherFor(OfficeInstallation installation) {
        return installation.launcher();
    }

    /** Creates the UNO side in the process-wide {@link UnoClassLoader}. */
    private static OfficeBridge newBridge(OfficeInstallation installation) throws IOException {
        try {
            Class<?> type = Class.forName(BRIDGE_CLASS, true, unoLoader(installation));
            return (OfficeBridge) type.getConstructor().newInstance();
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IOException("the UNO side of the Office viewer could not be created: " + e, e); //$NON-NLS-1$
        }
    }

    /**
     * The class loader of the UNO side, created once per process with the
     * first installation (a JNI library binds to one class loader).
     */
    static ClassLoader unoLoader(OfficeInstallation installation) throws IOException {
        synchronized (LOADER_LOCK) {
            if (unoLoader == null) {
                List<URL> urls = new ArrayList<>();
                urls.add(unoRuntimeJar());
                urls.addAll(installation.unoEntries());
                unoLoader = new UnoClassLoader(urls.toArray(URL[]::new), OfficeRuntime.class.getClassLoader());
                LOGGER.info("UNO class loader: {}", urls); //$NON-NLS-1$
            }
            return unoLoader;
        }
    }

    /**
     * The UNO runtime jar of the wrapper ({@code libreoffice-7.2.2.jar}), found
     * through the class loader of the wrapper
     * ({@link OfficeInstallation#wrapperClassLoader()}): a nested jar of a
     * bundle in a folder (T204) on the disk, resolved to its file; on a flat
     * class path (the parity harness), the jar on it. See {@link #jarFileOf}
     * for the characters of the path of the installation or of the case.
     */
    static URL unoRuntimeJar() throws IOException {
        URL url = OfficeInstallation.wrapperClassLoader().getResource(UNO_RUNTIME_CLASS_FILE);
        if (url == null) {
            throw new IOException("the UNO runtime is not in the wrapper"); //$NON-NLS-1$
        }
        if (url.getProtocol().startsWith("bundle")) { //$NON-NLS-1$
            url = OsgiUrls.resolve(url);
        }
        return jarFileOf(url).toURI().toURL();
    }

    /**
     * The jar file of a {@code jar:file:<path>!/<entry>} URL. The path is
     * written in two ways: Equinox gives the one of a nested jar as it is
     * ({@code File.toURL()}, nothing escaped), so a space or a bracket of the
     * folder is not a valid character of an URI and a {@code %20} is part of
     * the name of the folder; a {@code URLClassLoader} (the flat class path)
     * gives it escaped. The file as written comes first, then the unescaped
     * one; no URI is made of the text.
     *
     * @throws IOException when the URL is not one of a file in a jar, or no
     *                     such jar exists
     */
    static File jarFileOf(URL url) throws IOException {
        String text = url.toString();
        String prefix = "jar:file:"; //$NON-NLS-1$
        // the last separator: a folder can have "!" at the end of its name
        int separator = text.lastIndexOf("!/"); //$NON-NLS-1$
        if (!text.startsWith(prefix) || separator < prefix.length()) {
            throw new IOException("not the URL of a file in a jar: " + url); //$NON-NLS-1$
        }
        String path = text.substring(prefix.length(), separator);
        File asWritten = new File(path);
        if (asWritten.isFile()) {
            return asWritten;
        }
        try {
            // a "+" is not a space in a path
            File unescaped = new File(URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8)); //$NON-NLS-1$ //$NON-NLS-2$
            if (unescaped.isFile()) {
                return unescaped;
            }
        } catch (IllegalArgumentException e) {
            LOGGER.debug("Not an escaped path: {}", path, e); //$NON-NLS-1$
        }
        throw new IOException("no jar file for " + url); //$NON-NLS-1$
    }

    /** The OSGi resolution of a bundle URL; loaded only under OSGi. */
    private static final class OsgiUrls {

        static URL resolve(URL url) throws IOException {
            return FileLocator.resolve(url);
        }
    }

    /** Registers the JVM shutdown hook that stops the offices still open, once per process. */
    private static void installShutdownHook() {
        synchronized (LOADER_LOCK) {
            if (shutdownHook == null) {
                shutdownHook = new Thread(OfficeRuntime::stopAllAtShutdown, "iped-office-shutdown"); //$NON-NLS-1$
                try {
                    Runtime.getRuntime().addShutdownHook(shutdownHook);
                } catch (IllegalStateException e) {
                    // the JVM is already ending
                }
            }
        }
    }

    private static void stopAllAtShutdown() {
        for (OfficeRuntime runtime : List.copyOf(OPEN)) {
            runtime.stopProcesses();
        }
    }

    /** Keeps the descendants of the launched process that run now, and records them. */
    private void remember() {
        process.descendants().forEach(seen::add);
        record();
    }

    /**
     * Records the processes of the office not recorded yet in the folder, for
     * the helper process that deletes the engine temporary folder of a UI that
     * was killed.
     */
    private void record() {
        EngineTempFolder.recordProcesses(folder, processes().stream().filter(recorded::add).toList());
    }

    /** The installation of this runtime. */
    public OfficeInstallation installation() {
        return installation;
    }

    /** The folder of this runtime: the profile and the temporary folder of the office. */
    public Path folder() {
        return folder;
    }

    /** The profile folder of the office. */
    public Path profileFolder() {
        return folder.resolve(PROFILE_DIR);
    }

    /** The temporary folder of the office ({@code TMP}, {@code TEMP}, {@code TMPDIR}). */
    public Path tempFolder() {
        return folder.resolve(TEMP_DIR);
    }

    /** The UNO side, or {@code null} before the connection. */
    public OfficeBridge bridge() {
        return bridge;
    }

    /** Whether the office runs and is connected. */
    public boolean isAlive() {
        OfficeBridge current = bridge;
        return !closed.get() && process.isAlive() && current != null && current.isConnected();
    }

    /** Whether {@link #close()} was called. */
    public boolean isClosed() {
        return closed.get();
    }

    /**
     * The processes of the office: the launched one, the descendants seen and
     * those that run now.
     */
    public Set<ProcessHandle> processes() {
        Set<ProcessHandle> handles = new LinkedHashSet<>();
        handles.add(process.toHandle());
        handles.addAll(seen);
        process.descendants().forEach(handles::add);
        return handles;
    }

    /**
     * Embeds a new office frame in a native window (see
     * {@link OfficeBridge#embed(long, boolean)}). Never on the UI thread.
     */
    public OfficeFrame embed(long parentWindow, boolean xEmbed) throws IOException {
        OfficeUiThread.requireNotUiThread("embed an office frame"); //$NON-NLS-1$
        OfficeBridge current = bridge;
        if (current == null || closed.get()) {
            throw new IOException("the office runtime is closed"); //$NON-NLS-1$
        }
        remember();
        return new GuardedOfficeFrame(current.embed(parentWindow, xEmbed));
    }

    /**
     * Stops the office with all its descendants, disposes the UNO side and
     * deletes the folder of the runtime. Idempotent. May run on the UI thread:
     * the process is stopped without UNO, and the UNO side is disposed on a
     * thread of its own there.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        OPEN.remove(this);
        boolean stopped = stopProcesses();
        OfficeBridge current = bridge;
        if (current != null) {
            if (OfficeUiThread.isUiThread()) {
                Thread disposer = new Thread(current::dispose, "iped-office-bridge-dispose"); //$NON-NLS-1$
                disposer.setDaemon(true);
                disposer.start();
            } else {
                current.dispose();
            }
        }
        boolean deleted = deleteTree(folder);
        LOGGER.info("LibreOffice stopped (processes ended: {}, folder deleted: {})", stopped, deleted); //$NON-NLS-1$
    }

    /** Stops the launched process and its descendants; whether none runs any more. */
    private boolean stopProcesses() {
        boolean stopped = ProcessTree.kill(process.toHandle(), seen, KILL_TIMEOUT);
        if (!stopped) {
            LOGGER.warn("LibreOffice processes still run after {}: {}", KILL_TIMEOUT, //$NON-NLS-1$
                    ProcessTree.pids(processes().stream().filter(ProcessHandle::isAlive).toList()));
        }
        return stopped;
    }

    /**
     * Deletes a folder tree, trying again for a while: Windows keeps the files
     * of a process that just ended for a moment.
     *
     * @return whether the folder is gone
     */
    static boolean deleteTree(Path root) {
        for (int attempt = 0; attempt < 20; attempt++) {
            if (!Files.exists(root)) {
                return true;
            }
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("The folder {} is not deleted yet: {}", root, e.toString()); //$NON-NLS-1$
            }
            if (!Files.exists(root)) {
                return true;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        boolean gone = !Files.exists(root);
        if (!gone) {
            LOGGER.warn("The folder of the office {} could not be deleted", root); //$NON-NLS-1$
        }
        return gone;
    }
}
