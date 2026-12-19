package iped.rcp.viewers.office;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Task T095, step 3/4: the rules of the highlight of the Office viewer that
 * need no UNO type ({@link OfficeHighlightRules}), against the legacy loops of
 * {@code LibreOfficeViewer.highlightText} ({@code LibreOfficeViewer.java:719-741,804-822}),
 * copied here as the oracle: the offsets of a term in the text of a cell or a
 * shape, overlapping ones included; and the steps of the text cursor, which
 * the legacy viewer cast to {@code short}.
 */
class OfficeHighlightRulesTest {

    private static final List<String[]> CASES = List.of(new String[] { "ipedofficealpha", "ipedofficealpha" }, //$NON-NLS-1$ //$NON-NLS-2$
            new String[] { "Total ipedofficealpha", "ipedofficealpha" }, //$NON-NLS-1$ //$NON-NLS-2$
            new String[] { "IPEDOFFICEALPHA and ipedOfficeAlpha", "ipedofficealpha" }, //$NON-NLS-1$ //$NON-NLS-2$
            new String[] { "aaaa", "aa" }, new String[] { "abc", "x" }, new String[] { "", "a" }, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            new String[] { "ação e AÇÃO", "ação" }, new String[] { "a\nb a", "a" }); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    @Test
    void theOffsetsOfATermAreThoseOfTheLegacyLoop() {
        for (String[] each : CASES) {
            assertEquals(legacyOffsets(each[0], each[1]), OfficeHighlightRules.occurrences(each[0], each[1]),
                    each[0] + " / " + each[1]);
        }
        assertEquals(List.of(0, 1, 2), OfficeHighlightRules.occurrences("aaaa", "aa"), "overlapping, as the legacy"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertEquals(List.of(6), OfficeHighlightRules.occurrences("Total ipedofficealpha", "ipedofficealpha")); //$NON-NLS-1$ //$NON-NLS-2$
        // an empty term would loop for ever in the legacy loop: nothing here
        assertEquals(List.of(), OfficeHighlightRules.occurrences("abc", "")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(List.of(), OfficeHighlightRules.occurrences(null, "a")); //$NON-NLS-1$
        assertEquals("", OfficeHighlightRules.fold(null)); //$NON-NLS-1$
    }

    @Test
    void theCursorMovesInStepsOfAShort() {
        assertEquals(List.of(), OfficeHighlightRules.cursorSteps(0));
        assertEquals(List.of(), OfficeHighlightRules.cursorSteps(-3));
        assertEquals(List.of((short) 15), OfficeHighlightRules.cursorSteps(15));
        assertEquals(List.of(Short.MAX_VALUE), OfficeHighlightRules.cursorSteps(Short.MAX_VALUE));
        assertEquals(List.of(Short.MAX_VALUE, (short) 1), OfficeHighlightRules.cursorSteps(Short.MAX_VALUE + 1));
        List<Short> steps = OfficeHighlightRules.cursorSteps(70_000);
        assertEquals(70_000, steps.stream().mapToInt(Short::intValue).sum());
        assertEquals(List.of(Short.MAX_VALUE, Short.MAX_VALUE, (short) (70_000 - 2 * Short.MAX_VALUE)), steps);
    }

    @Test
    void theColorsAreThoseOfTheLegacyViewer() {
        assertEquals(0xFFFF00, OfficeHighlightRules.HIGHLIGHT_BACK_COLOR);
        assertEquals(0x000000, OfficeHighlightRules.TEXT_HIT_COLOR);
        assertEquals(0xFF0000, OfficeHighlightRules.TERM_COLOR);
    }

    /**
     * The legacy loop ({@code LibreOfficeViewer.java:718-741}), with its
     * {@code short} offsets (the texts here are short): the text in lower
     * case, the term as it is.
     */
    private static List<Integer> legacyOffsets(String text, String term) {
        List<Integer> found = new ArrayList<>();
        String cellText = text.toLowerCase();
        short start = -1;
        short off = 0;
        do {
            off = (short) (start + 1);
            start = (short) cellText.indexOf(term, off);
            if (start != -1) {
                found.add((int) start);
            }
        } while (start != -1);
        return found;
    }
}
