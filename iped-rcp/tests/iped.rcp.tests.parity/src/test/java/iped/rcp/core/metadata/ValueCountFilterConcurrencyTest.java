package iped.rcp.core.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.SortedNumericDocValuesField;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;
import iped.rcp.core.session.InMemoryCase;
import iped.search.IMultiSearchResult;

/**
 * Task T223 (inventory MD-03; finding (d) of step 5 of lane B of wave 4): two
 * listings that apply the same facet filter at once list the rows the filter
 * lists alone, without an exception, in either order of their ends. The
 * listings of the RCP overlap since task T194 (the newer one stays listed),
 * and the legacy UI, one listing at a time behind its modal window (DV-67),
 * never ran {@code MetadataSearch.getIdsWithOrd} twice at once: the port
 * reloaded the doc values in fields of the aggregator at each call, so a
 * listing read the iterators of the other one. Now each call reads doc values
 * of its own ({@link MetadataAggregator}).
 *
 * <p>
 * Over an in-memory index of two segments ({@link InMemoryCase}), one leg per
 * branch of {@link MetadataAggregator#getIdsWithOrd}: a text of one value, the
 * texts of several values, a number in linear and in logarithmic ranges,
 * several numbers in linear ranges, a number and several numbers without
 * ranges (the positions among the values of the result, read in two passes),
 * and the rows of the timeline view, kept by their own event (the cache of
 * the ords of the event groups). Each leg counts the values of its field,
 * filters by two of them alone, then:
 * <ul>
 * <li>two threads start at a barrier and apply the same
 * {@link ValueCountFilter}, each to its own result, held halfway until both
 * have read half of their rows; one is let go and ends, then the other, in
 * both orders: each lists the rows of the filter alone;</li>
 * <li>the same with a count of the same field by the same aggregator (the
 * count of the facet panel) in the place of the second listing: the listing
 * lists the rows of the filter alone, the count gives the values of the first
 * count, and the filter lists the same rows again afterwards;</li>
 * <li>rounds of two threads at a barrier applying the filter at once, without
 * holding: the same rows in every round.</li>
 * </ul>
 */
class ValueCountFilterConcurrencyTest {

    private static final String SORTED = "t223:sorted";
    private static final String SORTED_SET = "t223:sortedSet";
    private static final String NUMBER = "t223:number";
    private static final String NUMBERS = "t223:numbers";

    /** Documents of the index, one item each; the first half is a segment of its own. */
    private static final int DOCS = 600;

    /** Free rounds of two threads per leg. */
    private static final int ROUNDS = 20;

    private static final long TIMEOUT_SECONDS = 60;

    private static Directory directory;
    private static DirectoryReader reader;
    private static IPEDMultiSource source;

    private ExecutorService threads;

    /** A branch of {@code getIdsWithOrd}: the field counted and filtered, the scale and the rows. */
    enum Branch {
        TEXT(SORTED, FacetScale.LINEAR, false),
        TEXTS(SORTED_SET, FacetScale.LINEAR, false),
        NUMBER_LINEAR(NUMBER, FacetScale.LINEAR, false),
        NUMBER_LOG(NUMBER, FacetScale.LOG, false),
        NUMBERS_LINEAR(NUMBERS, FacetScale.LINEAR, false),
        NUMBER_NO_RANGES(NUMBER, FacetScale.NO_RANGES, false),
        NUMBERS_NO_RANGES(NUMBERS, FacetScale.NO_RANGES, false),
        TIMELINE_EVENTS(BasicProps.TIME_EVENT, FacetScale.LINEAR, true);

        final String field;
        final FacetScale scale;
        final boolean timelineRows;

        Branch(String field, FacetScale scale, boolean timelineRows) {
            this.field = field;
            this.scale = scale;
            this.timelineRows = timelineRows;
        }
    }

    @BeforeAll
    static void index() throws IOException {
        // the numeric fields of the index, as the metadata types of a case declare them
        MetadataUtil.setMetadataType(NUMBER, Long.class);
        MetadataUtil.setMetadataType(NUMBERS, Long.class);
        directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            for (int doc = 0; doc < DOCS; doc++) {
                writer.addDocument(document(doc));
                if (doc == DOCS / 2) {
                    // a second segment, as a commit of the processing adds one
                    writer.commit();
                }
            }
            writer.commit();
        }
        reader = DirectoryReader.open(directory);
        source = InMemoryCase.of(reader);
    }

    @AfterAll
    static void close() throws IOException {
        if (reader != null) {
            reader.close();
        }
        if (directory != null) {
            directory.close();
        }
    }

    @BeforeEach
    void startThreads() {
        threads = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopThreads() throws InterruptedException {
        threads.shutdownNow();
        assertTrue(threads.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the threads of the test ended");
    }

    /**
     * Item {@code doc}: a text and two texts (but every ninth item, which has
     * none), a number and two numbers (but every tenth item), and one to three
     * time stamps of the events created, modified and accessed, some sharing a
     * time stamp. The items without a field make its doc values sparse, read
     * forward only, as the doc values of a case are.
     */
    private static Document document(int doc) {
        Document document = new Document();
        if (doc % 9 != 0) {
            document.add(new SortedDocValuesField(SORTED, new BytesRef("value " + (doc % 7))));
            document.add(new SortedSetDocValuesField(SORTED_SET, new BytesRef("a" + (doc % 5))));
            document.add(new SortedSetDocValuesField(SORTED_SET, new BytesRef("b" + (doc % 3))));
        }
        if (doc % 10 != 0) {
            document.add(new NumericDocValuesField(NUMBER, (doc * 37L) % 1000 - 100));
            document.add(new SortedNumericDocValuesField(NUMBERS, doc % 50));
            document.add(new SortedNumericDocValuesField(NUMBERS, (doc * 7L) % 500));
        }
        List<String> stamps = new ArrayList<>();
        String created = String.format("2020-01-%02dT00:00:00Z", doc % 28 + 1);
        stamps.add(created);
        stamps.add("Created");
        if (doc % 2 == 0) {
            stamps.add(created);
            stamps.add("Modified");
        }
        if (doc % 3 != 0) {
            stamps.add(String.format("2021-%02d-01T00:00:00Z", doc % 12 + 1));
            stamps.add("Accessed");
        }
        if (doc % 4 == 0) {
            stamps.add(String.format("2022-%02d-15T00:00:00Z", doc % 12 + 1));
            stamps.add("Modified");
        }
        InMemoryCase.addTimeline(document, stamps.toArray(String[]::new));
        return document;
    }

    /**
     * Two listings with the same facet filter at once, held halfway, end in
     * both orders: each lists the rows of the filter alone, without an
     * exception.
     */
    @ParameterizedTest
    @EnumSource(Branch.class)
    void twoListingsWithTheSameFacetFilterListTheRowsOfTheFilterAlone(Branch branch) throws Exception {
        Leg leg = leg(branch);
        for (boolean olderEndsFirst : new boolean[] { true, false }) {
            HeldResult older = new HeldResult(leg.rows());
            HeldResult newer = new HeldResult(leg.rows());
            CyclicBarrier start = new CyclicBarrier(2);
            Future<IMultiSearchResult> first = threads.submit(atBarrier(start, () -> leg.filter().filterResult(older)));
            Future<IMultiSearchResult> second = threads.submit(atBarrier(start, () -> leg.filter().filterResult(newer)));
            older.awaitReached(first);
            newer.awaitReached(second);
            String order = branch + (olderEndsFirst ? ", the older listing ending first" : ", the newer listing ending first");
            if (olderEndsFirst) {
                older.release();
                assertEquals(leg.alone(), rows(get(first)), order + ": the older listing");
                newer.release();
                assertEquals(leg.alone(), rows(get(second)), order + ": the newer listing");
            } else {
                newer.release();
                assertEquals(leg.alone(), rows(get(second)), order + ": the newer listing");
                older.release();
                assertEquals(leg.alone(), rows(get(first)), order + ": the older listing");
            }
        }
    }

    /**
     * A count of the same field by the same aggregator (the count of the
     * facet panel) beside a listing with its filter, both held halfway, in
     * both orders of their ends: the listing lists the rows of the filter
     * alone, the count gives the values of the first count, and the filter
     * lists the same rows afterwards (the count published the same bins).
     */
    @ParameterizedTest
    @EnumSource(Branch.class)
    void aCountBesideAListingOfTheSameAggregatorChangesNeither(Branch branch) throws Exception {
        Leg leg = leg(branch);
        for (boolean listingEndsFirst : new boolean[] { true, false }) {
            HeldResult listed = new HeldResult(leg.rows());
            HeldResult counted = new HeldResult(leg.rows());
            CyclicBarrier start = new CyclicBarrier(2);
            Future<IMultiSearchResult> listing = threads.submit(atBarrier(start, () -> leg.filter().filterResult(listed)));
            Future<List<ValueCount>> count = threads
                    .submit(atBarrier(start, () -> leg.aggregator().countValues(branch.field, counted)));
            listed.awaitReached(listing);
            counted.awaitReached(count);
            String order = branch + (listingEndsFirst ? ", the listing ending first" : ", the count ending first");
            if (listingEndsFirst) {
                listed.release();
                assertEquals(leg.alone(), rows(get(listing)), order + ": the listing");
                counted.release();
                assertEquals(leg.counts(), texts(get(count)), order + ": the count");
            } else {
                counted.release();
                assertEquals(leg.counts(), texts(get(count)), order + ": the count");
                listed.release();
                assertEquals(leg.alone(), rows(get(listing)), order + ": the listing");
            }
            assertEquals(leg.alone(), rows(leg.filter().filterResult(copy(leg.rows()))),
                    order + ": the filter after the count");
        }
    }

    /** Rounds of two listings at a barrier, without holding: the rows of the filter alone in each. */
    @ParameterizedTest
    @EnumSource(Branch.class)
    void listingsAtOnceListTheRowsOfTheFilterAloneInEveryRound(Branch branch) throws Exception {
        Leg leg = leg(branch);
        for (int round = 0; round < ROUNDS; round++) {
            CyclicBarrier start = new CyclicBarrier(2);
            Future<IMultiSearchResult> first = threads
                    .submit(atBarrier(start, () -> leg.filter().filterResult(copy(leg.rows()))));
            Future<IMultiSearchResult> second = threads
                    .submit(atBarrier(start, () -> leg.filter().filterResult(copy(leg.rows()))));
            assertEquals(leg.alone(), rows(get(first)), branch + ", round " + round + ": the first listing");
            assertEquals(leg.alone(), rows(get(second)), branch + ", round " + round + ": the second listing");
        }
    }

    /**
     * What a leg filters: the rows (the items, or the rows of the timeline
     * view), the aggregator that counted them, the texts of its count, the
     * filter of two counted values and the rows it lists alone.
     */
    private record Leg(MultiSearchResult rows, MetadataAggregator aggregator, List<String> counts,
            ValueCountFilter filter, List<String> alone) {
    }

    private static Leg leg(Branch branch) throws IOException {
        MultiSearchResult rows = allItems();
        if (branch.timelineRows) {
            rows = new TimelineResults(source).expandTimestamps(rows);
            assertTrue(rows.getLength() > DOCS, "the timeline view lists a row per time stamp");
        }
        MetadataAggregator aggregator = new MetadataAggregator(source);
        branch.scale.applyTo(aggregator);
        List<ValueCount> counted = aggregator.countValues(branch.field, copy(rows));
        assertTrue(counted.size() >= 3, branch + ": the count needs three values or more, got " + counted.size());
        // the first and the last value counted
        List<ValueCount> chosen = List.of(counted.get(0), counted.get(counted.size() - 1));
        ValueCountFilter filter = ValueCountFilter.of(aggregator, branch.field, chosen, null);
        List<String> alone = rows(filter.filterResult(copy(rows)));
        assertTrue(!alone.isEmpty() && alone.size() < rows.getLength(),
                branch + ": the filter keeps some rows, not all: " + alone.size() + " of " + rows.getLength());
        assertEquals(alone, rows(filter.filterResult(copy(rows))), branch + ": the filter alone lists the same rows");
        return new Leg(rows, aggregator, texts(counted), filter, alone);
    }

    /** Every item of the index, in the order of the documents, with distinct scores. */
    private static MultiSearchResult allItems() {
        IItemId[] ids = new IItemId[DOCS];
        float[] scores = new float[DOCS];
        for (int doc = 0; doc < DOCS; doc++) {
            ids[doc] = new ItemId(0, doc);
            scores[doc] = doc + 1;
        }
        return new MultiSearchResult(ids, scores);
    }

    private static MultiSearchResult copy(MultiSearchResult rows) {
        return new MultiSearchResult(ids(rows), scores(rows));
    }

    private static IItemId[] ids(MultiSearchResult rows) {
        IItemId[] ids = new IItemId[rows.getLength()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = rows.getItem(i);
        }
        return ids;
    }

    private static float[] scores(MultiSearchResult rows) {
        float[] scores = new float[rows.getLength()];
        for (int i = 0; i < scores.length; i++) {
            scores[i] = rows.getScore(i);
        }
        return scores;
    }

    /** The rows of a result: the item, the time stamp and event of a row of the timeline view, the score. */
    private static List<String> rows(IMultiSearchResult result) {
        List<String> rows = new ArrayList<>(result.getLength());
        for (int i = 0; i < result.getLength(); i++) {
            IItemId item = result.getItem(i);
            String row = item.getSourceId() + "/" + item.getId();
            if (item instanceof TimeItemId time) {
                row += " at " + time.getTimeStampOrd() + " of " + time.getTimeEventOrd();
            }
            rows.add(row + " score " + result.getScore(i));
        }
        return rows;
    }

    /** The values of a count with their counts and ords. */
    private static List<String> texts(List<ValueCount> counted) {
        List<String> texts = new ArrayList<>(counted.size());
        for (ValueCount value : counted) {
            texts.add(value.getOrd() + " " + value);
        }
        return texts;
    }

    private static <T> Callable<T> atBarrier(CyclicBarrier start, Callable<T> task) {
        return () -> {
            start.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return task.call();
        };
    }

    private static <T> T get(Future<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static void await(CountDownLatch latch, String what) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError(what + " did not happen in " + TIMEOUT_SECONDS + " s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(what + ": interrupted", e);
        }
    }

    /**
     * The rows of a result read through an iterator that holds the reader at
     * the row halfway, the first time it gets there, until the test lets it
     * go: the reader has loaded its doc values and read half of the rows.
     */
    private static final class HeldResult extends MultiSearchResult {

        private final int holdAt;
        private final AtomicBoolean held = new AtomicBoolean();
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        HeldResult(MultiSearchResult rows) {
            super(ids(rows), scores(rows));
            this.holdAt = rows.getLength() / 2;
        }

        @Override
        public Iterable<IItemId> getIterator() {
            Iterable<IItemId> rows = super.getIterator();
            return () -> {
                Iterator<IItemId> inner = rows.iterator();
                return new Iterator<>() {
                    private int next;

                    @Override
                    public boolean hasNext() {
                        return inner.hasNext();
                    }

                    @Override
                    public IItemId next() {
                        if (next++ == holdAt && held.compareAndSet(false, true)) {
                            reached.countDown();
                            ValueCountFilterConcurrencyTest.await(released, "the release of the held reader");
                        }
                        return inner.next();
                    }
                };
            };
        }

        /**
         * Waits until the reader is held halfway; fails at once, with its
         * failure, when {@code task}, the call that reads the rows, ended
         * before (as the calls of an aggregator that shares its doc values
         * between calls fail: the other call replaced the iterators it reads).
         */
        void awaitReached(Future<?> task) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (!reached.await(50, TimeUnit.MILLISECONDS)) {
                if (task.isDone()) {
                    try {
                        task.get();
                    } catch (ExecutionException e) {
                        throw new AssertionError("the call ended before it was held halfway", e.getCause());
                    }
                    throw new AssertionError("the call ended before it was held halfway");
                }
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("the reader was not held halfway in " + TIMEOUT_SECONDS + " s");
                }
            }
        }

        void release() {
            released.countDown();
        }
    }
}
