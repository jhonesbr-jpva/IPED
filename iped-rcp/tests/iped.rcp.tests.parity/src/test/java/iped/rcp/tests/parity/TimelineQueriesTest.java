package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field.Store;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.properties.BasicProps;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.AppliedFilters;
import iped.rcp.core.filters.DefinedFilter;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.InMemoryCase;
import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.core.timeline.TimelineQueries;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.core.timeline.TimelineState.Interval;
import iped.utils.DateUtil;

/**
 * Task T140 (inventories TL-02, TL-06 and TL-10; user decision DS-07 of
 * 2026-12-08, corrections (a) and (b), divergences DV-100 and DV-101): the
 * queries of the time chart and the state that puts them in the slot of its
 * filter.
 *
 * <p>
 * Without a case: the bounds are the UTC text of the instant in the layout of
 * the time stamps of the index (the engine's {@code DateUtil.dateToString}),
 * which is the layout of the legacy bounds in true UTC, without the {@code +}
 * of a year above four digits (the end of "after a date" is the year 292278994,
 * as in the legacy); the texts of the queries are the legacy ones
 * ({@code IpedChartsPanel.java:879-943}, {@code IpedTimelineDataset.java:1035-1042}),
 * "before a date" with the open start {@code *}; the filters the list of the
 * applied filters shows are the legacy texts, one per interval and one per
 * event ({@code IpedChartsPanel.java:1162-1200}); the composition without a
 * slot ({@code FilterStateService.composeQueryExcept}) is the composition of
 * the other slots.
 *
 * <p>
 * On the copy of the case ({@code -Dcase.dir}): each interval query lists the
 * items with a time stamp in it, as a pass over the doc values of
 * {@code timeStamp} finds them — also across a change of the clocks, before
 * 1970 (an open start) and up to the end of "after a date"; an event left out
 * and its event split the items; the state puts its filter and the legacy texts
 * in the slot and loses the intervals and the events left out when the slot
 * loses its filter from outside (the clear of all the filters, a clear of the
 * slot) but not when another slot changes; and the search without the slot of
 * the chart ({@code SearchService.searchExcluding}) lists what the other
 * filters list, without installing it.
 */
class TimelineQueriesTest {

    private static CaseSessionService sessions;
    private static FilterStateService filters;
    private static SearchService search;
    private static CaseBookmarkFiles caseBookmarks;

    /** Opens the copy of the case once for the legs that need it, or skips them. */
    private static IPEDMultiSource caseSource() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, case leg skipped");
        if (sessions == null) {
            sessions = new CaseSessionService();
            filters = new FilterStateService(sessions);
            search = new SearchService(sessions, filters);
            new BookmarkService(sessions);
            sessions.open(List.of(Path.of(caseDir)));
            caseBookmarks = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        }
        return sessions.getSession().getSource();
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

    private static long at(String offsetDateTime) {
        return OffsetDateTime.parse(offsetDateTime).toInstant().toEpochMilli();
    }

    // ------------------------------------------------------------------
    // without a case

    /**
     * The bound of an instant is the text the index has for that instant
     * (whole seconds; the engine formats the dates in UTC with
     * {@code yyyy-MM-dd'T'HH:mm:ss'Z'}), for random instants from the year
     * 1000 to 9999 and around the clock changes.
     */
    @Test
    void boundsAreTheTextOfTheIndexInTrueUtc() {
        SplittableRandom random = new SplittableRandom(140);
        long from = at("1000-01-01T00:00:00Z");
        long to = at("9999-12-31T23:59:59Z");
        for (int i = 0; i < 20000; i++) {
            long t = random.nextLong(from, to) / 1000 * 1000;
            assertEquals(DateUtil.dateToString(new Date(t)), TimelineQueries.formatBound(t));
        }
        // Berlin, the second hour 02 of 2021-10-31: 01:30 UTC (the legacy, in a JVM
        // of Berlin, takes off the raw offset and formats 02:30 local, 00:30)
        assertEquals("2021-10-31T01:30:00Z", TimelineQueries.formatBound(at("2021-10-31T02:30:00+01:00")));
        assertEquals("1969-12-31T23:59:59Z", TimelineQueries.formatBound(-1));
        assertEquals("1601-01-01T00:00:00Z", TimelineQueries.formatBound(at("1601-01-01T00:00:00Z")));
        assertEquals("2021-01-01T00:00:00Z", TimelineQueries.formatBound(at("2021-01-01T00:00:00.999Z")),
                "the milliseconds are dropped, as the legacy drops them");
        // the end of "after a date": no sign, so the range of terms keeps the dates
        assertEquals("292278994-08-17T07:12:55Z", TimelineQueries.formatBound(Long.MAX_VALUE));
        assertTrue("292278994-08-17T07:12:55Z".compareTo("2021-01-01T00:00:00Z") > 0);
        assertEquals("12021-01-02T03:04:05Z",
                TimelineQueries.formatBound(PeriodMath.parseIndexStamp("12021-01-02T03:04:05Z")));
        // before the Gregorian reform the index has the Julian date of java.util: the bound too
        for (String text : List.of("0001-01-01T00:00:00Z", "1500-03-01T12:00:00Z", "1582-10-04T23:59:59Z",
                "1582-10-15T00:00:00Z", "1601-01-01T00:00:00Z")) {
            long t = PeriodMath.parseIndexStamp(text);
            assertEquals(text, TimelineQueries.formatBound(t), "the text of the index of " + text);
            assertEquals(text, DateUtil.dateToString(new Date(t)));
        }
    }

    @Test
    void theQueryTextsAreTheLegacyOnes() {
        Interval interval = Interval.of(at("2021-03-28T00:00:00Z"), at("2021-03-28T23:59:59.999Z"));
        assertEquals("timeStamp:[2021-03-28T00:00:00Z TO 2021-03-28T23:59:59Z]",
                TimelineQueries.intervalText(interval));
        Interval before = Interval.before(at("2000-01-01T00:00:00Z"));
        assertTrue(before.openStart());
        assertEquals("timeStamp:[* TO 2000-01-01T00:00:00Z]", TimelineQueries.intervalText(before));
        Interval after = Interval.after(at("2010-05-06T07:08:09Z"));
        assertEquals(Long.MAX_VALUE, after.end());
        assertEquals("timeStamp:[2010-05-06T07:08:09Z TO 292278994-08-17T07:12:55Z]",
                TimelineQueries.intervalText(after));
        assertEquals("(timeStamp:[2021-03-28T00:00:00Z TO 2021-03-28T23:59:59Z] || timeStamp:[* TO "
                + "2000-01-01T00:00:00Z])", TimelineQueries.intervalsText(List.of(interval, before)));
        assertEquals("-(timeEvent:\"created\" || timeEvent:\"meta:last-save-date\")",
                TimelineQueries.excludedEventsText(List.of("created", "meta:last-save-date")));
        assertEquals("-(timeEvent:\"odd \\\"name\\\\\")", TimelineQueries.excludedEventsText(List.of("odd \"name\\")),
                "quotes and backslashes of a name escaped");
        assertEquals("timeStamp:[2021-03-28T00:00:00Z TO 2021-03-28T23:59:59Z]&& timeEvent:\"modified\"",
                TimelineQueries.periodEventText(at("2021-03-28T00:00:00Z"), at("2021-03-28T23:59:59.999Z"),
                        "modified"));
        // the filters the list of the applied filters shows: the legacy texts
        assertEquals(List.of(DefinedFilter.of("2021-03-28T00:00:00Z TO 2021-03-28T23:59:59Z"),
                DefinedFilter.of("* TO 2000-01-01T00:00:00Z"), DefinedFilter.of("-eventType:created")),
                TimelineQueries.definedFilters(List.of(interval, before), List.of("created")));
        assertThrows(IllegalArgumentException.class, () -> Interval.of(2, 1));
        assertTrue(before.contains(Long.MIN_VALUE) && before.contains(at("2000-01-01T00:00:00Z")));
        assertFalse(before.contains(at("2000-01-01T00:00:01Z")));
    }

    /** The state: its filter, the texts of its slot and a clear of its own. */
    @Test
    void theStateKeepsWhatTheChartFilters() {
        TimelineState state = new TimelineState();
        AtomicInteger changes = new AtomicInteger();
        state.addListener(changes::incrementAndGet);
        assertFalse(state.hasFilters());
        assertFalse(state.isFiltering());
        assertTrue(state.isSplitByBookmark(), "split by bookmark by default (TL-03)");
        Interval interval = Interval.of(at("2021-01-01T00:00:00Z"), at("2021-01-31T23:59:59.999Z"));
        state.addInterval(interval);
        assertTrue(state.hasFilters());
        assertFalse(state.isFiltering(), "an interval filters once the filters are applied");
        assertNull(state.filterQuery(null), "no query while it does not filter");
        state.setApplyFilters(true);
        assertTrue(state.isFiltering());
        state.setExcluded("created", true);
        state.setHidden("accessed", true);
        assertEquals(List.of(interval), state.getIntervals());
        assertEquals(Set.of("created"), state.getExcludedEvents());
        assertEquals(List.of(DefinedFilter.of("2021-01-01T00:00:00Z TO 2021-01-31T23:59:59Z"),
                DefinedFilter.of("-eventType:created")), state.definedFilters());
        int before = changes.get();
        state.clearFilters();
        assertTrue(changes.get() > before);
        assertFalse(state.hasFilters());
        assertFalse(state.isApplyFilters());
        assertEquals(Set.of("accessed"), state.getHiddenEvents(), "the hidden series stay hidden");
        state.setVisibleRange(1L, 2L);
        state.reset();
        assertNull(state.getVisibleRange());
        assertEquals(Set.of(), state.getHiddenEvents());
        assertEquals(TimelineState.SLOT, AppliedFilters.TIME_CHART_SLOT);
    }

    /** {@code composeQueryExcept}: the composition of the other slots, in their nesting. */
    @Test
    void theCompositionWithoutASlotIsTheOneOfTheOtherSlots() {
        FilterStateService state = new FilterStateService(null);
        Query category = new TermQuery(new Term("category", "images"));
        Query chart = new TermQuery(new Term(BasicProps.TIMESTAMP, "2021-01-01T00:00:00Z"));
        Query tree = new TermQuery(new Term("path", "a"));
        state.setQueryFilter(FilterStateService.CATEGORIES, category, "c");
        state.setQueryFilter(TimelineState.SLOT, chart, "t");
        state.setQueryFilter(FilterStateService.EVIDENCE_TREE, tree, "e");
        Query base = new MatchAllDocsQuery();
        assertEquals(state.without(TimelineState.SLOT).composeQuery(base),
                state.composeQueryExcept(base, TimelineState.SLOT));
        assertEquals(state.composeQuery(base), state.composeQueryExcept(base, null));
        assertEquals(state.composeQuery(base), state.composeQueryExcept(base, "no such slot"));
        BooleanQuery inner = new BooleanQuery.Builder().add(category, Occur.MUST).add(base, Occur.MUST).build();
        BooleanQuery outer = new BooleanQuery.Builder().add(tree, Occur.MUST).add(inner, Occur.MUST).build();
        assertEquals(outer, state.composeQueryExcept(base, TimelineState.SLOT), "the legacy nesting");
    }

    // ------------------------------------------------------------------
    // on the copy of the case

    /**
     * Each interval lists the items with a time stamp in it, as a pass over the
     * doc values of {@code timeStamp} finds them: a day, a day of a clock
     * change, "before a date" with its open start (the items before 1970 too,
     * which the legacy start at 1970 leaves out) and "after a date".
     */
    @Test
    void eachIntervalListsTheItemsWithATimeStampInIt() throws Exception {
        IPEDMultiSource source = caseSource();
        Stamps stamps = Stamps.of(source);
        assumeTrue(stamps.items > 0, "the case has items with time stamps");
        long median = stamps.median();
        long day = PeriodMath.of(iped.rcp.core.timeline.TimePeriodUnit.DAY, java.time.ZoneOffset.UTC,
                java.util.Locale.ROOT).floor(median);
        List<Interval> intervals = List.of(Interval.of(day, day + 86_399_999L),
                Interval.of(at("2021-10-31T00:00:00+02:00"), at("2021-10-31T23:59:59.999+01:00")),
                Interval.before(median), Interval.after(median), Interval.before(at("1970-01-01T00:00:00Z")));
        for (Interval interval : intervals) {
            Query query = TimelineQueries.filterQuery(source, List.of(interval), List.of());
            int listed = new IPEDSearcher(source, query).multiSearch().getLength();
            int expected = stamps.itemsWithAStampIn(interval);
            assertEquals(expected, listed, TimelineQueries.intervalText(interval));
            System.out.println("T140 " + TimelineQueries.intervalText(interval) + ": " + listed + " items");
        }
        // before a date: the open start lists, besides what the legacy start of 1970
        // lists, exactly the items whose stamps up to that date are all older
        Interval open = Interval.before(median);
        Interval legacy = Interval.of(0, median);
        int openListed = new IPEDSearcher(source, TimelineQueries.filterQuery(source, List.of(open), List.of()))
                .multiSearch().getLength();
        int legacyListed = new IPEDSearcher(source, TimelineQueries.filterQuery(source, List.of(legacy), List.of()))
                .multiSearch().getLength();
        assertEquals(stamps.itemsOnlyBefore1970Until(median), openListed - legacyListed,
                "the open start lists the items before 1970 the legacy start leaves out");
        System.out.println("T140 before " + TimelineQueries.formatBound(median) + ": " + openListed
                + " items with the open start, " + legacyListed + " from 1970 (the legacy start); "
                + stamps.itemsBefore1970 + " items have a time stamp before 1970");
    }

    /**
     * "Before a date" lists the items before 1970 (DS-07(b), DV-101), which the
     * legacy start at 1970 leaves out: an in-memory index with the dates of
     * NTFS zero, of the minimum of .NET (Julian, as the engine writes it), of
     * 1969, of the epoch and of 2000, searched through the same query builder
     * of the engine (with the engine configuration of the copy of the case,
     * which this JVM loaded; the copy itself has no date before 1970).
     */
    @Test
    void beforeADateListsTheItemsBefore1970() throws Exception {
        caseSource();
        String[] stamps = { "1601-01-01T00:00:00Z", "0001-01-01T00:00:00Z", "1969-07-20T20:17:40Z",
                "1970-01-01T00:00:00Z", "2000-01-01T00:00:00Z" };
        try (Directory directory = new ByteBuffersDirectory()) {
            try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
                for (int id = 0; id < stamps.length; id++) {
                    Document document = new Document();
                    document.add(new IntPoint(BasicProps.ID, id));
                    document.add(new StringField(BasicProps.TIMESTAMP, stamps[id], Store.NO));
                    InMemoryCase.addTimeline(document, stamps[id], "created");
                    writer.addDocument(document);
                }
            }
            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IPEDMultiSource memory = InMemoryCase.of(reader);
                long end = at("1999-12-31T23:59:59Z");
                Query open = TimelineQueries.filterQuery(memory, List.of(Interval.before(end)), List.of());
                Query legacy = TimelineQueries.filterQuery(memory, List.of(Interval.of(0, end)), List.of());
                assertEquals(4, new IPEDSearcher(memory, open).multiSearch().getLength(),
                        "1601, year 1, 1969 and the epoch: every item up to 1999");
                assertEquals(1, new IPEDSearcher(memory, legacy).multiSearch().getLength(),
                        "the legacy start at 1970 keeps the epoch only");
                Query after = TimelineQueries.filterQuery(memory, List.of(Interval.after(at("1969-01-01T00:00:00Z"))),
                        List.of());
                assertEquals(3, new IPEDSearcher(memory, after).multiSearch().getLength(),
                        "after 1969-01-01: 1969, the epoch and 2000");
            }
        }
    }

    /** An event left out of the result and its event split the items of the case. */
    @Test
    void anEventLeftOutAndItsEventSplitTheItems() throws Exception {
        IPEDMultiSource source = caseSource();
        List<String> events = Stamps.events(source.getLeafReader());
        assumeTrue(!events.isEmpty(), "the case has time events");
        int all = new IPEDSearcher(source, "").multiSearch().getLength();
        for (String event : events.subList(0, Math.min(3, events.size()))) {
            int without = new IPEDSearcher(source, TimelineQueries.filterQuery(source, List.of(), List.of(event)))
                    .multiSearch().getLength();
            int with = new IPEDSearcher(source,
                    new QueryBuilder(source).getQuery(TimelineQueries.TIME_EVENT + ":\"" + event + "\"")).multiSearch()
                    .getLength();
            assertEquals(all, without + with, "event " + event);
            assertTrue(without < all, "leaving " + event + " out narrows the result");
        }
    }

    /**
     * The state puts its filter, with the legacy texts, in the slot; it loses
     * the intervals and the events left out when the slot loses that filter
     * from outside (the clear of all the filters; a clear of the slot, the
     * check box and the menu of the list of the applied filters), but not when
     * another slot changes nor when it takes its own filter out, also when it
     * withdraws a filter that does not parse (task T261); the listing through
     * the slot lists the items of the interval.
     */
    @Test
    void theStateFollowsItsSlot() throws Exception {
        IPEDMultiSource source = caseSource();
        Stamps stamps = Stamps.of(source);
        assumeTrue(stamps.items > 0, "the case has items with time stamps");
        TimelineState state = new TimelineState();
        Runnable unbind = state.bind(filters);
        try {
            Interval interval = Interval.before(stamps.median());
            state.addInterval(interval);
            state.setApplyFilters(true);
            state.publish(filters, source);
            assertTrue(filters.getActiveFilters().containsKey(TimelineState.SLOT));
            assertEquals(List.of(DefinedFilter.of("* TO " + TimelineQueries.formatBound(stamps.median()))),
                    filters.getDefinedFilters(TimelineState.SLOT), "the legacy texts in the slot");
            assertEquals(TimelineState.SLOT_LABEL, filters.getActiveFilters().get(TimelineState.SLOT));
            ResultSet listed = search.refresh();
            assertEquals(stamps.itemsWithAStampIn(interval), listed.size(), "the listing through the slot");

            // another slot changes: the state keeps its filter
            filters.setQueryFilter(FilterStateService.CATEGORIES, new MatchAllDocsQuery(), "all");
            assertTrue(state.isFiltering());
            filters.clear(FilterStateService.CATEGORIES);
            assertTrue(state.isFiltering());

            // the clear of all the filters
            filters.clearAll();
            assertFalse(state.hasFilters(), "the clear of all the filters clears the intervals");
            assertFalse(state.isApplyFilters());

            // a clear of the slot alone, with an event left out too
            state.addInterval(interval);
            state.setExcluded(Stamps.events(source.getLeafReader()).get(0), true);
            state.setApplyFilters(true);
            state.publish(filters, source);
            assertEquals(2, filters.getDefinedFilters(TimelineState.SLOT).size());
            filters.clear(TimelineState.SLOT);
            assertFalse(state.hasFilters(), "a clear of the slot clears the intervals and the events left out");

            // the state takes its own filter out: it keeps its intervals
            state.addInterval(interval);
            state.setApplyFilters(true);
            state.publish(filters, source);
            state.setApplyFilters(false);
            state.publish(filters, source);
            assertFalse(filters.getActiveFilters().containsKey(TimelineState.SLOT));
            assertEquals(List.of(interval), state.getIntervals(), "the intervals stay drawn, not applied");

            // task T261: a filter of the chart that does not parse is withdrawn — out of the slot, the intervals
            // kept, as the legacy getQuery gives no filter and keeps them —, and the state does not take the
            // empty slot for a filter cleared from outside
            state.setApplyFilters(true);
            state.publish(filters, source);
            assertTrue(filters.getActiveFilters().containsKey(TimelineState.SLOT));
            state.withdraw(filters);
            assertFalse(filters.getActiveFilters().containsKey(TimelineState.SLOT), "the filter left its slot");
            assertEquals(List.of(interval), state.getIntervals(), "the intervals stay");
            assertTrue(state.isApplyFilters(), "the chart still applies its filters, as the legacy");
            filters.setQueryFilter(FilterStateService.CATEGORIES, new MatchAllDocsQuery(), "all");
            filters.clear(FilterStateService.CATEGORIES);
            assertEquals(List.of(interval), state.getIntervals(), "a change of the filters after it keeps them");
            assertEquals(new IPEDSearcher(source, "").multiSearch().getLength(), search.refresh().size(),
                    "the listing goes on without the filter of the chart");
            // the next publish that parses puts the filter back
            state.publish(filters, source);
            assertTrue(filters.getActiveFilters().containsKey(TimelineState.SLOT));
            filters.clear(TimelineState.SLOT);
            assertFalse(state.hasFilters(), "a clear of the slot from outside clears the state again");
        } finally {
            unbind.run();
        }
    }

    /**
     * The filter of the chart applied for a case session that is no longer
     * open never stays in the slot (review of wave 5 lane E, the rule of the
     * similarity filters of task T156): the close of a session clears every
     * slot, and the Job of the chart that applies the filter can run after
     * that clear — before it, or while it puts the filter in the slot.
     * Sessions of a {@link FakeSessionManager} over the source of the copy
     * (whose engine configuration the query builder needs).
     */
    @Test
    void aFilterOfASessionThatIsNoLongerOpenNeverStaysInTheSlot() throws Exception {
        IPEDMultiSource source = caseSource();
        Stamps stamps = Stamps.of(source);
        assumeTrue(stamps.items > 0, "the case has items with time stamps");
        Interval interval = Interval.before(stamps.median());

        // the filter service of the workbench: the close of the session clears its slots
        FakeSessionManager workbench = new FakeSessionManager();
        FilterStateService slots = new FilterStateService(workbench);
        TimelineState state = new TimelineState();
        Runnable unbind = state.bind(slots);
        try {
            CaseSession session = workbench.openSession(Path.of("t140-review-open"), source);
            state.addInterval(interval);
            state.setApplyFilters(true);
            assertTrue(state.publishFor(workbench, session, slots, TimelineState.SLOT_LABEL),
                    "the open session gets the filter");
            assertTrue(slots.getActiveFilters().containsKey(TimelineState.SLOT));

            // closed before the Job applies the filter: nothing goes to the slot
            workbench.close();
            assertFalse(slots.getActiveFilters().containsKey(TimelineState.SLOT), "the close cleared the slot");
            state.addInterval(interval);
            state.setApplyFilters(true);
            assertFalse(state.publishFor(workbench, session, slots, TimelineState.SLOT_LABEL));
            assertFalse(slots.getActiveFilters().containsKey(TimelineState.SLOT),
                    "a filter of a closed session does not reach the slot");
            CaseSession next = workbench.openSession(Path.of("t140-review-next"), source);
            assertFalse(state.publishFor(workbench, session, slots, TimelineState.SLOT_LABEL));
            assertFalse(slots.getActiveFilters().containsKey(TimelineState.SLOT),
                    "a filter of a replaced session does not reach the session opened since");
            assertTrue(state.publishFor(workbench, next, slots, TimelineState.SLOT_LABEL));
            workbench.close();
        } finally {
            unbind.run();
        }

        // closed while the filter goes to the slot, after the clear of the close
        FakeSessionManager racing = new FakeSessionManager();
        FilterStateService unwired = new FilterStateService();
        TimelineState racingState = new TimelineState();
        CaseSession closing = racing.openSession(Path.of("t140-review-racing"), source);
        AtomicInteger closes = new AtomicInteger();
        Runnable stop = unwired.addChangeListener(() -> {
            if (unwired.getActiveFilters().containsKey(TimelineState.SLOT) && racing.getSession() != null) {
                closes.incrementAndGet();
                racing.close();
            }
        });
        try {
            racingState.addInterval(interval);
            racingState.setApplyFilters(true);
            assertFalse(racingState.publishFor(racing, closing, unwired, TimelineState.SLOT_LABEL));
            assertEquals(1, closes.get(), "the session closed while the filter went to the slot");
            assertFalse(unwired.getActiveFilters().containsKey(TimelineState.SLOT),
                    "the filter of the session closed meanwhile is taken out of the slot");
        } finally {
            stop.run();
        }
    }

    /**
     * The search without the slot of the chart lists what the other filters
     * list, and installs nothing: the active result set stays.
     */
    @Test
    void theSearchWithoutTheSlotOfTheChartListsTheOtherFilters() throws Exception {
        IPEDMultiSource source = caseSource();
        Stamps stamps = Stamps.of(source);
        assumeTrue(stamps.items > 0, "the case has items with time stamps");
        QueryBuilder builder = new QueryBuilder(source);
        Query jpg = builder.getQuery("type:jpg");
        filters.setQueryFilter(FilterStateService.CATEGORIES, jpg, "type:jpg");
        TimelineState state = new TimelineState();
        state.addInterval(Interval.before(stamps.median()));
        state.setApplyFilters(true);
        state.publish(filters, source);
        ResultSet listed = search.refresh();
        assertNotNull(listed);

        MultiSearchResult without = search.searchExcluding(TimelineState.SLOT);
        assertSame(listed, search.getCurrent(), "nothing installed");
        MultiSearchResult jpgOnly = new IPEDSearcher(source, jpg).multiSearch();
        assertEquals(ids(source, jpgOnly), ids(source, without), "the items of the other filters");
        assertTrue(without.getLength() >= listed.size());
        // the composition without the slot, as the query of the listing
        Query except = filters.composeQueryExcept(builder.getQuery(""), TimelineState.SLOT);
        assertEquals(jpgOnly.getLength(), new IPEDSearcher(source, except).multiSearch().getLength());
        System.out.println("T140 search without the chart: " + without.getLength() + " items; with it: "
                + listed.size());
    }

    private static BitSet ids(IPEDMultiSource source, MultiSearchResult result) {
        BitSet ids = new BitSet();
        for (int i = 0; i < result.getLength(); i++) {
            ids.set(source.getLuceneId(result.getItem(i)));
        }
        return ids;
    }

    /** The time stamps of the items of the case, read from the doc values of {@code timeStamp}. */
    static final class Stamps {

        /** Per item (lucene id), its stamps in milliseconds, sorted; items without stamps absent. */
        private final Map<Integer, long[]> byDoc;
        final int items;
        final int itemsBefore1970;

        private Stamps(Map<Integer, long[]> byDoc) {
            this.byDoc = byDoc;
            this.items = byDoc.size();
            int before = 0;
            for (long[] values : byDoc.values()) {
                if (values[0] < 0) {
                    before++;
                }
            }
            this.itemsBefore1970 = before;
        }

        /** The stamps of the items listed by the empty query of {@code source}. */
        static Stamps of(IPEDMultiSource source) throws IOException {
            MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
            BitSet docs = new BitSet();
            for (int i = 0; i < all.getLength(); i++) {
                docs.set(source.getLuceneId(all.getItem(i)));
            }
            LeafReader reader = source.getLeafReader();
            SortedSetDocValues values = reader.getSortedSetDocValues(BasicProps.TIMESTAMP);
            Map<Integer, long[]> byDoc = new java.util.HashMap<>();
            if (values != null) {
                long[] parsed = new long[(int) values.getValueCount()];
                for (int ord = 0; ord < parsed.length; ord++) {
                    parsed[ord] = TimelineOracle.millis(values.lookupOrd(ord).utf8ToString());
                }
                for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
                    if (!docs.get(doc)) {
                        continue;
                    }
                    List<Long> stamps = new ArrayList<>();
                    for (long ord = values.nextOrd(); ord != SortedSetDocValues.NO_MORE_ORDS; ord = values.nextOrd()) {
                        if (parsed[(int) ord] != Long.MIN_VALUE) {
                            stamps.add(parsed[(int) ord]);
                        }
                    }
                    if (!stamps.isEmpty()) {
                        byDoc.put(doc, stamps.stream().mapToLong(Long::longValue).sorted().toArray());
                    }
                }
            }
            return new Stamps(byDoc);
        }

        /** Items with a stamp in {@code interval}, the bounds to the second as the query text has them. */
        int itemsWithAStampIn(Interval interval) {
            long first = interval.start() == null ? Long.MIN_VALUE : Math.floorDiv(interval.start(), 1000) * 1000;
            long last = Math.floorDiv(interval.end(), 1000) * 1000;
            int count = 0;
            for (long[] values : byDoc.values()) {
                for (long value : values) {
                    if (value >= first && value <= last) {
                        count++;
                        break;
                    }
                }
            }
            return count;
        }

        /** The items with a stamp before 1970 and none in [1970, {@code end}] (to the second). */
        int itemsOnlyBefore1970Until(long end) {
            long last = Math.floorDiv(end, 1000) * 1000;
            int count = 0;
            for (long[] values : byDoc.values()) {
                if (values[0] < 0) {
                    boolean later = false;
                    for (long value : values) {
                        later |= value >= 0 && value <= last;
                    }
                    if (!later) {
                        count++;
                    }
                }
            }
            return count;
        }

        /** The median of the first stamps of the items. */
        long median() {
            long[] firsts = byDoc.values().stream().mapToLong(values -> values[0]).sorted().toArray();
            return firsts[firsts.length / 2];
        }

        /** The time events of the case (the terms of {@code timeEvent}). */
        static List<String> events(LeafReader reader) throws IOException {
            List<String> events = new ArrayList<>();
            SortedSetDocValues values = reader.getSortedSetDocValues(BasicProps.TIME_EVENT);
            if (values != null) {
                for (int ord = 0; ord < values.getValueCount(); ord++) {
                    String event = values.lookupOrd(ord).utf8ToString();
                    if (!event.isEmpty()) {
                        events.add(event);
                    }
                }
            }
            return events;
        }
    }
}
