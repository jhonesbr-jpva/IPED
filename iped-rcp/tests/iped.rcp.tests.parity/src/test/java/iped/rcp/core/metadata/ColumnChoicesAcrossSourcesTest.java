package iped.rcp.core.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import iped.rcp.core.filters.ColumnChoices;

/**
 * Review of lane B of wave 4 (2026-12-08; task T187, inventory TB-18): the
 * values checked in the list of a header are kept for the next list of the
 * column ({@link ColumnChoices}), and a text is equal to another by its ord,
 * which is the ord of the doc values of the source it was counted on. After a
 * near-live reload (task T156) the same ord may be another text, and the
 * closed source can no longer give the text of the value: the next list would
 * check another value, and its "Filter" would filter by it, or fail on the
 * closed source until every column filter was cleared. The texts checked on a
 * replaced source are forgotten when a list of the column is counted on a new
 * one; the ranges, equal by their bounds, stay. In the package of the counts,
 * which makes the ranges. No case: the sources are compared by identity.
 */
class ColumnChoicesAcrossSourcesTest {

    private static final LookupOrd LOOKUP = new LookupOrd() {
        @Override
        public String lookupOrd(int ord) {
            return "value " + ord;
        }
    };

    @Test
    void theTextsCheckedOnAReplacedSourceAreForgottenAndTheRangesStay() {
        Object first = new Object();
        Object reloaded = new Object();
        ColumnChoices choices = new ColumnChoices();
        Set<ValueCount> types = choices.of("type", first);
        types.add(new ValueCount(LOOKUP, 7, 3));
        RangeCount range = new RangeCount(0, 100, 0, 5);
        choices.of("size", first).add(range);

        // a list counted on the same source checks them again
        assertSame(types, choices.of("type", first));
        assertTrue(choices.of("type", first).contains(new ValueCount(LOOKUP, 7, 99)));

        // a list counted on the source a reload swapped in: the ord 7 may be another text there
        Set<ValueCount> reloadedTypes = choices.of("type", reloaded);
        assertSame(types, reloadedTypes);
        assertTrue(reloadedTypes.isEmpty(), "a text checked on the replaced source stayed: " + reloadedTypes);
        // a range is equal by its bounds on any source
        Set<ValueCount> reloadedSizes = choices.of("size", reloaded);
        assertEquals(Set.of(range), reloadedSizes);
        assertTrue(reloadedSizes.contains(new RangeCount(0, 100, 3, 9)));

        // a text checked on the new source stays for the lists counted on it
        reloadedTypes.add(new ValueCount(LOOKUP, 4, 1));
        assertTrue(choices.of("type", reloaded).contains(new ValueCount(LOOKUP, 4, 2)));
        // without a source (a harness on one source) nothing is forgotten
        assertFalse(choices.of("type").isEmpty());

        // clearing every column filter forgets the values and their sources
        choices.clear();
        assertTrue(choices.of("type", first).isEmpty());
        choices.of("type", first).add(new ValueCount(LOOKUP, 1, 1));
        assertFalse(choices.of("type", first).isEmpty());
    }
}
