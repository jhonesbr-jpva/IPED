package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.search.Query;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.BytesRef;
import org.jfree.data.time.Day;
import org.jfree.data.time.Hour;
import org.jfree.data.time.Month;
import org.jfree.data.time.Quarter;
import org.jfree.data.time.RegularTimePeriod;
import org.jfree.data.time.Second;
import org.jfree.data.time.TimePeriod;
import org.jfree.data.time.Week;
import org.jfree.data.time.Year;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.roaringbitmap.RoaringBitmap;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.data.MultiBitmapBookmarks;
import iped.engine.lucene.SlowCompositeReaderWrapper;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.InMemoryCase;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineAggregator.Counts;
import iped.rcp.core.timeline.TimelineAggregator.Request;
import iped.rcp.core.timeline.TimelineAggregator.Window;
import iped.rcp.core.timeline.TimelineQueries;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.core.timeline.TimelineState.Interval;

/**
 * Task T140 (finding G11, US3-AS3; inventories TL-04 and TL-13; user decision
 * DS-07 of 2026-12-08, corrections (a) and (g), divergences DV-100 and DV-103):
 * the counts of the time chart — per period of the scale and time event, the
 * distinct items of the base result with a time stamp of that event in that
 * period ({@code IpedTimelineDataset.java:162,247-266,333-345}).
 *
 * <p>
 * Without a case, over an in-memory index: the counts of hand-made items (an
 * item counts once in a period of an event, whatever its values there; a field
 * of dates named in another case; an empty value; an event without a field),
 * random items against the brute-force {@code java.time} oracle
 * ({@link TimelineOracle}) in UTC, America/Sao_Paulo and Europe/Berlin and every
 * scale (with the clock changes of Sao Paulo up to 2019 and of Berlin, the
 * dates before 1970 and before 1900), the rows of the timeline view of the
 * table, which count once per item, the window of Minute and Second, the
 * cancel, a session closed during a count (a {@link SessionClosedException}),
 * and the values of a source, dropped on a near-live reload and on the close of
 * the session.
 *
 * <p>
 * On the copy of the case ({@code -Dcase.dir}): (1) the counts of every scale
 * in the three zones equal the brute-force oracle, the windowed scales around
 * the busiest day; (2) in a zone of fixed offset — UTC and Etc/GMT+3, west of
 * UTC — they equal the legacy math, in a child JVM set to that zone (as the
 * legacy groups by the raw offset of the zone of the JVM and corrupts the hours
 * east of UTC, {@code DateUtil.java:57,82-85}), which parses each value with the
 * legacy {@code DateUtil.ISO8601DateParse} and groups it into the JFreeChart
 * period of the legacy axis ({@code IpedDateAxis.getDateOnConfiguredTimePeriod}),
 * counting the distinct items as the legacy time cache and dataset do; the
 * legacy chart draws only 1900 to 9999 (the {@code SerialDate} of JFreeChart and
 * the bounds of its axis), so the comparison takes the periods of those years,
 * and the dates outside them go to DV-131 (b); (3) the base is the listing, or,
 * while the chart filters, the listing without the chart's filter; (4) counting
 * writes nothing to the case nor to {@code ~/.iped} (no {@code timecache}).
 * The seams of the fork that task T143 removes are not used (DS-07(h)).
 *
 * <p>
 * Task T100 (inventory TL-03; FR-012): split by bookmark, (5) on the copy of
 * the case, each subplot counts the items of the base in its bookmark — for
 * bookmarks the test makes, two that share items and one without items, with
 * the listing narrowed by a filter of another slot and with the chart's own
 * filter on top — equal to the oracle in the three zones and to the legacy rule
 * in a child JVM in UTC and Etc/GMT+3: the base intersected with the engine's
 * {@code MultiBitmapBookmarks.getBookmarksUnions({name})} as the legacy
 * {@code FilterManager.applyFilter} filters it ({@code IpedTimelineDataset.java:180-190,337-345}),
 * the legacy math of the timeline dataset over those items, with
 * {@code iped.app.timelinegraph.DateUtil} (no {@code IpedChartsPanel}); the
 * items of the bars of a subplot are those of its bookmark, and the legend
 * lists the events of every subplot once, in the order of the events of the
 * case. The bookmark files of the copy are restored byte for byte
 * ({@link CaseBookmarkFiles}).
 */
class TimelineAggregatorParityTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId WEST_OF_UTC = ZoneId.of("Etc/GMT+3");
    private static final List<ZoneId> ZONES = List.of(UTC, SAO_PAULO, BERLIN);
    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DayOfWeek SUNDAY = DayOfWeek.SUNDAY;
    private static final long DAY = 86_400_000L;

    /** Bound of a child JVM of the legacy oracle. */
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(15);

    private static long at(String offsetDateTime) {
        return OffsetDateTime.parse(offsetDateTime).toInstant().toEpochMilli();
    }

    // ------------------------------------------------------------------
    // an in-memory case

    /** An in-memory case, its session and an aggregator over it. */
    private static final class Memory implements AutoCloseable {

        final Directory directory = new ByteBuffersDirectory();
        final DirectoryReader reader;
        final IPEDMultiSource source;
        final FakeSessionManager sessions = new FakeSessionManager();
        final CaseSession session;
        final TimelineAggregator aggregator;

        Memory(List<Document> documents) throws IOException {
            try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
                for (Document document : documents) {
                    writer.addDocument(document);
                }
            }
            reader = DirectoryReader.open(directory);
            source = InMemoryCase.of(reader);
            aggregator = new TimelineAggregator(sessions);
            session = sessions.openSession(Path.of("timeline-memory"), source);
        }

        /** Every item, once. */
        Base all() {
            IItemId[] ids = new IItemId[reader.maxDoc()];
            for (int doc = 0; doc < ids.length; doc++) {
                ids[doc] = new ItemId(0, doc);
            }
            return new Base(new SourceSnapshot(session, source), new MultiSearchResult(ids, new float[ids.length]));
        }

        BitSet allDocs() {
            BitSet docs = new BitSet();
            docs.set(0, reader.maxDoc());
            return docs;
        }

        @Override
        public void close() throws IOException {
            aggregator.dispose();
            sessions.close();
            reader.close();
            directory.close();
        }
    }

    /**
     * An item: the point of its id and, for each pair of a field and a value,
     * the value in the doc values of the field (sorted, or sorted set for a
     * field named {@code meta:*}) and, for a non-empty value, its time stamp
     * and event as the engine indexes them ({@link InMemoryCase#addTimeline}),
     * the event the field name in lower case; a field {@code !event} is an
     * event of the time stamps without a field of dates.
     */
    private static Document item(int id, String... fieldsAndValues) {
        Document document = new Document();
        document.add(new IntPoint(BasicProps.ID, id));
        List<String> stampsAndEvents = new ArrayList<>();
        for (int i = 0; i + 1 < fieldsAndValues.length; i += 2) {
            String field = fieldsAndValues[i];
            String value = fieldsAndValues[i + 1];
            if (field.startsWith("!")) {
                stampsAndEvents.add(value);
                stampsAndEvents.add(field.substring(1));
                continue;
            }
            if (field.startsWith("meta:")) {
                document.add(new SortedSetDocValuesField(field, new BytesRef(value)));
            } else {
                document.add(new SortedDocValuesField(field, new BytesRef(value)));
            }
            if (!value.isEmpty()) {
                stampsAndEvents.add(value);
                stampsAndEvents.add(field.toLowerCase(Locale.ROOT));
            }
        }
        InMemoryCase.addTimeline(document, stampsAndEvents.toArray(new String[0]));
        return document;
    }

    /**
     * Items of 2021-03-27/28: the first has two values of {@code meta:date} in
     * one day, the third an empty creation date, and the event {@code orphan}
     * has no field of dates. {@code Modified} is named with a capital: its
     * event is {@code modified}.
     */
    private static List<Document> handMade() {
        Document orphan = item(3, "created", "2021-03-28T10:00:00Z", "!orphan", "2021-03-28T10:00:00Z");
        return List.of(
                item(0, "created", "2021-03-27T10:00:00Z", "Modified", "2021-03-27T11:00:00Z", "meta:date",
                        "2021-03-27T12:00:00Z", "meta:date", "2021-03-27T13:00:00Z"),
                item(1, "created", "2021-03-27T23:30:00Z", "Modified", "", "meta:date", "2021-03-28T00:30:00Z"),
                item(2, "created", "", "Modified", "2021-03-28T09:00:00Z", "meta:date", "not a date"), orphan);
    }

    @Test
    void anItemCountsOnceInAPeriodOfAnEvent() throws IOException {
        try (Memory memory = new Memory(handMade())) {
            Counts days = memory.aggregator.count(memory.all(), Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null),
                    null);
            assertEquals(List.of("created", "meta:date", "modified"), days.events(),
                    "the events with a field of dates, in the order of their names (orphan has none)");
            assertEquals(4, days.items());
            long day27 = at("2021-03-27T00:00:00Z");
            long day28 = at("2021-03-28T00:00:00Z");
            assertEquals(2, days.countOf(day27, "created"));
            assertEquals(1, days.countOf(day28, "created"));
            assertEquals(1, days.countOf(day27, "meta:date"), "two values of one item in a day count once");
            assertEquals(1, days.countOf(day28, "meta:date"));
            assertEquals(1, days.countOf(day27, "modified"), "the field Modified holds the dates of modified");
            assertEquals(1, days.countOf(day28, "modified"));
            assertEquals(0, days.countOf(day28, "orphan"));

            Counts hours = memory.aggregator.count(memory.all(), Request.of(TimePeriodUnit.HOUR, UTC, PT_BR, null),
                    null);
            assertEquals(1, hours.countOf(at("2021-03-27T12:00:00Z"), "meta:date"));
            assertEquals(1, hours.countOf(at("2021-03-27T13:00:00Z"), "meta:date"),
                    "in two hours it counts in each");

            // a zone east of UTC: 23:30 UTC of the 27th is the 28th in Berlin
            Counts berlin = memory.aggregator.count(memory.all(),
                    Request.of(TimePeriodUnit.DAY, BERLIN, PT_BR, null), null);
            assertEquals(1, berlin.countOf(at("2021-03-27T00:00:00+01:00"), "created"));
            assertEquals(2, berlin.countOf(at("2021-03-28T00:00:00+01:00"), "created"), "a new zone groups again");
            assertEquals(oracle(memory, TimePeriodUnit.DAY, BERLIN, null), berlin.byEvent());
        }
    }

    /**
     * Random items from 1890 to 2030, a third around the clock changes of
     * Berlin and of Sao Paulo: the counts of every scale in the three zones
     * equal the brute-force oracle; Minute and Second in their window.
     */
    @Test
    void theCountsAreTheOracleOnesInEveryScaleAndZone() throws IOException {
        SplittableRandom random = new SplittableRandom(20261208);
        long from = at("1890-01-01T00:00:00Z");
        long to = at("2030-01-01T00:00:00Z");
        long[] changes = { at("2021-03-28T01:00:00Z"), at("2021-10-31T01:00:00Z"), at("2018-11-04T03:00:00Z"),
                at("2019-02-17T02:00:00Z") };
        List<Document> documents = new ArrayList<>();
        for (int id = 0; id < 600; id++) {
            List<String> pairs = new ArrayList<>();
            for (String field : List.of("created", "Modified", "meta:date", "meta:date", "accessed")) {
                if (random.nextInt(5) == 0) {
                    continue;
                }
                long t = random.nextInt(3) == 0 ? changes[random.nextInt(changes.length)]
                        + random.nextLong(-2 * DAY, 2 * DAY) : random.nextLong(from, to);
                pairs.add(field);
                pairs.add(TimelineQueries.formatBound(t));
            }
            documents.add(item(id, dedupedSingles(pairs)));
        }
        try (Memory memory = new Memory(documents)) {
            for (ZoneId zone : ZONES) {
                for (TimePeriodUnit unit : TimePeriodUnit.values()) {
                    Window window = unit.isWindowed() ? Window.around(changes[0] - DAY, changes[0] + DAY) : null;
                    Counts counts = memory.aggregator.count(memory.all(), Request.of(unit, zone, PT_BR, window),
                            null);
                    assertEquals(oracle(memory, unit, zone, window), counts.byEvent(), unit + " " + zone);
                    assertFalse(counts.isEmpty(), unit + " " + zone);
                }
            }
            // the weeks of a locale that starts them on Monday
            Counts weeks = memory.aggregator.count(memory.all(),
                    Request.of(TimePeriodUnit.WEEK, BERLIN, Locale.GERMANY, null), null);
            assertEquals(oracle(memory, TimePeriodUnit.WEEK, BERLIN, null, DayOfWeek.MONDAY), weeks.byEvent());
        }
    }

    /** One value per sorted field in a document (the doc values allow one), any number of {@code meta:*}. */
    private static String[] dedupedSingles(List<String> pairs) {
        List<String> kept = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (int i = 0; i < pairs.size(); i += 2) {
            String field = pairs.get(i);
            if (!field.startsWith("meta:") && seen.contains(field)) {
                continue;
            }
            seen.add(field);
            kept.add(field);
            kept.add(pairs.get(i + 1));
        }
        return kept.toArray(new String[0]);
    }

    /** The rows of the timeline view of the table count once per item. */
    @Test
    void theRowsOfTheTimelineViewCountOncePerItem() throws IOException {
        try (Memory memory = new Memory(handMade())) {
            List<IItemId> rows = new ArrayList<>();
            for (int doc = 0; doc < memory.reader.maxDoc(); doc++) {
                for (int stamp = 0; stamp < 3; stamp++) {
                    rows.add(new TimeItemId(null, 0, doc, stamp, 0));
                }
            }
            Base view = new Base(new SourceSnapshot(memory.session, memory.source),
                    new MultiSearchResult(rows.toArray(new IItemId[0]), new float[rows.size()]));
            Request request = Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null);
            Counts byRows = memory.aggregator.count(view, request, null);
            Counts byItems = memory.aggregator.count(memory.all(), request, null);
            assertEquals(byItems.byEvent(), byRows.byEvent());
            assertEquals(byItems.items(), byRows.items());
        }
    }

    /** Minute and Second count the periods that meet their window, two visible widths on each side. */
    @Test
    void theWindowedScalesCountTheirWindow() throws IOException {
        Window window = Window.around(at("2021-03-27T10:00:00Z"), at("2021-03-27T11:00:00Z"));
        assertEquals(at("2021-03-27T08:00:00Z"), window.first());
        assertEquals(at("2021-03-27T13:00:00Z"), window.last());
        Window saturated = Window.around(Long.MIN_VALUE + 5, Long.MAX_VALUE - 5);
        assertEquals(Long.MIN_VALUE, saturated.first());
        assertEquals(Long.MAX_VALUE, saturated.last());
        assertThrows(IllegalArgumentException.class, () -> Request.of(TimePeriodUnit.MINUTE, UTC, PT_BR, null),
                "Minute counts a window");
        try (Memory memory = new Memory(handMade())) {
            Counts minutes = memory.aggregator.count(memory.all(),
                    Request.of(TimePeriodUnit.MINUTE, UTC, PT_BR, window), null);
            assertEquals(1, minutes.countOf(at("2021-03-27T10:00:00Z"), "created"));
            assertEquals(1, minutes.countOf(at("2021-03-27T13:00:00Z"), "meta:date"), "the last minute of the window");
            assertEquals(0, minutes.countOf(at("2021-03-27T23:30:00Z"), "created"), "outside the window");
            assertEquals(oracle(memory, TimePeriodUnit.MINUTE, UTC, window), minutes.byEvent());
        }
    }

    /**
     * The items of the bars the actions of the SWT chart take (task T141):
     * those of one bar are as many as its count; an event takes its items of
     * any period; the window of a windowed scale does not limit them; the
     * range of the time stamps of some items is their first and last stamp.
     */
    @Test
    void theItemsOfTheBarsAreTheOnesTheyCount() throws IOException {
        try (Memory memory = new Memory(handMade())) {
            Request days = Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null);
            Counts counts = memory.aggregator.count(memory.all(), days, null);
            for (int p = 0; p < counts.periodCount(); p++) {
                for (int e = 0; e < counts.events().size(); e++) {
                    long start = counts.periodStart(p);
                    String event = counts.events().get(e);
                    BitSet items = memory.aggregator.items(memory.all(), days,
                            (period, name) -> period == start && name.equals(event), null);
                    assertEquals(counts.count(p, e), items.cardinality(), event + " " + Instant.ofEpochMilli(start));
                }
            }
            long day27 = at("2021-03-27T00:00:00Z");
            assertEquals(bits(0, 1), memory.aggregator.items(memory.all(), days, (period, name) -> period == day27, null),
                    "the bars of a day, every event");
            assertEquals(bits(0, 1, 3), memory.aggregator.items(memory.all(), days,
                    (period, name) -> name.equals("created"), null), "an event, any period");
            Request minutes = Request.of(TimePeriodUnit.MINUTE, UTC, PT_BR,
                    Window.around(at("2000-01-01T00:00:00Z"), at("2000-01-01T01:00:00Z")));
            assertEquals(bits(0), memory.aggregator.items(memory.all(), minutes,
                    (period, name) -> period == at("2021-03-27T10:00:00Z"), null), "the window does not apply");
            assertThrows(CancellationException.class,
                    () -> memory.aggregator.items(memory.all(), days, (period, name) -> true, () -> true));

            long[] range = TimelineAggregator.timeStampRange(memory.source.getLeafReader(), new int[] { 2, 0, 2 });
            assertEquals(at("2021-03-27T10:00:00Z"), range[0], "the first stamp of the items");
            assertEquals(at("2021-03-28T09:00:00Z"), range[1], "the last one ('not a date' is no stamp)");
            assertNull(TimelineAggregator.timeStampRange(memory.source.getLeafReader(), new int[0]));
        }
    }

    private static BitSet bits(int... docs) {
        BitSet set = new BitSet();
        for (int doc : docs) {
            set.set(doc);
        }
        return set;
    }

    /** A canceled count stops; a count of a session that closed meanwhile is a cancellation too. */
    @Test
    void aCountStopsWhenCanceledOrWhenItsSessionCloses() throws IOException {
        try (Memory memory = new Memory(handMade())) {
            Request request = Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null);
            assertThrows(CancellationException.class, () -> memory.aggregator.count(memory.all(), request, () -> true));
            Base base = memory.all();
            memory.sessions.close();
            assertThrows(SessionClosedException.class, () -> memory.aggregator.count(base, request, null));
        }
    }

    /**
     * The values of a source are kept while the session reads it, and dropped
     * on a near-live reload, which replaces it, and on the close of the
     * session: the counts after the reload read the new source (caches by
     * generation, inventory TL-13).
     */
    @Test
    void theValuesOfASourceAreDroppedOnAReloadAndAClose() throws IOException {
        try (Memory memory = new Memory(handMade())) {
            Request request = Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null);
            Counts before = memory.aggregator.count(memory.all(), request, null);
            assertSame(memory.source, memory.aggregator.cachedSource());

            // a reload over a bigger index: the same items and one more
            List<Document> more = new ArrayList<>(handMade());
            more.add(item(4, "created", "2021-03-28T15:00:00Z"));
            try (Directory directory = new ByteBuffersDirectory()) {
                try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
                    for (Document document : more) {
                        writer.addDocument(document);
                    }
                }
                try (DirectoryReader reader = DirectoryReader.open(directory)) {
                    IPEDMultiSource reloaded = InMemoryCase.of(reader);
                    memory.sessions.reload(reloaded);
                    assertNull(memory.aggregator.cachedSource(), "the values of the replaced source are dropped");
                    IItemId[] ids = new IItemId[reader.maxDoc()];
                    for (int doc = 0; doc < ids.length; doc++) {
                        ids[doc] = new ItemId(0, doc);
                    }
                    Counts after = memory.aggregator.count(new Base(new SourceSnapshot(memory.session, reloaded),
                            new MultiSearchResult(ids, new float[ids.length])), request, null);
                    assertSame(reloaded, memory.aggregator.cachedSource());
                    assertEquals(before.countOf(at("2021-03-28T00:00:00Z"), "created") + 1,
                            after.countOf(at("2021-03-28T00:00:00Z"), "created"), "the new item counts");
                    memory.sessions.close();
                    assertNull(memory.aggregator.cachedSource(), "the values are dropped when the session closes");
                }
            }
        }
    }

    /** The brute-force oracle over every item of an in-memory case. */
    private static Map<String, Map<Long, Integer>> oracle(Memory memory, TimePeriodUnit unit, ZoneId zone,
            Window window) throws IOException {
        return oracle(memory, unit, zone, window, SUNDAY);
    }

    private static Map<String, Map<Long, Integer>> oracle(Memory memory, TimePeriodUnit unit, ZoneId zone,
            Window window, DayOfWeek firstDayOfWeek) throws IOException {
        TimelineOracle.Values values = TimelineOracle.Values.of(memory.source.getLeafReader(), memory.allDocs());
        return values.counts(unit, zone, firstDayOfWeek, window == null ? Long.MIN_VALUE : window.first(),
                window == null ? Long.MAX_VALUE : window.last());
    }

    // ------------------------------------------------------------------
    // the copy of the case

    private static CaseSessionService sessions;
    private static FilterStateService filters;
    private static SearchService search;
    private static CaseBookmarkFiles caseBookmarks;
    private static TimelineAggregator aggregator;
    private static BookmarkService bookmarks;

    private static void openCase() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, case leg skipped");
        if (sessions == null) {
            sessions = new CaseSessionService();
            filters = new FilterStateService(sessions);
            search = new SearchService(sessions, filters);
            bookmarks = new BookmarkService(sessions);
            aggregator = new TimelineAggregator(sessions);
            sessions.open(List.of(Path.of(caseDir)));
            caseBookmarks = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        }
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
            if (aggregator != null) {
                aggregator.dispose();
            }
            if (sessions != null) {
                sessions.close();
            }
        } finally {
            if (caseBookmarks != null) {
                caseBookmarks.restore();
            }
        }
    }

    /** The base of the counts with the listing of every item. */
    private static Base listedBase() {
        search.runSearch("");
        return TimelineAggregator.base(sessions, search, filters);
    }

    private static BitSet docsOf(Base base) {
        BitSet docs = new BitSet();
        MultiSearchResult result = base.result();
        for (int i = 0; i < result.getLength(); i++) {
            docs.set(base.basis().source().getLuceneId(result.getItem(i)));
        }
        return docs;
    }

    /** The start of the busiest day of the case in UTC, for the windows of Minute and Second. */
    private static long busiestDay(Counts days) {
        long best = days.periodStart(0);
        int most = -1;
        for (int p = 0; p < days.periodCount(); p++) {
            int sum = 0;
            for (int e = 0; e < days.events().size(); e++) {
                sum += days.count(p, e);
            }
            if (sum > most && days.periodStart(p) > 0) {
                most = sum;
                best = days.periodStart(p);
            }
        }
        return best;
    }

    /**
     * (1) Every scale in UTC, America/Sao_Paulo and Europe/Berlin equals the
     * brute-force oracle over the listing of every item of the copy; Minute
     * and Second in the window of the busiest day.
     */
    @Test
    void onTheCaseTheCountsAreTheOracleOnes() throws Exception {
        openCase();
        Base base = listedBase();
        // a new aggregator, so the first count parses the values of the source (T056 item 7 measures the product)
        TimelineAggregator cold = new TimelineAggregator(sessions);
        Counts firstDays;
        Counts againDays;
        long first;
        long again;
        try {
            long start = System.currentTimeMillis();
            firstDays = cold.count(base, Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null), null);
            first = System.currentTimeMillis() - start;
            start = System.currentTimeMillis();
            againDays = cold.count(base, Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null), null);
            again = System.currentTimeMillis() - start;
        } finally {
            cold.dispose();
        }
        assumeTrue(!firstDays.isEmpty(), "the case has items with time stamps");
        assertEquals(firstDays.byEvent(), againDays.byEvent());
        System.out.println("T140 counts of Day over " + firstDays.items() + " items, " + firstDays.events().size()
                + " events: " + first + " ms the first (values parsed), " + again + " ms the next (T056 item 7)");

        TimelineOracle.Values values = TimelineOracle.Values.of(base.basis().source().getLeafReader(), docsOf(base));
        long busiest = busiestDay(firstDays);
        Window window = Window.around(busiest, busiest + DAY - 1);
        for (ZoneId zone : ZONES) {
            for (TimePeriodUnit unit : TimePeriodUnit.values()) {
                Window w = unit.isWindowed() ? window : null;
                long t0 = System.currentTimeMillis();
                Counts counts = aggregator.count(base, Request.of(unit, zone, PT_BR, w), null);
                long took = System.currentTimeMillis() - t0;
                Map<String, Map<Long, Integer>> expected = values.counts(unit, zone, SUNDAY,
                        w == null ? Long.MIN_VALUE : w.first(), w == null ? Long.MAX_VALUE : w.last());
                assertSameCounts(expected, counts.byEvent(), unit + " " + zone);
                System.out.println("T140 " + unit + " " + zone + ": " + counts.periodCount() + " periods, "
                        + counts.events().size() + " events, " + took + " ms; equal to the oracle");
            }
        }
        // a new zone groups again (the days; the hours of zones of whole-hour offsets are the same instants)
        assertNotEquals(aggregator.count(base, Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null), null).byEvent(),
                aggregator.count(base, Request.of(TimePeriodUnit.DAY, SAO_PAULO, PT_BR, null), null).byEvent());
    }

    /**
     * (2) In a zone of fixed offset, UTC and Etc/GMT+3, every scale equals the
     * legacy math, in a child JVM set to that zone ({@link LegacyChild}), for
     * the periods of 1900 to 9999.
     */
    @Test
    void onTheCaseTheCountsAreTheSwingOnesInAZoneOfFixedOffset() throws Exception {
        openCase();
        Base base = listedBase();
        Counts days = aggregator.count(base, Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null), null);
        assumeTrue(!days.isEmpty(), "the case has items with time stamps");
        long busiest = busiestDay(days);
        Window window = Window.around(busiest, busiest + DAY - 1);
        Path work = Files.createTempDirectory("iped-rcp-t140-legacy-");
        try {
            Path docsFile = work.resolve("docs.bin");
            writeDocs(docsOf(base), docsFile);
            Path index = Path.of(System.getProperty("case.dir"), "iped", "index");
            for (ZoneId zone : List.of(UTC, WEST_OF_UTC)) {
                Path out = work.resolve("legacy-" + zone.getId().replace('/', '_') + ".tsv");
                List<String> lines = ChildJvm.run(LegacyChild.class, CHILD_TIMEOUT, Map.of(),
                        List.of("-Duser.timezone=" + zone.getId(), "-Duser.language=pt", "-Duser.country=BR"),
                        index.toString(), Long.toString(window.first() - DAY), Long.toString(window.last() + DAY),
                        docsFile.toString(), out.toString());
                lines.stream().filter(line -> line.startsWith(LegacyChild.LINE)).forEach(System.out::println);
                Map<TimePeriodUnit, Map<String, Map<Long, Integer>>> legacy = readLegacy(out);
                long[] years = { java1900(zone), java10000(zone) };
                for (TimePeriodUnit unit : TimePeriodUnit.values()) {
                    Window w = unit.isWindowed() ? window : null;
                    Counts counts = aggregator.count(base, Request.of(unit, zone, PT_BR, w), null);
                    PeriodMath math = PeriodMath.of(unit, zone, PT_BR);
                    long firstPeriod = w == null ? years[0] : Math.max(years[0], math.floor(w.first()));
                    long lastPeriod = w == null ? years[1] - 1 : Math.min(years[1] - 1, w.last());
                    Map<String, Map<Long, Integer>> ours = restricted(counts.byEvent(), firstPeriod, lastPeriod);
                    Map<String, Map<Long, Integer>> theirs = restricted(legacy.getOrDefault(unit, Map.of()),
                            firstPeriod, lastPeriod);
                    assertSameCounts(theirs, ours, "legacy " + unit + " " + zone);
                    System.out.println("T140 " + unit + " " + zone + ": " + count(ours) + " counts equal to the legacy");
                }
            }
        } finally {
            deleteTree(work);
        }
    }

    /** The first instant of 1900 in {@code zone}. */
    private static long java1900(ZoneId zone) {
        return LocalDateTime.of(1900, 1, 1, 0, 0).atZone(zone).toInstant().toEpochMilli();
    }

    /** The first instant of 10000 in {@code zone}. */
    private static long java10000(ZoneId zone) {
        return LocalDateTime.of(10000, 1, 1, 0, 0).atZone(zone).toInstant().toEpochMilli();
    }

    private static Map<String, Map<Long, Integer>> restricted(Map<String, Map<Long, Integer>> counts, long first,
            long last) {
        Map<String, Map<Long, Integer>> result = new TreeMap<>();
        counts.forEach((event, perPeriod) -> {
            Map<Long, Integer> kept = new TreeMap<>();
            perPeriod.forEach((period, count) -> {
                if (period >= first && period <= last && count > 0) {
                    kept.put(period, count);
                }
            });
            if (!kept.isEmpty()) {
                result.put(event, kept);
            }
        });
        return result;
    }

    private static int count(Map<String, Map<Long, Integer>> counts) {
        return counts.values().stream().mapToInt(Map::size).sum();
    }

    /** Equal counts, or the first differences in the message. */
    private static void assertSameCounts(Map<String, Map<Long, Integer>> expected,
            Map<String, Map<Long, Integer>> actual, String what) {
        Map<String, Map<Long, Integer>> want = new TreeMap<>(expected);
        Map<String, Map<Long, Integer>> got = new TreeMap<>(actual);
        if (want.equals(got)) {
            return;
        }
        List<String> differences = new ArrayList<>();
        java.util.Set<String> events = new java.util.TreeSet<>(want.keySet());
        events.addAll(got.keySet());
        for (String event : events) {
            Map<Long, Integer> a = want.getOrDefault(event, Map.of());
            Map<Long, Integer> b = got.getOrDefault(event, Map.of());
            java.util.Set<Long> periods = new java.util.TreeSet<>(a.keySet());
            periods.addAll(b.keySet());
            for (Long period : periods) {
                if (!java.util.Objects.equals(a.get(period), b.get(period)) && differences.size() < 20) {
                    differences.add(event + " " + Instant.ofEpochMilli(period) + ": expected " + a.get(period)
                            + ", counted " + b.get(period));
                }
            }
        }
        throw new AssertionError(what + ": the counts differ, first differences:\n" + String.join("\n", differences));
    }

    /**
     * (3) The base: the listing itself while the chart does not filter;
     * while it does, the listing without its filter (the other filters still
     * apply), whose counts are the oracle ones over those items.
     */
    @Test
    void onTheCaseTheBaseLeavesTheFilterOfTheChartOut() throws Exception {
        openCase();
        IPEDMultiSource source = sessions.getSession().getSource();
        Query jpg = new QueryBuilder(source).getQuery("type:jpg");
        filters.setQueryFilter(FilterStateService.CATEGORIES, jpg, "type:jpg");
        ResultSet listed = search.runSearch("");
        Base plain = TimelineAggregator.base(sessions, search, filters);
        assertSame(listed.result(), plain.result(), "the listing itself, while the chart does not filter");
        Counts all = aggregator.count(plain, Request.of(TimePeriodUnit.MONTH, UTC, PT_BR, null), null);
        assumeTrue(!all.isEmpty(), "the jpg items of the case have time stamps");

        TimelineState state = new TimelineState(UTC, PT_BR);
        // the oldest month with jpg items: few of them
        long oldest = all.periodStart(0);
        state.addInterval(Interval.of(oldest, PeriodMath.of(TimePeriodUnit.MONTH, UTC, PT_BR).lastMillisecond(oldest)));
        state.setApplyFilters(true);
        state.publish(filters, source);
        ResultSet narrowed = search.refresh();
        assertTrue(narrowed.size() < listed.size(), "the chart narrows the listing");
        Base without = TimelineAggregator.base(sessions, search, filters);
        assertEquals(ids(source, new IPEDSearcher(source, jpg).multiSearch()), docsOf(without),
                "the listing without the filter of the chart");
        Counts counts = aggregator.count(without, Request.of(TimePeriodUnit.MONTH, UTC, PT_BR, null), null);
        assertEquals(all.byEvent(), counts.byEvent(), "the chart counts what it counted before its own filter");
        TimelineOracle.Values values = TimelineOracle.Values.of(source.getLeafReader(), docsOf(without));
        assertSameCounts(values.counts(TimePeriodUnit.MONTH, UTC, SUNDAY, Long.MIN_VALUE, Long.MAX_VALUE),
                counts.byEvent(), "month UTC over the jpg items");
    }

    private static BitSet ids(IPEDMultiSource source, MultiSearchResult result) {
        BitSet ids = new BitSet();
        for (int i = 0; i < result.getLength(); i++) {
            ids.set(source.getLuceneId(result.getItem(i)));
        }
        return ids;
    }

    /**
     * (4) Counting writes nothing: the files of the case folder and the
     * {@code timecache} of the user's folder are as they were (DS-07(g)).
     */
    @Test
    void onTheCaseCountingWritesNothing() throws Exception {
        openCase();
        Path caseDir = Path.of(System.getProperty("case.dir"));
        Path userCache = Path.of(System.getProperty("user.home"), ".iped", "timecache");
        Map<String, String> caseBefore = listing(caseDir.resolve("iped"));
        Map<String, String> userBefore = listing(userCache);
        Base base = listedBase();
        for (TimePeriodUnit unit : TimePeriodUnit.values()) {
            Window window = unit.isWindowed() ? Window.around(at("2020-01-01T00:00:00Z"), at("2020-01-01T03:00:00Z"))
                    : null;
            aggregator.count(base, Request.of(unit, UTC, PT_BR, window), null);
        }
        assertEquals(caseBefore, listing(caseDir.resolve("iped")), "no file of the case changed");
        assertEquals(userBefore, listing(userCache), "nothing written to ~/.iped/timecache");
        assertEquals(caseBefore.keySet().stream().anyMatch(path -> path.contains("timecache")),
                listing(caseDir.resolve("iped")).keySet().stream().anyMatch(path -> path.contains("timecache")));
        System.out.println("T140 counting every scale wrote nothing: " + caseBefore.size()
                + " files of the case unchanged");
    }

    // ------------------------------------------------------------------
    // the split by bookmark (task T100)

    /** The bookmarks of the split legs: two that share items and one without items. */
    private static final String SPLIT_A = "T100 split A";
    private static final String SPLIT_B = "T100 split B";
    private static final String SPLIT_EMPTY = "T100 split empty";

    /** Without bookmarks a split has no subplot; the legend of one count is its events. */
    @Test
    void aSplitOfNoBookmarkHasNoSubplotAndTheLegendOfOneCountIsItsEvents() throws IOException {
        try (Memory memory = new Memory(handMade())) {
            Request days = Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null);
            assertTrue(memory.aggregator.count(memory.all(), days, List.of(), null).isEmpty());
            Counts whole = memory.aggregator.count(memory.all(), days, null);
            assertNull(whole.bookmark(), "the counts of the whole base name no bookmark");
            assertEquals(whole.events(), TimelineAggregator.legendEvents(List.of(whole)));
        }
    }

    /**
     * (5) Task T100 on the copy of the case: with bookmarks made by the test,
     * each subplot counts the items of the base in its bookmark, equal to the
     * oracle in every scale and zone and to the legacy rule in a zone of fixed
     * offset, also with the listing narrowed by a filter of another slot and
     * with the chart's own filter on top; the items of its bars are those of
     * its bookmark; the legend lists the events of every subplot once.
     */
    @Test
    void onTheCaseEachBookmarkCountsItsItemsOfTheBaseAsTheLegacyRule() throws Exception {
        openCase();
        IPEDMultiSource source = sessions.getSession().getSource();
        for (String name : List.of(SPLIT_A, SPLIT_B, SPLIT_EMPTY)) {
            assumeTrue(!bookmarks.getBookmarkNames().contains(name), "the copy has no bookmark " + name);
        }
        Base all = listedBase();
        MultiSearchResult listed = all.result();
        // A: every 7th item of the first 140,000; B: every 5th of the next 140,000 from 70,000, so
        // the items of 70,000 to 140,000 that are a multiple of 35 are in both
        List<iped.rcp.api.ItemId> a = new ArrayList<>();
        List<iped.rcp.api.ItemId> b = new ArrayList<>();
        for (int i = 0; i < Math.min(listed.getLength(), 210_000); i++) {
            IItemId item = listed.getItem(i);
            if (i < 140_000 && i % 7 == 0) {
                a.add(new iped.rcp.api.ItemId(item.getSourceId(), item.getId()));
            }
            if (i >= 70_000 && i % 5 == 0) {
                b.add(new iped.rcp.api.ItemId(item.getSourceId(), item.getId()));
            }
        }
        assumeTrue(!a.isEmpty() && !b.isEmpty(), "the copy lists enough items");
        List<String> names = List.of(SPLIT_A, SPLIT_B, SPLIT_EMPTY);
        try {
            bookmarks.addToBookmark(SPLIT_A, a);
            bookmarks.addToBookmark(SPLIT_B, b);
            bookmarks.createBookmark(SPLIT_EMPTY);

            // the whole listing
            List<Counts> days = aggregator.count(all, Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null), names, null);
            assertEquals(names, days.stream().map(Counts::bookmark).toList(), "one subplot per bookmark, in order");
            assertTrue(days.get(2).isEmpty(), "a bookmark without items: an empty subplot");
            assertEquals(0, days.get(2).items());
            Map<String, BitSet> legacyDocs = new LinkedHashMap<>();
            for (String name : names) {
                legacyDocs.put(name, legacyItemsOf(source, listed, name));
            }
            assertEquals(a.size(), legacyDocs.get(SPLIT_A).cardinality(), "the items put in the bookmark");
            BitSet both = (BitSet) legacyDocs.get(SPLIT_A).clone();
            both.and(legacyDocs.get(SPLIT_B));
            assertFalse(both.isEmpty(), "the two bookmarks share items");
            for (int k = 0; k < names.size(); k++) {
                assertEquals(legacyDocs.get(names.get(k)).cardinality(), days.get(k).items(),
                        "the items of the base in " + names.get(k));
            }
            Counts whole = aggregator.count(all, Request.of(TimePeriodUnit.DAY, UTC, PT_BR, null), null);
            List<String> legend = TimelineAggregator.legendEvents(days);
            assertEquals(whole.events().stream().filter(e -> days.stream().anyMatch(c -> c.events().contains(e)))
                    .toList(), legend, "the legend: the events of every subplot once, in the order of the case");
            assertSplitEqualsTheOracle(all, names, legacyDocs, days, "the whole listing");
            assertSplitEqualsTheLegacy(all, names, legacyDocs, days);

            // the items of the bars of a subplot are those of its bookmark
            Request month = Request.of(TimePeriodUnit.MONTH, UTC, PT_BR, null);
            BitSet everyBar = aggregator.items(all, month, (p, e) -> true, null);
            for (String name : names) {
                BitSet expected = (BitSet) everyBar.clone();
                expected.and(legacyDocs.get(name));
                assertEquals(expected, aggregator.items(all, month, (p, e) -> true, List.of(name), null),
                        "the items of the bars of " + name);
            }
            BitSet union = (BitSet) legacyDocs.get(SPLIT_A).clone();
            union.or(legacyDocs.get(SPLIT_B));
            union.and(everyBar);
            assertEquals(union, aggregator.items(all, month, (p, e) -> true, List.of(SPLIT_A, SPLIT_B), null),
                    "the bars of two subplots: the items of either bookmark");

            // a filter of another slot narrows the base of every subplot
            Query half = new QueryBuilder(source).getQuery("type:jpg OR type:png OR type:gif OR type:html");
            filters.setQueryFilter(FilterStateService.CATEGORIES, half, "T100 narrowed");
            ResultSet narrowed = search.refresh();
            assertTrue(narrowed.size() < listed.getLength(), "the filter narrows the listing");
            Base narrowedBase = TimelineAggregator.base(sessions, search, filters);
            Map<String, BitSet> narrowedDocs = new LinkedHashMap<>();
            for (String name : names) {
                narrowedDocs.put(name, legacyItemsOf(source, narrowedBase.result(), name));
            }
            List<Counts> narrowedSplit = aggregator.count(narrowedBase,
                    Request.of(TimePeriodUnit.MONTH, UTC, PT_BR, null), names, null);
            assertSplitEqualsTheOracle(narrowedBase, names, narrowedDocs, narrowedSplit, "the narrowed listing");

            // the chart's own filter on top: the subplots count what they counted before it
            Counts narrowedMonths = aggregator.count(narrowedBase, Request.of(TimePeriodUnit.MONTH, UTC, PT_BR, null),
                    null);
            assumeTrue(!narrowedMonths.isEmpty(), "the narrowed items have time stamps");
            TimelineState state = new TimelineState(UTC, PT_BR);
            long oldest = narrowedMonths.periodStart(0);
            state.addInterval(
                    Interval.of(oldest, PeriodMath.of(TimePeriodUnit.MONTH, UTC, PT_BR).lastMillisecond(oldest)));
            state.setApplyFilters(true);
            state.publish(filters, source);
            ResultSet charted = search.refresh();
            assertTrue(charted.size() < narrowed.size(), "the chart narrows the listing");
            Base without = TimelineAggregator.base(sessions, search, filters);
            List<Counts> withoutSplit = aggregator.count(without, Request.of(TimePeriodUnit.MONTH, UTC, PT_BR, null),
                    names, null);
            for (int k = 0; k < names.size(); k++) {
                assertEquals(narrowedSplit.get(k).byEvent(), withoutSplit.get(k).byEvent(),
                        names.get(k) + ": the chart's own filter is left out of the base of the subplot");
            }
            for (int k = 0; k < names.size(); k++) {
                System.out.println("T100 subplot of " + names.get(k) + ": " + days.get(k).items() + " items of the listing ("
                        + days.get(k).periodCount() + " days, " + days.get(k).events().size() + " events), "
                        + narrowedSplit.get(k).items() + " of the narrowed listing; equal to the oracle and the legacy");
            }
        } finally {
            filters.clearAll();
            for (String name : names) {
                if (bookmarks.getBookmarkNames().contains(name)) {
                    bookmarks.deleteBookmark(name);
                }
            }
        }
    }

    /**
     * The lucene ids of the items of {@code result} in the bookmark
     * {@code name} by the legacy rule (task T100): the engine's unions of the
     * bookmark, {@code MultiBitmapBookmarks.getBookmarksUnions({name})}, and
     * the membership test of the legacy {@code FilterManager.applyFilter}
     * ({@code resultBitSet[sourceId].contains(id)}), which filters the search
     * of the dataset of a subplot ({@code CaseSearcherFilter.addBitmapFilter}).
     */
    private static BitSet legacyItemsOf(IPEDMultiSource source, MultiSearchResult result, String name) {
        RoaringBitmap[] unions = ((MultiBitmapBookmarks) source.getMultiBookmarks()).getBookmarksUnions(Set.of(name));
        BitSet docs = new BitSet();
        for (int i = 0; i < result.getLength(); i++) {
            IItemId item = result.getItem(i);
            if (unions[item.getSourceId()].contains(item.getId())) {
                docs.set(source.getLuceneId(item));
            }
        }
        return docs;
    }

    /**
     * Every scale in UTC, America/Sao_Paulo and Europe/Berlin: each subplot of
     * the split equals the brute-force oracle over the items of its bookmark,
     * Minute and Second in the window of the busiest period of the bookmark in
     * {@code counted}, a count of the split in UTC.
     */
    private static void assertSplitEqualsTheOracle(Base base, List<String> names, Map<String, BitSet> docs,
            List<Counts> counted, String what) throws IOException {
        LeafReader reader = base.basis().source().getLeafReader();
        for (int k = 0; k < names.size(); k++) {
            String name = names.get(k);
            TimelineOracle.Values values = TimelineOracle.Values.of(reader, docs.get(name));
            Counts busy = counted.get(k);
            long busiest = busy.isEmpty() ? at("2020-01-01T00:00:00Z") : busiestDay(busy);
            Window window = Window.around(busiest, busiest + DAY - 1);
            for (ZoneId zone : ZONES) {
                for (TimePeriodUnit unit : TimePeriodUnit.values()) {
                    Window w = unit.isWindowed() ? window : null;
                    Counts counts = aggregator.count(base, Request.of(unit, zone, PT_BR, w), List.of(name), null)
                            .get(0);
                    assertEquals(name, counts.bookmark());
                    Map<String, Map<Long, Integer>> expected = values.counts(unit, zone, SUNDAY,
                            w == null ? Long.MIN_VALUE : w.first(), w == null ? Long.MAX_VALUE : w.last());
                    assertSameCounts(expected, counts.byEvent(), what + ": " + name + " " + unit + " " + zone);
                }
            }
        }
    }

    /**
     * In UTC and Etc/GMT+3 (fixed offsets, DS-07(a)), each subplot equals the
     * legacy math over the items of its bookmark, in a child JVM in that zone
     * ({@link LegacyChild}), for the periods of 1900 to 9999; Minute and Second
     * in the window of the busiest day of the first bookmark with items.
     */
    private static void assertSplitEqualsTheLegacy(Base base, List<String> names, Map<String, BitSet> docs,
            List<Counts> days) throws Exception {
        Counts first = days.stream().filter(c -> !c.isEmpty()).findFirst().orElseThrow();
        long busiest = busiestDay(first);
        Window window = Window.around(busiest, busiest + DAY - 1);
        Path work = Files.createTempDirectory("iped-rcp-t100-legacy-");
        try {
            Path index = Path.of(System.getProperty("case.dir"), "iped", "index");
            for (ZoneId zone : List.of(UTC, WEST_OF_UTC)) {
                List<String> args = new ArrayList<>(List.of(index.toString(), Long.toString(window.first() - DAY),
                        Long.toString(window.last() + DAY)));
                Map<String, Path> outs = new LinkedHashMap<>();
                for (int k = 0; k < names.size(); k++) {
                    Path docsFile = work.resolve("docs-" + k + ".bin");
                    writeDocs(docs.get(names.get(k)), docsFile);
                    Path out = work.resolve("legacy-" + k + "-" + zone.getId().replace('/', '_') + ".tsv");
                    args.add(docsFile.toString());
                    args.add(out.toString());
                    outs.put(names.get(k), out);
                }
                List<String> lines = ChildJvm.run(LegacyChild.class, CHILD_TIMEOUT, Map.of(),
                        List.of("-Duser.timezone=" + zone.getId(), "-Duser.language=pt", "-Duser.country=BR"),
                        args.toArray(new String[0]));
                lines.stream().filter(line -> line.startsWith(LegacyChild.LINE)).forEach(System.out::println);
                long[] years = { java1900(zone), java10000(zone) };
                for (String name : names) {
                    Map<TimePeriodUnit, Map<String, Map<Long, Integer>>> legacy = readLegacy(outs.get(name));
                    int equal = 0;
                    for (TimePeriodUnit unit : TimePeriodUnit.values()) {
                        Window w = unit.isWindowed() ? window : null;
                        Counts counts = aggregator.count(base, Request.of(unit, zone, PT_BR, w), List.of(name), null)
                                .get(0);
                        PeriodMath math = PeriodMath.of(unit, zone, PT_BR);
                        long firstPeriod = w == null ? years[0] : Math.max(years[0], math.floor(w.first()));
                        long lastPeriod = w == null ? years[1] - 1 : Math.min(years[1] - 1, w.last());
                        Map<String, Map<Long, Integer>> ours = restricted(counts.byEvent(), firstPeriod, lastPeriod);
                        Map<String, Map<Long, Integer>> theirs = restricted(legacy.getOrDefault(unit, Map.of()),
                                firstPeriod, lastPeriod);
                        assertSameCounts(theirs, ours, "legacy " + name + " " + unit + " " + zone);
                        equal += count(ours);
                    }
                    System.out.println("T100 subplot of " + name + " in " + zone + ": " + equal
                            + " counts of the 8 scales equal to the legacy rule");
                }
            }
        } finally {
            deleteTree(work);
        }
    }

    /** The files under {@code root}: their relative path and their size and time; empty when absent. */
    private static Map<String, String> listing(Path root) throws IOException {
        Map<String, String> files = new TreeMap<>();
        if (!Files.isDirectory(root)) {
            return files;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                if (attributes.isRegularFile()) {
                    files.put(root.relativize(path).toString(),
                            attributes.size() + " " + attributes.lastModifiedTime().toMillis());
                }
            }
        }
        return files;
    }

    private static void writeDocs(BitSet docs, Path file) throws IOException {
        try (OutputStream out = Files.newOutputStream(file);
                DataOutputStream data = new DataOutputStream(new java.io.BufferedOutputStream(out))) {
            data.writeInt(docs.cardinality());
            for (int doc = docs.nextSetBit(0); doc >= 0; doc = docs.nextSetBit(doc + 1)) {
                data.writeInt(doc);
            }
        }
    }

    private static BitSet readDocs(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file);
                DataInputStream data = new DataInputStream(new java.io.BufferedInputStream(in))) {
            int size = data.readInt();
            BitSet docs = new BitSet();
            for (int i = 0; i < size; i++) {
                docs.set(data.readInt());
            }
            return docs;
        }
    }

    private static Map<TimePeriodUnit, Map<String, Map<Long, Integer>>> readLegacy(Path file) throws IOException {
        Map<TimePeriodUnit, Map<String, Map<Long, Integer>>> counts = new LinkedHashMap<>();
        try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = line.split("\t");
                counts.computeIfAbsent(TimePeriodUnit.ofLegacyName(parts[0]), key -> new TreeMap<>())
                        .computeIfAbsent(parts[2], key -> new TreeMap<>())
                        .put(Long.parseLong(parts[1]), Integer.parseInt(parts[3]));
            }
        }
        return counts;
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /**
     * The Swing oracle, in a JVM set to the zone of the chart: the legacy math
     * over the doc values of the copy (DS-07, detail (3): "aplica aos doc
     * values a matemática legada"). For each legacy scale, each time event and
     * each item of the base, each value of the field of the event goes through
     * {@code iped.app.timelinegraph.DateUtil.ISO8601DateParse} (the time cache,
     * {@code EventTimestampCache.java:68-118}) and the JFreeChart period of the
     * legacy axis ({@code IpedDateAxis.getDateOnConfiguredTimePeriod}, its
     * calendar in the zone of the JVM); an item counts once per period and
     * event, as the bitmap of the cache ANDed with the result
     * ({@code IpedTimelineDataset.java:247-266}). The values outside 1900 to
     * 9999, which the legacy chart cannot draw, are left out. The windowed
     * scales write the periods of the window given only.
     *
     * <p>
     * Arguments: the index folder of the case, the first and last instant of
     * the window, then pairs of the file of the items of a base and its output
     * file — the base of the whole chart (task T140), or the items of the base
     * in a bookmark, the dataset of a subplot (task T100) —, all read by one
     * JVM.
     */
    static final class LegacyChild {

        static final String LINE = "T140-LEGACY ";

        public static void main(String[] args) throws Exception {
            Path index = Path.of(args[0]);
            long windowFirst = Long.parseLong(args[1]);
            long windowLast = Long.parseLong(args[2]);
            try (FSDirectory directory = FSDirectory.open(index);
                    DirectoryReader reader = DirectoryReader.open(directory)) {
                LeafReader leaf = SlowCompositeReaderWrapper.wrap(reader);
                for (int pair = 3; pair + 1 < args.length; pair += 2) {
                    write(leaf, readDocs(Path.of(args[pair])), Path.of(args[pair + 1]), windowFirst, windowLast);
                }
            }
        }

        /** The legacy counts of the items {@code docs} of {@code leaf}, in {@code out}. */
        private static void write(LeafReader leaf, BitSet docs, Path out, long windowFirst, long windowLast)
                throws IOException {
            TimeZone zone = TimeZone.getDefault();
            Calendar calendar = Calendar.getInstance(zone);
            List<Class<? extends TimePeriod>> classes = List.of(Year.class, Quarter.class, Month.class, Week.class,
                    Day.class, Hour.class, iped.jfextensions.model.Minute.class, Second.class);
            int skipped = 0;
            try (BufferedWriter writer = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
                Map<String, String> events = TimelineOracle.eventFields(leaf);
                for (Class<? extends TimePeriod> type : classes) {
                    String name = type.getSimpleName();
                    boolean windowed = name.equals("Minute") || name.equals("Second");
                    for (Map.Entry<String, String> event : events.entrySet()) {
                        String field = event.getValue();
                        SortedDocValues sorted = leaf.getSortedDocValues(field);
                        SortedSetDocValues set = sorted == null ? leaf.getSortedSetDocValues(field) : null;
                        // the legacy period of each value (ord) of the field, worked out once
                        Map<Long, Long> periodOfOrd = new java.util.HashMap<>();
                        Map<Long, Integer> perPeriod = new TreeMap<>();
                        List<Long> periodsOfItem = new ArrayList<>();
                        for (int doc = docs.nextSetBit(0); doc >= 0; doc = docs.nextSetBit(doc + 1)) {
                            List<Long> ords = new ArrayList<>();
                            if (sorted != null) {
                                if (sorted.advanceExact(doc)) {
                                    ords.add((long) sorted.ordValue());
                                }
                            } else if (set != null && set.advanceExact(doc)) {
                                for (long ord = set.nextOrd(); ord != SortedSetDocValues.NO_MORE_ORDS; ord = set
                                        .nextOrd()) {
                                    ords.add(ord);
                                }
                            }
                            periodsOfItem.clear();
                            for (long ord : ords) {
                                Long period = periodOfOrd.get(ord);
                                if (period == null) {
                                    BytesRef value = sorted != null ? sorted.lookupOrd((int) ord) : set.lookupOrd(ord);
                                    period = legacyPeriod(type, value, calendar, windowed, windowFirst, windowLast);
                                    periodOfOrd.put(ord, period);
                                    if (period == SKIPPED) {
                                        skipped++;
                                    }
                                }
                                // a period before 1970 is negative: only the two marks are not periods
                                if (period != SKIPPED && period != OUT_OF_WINDOW && !periodsOfItem.contains(period)) {
                                    periodsOfItem.add(period);
                                }
                            }
                            // an item counts once in each period of the event, as the bitmaps of the cache
                            for (long period : periodsOfItem) {
                                perPeriod.merge(period, 1, Integer::sum);
                            }
                        }
                        for (Map.Entry<Long, Integer> entry : perPeriod.entrySet()) {
                            writer.write(name + "\t" + entry.getKey() + "\t" + event.getKey() + "\t" + entry.getValue());
                            writer.newLine();
                        }
                    }
                }
            }
            System.out.println(LINE + out.getFileName() + ": zone " + zone.getID() + ", raw offset "
                    + zone.getRawOffset() + " ms, " + docs.cardinality() + " items, " + skipped
                    + " distinct values (per scale) outside 1900..9999 or not dates left out");
        }

        /** A value the legacy chart does not draw (see {@link #legacyPeriod}). */
        static final long SKIPPED = Long.MIN_VALUE;

        /** A value outside the window of a windowed scale. */
        static final long OUT_OF_WINDOW = Long.MIN_VALUE + 1;

        /**
         * The start of the legacy period of {@code value}; {@link #SKIPPED} for
         * a value the legacy chart does not draw (not 20 bytes of a date of
         * 1900 to 9999, or a period JFreeChart refuses), {@link #OUT_OF_WINDOW}
         * for one outside the window of a windowed scale.
         */
        private static long legacyPeriod(Class<? extends TimePeriod> type, BytesRef value, Calendar calendar,
                boolean windowed, long windowFirst, long windowLast) {
            if (value.length != 20) {
                return SKIPPED;
            }
            byte[] bytes = new byte[value.length];
            System.arraycopy(value.bytes, value.offset, bytes, 0, value.length);
            String text = new String(bytes, StandardCharsets.US_ASCII);
            int year;
            try {
                year = Integer.parseInt(text.substring(0, 4));
            } catch (NumberFormatException e) {
                return SKIPPED;
            }
            if (year < 1900 || year > 9999) {
                return SKIPPED;
            }
            Date date = iped.app.timelinegraph.DateUtil.ISO8601DateParse(type, bytes);
            if (date == null) {
                return SKIPPED;
            }
            if (windowed && (date.getTime() < windowFirst || date.getTime() > windowLast)) {
                return OUT_OF_WINDOW;
            }
            Calendar cal = (Calendar) calendar.clone();
            try {
                RegularTimePeriod period;
                if (type == Day.class) {
                    period = new Day(date, cal);
                } else if (type == Hour.class) {
                    period = new Hour(date, cal);
                } else if (type == Year.class) {
                    period = new Year(date, cal);
                } else if (type == Quarter.class) {
                    period = new Quarter(date, cal);
                } else if (type == Month.class) {
                    period = new Month(date, cal);
                } else if (type == Week.class) {
                    period = new Week(date, cal);
                } else if (type == iped.jfextensions.model.Minute.class) {
                    period = new iped.jfextensions.model.Minute(date, cal);
                } else {
                    period = new Second(date, cal);
                }
                return period.getFirstMillisecond();
            } catch (IllegalArgumentException e) {
                // a period of JFreeChart outside 1900..9999 (SerialDate)
                return SKIPPED;
            }
        }
    }
}
