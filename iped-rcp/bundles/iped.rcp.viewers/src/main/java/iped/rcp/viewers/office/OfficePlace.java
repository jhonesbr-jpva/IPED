package iped.rcp.viewers.office;

import iped.rcp.viewers.office.OfficeDocumentState.Kind;

/**
 * Where a hit of the Office viewer is, or what its view shows (task T095,
 * step 3/4), read over UNO: what the tests and the probes compare, never
 * pixels. One shape for the three kinds of document the legacy viewer
 * highlighted ({@code LibreOfficeViewer.java:636-849}):
 * <ul>
 * <li>{@link Kind#TEXT}: the text of the paragraph and the offset of the hit
 * in it (the hits of Writer are text ranges);</li>
 * <li>{@link Kind#SPREADSHEET}: the index and the name of the sheet and the
 * row and column of the cell (the hits of Calc are cells);</li>
 * <li>{@link Kind#PRESENTATION}: the index of the slide (the hits of Impress
 * are slides).</li>
 * </ul>
 *
 * @param kind      the kind of the document
 * @param part      the index of the sheet or of the slide, from 0; -1 for a
 *                  text
 * @param partName  the name of the sheet, {@code null} otherwise
 * @param row       the row of the cell, from 0; -1 otherwise
 * @param column    the column of the cell, from 0; -1 otherwise
 * @param paragraph the text of the paragraph of a text, {@code null}
 *                  otherwise
 * @param offset    the offset of the hit (or of the view cursor) in the
 *                  paragraph, in characters; -1 otherwise
 */
public record OfficePlace(Kind kind, int part, String partName, int row, int column, String paragraph, int offset) {

    /** A place in a text: the paragraph and the offset in it. */
    public static OfficePlace text(String paragraph, int offset) {
        return new OfficePlace(Kind.TEXT, -1, null, -1, -1, paragraph, offset);
    }

    /** A cell of a sheet. */
    public static OfficePlace cell(int sheet, String sheetName, int row, int column) {
        return new OfficePlace(Kind.SPREADSHEET, sheet, sheetName, row, column, null, -1);
    }

    /** A slide. */
    public static OfficePlace slide(int slide) {
        return new OfficePlace(Kind.PRESENTATION, slide, null, -1, -1, null, -1);
    }
}
