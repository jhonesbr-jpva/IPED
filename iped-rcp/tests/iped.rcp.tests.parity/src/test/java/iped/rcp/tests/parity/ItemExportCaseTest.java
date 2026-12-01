package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.MultiBits;
import org.apache.lucene.util.Bits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.task.HashTask;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.export.ItemFileExporter;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * File export over the reference case (task T115, parity inventory EX-06):
 * the RCP export ({@link ItemFileExporter}, the code of the export job of the
 * results table) writes each item with the bytes the processing hashed (MD5
 * of the exported file against the {@code md5} the case stored) and with the
 * modification date of the item. Items are taken across the whole index (a
 * fixed stride over the documents), so the sample mixes file system items and
 * subitems; folders, empty items, items without MD5, with a read error at
 * processing time or larger than {@value #MAX_LENGTH} bytes are left out.
 *
 * <p>
 * Needs {@code -Dcase.dir} (a disposable copy of the reference case); skipped
 * without it, and when the case has no MD5. The timing against the Swing
 * export is {@code ItemExportTimingTest}.
 */
class ItemExportCaseTest {

    private static final int SAMPLE = 60;
    private static final long MAX_LENGTH = 8L << 20;
    private static final String MD5 = HashTask.HASH.MD5.toString();

    @Test
    void theExportedFilesHoldTheBytesTheProcessingHashed(@TempDir Path tmp) throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the case export test");
        ICaseSessionManager manager = new CaseSessionService();
        try {
            CaseSession session = manager.open(List.of(Path.of(caseDir)));
            IPEDMultiSource source = session.getSource();
            List<Sampled> sample = sample(source);
            assumeTrue(!sample.isEmpty(), "the case has no item with an MD5 to compare");

            List<ItemId> ids = new ArrayList<>();
            for (Sampled item : sample) {
                ids.add(new ItemId(item.id().getSourceId(), item.id().getId()));
            }
            Path out = tmp.resolve("export");
            ItemFileExporter.Result result = ItemFileExporter.export(source, ids, out.toFile(),
                    ItemFileExporter.Progress.NONE);
            assertEquals(new ItemFileExporter.Result(sample.size(), 0, 0, false), result, "export outcome");

            List<String> exported = new ArrayList<>();
            try (Stream<Path> files = Files.list(out)) {
                for (Path file : files.toList()) {
                    exported.add(md5(file));
                }
            }
            List<String> mismatches = new ArrayList<>();
            for (Sampled item : sample) {
                if (!exported.remove(item.md5())) {
                    mismatches.add(item.path() + " (md5 " + item.md5() + ")");
                }
            }
            assertTrue(mismatches.isEmpty(), "exported bytes differ from the hashed ones for " + mismatches.size()
                    + " of " + sample.size() + " items: " + mismatches);

            // the modification date of the item (legacy CopyFiles), checked file by file
            for (Sampled item : sample) {
                IItem resolved = source.getItemByItemId(item.id());
                Date modified = resolved.getModDate();
                if (modified != null) {
                    Path copy = tmp.resolve("single").resolve(item.id().getId() + ".bin");
                    Files.createDirectories(copy.getParent());
                    ItemFileExporter.copyFile(resolved, copy.toFile());
                    long actual = Files.getLastModifiedTime(copy).toMillis();
                    assertTrue(Math.abs(actual - modified.getTime()) < 2_000,
                            item.path() + " exported with modification time " + new Date(actual) + ", expected "
                                    + modified);
                }
                resolved.dispose();
            }
            // evidence in the surefire report (the test output is kept there)
            System.out.println(String.format(Locale.ROOT,
                    "T115 case export: %d items exported with the MD5 the processing stored", sample.size()));
        } finally {
            manager.close();
        }
    }

    /** An item of the sample: its id, path and the MD5 the processing stored. */
    private record Sampled(IItemId id, String path, String md5) {
    }

    private static List<Sampled> sample(IPEDMultiSource source) throws IOException {
        IndexReader reader = source.getReader();
        Bits live = MultiBits.getLiveDocs(reader);
        Set<String> fields = Set.of(BasicProps.ISDIR, BasicProps.LENGTH, BasicProps.PATH, MD5, "ioError");
        int stride = Math.max(1, reader.maxDoc() / (SAMPLE * 8));
        List<Sampled> sample = new ArrayList<>();
        for (int docId = 0; docId < reader.maxDoc() && sample.size() < SAMPLE; docId += stride) {
            if (live != null && !live.get(docId)) {
                continue;
            }
            IItemId id = source.getItemId(docId);
            if (id.getId() < 0) {
                // a child document of an item, not an item
                continue;
            }
            Document doc = reader.document(docId, fields);
            String md5 = doc.get(MD5);
            String length = doc.get(BasicProps.LENGTH);
            if (md5 == null || md5.isEmpty() || Boolean.parseBoolean(doc.get(BasicProps.ISDIR))
                    || doc.get("ioError") != null || length == null) {
                continue;
            }
            long size = Long.parseLong(length);
            if (size <= 0 || size > MAX_LENGTH) {
                continue;
            }
            sample.add(new Sampled(id, doc.get(BasicProps.PATH), md5.toLowerCase(Locale.ROOT)));
        }
        return sample;
    }

    private static String md5(Path file) throws IOException {
        MessageDigest md5 = ExportFixture.md5();
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            for (int read; (read = in.read(buffer)) >= 0;) {
                md5.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(md5.digest());
    }
}
