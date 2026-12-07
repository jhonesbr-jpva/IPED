package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.StoredField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.task.index.IndexItem;

/**
 * The CSV of "Export highlighted items properties" and "Export checked items
 * properties" (task T152, parity inventory EX-08): {@link PropertiesCsvExporter}
 * over synthetic documents, byte for byte against the legacy
 * {@code CopyProperties} format: the BOM, the header in upper case, every
 * value between quotes and followed by the delimiter, CRLF, the values of a
 * field joined by {@code " | "}, the bookmark column from the bookmarks of
 * the item, the first value of a file date in the date pattern in GMT, quotes
 * doubled and line breaks made spaces; a row that fails ends where it failed,
 * without its line break; a cancel stops after the row in progress.
 */
class PropertiesCsvExporterTest {

    private static final String BOOKMARK = "marcador";
    private static final PropertiesCsvExporter.CsvFormat FORMAT = new PropertiesCsvExporter.CsvFormat(";",
            "yyyy-MM-dd HH:mm:ss", BOOKMARK);

    @TempDir
    Path tmp;

    private final Map<Integer, Document> docs = new HashMap<>();
    private final Map<Integer, String> bookmarks = new HashMap<>();

    @Test
    void theFileIsTheLegacyCsv() throws IOException {
        Document first = new Document();
        first.add(new StoredField(IndexItem.NAME, "a \"quoted\"\r\nname"));
        first.add(new StoredField(IndexItem.CREATED, "2020-01-02T03:04:05Z"));
        first.add(new StoredField(IndexItem.CATEGORY, "Images"));
        first.add(new StoredField(IndexItem.CATEGORY, "Other"));
        docs.put(7, first);
        bookmarks.put(7, "b1 | b2");
        Document second = new Document();
        second.add(new StoredField(IndexItem.NAME, "plain"));
        second.add(new StoredField(IndexItem.MODIFIED, ""));
        docs.put(3, second);

        File csv = tmp.resolve("props.csv").toFile();
        int rows = export(List.of(7, 3), List.of(IndexItem.NAME, BOOKMARK, IndexItem.CREATED, IndexItem.CATEGORY,
                IndexItem.MODIFIED), csv, ExportProgress.NONE);

        assertEquals(2, rows);
        String expected = "\"NAME\";\"MARCADOR\";\"CREATED\";\"CATEGORY\";\"MODIFIED\";\r\n"
                + "\"a \"\"quoted\"\"  name\";\"b1 | b2\";\"2020-01-02 03:04:05\";\"Images | Other\";\"\";\r\n"
                + "\"plain\";\"\";\"\";\"\";\"\";\r\n";
        assertCsv(expected, csv);
    }

    @Test
    void aRowThatFailsEndsWhereItFailed() throws IOException {
        Document broken = new Document();
        broken.add(new StoredField(IndexItem.NAME, "n1"));
        broken.add(new StoredField(IndexItem.ACCESSED, "not a date"));
        docs.put(1, broken);
        Document good = new Document();
        good.add(new StoredField(IndexItem.NAME, "n2"));
        good.add(new StoredField(IndexItem.ACCESSED, "2021-12-31T23:59:59Z"));
        docs.put(2, good);

        File csv = tmp.resolve("broken.csv").toFile();
        int rows = export(List.of(1, 2, 404), List.of(IndexItem.NAME, IndexItem.ACCESSED), csv, ExportProgress.NONE);

        assertEquals(3, rows, "the legacy counts every document it tried");
        assertCsv("\"NAME\";\"ACCESSED\";\r\n\"n1\";\"n2\";\"2021-12-31 23:59:59\";\r\n", csv);
    }

    @Test
    void aCancelStopsAfterTheRowInProgress() throws IOException {
        for (int docId = 0; docId < 3; docId++) {
            Document doc = new Document();
            doc.add(new StoredField(IndexItem.NAME, "n" + docId));
            docs.put(docId, doc);
        }
        ExportProgress cancelAfterOne = new ExportProgress() {
            private long done;

            @Override
            public boolean isCanceled() {
                return done >= 1;
            }

            @Override
            public void progress(long rows, long total) {
                done = rows;
                assertEquals(3, total);
            }
        };

        File csv = tmp.resolve("cancel.csv").toFile();
        int rows = export(List.of(0, 1, 2), List.of(IndexItem.NAME), csv, cancelAfterOne);

        assertEquals(1, rows);
        assertCsv("\"NAME\";\r\n\"n0\";\r\n", csv);
    }

    private int export(List<Integer> docIds, List<String> fields, File csv, ExportProgress progress)
            throws IOException {
        IntFunction<String> bookmarkText = docId -> bookmarks.get(docId);
        return PropertiesCsvExporter.export(docIds, docId -> {
            Document doc = docs.get(docId);
            if (doc == null) {
                throw new IOException("no doc " + docId);
            }
            return doc;
        }, bookmarkText, fields, csv, FORMAT, progress);
    }

    private static void assertCsv(String expected, File csv) throws IOException {
        byte[] bom = { (byte) 0xEF, (byte) 0xBB, (byte) 0xBF };
        byte[] body = expected.getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, all, 0, bom.length);
        System.arraycopy(body, 0, all, bom.length, body.length);
        byte[] actual = Files.readAllBytes(csv.toPath());
        assertArrayEquals(all, actual, () -> "CSV was: " + new String(actual, StandardCharsets.UTF_8));
    }
}
