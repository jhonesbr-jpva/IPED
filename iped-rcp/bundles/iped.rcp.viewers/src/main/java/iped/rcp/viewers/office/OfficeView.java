package iped.rcp.viewers.office;

/**
 * What the view of the frame of the Office viewer shows, read over UNO (task
 * T095, step 3/4): the place of the view cursor of a text, the active sheet
 * and the selected cell of a spreadsheet, the current slide of a presentation.
 * What the tests compare with the hits, never pixels.
 *
 * @param place     the place the view shows, {@code null} when the document
 *                  is of another kind or it cannot be read
 * @param selection the text selected by the view cursor of a text, the text of
 *                  the selected cell of a spreadsheet, empty otherwise
 */
public record OfficeView(OfficePlace place, String selection) {
}
