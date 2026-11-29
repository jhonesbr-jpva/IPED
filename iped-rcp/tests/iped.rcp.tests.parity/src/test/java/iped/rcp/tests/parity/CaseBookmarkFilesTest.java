package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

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
import java.util.stream.Stream;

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
 */
class CaseBookmarkFilesTest {

    /**
     * Delay of the simulated save: without waiting for the queued saves,
     * {@link CaseBookmarkFiles#restore()} would finish before it writes.
     */
    private static final long SAVE_DELAY_MS = 300;

    @TempDir
    Path tmp;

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

    /** Every entry under {@code root}: files with content and modification time, folders by name. */
    private static Map<String, String> describe(Path root) throws IOException {
        Map<String, String> entries = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.filter(p -> !p.equals(root)).toList()) {
                String name = root.relativize(path).toString().replace('\\', '/');
                entries.put(name, Files.isDirectory(path) ? "folder"
                        : Files.readString(path, StandardCharsets.UTF_8) + " @ "
                                + Files.getLastModifiedTime(path).toMillis());
            }
        }
        return entries;
    }
}
