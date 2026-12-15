package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.Bits;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.data.IItem;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.engine.task.index.IndexItem;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.export.ExportItemSets;
import iped.rcp.core.export.ExportProgress;
import iped.rcp.core.export.FileTreeExporter;
import iped.rcp.core.export.PropertiesCsvExporter;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.ColumnFilters;
import iped.rcp.core.filters.ColumnValueList;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.ExternalReferences;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.filters.SourceBoundFilter;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.RangeCount;
import iped.rcp.core.metadata.SingleValueCount;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.ResultSorter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.SessionReloadListener;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SourceLoan;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineAggregator.Counts;
import iped.rcp.core.timeline.TimelineAggregator.Request;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.IpedRootFileGuard;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.PycacheGuard;
import iped.rcp.views.SelectionCarry;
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
 *
 * <p>
 * T196 (inventories FI-11, EX-11 and TB-14): what else stays bound to the
 * source a reload replaces. (a) The duplicates filter and the similar images
 * filter (of an item of the case, found again by its id in each new source,
 * and of an image outside the case, kept as it is) follow two reloads as the
 * filters of T156 do, with the label of their slot and the sort keys a
 * similarity search replaced by the score; the copy of the reference case has
 * no image similarity features, so the similar images leg runs on a case
 * processed with them ({@code -Diped.install.dir}, in a child JVM), and the
 * similar faces leg is guarded by the capability of the case (no case at hand
 * has face encodings). (b) A file tree export and a properties export held
 * across two reloads end with the output of the same exports without reloads,
 * on the source they borrowed, which closes when its last loan is returned (a
 * child JVM: the tree export reads item content). (c) A "Filter" of the values
 * of a count made before two reloads (terms, ranges and numbers) builds its
 * filter from what the count kept and lists what the same values chosen afresh
 * list. (d) The rows of the timeline view highlighted before a reload stay
 * highlighted in its refresh, matched by item, time stamp and event through the
 * readers of both listings.
 *
 * <p>
 * T140 (inventory TL-13): the counts of the time chart follow a reload and a
 * switch of case. The values the counts read from a source are dropped when a
 * reload replaces it and when the session closes; the counts over the listing
 * the search service refreshed on the new source, and over the listing of the
 * case opened again, equal those of before (the same index), and a count over
 * the listing of the closed session ends as a cancellation.
 */
class NearLiveReloadTest {

    private static final String BOOKMARK = "T156 near-live";
    private static final String OTHER_BOOKMARK = "T156 near-live other";

    /** Lines of the child JVMs of the T196 legs. */
    static final String RESULT_LINE = "T196-RESULT ";
    static final String SKIP_LINE = "T196-SKIP ";
    static final String FAILED_LINE = "T196-FAILED ";

    /** Bound of a child JVM of the T196 legs. */
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(15);

    /** Bound of the wait for a held export or for its end. */
    private static final long HOLD_TIMEOUT_MINUTES = 5;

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

    // ------------------------------------------------------------------
    // T196 (a): the duplicates, similar images and similar faces filters

    /**
     * T196 (a): the duplicates filter, bound to the hashes of the source it
     * was set on, follows two reloads: after each one it is rebuilt over the
     * new source, and the refresh and a new search list what the filter built
     * afresh over the new source lists; nothing is logged at ERROR.
     */
    @Test
    void duplicatesFilterFollowsTwoReloads() throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        BiConsumer<FilterStateService, IPEDMultiSource> duplicates = (state, source) -> state
                .setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(source), "duplicates");
        duplicates.accept(filters, first);
        int initial = search.runSearch("").size();
        assertEquals(fromScratch(first, duplicates), initial, "the filter on the source it was set on");
        assertTrue(initial > 0, "the case lists items");
        System.out.println("T196 duplicates: " + initial + " of " + allRows(first).getLength() + " items listed");
        try (ErrorLogCapture errors = new ErrorLogCapture()) {
            for (int reload = 1; reload <= 2; reload++) {
                assertTrue(sessions.reloadSources(), "reload " + reload + " must succeed");
                IPEDMultiSource source = sessions.getSession().getSource();
                assertTrue(boundTo(filters, FilterStateService.DUPLICATES, source),
                        "reload " + reload + " rebuilt the filter over the new source");
                int expected = fromScratch(source, duplicates);
                assertEquals(expected, search.getCurrent().size(), "near-live refresh after reload " + reload);
                assertEquals(expected, search.runSearch("").size(), "search after reload " + reload);
                assertEquals(initial, expected, "same on-disk index, same listing");
            }
            assertEquals(List.of(), errors.errors(), "nothing logged at ERROR across the reloads");
        }
    }

    /**
     * T196 (a) on the case, each leg guarded by the capability of the case:
     * the similar images filter of an item of the case
     * ({@link #similarImagesFollowTwoReloads}) and the similar faces filter of
     * an item of the case ({@link #similarFacesFollowTwoReloads}) follow two
     * reloads. Skipped when the case has neither image similarity features nor
     * face encodings, as the copy of the reference case: the leg on a
     * processed case ({@link #similarImagesFilterFollowsTwoReloadsInAProcessedCase})
     * covers the similar images filter, and no case at hand has face
     * encodings.
     */
    @Test
    void similarityFiltersOfTheCaseFollowTwoReloads() throws Exception {
        List<String> images = similarImagesFollowTwoReloads(sessions, filters, search, null);
        List<String> faces = similarFacesFollowTwoReloads(sessions, filters, search);
        if (images == null) {
            System.out.println("T196 similar images of the case: the case has no imageSimilarity features");
        } else {
            images.forEach(line -> System.out.println("T196 " + line));
        }
        if (faces == null) {
            System.out.println("T196 similar faces of the case: the case has no face encodings");
        } else {
            faces.forEach(line -> System.out.println("T196 " + line));
        }
        assumeTrue(images != null || faces != null,
                "case has neither imageSimilarity features nor face encodings (tasks disabled?)");
    }

    /**
     * T196 (a) on a case processed with the image similarity task from the
     * generated pictures of {@link SimilarityImages#writeEvidence} (the
     * {@value ExternalSimilarityParityTest#PROFILE} profile of
     * {@code -Diped.install.dir}, as the processed leg of
     * {@link ExternalSimilarityParityTest}): in a child JVM, whose first case it
     * is, the similar images filters of a picture of the case and of an image
     * outside it follow two reloads, and the similar faces leg reports its
     * capability. Cost: one processing of about a minute.
     */
    @Test
    void similarImagesFilterFollowsTwoReloadsInAProcessedCase() throws Exception {
        Path installRoot = ExternalSimilarityParityTest.installRootOrSkip();
        assertTrue(Files.isDirectory(installRoot.resolve("profiles").resolve(ExternalSimilarityParityTest.PROFILE)),
                "built-in profile '" + ExternalSimilarityParityTest.PROFILE + "' missing in " + installRoot);
        Path work = Files.createTempDirectory("iped-rcp-t196-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Path evidence = work.resolve("evidence");
            SimilarityImages.writeEvidence(evidence);
            Path caseDir = work.resolve("case");
            ProcessingRun run = ExternalSimilarityParityTest.process(installRoot, evidence, caseDir, work);
            if (!run.succeeded()) {
                fail(run.failureReport());
            }
            Path externals = work.resolve("externals");
            SimilarityImages.writeExternals(externals);
            List<String> lines = ChildJvm.run(SimilarChild.class, CHILD_TIMEOUT,
                    Map.of(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1"), caseDir.toString(),
                    externals.resolve("same11.jpg").toString());
            List<String> results = results(lines);
            assertTrue(results.stream().anyMatch(line -> line.startsWith("similar images of the case item")),
                    () -> "the case item leg did not run:\n" + String.join("\n", lines));
            assertTrue(results.stream().anyMatch(line -> line.startsWith("similar images of the external image")),
                    () -> "the external image leg did not run:\n" + String.join("\n", lines));
        } finally {
            ExternalSimilarityParityTest.cleanUp(work);
        }
    }

    /**
     * The similar images search of an item of the case (found again by its id
     * in each new source) and, with {@code externalImage}, of that image
     * outside the case (kept as it is) follow two reloads
     * ({@link #similarSearchFollowsTwoReloads}).
     *
     * @return the lines of the leg, or {@code null} when the case has no image
     *         similarity features
     */
    static List<String> similarImagesFollowTwoReloads(CaseSessionService sessions, FilterStateService filters,
            SearchService search, Path externalImage) throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        IItemId referenceId = firstItemWith(first, ImageSimilarityTask.IMAGE_FEATURES, "picture11.jpg");
        if (referenceId == null) {
            return null;
        }
        String referenceName = first.getItemByItemId(referenceId).getName();
        List<String> lines = new ArrayList<>();
        lines.add(similarSearchFollowsTwoReloads("similar images of the case item " + referenceName, sessions, filters,
                search, FilterStateService.SIMILAR_IMAGES, (state, source) -> assertTrue(SimilarityFilters
                        .setSimilarImages(state, source, source.getItemByItemId(referenceId), referenceId))));
        if (externalImage != null) {
            IItem external = ExternalReferences.similarImage(externalImage);
            assertNotNull(external, externalImage + " must be an image");
            lines.add(similarSearchFollowsTwoReloads("similar images of the external image " + external.getName(),
                    sessions, filters, search, FilterStateService.SIMILAR_IMAGES,
                    (state, source) -> assertTrue(SimilarityFilters.setSimilarImages(state, source, external))));
        }
        return lines;
    }

    /**
     * The similar faces search of an item of the case follows two reloads
     * ({@link #similarSearchFollowsTwoReloads}), and the filter rebuilt over
     * each new source gives the viewers the reference found again there.
     *
     * @return the lines of the leg, or {@code null} when the case has no face
     *         encodings
     */
    static List<String> similarFacesFollowTwoReloads(CaseSessionService sessions, FilterStateService filters,
            SearchService search) throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        IItemId referenceId = firstItemWith(first, SimilarFacesSearch.FACE_FEATURES, null);
        if (referenceId == null) {
            return null;
        }
        IItem reference = first.getItemByItemId(referenceId);
        String line = similarSearchFollowsTwoReloads("similar faces of the case item " + reference.getName(),
                sessions, filters, search, FilterStateService.SIMILAR_FACES, (state, source) -> SimilarityFilters
                        .setSimilarFaces(state, source, source.getItemByItemId(referenceId), referenceId));
        return List.of(line);
    }

    /**
     * A similarity search set by {@code setUp} in {@code slot} and listed by
     * score ({@link SearchService#refreshByScore}, task T173) after a sort by
     * name follows two reloads: after each one the slot holds the filter
     * rebuilt over the new source, with its label (a similar faces filter
     * with its reference of the case found again); the refresh, still by
     * score, and a new search list what the same search built afresh over the
     * new source lists; nothing is logged at ERROR. Clearing the slot then
     * gives back the sort by name the score replaced.
     */
    private static String similarSearchFollowsTwoReloads(String name, CaseSessionService sessions,
            FilterStateService filters, SearchService search, String slot,
            BiConsumer<FilterStateService, IPEDMultiSource> setUp) throws Exception {
        filters.clearAll();
        CaseSession session = sessions.getSession();
        IPEDMultiSource first = session.getSource();
        search.runSearch("");
        search.sortBy(BasicProps.NAME, true);
        setUp.accept(filters, first);
        String label = filters.getActiveFilters().get(slot);
        IItem facesReference = SimilarityFilters.similarFacesReference(filters);
        ResultSet byScore = search.refreshByScore(session, slot);
        int initial = byScore.size();
        assertEquals(ResultSorter.FIELD_SCORE, byScore.sortField(), name + ": listed by score");
        assertEquals(listedFromScratch(first, setUp), initial, name + ": on the source it was set on");
        assertTrue(initial > 0, name + ": the search finds items");
        try (ErrorLogCapture errors = new ErrorLogCapture()) {
            for (int reload = 1; reload <= 2; reload++) {
                assertTrue(sessions.reloadSources(), "reload " + reload + " must succeed");
                IPEDMultiSource source = sessions.getSession().getSource();
                assertTrue(boundTo(filters, slot, source), name + ": reload " + reload + " rebuilt the filter");
                assertEquals(label, filters.getActiveFilters().get(slot), name + ": the label of the slot");
                if (facesReference != null) {
                    IItem foundAgain = SimilarityFilters.similarFacesReference(filters);
                    assertNotSame(facesReference, foundAgain, name + ": the reference read from the new source");
                    assertEquals(facesReference.getId(), foundAgain.getId(), name + ": the same item");
                    facesReference = foundAgain;
                }
                int expected = listedFromScratch(source, setUp);
                ResultSet refreshed = search.getCurrent();
                assertEquals(expected, refreshed.size(), name + ": near-live refresh after reload " + reload);
                assertEquals(ResultSorter.FIELD_SCORE, refreshed.sortField(), name + ": still by score");
                assertEquals(expected, search.runSearch("").size(), name + ": search after reload " + reload);
                assertEquals(initial, expected, name + ": same on-disk index, same listing");
            }
            filters.clear(slot);
            ResultSet cleared = search.refresh();
            assertEquals(BasicProps.NAME, cleared.sortField(), name + ": the sort the score replaced, given back");
            assertEquals(List.of(), errors.errors(), name + ": nothing logged at ERROR across the reloads");
        } finally {
            filters.clearAll();
        }
        return name + ": " + initial + " items, the same after each of two reloads";
    }

    /** Whether slot {@code slot} of {@code state} holds a filter bound to {@code source} only. */
    private static boolean boundTo(FilterStateService state, String slot, IPEDMultiSource source) {
        return state.getResultSetFilter(slot) instanceof SourceBoundFilter bound && bound.readsOnly(source)
                && bound.source() == source;
    }

    /**
     * The first live item of {@code source} with doc values in {@code field},
     * preferring the one named {@code name}; {@code null} when none has them.
     */
    private static IItemId firstItemWith(IPEDMultiSource source, String field, String name) throws IOException {
        LeafReader reader = source.getLeafReader();
        Bits live = reader.getLiveDocs();
        FieldInfo info = reader.getFieldInfos().fieldInfo(field);
        DocValuesType type = info == null ? DocValuesType.NONE : info.getDocValuesType();
        DocIdSetIterator values = switch (type) {
            case BINARY -> reader.getBinaryDocValues(field);
            case SORTED_SET -> reader.getSortedSetDocValues(field);
            default -> null;
        };
        if (values == null) {
            return null;
        }
        IItemId first = null;
        for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
            if (live != null && !live.get(doc)) {
                continue;
            }
            IItemId item = source.getItemId(doc);
            if (first == null) {
                first = item;
            }
            if (name == null || name.equals(reader.document(doc).get(IndexItem.NAME))) {
                return item;
            }
        }
        return first;
    }

    /**
     * The count the search of everything lists on {@code source} through the
     * query and result-set filters {@code setUp} sets over that source on a
     * new filter state, as the search service runs them: the same search built
     * afresh.
     */
    private static int listedFromScratch(IPEDMultiSource source,
            BiConsumer<FilterStateService, IPEDMultiSource> setUp) {
        FilterStateService fresh = new FilterStateService();
        setUp.accept(fresh, source);
        try {
            MultiSearchResult rows;
            if (fresh.hasQueryFilters()) {
                Query base = new QueryBuilder(source).getQuery("");
                rows = new IPEDSearcher(source, fresh.composeQuery(base)).multiSearch();
            } else {
                rows = new IPEDSearcher(source, "").multiSearch();
            }
            rows.setIPEDSource(source);
            return fresh.postProcess(source, rows).getLength();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** Entry point of the child JVM of the processed case: {@code <case> <external image>}. */
    static final class SimilarChild {

        private SimilarChild() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            CaseSessionService sessions = new CaseSessionService();
            try {
                sessions.open(List.of(Path.of(args[0])));
                FilterStateService filters = new FilterStateService(sessions);
                SearchService search = new SearchService(sessions, filters);
                List<String> images = similarImagesFollowTwoReloads(sessions, filters, search, Path.of(args[1]));
                if (images == null) {
                    throw new AssertionError("the processed case has no image similarity features");
                }
                images.forEach(line -> out.println(RESULT_LINE + line));
                List<String> faces = similarFacesFollowTwoReloads(sessions, filters, search);
                if (faces == null) {
                    out.println(SKIP_LINE + "similar faces: the processed case has no face encodings");
                } else {
                    faces.forEach(line -> out.println(RESULT_LINE + line));
                }
            } catch (Throwable e) {
                out.println(FAILED_LINE + e);
                e.printStackTrace(out);
                status = 1;
            } finally {
                sessions.close();
            }
            // threads of the engine would keep the JVM alive
            System.exit(status);
        }
    }

    /** The result lines of a child, printed for the surefire report; fails on a failure line. */
    private static List<String> results(List<String> lines) {
        List<String> results = new ArrayList<>();
        for (String line : lines) {
            if (line.startsWith(FAILED_LINE)) {
                fail(String.join("\n", lines));
            }
            if (line.startsWith(RESULT_LINE) || line.startsWith(SKIP_LINE)) {
                System.out.println("T196 " + line);
            }
            if (line.startsWith(RESULT_LINE)) {
                results.add(line.substring(RESULT_LINE.length()));
            }
        }
        return results;
    }

    // ------------------------------------------------------------------
    // T196 (c): "Filter" of a count made before two reloads

    /**
     * T196 (c): counts made on the first source, as the facet panel counts in
     * a near-live session (the terms kept) (the content types (terms), the
     * linear ranges of the size (bins) and the sizes without ranges (numbers))
     * still give the texts of their values and build the filter of the values
     * chosen after two reloads, when their source is closed; each filter lists
     * what the same values chosen in a count of the new source list. A count
     * of the same source without the terms kept can no longer give its values
     * (the legacy "click on Update" text, and no filter of terms), which shows
     * the source is closed.
     */
    @Test
    void aFilterOfACountMadeBeforeTwoReloadsFilters() throws Exception {
        IPEDMultiSource first = sessions.getSession().getSource();
        MultiSearchResult all = allRows(first);
        Count types = count(first, all, BasicProps.CONTENTTYPE, aggregator -> {
        }, counted -> counted.subList(0, Math.min(2, counted.size())));
        Count ranges = count(first, all, BasicProps.LENGTH, aggregator -> {
        }, counted -> counted.subList(0, 1));
        Count sizes = count(first, all, BasicProps.LENGTH, aggregator -> aggregator.setNoRanges(true),
                counted -> counted.subList(0, Math.min(3, counted.size())));
        assertTrue(ranges.chosen().get(0) instanceof RangeCount, "a facet of ranges");
        assertTrue(sizes.chosen().get(0) instanceof SingleValueCount, "a facet of numbers");
        // a count without the terms kept, as outside a near-live session
        MetadataAggregator plain = new MetadataAggregator(first);
        List<ValueCount> plainChosen = plain.countValues(BasicProps.CONTENTTYPE, all).subList(0, 1);

        try (ErrorLogCapture errors = new ErrorLogCapture()) {
            assertTrue(sessions.reloadSources(), "reload 1 must succeed");
            assertTrue(sessions.reloadSources(), "reload 2 must succeed: the source of the counts is closed");
            IPEDMultiSource third = sessions.getSession().getSource();

            assertEquals(Messages.getString("MetadataPanel.UpdateWarn"), plainChosen.get(0).getVal(),
                    "a count without the terms kept no longer reads its values: the source is closed");
            assertThrows(Exception.class, () -> ValueCountFilter.of(plain, BasicProps.CONTENTTYPE, plainChosen, null),
                    "nor builds their filter");

            for (Count count : List.of(types, ranges, sizes)) {
                assertEquals(count.keys(), keys(count.chosen()), count.field() + ": the values keep their texts");
                // the "Filter" of the panel, from the old count
                filters.setResultSetFilter(FilterStateService.METADATA,
                        ValueCountFilter.of(count.aggregator(), count.field(), count.chosen(), null), count.field());
                int listed = search.runSearch("").size();
                int expected = fromScratch(third, valueFilter(count.field(), count.scale(), count.keys()));
                assertEquals(expected, listed, count.field() + ": the filter of the old count lists what the same "
                        + "values chosen in a count of the new source list");
                assertTrue(listed > 0, count.field() + ": the chosen values list items");
                assertTrue(boundTo(filters, FilterStateService.METADATA, third),
                        count.field() + ": rebuilt over the new source");
                System.out.println("T196 'Filter' of a count made before two reloads: " + count.field() + " "
                        + count.keys() + " lists " + listed + " items");
                filters.clear(FilterStateService.METADATA);
            }
            assertEquals(List.of(), errors.errors(), "nothing logged at ERROR");
        }
    }

    /** A count of {@code field} on a source with the terms kept, the values chosen and their keys read then. */
    private record Count(String field, MetadataAggregator aggregator, Consumer<MetadataAggregator> scale,
            List<ValueCount> chosen, List<Object> keys) {
    }

    private static Count count(IPEDMultiSource source, MultiSearchResult rows, String field,
            Consumer<MetadataAggregator> scale, Function<List<ValueCount>, List<ValueCount>> choose)
            throws IOException {
        MetadataAggregator aggregator = new MetadataAggregator(source);
        scale.accept(aggregator);
        aggregator.setKeepTerms(true);
        List<ValueCount> counted = aggregator.countValues(field, rows);
        assumeTrue(!counted.isEmpty(), "the case has no value of " + field);
        List<ValueCount> chosen = List.copyOf(choose.apply(counted));
        return new Count(field, aggregator, scale, chosen, keys(chosen));
    }

    // ------------------------------------------------------------------
    // T196 (d): rows of the timeline view across a reload

    /**
     * T196 (d) on the case: with the timeline view of the table on, rows
     * highlighted in a listing stay highlighted in the refresh of a reload,
     * the same item, time stamp and event, matched through the readers of the
     * two listings (the same on-disk index, so the same rows); the lead row
     * too.
     */
    @Test
    void timelineRowsStayHighlightedAcrossAReload() throws Exception {
        search.runSearch("type:jpg");
        ResultSet listed = search.setTimelineView(true);
        try {
            assumeTrue(listed != null && listed.size() > 2 && listed.result().getItem(0) instanceof TimeItemId,
                    "the case has jpg items with time stamps");
            int last = listed.size() - 1;
            int[] highlighted = new LinkedHashSet<>(List.of(0, last / 2, last)).stream().mapToInt(Integer::intValue)
                    .sorted().toArray();
            int lead = highlighted[highlighted.length / 2];
            assertTrue(sessions.reloadSources(), "reload must succeed");
            ResultSet refreshed = search.getCurrent();
            assertEquals(ResultSet.Relation.REFRESHED, refreshed.relationTo(listed));
            assertNotSame(listed.result().getIPEDSource(), refreshed.result().getIPEDSource(), "another reader");

            SelectionCarry.Carried carried = SelectionCarry.carry(listed, highlighted, lead, refreshed);
            assertEquals(highlighted.length, carried.rows().length, "every highlighted row stays highlighted");
            List<String> before = new ArrayList<>();
            for (int row : highlighted) {
                before.add(rowText(listed, row));
            }
            List<String> after = new ArrayList<>();
            for (int row : carried.rows()) {
                after.add(rowText(refreshed, row));
            }
            assertEquals(before, after, "the same item, time stamp and event");
            assertEquals(rowText(listed, lead), rowText(refreshed, carried.lead()), "the lead row");
            System.out.println("T196 timeline view: " + highlighted.length + " of " + listed.size()
                    + " rows highlighted stay highlighted across a reload, the lead too");
        } finally {
            search.setTimelineView(false);
        }
    }

    // ------------------------------------------------------------------
    // T140: the counts of the time chart across a reload and a switch of case

    /**
     * T140 (TL-13): counts of the time chart, a reload (the values of the
     * replaced source dropped, the counts over the refreshed listing equal),
     * then a switch of case (the values dropped on the close, the counts of
     * the case opened again equal, and a count over the listing of the closed
     * session a cancellation).
     */
    @Test
    void timelineCountsFollowAReloadAndASwitchOfCase() throws Exception {
        TimelineAggregator aggregator = new TimelineAggregator(sessions);
        try {
            search.runSearch("");
            Request request = Request.of(TimePeriodUnit.MONTH, ZoneId.of("UTC"), Locale.ROOT, null);
            Base before = TimelineAggregator.base(sessions, search, filters);
            Counts counted = aggregator.count(before, request, null);
            assumeTrue(!counted.isEmpty(), "the case has items with time stamps");
            IPEDMultiSource first = sessions.getSession().getSource();
            assertSame(first, aggregator.cachedSource());

            assertTrue(sessions.reloadSources(), "reload must succeed");
            assertNull(aggregator.cachedSource(), "the values of the replaced source are dropped");
            Base reloaded = TimelineAggregator.base(sessions, search, filters);
            assertNotSame(first, reloaded.basis().source(), "the listing was refreshed on the new source");
            Counts recounted = aggregator.count(reloaded, request, null);
            assertSame(reloaded.basis().source(), aggregator.cachedSource());
            assertEquals(counted.byEvent(), recounted.byEvent(), "the same index, the same counts");

            List<Path> paths = sessions.getCasePaths();
            sessions.close();
            assertNull(aggregator.cachedSource(), "the values are dropped when the session closes");
            assertThrows(SessionClosedException.class, () -> aggregator.count(reloaded, request, null),
                    "a count over the listing of the closed session is a cancellation");
            sessions.open(paths);
            search.runSearch("");
            Base reopened = TimelineAggregator.base(sessions, search, filters);
            assertNotSame(before.basis().session(), reopened.basis().session());
            Counts afterSwitch = aggregator.count(reopened, request, null);
            assertEquals(counted.byEvent(), afterSwitch.byEvent(), "the case opened again, the same counts");
            System.out.println("T140 time chart: " + counted.periodCount() + " months of " + counted.items()
                    + " items counted again after a reload and after a switch of case");
        } finally {
            aggregator.dispose();
        }
    }

    /** What a row of the timeline view of {@code resultSet} shows: item, time stamp and event, read from its reader. */
    private static String rowText(ResultSet resultSet, int row) throws IOException {
        TimeItemId item = (TimeItemId) resultSet.result().getItem(row);
        LeafReader reader = resultSet.result().getIPEDSource().getLeafReader();
        SortedSetDocValues timeStamps = reader.getSortedSetDocValues(BasicProps.TIMESTAMP);
        SortedSetDocValues events = reader.getSortedSetDocValues(ExtraProperties.TIME_EVENT_GROUPS);
        return item.getSourceId() + "/" + item.getId() + " "
                + timeStamps.lookupOrd(item.getTimeStampOrd()).utf8ToString() + " "
                + events.lookupOrd(item.getTimeEventOrd()).utf8ToString();
    }

    // ------------------------------------------------------------------
    // T196 (b): exports held across two reloads

    /**
     * T196 (b): a file tree export and a properties export that borrowed the
     * source of the session and are held while two reloads replace it end
     * with the output of the same exports without reloads; the source on loan
     * stays open after the second reload while a loan holds it, and closes
     * when the last loan is returned, while the reloads went on and a source
     * no loan holds still closes one reload after it was replaced. In a child
     * JVM ({@link ExportsChild}), whose first case is the copy: the tree export
     * reads item content.
     */
    @Test
    void exportsHeldAcrossTwoReloadsEndAsWithoutReloads() throws Exception {
        Path work = Files.createTempDirectory("iped-rcp-t196-export-").toRealPath();
        try {
            List<String> lines = ChildJvm.run(ExportsChild.class, CHILD_TIMEOUT, System.getProperty("case.dir"),
                    work.toString());
            List<String> results = results(lines);
            assertTrue(results.stream().anyMatch(line -> line.startsWith("tree export")),
                    () -> "the held tree export did not end:\n" + String.join("\n", lines));
            assertTrue(results.stream().anyMatch(line -> line.startsWith("properties export")),
                    () -> "the held properties export did not end:\n" + String.join("\n", lines));
        } finally {
            CaseCreationEquivalenceTest.deleteRecursively(work);
        }
    }

    /** Entry point of the child JVM of the held exports: {@code <case> <work folder>}. */
    static final class ExportsChild {

        /** Items of the properties export. */
        private static final int CSV_ITEMS = 200;

        /** Bounds of the tree of the tree export. */
        private static final int MIN_TREE_ITEMS = 4;
        private static final int MAX_TREE_ITEMS = 40;
        private static final long MAX_TREE_BYTES = 64L << 20;

        private ExportsChild() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            CaseSessionService sessions = new CaseSessionService();
            try {
                sessions.open(List.of(Path.of(args[0])));
                for (String line : heldExports(sessions, Path.of(args[1]))) {
                    out.println(RESULT_LINE + line);
                }
            } catch (Throwable e) {
                out.println(FAILED_LINE + e);
                e.printStackTrace(out);
                status = 1;
            } finally {
                sessions.close();
            }
            // threads of the engine (and the Sleuthkit client) would keep the JVM alive
            System.exit(status);
        }

        private static List<String> heldExports(CaseSessionService sessions, Path work) throws Exception {
            CaseSession session = sessions.getSession();
            IPEDMultiSource source = session.getSource();
            IItemId base = smallTree(source);
            MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
            List<ItemId> items = new ArrayList<>();
            for (int i = 0; i < Math.min(CSV_ITEMS, all.getLength()); i++) {
                items.add(new ItemId(all.getItem(i).getSourceId(), all.getItem(i).getId()));
            }
            List<String> fields = List.of(BasicProps.NAME, BasicProps.PATH, BasicProps.LENGTH, BasicProps.HASH,
                    BasicProps.CATEGORY, BasicProps.MODIFIED);
            PropertiesCsvExporter.CsvFormat format = new PropertiesCsvExporter.CsvFormat(";",
                    "dd/MM/yyyy HH:mm:ss z", "bookmark");

            // the exports without reloads
            Path treeWithout = work.resolve("tree-without");
            Path csvWithout = work.resolve("without.csv");
            FileTreeExporter.Result expected;
            try (SourceLoan loan = sessions.borrowSource(session)) {
                assertSame(source, loan.source(), "the source the session reads");
                expected = FileTreeExporter.export(loan.source(), loan.source().getLuceneId(base), false, false,
                        treeWithout.toFile(), ExportProgress.NONE);
                PropertiesCsvExporter.export(loan.source(), ExportItemSets.luceneIds(loan.source(), items), fields,
                        csvWithout.toFile(), format, ExportProgress.NONE);
            }
            assertNull(expected.failure(), "the tree export without reloads");
            assertTrue(expected.exported() >= MIN_TREE_ITEMS, "the tree export wrote " + expected.exported());
            assertTrue(isOpen(source), "a loan returned before any reload closes nothing");

            // the same exports, each with a loan, held while two reloads replace their source
            Path treeHeld = work.resolve("tree-held");
            Path csvHeld = work.resolve("held.csv");
            SourceLoan treeLoan = sessions.borrowSource(session);
            SourceLoan csvLoan = sessions.borrowSource(session);
            IPEDMultiSource lent = treeLoan.source();
            assertSame(lent, csvLoan.source());
            Held treeHold = new Held();
            Held csvHold = new Held();
            // threads of their own, created by this thread: the engine configuration
            // installs a SecurityManager, under which the threads of the common pool
            // of the ForkJoinPool have no permission and cannot write the exports
            ExecutorService exporters = Executors.newFixedThreadPool(2);
            try {
                CompletableFuture<FileTreeExporter.Result> tree = CompletableFuture.supplyAsync(() -> {
                    try {
                        return FileTreeExporter.export(lent, lent.getLuceneId(base), false, false,
                                treeHeld.toFile(), treeHold);
                    } finally {
                        treeLoan.close();
                    }
                }, exporters);
                CompletableFuture<Integer> csv = CompletableFuture.supplyAsync(() -> {
                    try {
                        return PropertiesCsvExporter.export(lent, ExportItemSets.luceneIds(lent, items), fields,
                                csvHeld.toFile(), format, csvHold);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    } finally {
                        csvLoan.close();
                    }
                }, exporters);
                treeHold.awaitStart(tree);
                csvHold.awaitStart(csv);

                assertTrue(sessions.reloadSources(), "reload 1 must succeed");
                IPEDMultiSource second = sessions.getSession().getSource();
                assertTrue(sessions.reloadSources(), "reload 2 must succeed");
                IPEDMultiSource third = sessions.getSession().getSource();
                assertNotSame(lent, second, "the reloads were not held back");
                assertNotSame(second, third, "the reloads were not held back");
                assertTrue(isOpen(lent), "the source on loan stays open after the second reload");
                assertTrue(isOpen(second), "the source the second reload replaced stays open until the next one");

                treeHold.release();
                FileTreeExporter.Result held = tree.get(HOLD_TIMEOUT_MINUTES, TimeUnit.MINUTES);
                assertNull(held.failure(), "the held tree export");
                assertEquals(expected.exported(), held.exported(), "the held tree export wrote the same items");
                Map<String, String> treeListing = listing(treeHeld);
                assertEquals(listing(treeWithout), treeListing,
                        "the held tree export ends as the one without reloads");
                assertTrue(treeLoan.isReturned());
                assertTrue(isOpen(lent), "still on loan to the properties export");

                csvHold.release();
                int rows = csv.get(HOLD_TIMEOUT_MINUTES, TimeUnit.MINUTES);
                assertEquals(items.size(), rows, "the held properties export wrote every row");
                assertArrayEquals(Files.readAllBytes(csvWithout), Files.readAllBytes(csvHeld),
                        "the held properties export ends as the one without reloads");
                assertTrue(csvLoan.isReturned());
                assertFalse(isOpen(lent), "the source closes when its last loan is returned");

                // a source no loan holds closes one reload after it was replaced, as before
                assertTrue(sessions.reloadSources(), "reload 3 must succeed");
                assertFalse(isOpen(second), "closed by the reload after the one that replaced it");
                assertTrue(isOpen(third), "the source the third reload replaced stays open until the next one");
                return List.of(
                        "tree export of " + held.exported() + " items held across two reloads: the same "
                                + treeListing.size() + " files and folders as without reloads",
                        "properties export of " + rows + " rows held across two reloads: the same bytes as "
                                + "without reloads; the source on loan closed when its last loan was returned");
            } finally {
                // the held exports were released or failed: nothing waits on them any longer
                treeHold.release();
                csvHold.release();
                exporters.shutdown();
                if (!exporters.awaitTermination(HOLD_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                    exporters.shutdownNow();
                }
            }
        }

        /**
         * The first folder whose tree holds between {@value #MIN_TREE_ITEMS}
         * and {@value #MAX_TREE_ITEMS} items, two files at least, of at most
         * {@value #MAX_TREE_BYTES} bytes in all.
         */
        private static IItemId smallTree(IPEDMultiSource source) throws Exception {
            MultiSearchResult folders = new IPEDSearcher(source, IndexItem.ISDIR + ":true").multiSearch();
            for (int i = 0; i < Math.min(500, folders.getLength()); i++) {
                IItemId folder = folders.getItem(i);
                List<Integer> docs = FileTreeExporter.itemsToExport(source, source.getLuceneId(folder), false);
                if (docs.size() < MIN_TREE_ITEMS || docs.size() > MAX_TREE_ITEMS) {
                    continue;
                }
                long bytes = 0;
                int files = 0;
                for (int doc : docs) {
                    Document document = source.getReader().document(doc);
                    String length = document.get(IndexItem.LENGTH);
                    if (!"true".equals(document.get(IndexItem.ISDIR)) && length != null && !length.isEmpty()) {
                        bytes += Long.parseLong(length);
                        files++;
                    }
                }
                if (files >= 2 && bytes > 0 && bytes <= MAX_TREE_BYTES) {
                    return folder;
                }
            }
            throw new AssertionError("no folder of the case has a tree of " + MIN_TREE_ITEMS + " to "
                    + MAX_TREE_ITEMS + " items with files");
        }

        /** Whether the index of {@code source} is still open. */
        private static boolean isOpen(IPEDMultiSource source) {
            return source.getAtomicSources().get(0).getReader().getRefCount() > 0;
        }

        /** The files and folders under {@code root}: each relative path with the MD5 of a file or "dir". */
        private static Map<String, String> listing(Path root) throws IOException {
            Map<String, String> listing = new TreeMap<>();
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.toList()) {
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    listing.put(relative, Files.isDirectory(path) ? "dir" : md5(path));
                }
            }
            return listing;
        }

        private static String md5(Path file) throws IOException {
            try (InputStream in = Files.newInputStream(file)) {
                MessageDigest digest = MessageDigest.getInstance("MD5");
                byte[] buffer = new byte[1 << 16];
                for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                    digest.update(buffer, 0, read);
                }
                return HexFormat.of().formatHex(digest.digest());
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * The progress of an export held at its first report until
     * {@link #release}: the export has borrowed its source and, for the tree,
     * listed its items; what it exports it reads after the release.
     */
    private static final class Held implements ExportProgress {

        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        @Override
        public boolean isCanceled() {
            return false;
        }

        @Override
        public void progress(long done, long total) {
            if (started.getCount() > 0) {
                started.countDown();
                try {
                    if (!released.await(HOLD_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                        throw new IllegalStateException("The held export was never released");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
        }

        /** Waits until the export reports, failing if it ends first. */
        void awaitStart(CompletableFuture<?> export) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(HOLD_TIMEOUT_MINUTES);
            while (!started.await(100, TimeUnit.MILLISECONDS)) {
                if (export.isDone()) {
                    export.get();
                    throw new AssertionError("The export ended before its first report");
                }
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("The export did not report in " + HOLD_TIMEOUT_MINUTES + " min");
                }
            }
        }

        void release() {
            released.countDown();
        }
    }
}
