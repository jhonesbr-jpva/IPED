package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IBookmarks;
import iped.engine.data.BitmapBookmarks;
import iped.engine.data.IPEDSource;
import iped.engine.util.SaveStateThread;

/**
 * Headless tests of {@link CaseBookmarkFiles} (and of its SWTBot copy), with
 * the engine's real {@link SaveStateThread}: a queued save rewrites the state
 * file and rotates the backups as a bookmark edit does, and the restored case
 * folder must match the snapshot in content and modification times.
 *
 * <p>
 * The same holds for the engine's bookmark cookie, which the engine's own
 * {@link BitmapBookmarks} must save to and load from exactly where the guard
 * computes it. The cookies of these tests never reach the real system
 * temporary folder: each test points {@code java.io.basetmpdir} to a folder of
 * its own and puts the property back afterwards.
 */
class CaseBookmarkFilesTest {

    /**
     * Delay of the simulated save: without waiting for the queued saves,
     * {@link CaseBookmarkFiles#restore()} would finish before it writes.
     */
    private static final long SAVE_DELAY_MS = 300;

    /**
     * Modification time given to the index folder of the cookie tests: whole
     * seconds, which every file system keeps.
     */
    private static final long INDEX_TIME = Instant.parse("2020-01-02T03:04:05Z").toEpochMilli();

    /** Last item id of the engine bookmarks the cookie tests write. */
    private static final int LAST_ID = 9;

    private static final String BASE_TMPDIR = "java.io.basetmpdir";

    private static final String TMPDIR = "java.io.tmpdir";

    @TempDir
    Path tmp;

    /** Stands for the system temporary folder, where the engine puts the cookies. */
    private Path systemTemp;

    private String baseTmpDirAsFound;

    private String tmpDirAsFound;

    @BeforeEach
    void sendTheCookiesToAFolderOfTheTest() throws IOException {
        baseTmpDirAsFound = System.getProperty(BASE_TMPDIR);
        tmpDirAsFound = System.getProperty(TMPDIR);
        systemTemp = Files.createDirectories(tmp.resolve("system-temp"));
        System.setProperty(BASE_TMPDIR, systemTemp.toString());
    }

    @AfterEach
    void putTheTemporaryFolderPropertiesBack() {
        restoreProperty(BASE_TMPDIR, baseTmpDirAsFound);
        restoreProperty(TMPDIR, tmpDirAsFound);
    }

    @Test
    void restoreWaitsForTheQueuedSaveAndUndoesTheBackupRotation() throws Exception {
        Path caseDir = tmp.resolve("case");
        Path module = Files.createDirectories(caseDir.resolve(IPEDSource.MODULE_DIR));
        Path state = write(module.resolve(BitmapBookmarks.STATEFILENAME), "state as found", 1);
        Path bkp = Files.createDirectories(module.resolve("bkp"));
        // a full backup set, all older than BKP_INTERVAL: the next save replaces the oldest
        for (int i = 0; i < SaveStateThread.MAX_BACKUPS; i++) {
            write(bkp.resolve("bookmarks." + i + ".bkp.iped"), "backup " + i, 30 - i);
        }
        Map<String, String> asFound = describe(module);

        CaseBookmarkFiles guard = CaseBookmarkFiles.snapshot(List.of(caseDir));
        SaveStateThread.getInstance().saveState(slowSave("edited state"), state.toFile());
        guard.restore();

        assertEquals(asFound, describe(module), "the case must be left as it was found");
    }

    @Test
    void restoreRemovesTheBackupFolderAFirstSaveCreated() throws Exception {
        Path caseDir = tmp.resolve("case");
        Path module = Files.createDirectories(caseDir.resolve(IPEDSource.MODULE_DIR));
        Path state = write(module.resolve(BitmapBookmarks.STATEFILENAME), "state as found", 1);
        Map<String, String> asFound = describe(module);

        CaseBookmarkFiles guard = CaseBookmarkFiles.snapshot(List.of(caseDir));
        // the first save of a case without backups creates bkp/ with a first backup
        SaveStateThread.getInstance().saveState(slowSave("edited state"), state.toFile());
        guard.restore();

        assertEquals(asFound, describe(module), "the backup folder the save created must be gone");
    }

    @Test
    void restoreRecreatesDeletedFilesAndDeletesAddedOnes() throws Exception {
        Path caseDir = tmp.resolve("case");
        Path module = Files.createDirectories(caseDir.resolve(IPEDSource.MODULE_DIR));
        Path state = write(module.resolve(BitmapBookmarks.STATEFILENAME), "state as found", 3);
        Path bkp = Files.createDirectories(module.resolve("bkp"));
        Path kept = write(bkp.resolve("bookmarks.0.bkp.iped"), "backup 0", 5);
        Path lost = write(bkp.resolve("bookmarks.1.bkp.iped"), "backup 1", 4);
        Map<String, String> asFound = describe(module);

        CaseBookmarkFiles guard = CaseBookmarkFiles.snapshot(List.of(caseDir));
        Files.writeString(state, "rewritten", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(kept, FileTime.from(Instant.now()));
        Files.delete(lost);
        Files.writeString(bkp.resolve("bookmarks.2.bkp.iped"), "added", StandardCharsets.UTF_8);
        Files.writeString(module.resolve(BitmapBookmarks.STATEFILENAME + ".tmp"), "partial", StandardCharsets.UTF_8);
        assertNotEquals(asFound, describe(module));
        guard.restore();

        assertEquals(asFound, describe(module));
    }

    @Test
    void theEngineLoadsTheCookieTheGuardComputesInPlaceOfAnOlderStateFile() throws Exception {
        Path caseDir = caseWithIndex();
        assertTheEngineLoadsTheCookie(caseDir, systemTemp);

        // a JVM that has not loaded a case yet has no java.io.basetmpdir, and
        // the engine falls back to java.io.tmpdir
        Path tmpDir = Files.createDirectories(tmp.resolve("tmpdir"));
        System.clearProperty(BASE_TMPDIR);
        System.setProperty(TMPDIR, tmpDir.toString());
        assertTheEngineLoadsTheCookie(caseDir, tmpDir);
    }

    @Test
    void restoreDeletesTheCookieThatASaveOfTheTestFellBackTo() throws Exception {
        Path caseDir = caseWithIndex();
        Path module = caseDir.resolve(IPEDSource.MODULE_DIR);
        Path state = module.resolve(BitmapBookmarks.STATEFILENAME);
        saveWithBookmark(caseDir, "as found", state);
        Files.setLastModifiedTime(state, FileTime.from(Instant.now().minus(Duration.ofDays(1))));
        Map<String, String> caseAsFound = describe(module);
        Map<String, String> tempAsFound = describe(systemTemp);
        Path cookie = CaseBookmarkFiles.cookieOf(caseDir);

        CaseBookmarkFiles guard = CaseBookmarkFiles.snapshot(List.of(caseDir));
        BitmapBookmarks edited = new BitmapBookmarks(caseDir.toFile(), LAST_ID);
        edited.newBookmark("edited by the test");
        File stateFile = state.toFile();
        assertTrue(stateFile.setReadOnly(), "the state file must become read-only");
        try {
            assumeFalse(Files.isWritable(state), "a read-only file stays writable for this user (root): the "
                    + "engine's fallback to the cookie cannot be provoked");
            // the engine cannot open the state file for writing and queues the
            // save to the cookie, as when the antivirus holds the file
            edited.saveState();
            waitUntil("the engine must save to the cookie the guard computes, " + cookie, () -> Files.exists(cookie));
            assertEquals(List.of("edited by the test"),
                    List.copyOf(BitmapBookmarks.load(cookie.toFile()).getBookmarkMap().values()));
        } finally {
            stateFile.setWritable(true);
        }
        guard.restore();

        assertEquals(tempAsFound, describe(systemTemp), "the cookie the test's save wrote must be gone");
        assertEquals(caseAsFound, describe(module), "the case must be left as it was found");
    }

    @Test
    void restoreDeletesTheCookieBackupsTheSaverRotatedNextToIt() throws Exception {
        Path caseDir = caseWithIndex();
        Path module = caseDir.resolve(IPEDSource.MODULE_DIR);
        write(module.resolve(BitmapBookmarks.STATEFILENAME), "state as found", 1);
        Map<String, String> caseAsFound = describe(module);
        Map<String, String> tempAsFound = describe(systemTemp);
        Path cookie = CaseBookmarkFiles.cookieOf(caseDir);
        Path rotated = systemTemp.resolve("bkp").resolve("indexer" + INDEX_TIME + ".0.bkp.iped");

        CaseBookmarkFiles guard = CaseBookmarkFiles.snapshot(List.of(caseDir));
        // two saves that fell back to the cookie: the second one rotates the
        // first into a new bkp/ folder next to the cookie
        SaveStateThread.getInstance().saveState(slowSave("first save"), cookie.toFile());
        SaveStateThread.getInstance().saveState(slowSave("second save"), cookie.toFile());
        waitUntil("the second save must rotate the first cookie into " + rotated, () -> Files.exists(rotated));
        guard.restore();

        assertEquals(tempAsFound, describe(systemTemp), "no cookie, cookie backup or backup folder may be left");
        assertEquals(caseAsFound, describe(module));
    }

    @Test
    void restoreKeepsACookieThatExistedBeforeTheSnapshot() throws Exception {
        Path caseDir = caseWithIndex();
        Path module = caseDir.resolve(IPEDSource.MODULE_DIR);
        write(module.resolve(BitmapBookmarks.STATEFILENAME), "state as found", 2);
        Path cookie = CaseBookmarkFiles.cookieOf(caseDir);
        // the trace of an earlier run killed before its restore
        write(cookie, "cookie of a killed run", 1);
        // the backup of another case's cookie, in the folder the saver rotates cookies into
        Path bkp = Files.createDirectories(systemTemp.resolve("bkp"));
        write(bkp.resolve("indexer42.0.bkp.iped"), "backup of another cookie", 3);
        Map<String, String> caseAsFound = describe(module);
        Map<String, String> tempAsFound = describe(systemTemp);
        Path rotated = bkp.resolve("indexer" + INDEX_TIME + ".1.bkp.iped");

        CaseBookmarkFiles guard = CaseBookmarkFiles.snapshot(List.of(caseDir));
        // a save that fell back to the cookie rotates the old one into bkp/ and writes a new one
        SaveStateThread.getInstance().saveState(slowSave("state of the test"), cookie.toFile());
        waitUntil("the save must rotate the old cookie into " + rotated, () -> Files.exists(rotated));
        guard.restore();

        assertEquals(tempAsFound, describe(systemTemp),
                "the cookie must be left as found, byte for byte, and the other backup untouched");
        assertEquals(caseAsFound, describe(module));
    }

    @Test
    void restorePutsBackTheBackupOfAnotherCookieThatTheRotationReplaced() throws Exception {
        Path caseDir = caseWithIndex();
        Path module = caseDir.resolve(IPEDSource.MODULE_DIR);
        write(module.resolve(BitmapBookmarks.STATEFILENAME), "state as found", 1);
        Path bkp = Files.createDirectories(systemTemp.resolve("bkp"));
        // a full backup set of another cookie: the next rotation replaces its oldest backup
        for (int i = 0; i < SaveStateThread.MAX_BACKUPS; i++) {
            write(bkp.resolve("indexer42." + i + ".bkp.iped"), "backup " + i + " of another cookie", 30 - i);
        }
        Map<String, String> caseAsFound = describe(module);
        Map<String, String> tempAsFound = describe(systemTemp);
        Path cookie = CaseBookmarkFiles.cookieOf(caseDir);
        Path replaced = bkp.resolve("indexer42.0.bkp.iped");

        CaseBookmarkFiles guard = CaseBookmarkFiles.snapshot(List.of(caseDir));
        SaveStateThread.getInstance().saveState(slowSave("first save"), cookie.toFile());
        SaveStateThread.getInstance().saveState(slowSave("second save"), cookie.toFile());
        // the saver gives the backup it replaces the time of the rotation; the
        // attributes are read without opening the file the saver is replacing
        waitUntil("the second save must rotate the first cookie into " + replaced,
                () -> modifiedWithinADay(replaced));
        guard.restore();

        assertEquals(tempAsFound, describe(systemTemp), "the replaced backup must be put back and the cookie gone");
        assertEquals(caseAsFound, describe(module));
    }

    /**
     * Saves one state to the case's state file and a newer one to the cookie the
     * guard computes, in {@code folder}: the engine must load the second.
     */
    private static void assertTheEngineLoadsTheCookie(Path caseDir, Path folder) throws Exception {
        Path cookie = CaseBookmarkFiles.cookieOf(caseDir);
        assertEquals(folder.toAbsolutePath().normalize(), cookie.getParent());
        assertEquals("indexer" + INDEX_TIME + ".iped", cookie.getFileName().toString());
        Path state = caseDir.resolve(IPEDSource.MODULE_DIR).resolve(BitmapBookmarks.STATEFILENAME);
        saveWithBookmark(caseDir, "in the state file", state);
        Files.setLastModifiedTime(state, FileTime.from(Instant.now().minus(Duration.ofDays(1))));
        saveWithBookmark(caseDir, "in the cookie", cookie);
        try {
            BitmapBookmarks loaded = new BitmapBookmarks(caseDir.toFile(), LAST_ID);
            loaded.loadState();
            assertEquals(List.of("in the cookie"), List.copyOf(loaded.getBookmarkMap().values()),
                    "the engine must load the cookie the guard computes, " + cookie);
        } finally {
            Files.deleteIfExists(cookie);
        }
    }

    /** Writes, synchronously, engine bookmarks of the case with one bookmark. */
    private static void saveWithBookmark(Path caseDir, String bookmark, Path file) throws IOException {
        BitmapBookmarks bookmarks = new BitmapBookmarks(caseDir.toFile(), LAST_ID);
        bookmarks.newBookmark(bookmark);
        bookmarks.saveState(file.toFile(), true);
    }

    /** A case folder whose index folder was last modified at {@link #INDEX_TIME}. */
    private Path caseWithIndex() throws IOException {
        Path caseDir = tmp.resolve("case");
        Path index = Files.createDirectories(caseDir.resolve(IPEDSource.MODULE_DIR).resolve(IPEDSource.INDEX_DIR));
        Files.setLastModifiedTime(index, FileTime.fromMillis(INDEX_TIME));
        return caseDir;
    }

    /** Writes a file whose modification time lies {@code daysAgo} days in the past. */
    private static Path write(Path file, String content, int daysAgo) throws IOException {
        Files.writeString(file, content, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(daysAgo))));
        return file;
    }

    /** A state whose save, run by the engine's saver, writes {@code content} after a delay. */
    private static IBookmarks slowSave(String content) {
        return (IBookmarks) Proxy.newProxyInstance(IBookmarks.class.getClassLoader(),
                new Class<?>[] { IBookmarks.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "saveState" -> {
                        Thread.sleep(SAVE_DELAY_MS);
                        Files.writeString(((File) args[0]).toPath(), content, StandardCharsets.UTF_8);
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "slow save of '" + content + "'";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    /**
     * Every entry under {@code root}: files with content (bytes as ISO-8859-1,
     * so serialized states compare too) and modification time, folders by name.
     */
    private static Map<String, String> describe(Path root) throws IOException {
        Map<String, String> entries = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.filter(p -> !p.equals(root)).toList()) {
                String name = root.relativize(path).toString().replace('\\', '/');
                entries.put(name, Files.isDirectory(path) ? "folder"
                        : new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1) + " @ "
                                + Files.getLastModifiedTime(path).toMillis());
            }
        }
        return entries;
    }

    /** Whether a file the saver may be replacing right now was modified in the last day. */
    private static boolean modifiedWithinADay(Path file) {
        try {
            return Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minus(Duration.ofDays(1)));
        } catch (IOException e) {
            return false;
        }
    }

    private static void waitUntil(String message, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(message);
            }
            Thread.sleep(20);
        }
    }

    private static void restoreProperty(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }
}
