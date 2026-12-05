package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.engine.data.Item;
import iped.io.SeekableInputStream;
import iped.rcp.api.ItemId;
import iped.utils.FileInputStreamFactory;
import iped.utils.SeekableInputStreamFactory;

/**
 * File export of the results table (task T115, parity inventory EX-06; T022):
 * {@link ItemFileExporter} over synthetic items backed by files, no case
 * needed. Checks that the exported files hold the item bytes (sizes around the
 * 1 MiB buffer of the fast copy), carry the item modification date (legacy
 * {@code CopyFiles}), get the legacy names, skip folders and unknown ids, go
 * on after a failed item, use numbered subfolders past 1000 items (skipping a
 * number that is taken, failing when no subfolder can be created) and stop on
 * cancel. The same exporter over a real case is checked by
 * {@code ItemExportCaseTest} and timed against the Swing export by
 * {@code ItemExportTimingTest}.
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
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(),
                ItemFileExporter.Progress.NONE);

        assertEquals(new ItemFileExporter.Result(sizes.length, 0, 0, false), result);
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
        ItemFileExporter.export(lookup(), ids, out.toFile(), ItemFileExporter.Progress.NONE);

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
        ItemFileExporter.export(lookup(), ids, out.toFile(), ItemFileExporter.Progress.NONE);

        assertTrue(Files.isRegularFile(out.resolve("report.pdf")));
        assertTrue(Files.isRegularFile(out.resolve("report (1).pdf")));
        assertTrue(Files.isRegularFile(out.resolve("photo.JPG")));
        assertTrue(Files.isRegularFile(out.resolve("archive")));
        assertEquals(4, fileCount(out));
    }

    @Test
    void foldersAndUnknownIdsAreSkippedAndAFailedItemDoesNotStopTheExport() throws IOException {
        Item folder = new Item();
        folder.setName("folder");
        folder.setIsDir(true);
        add(folder);
        ids.add(new ItemId(0, 999)); // unknown id: the lookup gives null
        add(failingItem("broken.bin"));
        add(fileItem("after.bin", new byte[] { 42 }, MOD_DATE));

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(),
                ItemFileExporter.Progress.NONE);

        assertEquals(new ItemFileExporter.Result(1, 2, 1, false), result);
        assertArrayEquals(new byte[] { 42 }, Files.readAllBytes(out.resolve("after.bin")));
        assertFalse(Files.exists(out.resolve("folder")), "folders are not exported");
    }

    @Test
    void moreThanAThousandItemsGoToNumberedSubfolders() throws IOException {
        for (int i = 0; i < ItemFileExporter.MAX_FILES_PER_SUBDIR + 1; i++) {
            add(fileItem("f" + i + ".txt", new byte[] { (byte) i }, null));
        }

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(),
                ItemFileExporter.Progress.NONE);

        assertEquals(ItemFileExporter.MAX_FILES_PER_SUBDIR + 1, result.copied());
        assertEquals(ItemFileExporter.MAX_FILES_PER_SUBDIR, fileCount(out.resolve("1")));
        assertEquals(1, fileCount(out.resolve("2")));
        assertTrue(Files.isRegularFile(out.resolve("2").resolve("f1000.txt")));
    }

    @Test
    void aSubfolderNumberTakenByAFileOrAFolderIsSkipped() throws IOException {
        Path out = Files.createDirectories(tmp.resolve("export"));
        Files.createFile(out.resolve("1"));
        Files.createDirectory(out.resolve("2"));
        add(fileItem("first.txt", new byte[] { 1 }, null));
        for (int i = 1; i < ItemFileExporter.MAX_FILES_PER_SUBDIR; i++) {
            ids.add(new ItemId(0, 100_000 + i)); // unknown ids: skipped, so the test stays fast
        }
        add(fileItem("last.txt", new byte[] { 2 }, null));

        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(),
                ItemFileExporter.Progress.NONE);

        assertEquals(new ItemFileExporter.Result(2, ItemFileExporter.MAX_FILES_PER_SUBDIR - 1, 0, false), result);
        assertTrue(Files.isRegularFile(out.resolve("1")), "the file named 1 is left alone");
        assertEquals(0, fileCount(out.resolve("2")), "the folder named 2 is left alone");
        assertTrue(Files.isRegularFile(out.resolve("3").resolve("first.txt")));
        assertTrue(Files.isRegularFile(out.resolve("4").resolve("last.txt")));
    }

    @Test
    void aSubfolderThatCannotBeCreatedEndsTheExport() {
        for (int i = 0; i <= ItemFileExporter.MAX_FILES_PER_SUBDIR; i++) {
            ids.add(new ItemId(0, i)); // never looked up: the export ends before the first item
        }
        Path out = tmp.resolve("export");
        // the export folder disappears before the first subfolder, so no number can be created
        ItemFileExporter.Progress removeTheFolder = new ItemFileExporter.Progress() {
            @Override
            public boolean isCanceled() {
                try {
                    Files.deleteIfExists(out);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return false;
            }

            @Override
            public void worked() {
                // nothing to report
            }
        };

        // the legacy loop tried the next number forever: bound the wait instead of hanging the build
        IOException error = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> assertThrows(IOException.class,
                () -> ItemFileExporter.export(lookup(), ids, out.toFile(), removeTheFolder)));
        assertTrue(error.getMessage().contains(out.resolve("1").toString()), error.getMessage());
        assertFalse(Files.exists(out));
    }

    @Test
    void cancelStopsBeforeTheNextItem() throws IOException {
        for (int i = 0; i < 5; i++) {
            add(fileItem("c" + i + ".txt", new byte[] { (byte) i }, null));
        }
        AtomicInteger worked = new AtomicInteger();
        ItemFileExporter.Progress cancelAfterTwo = new ItemFileExporter.Progress() {
            @Override
            public boolean isCanceled() {
                return worked.get() >= 2;
            }

            @Override
            public void worked() {
                worked.incrementAndGet();
            }
        };

        Path out = tmp.resolve("export");
        ItemFileExporter.Result result = ItemFileExporter.export(lookup(), ids, out.toFile(), cancelAfterTwo);

        assertEquals(new ItemFileExporter.Result(2, 0, 0, true), result);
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
    private static Item failingItem(String name) {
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
        try (var files = Files.list(dir)) {
            return files.filter(Files::isRegularFile).count();
        }
    }
}
