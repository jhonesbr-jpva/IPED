package iped.rcp.core.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * The helper process of the optional cleanup of the data of the web engine
 * (task T208; user decision DS-06(d) of 2026-12-08; inventory MP-12, DV-91),
 * in the mould of the {@code TempFolderReaper} of task T156: started by the
 * exit of a UI with "Clear browser data on exit" on ({@link BrowserDataFolder}),
 * it waits for the process {@code <pid>} of that UI to end, then for the
 * processes of the web engine that UI started (the Edge WebView2 runtime on
 * Windows, the WebKitGTK processes on Linux), and deletes the data of the
 * engine only if no other UI uses it.
 *
 * <p>
 * Every UI that creates a {@code Browser} holds a shared lock on the lock file
 * {@code <lock file>} ({@code ~/.iped/webview/.lock}) until it ends
 * ({@link BrowserDataFolder#ensureExists()}). The helper takes an exclusive
 * lock on it: when another UI holds its shared lock, nothing is deleted
 * ({@link #IN_USE}), and the next start of a UI with the option on tries again.
 * With the exclusive lock it deletes each {@code <engine folder>} whole (the
 * {@code EBWebView} folder of WebView2 in the data folder on Windows; the two
 * XDG folders of the program on Linux), then the lock file, still under the
 * lock, then the folder of the lock file when nothing else is in it. A file
 * still in use (a process of the engine that has not ended yet) is retried
 * for {@link #RETRY_MILLIS} milliseconds, the lock taken again for each try.
 * Last it deletes {@code <classes>}, the folder its own class was copied to.
 *
 * <p>
 * Usage: {@code BrowserDataReaper <pid> <lock file> <classes or -> <engine folder>...};
 * exit status {@link #GONE} when the data is gone (or was not there),
 * {@link #LEFT} when something is left, {@link #BAD_ARGUMENTS},
 * {@link #IN_USE} when another UI uses the folder.
 *
 * <p>
 * It runs in a JVM of its own whose class path is only this class: plain JDK,
 * no other class of the bundle (no nested or anonymous class either), no
 * logging and no output. The start of a UI runs the same deletion in its own
 * process, before its first {@code Browser} ({@link #cleanUpOnce}).
 */
public final class BrowserDataReaper {

    /** Exit status: the data of the engine and the lock file are gone, or were not there. */
    public static final int GONE = 0;

    /** Exit status: something could not be deleted; the next start tries again. */
    public static final int LEFT = 1;

    /** Exit status: the arguments are not the ones of the usage. */
    public static final int BAD_ARGUMENTS = 2;

    /** Exit status: another UI holds the shared lock, so nothing was deleted. */
    public static final int IN_USE = 3;

    /** Name of the lock file, in the data folder ({@code ~/.iped/webview/.lock}). */
    public static final String LOCK_FILE = ".lock"; //$NON-NLS-1$

    /** How long the processes of the web engine of the ended UI are waited for. */
    static final long ENGINE_WAIT_MILLIS = 30_000;

    /** How long files still in use are retried once the processes ended. */
    static final long RETRY_MILLIS = 15_000;

    private static final long RETRY_PAUSE_MILLIS = 500;

    /** The executable of the Edge WebView2 runtime (Windows). */
    private static final String WEBVIEW2_EXECUTABLE = "msedgewebview2.exe"; //$NON-NLS-1$

    /** The executables of WebKitGTK start with it ({@code WebKitWebProcess}, {@code WebKitNetworkProcess}). */
    private static final String WEBKIT_PREFIX = "webkit"; //$NON-NLS-1$

    private BrowserDataReaper() {
    }

    public static void main(String[] args) {
        if (args.length < 3) {
            System.exit(BAD_ARGUMENTS);
        }
        long pid;
        try {
            pid = Long.parseLong(args[0]);
        } catch (NumberFormatException e) {
            System.exit(BAD_ARGUMENTS);
            return;
        }
        Path lockFile = Path.of(args[1]);
        if (!isLockFile(lockFile)) {
            System.exit(BAD_ARGUMENTS);
        }
        Path classes = "-".equals(args[2]) ? null : Path.of(args[2]); //$NON-NLS-1$
        List<Path> folders = new ArrayList<>();
        for (int i = 3; i < args.length; i++) {
            folders.add(Path.of(args[i]));
        }

        Optional<ProcessHandle> process = ProcessHandle.of(pid);
        // taken while the UI runs: the processes of its web engine are its descendants
        List<ProcessHandle> engine = process.isPresent() ? webEngineProcesses(process.get()) : List.of();
        if (process.isPresent()) {
            process.get().onExit().join();
        }
        awaitEnd(engine, ENGINE_WAIT_MILLIS);
        int status = cleanUp(lockFile, folders, RETRY_MILLIS);
        if (classes != null) {
            deleteTree(classes);
        }
        System.exit(status);
    }

    /** Whether {@code path} names a lock file of the data folder: {@value #LOCK_FILE} in a folder. */
    static boolean isLockFile(Path path) {
        Path name = path.getFileName();
        return name != null && LOCK_FILE.equals(name.toString()) && path.getParent() != null;
    }

    /**
     * The processes of the web engine among the descendants of {@code ui}: the
     * Edge WebView2 runtime, whose browser process is a child of the process
     * that made the environment (its other processes are children of it), and
     * the WebKitGTK processes. Never the helpers of the UI (plain JVMs) nor a
     * processing it started.
     */
    static List<ProcessHandle> webEngineProcesses(ProcessHandle ui) {
        List<ProcessHandle> engine = new ArrayList<>();
        List<ProcessHandle> descendants;
        try {
            descendants = ui.descendants().toList();
        } catch (RuntimeException e) {
            return engine;
        }
        for (ProcessHandle descendant : descendants) {
            Optional<String> command;
            try {
                command = descendant.info().command();
            } catch (RuntimeException e) {
                continue;
            }
            if (command.isPresent() && isWebEngineCommand(command.get())) {
                engine.add(descendant);
            }
        }
        return engine;
    }

    /**
     * Whether {@code command}, the executable of a process, is one of the web
     * engine: {@code msedgewebview2.exe}, or a name starting with
     * {@code WebKit} (any case).
     */
    static boolean isWebEngineCommand(String command) {
        String name = command.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return name.equals(WEBVIEW2_EXECUTABLE) || name.startsWith(WEBKIT_PREFIX);
    }

    /** Waits for the end of {@code processes}, {@code millis} milliseconds at most for them all. */
    static void awaitEnd(List<ProcessHandle> processes, long millis) {
        long deadline = System.nanoTime() + millis * 1_000_000L;
        for (ProcessHandle process : processes) {
            long left = (deadline - System.nanoTime()) / 1_000_000L;
            if (left <= 0) {
                return;
            }
            try {
                process.onExit().get(left, TimeUnit.MILLISECONDS);
            } catch (TimeoutException | ExecutionException e) {
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Deletes the data ({@link #cleanUpOnce}), again every half second for
     * {@code retryMillis} milliseconds while something is left.
     *
     * @return {@link #GONE}, {@link #LEFT} or {@link #IN_USE}
     */
    static int cleanUp(Path lockFile, List<Path> folders, long retryMillis) {
        long deadline = System.nanoTime() + retryMillis * 1_000_000L;
        while (true) {
            int status = cleanUpOnce(lockFile, folders);
            if (status != LEFT || System.nanoTime() - deadline >= 0) {
                return status;
            }
            try {
                Thread.sleep(RETRY_PAUSE_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return LEFT;
            }
        }
    }

    /**
     * One try: with nothing there, {@link #GONE}; else takes the exclusive
     * lock of {@code lockFile} (made, with its folder, when missing): held by
     * another UI, {@link #IN_USE}; taken, deletes each of {@code folders}
     * whole, then the lock file while the lock is held, so no UI can take a
     * lock on a file that is no longer in the folder (on Windows a UI holds the
     * file open without sharing its deletion: the deletion then fails, as that
     * UI is about to use the folder, {@link #IN_USE}), and last the folder of
     * the lock file when it is empty (a UI that started meanwhile keeps it).
     *
     * @return {@link #GONE}, {@link #LEFT} or {@link #IN_USE}
     */
    public static int cleanUpOnce(Path lockFile, List<Path> folders) {
        Path lockFolder = lockFile.toAbsolutePath().getParent();
        if (!hasData(lockFile, folders)) {
            deleteIfEmpty(lockFolder);
            return GONE;
        }
        try {
            Files.createDirectories(lockFolder);
        } catch (IOException | RuntimeException e) {
            return LEFT;
        }
        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE)) {
            FileLock lock = channel.tryLock(0, Long.MAX_VALUE, false);
            if (lock == null) {
                return IN_USE;
            }
            boolean complete = true;
            for (Path folder : folders) {
                complete &= deleteTree(folder);
            }
            if (!complete) {
                return LEFT;
            }
            if (!delete(lockFile)) {
                return IN_USE;
            }
        } catch (OverlappingFileLockException e) {
            // this JVM holds a lock on the file: the process that runs this try uses the folder
            return IN_USE;
        } catch (IOException | RuntimeException e) {
            return LEFT;
        }
        deleteIfEmpty(lockFolder);
        return GONE;
    }

    /** Whether the lock file or any of {@code folders} is there. */
    public static boolean hasData(Path lockFile, List<Path> folders) {
        if (Files.exists(lockFile, LinkOption.NOFOLLOW_LINKS)) {
            return true;
        }
        for (Path folder : folders) {
            if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
                return true;
            }
        }
        return false;
    }

    /** Deletes {@code folder} when it is an empty folder; anything in it keeps it. */
    static boolean deleteIfEmpty(Path folder) {
        if (folder == null || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try {
            return Files.deleteIfExists(folder);
        } catch (DirectoryNotEmptyException e) {
            return false;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Deletes {@code root} and everything under it, without following links.
     *
     * @return whether it is gone
     */
    static boolean deleteTree(Path root) {
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        } catch (IOException | UncheckedIOException e) {
            return !Files.exists(root, LinkOption.NOFOLLOW_LINKS);
        } catch (RuntimeException e) {
            return false;
        }
        boolean complete = true;
        for (Path path : paths) {
            complete &= delete(path);
        }
        return complete;
    }

    /** Deletes one file or empty folder, clearing the DOS read-only flag that blocks it on Windows. */
    private static boolean delete(Path path) {
        try {
            Files.deleteIfExists(path);
            return true;
        } catch (AccessDeniedException e) {
            try {
                Files.setAttribute(path, "dos:readonly", Boolean.FALSE, LinkOption.NOFOLLOW_LINKS); //$NON-NLS-1$
                Files.deleteIfExists(path);
                return true;
            } catch (IOException | UnsupportedOperationException | IllegalArgumentException again) {
                return false;
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }
}
