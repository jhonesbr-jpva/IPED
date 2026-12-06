package iped.rcp.core.export;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.TimeZone;
import java.util.function.IntFunction;

import org.apache.lucene.document.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.task.index.IndexItem;
import iped.engine.util.Util;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.utils.DateUtil;

/**
 * Writes properties of case items to a CSV file: "Export highlighted items
 * properties" and "Export checked items properties" of the results context
 * menu (task T152, parity inventory EX-01 and EX-08). Toolkit-free, so the
 * parity harness runs the same code as the export job of the UI.
 *
 * <p>
 * A port of the legacy {@code iped.app.ui.CopyProperties.doInBackground},
 * byte for byte: UTF-8 with a BOM; a header with each property name in upper
 * case between quotes, each followed by the delimiter of the catalog
 * ({@code CopyProperties.CSVDelimiter}), then CRLF; a row per document, in the
 * given order, with each value between quotes followed by the delimiter, then
 * CRLF. A value is the stored values of the field joined by {@code " | "};
 * the bookmark column ({@link CsvFormat#bookmarkColumn()}, the localized
 * header the legacy code uses as its name) holds the bookmarks of the item;
 * the four file dates, when present, are written in the format of the catalog
 * ({@code CopyProperties.CSVDateFormat}) in GMT; quotes are doubled and line
 * breaks become spaces. A document that fails is logged and its row ends
 * where it failed, without the line break, as in the legacy export.
 */
public final class PropertiesCsvExporter {

    private static final Logger LOGGER = LoggerFactory.getLogger(PropertiesCsvExporter.class);

    private static final byte[] UTF8_BOM = { (byte) 0xEF, (byte) 0xBB, (byte) 0xBF };

    private PropertiesCsvExporter() {
    }

    /**
     * The texts of the catalog the legacy CSV uses.
     *
     * @param delimiter      written after each value ({@code CopyProperties.CSVDelimiter})
     * @param datePattern    of the four file dates ({@code CopyProperties.CSVDateFormat})
     * @param bookmarkColumn the name of the bookmark column ({@code ResultTableModel.bookmark})
     */
    public record CsvFormat(String delimiter, String datePattern, String bookmarkColumn) {

        /** The texts of the catalog of the UI locale, formatted as the legacy formats them. */
        public static CsvFormat ofCatalog() {
            return new CsvFormat(legacy("CopyProperties.CSVDelimiter"), legacy("CopyProperties.CSVDateFormat"), //$NON-NLS-1$ //$NON-NLS-2$
                    FieldGroups.legacyName(FieldGroups.BOOKMARK));
        }
    }

    /**
     * Writes the {@code fields} (legacy names: the bookmark column by its
     * localized header) of the documents {@code luceneIds} of {@code source}
     * to {@code file}.
     *
     * @return the rows written; fewer than the documents after a cancel
     * @throws IOException when the file cannot be written
     */
    public static int export(IPEDMultiSource source, List<Integer> luceneIds, List<String> fields, File file,
            CsvFormat format, ExportProgress progress) throws IOException {
        return export(luceneIds, docId -> source.getReader().document(docId),
                docId -> Util.concatStrings(source.getMultiBookmarks().getBookmarkList(source.getItemId(docId))),
                fields, file, format, progress);
    }

    /** Reads a stored document. */
    interface DocReader {
        Document document(int docId) throws IOException;
    }

    /**
     * {@link #export(IPEDMultiSource, List, List, File, CsvFormat, ExportProgress)}
     * over any document reader and bookmark text of a document (the legacy
     * {@code Util.concatStrings} of the bookmark list of its item).
     */
    static int export(List<Integer> luceneIds, DocReader docs, IntFunction<String> bookmarks, List<String> fields,
            File file, CsvFormat format, ExportProgress progress) throws IOException {
        SimpleDateFormat df = new SimpleDateFormat(format.datePattern());
        df.setTimeZone(TimeZone.getTimeZone("GMT")); //$NON-NLS-1$
        int done = 0;
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(UTF8_BOM);
            try (Writer writer = new BufferedWriter(new OutputStreamWriter(fos, StandardCharsets.UTF_8))) {
                for (String field : fields) {
                    // the legacy upper case of the default locale, without escaping
                    writer.write("\"" + field.toUpperCase() + "\"" + format.delimiter()); //$NON-NLS-1$ //$NON-NLS-2$
                }
                writer.write("\r\n"); //$NON-NLS-1$
                for (int docId : luceneIds) {
                    progress.progress(++done, luceneIds.size());
                    try {
                        writeRow(writer, docs, bookmarks, docId, fields, format, df);
                    } catch (Exception e) {
                        LOGGER.warn("Error exporting the properties of doc {}", docId, e); //$NON-NLS-1$
                    }
                    if (progress.isCanceled()) {
                        break;
                    }
                }
            }
        }
        return done;
    }

    private static void writeRow(Writer writer, DocReader docs, IntFunction<String> bookmarks, int docId,
            List<String> fields, CsvFormat format, SimpleDateFormat df) throws Exception {
        Document doc = docs.document(docId);
        for (String field : fields) {
            String[] values = new String[1];
            if (!field.equals(format.bookmarkColumn())) {
                values = doc.getValues(field);
            } else {
                values[0] = bookmarks.apply(docId);
            }
            if (values.length > 0 && values[0] == null) {
                values[0] = ""; //$NON-NLS-1$
            }
            if (values.length > 0 && !values[0].isEmpty() && (field.equals(IndexItem.ACCESSED)
                    || field.equals(IndexItem.CREATED) || field.equals(IndexItem.MODIFIED)
                    || field.equals(IndexItem.CHANGED))) {
                values[0] = df.format(DateUtil.stringToDate(values[0]));
            }
            String value = String.join(" | ", values); //$NON-NLS-1$
            String escapedVal = value.replace("\"", "\"\"").replaceAll("\r|\n", " "); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            writer.write("\"" + escapedVal + "\"" + format.delimiter()); //$NON-NLS-1$ //$NON-NLS-2$
        }
        writer.write("\r\n"); //$NON-NLS-1$
    }

    /**
     * A text of the desktop catalog formatted as the legacy
     * {@code Messages.getString} formats every text.
     */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }
}
