package iped.rcp.core.session;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * The helper process of {@link EngineTempFolder} (task T156, inventory
 * CI-03): waits for the process {@code <pid>} to end, then deletes the engine
 * temporary folder {@code <folder>} as the legacy {@code Bootstrap} deletes
 * the one of its child JVM ({@code cleanTempFolder}): everything but an
 * {@code index} subfolder, then the folder itself unless that subfolder is
 * there. Files still in use (a server process of the ended JVM that has not
 * ended yet) are retried for {@link #RETRY_MILLIS} milliseconds. Last it
 * deletes {@code <classes>}, the folder its own class was copied to.
 *
 * <p>
 * Before it deletes the folder, it stops the processes the ended one recorded
 * in it ({@link #PROCESSES_FILE}) that still run: a process that was killed
 * did not stop them itself ({@link #stopRecordedProcesses}).
 *
 * <p>
 * Usage: {@code TempFolderReaper <pid> <folder> [<classes>]}; exit status 0
 * when the folder is gone, 1 when something is left, 2 for bad arguments.
 *
 * <p>
 * It runs in a JVM of its own whose class path is only this class: plain JDK,
 * no other class of the bundle (no nested or anonymous class either), no
 * logging and no output.
 */
public final class TempFolderReaper {

    /** How long files still in use are retried after the process ended. */
    static final long RETRY_MILLIS = 30_000;

    private static final long RETRY_PAUSE_MILLIS = 500;

    /**
     * The file, in a direct subfolder of the engine temporary folder, that
     * names the processes that work in that subfolder: a line
     * {@code <pid> <start>} for each, the start in epoch milliseconds
     * ({@link EngineTempFolder#recordProcesses}).
     */
    static final String PROCESSES_FILE = "processes.txt"; //$NON-NLS-1$

    /** How long the recorded processes are waited for once they were told to end. */
    static final long STOP_MILLIS = 15_000;

    /** The subfolder the legacy {@code cleanTempFolder} keeps. */
    private static final String INDEX = "index"; //$NON-NLS-1$

    private TempFolderReaper() {
    }

    public static void main(String[] args) {
        if (args.length < 2) {
            System.exit(2);
        }
        long pid;
        try {
            pid = Long.parseLong(args[0]);
        } catch (NumberFormatException e) {
            System.exit(2);
            return;
        }
        Path folder = Path.of(args[1]);
        Path classes = args.length > 2 ? Path.of(args[2]) : null;

        Optional<ProcessHandle> process = ProcessHandle.of(pid);
        if (process.isPresent()) {
            process.get().onExit().join();
        }
        stopRecordedProcesses(folder, STOP_MILLIS);
        boolean deleted = deleteWithRetries(folder, RETRY_MILLIS);
        if (classes != null) {
            deleteTree(classes);
        }
        System.exit(deleted ? 0 : 1);
    }

    /**
     * Stops, with their descendants, the processes recorded in the direct
     * subfolders of {@code folder} ({@link #PROCESSES_FILE}) that still run,
     * and waits for their end, {@code waitMillis} milliseconds at most for them
     * all. The office of the Office viewer (task T095) is such a process: the
     * exit of the UI and the shutdown hook of its JVM stop it, but it outlives
     * a UI that was killed, and the files of its profile stay in use. The
     * recorded process is the one with the recorded pid and the recorded start:
     * never another one that got the pid later, and never one found by its
     * name. After an exit of the UI none of them runs.
     *
     * @return how many processes were told to end
     */
    static int stopRecordedProcesses(Path folder, long waitMillis) {
        List<ProcessHandle> running = new ArrayList<>();
        for (Path file : processesFiles(folder)) {
            List<String> lines;
            try {
                lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                continue;
            }
            for (String line : lines) {
                ProcessHandle process = recordedProcess(line);
                if (process != null) {
                    running.addAll(process.descendants().toList());
                    running.add(process);
                }
            }
        }
        for (ProcessHandle process : running) {
            process.destroyForcibly();
        }
        long deadline = System.nanoTime() + waitMillis * 1_000_000L;
        for (ProcessHandle process : running) {
            try {
                process.onExit().get(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS);
            } catch (TimeoutException | ExecutionException e) {
                // still there: its files are retried
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return running.size();
    }

    /** The {@link #PROCESSES_FILE} of the direct subfolders of {@code folder} that have one. */
    private static List<Path> processesFiles(Path folder) {
        List<Path> files = new ArrayList<>();
        List<Path> children;
        try (Stream<Path> list = Files.list(folder)) {
            children = list.toList();
        } catch (IOException | UncheckedIOException e) {
            return files;
        }
        for (Path child : children) {
            Path file = child.resolve(PROCESSES_FILE);
            if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                files.add(file);
            }
        }
        return files;
    }

    /**
     * The process of a line {@code <pid> <start>} of a {@link #PROCESSES_FILE}
     * that still runs, or {@code null}: it ended, its pid is now the one of a
     * process with another start (or whose start the system does not tell), or
     * the line is no such line (cut by the end of the process that wrote it).
     */
    private static ProcessHandle recordedProcess(String line) {
        String[] parts = line.split(" "); //$NON-NLS-1$
        if (parts.length != 2) {
            return null;
        }
        long pid;
        long start;
        try {
            pid = Long.parseLong(parts[0]);
            start = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
        Optional<ProcessHandle> process = ProcessHandle.of(pid);
        if (process.isEmpty() || !process.get().isAlive()) {
            return null;
        }
        Optional<Instant> started = process.get().info().startInstant();
        return started.isPresent() && started.get().toEpochMilli() == start ? process.get() : null;
    }

    /**
     * Deletes {@code folder} ({@link #deleteFolder}), again every half second
     * for {@code retryMillis} milliseconds while something is left.
     *
     * @return whether nothing that should go is left
     */
    static boolean deleteWithRetries(Path folder, long retryMillis) {
        long deadline = System.nanoTime() + retryMillis * 1_000_000L;
        while (true) {
            if (deleteFolder(folder)) {
                return true;
            }
            if (System.nanoTime() - deadline >= 0) {
                return false;
            }
            try {
                Thread.sleep(RETRY_PAUSE_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * One pass of the legacy {@code cleanTempFolder}: deletes everything in
     * {@code folder} but an {@code index} subfolder, then the folder unless
     * that subfolder is there.
     *
     * @return whether nothing that should go is left
     */
    static boolean deleteFolder(Path folder) {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return !Files.exists(folder, LinkOption.NOFOLLOW_LINKS);
        }
        boolean complete = true;
        List<Path> children;
        try (Stream<Path> list = Files.list(folder)) {
            children = list.toList();
        } catch (IOException | UncheckedIOException e) {
            return false;
        }
        for (Path child : children) {
            if (!INDEX.equals(child.getFileName().toString())) {
                complete &= deleteTree(child);
            }
        }
        if (Files.exists(folder.resolve(INDEX), LinkOption.NOFOLLOW_LINKS)) {
            return complete;
        }
        return complete && delete(folder);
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
        } catch (IOException e) {
            return false;
        }
    }
}
