package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.ColumnFilters;
import iped.rcp.core.filters.ColumnValueList;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.RangeCount;
import iped.rcp.core.metadata.SingleValueCount;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.SessionReloadListener;
import iped.search.IMultiSearchResult;

/**
 * T063 (US4) — near-live reload machinery, headless
 * (FR-029/FR-030, research R14, data-model {@code CaseSession.commitMonitor}).
 *
 * <p>
 * The commit-generation DETECTION leg was validated live against a real
 * concurrent processing by the T062 spike; here the harness exercises the
 * RELOAD cycle the {@code CommitMonitor} triggers, against the static
 * reference case: atomic source swap inside the open session, reload
 * listeners (bookmark flush before, result refresh after), result-set
 * equality across the swap, grace-period retirement of the old source and a
 * clean close. Requires {@code -Dcase.dir}.
 *
 * <p>
 * T156 (inventory FI-09): the active UI filters follow two reloads — the
 * second closes the source the filters were set on. The bookmark filter (with
 * "[No Bookmarks]", the union of task T151), the facet filters of the
 * metadata panel (a facet of terms, one of ranges and one of values without
 * ranges), the {@code [Checked]} entry of the filter combo (task T112) and the
 * recount of the panel without its own filter (task T175) list, after each
 * reload, what the same filters built afresh over the new source list, and
 * nothing is logged at ERROR. So do the column filters of the results table
 * with values chosen in the lists of the headers (task T187), also when lists
 * counted on two sources sit side by side in their slot. A bookmark or checked change made on the new
 * source shows in the listing. The static index keeps the doc-values ords of
 * the old source valid on the new one; that the terms of a facet are looked up
 * again on an index whose ords moved is {@code FacetSelectionTest}.
 *
 * <p>
 * Each reload saves the bookmarks first (the bookmark service flushes them
 * before the new source loads them), which rewrites the case's
 * {@code iped/bookmarks.iped}: the bookmark files are put back byte for byte
 * once the session is closed ({@link CaseBookmarkFiles}).
 */
class NearLiveReloadTest {

    private static final String BOOKMARK = "T156 near-live";
    private static final String OTHER_BOOKMARK = "T156 near-live other";

    private static CaseSessionService sessions;
    private static FilterStateService filters;
    private static SearchService search;
    private static CaseBookmarkFiles caseBookmarks;

    @BeforeAll
    static void openCase() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, near-live reload leg skipped");
        sessions = new CaseSessionService();
        // registered in the order of the DS runtime: the filters rebuild over the
        // new source before the search service refreshes the active result set
        filters = new FilterStateService(sessions);
        search = new SearchService(sessions, filters);
        new BookmarkService(sessions);
        sessions.open(List.of(Path.of(caseDir)));
        caseBookmarks = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
    }

    @AfterEach
    void clearFilters() {
        if (filters != null) {
            filters.clearAll();
        }
    }

    @AfterAll
    static void closeCase() throws Exception {
        try {
            if (sessions != null) {
                sessions.close();
            }
        } finally {
            if (caseBookmarks != null) {
                caseBookmarks.restore();
            }
        }
    }

    @Test
    void reloadSwapsSourceKeepsResultsAndNotifiesListeners() {
        CaseSession session = sessions.getSession();
        IPEDMultiSource before = session.getSource();

        ResultSet initial = search.runSearch("");
        long countBefore = initial.result().getLength();
        long generationBefore = initial.generation();
        assertTrue(countBefore > 0, "reference case must have items");

        AtomicInteger beforeCalls = new AtomicInteger();
        AtomicInteger afterCalls = new AtomicInteger();
        Runnable unsubscribe = sessions.addReloadListener(new SessionReloadListener() {
            @Override
            public void beforeReload() {
                beforeCalls.incrementAndGet();
            }

            @Override
            public void afterReload() {
                afterCalls.incrementAndGet();
            }
        });
        try {
            assertTrue(sessions.reloadSources(), "reload must succeed on a readable case");
        } finally {
            unsubscribe.run();
        }

        assertEquals(1, beforeCalls.get());
        assertEquals(1, afterCalls.get());

        IPEDMultiSource after = sessions.getSession().getSource();
        assertNotSame(before, after, "the engine source must be swapped");

        // SearchService.afterReload re-ran the last query on the new source
        ResultSet refreshed = search.getCurrent();
        assertTrue(refreshed.generation() > generationBefore, "results/CHANGED generation must advance");
        assertEquals(countBefore, refreshed.result().getLength(),
                "same on-disk index must yield the same counts after the swap");

        // grace period: the old source is retired, not closed — reads against
        // the PREVIOUS result set still work until the next cycle
        assertEquals(countBefore, initial.result().getLength());

        // a second cycle closes the previously retired source without error
        assertTrue(sessions.reloadSources());
        assertEquals(countBefore, search.getCurrent().result().getLength());
    }

    /**
     * T156: a bookmark with "[No Bookmarks]" (the union of T151) and a facet
     * of terms ({@code contentType}) follow two reloads, a bookmark change on
     * the new source shows in the listing, and the recount without the facet
     * filter (T175, {@code SearchService.refreshWithout}) reads the new
     * source. An item without a bookmark of one of the chosen types gets
     * another bookmark on the new source: it leaves the union.
     */
    @Test
    void bookmarkAndValueFiltersFollowTwoReloads() throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        MultiSearchResult all = allRows(first);
        IMultiBookmarks marks = first.getMultiBookmarks();
        IMultiSearchResult unmarked = marks.filterNoBookmarks(all);
        assumeTrue(unmarked.getLength() >= 6, "case too small for the near-live bookmark leg");
        Set<IItemId> members = new LinkedHashSet<>();
        for (int i = 0; i < 4; i++) {
            members.add(unmarked.getItem(i));
        }
        IItemId leaving = unmarked.getItem(4);

        // the facet: the type of the item that will get a bookmark, and another type
        MetadataAggregator aggregator = new MetadataAggregator(first);
        String leavingType = aggregator
                .countValues(BasicProps.CONTENTTYPE, new MultiSearchResult(new IItemId[] { leaving }, new float[] { 1 }))
                .get(0).getVal();
        List<ValueCount> types = aggregator.countValues(BasicProps.CONTENTTYPE, all);
        List<ValueCount> chosen = new ArrayList<>();
        for (ValueCount type : types) {
            if (type.getVal().equals(leavingType)) {
                chosen.add(0, type);
            } else if (chosen.size() < 2) {
                chosen.add(type);
            }
        }
        chosen = chosen.subList(0, Math.min(2, chosen.size()));
        List<Object> chosenKeys = keys(chosen);
        assertEquals(leavingType, chosenKeys.get(0));

        marks.newBookmark(BOOKMARK);
        try {
            marks.addBookmark(members, BOOKMARK);
            BiConsumer<FilterStateService, IPEDMultiSource> bookmarkFilter = (state, source) -> state
                    .setResultSetFilter(FilterStateService.BOOKMARKS, BookmarkFilters.selection(Set.of(BOOKMARK), true),
                            BOOKMARK);
            BiConsumer<FilterStateService, IPEDMultiSource> both = bookmarkFilter
                    .andThen(valueFilter(BasicProps.CONTENTTYPE, aggregatorScale -> {
                    }, chosenKeys));
            filters.setResultSetFilter(FilterStateService.BOOKMARKS, BookmarkFilters.selection(Set.of(BOOKMARK), true),
                    BOOKMARK);
            filters.setResultSetFilter(FilterStateService.METADATA,
                    ValueCountFilter.of(aggregator, BasicProps.CONTENTTYPE, chosen, null), BasicProps.CONTENTTYPE);
            int initial = search.runSearch("").size();
            assertEquals(fromScratch(first, both), initial, "both filters on the source they were set on");
            assertTrue(initial > 0, "the leg needs listed items");

            try (ErrorLogCapture errors = new ErrorLogCapture()) {
                // first reload: the filters read the new source
                assertTrue(sessions.reloadSources(), "reload must succeed on a readable case");
                IPEDMultiSource second = sessions.getSession().getSource();
                assertEquals(fromScratch(second, both), search.getCurrent().size(),
                        "the near-live refresh lists what the filters built afresh list");

                // a bookmark change made on the new source
                IMultiBookmarks secondMarks = second.getMultiBookmarks();
                secondMarks.newBookmark(OTHER_BOOKMARK);
                secondMarks.addBookmark(Set.of(leaving), OTHER_BOOKMARK);
                int changed = search.runSearch("").size();
                assertEquals(fromScratch(second, both), changed, "the bookmarks of the new source");
                assertEquals(initial - 1, changed, "the item with another bookmark left the union");
                assertEquals(fromScratch(second, bookmarkFilter), search.refreshWithout(FilterStateService.METADATA)
                        .size(), "the recount without the facet filter reads the new source");

                // second reload: the source the filters were set on is closed
                assertTrue(sessions.reloadSources(), "second reload must succeed");
                IPEDMultiSource third = sessions.getSession().getSource();
                assertEquals(fromScratch(third, both), search.getCurrent().size(),
                        "the near-live refresh after the source of the filters was closed");
                assertEquals(fromScratch(third, both), search.runSearch("").size());
                assertEquals(changed, search.getCurrent().size(), "same on-disk index, same listing");
                assertEquals(fromScratch(third, bookmarkFilter), search.refreshWithout(FilterStateService.METADATA)
                        .size(), "the recount without the facet filter after the second reload");
                assertEquals(List.of(), errors.errors(), "nothing logged at ERROR across the reloads");
            }
        } finally {
            IMultiBookmarks current = sessions.getSession().getSource().getMultiBookmarks();
            current.delBookmark(OTHER_BOOKMARK);
            current.delBookmark(BOOKMARK);
        }
    }

    /** T156: the first range of the linear scale of {@code length} follows two reloads. */
    @Test
    void rangeFilterFollowsTwoReloads() throws Exception {
        valueFilterFollowsTwoReloads(BasicProps.LENGTH, aggregator -> {
        }, counted -> {
            assertTrue(counted.get(0) instanceof RangeCount, "a numeric facet with ranges");
            return counted.subList(0, 1);
        });
    }

    /**
     * T156: values of a facet without ranges ({@code length}, whose ords are
     * positions among the values of the filtered result) follow two reloads.
     */
    @Test
    void valuesWithoutRangesFollowTwoReloads() throws Exception {
        valueFilterFollowsTwoReloads(BasicProps.LENGTH, aggregator -> aggregator.setNoRanges(true), counted -> {
            assertTrue(counted.get(0) instanceof SingleValueCount, "a numeric facet without ranges");
            return counted.subList(0, Math.min(3, counted.size()));
        });
    }

    /**
     * T156 with T112: the {@code [Checked]} entry of the combo reads the
     * checked items of the new source after each reload, also one checked
     * there.
     */
    @Test
    void checkedEntryFollowsTwoReloads() throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        MultiSearchResult all = allRows(first);
        assumeTrue(all.getLength() >= 4, "case too small for the [Checked] leg");
        List<IItemId> items = List.of(all.getItem(0), all.getItem(1), all.getItem(all.getLength() - 1));
        IItemId later = all.getItem(2);
        Map<IItemId, Boolean> before = new LinkedHashMap<>();
        IMultiBookmarks marks = first.getMultiBookmarks();
        for (IItemId item : items) {
            before.put(item, marks.isChecked(item));
            marks.setChecked(true, item);
        }
        before.put(later, marks.isChecked(later));
        marks.setChecked(false, later);
        BiConsumer<FilterStateService, IPEDMultiSource> checked = (state, source) -> ComboFilters.apply(state,
                ComboFilters.Entry.CHECKED);
        try {
            checked.accept(filters, first);
            int initial = search.runSearch("").size();
            assertEquals(fromScratch(first, checked), initial);

            try (ErrorLogCapture errors = new ErrorLogCapture()) {
                assertTrue(sessions.reloadSources(), "reload must succeed on a readable case");
                IPEDMultiSource second = sessions.getSession().getSource();
                assertEquals(fromScratch(second, checked), search.getCurrent().size(),
                        "the near-live refresh lists the checked items of the new source");
                second.getMultiBookmarks().setChecked(true, later);
                assertEquals(initial + 1, search.runSearch("").size(), "an item checked on the new source");

                assertTrue(sessions.reloadSources(), "second reload must succeed");
                IPEDMultiSource third = sessions.getSession().getSource();
                assertEquals(fromScratch(third, checked), search.getCurrent().size());
                assertEquals(initial + 1, search.getCurrent().size());
                assertEquals(List.of(), errors.errors(), "nothing logged at ERROR across the reloads");
            }
        } finally {
            IMultiBookmarks current = sessions.getSession().getSource().getMultiBookmarks();
            before.forEach((item, state) -> current.setChecked(state, item));
        }
    }

    /**
     * T187 (inventory TB-18): the column filters with values chosen in the
     * lists of the headers — two values of a text ({@code contentType}) and
     * the first range of a number ({@code length}), counted on the first
     * source — follow two reloads: after each one the listing is what the same
     * values chosen afresh in lists of the new source list. After the first
     * reload a list of the categories counted on the source that reload
     * retired joins them: lists of two sources side by side, which a search on
     * the new source rebuilds over it ({@code ColumnFilters.readsOnly}).
     */
    @Test
    void columnValueListsFollowTwoReloads() throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        ColumnValueList types = ColumnValueList.count(first, allRows(first), BasicProps.CONTENTTYPE);
        ColumnValueList sizes = ColumnValueList.count(first, allRows(first), BasicProps.LENGTH);
        assumeTrue(types.size() >= 2 && sizes.size() >= 1, "the case needs two content types and a size");
        List<ValueCount> chosenTypes = types.values().subList(0, 2);
        List<ValueCount> chosenSizes = sizes.values().subList(0, 1);
        assertTrue(chosenSizes.get(0) instanceof RangeCount, "a number in ranges");
        List<String> fields = new ArrayList<>(List.of(BasicProps.CONTENTTYPE, BasicProps.LENGTH));
        List<List<Object>> keys = new ArrayList<>(List.of(keys(chosenTypes), keys(chosenSizes)));

        ColumnFilters.set(filters, types.filterOf(chosenTypes));
        ColumnFilters.set(filters, sizes.filterOf(chosenSizes));
        int initial = search.runSearch("").size();
        assertEquals(fromScratch(first, columnLists(fields, keys)), initial, "the lists on the source they were counted on");
        assertTrue(initial > 0, "the chosen values must list items");
        try (ErrorLogCapture errors = new ErrorLogCapture()) {
            assertTrue(sessions.reloadSources(), "reload 1 must succeed");
            IPEDMultiSource second = sessions.getSession().getSource();
            assertTrue(ColumnFilters.of(filters).readsOnly(second), "the reload rebuilt the lists over the new source");
            assertEquals(fromScratch(second, columnLists(fields, keys)), search.getCurrent().size(),
                    "near-live refresh after reload 1");

            // a list of the categories of the listed items, counted on the retired
            // source, beside the rebuilt lists (the same index: the same items)
            ColumnValueList categories = ColumnValueList.count(first, search.getCurrent().result(),
                    BasicProps.CATEGORY);
            assumeTrue(categories.size() >= 1, "the case needs a category");
            int most = 0;
            for (int i = 1; i < categories.size(); i++) {
                if (categories.values().get(i).getCount() > categories.values().get(most).getCount()) {
                    most = i;
                }
            }
            List<ValueCount> chosenCategory = List.of(categories.values().get(most));
            fields.add(BasicProps.CATEGORY);
            keys.add(keys(chosenCategory));
            ColumnFilters.set(filters, categories.filterOf(chosenCategory));
            assertFalse(ColumnFilters.of(filters).readsOnly(second), "lists of two sources side by side");
            int mixed = search.runSearch("").size();
            assertTrue(mixed > 0, "the most frequent category of the listed items lists some of them");
            assertEquals(fromScratch(second, columnLists(fields, keys)), mixed, "a search rebuilds the older list");
            assertTrue(ColumnFilters.of(filters).readsOnly(second), "the search rebuilt the older list in the slot");

            assertTrue(sessions.reloadSources(), "reload 2 must succeed");
            IPEDMultiSource third = sessions.getSession().getSource();
            assertEquals(fromScratch(third, columnLists(fields, keys)), search.getCurrent().size(),
                    "near-live refresh after reload 2, the source of the lists closed");
            assertEquals(mixed, search.runSearch("").size(), "same on-disk index, same listing");
            assertEquals(List.of(), errors.errors(), "nothing logged at ERROR across the reloads");
        }
    }

    /**
     * Sets on a state the column filters of the values whose keys are
     * {@code keys}, one list per field of {@code fields}, chosen afresh from
     * lists of the whole case counted on the given source.
     */
    private static BiConsumer<FilterStateService, IPEDMultiSource> columnLists(List<String> fields,
            List<List<Object>> keys) {
        List<String> fieldsNow = List.copyOf(fields);
        List<List<Object>> keysNow = List.copyOf(keys);
        return (state, source) -> {
            try {
                for (int i = 0; i < fieldsNow.size(); i++) {
                    ColumnValueList list = ColumnValueList.count(source, allRows(source), fieldsNow.get(i));
                    List<ValueCount> matching = new ArrayList<>();
                    for (ValueCount value : list.values()) {
                        if (keysNow.get(i).contains(key(value))) {
                            matching.add(value);
                        }
                    }
                    assertEquals(keysNow.get(i).size(), matching.size(), "the chosen values counted afresh");
                    ColumnFilters.set(state, list.filterOf(matching));
                }
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        };
    }

    /**
     * A facet filter of {@code field} (with the scale {@code scale}) over the
     * values {@code choose} picks from the count of the whole case follows two
     * reloads: after each one the search lists what the same values chosen
     * afresh on the new source list, and nothing is logged at ERROR.
     */
    private void valueFilterFollowsTwoReloads(String field, Consumer<MetadataAggregator> scale,
            Function<List<ValueCount>, List<ValueCount>> choose) throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        MetadataAggregator aggregator = new MetadataAggregator(first);
        scale.accept(aggregator);
        List<ValueCount> counted = aggregator.countValues(field, allRows(first));
        assumeTrue(!counted.isEmpty(), "the case has no value of " + field);
        List<ValueCount> chosen = choose.apply(counted);
        List<Object> chosenKeys = keys(chosen);
        BiConsumer<FilterStateService, IPEDMultiSource> valueFilter = valueFilter(field, scale, chosenKeys);

        filters.setResultSetFilter(FilterStateService.METADATA, ValueCountFilter.of(aggregator, field, chosen, null),
                field);
        int initial = search.runSearch("").size();
        assertEquals(fromScratch(first, valueFilter), initial, "the filter on the source it was set on");
        assertTrue(initial > 0, "the chosen values must list items");
        try (ErrorLogCapture errors = new ErrorLogCapture()) {
            for (int reload = 1; reload <= 2; reload++) {
                assertTrue(sessions.reloadSources(), "reload " + reload + " must succeed");
                IPEDMultiSource source = sessions.getSession().getSource();
                int expected = fromScratch(source, valueFilter);
                assertEquals(expected, search.getCurrent().size(), "near-live refresh after reload " + reload);
                assertEquals(expected, search.runSearch("").size(), "search after reload " + reload);
                assertEquals(initial, expected, "same on-disk index, same listing");
            }
            assertEquals(List.of(), errors.errors(), "nothing logged at ERROR across the reloads");
        }
    }

    /**
     * Sets on a state the facet filter of {@code field} over the values whose
     * keys are {@code chosenKeys}, chosen afresh from a count of the whole
     * case on the given source: the filter the panel builds from a count on
     * that source.
     */
    private static BiConsumer<FilterStateService, IPEDMultiSource> valueFilter(String field,
            Consumer<MetadataAggregator> scale, List<Object> chosenKeys) {
        return (state, source) -> {
            try {
                MetadataAggregator aggregator = new MetadataAggregator(source);
                scale.accept(aggregator);
                List<ValueCount> matching = new ArrayList<>();
                for (ValueCount value : aggregator.countValues(field, allRows(source))) {
                    if (chosenKeys.contains(key(value))) {
                        matching.add(value);
                    }
                }
                assertEquals(chosenKeys.size(), matching.size(), "the chosen values counted afresh");
                state.setResultSetFilter(FilterStateService.METADATA,
                        ValueCountFilter.of(aggregator, field, matching, null), field);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        };
    }

    /**
     * The count the search of everything lists on {@code source} through the
     * filters {@code setUp} sets over that source on a new filter state: the
     * same filters built afresh.
     */
    private static int fromScratch(IPEDMultiSource source, BiConsumer<FilterStateService, IPEDMultiSource> setUp) {
        FilterStateService fresh = new FilterStateService();
        setUp.accept(fresh, source);
        return fresh.postProcess(source, allRows(source)).getLength();
    }

    private static MultiSearchResult allRows(IPEDMultiSource source) {
        try {
            MultiSearchResult rows = new IPEDSearcher(source, "").multiSearch();
            rows.setIPEDSource(source);
            return rows;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** What identifies a counted value across counts: its bounds, its number or its text. */
    private static Object key(ValueCount value) {
        if (value instanceof RangeCount range) {
            return List.of(range.getStart(), range.getEnd());
        }
        if (value instanceof SingleValueCount single) {
            return single.getValue();
        }
        return value.getVal();
    }

    /** The keys of {@code values}, read while their source is open. */
    private static List<Object> keys(List<ValueCount> values) {
        List<Object> keys = new ArrayList<>(values.size());
        for (ValueCount value : values) {
            keys.add(key(value));
        }
        return keys;
    }
}
