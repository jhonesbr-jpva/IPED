package iped.rcp.viewers.office;

/**
 * The state of a document in an {@link OfficeFrame}, read over UNO from the
 * model of the document (task T095): what the tests and the probes check,
 * never pixels.
 *
 * @param url                the URL of the model ({@code XModel.getURL}); empty
 *                           for a new document
 * @param kind               the kind of document, by the services of the model
 * @param readOnly           whether the document is read-only
 *                           ({@code XStorable.isReadonly})
 * @param macroExecutionMode the {@code MacroExecutionMode} of the media
 *                           descriptor of the model, -1 when absent
 * @param updateDocMode      the {@code UpdateDocMode} of the media descriptor of
 *                           the model, -1 when absent
 * @param hidden             the {@code Hidden} of the media descriptor of the
 *                           model
 * @param modified           whether the document is modified
 */
public record OfficeDocumentState(String url, Kind kind, boolean readOnly, int macroExecutionMode, int updateDocMode,
        boolean hidden, boolean modified) {

    /** The kind of an office document. */
    public enum Kind {
        /** Writer: {@code com.sun.star.text.TextDocument}. */
        TEXT,
        /** Calc: {@code com.sun.star.sheet.SpreadsheetDocument}. */
        SPREADSHEET,
        /** Impress: {@code com.sun.star.presentation.PresentationDocument}. */
        PRESENTATION,
        /** Draw: {@code com.sun.star.drawing.DrawingDocument}. */
        DRAWING,
        /** Any other model. */
        OTHER
    }
}
