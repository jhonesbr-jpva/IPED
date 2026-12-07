package iped.rcp.views;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;

import org.eclipse.swt.SWT;
import org.junit.jupiter.api.Test;

import iped.app.ui.ResultTableListener;
import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;

/**
 * Task T169 (inventory KB-08): the type-to-find of the results table, the
 * legacy {@code ResultTableListener.keyTyped}, {@code findRow} and
 * {@code compare} ({@code ResultTableListener.java:386-458}). The binary
 * search by the collator at primary strength finds the first row after the
 * highlighted one that starts with the text, going round to the top; its
 * quirks are kept (the highlighted row is never found; with no row
 * highlighted the last row is never found); and the text adds the characters
 * typed within 500 ms, except the same single character typed again. The
 * SWTBot side (the table, the sort, the bookmark keys) is
 * {@code ResultsTypeToFindTest}. The scan the binary search is checked
 * against compares by the legacy {@code compare} itself, run by reflection on
 * a {@code ResultTableListener} (review of the wave 3 integration).
 */
class TypeToFindTest {

    private static final Collator COLLATOR = TypeToFind.newCollator();

    /** The legacy listener, whose private {@code compare(String, String)} is the oracle of the scan. */
    private static final ResultTableListener LEGACY = new ResultTableListener();

    private static final Method LEGACY_COMPARE = legacyCompare();

    private static Method legacyCompare() {
        try {
            Method compare = ResultTableListener.class.getDeclaredMethod("compare", String.class, String.class);
            compare.setAccessible(true);
            return compare;
        } catch (NoSuchMethodException e) {
            throw new AssertionError("the legacy ResultTableListener.compare(String, String) is gone", e);
        }
    }

    /** The legacy {@code ResultTableListener.compare} of a cell and a text. */
    private static int legacy(String cell, String search) {
        try {
            return (int) LEGACY_COMPARE.invoke(LEGACY, cell, search);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new AssertionError(e);
        }
    }

    /** Names in ascending order of the collator, with an empty cell first. */
    private static final List<String> NAMES = List.of("", "abacate", "Ábaco", "abelha", "Abóbora", "bala", "Banana",
            "cajá", "caju", "Coco", "damasco");

    private static IntFunction<String> cells(List<String> names) {
        return names::get;
    }

    private static int find(List<String> names, int highlighted, String search) {
        return TypeToFind.find(cells(names), names.size(), highlighted, search, COLLATOR);
    }

    /** The rows are sorted by the collator, as the search takes them. */
    @Test
    void theNamesOfTheTestAreInTheOrderOfTheCollator() {
        List<String> sorted = new ArrayList<>(NAMES);
        sorted.sort(COLLATOR);
        assertEquals(NAMES, sorted);
    }

    /** The first row after the highlighted one that starts with the text, by the collator (case and accents aside). */
    @Test
    void findsTheFirstRowAfterTheHighlightedOneThatStartsWithTheText() {
        assertEquals(1, find(NAMES, 0, "ab"));
        assertEquals(1, find(NAMES, 0, "AB"));
        assertEquals(2, find(NAMES, 1, "ab"), "the next row that starts with the text");
        assertEquals(1, find(NAMES, 0, "ÁBAC"), "case and accents aside");
        assertEquals(2, find(NAMES, 1, "ÁBAC"));
        assertEquals(4, find(NAMES, 0, "abo"));
        assertEquals(5, find(NAMES, 2, "b"));
        assertEquals(8, find(NAMES, 7, "caj"));
        assertEquals(-1, find(NAMES, 0, "x"), "no row starts with the text");
        assertEquals(-1, find(NAMES, 0, "abacatex"), "a text longer than the cell");
    }

    /** Past the last row that starts with the text, the search goes round to the top. */
    @Test
    void goesRoundToTheTop() {
        assertEquals(1, find(NAMES, 4, "ab"), "from the last row of 'ab'");
        assertEquals(1, find(NAMES, 9, "a"));
        assertEquals(5, find(NAMES, 6, "b"));
        assertEquals(7, find(NAMES, 8, "caj"));
    }

    /** The legacy quirks: the highlighted row is never found, and with no row highlighted the last row is not. */
    @Test
    void keepsTheQuirksOfTheLegacySearch() {
        assertEquals(-1, find(NAMES, 10, "dam"), "the only row that starts with the text is the highlighted one");
        assertEquals(-1, find(NAMES, -1, "dam"), "with no row highlighted the search starts after the last row");
        assertEquals(1, find(NAMES, -1, "a"), "with no row highlighted the first match from the top");
        assertEquals(10, find(NAMES, 9, "dam"), "the last row, after the highlighted one");
        assertEquals(-1, find(List.of(), -1, "a"), "no rows");
        assertEquals(-1, find(List.of("a"), -1, "a"), "a single row is the last row");
        assertEquals(-1, find(List.of("a"), 0, "a"), "a single row is the highlighted row");
    }

    /** An empty cell is before every text; a cell longer than the text is compared by its start. */
    @Test
    void comparesTheStartOfTheCell() {
        assertTrue(TypeToFind.compare("", "a", COLLATOR) < 0);
        assertEquals(0, TypeToFind.compare("", "", COLLATOR));
        assertEquals(0, TypeToFind.compare("Ábaco", "ab", COLLATOR));
        assertTrue(TypeToFind.compare("bala", "ab", COLLATOR) > 0);
        assertTrue(TypeToFind.compare("a", "ab", COLLATOR) < 0);
    }

    /**
     * Over rows sorted by the collator, the binary search finds what a scan
     * of the rows after the highlighted one, then from the top, finds, the
     * scan comparing by the legacy {@code compare}; and the compare of the RCP
     * has the sign of the legacy one over every name and text of the test.
     */
    @Test
    void theBinarySearchFindsWhatAScanFinds() {
        List<String> names = new ArrayList<>();
        String[] parts = { "a", "á", "b", "ç", "c", "d", "e", "é", "x" };
        for (String first : parts) {
            for (String second : parts) {
                for (String third : parts) {
                    names.add(first + second + third);
                    names.add((first + second).toUpperCase(Locale.ROOT) + third + "z");
                }
            }
        }
        names.sort(COLLATOR);
        List<String> searches = List.of("a", "ab", "ÁB", "ç", "ca", "x", "xxx", "xé", "bz", "q", "e");
        List<String> cells = new ArrayList<>(names);
        cells.addAll(NAMES);
        for (String search : searches) {
            for (String cell : cells) {
                assertEquals(Integer.signum(legacy(cell, search)),
                        Integer.signum(TypeToFind.compare(cell, search, COLLATOR)),
                        "'" + cell + "' against '" + search + "'");
            }
        }
        for (String search : searches) {
            for (int highlighted = -1; highlighted < names.size(); highlighted += 17) {
                assertEquals(scan(names, highlighted, search), find(names, highlighted, search),
                        "'" + search + "' after row " + highlighted);
            }
        }
    }

    /**
     * The search as a scan by the legacy {@code compare}: the rows after the
     * highlighted one, then the rows before it.
     */
    private static int scan(List<String> names, int highlighted, String search) {
        int initial = highlighted < 0 ? names.size() - 1 : highlighted;
        for (int row = initial + 1; row < names.size(); row++) {
            if (legacy(names.get(row), search) == 0) {
                return row;
            }
        }
        for (int row = 0; row < initial; row++) {
            if (legacy(names.get(row), search) == 0) {
                return row;
            }
        }
        return -1;
    }

    /**
     * The text adds the characters typed within 500 ms; the same single
     * character typed again keeps the text; after more than 500 ms the text
     * starts again.
     */
    @Test
    void theTextAddsTheCharactersTypedWithin500Ms() {
        TypeToFind typed = new TypeToFind();
        long time = 1_000_000;
        assertEquals("a", typed.type('a', time));
        assertEquals("a", typed.type('a', time += 100), "the same letter again moves on");
        assertEquals("a", typed.type('a', time += 100));
        assertEquals("ab", typed.type('b', time += 100));
        assertEquals("abb", typed.type('b', time += 100), "a repeated letter after others adds");
        assertEquals("abbc", typed.type('c', time += TypeToFind.KEY_INTERVAL_MILLIS), "exactly 500 ms still adds");
        assertEquals("d", typed.type('d', time += TypeToFind.KEY_INTERVAL_MILLIS + 1), "more than 500 ms starts again");
        assertEquals("d", typed.type('d', time += 600));
        assertEquals("dD", typed.type('D', time += 10), "another character, also of the other case, adds");
    }

    /** The keys of the legacy filter: characters without Ctrl, Alt or Shift, but Space, Tab, Esc, Backspace, Delete. */
    @Test
    void typesTheCharactersOfTheLegacyFilter() {
        for (char character : new char[] { 'a', 'Z', '7', 'ç', 'é', '.', '-', SWT.CR }) {
            assertTrue(TypeToFind.typesText(character, 0), "'" + character + "'");
        }
        for (char character : new char[] { ' ', SWT.TAB, SWT.ESC, SWT.BS, SWT.DEL, 0 }) {
            assertFalse(TypeToFind.typesText(character, 0), "character " + (int) character);
        }
        for (int modifier : new int[] { SWT.CTRL, SWT.ALT, SWT.SHIFT, SWT.COMMAND, SWT.CTRL | SWT.ALT }) {
            assertFalse(TypeToFind.typesText('a', modifier), "modifier " + modifier);
        }
    }

    /** Date columns do not react (the Aceite of T169; divergence DV-49): the file dates, the time stamps, Date metadata. */
    @Test
    void theDateColumnsAreTheFileDatesTheTimeStampsAndTheDateMetadata() {
        for (String field : List.of(BasicProps.CREATED, BasicProps.MODIFIED, BasicProps.ACCESSED, BasicProps.CHANGED,
                BasicProps.TIMESTAMP)) {
            assertTrue(TypeToFind.isDateField(field), field);
        }
        for (String field : List.of(BasicProps.NAME, BasicProps.TIME_EVENT, BasicProps.PATH, BasicProps.CATEGORY)) {
            assertFalse(TypeToFind.isDateField(field), field);
        }
        String dateMetadata = "t169:testDate";
        assertFalse(TypeToFind.isDateField(dateMetadata));
        MetadataUtil.setMetadataType(dateMetadata, Date.class);
        assertTrue(TypeToFind.isDateField(dateMetadata));
    }
}
