package iped.rcp.core.export;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.task.index.IndexItem;

/**
 * Writes the indexed words of a case to a text file: "Export indexed words"
 * of the results context menu (task T152, parity inventory EX-09).
 * Toolkit-free, so the parity harness runs the same code as the export job of
 * the UI.
 *
 * <p>
 * A port of the legacy {@code iped.app.ui.ExportIndexedTerms.doInBackground}:
 * the terms of the name field, then those of the content field, of the
 * composite reader of the case, each in index order and followed by CRLF, in
 * UTF-8 without a BOM. The progress (and the cancel) is checked every
 * {@value #PROGRESS_STEP} words; an error is logged and ends the export, as
 * in the legacy one, which shows no message.
 */
public final class IndexedTermsExporter {

    /** Words between two progress reports of the legacy export. */
    public static final int PROGRESS_STEP = 1_000_000;

    private static final Logger LOGGER = LoggerFactory.getLogger(IndexedTermsExporter.class);

    private IndexedTermsExporter() {
    }

    /**
     * Writes the indexed words of {@code reader} to {@code file}.
     *
     * @return the words written
     */
    public static long export(LeafReader reader, File file, ExportProgress progress) {
        long words = 0;
        try (Writer writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8))) {
            for (String field : new String[] { IndexItem.NAME, IndexItem.CONTENT }) {
                Terms terms = reader.terms(field);
                if (terms == null) {
                    continue;
                }
                TermsEnum termsEnum = terms.iterator();
                while (termsEnum.next() != null) {
                    writer.write(termsEnum.term().utf8ToString());
                    writer.write("\r\n"); //$NON-NLS-1$
                    if (++words % PROGRESS_STEP == 0) {
                        progress.progress(words, ExportProgress.UNKNOWN_TOTAL);
                        if (progress.isCanceled()) {
                            break;
                        }
                    }
                }
                if (progress.isCanceled()) {
                    break;
                }
            }
        } catch (Exception e) {
            LOGGER.error("Error exporting the indexed words to {}", file, e); //$NON-NLS-1$
        }
        return words;
    }
}
