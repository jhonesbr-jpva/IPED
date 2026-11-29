package iped.rcp.tests.parity;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import iped.data.IBookmarks;
import iped.engine.data.BitmapBookmarks;
import iped.engine.data.IPEDSource;
import iped.engine.util.SaveStateThread;

/**
 * Puts back, byte for byte, the bookmark files that a test makes the engine
 * rewrite in a case: {@code iped/bookmarks.iped}, its temporary
 * {@code bookmarks.iped.tmp} and the backups that {@link SaveStateThread}
 * rotates into {@code iped/bkp/}. Deleting a test bookmark is not enough to
 * leave a case as it was found: every bookmark edit rewrites the state file,
 * and an asynchronous save also replaces the oldest backup once per
 * {@link SaveStateThread#BKP_INTERVAL}.
 *
 * <p>
 * {@link #snapshot(Collection)} records the content and the timestamps of
 * those files. {@link #restore()} first waits until the saves queued in this
 * JVM are written, then writes each recorded file back with its timestamps
 * (the engine picks the backup to replace by modification time) and deletes
 * the files that did not exist.
 *
 * <p>
 * The SWTBot bundle has a copy of this class
 * ({@code iped.rcp.tests.swtbot.CaseBookmarkFiles}): an OSGi test bundle and
 * this plain-JVM harness cannot share classes. {@link CaseBookmarkFilesTest}
 * covers the logic of both; keep the two copies identical.
 */
final class CaseBookmarkFiles {

    /** Backup folder of the engine ({@code SaveStateThread.BKP_DIR}, private there). */
    private static final String BKP_DIR = "bkp";

    /** How long the queued asynchronous saves may take to be written. */
    private static final Duration SAVE_TIMEOUT = Duration.ofMinutes(2);

    /** Content and timestamps of a recorded file. */
    private record FileState(byte[] content, FileTime modified, FileTime created) {
    }

    /** State file and temporary file of each case, recorded whether they exist or not. */
    private final List<Path> stateFiles = new ArrayList<>();

    /** Backup folder of each case, recorded whether it exists or not. */
    private final List<Path> backupFolders = new ArrayList<>();

    /** Backup folders that existed. */
    private final Set<Path> existingFolders = new HashSet<>();

    /** Every file that existed, by absolute path. */
    private final Map<Path, FileState> recorded = new LinkedHashMap<>();

    private CaseBookmarkFiles() {
    }

    /**
     * Records the bookmark files of the given cases. Saves already queued are
     * written first, so the snapshot holds what earlier code meant to save.
     *
     * @param caseDirs case folders (the folders holding {@code iped/})
     * @return the guard to {@link #restore()} once the test is done
     * @throws IOException          if a file cannot be read
     * @throws InterruptedException if interrupted while the queued saves are
     *                              written
     */
    static CaseBookmarkFiles snapshot(Collection<Path> caseDirs) throws IOException, InterruptedException {
        if (!awaitQueuedSaves()) {
            throw new IllegalStateException("the engine's bookmark saver did not write its queued saves within "
                    + SAVE_TIMEOUT + "; the bookmark files cannot be recorded");
        }
        CaseBookmarkFiles guard = new CaseBookmarkFiles();
        for (Path caseDir : caseDirs) {
            Path module = caseDir.toAbsolutePath().normalize().resolve(IPEDSource.MODULE_DIR);
            Path state = module.resolve(BitmapBookmarks.STATEFILENAME);
            guard.stateFiles.add(state);
            guard.stateFiles.add(state.resolveSibling(state.getFileName() + ".tmp"));
            guard.backupFolders.add(module.resolve(BKP_DIR));
        }
        for (Path file : guard.stateFiles) {
            if (Files.isRegularFile(file)) {
                guard.record(file);
            }
        }
        for (Path folder : guard.backupFolders) {
            if (Files.isDirectory(folder)) {
                guard.existingFolders.add(folder);
                for (Path file : filesUnder(folder)) {
                    guard.record(file);
                }
            }
        }
        return guard;
    }

    /**
     * Waits for the saves queued in this JVM, then puts every recorded file
     * back as it was and deletes the files and the backup folders that did not
     * exist. Tries every file even when one fails.
     *
     * @throws IOException          listing every file that could not be put
     *                              back, or when the queued saves were not
     *                              written in time (a late save could undo the
     *                              restore)
     * @throws InterruptedException if interrupted while the queued saves are
     *                              written
     */
    void restore() throws IOException, InterruptedException {
        boolean written = awaitQueuedSaves();
        List<String> failures = new ArrayList<>();
        for (Path folder : backupFolders) {
            if (Files.isDirectory(folder)) {
                for (Path file : filesUnder(folder)) {
                    if (!recorded.containsKey(file)) {
                        delete(file, failures);
                    }
                }
            }
        }
        for (Path file : stateFiles) {
            if (!recorded.containsKey(file)) {
                delete(file, failures);
            }
        }
        for (Map.Entry<Path, FileState> file : recorded.entrySet()) {
            try {
                putBack(file.getKey(), file.getValue());
            } catch (IOException e) {
                failures.add(file.getKey() + ": " + e);
            }
        }
        for (Path folder : backupFolders) {
            if (!existingFolders.contains(folder) && Files.exists(folder)) {
                deleteTree(folder, failures);
            }
        }
        if (!written) {
            failures.add("the engine's bookmark saver did not write its queued saves within " + SAVE_TIMEOUT
                    + ", so a late save may still change the files");
        }
        if (!failures.isEmpty()) {
            throw new IOException("bookmark files not restored: " + failures);
        }
    }

    private void record(Path file) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
        recorded.put(file, new FileState(Files.readAllBytes(file), attributes.lastModifiedTime(),
                attributes.creationTime()));
    }

    private static void putBack(Path file, FileState state) throws IOException {
        if (!Files.isRegularFile(file) || !Arrays.equals(state.content(), Files.readAllBytes(file))) {
            Files.createDirectories(file.getParent());
            Files.write(file, state.content());
        }
        Files.getFileAttributeView(file, BasicFileAttributeView.class).setTimes(state.modified(), null,
                state.created());
    }

    /**
     * Waits until the engine's {@link SaveStateThread} has written every save
     * queued so far. It writes the queued states one at a time, in the order
     * they were queued, so reaching a no-op state queued now means that every
     * earlier save has finished, its backup rotation included.
     *
     * @return false when the saver did not get there within
     *         {@link #SAVE_TIMEOUT}
     */
    private static boolean awaitQueuedSaves() throws InterruptedException {
        SaveStateThread saver = SaveStateThread.getInstance();
        if (!saver.isAlive()) {
            return true; // a stopped saver writes nothing any more
        }
        CountDownLatch reached = new CountDownLatch(1);
        IBookmarks marker = (IBookmarks) Proxy.newProxyInstance(IBookmarks.class.getClassLoader(),
                new Class<?>[] { IBookmarks.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "saveState" -> {
                        reached.countDown();
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "queued-saves marker";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        // a file that never exists: for it the saver only tries to rename the
        // temporary file the marker never writes
        File target = new File(new File(System.getProperty("java.io.tmpdir"), "iped-rcp-saves-" + UUID.randomUUID()),
                "marker");
        saver.saveState(marker, target);
        return reached.await(SAVE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static List<Path> filesUnder(Path folder) throws IOException {
        try (Stream<Path> walk = Files.walk(folder)) {
            return walk.filter(Files::isRegularFile).map(p -> p.toAbsolutePath().normalize()).toList();
        }
    }

    private static void delete(Path file, List<String> failures) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            failures.add(file + ": " + e);
        }
    }

    private static void deleteTree(Path root, List<String> failures) {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                delete(path, failures);
            }
        } catch (IOException e) {
            failures.add(root + ": " + e);
        }
    }
}
