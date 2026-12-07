package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.apache.commons.compress.archivers.zip.X000A_NTFS;
import org.apache.commons.compress.archivers.zip.X5455_ExtendedTimestamp;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.engine.data.Item;
import iped.rcp.api.ItemId;
import iped.utils.FileInputStreamFactory;

/**
 * ZIP export of the checked items (task T152, parity inventory EX-07):
 * {@link ItemZipExporter} over synthetic items backed by files, no case
 * needed. Checks the legacy {@code ExportFilesToZip} output: the {@code .zip}
 * extension added when missing, a folder entry {@code 1/}, {@code 2/}, ...
 * before each 1000 items, the entries named after the items as they are (no
 * extension added, a repeated name kept), the item bytes, the dates of the
 * item in the extended timestamp and NTFS extra fields, a read error that
 * leaves the entry with what was read and goes on, the MD5 of the file and a
 * cancel that gives no MD5.
 */
class ItemZipExporterTest {

    private static final Date MODIFIED = new Date(978_307_200_123L); // 2001-01-01T00:00:00.123Z
    private static final Date ACCESSED = new Date(1_009_843_200_456L); // 2002-01-01T00:00:00.456Z
    private static final Date CREATED = new Date(946_684_800_789L); // 2000-01-01T00:00:00.789Z

    @TempDir
    Path tmp;

    private final Map<ItemId, IItem> items = new HashMap<>();
    private final List<ItemId> ids = new ArrayList<>();

    @Test
    void theEntriesAreTheLegacyOnes() throws IOException {
        Item dated = fileItem("a.txt", new byte[] { 1, 2, 3 });
        dated.setModificationDate(MODIFIED);
        dated.setAccessDate(ACCESSED);
        dated.setCreationDate(CREATED);
        add(dated);
        add(fileItem("a.txt", new byte[] { 4 }));
        Item typed = fileItem("report", new byte[] { 5, 6 });
        typed.setType("pdf");
        add(typed);

        ItemZipExporter.Result result = ItemZipExporter.export(lookup(), ids, tmp.resolve("out").toFile(),
                ExportProgress.NONE);

        File zip = tmp.resolve("out.zip").toFile();
        assertEquals(zip.getAbsoluteFile(), result.file().getAbsoluteFile(), "the legacy .zip extension");
        assertEquals(3, result.exported());
        assertNull(result.failure());
        assertFalse(result.canceled());
        assertEquals(md5(zip.toPath()), result.md5(), "the MD5 of the file, upper case");

        try (ZipFile file = open(zip)) {
            List<ZipArchiveEntry> entries = Collections.list(file.getEntriesInPhysicalOrder());
            assertEquals(List.of("1/", "1/a.txt", "1/a.txt", "1/report"),
                    entries.stream().map(ZipArchiveEntry::getName).toList());
            assertTrue(entries.get(0).isDirectory());
            assertArrayEquals(new byte[] { 1, 2, 3 }, read(file, entries.get(1)));
            assertArrayEquals(new byte[] { 4 }, read(file, entries.get(2)));
            assertArrayEquals(new byte[] { 5, 6 }, read(file, entries.get(3)));

            ZipArchiveEntry first = entries.get(1);
            X5455_ExtendedTimestamp extended = (X5455_ExtendedTimestamp) first
                    .getExtraField(X5455_ExtendedTimestamp.HEADER_ID);
            assertNotNull(extended, "the extended timestamp field");
            assertEquals(MODIFIED.getTime() / 1000 * 1000, extended.getModifyJavaTime().getTime());
            X000A_NTFS ntfs = (X000A_NTFS) first.getExtraField(X000A_NTFS.HEADER_ID);
            assertNotNull(ntfs, "the NTFS dates field");
            assertEquals(MODIFIED, ntfs.getModifyJavaTime());
            assertEquals(ACCESSED, ntfs.getAccessJavaTime());
            assertEquals(CREATED, ntfs.getCreateJavaTime());
        }
    }

    @Test
    void eachThousandItemsGetANewFolder() throws IOException {
        for (int i = 0; i <= ItemZipExporter.MAX_FILES_PER_FOLDER; i++) {
            add(fileItem("z" + i + ".txt", new byte[] { (byte) i }));
        }

        ItemZipExporter.Result result = ItemZipExporter.export(lookup(), ids, tmp.resolve("many.zip").toFile(),
                ExportProgress.NONE);

        assertEquals(ItemZipExporter.MAX_FILES_PER_FOLDER + 1, result.exported());
        try (ZipFile file = open(result.file())) {
            List<String> names = Collections.list(file.getEntriesInPhysicalOrder()).stream()
                    .map(ZipArchiveEntry::getName).toList();
            assertEquals(ItemZipExporter.MAX_FILES_PER_FOLDER + 3, names.size());
            assertEquals("1/", names.get(0));
            assertEquals("1/z999.txt", names.get(ItemZipExporter.MAX_FILES_PER_FOLDER));
            assertEquals("2/", names.get(ItemZipExporter.MAX_FILES_PER_FOLDER + 1));
            assertEquals("2/z1000.txt", names.get(ItemZipExporter.MAX_FILES_PER_FOLDER + 2));
        }
    }

    @Test
    void aReadErrorLeavesTheEntryWithWhatWasReadAndTheExportGoesOn() throws IOException {
        add(ItemFileExporterTest.failingItem("broken.bin"));
        add(fileItem("after.bin", new byte[] { 42 }));

        ItemZipExporter.Result result = ItemZipExporter.export(lookup(), ids, tmp.resolve("read.zip").toFile(),
                ExportProgress.NONE);

        assertEquals(2, result.exported());
        assertNull(result.failure(), "the legacy export logs a read error");
        assertNotNull(result.md5());
        try (ZipFile file = open(result.file())) {
            List<ZipArchiveEntry> entries = Collections.list(file.getEntriesInPhysicalOrder());
            assertEquals(List.of("1/", "1/broken.bin", "1/after.bin"),
                    entries.stream().map(ZipArchiveEntry::getName).toList());
            assertEquals(0, read(file, entries.get(1)).length);
            assertArrayEquals(new byte[] { 42 }, read(file, entries.get(2)));
        }
    }

    @Test
    void aCancelStopsAfterTheItemInProgressWithoutMd5() throws IOException {
        for (int i = 0; i < 4; i++) {
            add(fileItem("c" + i + ".txt", new byte[] { (byte) i }));
        }
        ExportProgress cancelAfterOne = new ExportProgress() {
            private long done;

            @Override
            public boolean isCanceled() {
                return done >= 1;
            }

            @Override
            public void progress(long items, long total) {
                done = items;
            }
        };

        ItemZipExporter.Result result = ItemZipExporter.export(lookup(), ids, tmp.resolve("cancel.zip").toFile(),
                cancelAfterOne);

        assertTrue(result.canceled());
        assertEquals(1, result.exported());
        assertNull(result.md5(), "no MD5 for a canceled export");
        try (ZipFile file = open(result.file())) {
            assertEquals(List.of("1/", "1/c0.txt"), Collections.list(file.getEntriesInPhysicalOrder()).stream()
                    .map(ZipArchiveEntry::getName).toList(), "the ZIP is closed with what was written");
        }
    }

    /**
     * Review fix (T152): an unchecked failure, as the one of a source closed
     * under the export when the case is closed or switched, reaches the caller
     * with the file closed: on Windows an open file cannot be deleted. On every
     * platform the ZIP is complete, with what was written before the failure:
     * its central directory is written only when the stream is closed (review
     * of the wave 3 integration; Linux deletes an open file).
     */
    @Test
    void anUncheckedFailureLeavesTheZipClosed() throws IOException {
        add(fileItem("a.txt", new byte[] { 1, 2, 3 }));
        ItemId closed = new ItemId(0, ids.size());
        ids.add(closed);
        Function<ItemId, IItem> lookup = id -> {
            if (id.equals(closed)) {
                throw new IllegalStateException("this IndexReader is closed");
            }
            return items.get(id);
        };
        Path zip = tmp.resolve("closed.zip");

        assertThrows(IllegalStateException.class,
                () -> ItemZipExporter.export(lookup, ids, zip.toFile(), ExportProgress.NONE));

        try (ZipFile file = open(zip.toFile())) {
            assertEquals(List.of("1/", "1/a.txt"), Collections.list(file.getEntriesInPhysicalOrder()).stream()
                    .map(ZipArchiveEntry::getName).toList(), "the ZIP is closed with what was written");
        }
        Files.delete(zip);
        assertFalse(Files.exists(zip));
    }

    /**
     * Review fix (T152): an item the lookup does not find is skipped without
     * opening a folder, so the next item still goes into the folder of its
     * position (the legacy lookup never misses).
     */
    @Test
    void aMissingItemOpensNoFolder() throws IOException {
        for (int i = 0; i < ItemZipExporter.MAX_FILES_PER_FOLDER; i++) {
            add(fileItem("z" + i + ".txt", new byte[] { (byte) i }));
        }
        // two ids the lookup does not know, where the second folder starts
        ids.add(new ItemId(0, ids.size()));
        ids.add(new ItemId(0, ids.size()));
        add(fileItem("last.txt", new byte[] { 7 }));

        ItemZipExporter.Result result = ItemZipExporter.export(lookup(), ids, tmp.resolve("missing.zip").toFile(),
                ExportProgress.NONE);

        assertEquals(ItemZipExporter.MAX_FILES_PER_FOLDER + 1, result.exported());
        try (ZipFile file = open(result.file())) {
            List<String> names = Collections.list(file.getEntriesInPhysicalOrder()).stream()
                    .map(ZipArchiveEntry::getName).toList();
            assertEquals(ItemZipExporter.MAX_FILES_PER_FOLDER + 3, names.size());
            assertEquals("2/", names.get(ItemZipExporter.MAX_FILES_PER_FOLDER + 1));
            assertEquals("2/last.txt", names.get(ItemZipExporter.MAX_FILES_PER_FOLDER + 2));
        }
    }

    @Test
    void theZipExtensionIsAddedOnlyWhenMissing() {
        assertEquals(new File("x.zip").getAbsolutePath(),
                ItemZipExporter.withZipExtension(new File("x")).getAbsolutePath());
        assertEquals(new File("y.ZIP"), ItemZipExporter.withZipExtension(new File("y.ZIP")));
    }

    private void add(IItem item) {
        ItemId id = new ItemId(0, ids.size());
        ids.add(id);
        items.put(id, item);
    }

    private Function<ItemId, IItem> lookup() {
        return items::get;
    }

    private Item fileItem(String name, byte[] bytes) throws IOException {
        Path source = Files.createDirectories(tmp.resolve("source"));
        String id = ids.size() + "-" + name;
        Files.write(source.resolve(id), bytes);
        Item item = new Item();
        item.setName(name);
        item.setLength((long) bytes.length);
        item.setInputStreamFactory(new FileInputStreamFactory(source));
        item.setIdInDataSource(id);
        return item;
    }

    /** Opens a ZIP with the constructor every commons-compress version of the class path has. */
    @SuppressWarnings("deprecation")
    private static ZipFile open(File zip) throws IOException {
        return new ZipFile(zip);
    }

    private static byte[] read(ZipFile file, ZipArchiveEntry entry) throws IOException {
        try (InputStream in = file.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static String md5(Path file) throws IOException {
        try {
            return HexFormat.of().withUpperCase()
                    .formatHex(MessageDigest.getInstance("MD5").digest(Files.readAllBytes(file)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
