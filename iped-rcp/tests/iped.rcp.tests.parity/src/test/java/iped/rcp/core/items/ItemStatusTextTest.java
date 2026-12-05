package iped.rcp.core.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.DataSource;
import iped.engine.data.Item;
import iped.engine.io.ZIPInputStreamFactory;
import iped.io.ISeekableInputStreamFactory;
import iped.utils.FileInputStreamFactory;

/**
 * Status-line services of the viewer pipeline (task T127): the item path as
 * the legacy {@code FileProcessor} wrote it into the status bar (VW-22) and
 * the "Opening evidence" indicator, raised once per evidence on the first
 * read of an item of a container (VW-23; a ZIP evidence here, the Sleuthkit
 * and AD1 factories take the same path).
 */
class ItemStatusTextTest {

    @Test
    void pathsFollowTheLegacyFormatting() {
        assertEquals("", ItemStatusText.format(null, null)); //$NON-NLS-1$
        assertEquals("img.E01/vol/a.txt", ItemStatusText.format("img.E01/vol/a.txt", null)); //$NON-NLS-1$ //$NON-NLS-2$
        String longPath = "x".repeat(150) + "/" + "y".repeat(150); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        String cut = ItemStatusText.format(longPath, null);
        assertEquals("..." + longPath.substring(longPath.length() - ItemStatusText.MAX_PATH_LENGTH), cut); //$NON-NLS-1$
        assertEquals(ItemStatusText.MAX_PATH_LENGTH + 3, cut.length());
        // multicase: the case folder first, backslashes turned into slashes
        assertEquals("C:/cases/c1/img.E01/vol/a.txt", //$NON-NLS-1$
                ItemStatusText.format("img.E01\\vol\\a.txt", "C:\\cases\\c1")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("/cases/c1/abs/a.txt", ItemStatusText.format("/abs/a.txt", "/cases/c1")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertEquals("C:/cases/c1/abs/a.txt", ItemStatusText.format("\\abs\\a.txt", "C:\\cases\\c1")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        // the path is cut before the case folder is prefixed, as in the legacy UI
        assertTrue(ItemStatusText.format(longPath, "/c").startsWith("/c/...")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Test
    void theFirstReadOfAContainerEvidenceOpensItOnce(@TempDir Path tmp) throws Exception {
        Path zip = tmp.resolve("evidence.zip"); //$NON-NLS-1$
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zout = new ZipOutputStream(out)) {
            zout.putNextEntry(new ZipEntry("a.txt")); //$NON-NLS-1$
            zout.write("content".getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$
            zout.closeEntry();
        }
        ZIPInputStreamFactory factory = new ZIPInputStreamFactory(zip);
        assertTrue(EvidenceOpening.opensEvidence(factory));
        assertFalse(EvidenceOpening.opensEvidence(null));
        DataSource evidence = new DataSource(zip.toFile());
        Item first = zipItem(factory, evidence);
        Item second = zipItem(factory, evidence);

        List<Boolean> indicator = new ArrayList<>();
        assertTrue(EvidenceOpening.isFirstAccess(first));
        assertFalse(EvidenceOpening.awaitOpening(first, indicator::add, () -> true), "canceled before opening"); //$NON-NLS-1$
        assertTrue(indicator.isEmpty());
        assertTrue(EvidenceOpening.isFirstAccess(first), "a canceled opening opens nothing"); //$NON-NLS-1$

        assertTrue(EvidenceOpening.awaitOpening(first, indicator::add, () -> false));
        assertEquals(List.of(Boolean.TRUE, Boolean.FALSE), indicator);
        assertFalse(EvidenceOpening.isFirstAccess(second), "once per evidence and process"); //$NON-NLS-1$
        assertTrue(EvidenceOpening.awaitOpening(second, indicator::add, () -> false));
        assertEquals(2, indicator.size());

        // an item of a folder evidence never raises the indicator
        Item file = new Item();
        file.setInputStreamFactory(new FileInputStreamFactory(tmp));
        file.setIdInDataSource("evidence.zip"); //$NON-NLS-1$
        file.setDataSource(new DataSource(tmp.toFile()));
        assertFalse(EvidenceOpening.isFirstAccess(file));
        factory.close();
    }

    private static Item zipItem(ISeekableInputStreamFactory factory, DataSource evidence) {
        Item item = new Item();
        item.setInputStreamFactory(factory);
        item.setIdInDataSource("a.txt"); //$NON-NLS-1$
        item.setDataSource(evidence);
        item.setPath("evidence.zip/a.txt"); //$NON-NLS-1$
        return item;
    }
}
