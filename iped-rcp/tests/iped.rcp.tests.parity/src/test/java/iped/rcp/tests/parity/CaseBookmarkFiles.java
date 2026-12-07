package iped.rcp.tests.parity;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.DirectoryNotEmptyException;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * The same goes for the engine's bookmark cookie of each case
 * ({@link #cookieOf(Path)}). When {@code iped/bookmarks.iped} cannot be opened
 * for writing at the moment of a save (on Windows, the antivirus or another
 * writer holding the file just written is enough),
 * {@link BitmapBookmarks#saveState()} writes the state to that cookie in the
 * system temporary folder instead, through the same saver (its temporary file
 * and the backups rotated into a {@code bkp/} folder next to it included), and
 * {@link BitmapBookmarks#loadState()} prefers the cookie whenever it is newer
 * than the state file. Its name only depends on the modification time of the
 * case's index, which every copy of a case keeps: a cookie left behind leaks
 * the test's bookmarks into the next load of any copy, the read-only reference
 * case included.
 *
 * <p>
 * {@link #snapshot(Collection)} records the content and the timestamps of
 * those files, the cookie side included. {@link #restore()} first waits until
 * the saves queued in this JVM are written, then writes each recorded file
 * back with its timestamps (the engine picks the backup to replace by
 * modification time) and deletes the files that did not exist. It goes over
 * the cookie side right after that wait and again after writing the case's
 * files back, so that a save falling back to the cookie while the state file
 * is rewritten cannot leave one. A cookie that already exists at snapshot time
 * is the trace of an earlier run killed before its restore: it is kept as
 * found, byte for byte, and a warning names it.
 *
 * <p>
 * The SWTBot bundle has a copy of this class
 * ({@code iped.rcp.tests.swtbot.CaseBookmarkFiles}): an OSGi test bundle and
 * this plain-JVM harness cannot share classes. {@link CaseBookmarkFilesTest}
 * covers the logic of both; keep the two copies identical.
 */
final class CaseBookmarkFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(CaseBookmarkFiles.class);

    /** Backup folder of the engine ({@code SaveStateThread.BKP_DIR}, private there). */
    private static final String BKP_DIR = "bkp";

    /** Name suffix of the backups the engine's saver rotates into {@link #BKP_DIR}. */
    private static final String BKP_SUFFIX = ".bkp.iped";

    /** Suffix of the temporary file the engine's saver writes and then renames. */
    private static final String TMP_SUFFIX = ".tmp";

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

    /** Every file of the cases that existed, by absolute path. */
    private final Map<Path, FileState> recorded = new LinkedHashMap<>();

    /**
     * Cookie of each case and its temporary file, recorded whether they exist or
     * not. Copies of one case share a cookie.
     */
    private final Set<Path> cookieFiles = new LinkedHashSet<>();

    /**
     * Name of each cookie without its extension, which the saver uses to name
     * the cookie's backups ({@code indexer<time>.<n>.bkp.iped}).
     */
    private final Set<String> cookieBaseNames = new LinkedHashSet<>();

    /** Backup folder next to each cookie, recorded whether it exists or not. */
    private final Set<Path> cookieBackupFolders = new LinkedHashSet<>();

    /** Backup folders next to the cookies that existed. */
    private final Set<Path> existingCookieFolders = new HashSet<>();

    /**
     * Every cookie file and every backup in a folder next to a cookie that
     * existed, by absolute path. That folder is shared by the cookies of every
     * case, so it may hold backups of other cases; the saver replaces the oldest
     * of them once the folder holds {@link SaveStateThread#MAX_BACKUPS}.
     */
    private final Map<Path, FileState> recordedCookies = new LinkedHashMap<>();

    private CaseBookmarkFiles() {
    }

    /**
     * Records the bookmark files of the given cases, their cookies included.
     * Saves already queued are written first, so the snapshot holds what
     * earlier code meant to save.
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
            guard.stateFiles.add(state.resolveSibling(state.getFileName() + TMP_SUFFIX));
            guard.backupFolders.add(module.resolve(BKP_DIR));

            Path cookie = cookieOf(caseDir);
            String name = cookie.getFileName().toString();
            guard.cookieFiles.add(cookie);
            guard.cookieFiles.add(cookie.resolveSibling(name + TMP_SUFFIX));
            guard.cookieBaseNames.add(name.substring(0, name.lastIndexOf('.')));
            guard.cookieBackupFolders.add(cookie.resolveSibling(BKP_DIR));
        }
        for (Path file : guard.stateFiles) {
            if (Files.isRegularFile(file)) {
                record(file, guard.recorded);
            }
        }
        for (Path folder : guard.backupFolders) {
            if (Files.isDirectory(folder)) {
                guard.existingFolders.add(folder);
                for (Path file : filesUnder(folder)) {
                    record(file, guard.recorded);
                }
            }
        }
        for (Path file : guard.cookieFiles) {
            if (Files.isRegularFile(file)) {
                if (file.getFileName().toString().endsWith(TMP_SUFFIX)) {
                    LOGGER.warn("The temporary file {} of the engine's bookmark cookie already exists, the trace of an "
                            + "earlier run killed before its restore; it is kept as found", file);
                } else {
                    LOGGER.warn("The engine's bookmark cookie {} already exists, the trace of an earlier run killed "
                            + "before its restore. It is kept as found, but while it is newer than "
                            + "iped/bookmarks.iped the engine loads it in place of the bookmarks of every copy of "
                            + "the case, the reference case included: move it away", file);
                }
                record(file, guard.recordedCookies);
            }
        }
        for (Path folder : guard.cookieBackupFolders) {
            if (Files.isDirectory(folder)) {
                guard.existingCookieFolders.add(folder);
                for (Path file : backupsIn(folder)) {
                    record(file, guard.recordedCookies);
                }
            }
        }
        return guard;
    }

    /**
     * The engine's bookmark cookie of a case, computed as
     * {@code BitmapBookmarks.updateCookie()} computes it, from the system
     * properties of this JVM: {@code indexer<last modification of iped/index, in
     * milliseconds>.iped} in {@code java.io.basetmpdir}, else in
     * {@code java.io.tmpdir}. The engine sets {@code java.io.basetmpdir} to the
     * original {@code java.io.tmpdir} when it loads the first case of the JVM,
     * before it points {@code java.io.tmpdir} to its own temporary folder.
     *
     * @param caseDir case folder (the folder holding {@code iped/})
     * @return the absolute path of the cookie, which may not exist
     */
    static Path cookieOf(Path caseDir) {
        long date = new File(caseDir.toFile(), IPEDSource.MODULE_DIR + "/" + IPEDSource.INDEX_DIR).lastModified();
        String tempdir = System.getProperty("java.io.basetmpdir");
        if (tempdir == null) {
            tempdir = System.getProperty("java.io.tmpdir");
        }
        return new File(tempdir, "indexer" + date + BitmapBookmarks.EXT).toPath().toAbsolutePath().normalize();
    }

    /**
     * Waits for the saves queued in this JVM, then puts every recorded file
     * back as it was and deletes the files and the backup folders that did not
     * exist, the cookies of the cases included. Tries every file even when one
     * fails.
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
        // the sooner a cookie of the test is gone, the shorter the time in which
        // a load (a near-live reload) prefers it; the second pass below reports
        // what still fails
        restoreCookies(new ArrayList<>());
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
        // a save that fell back to the cookie while the state file was written back
        restoreCookies(failures);
        if (!written) {
            failures.add("the engine's bookmark saver did not write its queued saves within " + SAVE_TIMEOUT
                    + ", so a late save may still change the files");
        }
        if (!failures.isEmpty()) {
            throw new IOException("bookmark files not restored: " + failures);
        }
    }

    /**
     * Puts the cookie side back as recorded: deletes the cookies, their
     * temporary files and the cookie backups that did not exist, puts back
     * every recorded one and removes a backup folder that did not exist once it
     * is empty. Backups of other cookies that appeared meanwhile are left alone.
     */
    private void restoreCookies(List<String> failures) {
        for (Path folder : cookieBackupFolders) {
            if (Files.isDirectory(folder)) {
                try {
                    for (Path file : backupsIn(folder)) {
                        if (!recordedCookies.containsKey(file) && isBackupOfACookie(file)) {
                            delete(file, failures);
                        }
                    }
                } catch (IOException e) {
                    failures.add(folder + ": " + e);
                }
            }
        }
        for (Path file : cookieFiles) {
            if (!recordedCookies.containsKey(file) && Files.exists(file)) {
                LOGGER.info("Deleting {}: a bookmark save fell back to the engine's cookie during the test "
                        + "(iped/bookmarks.iped could not be opened for writing at that moment)", file);
                delete(file, failures);
            }
        }
        for (Map.Entry<Path, FileState> file : recordedCookies.entrySet()) {
            try {
                putBack(file.getKey(), file.getValue());
            } catch (IOException e) {
                failures.add(file.getKey() + ": " + e);
            }
        }
        for (Path folder : cookieBackupFolders) {
            if (!existingCookieFolders.contains(folder) && Files.isDirectory(folder)) {
                try {
                    Files.delete(folder);
                } catch (DirectoryNotEmptyException e) {
                    // something else put files there meanwhile: not the test's to remove
                } catch (IOException e) {
                    failures.add(folder + ": " + e);
                }
            }
        }
    }

    /** Whether the saver named a backup after one of the recorded cookies. */
    private boolean isBackupOfACookie(Path file) {
        String name = file.getFileName().toString();
        return cookieBaseNames.stream().anyMatch(base -> name.startsWith(base + "."));
    }

    private static void record(Path file, Map<Path, FileState> into) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
        into.put(file, new FileState(Files.readAllBytes(file), attributes.lastModifiedTime(),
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

    /**
     * The backups directly in {@code folder}, the files the engine's saver
     * counts and replaces there ({@code SaveStateThread.backupAndDelete}).
     */
    private static List<Path> backupsIn(Path folder) throws IOException {
        try (Stream<Path> list = Files.list(folder)) {
            return list.filter(p -> p.getFileName().toString().endsWith(BKP_SUFFIX)).filter(Files::isRegularFile)
                    .map(p -> p.toAbsolutePath().normalize()).toList();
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
