package iped.rcp.viewers.office;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The rules of the highlight of the Office viewer that need no UNO type (task
 * T095, step 3/4), ported from the legacy {@code LibreOfficeViewer.highlightText}
 * ({@code LibreOfficeViewer.java:636-849}): the colors and the occurrences of a
 * term in the text of a cell or of a shape. Shared by the UNO side
 * ({@code iped.rcp.viewers.office.uno}, defined by the child-first
 * {@link UnoClassLoader}, which takes this class from the bundle) and by the
 * parity harness.
 */
public final class OfficeHighlightRules {

    /** The background of a hit: {@code CharBackColor} in Writer, {@code CellBackColor} in Calc (yellow). */
    public static final int HIGHLIGHT_BACK_COLOR = 0xFFFF00;

    /** The color of the text of a hit in Writer (black on the yellow background). */
    public static final int TEXT_HIT_COLOR = 0x000000;

    /** The color of the characters of a term in a cell or a shape (red, bold and underlined). */
    public static final int TERM_COLOR = 0xFF0000;

    /**
     * The longest step of {@code XTextCursor.goRight}, which counts in a
     * {@code short}: the legacy viewer cast the offsets to {@code short}, so a
     * term past the 32767th character of a cell moved the cursor backwards
     * (and the search could start again at the beginning); here the cursor
     * moves in steps.
     */
    public static final int MAX_CURSOR_STEP = Short.MAX_VALUE;

    private OfficeHighlightRules() {
    }

    /**
     * The text of a cell or a shape as the legacy viewer compared it with a
     * term: in lower case ({@code String.toLowerCase()} of the legacy viewer,
     * here of the root locale, as the analyzer of the index folds the terms).
     */
    public static String fold(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT); //$NON-NLS-1$
    }

    /**
     * The offsets of {@code term} in the folded {@code text}, as the legacy loop
     * found them ({@code do { off = start + 1; start = text.indexOf(term, off); } while (start != -1)},
     * {@code LibreOfficeViewer.java:719-741,804-822}): every occurrence, the
     * overlapping ones included; the term is compared as it is (the terms of the
     * index are in lower case).
     *
     * @param text the text, not folded yet
     * @param term the term
     * @return the offsets, in order; empty for an empty term
     */
    public static List<Integer> occurrences(String text, String term) {
        List<Integer> found = new ArrayList<>();
        if (term == null || term.isEmpty()) {
            return found;
        }
        String folded = fold(text);
        for (int start = folded.indexOf(term); start >= 0; start = folded.indexOf(term, start + 1)) {
            found.add(start);
        }
        return found;
    }

    /**
     * The steps of at most {@value #MAX_CURSOR_STEP} characters that move a text
     * cursor by {@code count} characters ({@code XTextCursor.goRight} takes a
     * {@code short}).
     */
    public static List<Short> cursorSteps(int count) {
        List<Short> steps = new ArrayList<>();
        for (int left = Math.max(0, count); left > 0; left -= MAX_CURSOR_STEP) {
            steps.add((short) Math.min(left, MAX_CURSOR_STEP));
        }
        return steps;
    }
}
