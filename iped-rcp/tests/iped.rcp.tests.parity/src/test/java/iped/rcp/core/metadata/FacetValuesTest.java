package iped.rcp.core.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import iped.rcp.core.metadata.FacetValues.ValueFilter;

/**
 * Task T176 (inventory MD-09, MD-10): the value filter and the text the copy
 * button of the metadata facet panel copies, without a case, as the legacy
 * {@code MetadataPanel} computes them ({@code filter},
 * {@code sortAndUpdateList}, {@code copyResultsToClipboard}). The filter
 * keeps the counted values whose text contains the typed text, ignoring case,
 * without changing their counts, and always starts from the counted values;
 * the legacy arrays it sorts in place (categories, money) decide the order of
 * the ties. The comparison with the legacy panel itself, on the case copy, is
 * {@code FacetPanelParityTest}.
 */
class FacetValuesTest {

    private static final String LINE = System.lineSeparator();

    @Test
    void theFilterKeepsTheValuesContainingTheTextIgnoringCase() {
        Texts texts = new Texts("Alpha", "beta", "ALPHABET", "gamma", null, "");
        FacetValues counted = texts.counted(5, 9, 1, 7, 2, 3);

        assertEquals(List.of("Alpha (5)", "ALPHABET (1)"), shown(counted.filteredBy("alPH").sortedBy(FacetSort.COUNT)),
                "the counts are the counted ones");
        assertEquals(List.of("beta (9)", "gamma (7)", "Alpha (5)", "ALPHABET (1)"),
                shown(counted.filteredBy("a").sortedBy(FacetSort.COUNT)));
        // the text is not trimmed: no value has a space
        assertEquals(List.of(), shown(counted.filteredBy(" alpha").sortedBy(FacetSort.COUNT)));
        assertEquals(List.of(), shown(counted.filteredBy("t176-no-such-value").sortedBy(FacetSort.COUNT)));
        // a value without text matches no text (the null check of the legacy filter)
        assertEquals(List.of(), shown(counted.filteredBy("nul").sortedBy(FacetSort.COUNT)));
        // an empty text keeps every value
        List<String> all = shown(counted.sortedBy(FacetSort.COUNT));
        assertEquals(6, all.size());
        assertEquals(all, shown(counted.filteredBy("").sortedBy(FacetSort.COUNT)));
        assertEquals(all, shown(counted.filteredBy((String) null).sortedBy(FacetSort.COUNT)));
    }

    @Test
    void theFilterStartsFromTheCountedValues() {
        Texts texts = new Texts("red", "green", "blue", "grey");
        FacetValues green = texts.counted(1, 2, 3, 4).filteredBy("GREEN").sortedBy(FacetSort.COUNT);
        assertEquals(List.of("green (2)"), shown(green));
        // another text filters the counted values, not the values listed
        assertEquals(List.of("grey (4)", "blue (3)", "green (2)", "red (1)"),
                shown(green.filteredBy("e").sortedBy(FacetSort.COUNT)));
        assertEquals(List.of("grey (4)", "green (2)"), shown(green.filteredBy("gr").sortedBy(FacetSort.COUNT)));
        // in the counted order until sorted
        assertEquals(List.of("red (1)", "green (2)", "blue (3)", "grey (4)"), shown(green.filteredBy("")));
    }

    /**
     * A filter is computed off the UI thread over the values of one count
     * ({@link FacetValues#filterOf}) and applies to the values of that count
     * only, sorted or filtered since.
     */
    @Test
    void aFilterAppliesOnlyToTheValuesOfItsCount() {
        Texts texts = new Texts("one", "two", "three");
        FacetValues counted = texts.counted(1, 2, 3);
        ValueFilter filter = counted.filterOf("T");
        assertEquals("T", filter.text());
        assertEquals("", counted.filterOf("").text());
        assertTrue(counted.accepts(filter));
        assertTrue(counted.sortedBy(FacetSort.ALPHANUMERIC).accepts(filter));
        assertTrue(counted.filteredBy("o").sortedBy(FacetSort.COUNT).accepts(filter));
        assertEquals(List.of("three (3)", "two (2)"),
                shown(counted.sortedBy(FacetSort.COUNT).filteredBy(filter).sortedBy(FacetSort.COUNT)));

        FacetValues recounted = texts.counted(1, 2, 3);
        assertFalse(recounted.accepts(filter), "a filter of another count");
        assertThrows(IllegalArgumentException.class, () -> recounted.filteredBy(filter));
        assertFalse(FacetValues.EMPTY.accepts(filter));
        assertTrue(FacetValues.EMPTY.accepts(FacetValues.EMPTY.filterOf("x")));
        assertEquals(0, FacetValues.EMPTY.filteredBy("x").sortedBy(FacetSort.COUNT).size());
    }

    /**
     * The legacy panel sorts the categories alphanumerically in place: the
     * filtered array when a text filters them, which leaves the counted array
     * in its order, or the counted array itself after an empty text, which
     * then decides the order of the ties of the next sorts and filters.
     */
    @Test
    void categoriesSortInPlaceAsTheLegacyArrays() {
        // ords 0..3; by name: Audio (ord 1), Contacts (3), Docs (0), Images (2)
        Texts texts = new Texts("Docs", "Audio", "Images", "Contacts");
        int[] ranks = { 2, 0, 3, 1 };
        FacetValues counted = FacetValues.of(texts.values(5, 5, 5, 1), ranks);

        FacetValues filtered = counted.filteredBy("o").sortedBy(FacetSort.COUNT);
        assertEquals(List.of("Docs (5)", "Audio (5)", "Contacts (1)"), shown(filtered), "ties in the counted order");
        filtered = filtered.sortedBy(FacetSort.ALPHANUMERIC);
        assertEquals(List.of("Audio (5)", "Contacts (1)", "Docs (5)"), shown(filtered));
        assertEquals(List.of("Audio (5)", "Docs (5)", "Contacts (1)"), shown(filtered.sortedBy(FacetSort.COUNT)),
                "the filtered array sorted in place: ties in the alphanumeric order");

        // an empty text lists the counted array itself, which the filtered sort left as counted
        FacetValues all = filtered.filteredBy("");
        assertEquals(List.of("Docs (5)", "Audio (5)", "Images (5)", "Contacts (1)"), shown(all));
        all = all.sortedBy(FacetSort.ALPHANUMERIC);
        assertEquals(List.of("Audio (5)", "Contacts (1)", "Docs (5)", "Images (5)"), shown(all));
        // the counted array is sorted now: the ties of the next sort and filter in the alphanumeric order
        assertEquals(List.of("Audio (5)", "Docs (5)", "Images (5)", "Contacts (1)"),
                shown(all.sortedBy(FacetSort.COUNT)));
        assertEquals(List.of("Audio (5)", "Docs (5)", "Contacts (1)"),
                shown(all.sortedBy(FacetSort.COUNT).filteredBy("o").sortedBy(FacetSort.COUNT)));
        // a new count has its ties in the counted order
        assertEquals(List.of("Docs (5)", "Audio (5)", "Contacts (1)"),
                shown(FacetValues.of(texts.values(5, 5, 5, 1), ranks).filteredBy("o").sortedBy(FacetSort.COUNT)));
    }

    @Test
    void moneySortsInPlaceByAmount() {
        Texts texts = new Texts("$ 10.00", "$ 2,000.00", "$ 300.00", "$ 40.00");
        List<ValueCount> values = new ArrayList<>();
        int[] counts = { 7, 7, 1, 7 };
        for (int ord = 0; ord < counts.length; ord++) {
            values.add(new MoneyCount(texts, ord, counts[ord]));
        }
        FacetValues counted = FacetValues.of(values, null);

        FacetValues filtered = counted.filteredBy("00.").sortedBy(FacetSort.ALPHANUMERIC);
        assertEquals(List.of("$ 2,000.00 (7)", "$ 300.00 (1)"), shown(filtered), "largest amount first");
        assertEquals(List.of("$ 10.00 (7)", "$ 2,000.00 (7)", "$ 40.00 (7)", "$ 300.00 (1)"),
                shown(filtered.filteredBy("").sortedBy(FacetSort.COUNT)),
                "the filtered array sorted in place leaves the counted one in its order");

        FacetValues all = counted.filteredBy("").sortedBy(FacetSort.ALPHANUMERIC);
        assertEquals(List.of("$ 2,000.00 (7)", "$ 300.00 (1)", "$ 40.00 (7)", "$ 10.00 (7)"), shown(all));
        assertEquals(List.of("$ 2,000.00 (7)", "$ 40.00 (7)", "$ 10.00 (7)", "$ 300.00 (1)"),
                shown(all.sortedBy(FacetSort.COUNT)), "ties in the order the amounts sorted the counted array");
    }

    @Test
    void plainTextKeepsTheCountedOrderAlphanumerically() {
        FacetValues sorted = new Texts("b", "a", "c").counted(1, 3, 2).filteredBy("")
                .sortedBy(FacetSort.ALPHANUMERIC);
        assertEquals(List.of("b (1)", "a (3)", "c (2)"), shown(sorted), "the order of the aggregator");
        assertSame(sorted, sorted.sortedBy(FacetSort.ALPHANUMERIC));
        assertNotSame(sorted, sorted.sortedBy(FacetSort.COUNT));
    }

    /**
     * The copy button copies the text of each value listed, in the order
     * listed, each followed by the line separator; values without text are
     * left out, and no value listed copies an empty text.
     */
    @Test
    void theCopiedTextIsTheListedValuesOnePerLine() {
        Texts texts = new Texts("Alpha", "", "beta", null, "Gamma");
        FacetValues counted = texts.counted(1, 9, 5, 9, 3);
        assertEquals("beta" + LINE + "Gamma" + LINE + "Alpha" + LINE,
                counted.sortedBy(FacetSort.COUNT).clipboardText(), "by count, without the values without text");
        assertEquals("Alpha" + LINE + "beta" + LINE + "Gamma" + LINE,
                counted.sortedBy(FacetSort.ALPHANUMERIC).clipboardText());
        assertEquals("Gamma" + LINE, counted.filteredBy("MA").sortedBy(FacetSort.COUNT).clipboardText());
        assertEquals("", counted.filteredBy("t176-no-such-value").sortedBy(FacetSort.COUNT).clipboardText());
        assertEquals("", FacetValues.EMPTY.clipboardText());
    }

    /**
     * Task T193 (inventory MD-11): the clear of all the filters empties the
     * list and keeps the values, as the legacy {@code clearFilter} empties the
     * {@code JList} and keeps {@code array} and {@code filteredArray}: nothing
     * shown nor copied; the same order shows nothing; another order shows the
     * values the value filter kept, sorted; a value filter starts from the
     * counted values; a filter computed before the clear still applies.
     */
    @Test
    void theClearOfAllTheFiltersEmptiesTheListAndKeepsTheValues() {
        Texts texts = new Texts("red", "green", "blue", "grey");
        FacetValues counted = texts.counted(1, 2, 3, 4);
        FacetValues.ValueFilter pending = counted.filterOf("R");
        FacetValues filtered = counted.filteredBy("GR").sortedBy(FacetSort.COUNT);
        assertEquals(List.of("grey (4)", "green (2)"), shown(filtered));

        FacetValues cleared = filtered.cleared();
        assertEquals(List.of(), shown(cleared), "nothing listed");
        assertEquals(0, cleared.size());
        assertEquals("", cleared.clipboardText(), "nothing copied");
        assertEquals(FacetSort.COUNT, cleared.sort(), "the order stays");
        assertSame(cleared, cleared.cleared());
        assertSame(cleared, cleared.sortedBy(FacetSort.COUNT), "the same order lists nothing");
        assertEquals(List.of("green (2)", "grey (4)"), shown(cleared.sortedBy(FacetSort.ALPHANUMERIC)),
                "another order lists the values the value filter kept");
        assertEquals(List.of("grey (4)", "green (2)"),
                shown(cleared.sortedBy(FacetSort.ALPHANUMERIC).sortedBy(FacetSort.COUNT)));
        assertEquals(List.of("grey (4)", "blue (3)", "green (2)", "red (1)"),
                shown(cleared.filteredBy("").sortedBy(FacetSort.COUNT)), "a value filter starts from the counted values");
        assertTrue(cleared.accepts(pending), "a value filter of the same count still applies");
        assertEquals(List.of("grey (4)", "green (2)", "red (1)"),
                shown(cleared.filteredBy(pending).sortedBy(FacetSort.COUNT)));
        assertSame(FacetValues.EMPTY, FacetValues.EMPTY.cleared());
    }

    private static List<String> shown(FacetValues values) {
        List<String> texts = new ArrayList<>();
        for (ValueCount value : values.shown()) {
            texts.add(value.toString());
        }
        return texts;
    }

    /** The texts of the ords of a field, as its doc values resolve them. */
    private static final class Texts extends LookupOrd {

        private final String[] texts;

        Texts(String... texts) {
            this.texts = texts;
        }

        @Override
        public String lookupOrd(int ord) {
            return texts[ord];
        }

        /** One value per ord, with {@code counts}, in the ord order (the order of the aggregator). */
        List<ValueCount> values(int... counts) {
            List<ValueCount> values = new ArrayList<>();
            for (int ord = 0; ord < counts.length; ord++) {
                values.add(new ValueCount(this, ord, counts[ord]));
            }
            return values;
        }

        FacetValues counted(int... counts) {
            return FacetValues.of(values(counts), null);
        }
    }
}
