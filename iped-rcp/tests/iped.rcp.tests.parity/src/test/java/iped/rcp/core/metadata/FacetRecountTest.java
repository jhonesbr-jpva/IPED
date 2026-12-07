package iped.rcp.core.metadata;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.FacetRecount.Request;
import iped.rcp.core.metadata.FacetRecount.Trigger;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T175 (inventory MD-07): the state of a recount of the metadata facet
 * panel, without a case. The legacy {@code MetadataPanel.updateList} chooses
 * again, after a count, the values equal to the chosen ones by the equality
 * of {@code ValueCount} ({@link FacetRecount#restoredRows}), unless the last
 * action of the panel was "Update" (the flag {@code updateAction}); a recount
 * started with the facet filter applied suspends it. The counts, the
 * selection and the listing against the legacy panel itself are
 * {@code FacetPanelParityTest}.
 */
class FacetRecountTest {

    private static final IResultSetFilter FACET_FILTER = result -> result;
    private static final IResultSetFilter DUPLICATES_FILTER = result -> result;

    @Test
    void theValuesEqualToTheChosenOnesAreChosenAgainInOrder() {
        List<ValueCount> chosen = List.of(value(3), value(7));
        assertArrayEquals(new int[] { 0, 2 },
                FacetRecount.restoredRows(chosen, List.of(value(7), value(1), value(3))));
        // the values compare by their ord, whatever the property they count
        assertArrayEquals(new int[] { 1 }, FacetRecount.restoredRows(List.of(value(4)), List.of(value(0), value(4))));
        assertArrayEquals(new int[0], FacetRecount.restoredRows(List.of(value(9)), List.of(value(0), value(4))));
        assertArrayEquals(new int[0], FacetRecount.restoredRows(List.of(), List.of(value(0), value(4))));
        assertArrayEquals(new int[0], FacetRecount.restoredRows(chosen, List.of()));
    }

    /**
     * The legacy array has one slot per distinct chosen value, filled from its
     * start: when only some of them are listed again, the zeros left at its
     * end choose the first row too.
     */
    @Test
    void aPartialMatchAlsoChoosesTheFirstRowAsTheLegacyArray() {
        List<ValueCount> chosen = List.of(value(3), value(99), value(5));
        assertArrayEquals(new int[] { 0, 2 }, FacetRecount.restoredRows(chosen, List.of(value(1), value(8), value(3))));
        assertArrayEquals(new int[] { 0, 1, 3 },
                FacetRecount.restoredRows(chosen, List.of(value(1), value(5), value(8), value(3))));
        // the first row matched: chosen once
        assertArrayEquals(new int[] { 0, 2 }, FacetRecount.restoredRows(chosen, List.of(value(3), value(8), value(5))));
        // equal chosen values take one slot
        assertArrayEquals(new int[] { 1 },
                FacetRecount.restoredRows(List.of(value(2), value(2)), List.of(value(1), value(2))));
    }

    @Test
    void rangesCompareByTheirBounds() {
        List<ValueCount> chosen = List.of(range(0, 10, 0), range(10, 20, 1));
        assertArrayEquals(new int[] { 0, 2 },
                FacetRecount.restoredRows(chosen, List.of(range(10, 20, 7), range(30, 40, 0), range(0, 10, 3))));
        // the same ord, other bounds: not equal, and the zeros of the partial match choose the first row
        assertArrayEquals(new int[] { 0, 1 },
                FacetRecount.restoredRows(chosen, List.of(range(0, 5, 0), range(10, 20, 1))));
    }

    /**
     * Values of different kinds compare as in the legacy {@code HashSet}: the
     * value listed is the receiver of {@code equals}, after the hashes match.
     * A distinct number (hash and ord: its index) equals a range starting at
     * zero (hash 0) with the same ord; a range never equals another kind.
     */
    @Test
    void valuesOfAnotherKindCompareAsTheLegacySet() {
        ValueCount zeroRange = range(0, 100, 0);
        assertArrayEquals(new int[] { 1 },
                FacetRecount.restoredRows(List.of(zeroRange), List.of(number(5, 1), number(0, 0))));
        assertArrayEquals(new int[0], FacetRecount.restoredRows(List.of(range(1, 100, 1)), List.of(number(1, 1))));
        assertArrayEquals(new int[0], FacetRecount.restoredRows(List.of(value(0)), List.of(range(0, 1, 0))));
        assertArrayEquals(new int[] { 0 }, FacetRecount.restoredRows(List.of(range(0, 1, 0)), List.of(value(0))));
    }

    /**
     * The legacy flag {@code updateAction}: "Update" sets it, another property
     * and the other actions of the panel clear it, another scale leaves it.
     */
    @Test
    void theValuesAreChosenAgainUnlessTheLastActionWasUpdate() {
        FacetRecount recount = new FacetRecount();
        assertTrue(recount.keepsSelection(), "before any action");
        recount.start(Trigger.UPDATE, null);
        assertFalse(recount.keepsSelection(), "after Update");
        recount.start(Trigger.SCALE, null);
        assertFalse(recount.keepsSelection(), "another scale after Update");
        recount.start(Trigger.PROPERTY, null);
        assertTrue(recount.keepsSelection(), "after another property");
        recount.start(Trigger.SCALE, null);
        assertTrue(recount.keepsSelection(), "another scale after another property");
        recount.start(Trigger.UPDATE, null);
        recount.otherAction();
        assertTrue(recount.keepsSelection(), "another group after Update");
        recount.start(Trigger.UPDATE, null);
        recount.reset();
        assertTrue(recount.keepsSelection(), "Clear after Update");
    }

    /**
     * A recount started with the facet filter applied clears its slot and
     * lists the case again; so does a recount started before that listing was
     * installed. Without the filter, and with nothing pending, the count reads
     * the active result set.
     */
    @Test
    void aRecountSuspendsTheFacetFilter() {
        FilterStateService filters = new FilterStateService();
        AtomicInteger changes = new AtomicInteger();
        filters.addChangeListener(changes::incrementAndGet);
        FacetRecount recount = new FacetRecount();

        Request plain = recount.start(Trigger.PROPERTY, filters);
        assertFalse(plain.relist(), "no facet filter: the active result set is counted");
        assertEquals(0, changes.get(), "no facet filter to clear");

        filters.setResultSetFilter(FilterStateService.DUPLICATES, DUPLICATES_FILTER, "duplicates");
        filters.setResultSetFilter(FilterStateService.METADATA, FACET_FILTER, "facet");
        changes.set(0);
        Request suspended = recount.start(Trigger.UPDATE, filters);
        assertTrue(suspended.relist(), "the facet filter applied: the case is listed again");
        assertNull(filters.getResultSetFilter(FilterStateService.METADATA), "the facet filter stays applied");
        assertNotNull(filters.getResultSetFilter(FilterStateService.DUPLICATES), "another filter was cleared");
        assertEquals(1, changes.get(), "changes of the filters");

        Request pending = recount.start(Trigger.SCALE, filters);
        assertTrue(pending.relist(), "the listing without the facet filter is not installed yet");
        assertEquals(suspended.suspension(), pending.suspension(), "no other suspension");
        assertEquals(1, changes.get(), "nothing else to clear");

        // "Clear" lists the case without the facet filter
        recount.reset();
        assertFalse(recount.start(Trigger.SCALE, filters).relist(), "nothing pending after Clear");
    }

    private static ValueCount value(int ord) {
        return new ValueCount(null, ord, 1);
    }

    private static ValueCount range(double start, double end, int ord) {
        return new RangeCount(start, end, ord, 1);
    }

    /** A distinct number of the "no ranges" scale, with its index as the ord. */
    private static ValueCount number(double value, int index) {
        SingleValueCount count = new SingleValueCount(value);
        count.setOrd(index);
        return count;
    }
}
