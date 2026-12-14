package iped.rcp.core.web;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Data folder of the web engine of the SWT {@code Browser} (task T128; user
 * decision DS-06(d) of 2026-12-08; research R15): the profile, the cookies and
 * the cache of the engine stay out of the case, in {@code ~/.iped/webview}.
 *
 * <p>
 * On Windows the engine is the Edge WebView2 runtime. SWT 3.126 reads the
 * folder from the system property {@code org.eclipse.swt.browser.EdgeDataDir}
 * when the first {@code Browser} of a display creates its WebView2
 * environment, and WebView2 keeps its data in the {@code EBWebView} subfolder
 * of it; without the property SWT uses {@code %LOCALAPPDATA%\<application
 * name>} ({@code Edge.java:316-322} and {@code Display.java:2865} of SWT
 * 3.126). {@link #configure()} sets the property, before the first
 * {@code Browser} (the e4 life cycle calls it first thing at startup). The
 * folder holds no content of the evidence: the local delivery of the viewers
 * sends {@code Cache-Control: no-store}; it holds the map tiles and the Google
 * resources. The other environment options of WebView2
 * ({@code EdgeArgs}, {@code EdgeLanguage}) must be the same in every UI that
 * shares the folder, so they are fixed, never per case: {@link #configure()}
 * also sets {@code org.eclipse.swt.browser.EdgeArgs} to {@link #EDGE_ARGS}
 * (task T128 2/2, spike S1: the background traffic of the runtime that browser
 * arguments turn off), and leaves {@code EdgeLanguage} to the runtime (the
 * language of the system, the same in every UI of a user).
 *
 * <p>
 * On Linux the engine is WebKitGTK, whose default {@code WebKitWebContext}
 * SWT 3.126 uses ({@code WebKit.java:217-219,646}) with no property to move
 * its folders: data and cache stay in the default XDG folders of the program,
 * {@code $XDG_DATA_HOME/<program>} and {@code $XDG_CACHE_HOME/<program>}
 * (decision of the user of 2026-12-08), where {@code <program>} is the name
 * SWT gives GLib ({@code g_set_prgname} of the application name, the e4
 * product name). Nothing is set there.
 *
 * <p>
 * The optional cleanup (task T208, decision DS-06(d)): every UI that creates a
 * {@code Browser} holds, until it ends, a shared lock on {@link #lockFile()}
 * ({@code ~/.iped/webview/.lock}; {@link #ensureExists()}). With "Clear
 * browser data on exit" on, the exit of a UI hands the data of the engine
 * ({@link #engineFolders}) to a helper process ({@link BrowserDataReaper},
 * {@link #deleteAfterExit}) that waits for the end of the UI and of its web
 * engine processes and deletes the data only if no other UI holds the lock;
 * what it leaves goes at the next start of a UI with the option on, before
 * its first {@code Browser} ({@link #cleanUpLeftovers}), which logs a WARN
 * when another UI still uses the folder.
 *
 * <p>
 * The test harness moves the folder with the system property
 * {@link #FOLDER_PROP} (the SWTBot {@code <argLine>} points it into
 * {@code target/}), as it moves the other files of {@code ~/.iped}, and the
 * lock file with it; an explicit
 * {@code -Dorg.eclipse.swt.browser.EdgeDataDir} is kept. No SWT type here: the
 * folder is a plain file system rule.
 */
public final class BrowserDataFolder {

    private static final Logger LOGGER = LoggerFactory.getLogger(BrowserDataFolder.class);

    /** System property that replaces {@code ~/.iped/webview} (test harness hook). */
    public static final String FOLDER_PROP = "iped.rcp.webview.dir"; //$NON-NLS-1$

    /** System property of SWT 3.126 with the data folder of the WebView2 environment. */
    public static final String EDGE_DATA_DIR_PROP = "org.eclipse.swt.browser.EdgeDataDir"; //$NON-NLS-1$

    /** System property of SWT 3.126 with the additional arguments of the WebView2 browser process. */
    public static final String EDGE_ARGS_PROP = "org.eclipse.swt.browser.EdgeArgs"; //$NON-NLS-1$

    /**
     * The fixed arguments of the WebView2 browser process (task T128 2/2;
     * research R15.3 and R15.11): no SmartScreen check of the URLs of the
     * pages ({@code msSmartScreenProtection}), no background requests of the
     * runtime (component updates, domain reliability uploads and the other
     * background networking of Chromium) and no hyperlink auditing pings. They
     * change nothing a page loads: the map page still loads its tiles (task
     * T137). The same in every UI, since WebView2 shares a data folder only
     * between processes with the same environment options.
     */
    public static final String EDGE_ARGS = "--disable-features=msSmartScreenProtection" //$NON-NLS-1$
            + " --disable-background-networking --disable-component-update --disable-domain-reliability" //$NON-NLS-1$
            + " --no-pings"; //$NON-NLS-1$

    /** Subfolder where WebView2 keeps its data inside the data folder. */
    public static final String EDGE_PROFILE_FOLDER = "EBWebView"; //$NON-NLS-1$

    /** Name of the lock file of the data folder (task T208). */
    public static final String LOCK_FILE = BrowserDataReaper.LOCK_FILE;

    /**
     * How long the first {@code Browser} of a process waits for the cleanup of
     * another process, which holds the exclusive lock while it deletes, before
     * it goes on without the shared lock (task T208; UI thread).
     */
    static final long LOCK_WAIT_MILLIS = 10_000;

    private static final long LOCK_POLL_MILLIS = 50;

    /**
     * How many times a lock file made by its own opening is opened again at
     * once, outside Windows, to compare its file key (whatever the wait left).
     */
    private static final int MAX_REOPENINGS = 3;

    /** Prefix of the folder that holds the class of the helper process while it runs (task T208). */
    static final String REAPER_DIR_PREFIX = "iped-rcp-webview-reaper"; //$NON-NLS-1$

    /** Name of the thread that waits for the end of the helper process, followed by its pid (task T208). */
    static final String WATCHER_THREAD_PREFIX = "iped-rcp-webview-helper-"; //$NON-NLS-1$

    /** Name SWT gives a program without one: not the folders of IPED. */
    private static final String SWT_DEFAULT_PROGRAM = "SWT"; //$NON-NLS-1$

    private static final String IPED_FOLDER = ".iped"; //$NON-NLS-1$
    private static final String WEBVIEW_FOLDER = "webview"; //$NON-NLS-1$

    /** Guards the state of the shared lock and of the hand-over of this process (held briefly). */
    private static final Object LOCK = new Object();

    /**
     * Held by the thread that takes the shared lock, for the whole wait: one
     * taking at a time, without holding {@link #LOCK} while it waits.
     */
    private static final Object TAKING = new Object();

    /** The open lock file of this process, which keeps its shared lock until the process ends. */
    private static RandomAccessFile lockHolder;

    private static FileLock sharedLock;

    /** The lock file whose shared lock this process holds. */
    private static Path lockedFile;

    /** Whether this process already waited once for the shared lock. */
    private static boolean lockWaited;

    /** Whether this process already logged that it goes on without the shared lock. */
    private static boolean lockWarned;

    /** The lock file whose data the helper process of this JVM deletes, once it was started. */
    private static Path handedOver;

    private BrowserDataFolder() {
    }

    /**
     * What a cleanup did ({@link #cleanUpLeftovers}).
     */
    public enum Cleanup {
        /** Neither data of the engine nor a lock file was there. */
        NOTHING_THERE,
        /** The data of the engine and the lock file are gone. */
        DELETED,
        /** Something could not be deleted; another exit or start tries again. */
        LEFT,
        /** Another UI uses the folder: nothing was deleted. */
        IN_USE
    }

    /**
     * The data folder of the web engine of this process: the
     * {@code org.eclipse.swt.browser.EdgeDataDir} in force on Windows once
     * {@link #configure()} ran (or given on the command line), else
     * {@link #FOLDER_PROP}, else {@code <user.home>/.iped/webview}. On Linux it
     * is the folder the property rule gives, which the engine does not use
     * (see the class comment). Any thread; no I/O.
     */
    public static Path folder() {
        if (isWindows()) {
            String edge = System.getProperty(EDGE_DATA_DIR_PROP);
            if (edge != null && !edge.isBlank()) {
                return Path.of(edge).toAbsolutePath().normalize();
            }
        }
        return defaultFolder();
    }

    /**
     * The folder the rule gives without an explicit
     * {@code org.eclipse.swt.browser.EdgeDataDir}: {@link #FOLDER_PROP}, else
     * {@code <user.home>/.iped/webview}. Any thread; no I/O.
     */
    public static Path defaultFolder() {
        String override = System.getProperty(FOLDER_PROP);
        if (override != null && !override.isBlank()) {
            return Path.of(override).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), IPED_FOLDER, WEBVIEW_FOLDER).toAbsolutePath().normalize(); //$NON-NLS-1$
    }

    /**
     * The lock file every UI that creates a {@code Browser} holds a shared
     * lock on (task T208): {@value #LOCK_FILE} in the data folder in force on
     * Windows ({@link #folder()}), in {@link #defaultFolder()} elsewhere
     * ({@code ~/.iped/webview/.lock}; the engine keeps its data in the XDG
     * folders there). Any thread; no I/O.
     */
    public static Path lockFile() {
        return (isWindows() ? folder() : defaultFolder()).resolve(LOCK_FILE);
    }

    /**
     * The folders of the data of the web engine of a program named
     * {@code program}, which the cleanup deletes whole (task T208): on
     * Windows, the {@code EBWebView} folder of WebView2 in the data folder in
     * force (only it, so a data folder given on the command line keeps
     * anything else it holds); on Linux, the two XDG folders of the program
     * ({@link #xdgFolders}); none elsewhere. Any thread; no I/O.
     *
     * @param program the application name of the UI ({@code Display.getAppName()}),
     *                read on Linux only
     */
    public static List<Path> engineFolders(String program) {
        if (isWindows()) {
            return List.of(folder().resolve(EDGE_PROFILE_FOLDER));
        }
        if (isLinux()) {
            return xdgFolders(System.getenv(), System.getProperty("user.home"), program); //$NON-NLS-1$
        }
        return List.of();
    }

    /**
     * The default XDG folders of the data and of the cache of WebKitGTK for
     * {@code program}, as GLib gives them ({@code g_get_user_data_dir},
     * {@code g_get_user_cache_dir}): {@code $XDG_DATA_HOME/<program>} and
     * {@code $XDG_CACHE_HOME/<program>}, each variable used as it is when it
     * is not empty, else {@code <home>/.local/share} and {@code <home>/.cache},
     * the home being {@code $HOME} when it is not empty, else
     * {@code userHome}. None for a name that is not a plain folder name, or
     * the name SWT gives a program without one ({@code SWT}): those folders
     * are not of IPED.
     */
    static List<Path> xdgFolders(Map<String, String> environment, String userHome, String program) {
        if (!isProgramName(program)) {
            return List.of();
        }
        String home = environment.get("HOME"); //$NON-NLS-1$
        if (home == null || home.isEmpty()) {
            home = userHome;
        }
        if (home == null || home.isEmpty()) {
            return List.of();
        }
        Path data = xdgBase(environment.get("XDG_DATA_HOME"), Path.of(home, ".local", "share")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Path cache = xdgBase(environment.get("XDG_CACHE_HOME"), Path.of(home, ".cache")); //$NON-NLS-1$ //$NON-NLS-2$
        return List.of(data.resolve(program).toAbsolutePath().normalize(),
                cache.resolve(program).toAbsolutePath().normalize());
    }

    private static Path xdgBase(String value, Path fallback) {
        return value != null && !value.isEmpty() ? Path.of(value) : fallback;
    }

    /**
     * Whether {@code program} names the folders of a program: not blank, a
     * single folder name, and not {@code SWT}.
     */
    static boolean isProgramName(String program) {
        if (program == null || program.isBlank() || program.equals(".") || program.equals("..")) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        if (program.indexOf('/') >= 0 || program.indexOf('\\') >= 0 || program.indexOf('\0') >= 0) {
            return false;
        }
        return !SWT_DEFAULT_PROGRAM.equals(program);
    }

    /**
     * Points the WebView2 environment of this process at the data folder and
     * gives it the fixed browser arguments, before the first {@code Browser}
     * (task T128): on Windows, sets {@code org.eclipse.swt.browser.EdgeDataDir}
     * to {@link #defaultFolder()} and {@code org.eclipse.swt.browser.EdgeArgs}
     * to {@link #EDGE_ARGS}, each unless the command line already set it (a
     * value given there is kept as it is); on other systems, nothing. No I/O:
     * the folder is made by {@link #ensureExists()} when the first
     * {@code Browser} is created. Any thread; idempotent.
     */
    public static void configure() {
        if (!isWindows()) {
            LOGGER.debug("Web engine data stays in the default XDG folders of the program (WebKitGTK)"); //$NON-NLS-1$
            return;
        }
        String explicit = System.getProperty(EDGE_DATA_DIR_PROP);
        if (explicit != null && !explicit.isBlank()) {
            LOGGER.info("Web engine data folder given on the command line: {}", explicit); //$NON-NLS-1$
        } else {
            Path folder = defaultFolder();
            System.setProperty(EDGE_DATA_DIR_PROP, folder.toString());
            LOGGER.info("Web engine data folder: {}", folder); //$NON-NLS-1$
        }
        String arguments = System.getProperty(EDGE_ARGS_PROP);
        if (arguments != null && !arguments.isBlank()) {
            LOGGER.info("Web engine arguments given on the command line: {}", arguments); //$NON-NLS-1$
        } else {
            System.setProperty(EDGE_ARGS_PROP, EDGE_ARGS);
            LOGGER.info("Web engine arguments: {}", EDGE_ARGS); //$NON-NLS-1$
        }
    }

    /**
     * Makes the data folder of this process if it is missing, right before the
     * first {@code Browser} is created, and takes the shared lock of the
     * folder (task T208), which this process keeps until it ends: no cleanup
     * of another UI deletes the data while this one runs. A failure is logged
     * and left to the engine, which creates the folder itself or fails the
     * creation (the viewer then degrades). The folder is made on Windows only:
     * on Linux the engine keeps its own folders, and only the folder of the
     * lock file is made. UI thread (the first call may wait for the cleanup of
     * another process, {@link #LOCK_WAIT_MILLIS} at most).
     */
    public static void ensureExists() {
        if (isWindows()) {
            Path folder = folder();
            try {
                Files.createDirectories(folder);
            } catch (IOException | SecurityException e) {
                LOGGER.warn("Could not make the web engine data folder {}: {}", folder, e.toString()); //$NON-NLS-1$
            }
        }
        holdSharedLock();
    }

    /** Whether this process holds the shared lock of the data folder (task T208). Any thread. */
    public static boolean holdsSharedLock() {
        synchronized (LOCK) {
            return sharedLock != null && sharedLock.isValid();
        }
    }

    /** Whether this process holds the shared lock of {@code lockFile}. Any thread. */
    static boolean holdsSharedLockOn(Path lockFile) {
        synchronized (LOCK) {
            return holdsSharedLock() && lockedFile != null
                    && lockedFile.equals(lockFile.toAbsolutePath().normalize());
        }
    }

    /**
     * Takes the shared lock of {@link #lockFile()} once per process (task
     * T208). The file is opened through {@link RandomAccessFile}, which on
     * Windows opens it without sharing its deletion, so the cleanup of
     * another process cannot delete it while this process has it open (its
     * deletion then fails, and that cleanup leaves the folder). A cleanup
     * holds the exclusive lock while it deletes: the first call waits for it,
     * polling, {@link #LOCK_WAIT_MILLIS} at most, and later calls try once
     * (the first that goes on without the lock logs a WARN, the later ones a
     * DEBUG line).
     * Outside Windows a cleanup may delete the file this process opened while
     * it waited: the lock counts only when the file at the path is still the
     * one opened (its file key before the opening and after the lock), else
     * the file at the path is opened again.
     */
    static void holdSharedLock() {
        holdSharedLock(LOCK_WAIT_MILLIS);
    }

    /** {@link #holdSharedLock()}, the first call waiting {@code firstWaitMillis} at most. */
    static void holdSharedLock(long firstWaitMillis) {
        synchronized (TAKING) {
            Path lockFile = lockFile().toAbsolutePath().normalize();
            long start = System.nanoTime();
            long deadline;
            synchronized (LOCK) {
                if (sharedLock != null) {
                    return;
                }
                deadline = lockWaited ? start : start + firstWaitMillis * 1_000_000L;
                lockWaited = true;
            }
            String problem = null;
            int reopenings = 0;
            while (true) {
                RandomAccessFile file = null;
                try {
                    Files.createDirectories(lockFile.getParent());
                    Object before = fileKey(lockFile);
                    file = new RandomAccessFile(lockFile.toFile(), "rw"); //$NON-NLS-1$
                    FileLock lock = file.getChannel().tryLock(0, Long.MAX_VALUE, true);
                    if (lock != null && isSameFile(before, fileKey(lockFile))) {
                        synchronized (LOCK) {
                            lockHolder = file;
                            sharedLock = lock;
                            lockedFile = lockFile;
                        }
                        long waited = (System.nanoTime() - start) / 1_000_000L;
                        if (waited >= LOCK_POLL_MILLIS) {
                            LOGGER.info("Shared lock of the web engine data folder taken after {} ms: {}", waited, //$NON-NLS-1$
                                    lockFile);
                        } else {
                            LOGGER.debug("Shared lock of the web engine data folder taken: {}", lockFile); //$NON-NLS-1$
                        }
                        return;
                    }
                    problem = lock == null ? "another process cleans the folder" //$NON-NLS-1$
                            : "the lock file was replaced while this process waited for it"; //$NON-NLS-1$
                    if (lock != null && before == null && !isWindows() && reopenings++ < MAX_REOPENINGS) {
                        // the file was made by this opening: open it again, at once
                        close(file);
                        continue;
                    }
                } catch (IOException | OverlappingFileLockException | SecurityException e) {
                    problem = e.toString();
                }
                close(file);
                if (System.nanoTime() - deadline >= 0) {
                    boolean first;
                    synchronized (LOCK) {
                        first = !lockWarned;
                        lockWarned = true;
                    }
                    if (first) {
                        LOGGER.warn("Could not take the shared lock of the web engine data folder {} ({}): the web " //$NON-NLS-1$
                                + "viewers of this UI go on without it, and a cleanup of another UI may delete the " //$NON-NLS-1$
                                + "data they use", lockFile, problem); //$NON-NLS-1$
                    } else {
                        LOGGER.debug("Shared lock of the web engine data folder {} still not taken ({})", lockFile, //$NON-NLS-1$
                                problem);
                    }
                    return;
                }
                try {
                    Thread.sleep(LOCK_POLL_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    LOGGER.warn("Interrupted while taking the shared lock of the web engine data folder {}", //$NON-NLS-1$
                            lockFile);
                    return;
                }
            }
        }
    }

    /**
     * Releases the shared lock of this process (tests only: in a UI the lock
     * stays until the process ends, and the operating system releases it).
     */
    static void releaseSharedLock() {
        synchronized (LOCK) {
            close(lockHolder);
            lockHolder = null;
            sharedLock = null;
            lockedFile = null;
            lockWaited = false;
            lockWarned = false;
        }
    }

    /**
     * The start of a UI with "Clear browser data on exit" on, before its first
     * {@code Browser} (task T208): deletes in this process what an earlier
     * exit left of the data of the engine ({@link #engineFolders}) and the
     * lock file, unless another UI uses the folder, which is logged as a WARN.
     * The data stays when this process already uses the folder. Logged at
     * INFO when something was deleted, at WARN when something is left.
     *
     * @param program the application name of the UI ({@code Display.getAppName()})
     */
    public static Cleanup cleanUpLeftovers(String program) {
        return cleanUpLeftovers(lockFile(), engineFolders(program));
    }

    /** {@link #cleanUpLeftovers(String)} on the given lock file and folders. */
    static Cleanup cleanUpLeftovers(Path lockFile, List<Path> folders) {
        if (!BrowserDataReaper.hasData(lockFile, folders)) {
            LOGGER.debug("No web engine data to delete at startup ({}, {})", lockFile, folders); //$NON-NLS-1$
            return Cleanup.NOTHING_THERE;
        }
        if (holdsSharedLockOn(lockFile)) {
            LOGGER.debug("This UI uses the web engine data folder: nothing deleted at startup"); //$NON-NLS-1$
            return Cleanup.IN_USE;
        }
        int status = BrowserDataReaper.cleanUpOnce(lockFile, folders);
        switch (status) {
            case BrowserDataReaper.GONE:
                LOGGER.info("Web engine data an earlier exit left was deleted (clear browser data on exit): {}, {}", //$NON-NLS-1$
                        folders, lockFile);
                return Cleanup.DELETED;
            case BrowserDataReaper.IN_USE:
                LOGGER.warn("Another UI still uses the web engine data folder {}: its data stays until an exit or " //$NON-NLS-1$
                        + "a start without another UI (clear browser data on exit)", lockFile.getParent()); //$NON-NLS-1$
                return Cleanup.IN_USE;
            default:
                LOGGER.warn("Could not delete all the web engine data (clear browser data on exit): {} left; the " //$NON-NLS-1$
                        + "next exit or start tries again", existing(lockFile, folders)); //$NON-NLS-1$
                return Cleanup.LEFT;
        }
    }

    /**
     * The exit of a UI with "Clear browser data on exit" on (task T208;
     * {@code LifeCycle}: {@code @PreSave} and the failed boot): starts the
     * helper process that waits for this process and its web engine to end
     * and deletes the data of the engine ({@link #engineFolders}) and the lock
     * file, unless another UI uses the folder. Once per process (later calls
     * return the folder already handed over); nothing when there is no data.
     *
     * @param program the application name of the UI ({@code Display.getAppName()})
     * @return the folder of the lock file handed over, or empty when there is
     *         no data or the helper process could not be started (logged)
     */
    public static Optional<Path> deleteAfterExit(String program) {
        synchronized (LOCK) {
            if (handedOver != null) {
                return Optional.of(handedOver.getParent());
            }
            Path lockFile = lockFile();
            List<Path> folders = engineFolders(program);
            if (!BrowserDataReaper.hasData(lockFile, folders)) {
                LOGGER.debug("No web engine data to delete at exit ({}, {})", lockFile, folders); //$NON-NLS-1$
                return Optional.empty();
            }
            try {
                Process helper = startReaper(ProcessHandle.current().pid(), lockFile, folders);
                handedOver = lockFile;
                LOGGER.info("Web engine data {} is deleted once this process ends, unless another UI uses the folder " //$NON-NLS-1$
                        + "{} (helper process {})", folders, lockFile.getParent(), helper.pid()); //$NON-NLS-1$
                return Optional.of(lockFile.getParent());
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Web engine data {} will not be deleted at exit: {}", folders, e.toString()); //$NON-NLS-1$
                return Optional.empty();
            }
        }
    }

    /**
     * Starts the helper process that deletes the data once process {@code pid}
     * and its web engine ended: a JVM of the Java runtime of this one running
     * {@link BrowserDataReaper}. Its class is copied to a folder of its own
     * next to the folder of {@code lockFile} (a plain JVM cannot read the class
     * path of an OSGi bundle), which the helper deletes last. The helper
     * writes nothing and reads nothing. Its working folder is the one that
     * holds the folder of the lock file, never a folder it deletes, and its
     * class path the name of the folder of its class, relative to it (as the
     * helper of the engine temporary folder, task T241: no class path
     * separator in the path of that folder can split it). A helper that ends
     * while process {@code pid} still runs is logged as a WARN.
     */
    static Process startReaper(long pid, Path lockFile, List<Path> folders) throws IOException {
        if (!BrowserDataReaper.isLockFile(lockFile)) {
            throw new IOException("Not a lock file of the web engine data folder: " + lockFile); //$NON-NLS-1$
        }
        // taken before the helper starts: with its start time, a pid reused once that process ended is not it
        Optional<ProcessHandle> watched = ProcessHandle.of(pid);
        Path lock = lockFile.toAbsolutePath().normalize();
        Path base = lock.getParent().getParent();
        if (base == null) {
            throw new IOException("No folder to run the helper process in: " + lock); //$NON-NLS-1$
        }
        Files.createDirectories(base);
        Path classes = Files.createTempDirectory(base, REAPER_DIR_PREFIX);
        String resource = BrowserDataReaper.class.getSimpleName() + ".class"; //$NON-NLS-1$
        Path classFile = classes.resolve(BrowserDataReaper.class.getName().replace('.', File.separatorChar) + ".class"); //$NON-NLS-1$
        Files.createDirectories(classFile.getParent());
        try (InputStream in = BrowserDataReaper.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Class of the helper process not found: " + resource); //$NON-NLS-1$
            }
            Files.copy(in, classFile);
        } catch (IOException | RuntimeException e) {
            BrowserDataReaper.deleteTree(classes);
            throw e;
        }

        List<String> command = new ArrayList<>();
        command.add(javaExecutable().toString());
        // a small JVM, without the performance data file of the system temporary folder
        command.add("-Xmx16m"); //$NON-NLS-1$
        command.add("-XX:+UseSerialGC"); //$NON-NLS-1$
        command.add("-XX:TieredStopAtLevel=1"); //$NON-NLS-1$
        command.add("-XX:-UsePerfData"); //$NON-NLS-1$
        command.add("-cp"); //$NON-NLS-1$
        command.add(classes.getFileName().toString());
        command.add(BrowserDataReaper.class.getName());
        command.add(Long.toString(pid));
        command.add(lock.toString());
        command.add(classes.toString());
        for (Path folder : folders) {
            command.add(folder.toAbsolutePath().normalize().toString());
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(base.toFile());
        builder.redirectInput(ProcessBuilder.Redirect.from(new File(isWindows() ? "NUL" : "/dev/null"))); //$NON-NLS-1$ //$NON-NLS-2$
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process helper;
        try {
            helper = builder.start();
        } catch (IOException | RuntimeException e) {
            BrowserDataReaper.deleteTree(classes);
            throw e;
        }
        watched.ifPresent(process -> warnIfEndsFirst(helper, process, lock, folders, classes));
        return helper;
    }

    /**
     * Logs a WARN when {@code helper} ends while {@code watched}, the process
     * it waits for, still runs: nothing deletes the data once that process
     * ends (the next start with the option on tries again). In the UI that
     * process is this JVM. A daemon thread waits for the end, with the
     * permissions of the caller, not a stage of {@code Process.onExit} (those
     * run in threads of the common fork-join pool, which have no permission
     * under the security manager of the engine, task T243).
     */
    private static void warnIfEndsFirst(Process helper, ProcessHandle watched, Path lockFile, List<Path> folders,
            Path classes) {
        List<Path> watchedPaths = new ArrayList<>(folders);
        watchedPaths.add(classes);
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
                LOGGER.warn("The helper process {} ended with exit code {} while process {} still runs: the web " //$NON-NLS-1$
                        + "engine data of {} stays after that process ends (left now: {})", helper.pid(), exitCode, //$NON-NLS-1$
                        watched.pid(), lockFile.getParent(), existing(lockFile, watchedPaths));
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
        throw new IOException("No java executable in " + bin); //$NON-NLS-1$
    }

    /** Of {@code lockFile} and {@code folders}, the ones that are there. */
    private static List<Path> existing(Path lockFile, List<Path> folders) {
        List<Path> left = new ArrayList<>();
        if (Files.exists(lockFile, LinkOption.NOFOLLOW_LINKS)) {
            left.add(lockFile);
        }
        for (Path folder : folders) {
            if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
                left.add(folder);
            }
        }
        return left;
    }

    /**
     * Whether the file at the path of the lock is still the one opened:
     * always on Windows (the open file cannot be deleted there, and the system
     * gives no file key), else when its file key is the one it had before the
     * opening.
     */
    private static boolean isSameFile(Object before, Object after) {
        return isWindows() || (before != null && Objects.equals(before, after));
    }

    /** The file key of {@code path} ({@code null} when it is missing or the system gives none). */
    private static Object fileKey(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).fileKey();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static void close(RandomAccessFile file) {
        if (file == null) {
            return;
        }
        try {
            file.close();
        } catch (IOException e) {
            LOGGER.debug("Could not close the lock file of the web engine data folder", e); //$NON-NLS-1$
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }
}
