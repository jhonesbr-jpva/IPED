package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.engine.data.Item;
import iped.io.SeekableInputStream;
import iped.rcp.api.ItemId;
import iped.utils.FileInputStreamFactory;
import iped.utils.SeekableInputStreamFactory;

/**
 * File export of the results context menu (tasks T115 and T152, parity
 * inventory EX-01, EX-06, EX-07 and EX-10): {@link ItemFileExporter} over
 * synthetic items backed by files, no case needed. Checks the legacy
 * {@code CopyFiles} behavior: the exported files hold the item bytes (sizes
 * around the 1 MiB buffer of the fast copy) and the item modification date,
 * get the legacy names, folders are exported as the case gives their content,
 * the first 1000 items stay in the target folder and each next 1000 go to a
 * numbered subfolder (skipping a number that is taken), the first failure ends
 * the export with its error (also a subfolder that cannot be created, where
 * the legacy loop hangs) and a cancel stops after the item in progress. The
 * same exporter over a real case is checked by {@code ItemExportCaseTest},
 * timed against the Swing export by {@code ItemExportTimingTest} and compared
 * with the Swing output by {@code ExportParityTest}.
 */
class ItemFileExporterTest {

    private static final Date MOD_DATE = new Date(978_307_200_123L); // 2001-01-01T00:00:00.123Z

    @TempDir
    Path tmp;

    private final Map<ItemId, IItem> items = new HashMap<>();
    private final List<ItemId> ids = new ArrayList<>();

    @Test
    void theFilesHoldTheItemBytesAndTheItemModificationDate() throws IOException {
        SplittableRandom random = new SplittableRandom(115);
        int[] sizes = { 0, 1, 4095, (1 << 20) - 1, 1 << 20, (1 << 20) + 17, 3 * (1 << 20) + 5 };
        Map<String, byte[]> expected = new HashMap<>();
        for (int i = 0; i < sizes.length; i++) {
            byte[] bytes = new byte[sizes[i]];
            random.nextBytes(bytes);
            String name = "file" + i + ".bin";
            expected.put(name, bytes);
            add(fileItem(name, bytes, MOD_DATE));
        }

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(), ExportProgress.NONE);

        assertEquals(new ItemFileExporter.Result(sizes.length, null, false), result);
        for (Map.Entry<String, byte[]> entry : expected.entrySet()) {
            Path file = out.resolve(entry.getKey());
            assertArrayEquals(entry.getValue(), Files.readAllBytes(file), "bytes of " + entry.getKey());
            assertModificationDate(MOD_DATE, file);
        }
    }

    @Test
    void anItemWithoutModificationDateKeepsTheCopyTime() throws IOException {
        add(fileItem("no-date.txt", new byte[] { 1, 2, 3 }, null));
        long before = System.currentTimeMillis();

        Path out = tmp.resolve("export");
        ItemFileExporter.export(lookup(), ids, out.toFile(), ExportProgress.NONE);

        long modified = Files.getLastModifiedTime(out.resolve("no-date.txt")).toMillis();
        assertTrue(modified >= before - 5_000, "the copy keeps the time it was written, got " + new Date(modified));
    }

    @Test
    void theNamesAreTheLegacyOnes() throws IOException {
        // the true extension is appended, a taken name gets a number
        add(typedItem("report", "pdf"));
        add(typedItem("report", "pdf"));
        add(typedItem("photo.JPG", "jpg"));
        add(typedItem("archive", null));

        Path out = tmp.resolve("export");
        ItemFileExporter.export(lookup(), ids, out.toFile(), ExportProgress.NONE);

        assertTrue(Files.isRegularFile(out.resolve("report.pdf")));
        assertTrue(Files.isRegularFile(out.resolve("report (1).pdf")));
        assertTrue(Files.isRegularFile(out.resolve("photo.JPG")));
        assertTrue(Files.isRegularFile(out.resolve("archive")));
        assertEquals(4, fileCount(out));
    }

    @Test
    void aFolderIsExportedWithTheContentTheCaseGivesAndAnUnknownIdIsSkipped() throws IOException {
        // the legacy CopyFiles copies every item: a folder without content gives an empty file
        Item folder = new Item();
        folder.setName("folder");
        folder.setIsDir(true);
        folder.setModificationDate(MOD_DATE);
        add(folder);
        ids.add(new ItemId(0, 999)); // unknown id: the lookup gives null
        add(fileItem("after.bin", new byte[] { 42 }, MOD_DATE));

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(), ExportProgress.NONE);

        assertEquals(new ItemFileExporter.Result(2, null, false), result);
        assertTrue(Files.isRegularFile(out.resolve("folder")), "the folder item is exported as a file");
        assertEquals(0, Files.size(out.resolve("folder")));
        assertModificationDate(MOD_DATE, out.resolve("folder"));
        assertArrayEquals(new byte[] { 42 }, Files.readAllBytes(out.resolve("after.bin")));
    }

    @Test
    void theFirstFailureEndsTheExportWithItsError() throws IOException {
        add(fileItem("before.bin", new byte[] { 1 }, MOD_DATE));
        add(failingItem("broken.bin"));
        add(fileItem("after.bin", new byte[] { 42 }, MOD_DATE));

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(), ExportProgress.NONE);

        assertEquals(1, result.exported());
        assertNotNull(result.failure(), "the error the legacy export shows");
        assertEquals("unreadable evidence", result.failure().getMessage());
        assertFalse(result.canceled());
        assertTrue(Files.isRegularFile(out.resolve("before.bin")));
        assertFalse(Files.exists(out.resolve("broken.bin")), "the item that failed to open leaves no file");
        assertFalse(Files.exists(out.resolve("after.bin")), "the export stops at the first failure");
    }

    @Test
    void theFirstThousandItemsStayInTheFolderAndEachNextThousandGoesToANumberedSubfolder() throws IOException {
        int count = 2 * ItemFileExporter.MAX_FILES_PER_SUBDIR + 1;
        for (int i = 0; i < count; i++) {
            add(fileItem("f" + i + ".txt", new byte[] { (byte) i }, null));
        }

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(), ExportProgress.NONE);

        assertEquals(new ItemFileExporter.Result(count, null, false), result);
        assertEquals(ItemFileExporter.MAX_FILES_PER_SUBDIR, fileCount(out));
        assertTrue(Files.isRegularFile(out.resolve("f999.txt")));
        assertEquals(ItemFileExporter.MAX_FILES_PER_SUBDIR, fileCount(out.resolve("1")));
        assertTrue(Files.isRegularFile(out.resolve("1").resolve("f1000.txt")));
        assertEquals(1, fileCount(out.resolve("2")));
        assertTrue(Files.isRegularFile(out.resolve("2").resolve("f2000.txt")));
    }

    @Test
    void aSubfolderNumberTakenByAFileOrAFolderIsSkipped() throws IOException {
        Path out = Files.createDirectories(tmp.resolve("export"));
        Files.createFile(out.resolve("1"));
        Files.createDirectory(out.resolve("2"));
        for (int i = 0; i <= ItemFileExporter.MAX_FILES_PER_SUBDIR; i++) {
            add(fileItem("s" + i + ".txt", new byte[] { (byte) i }, null));
        }

        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(), ExportProgress.NONE);

        assertEquals(new ItemFileExporter.Result(ItemFileExporter.MAX_FILES_PER_SUBDIR + 1, null, false), result);
        assertTrue(Files.isRegularFile(out.resolve("1")), "the file named 1 is left alone");
        assertEquals(0, fileCount(out.resolve("2")), "the folder named 2 is left alone");
        assertTrue(Files.isRegularFile(out.resolve("3").resolve("s1000.txt")));
    }

    @Test
    void aSubfolderThatCannotBeCreatedEndsTheExportWithAnError() throws IOException {
        for (int i = 0; i <= ItemFileExporter.MAX_FILES_PER_SUBDIR; i++) {
            add(fileItem("g" + i + ".txt", new byte[] { (byte) i }, null));
        }
        Path out = tmp.resolve("export");
        // the export folder disappears after the first 1000 files, so no subfolder can be created
        ExportProgress removeTheFolder = new ExportProgress() {
            @Override
            public boolean isCanceled() {
                return false;
            }

            @Override
            public void progress(long done, long total) {
                if (done == ItemFileExporter.MAX_FILES_PER_SUBDIR) {
                    deleteTree(out);
                }
            }
        };

        // the legacy loop tried the next number forever: bound the wait instead of hanging the build
        ItemFileExporter.Result result = assertTimeoutPreemptively(Duration.ofSeconds(60),
                () -> ItemFileExporter.export(lookup(), ids, out.toFile(), removeTheFolder));
        assertEquals(ItemFileExporter.MAX_FILES_PER_SUBDIR, result.exported());
        assertNotNull(result.failure());
        assertTrue(result.failure().getMessage().contains(out.resolve("1").toString()), result.failure().getMessage());
        assertFalse(Files.exists(out));
    }

    @Test
    void cancelStopsAfterTheItemInProgress() throws IOException {
        for (int i = 0; i < 5; i++) {
            add(fileItem("c" + i + ".txt", new byte[] { (byte) i }, null));
        }
        AtomicInteger done = new AtomicInteger();
        ExportProgress cancelAfterTwo = new ExportProgress() {
            @Override
            public boolean isCanceled() {
                return done.get() >= 2;
            }

            @Override
            public void progress(long items, long total) {
                assertEquals(5, total);
                done.set((int) items);
            }
        };

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(), cancelAfterTwo);

        assertEquals(new ItemFileExporter.Result(2, null, true), result);
        assertNull(result.failure());
        assertEquals(2, fileCount(out));
    }

    private void add(IItem item) {
        ItemId id = new ItemId(0, ids.size());
        ids.add(id);
        items.put(id, item);
    }

    private Function<ItemId, IItem> lookup() {
        return items::get;
    }

    /** An item whose content is a file under the temporary folder. */
    private Item fileItem(String name, byte[] bytes, Date modified) throws IOException {
        Path source = Files.createDirectories(tmp.resolve("source"));
        String id = ids.size() + "-" + name;
        Files.write(source.resolve(id), bytes);
        Item item = new Item();
        item.setName(name);
        item.setLength((long) bytes.length);
        item.setModificationDate(modified);
        item.setInputStreamFactory(new FileInputStreamFactory(source));
        item.setIdInDataSource(id);
        return item;
    }

    private Item typedItem(String name, String type) throws IOException {
        Item item = fileItem(name, new byte[] { 7 }, null);
        item.setType(type);
        return item;
    }

    /** An item whose content cannot be opened. */
    static Item failingItem(String name) {
        Item item = new Item();
        item.setName(name);
        item.setInputStreamFactory(new SeekableInputStreamFactory(URI.create("file:///missing/")) {
            @Override
            public SeekableInputStream getSeekableInputStream(String identifier) throws IOException {
                throw new IOException("unreadable evidence");
            }
        });
        item.setIdInDataSource(name);
        return item;
    }

    private static void assertModificationDate(Date expected, Path file) throws IOException {
        long actual = Files.getLastModifiedTime(file).toMillis();
        // file systems keep at least 2 s of precision (FAT); NTFS and ext4 keep the milliseconds
        assertTrue(Math.abs(actual - expected.getTime()) < 2_000,
                file.getFileName() + " modified " + new Date(actual) + ", expected " + expected);
    }

    private static long fileCount(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    private static void deleteTree(Path root) {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
