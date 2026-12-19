package iped.rcp.viewers.office;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.apache.tika.mime.MediaType;
import org.apache.tika.mime.MimeTypes;
import org.junit.jupiter.api.Test;

import iped.viewers.LibreOfficeViewer;

/**
 * Task T095, step 2/4: the types of the Office viewer are those of the legacy
 * {@code LibreOfficeViewer} ({@code isSupportedType}, {@code isPresentation}
 * and {@code isSpreadSheet}, {@code LibreOfficeViewer.java:101-146}), compared
 * with the legacy methods themselves — on an instance made without the
 * constructor, which builds Swing panels; the three methods read no field —
 * for every type of the type registry of Tika and the literal types of the
 * legacy list. The notice of a missing office takes the same types but the
 * images, and the copies of the slide shows get the extensions of
 * presentations.
 */
class OfficeTypesParityTest {

    /** The literal types of the legacy list and some neighbours, besides the registry. */
    private static final List<String> LITERALS = List.of("application/msword", "application/rtf", //$NON-NLS-1$ //$NON-NLS-2$
            "application/vnd.ms-word.document.macroenabled.12", //$NON-NLS-1$
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", //$NON-NLS-1$
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", //$NON-NLS-1$
            "application/vnd.openxmlformats-officedocument.presentationml.presentation", //$NON-NLS-1$
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow", //$NON-NLS-1$
            "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet", //$NON-NLS-1$ //$NON-NLS-2$
            "application/vnd.oasis.opendocument.presentation", "application/vnd.sun.xml.writer", //$NON-NLS-1$ //$NON-NLS-2$
            "application/vnd.stardivision.calc", "application/x-tika-ooxml-protected", "application/vnd.visio", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "application/x-mspublisher", "application/postscript", "application/x-dbf", "text/csv", "image/x-pcx", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            "image/vnd.dxf", "image/vnd.dxf; format=ascii", "image/cdr", "application/coreldraw", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "application/x-vnd.corel.zcf.draw.document+zip", "application/vnd.ms-excel", //$NON-NLS-1$ //$NON-NLS-2$
            "application/vnd.ms-excel.sheet.macroenabled.12", "application/x-tika-msworks-spreadsheet", //$NON-NLS-1$ //$NON-NLS-2$
            "application/vnd.ms-powerpoint", "application/vnd.ms-powerpoint.slideshow.macroenabled.12", //$NON-NLS-1$ //$NON-NLS-2$
            "application/vnd.ms-works", "application/x-tika-msoffice", "application/x-tika-ooxml", "image/emf", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "image/wmf", "image/svg+xml", "image/png", "text/plain", "text/html", "application/pdf", "", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
            "TEXT/CSV", "application/msword2"); //$NON-NLS-1$ //$NON-NLS-2$

    @Test
    void theTypesAreThoseOfTheLegacyViewer() throws Exception {
        LibreOfficeViewer legacy = legacyWithoutConstructor();
        Set<String> types = new TreeSet<>(LITERALS);
        for (MediaType type : MimeTypes.getDefaultMimeTypes().getMediaTypeRegistry().getTypes()) {
            types.add(type.toString());
        }
        List<String> supported = new ArrayList<>();
        for (String type : types) {
            assertEquals(legacy.isSupportedType(type), OfficeTypes.isSupported(type), "isSupportedType " + type);
            assertEquals(legacy.isPresentation(type), OfficeTypes.isPresentation(type), "isPresentation " + type);
            assertEquals(legacy.isSpreadSheet(type), OfficeTypes.isSpreadsheet(type), "isSpreadSheet " + type);
            if (OfficeTypes.isSupported(type)) {
                supported.add(type);
            }
        }
        System.out.println("T095 office types: " + types.size() + " compared, " + supported.size() //$NON-NLS-1$ //$NON-NLS-2$
                + " supported by the legacy viewer and the port"); //$NON-NLS-1$
        assertTrue(supported.size() > 40, "the registry has the Office types: " + supported);
        assertFalse(OfficeTypes.isSupported(null));
    }

    @Test
    void theNoticeOfAMissingOfficeLeavesTheImagesToTheImageViewer() {
        for (String type : LITERALS) {
            boolean expected = OfficeTypes.isSupported(type) && !type.startsWith("image/"); //$NON-NLS-1$
            assertEquals(expected, OfficeTypes.isSupportedWithoutOffice(type), type);
        }
        assertTrue(OfficeTypes.isSupported("image/x-pcx")); //$NON-NLS-1$
        assertFalse(OfficeTypes.isSupportedWithoutOffice("image/x-pcx")); //$NON-NLS-1$
        assertFalse(OfficeTypes.isSupportedWithoutOffice("image/vnd.dxf")); //$NON-NLS-1$
        assertTrue(OfficeTypes.isSupportedWithoutOffice("text/csv")); //$NON-NLS-1$
        assertFalse(OfficeTypes.isSupportedWithoutOffice(null));
    }

    @Test
    void theSlideShowsAreCopiedAsPresentations() {
        String ppt = "application/vnd.ms-powerpoint"; //$NON-NLS-1$
        String pptx = "application/vnd.openxmlformats-officedocument.presentationml.slideshow"; //$NON-NLS-1$
        assertEquals("ppt", OfficeTypes.loadExtension("pps", ppt)); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("ppt", OfficeTypes.loadExtension("PPS", ppt)); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("pptx", OfficeTypes.loadExtension("ppsx", pptx)); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("ppt", OfficeTypes.loadExtension("ppt", ppt)); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("docx", OfficeTypes.loadExtension("docx", //$NON-NLS-1$ //$NON-NLS-2$
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document")); //$NON-NLS-1$
        // the legacy viewer only looked at the name of presentations
        assertEquals("pps", OfficeTypes.loadExtension("pps", "application/octet-stream")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertTrue(OfficeTypes.needsPresentationContentType("ppsx", pptx)); //$NON-NLS-1$
        assertFalse(OfficeTypes.needsPresentationContentType("pps", ppt)); //$NON-NLS-1$
        assertFalse(OfficeTypes.needsPresentationContentType("pptx", pptx)); //$NON-NLS-1$
        assertTrue(OfficeTypes.isSafeExtension("docx")); //$NON-NLS-1$
        assertFalse(OfficeTypes.isSafeExtension("../x")); //$NON-NLS-1$
        assertFalse(OfficeTypes.isSafeExtension("")); //$NON-NLS-1$
        assertFalse(OfficeTypes.isSafeExtension(null));
    }

    /**
     * Step 3/4: the copy of a spreadsheet of less than the legacy
     * {@code XLS_LENGTH_TO_COPY} (read from the legacy class) is loaded
     * writable, so Calc takes the highlight, as the legacy viewer loaded its
     * copy ({@code LibreOfficeViewer.java:362-365}); anything else, the CSV
     * and the dBase file included (not spreadsheets for the legacy rule), is
     * loaded read-only.
     */
    @Test
    void theSpreadsheetsUnderTheLegacyLimitAreLoadedWritable() throws Exception {
        legacyWithoutConstructor(); // initializes the legacy class
        Field limit = LibreOfficeViewer.class.getDeclaredField("XLS_LENGTH_TO_COPY"); //$NON-NLS-1$
        limit.setAccessible(true);
        long legacyLimit = ((Number) limit.get(null)).longValue();
        assertEquals(legacyLimit, OfficeTypes.SPREADSHEET_COPY_LIMIT);
        LibreOfficeViewer legacy = legacyWithoutConstructor();
        for (String type : LITERALS) {
            boolean spreadsheet = legacy.isSpreadSheet(type);
            assertEquals(spreadsheet, OfficeTypes.loadsWritable(type, 0), type);
            assertEquals(spreadsheet, OfficeTypes.loadsWritable(type, legacyLimit - 1), type);
            assertFalse(OfficeTypes.loadsWritable(type, legacyLimit), type);
        }
        assertFalse(OfficeTypes.loadsWritable("text/csv", 10)); //$NON-NLS-1$
        assertFalse(OfficeTypes.loadsWritable("application/x-dbf", 10)); //$NON-NLS-1$
        assertTrue(OfficeTypes.loadsWritable("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 10)); //$NON-NLS-1$
        assertFalse(OfficeTypes.loadsWritable(null, 10));
    }

    /** The legacy viewer without its constructor (Swing panels): the type methods read no field. */
    static LibreOfficeViewer legacyWithoutConstructor() throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader()); //$NON-NLS-1$
        Field field = unsafeClass.getDeclaredField("theUnsafe"); //$NON-NLS-1$
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return (LibreOfficeViewer) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, //$NON-NLS-1$
                LibreOfficeViewer.class);
    }
}
