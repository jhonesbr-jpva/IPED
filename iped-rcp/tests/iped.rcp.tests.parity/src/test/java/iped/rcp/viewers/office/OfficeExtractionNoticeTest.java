package iped.rcp.viewers.office;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.viewers.util.LOExtractor;

/**
 * Task T095, step 4/4: when the lookup of LibreOffice extracts the office (the
 * Preview then shows the legacy label {@code LOExtractor.DecompressingLO} of
 * the extraction for an Office document, {@link OfficeLookupViewer}), as the
 * legacy finder and extractor decide it ({@code LibreOfficeFinder.getLOPath},
 * {@code LOExtractor.decompressLO}): only on Windows, without
 * {@code -DlibreOfficePath}, with the zip of the office in the installation
 * and without a complete extraction (the legacy number of files,
 * {@code LOExtractor.numSubitens}) in {@code ~/.iped/libreoffice6}, or in
 * {@code ~/AppData/Local/iped/libreoffice6} when the former does not exist.
 * No extraction runs here: the folders are made by the test.
 */
class OfficeExtractionNoticeTest {

    @TempDir
    Path tmp;

    @Test
    void theNumberOfFilesIsTheLegacyOne() throws Exception {
        LOExtractor legacy = new LOExtractor(tmp.resolve("zip").toFile(), tmp.resolve("out").toFile()); //$NON-NLS-1$ //$NON-NLS-2$
        Field files = LOExtractor.class.getDeclaredField("numSubitens"); //$NON-NLS-1$
        files.setAccessible(true);
        assertEquals(files.getInt(legacy), OfficeInstallation.EXTRACTED_FILES);
    }

    @Test
    void theLookupExtractsOnlyAWindowsZipWithoutACompleteExtraction() throws Exception {
        File root = Files.createDirectories(tmp.resolve("an iped root")).toFile(); //$NON-NLS-1$
        String home = Files.createDirectories(tmp.resolve("a home")).toString(); //$NON-NLS-1$
        // no zip in the installation: nothing to extract
        assertFalse(OfficeInstallation.willExtract(true, null, root, home));
        Path zip = tmp.resolve("an iped root").resolve(OfficeInstallation.OFFICE_ZIP);
        Files.createDirectories(zip.getParent());
        Files.write(zip, new byte[] { 'P', 'K' });
        // the zip and no extraction: the first run extracts it
        assertTrue(OfficeInstallation.willExtract(true, null, root, home));
        assertTrue(OfficeInstallation.willExtract(true, "  ", root, home), "a blank property is no office");
        // not on Windows, or with an office given: the finder never extracts
        assertFalse(OfficeInstallation.willExtract(false, null, root, home));
        assertFalse(OfficeInstallation.willExtract(true, "C:/an/office", root, home));
        assertFalse(OfficeInstallation.willExtract(true, null, null, home));
        assertFalse(OfficeInstallation.willExtract(true, null, root, null));

        // an incomplete extraction in ~/.iped/libreoffice6 is extracted again
        Path dotIped = tmp.resolve("a home/.iped/libreoffice6"); //$NON-NLS-1$
        files(dotIped, OfficeInstallation.EXTRACTED_FILES - 1);
        assertEquals(dotIped.toFile().getAbsolutePath(), OfficeInstallation.extractionFolder(home).getAbsolutePath());
        assertTrue(OfficeInstallation.willExtract(true, null, root, home));
        // a complete one is used as it is
        files(dotIped.resolve("more"), 1); //$NON-NLS-1$
        assertFalse(OfficeInstallation.willExtract(true, null, root, home));

        // without ~/.iped/libreoffice6, the folder under AppData/Local
        String other = Files.createDirectories(tmp.resolve("another home")).toString(); //$NON-NLS-1$
        Path appData = tmp.resolve("another home/AppData/Local/iped/libreoffice6"); //$NON-NLS-1$
        assertEquals(appData.toFile().getAbsolutePath(), OfficeInstallation.extractionFolder(other).getAbsolutePath());
        assertTrue(OfficeInstallation.willExtract(true, null, root, other));
        files(appData, OfficeInstallation.EXTRACTED_FILES);
        assertFalse(OfficeInstallation.willExtract(true, null, root, other));
    }

    /** Writes {@code count} empty files under {@code folder}, in subfolders, as an extraction has them. */
    private static void files(Path folder, int count) throws Exception {
        for (int i = 0; i < count; i++) {
            Path file = folder.resolve("d" + (i % 40)).resolve("f" + i); //$NON-NLS-1$ //$NON-NLS-2$
            Files.createDirectories(file.getParent());
            Files.createFile(file);
        }
    }
}
