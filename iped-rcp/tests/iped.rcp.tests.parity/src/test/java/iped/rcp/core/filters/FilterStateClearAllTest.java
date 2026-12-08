package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.junit.jupiter.api.Test;

import iped.rcp.core.filters.FilterStateService.SlotFilters;
import iped.rcp.core.session.FakeSessionManager;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T193 (inventory MD-11): the notice of the clear of all the filters.
 * The legacy "clear all filters" button calls the {@code clearFilter} of
 * every filterer, whether it filters or not ({@code ClearFilterButton}), and
 * the metadata facet panel empties its list of values then; the slot-cleared
 * notice of task T173 reaches only the slots that held a filter. Every
 * {@link FilterStateService#clearAll} is announced once to the clear-all
 * listeners, with or without filters and when the case session closes, after
 * the slots it cleared and before the change; clearing one slot is not a
 * clear of all the filters. The facet panel itself is {@code FacetPanelTest}
 * (SWTBot) and {@code FacetPanelParityTest} (against the legacy panel).
 */
class FilterStateClearAllTest {

    private static final IResultSetFilter KEEP_ALL = result -> result;

    @Test
    void everyClearOfAllTheFiltersIsAnnouncedWithOrWithoutFilters() {
        FilterStateService filters = new FilterStateService();
        List<String> heard = new CopyOnWriteArrayList<>();
        filters.addSlotClearedListener(slot -> heard.add("cleared " + slot));
        Runnable stop = filters.addClearAllListener(() -> heard.add("cleared all"));
        filters.addChangeListener(() -> heard.add("changed"));

        // no filter at all, as the legacy button reaches the facet panel without one
        filters.clearAll();
        assertEquals(List.of("cleared all", "changed"), heard, "a clear of all the filters without filters");

        // a facet filter and the duplicates: the slots first, then the clear of all, then the change
        filters.setResultSetFilter(FilterStateService.METADATA, KEEP_ALL, "facet");
        filters.setResultSetFilter(FilterStateService.DUPLICATES, KEEP_ALL, "duplicates");
        filters.setQueryFilter(FilterStateService.CATEGORIES, new MatchAllDocsQuery(), "categories");
        heard.clear();
        filters.clearAll();
        assertEquals(List.of("cleared " + FilterStateService.CATEGORIES, "cleared " + FilterStateService.METADATA,
                "cleared " + FilterStateService.DUPLICATES, "cleared all", "changed"), heard,
                "the slots with a filter, then the clear of all the filters, once");
        assertFalse(filters.hasFilters());

        // another listener: each one hears each clear once
        List<String> other = new CopyOnWriteArrayList<>();
        filters.addClearAllListener(() -> other.add("cleared all"));
        heard.clear();
        filters.clearAll();
        assertEquals(List.of("cleared all", "changed"), heard);
        assertEquals(List.of("cleared all"), other);

        // unsubscribed: no longer heard
        stop.run();
        heard.clear();
        filters.clearAll();
        assertEquals(List.of("changed"), heard, "an unsubscribed listener hears nothing");
        assertEquals(List.of("cleared all", "cleared all"), other);
    }

    /**
     * Taking the filter out of one slot — {@code clear}, a {@code null}
     * filter, an update that empties the slot — clears that slot only: it is
     * not a clear of all the filters, and a detached copy of the composition
     * ({@code without}, task T175) tells nobody.
     */
    @Test
    void clearingOneSlotIsNotAClearOfAllTheFilters() {
        FilterStateService filters = new FilterStateService();
        List<String> heard = new CopyOnWriteArrayList<>();
        filters.addClearAllListener(() -> heard.add("cleared all"));

        filters.setResultSetFilter(FilterStateService.METADATA, KEEP_ALL, "facet");
        filters.clear(FilterStateService.METADATA);
        filters.setResultSetFilter(FilterStateService.METADATA, KEEP_ALL, "facet");
        filters.setResultSetFilter(FilterStateService.METADATA, null, null);
        filters.setQueryFilter(FilterStateService.SAVED_FILTER, new MatchAllDocsQuery(), "saved");
        filters.setQueryFilter(FilterStateService.SAVED_FILTER, null, null);
        filters.updateSlot(FilterStateService.COLUMNS, slot -> new SlotFilters(null, KEEP_ALL, "columns"));
        filters.updateSlot(FilterStateService.COLUMNS, slot -> SlotFilters.EMPTY);
        filters.setResultSetFilter(FilterStateService.DUPLICATES, KEEP_ALL, "duplicates");
        filters.without(FilterStateService.METADATA).clearAll();
        assertEquals(List.of(), heard, "no clear of all the filters");

        filters.clearAll();
        assertEquals(List.of("cleared all"), heard);
    }

    /**
     * A listener that fails is logged, and the other listeners and the
     * change listeners still hear the clear.
     */
    @Test
    void aFailingListenerStopsNoOther() {
        FilterStateService filters = new FilterStateService();
        List<String> heard = new CopyOnWriteArrayList<>();
        filters.addClearAllListener(() -> {
            throw new IllegalStateException("T193 listener that fails");
        });
        filters.addClearAllListener(() -> heard.add("cleared all"));
        filters.addChangeListener(() -> heard.add("changed"));
        filters.clearAll();
        assertEquals(List.of("cleared all", "changed"), heard);
    }

    /**
     * The close of the case session clears every filter (legacy behavior),
     * which is announced as a clear of all the filters too.
     */
    @Test
    void theCloseOfTheSessionIsAClearOfAllTheFilters() {
        FakeSessionManager sessions = new FakeSessionManager();
        FilterStateService filters = new FilterStateService(sessions);
        List<String> heard = new CopyOnWriteArrayList<>();
        filters.addClearAllListener(() -> heard.add("cleared all"));
        sessions.openSession(Path.of("t193-case"), FakeSessionManager.emptySource());
        assertEquals(List.of(), heard, "opening the session clears nothing");
        filters.setResultSetFilter(FilterStateService.METADATA, KEEP_ALL, "facet");
        sessions.close();
        assertEquals(List.of("cleared all"), heard);
        assertFalse(filters.hasFilters());
    }
}
