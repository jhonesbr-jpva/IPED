package iped.rcp.viewers.office;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The media types of the Office viewer (task T095), ported without change from
 * the legacy {@code LibreOfficeViewer} ({@code isSupportedType},
 * {@code isPresentation} and {@code isSpreadSheet},
 * {@code LibreOfficeViewer.java:101-146}), and the extension rules of the
 * copies the viewer loads. No widget, no UNO: the parity harness compares the
 * rules with the legacy methods.
 *
 * <p>
 * The multi-viewer walks the parent types itself
 * ({@code SwtMultiViewer.supports}), as the legacy
 * {@code AbstractViewer.isSupportedType(type, true)} did, so the rules here
 * look at the given type only. Registered last in the Preview, the viewer wins
 * over the image viewer for {@code image/x-pcx}, {@code image/vnd.dxf} and
 * {@code image/cdr}, as the legacy viewer did.
 */
public final class OfficeTypes {

    /** The extension of a PowerPoint slide show, which the office opens running. */
    static final String PPS = "pps"; //$NON-NLS-1$

    /** The extension of a PowerPoint Open XML slide show, which the office opens running. */
    static final String PPSX = "ppsx"; //$NON-NLS-1$

    /** The import filter of LibreOffice for CSV files. */
    static final String CSV_FILTER = "Text - txt - csv (StarCalc)"; //$NON-NLS-1$

    /** The import filter of LibreOffice for dBase files. */
    static final String DBASE_FILTER = "dBase"; //$NON-NLS-1$

    /**
     * The character set of a dBase file: {@code IBM_850}, what the dBase import
     * of LibreOffice uses when it gets no options through the API.
     */
    static final String DBASE_OPTIONS = "IBM_850"; //$NON-NLS-1$

    /**
     * The size under which the copy of a spreadsheet is loaded writable, so
     * Calc takes the highlight of the terms: the legacy
     * {@code XLS_LENGTH_TO_COPY} ({@code LibreOfficeViewer.java:99,362-365}).
     */
    static final long SPREADSHEET_COPY_LIMIT = 20_000_000;

    /** The extensions a copy may get: short, plain names only. */
    private static final Pattern SAFE_EXTENSION = Pattern.compile("[A-Za-z0-9]{1,16}"); //$NON-NLS-1$

    private OfficeTypes() {
    }

    /**
     * Whether the Office viewer renders {@code contentType}, as the legacy
     * {@code LibreOfficeViewer.isSupportedType} (the legacy comments of the
     * types it left to other viewers are kept in the legacy class).
     */
    public static boolean isSupported(String contentType) {
        if (contentType == null) {
            return false;
        }
        return contentType.startsWith("application/msword") //$NON-NLS-1$
                || contentType.equals("application/rtf") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.ms-word") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.openxmlformats-officedocument") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.oasis.opendocument") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.sun.xml") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.stardivision") //$NON-NLS-1$
                || contentType.startsWith("application/x-tika-ooxml-protected") //$NON-NLS-1$
                || contentType.equals("application/vnd.visio") //$NON-NLS-1$
                || contentType.equals("application/x-mspublisher") //$NON-NLS-1$
                || contentType.equals("application/postscript") //$NON-NLS-1$
                || contentType.equals("application/x-dbf") //$NON-NLS-1$
                || contentType.equals("text/csv") //$NON-NLS-1$
                || contentType.equals("image/x-pcx") //$NON-NLS-1$
                || contentType.equals("image/vnd.dxf") //$NON-NLS-1$
                || contentType.equals("image/cdr") //$NON-NLS-1$
                || contentType.equals("application/coreldraw") //$NON-NLS-1$
                || contentType.equals("application/x-vnd.corel.zcf.draw.document+zip") //$NON-NLS-1$
                || isSpreadsheet(contentType) || isPresentation(contentType);
    }

    /** Whether {@code contentType} is a presentation (legacy {@code isPresentation}). */
    public static boolean isPresentation(String contentType) {
        return contentType != null && (contentType.startsWith("application/vnd.ms-powerpoint") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.openxmlformats-officedocument.presentationml")); //$NON-NLS-1$
    }

    /** Whether {@code contentType} is a spreadsheet (legacy {@code isSpreadSheet}). */
    public static boolean isSpreadsheet(String contentType) {
        return contentType != null && (contentType.startsWith("application/vnd.ms-excel") //$NON-NLS-1$
                || contentType.startsWith("application/x-tika-msworks-spreadsheet") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.openxmlformats-officedocument.spreadsheetml") //$NON-NLS-1$
                || contentType.startsWith("application/vnd.oasis.opendocument.spreadsheet")); //$NON-NLS-1$
    }

    /**
     * Whether the copy of a document of {@code contentType} and {@code length}
     * bytes is loaded writable (task T095, step 3/4): a spreadsheet of less
     * than {@value #SPREADSHEET_COPY_LIMIT} bytes, as the legacy viewer copied
     * it and loaded the copy with {@code setReadOnly(false)} to highlight it
     * ({@code LibreOfficeViewer.java:362-365}) — Calc refuses changes through
     * the API to a read-only document. Every other copy is loaded read-only.
     * The copy is the one of the viewer, in the session folder, never the
     * file of the item (FR-004).
     */
    static boolean loadsWritable(String contentType, long length) {
        return isSpreadsheet(contentType) && length >= 0 && length < SPREADSHEET_COPY_LIMIT;
    }

    /**
     * Whether the notice of a missing LibreOffice ({@link OfficeMissingViewer})
     * takes {@code contentType}: the types of the Office viewer except the
     * images, which the image viewer renders when there is no office, as in the
     * legacy UI without LibreOffice.
     */
    public static boolean isSupportedWithoutOffice(String contentType) {
        return isSupported(contentType) && !contentType.startsWith("image/"); //$NON-NLS-1$
    }

    /**
     * The extension of the copy the office loads for a document of extension
     * {@code extension} and type {@code contentType}: a slide show
     * ({@value #PPS}, {@value #PPSX}) of a presentation becomes a presentation
     * ({@code ppt}, {@code pptx}), which the office opens without running it,
     * as the legacy {@code preventPPSPlay} did ({@code LibreOfficeViewer.java:496-504});
     * any other extension stays.
     */
    static String loadExtension(String extension, String contentType) {
        String lower = extension.toLowerCase(Locale.ROOT);
        if (isPresentation(contentType)) {
            if (PPS.equals(lower)) {
                return "ppt"; //$NON-NLS-1$
            }
            if (PPSX.equals(lower)) {
                return "pptx"; //$NON-NLS-1$
            }
        }
        return extension;
    }

    /** Whether the copy of a document of {@code extension} and {@code contentType} needs the PPTX content type. */
    static boolean needsPresentationContentType(String extension, String contentType) {
        return isPresentation(contentType) && PPSX.equals(extension.toLowerCase(Locale.ROOT));
    }

    /**
     * The import filter and its options for {@code contentType}, so the office
     * never asks for them: loaded with a visible frame, as the legacy viewer
     * loaded them, the CSV and dBase imports of LibreOffice open their options
     * dialog (the text import, the character set) and the load waits for an
     * answer — in the legacy UI the dialog went to the user, here it would hold
     * the worker of the viewer (spike S3, research R15.11; divergence DV-139).
     * CSV: separated by comma, semicolon or tab, text in double quotes, from the
     * first line, in UTF-8 when the start of the content is valid UTF-8, else in
     * the character set of the system (token {@code 0}). dBase:
     * {@value #DBASE_OPTIONS}. Any other type: {@code null}, the filter the
     * office detects, without options.
     *
     * @param contentType the type of the content
     * @param utf8        whether the start of the content is valid UTF-8
     * @return the filter name and its options, or {@code null}
     */
    static String[] importOptions(String contentType, boolean utf8) {
        if ("text/csv".equals(contentType)) { //$NON-NLS-1$
            return new String[] { CSV_FILTER, "44/59/9,34," + (utf8 ? "76" : "0") + ",1" }; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        if ("application/x-dbf".equals(contentType)) { //$NON-NLS-1$
            return new String[] { DBASE_FILTER, DBASE_OPTIONS };
        }
        return null;
    }

    /** Whether the import options of {@code contentType} depend on the character set of the content. */
    static boolean needsCharsetCheck(String contentType) {
        return "text/csv".equals(contentType); //$NON-NLS-1$
    }

    /** Whether {@code extension} is a short, plain extension a copy may get. */
    static boolean isSafeExtension(String extension) {
        return extension != null && SAFE_EXTENSION.matcher(extension).matches();
    }
}
