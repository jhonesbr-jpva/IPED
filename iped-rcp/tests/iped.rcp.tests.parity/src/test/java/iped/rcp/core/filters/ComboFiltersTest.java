package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.i18n.Messages;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T112 (inventory FI-08 and FI-05): the special entries of the legacy
 * filter combo have the legacy labels, share one slot of the filter
 * composition, and an entry and a saved filter replace each other, as the one
 * selection of the combo. No case: the filters themselves are compared with
 * the engine filters by {@code FilterParityTest} and
 * {@code BookmarkRoundTripTest}.
 */
class ComboFiltersTest {

    @Test
    void theEntriesHaveTheLabelsOfTheLegacyCombo() {
        assertEquals("[" + Messages.getString("App.Checked") + "]", ComboFilters.Entry.CHECKED.label());
        assertEquals("[" + Messages.getString("App.ChatsWithSelectedMessages") + "]",
                ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES.label());
        for (ComboFilters.Entry entry : ComboFilters.Entry.values()) {
            assertFalse(entry.label().contains("!"), "the catalog must have the key of " + entry);
            assertEquals(entry.label(), entry.filter().toString(), "the filter shows the label of its entry");
        }
    }

    @Test
    void anEntryAndASavedFilterReplaceEachOther() {
        FilterStateService filters = new FilterStateService(null);
        AtomicInteger changes = new AtomicInteger();
        filters.addChangeListener(changes::incrementAndGet);

        filters.setQueryFilter(FilterStateService.SAVED_FILTER, new MatchAllDocsQuery(), "saved");
        ComboFilters.apply(filters, ComboFilters.Entry.CHECKED);
        assertEquals(ComboFilters.Entry.CHECKED, ComboFilters.active(filters));
        assertFalse(filters.getActiveFilters().containsKey(FilterStateService.SAVED_FILTER),
                "an entry replaces the saved filter");
        assertEquals(ComboFilters.Entry.CHECKED.label(), filters.getActiveFilters().get(FilterStateService.COMBO));
        assertFalse(filters.hasQueryFilters(), "an entry is a result-set filter");
        assertTrue(filters.hasResultSetFilters());

        ComboFilters.apply(filters, ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES);
        assertEquals(ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES, ComboFilters.active(filters),
                "one entry at a time");
        assertEquals(1, filters.getActiveFilters().size());

        ComboFilters.apply(filters, null);
        assertNull(ComboFilters.active(filters));
        assertFalse(filters.hasFilters(), "no entry, no filter");
        assertTrue(changes.get() >= 4, "every change is notified");

        // a filter of another slot is not an entry of the combo
        filters.setResultSetFilter(FilterStateService.COMBO, src -> src, "other");
        assertNull(ComboFilters.active(filters));
    }

    @Test
    void theFilterReadsTheBookmarksOfTheSourceOfTheResult() {
        IResultSetFilter filter = ComboFilters.Entry.CHECKED.filter();
        MultiSearchResult withoutSource = new MultiSearchResult(new IItemId[0], new float[0]);
        assertThrows(IllegalStateException.class, () -> filter.filterResult(withoutSource));
    }
}
