package iped.rcp.viewers.office;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.Item;
import iped.rcp.viewers.spi.ViewerInput;
import iped.utils.FileContentSource;
import iped.viewers.LibreOfficeViewer;

/**
 * Task T095, step 2/4: the copies the Office viewer loads
 * ({@link OfficeCopies}) — the content of the input in the session folder,
 * with the extension of the item, slide shows as presentations (a PPSX with
 * the content type of a presentation, compared with the legacy
 * {@code convertToPPTX} run on another copy of the same file), nothing left
 * when the load is canceled.
 */
class OfficeCopiesTest {

    private static final String PPSX_TYPE = "application/vnd.openxmlformats-officedocument.presentationml.slideshow"; //$NON-NLS-1$
    private static final String DOCX_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; //$NON-NLS-1$

    /** The content types of a PPSX, on two lines, the second with a second slideshow type. */
    private static final String CONTENT_TYPES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n" //$NON-NLS-1$
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" //$NON-NLS-1$
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" //$NON-NLS-1$
            + "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideshow.main+xml\"/>" //$NON-NLS-1$
            + "<Override PartName=\"/x\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideshow.other+xml\"/>" //$NON-NLS-1$
            + "</Types>"; //$NON-NLS-1$

    @TempDir
    Path temp;

    @Test
    void aDocumentIsCopiedWithTheExtensionOfItsType() throws Exception {
        Path source = Files.write(temp.resolve("source.bin"), "content".getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$ //$NON-NLS-2$
        Path session = Files.createDirectories(temp.resolve("session")); //$NON-NLS-1$
        OfficeDocument document = OfficeCopies.stage(input(source, DOCX_TYPE, Set.of("term")), session, //$NON-NLS-1$
                new NullProgressMonitor());
        assertEquals(session, document.file().getParent());
        assertTrue(document.file().getFileName().toString().startsWith(OfficeCopies.PREFIX), document.toString());
        assertTrue(document.file().getFileName().toString().endsWith(".docx"), document.toString()); //$NON-NLS-1$
        assertArrayEquals(Files.readAllBytes(source), Files.readAllBytes(document.file()));
        assertEquals(Set.of("term"), document.terms()); //$NON-NLS-1$
        assertEquals(42L, document.stamp());
        assertFalse(document.slideShow());
        assertTrue(OfficeCopies.delete(document.file()));
        assertFalse(Files.exists(document.file()));
        assertTrue(OfficeCopies.delete(null));
    }

    @Test
    void theExtensionIsTheTypeOfTheItemElseOfItsMediaType() {
        Item item = new Item();
        item.setName("slides.pps"); //$NON-NLS-1$
        item.setType("pps"); //$NON-NLS-1$
        assertEquals("pps", OfficeCopies.extensionOf(item, "application/vnd.ms-powerpoint")); //$NON-NLS-1$ //$NON-NLS-2$
        Item untyped = new Item();
        untyped.setName("table.csv"); //$NON-NLS-1$
        assertEquals("csv", OfficeCopies.extensionOf(untyped, "text/csv")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("docx", OfficeCopies.extensionOf(new FileContentSource(new File("x")), DOCX_TYPE)); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("csv", OfficeCopies.extensionOf(null, "text/csv")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("dxf", OfficeCopies.extensionOf(null, "image/vnd.dxf")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(OfficeCopies.DEFAULT_EXTENSION, OfficeCopies.extensionOf(null, "application/x-iped-unknown")); //$NON-NLS-1$
        assertEquals(OfficeCopies.DEFAULT_EXTENSION, OfficeCopies.extensionOf(null, null));
    }

    @Test
    void aSlideShowIsCopiedAsAPresentationLikeTheLegacyViewerConvertedIt() throws Exception {
        Path ppsx = zip(temp.resolve("slides.ppsx"), CONTENT_TYPES); //$NON-NLS-1$
        Path session = Files.createDirectories(temp.resolve("session")); //$NON-NLS-1$
        Item item = new Item();
        item.setName("slides.ppsx"); //$NON-NLS-1$
        item.setType("ppsx"); //$NON-NLS-1$
        // the item has no content of its own: the copy reads the file of the fixture
        OfficeDocument document = OfficeCopies.stage(new ViewerInput(7, null, null, null, new ItemFile(item, ppsx),
                PPSX_TYPE, PPSX_TYPE, Set.of(), null, null, null, "slides.ppsx"), session, new NullProgressMonitor()); //$NON-NLS-1$
        assertTrue(document.slideShow());
        assertTrue(document.file().getFileName().toString().endsWith(".pptx"), document.toString()); //$NON-NLS-1$
        String converted = contentTypes(document.file());
        assertFalse(converted.contains("presentationml.slideshow.main"), converted); //$NON-NLS-1$
        assertTrue(converted.contains("presentationml.presentation.main+xml"), converted); //$NON-NLS-1$
        // as the legacy viewer: only the first occurrence of each line
        assertEquals(CONTENT_TYPES.replaceFirst("presentationml\\.slideshow", "presentationml.presentation"), //$NON-NLS-1$ //$NON-NLS-2$
                converted);

        // the legacy convertToPPTX on another copy: the same lines (it rewrote the line ends)
        Path legacyCopy = Files.copy(ppsx, temp.resolve("legacy.pptx")); //$NON-NLS-1$
        legacyConvertToPptx(legacyCopy);
        assertEquals(List.of(converted.split("\r?\n")), List.of(contentTypes(legacyCopy).split("\r?\n"))); //$NON-NLS-1$ //$NON-NLS-2$
        OfficeCopies.delete(document.file());
    }

    @Test
    void aPpsIsCopiedAsAPptWithItsBytes() throws Exception {
        Path pps = Files.write(temp.resolve("slides.pps"), new byte[] { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0 }); //$NON-NLS-1$
        Path session = Files.createDirectories(temp.resolve("session")); //$NON-NLS-1$
        Item item = new Item();
        item.setName("slides.pps"); //$NON-NLS-1$
        item.setType("pps"); //$NON-NLS-1$
        OfficeDocument document = OfficeCopies.stage(new ViewerInput(8, null, null, null, new ItemFile(item, pps),
                "application/vnd.ms-powerpoint", "application/vnd.ms-powerpoint", Set.of(), null, null, null, //$NON-NLS-1$ //$NON-NLS-2$
                "slides.pps"), session, new NullProgressMonitor()); //$NON-NLS-1$
        assertTrue(document.slideShow());
        assertTrue(document.file().getFileName().toString().endsWith(".ppt"), document.toString()); //$NON-NLS-1$
        assertArrayEquals(Files.readAllBytes(pps), Files.readAllBytes(document.file()));
        OfficeCopies.delete(document.file());
    }

    @Test
    void aCanceledLoadLeavesNoCopy() throws Exception {
        Path source = Files.write(temp.resolve("big.bin"), new byte[1 << 20]); //$NON-NLS-1$
        Path session = Files.createDirectories(temp.resolve("session")); //$NON-NLS-1$
        NullProgressMonitor canceled = new NullProgressMonitor();
        canceled.setCanceled(true);
        assertThrows(OperationCanceledException.class,
                () -> OfficeCopies.stage(input(source, DOCX_TYPE, Set.of()), session, canceled));
        try (Stream<Path> left = Files.list(session)) {
            assertEquals(List.of(), left.toList());
        }
    }

    @Test
    void csvAndDbaseGetImportOptionsSoTheOfficeAsksNothing() throws Exception {
        assertArrayEquals(new String[] { OfficeTypes.CSV_FILTER, "44/59/9,34,76,1" }, //$NON-NLS-1$
                OfficeTypes.importOptions("text/csv", true)); //$NON-NLS-1$
        assertArrayEquals(new String[] { OfficeTypes.CSV_FILTER, "44/59/9,34,0,1" }, //$NON-NLS-1$
                OfficeTypes.importOptions("text/csv", false)); //$NON-NLS-1$
        assertArrayEquals(new String[] { OfficeTypes.DBASE_FILTER, "IBM_850" }, //$NON-NLS-1$
                OfficeTypes.importOptions("application/x-dbf", false)); //$NON-NLS-1$
        assertEquals(null, OfficeTypes.importOptions(DOCX_TYPE, true));
        assertTrue(OfficeTypes.needsCharsetCheck("text/csv")); //$NON-NLS-1$
        assertFalse(OfficeTypes.needsCharsetCheck("application/x-dbf")); //$NON-NLS-1$

        Path session = Files.createDirectories(temp.resolve("session")); //$NON-NLS-1$
        Path utf8 = Files.write(temp.resolve("utf8.csv"), "nome,valor\r\nação,1\r\n".getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$ //$NON-NLS-2$
        OfficeDocument document = OfficeCopies.stage(input(utf8, "text/csv", Set.of()), session, new NullProgressMonitor()); //$NON-NLS-1$
        assertEquals(OfficeTypes.CSV_FILTER, document.filterName());
        assertEquals("44/59/9,34,76,1", document.filterOptions()); //$NON-NLS-1$
        assertTrue(document.file().getFileName().toString().endsWith(".csv"), document.toString()); //$NON-NLS-1$
        Path latin = Files.write(temp.resolve("latin.csv"), "nome,valor\r\nação,1\r\n".getBytes(StandardCharsets.ISO_8859_1)); //$NON-NLS-1$ //$NON-NLS-2$
        OfficeDocument other = OfficeCopies.stage(input(latin, "text/csv", Set.of()), session, new NullProgressMonitor()); //$NON-NLS-1$
        assertEquals("44/59/9,34,0,1", other.filterOptions()); //$NON-NLS-1$
        OfficeDocument text = OfficeCopies.stage(input(utf8, DOCX_TYPE, Set.of()), session, new NullProgressMonitor());
        assertEquals(null, text.filterName());
        assertEquals(null, text.filterOptions());
        for (OfficeDocument each : List.of(document, other, text)) {
            OfficeCopies.delete(each.file());
        }
    }

    /** Step 3/4: the copy of a spreadsheet of less than 20 MB is loaded writable, any other read-only. */
    @Test
    void theCopyOfASmallSpreadsheetIsWritable() throws Exception {
        Path source = Files.write(temp.resolve("sheets.xlsx"), new byte[] { 'P', 'K', 3, 4 }); //$NON-NLS-1$
        Path session = Files.createDirectories(temp.resolve("session")); //$NON-NLS-1$
        String xlsx = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"; //$NON-NLS-1$
        OfficeDocument sheets = OfficeCopies.stage(input(source, xlsx, Set.of("term")), session, new NullProgressMonitor()); //$NON-NLS-1$
        assertTrue(sheets.writable(), sheets.toString());
        OfficeDocument text = OfficeCopies.stage(input(source, DOCX_TYPE, Set.of()), session, new NullProgressMonitor());
        assertFalse(text.writable(), text.toString());
        OfficeDocument csv = OfficeCopies.stage(input(source, "text/csv", Set.of()), session, new NullProgressMonitor()); //$NON-NLS-1$
        assertFalse(csv.writable(), "the CSV is not a spreadsheet for the legacy rule"); //$NON-NLS-1$
        for (OfficeDocument each : List.of(sheets, text, csv)) {
            OfficeCopies.delete(each.file());
        }
    }

    @Test
    void theStartOfTheContentTellsUtf8() throws Exception {
        assertTrue(OfficeCopies.startsAsUtf8(Files.write(temp.resolve("ascii"), "plain".getBytes(StandardCharsets.US_ASCII)))); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue(OfficeCopies.startsAsUtf8(Files.write(temp.resolve("utf8"), "ação".getBytes(StandardCharsets.UTF_8)))); //$NON-NLS-1$ //$NON-NLS-2$
        assertFalse(OfficeCopies.startsAsUtf8(Files.write(temp.resolve("latin"), "ação".getBytes(StandardCharsets.ISO_8859_1)))); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue(OfficeCopies.startsAsUtf8(Files.write(temp.resolve("empty"), new byte[0]))); //$NON-NLS-1$
        // a two-byte sequence cut by the end of the window is not an error
        byte[] cut = new byte[OfficeCopies.CHARSET_WINDOW + 1];
        java.util.Arrays.fill(cut, (byte) 'a');
        cut[OfficeCopies.CHARSET_WINDOW - 1] = (byte) 0xC3;
        cut[OfficeCopies.CHARSET_WINDOW] = (byte) 0xA7;
        assertTrue(OfficeCopies.startsAsUtf8(Files.write(temp.resolve("cut"), cut))); //$NON-NLS-1$
        // but at the end of a short file it is
        assertFalse(OfficeCopies.startsAsUtf8(Files.write(temp.resolve("truncated"), new byte[] { 'a', (byte) 0xC3 }))); //$NON-NLS-1$
    }

    @Test
    void theFirstOccurrenceOfEachLineIsReplacedAndTheLineEndsStay() {
        assertEquals("B-a-a\r\nB\n\nB a", OfficeCopies.replaceFirstPerLine("a-a-a\r\na\n\na a", "a", "B")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        assertEquals("", OfficeCopies.replaceFirstPerLine("", "a", "b")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        assertEquals("xyz", OfficeCopies.replaceFirstPerLine("xyz", "a", "b")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    // ------------------------------------------------------------------

    private static ViewerInput input(Path file, String type, Set<String> terms) {
        return new ViewerInput(42, null, null, null, new FileContentSource(file.toFile()), type, type, terms, null,
                null, null, file.getFileName().toString());
    }

    private static Path zip(Path file, String contentTypes) throws IOException {
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml")); //$NON-NLS-1$
            zip.write(contentTypes.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("ppt/presentation.xml")); //$NON-NLS-1$
            zip.write("<p:presentation/>".getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$
            zip.closeEntry();
        }
        return file;
    }

    private static String contentTypes(Path zipFile) throws IOException {
        try (FileSystem zip = FileSystems.newFileSystem(zipFile, (ClassLoader) null)) {
            return new String(Files.readAllBytes(zip.getPath(OfficeCopies.CONTENT_TYPES)), StandardCharsets.UTF_8);
        }
    }

    /** The private {@code convertToPPTX} of the legacy viewer, on an instance without constructor. */
    private static void legacyConvertToPptx(Path file) throws Exception {
        LibreOfficeViewer legacy = OfficeTypesParityTest.legacyWithoutConstructor();
        Field lastFile = LibreOfficeViewer.class.getDeclaredField("lastFile"); //$NON-NLS-1$
        lastFile.setAccessible(true);
        lastFile.set(legacy, file.toFile());
        Method convert = LibreOfficeViewer.class.getDeclaredMethod("convertToPPTX"); //$NON-NLS-1$
        convert.setAccessible(true);
        convert.invoke(legacy);
    }

    /** An item typed by the processing whose content is a file of the test. */
    private static final class ItemFile extends Item {

        private final Path file;

        ItemFile(Item typed, Path file) {
            this.file = file;
            setName(typed.getName());
            setType(typed.getType());
        }

        @Override
        public iped.io.SeekableInputStream getSeekableInputStream() throws IOException {
            return new FileContentSource(file.toFile()).getSeekableInputStream();
        }
    }
}
