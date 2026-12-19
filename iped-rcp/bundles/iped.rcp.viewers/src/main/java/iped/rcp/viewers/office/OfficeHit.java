package iped.rcp.viewers.office;

/**
 * A hit of the query terms in the document of the Office viewer, with the
 * highlight read back over UNO (task T095, step 3/4): what the tests compare
 * with the legacy rules, never pixels. The legacy viewer kept one hit per text
 * range in Writer, per cell in Calc and per slide and term in Impress
 * ({@code LibreOfficeViewer.java:636-849}).
 *
 * @param term          the term of the hit
 * @param place         where the hit is
 * @param text          the text of the hit: the text range in Writer, the
 *                      text of the cell in Calc, the text of the first match
 *                      on the slide in Impress
 * @param backColor     the background read back: {@code CharBackColor} of
 *                      the range in Writer, {@code CellBackColor} of the cell
 *                      in Calc, -1 in Impress
 * @param charColor     {@code CharColor} of the range in Writer, of the first
 *                      occurrence of the term in the cell in Calc and of the
 *                      first match on the slide in Impress; -1 when there is
 *                      none or it cannot be read
 * @param charWeight    {@code CharWeight} of that same text, {@code NaN}
 *                      when it cannot be read
 * @param charUnderline {@code CharUnderline} of that same text, -1 when it
 *                      cannot be read
 */
public record OfficeHit(String term, OfficePlace place, String text, int backColor, int charColor, float charWeight,
        int charUnderline) {
}
