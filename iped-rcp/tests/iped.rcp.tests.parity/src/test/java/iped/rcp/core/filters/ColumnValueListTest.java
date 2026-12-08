package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.junit.jupiter.api.Test;

import iped.rcp.core.metadata.LookupOrd;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;

/**
 * Task T187, second step (inventory TB-18): the model of the list of the
 * values of a column, which the header opens ({@link ColumnValueList}), the
 * values it keeps checked from one list to the next ({@link ColumnChoices})
 * and what the list reads of the column filters, without a case: the values
 * come from a lookup of their own. {@code ColumnFilterParityTest} compares the
 * lists, their search and their filters with the legacy
 * {@code MetadataValueSearchList} over the case copy, and
 * {@code NearLiveReloadTest} the lists of values across near-live reloads.
 */
class ColumnValueListTest {

    private static final String TEXT = "t187:text";

    /** The texts of the ords of the test values. */
    private static final String[] TEXTS = { "alpha", "Beta", "gamma", "delta (1)", "a much longer value of a field",
            "another quite long value of the same field" };

    private static final LookupOrd LOOKUP = new LookupOrd() {
        @Override
        public String lookupOrd(int ord) {
            return TEXTS[ord];
        }
    };

    private static ValueCount value(int ord, int count) {
        return new ValueCount(LOOKUP, ord, count);
    }

    private static ColumnValueList list(ValueCount... values) {
        return ColumnValueList.of(TEXT, new MetadataAggregator(null), List.of(values));
    }

    /**
     * Each row is the value with its count (the legacy
     * {@code ValueCount.toString}), in the order of the count; the search box
     * keeps the rows whose text contains the typed text, case sensitive, also
     * in the count, and every row for an empty text (the legacy
     * {@code FilteredList}).
     */
    @Test
    void theSearchKeepsTheRowsThatContainTheTextCaseSensitive() {
        ColumnValueList list = list(value(0, 3), value(1, 12), value(2, 1), value(3, 5));
        assertEquals(4, list.size());
        assertEquals(List.of("alpha (3)", "Beta (12)", "gamma (1)", "delta (1) (5)"),
                List.of(list.rowText(0), list.rowText(1), list.rowText(2), list.rowText(3)));
        assertArrayEquals(new int[] { 0, 1, 2, 3 }, list.matching(""));
        assertArrayEquals(new int[] { 0, 1, 2, 3 }, list.matching(null));
        assertArrayEquals(new int[] { 1, 3 }, list.matching("ta"));
        assertArrayEquals(new int[] { 1 }, list.matching("B"));
        assertArrayEquals(new int[] {}, list.matching("b"));
        // the count is part of the text of the row
        assertArrayEquals(new int[] { 1, 2, 3 }, list.matching("(1"));
        assertArrayEquals(new int[] {}, list.matching("zeta"));
    }

    /**
     * The text of the filter of the values chosen is the one of the legacy
     * {@code ValueCountQueryFilter}: the escaped field, the values between
     * brackets, separated by commas, cut with "(...)" once it passes 50
     * characters. The order of the values, the one of the hash sets the
     * legacy copies them into, is compared over the case copy
     * ({@code ColumnFilterParityTest}).
     */
    @Test
    void theTextOfTheFilterIsTheOneOfTheLegacyFilter() {
        assertEquals("t187\\:text:[]", ColumnValueList.label(TEXT, List.of()));
        assertEquals("t187\\:text:[alpha]", ColumnValueList.label(TEXT, List.of(value(0, 1))));
        assertEquals("t187\\:text:[alpha,Beta]", ColumnValueList.label(TEXT, List.of(value(0, 1), value(1, 1))));
        // the 50 characters are passed by the fourth value: the fifth is left out
        String cut = ColumnValueList.label(TEXT,
                List.of(value(0, 1), value(1, 1), value(2, 1), value(4, 1), value(5, 1)));
        assertEquals("t187\\:text:[alpha,Beta,gamma,a much longer value of a field(...)]", cut);
    }

    /** Nothing chosen: no filter, the legacy "Filter" takes the filter of the column out. */
    @Test
    void nothingChosenMakesNoFilter() throws Exception {
        assertNull(list(value(0, 1)).filterOf(List.of()));
    }

    /**
     * The values checked in the list of a column are the same set from one
     * list to the next, until every column filter is cleared.
     */
    @Test
    void theCheckedValuesOfAColumnAreKeptUntilCleared() {
        ColumnChoices choices = new ColumnChoices();
        Set<ValueCount> types = choices.of("type");
        assertTrue(types.isEmpty());
        types.add(value(1, 4));
        assertSame(types, choices.of("type"));
        // a value of a later count with the same ord is the same value
        assertTrue(choices.of("type").contains(value(1, 99)));
        assertFalse(choices.of("category").contains(value(1, 4)));
        choices.clear();
        assertNotSame(types, choices.of("type"));
        assertTrue(choices.of("type").isEmpty());
    }

    /**
     * The check boxes "Empty" and "Non empty" of a list show whether the
     * column has that filter (legacy {@code getContainsEmptyFilter} and
     * {@code getContainsNonEmptyFilter}); a set without lists of values reads
     * no source and is never rebuilt.
     */
    @Test
    void theListReadsTheEmptyAndNonEmptyFiltersOfItsColumn() throws Exception {
        TermQuery query = new TermQuery(new Term(TEXT, "x"));
        ColumnFilters empty = ColumnFilters.NONE
                .with(new ColumnFilter.Expression(TEXT, ColumnFilters.emptyExpression(TEXT), query));
        assertTrue(empty.isEmptyFilter(TEXT));
        assertFalse(empty.isNonEmptyFilter(TEXT));
        assertFalse(empty.isEmptyFilter("t187:other"));
        ColumnFilters nonEmpty = empty
                .with(new ColumnFilter.Expression(TEXT, ColumnFilters.nonEmptyExpression(TEXT), query));
        assertFalse(nonEmpty.isEmptyFilter(TEXT));
        assertTrue(nonEmpty.isNonEmptyFilter(TEXT));
        ColumnFilters contains = nonEmpty
                .with(new ColumnFilter.Expression(TEXT, ColumnFilters.containsExpression(TEXT, "x"), query));
        assertFalse(contains.isEmptyFilter(TEXT) || contains.isNonEmptyFilter(TEXT));
        assertFalse(ColumnFilters.NONE.with(ColumnFilters.equalTo(TEXT, "x")).isEmptyFilter(TEXT));

        assertNull(contains.source());
        assertTrue(contains.readsOnly(null));
        assertSame(contains, contains.on(null));
    }
}
