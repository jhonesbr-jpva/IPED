package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.ItemId;
import iped.engine.lucene.SlowCompositeReaderWrapper;
import iped.engine.search.TimelineResults;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;

/**
 * Task T196 (d) (inventory TB-14, FR-029): the keys of the rows of the
 * timeline view of one reader in the terms of a later one
 * ({@link TimelineRowKeys#keysIn}) — the texts of the time stamp and of the
 * event group looked up again, one term at a time for a few rows, in one
 * forward pass over the terms for many — are the keys of the rows of the
 * later reader that show the same texts, whichever way they are read. The
 * readers are two commits of an index in memory whose second commit adds
 * terms before and between the ones of the first.
 */
class TimelineRowKeysTest {

    private static final int FIRST_TERMS = 40;

    private static String timeStamp(int day) {
        return String.format("2021-%02d-%02d 12:00:00", 1 + day / 28, 1 + day % 28);
    }

    private static String event(int kind) {
        return "event-" + (char) ('b' + kind * 2);
    }

    private static void add(IndexWriter writer, String timeStamp, String event) throws IOException {
        Document doc = new Document();
        doc.add(new SortedSetDocValuesField(BasicProps.TIMESTAMP, new BytesRef(timeStamp)));
        doc.add(new SortedSetDocValuesField(ExtraProperties.TIME_EVENT_GROUPS, new BytesRef(event)));
        writer.addDocument(doc);
    }

    private static int ord(LeafReader reader, String field, String term) throws IOException {
        long ord = reader.getSortedSetDocValues(field).lookupTerm(new BytesRef(term));
        assertTrue(ord >= 0, term);
        return (int) ord;
    }

    private static TimeItemId row(LeafReader reader, int id, String timeStamp, String event) throws IOException {
        return new TimeItemId(new TimelineResults(null), 0, id, ord(reader, BasicProps.TIMESTAMP, timeStamp),
                ord(reader, ExtraProperties.TIME_EVENT_GROUPS, event));
    }

    @Test
    void theKeysOfTheRowsOfAReaderAreTheKeysOfTheSameTextsInALaterOne() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            // the first commit: the even days, events b, d, f
            for (int day = 0; day < FIRST_TERMS; day++) {
                add(writer, timeStamp(day * 2 + 1), event(day % 3));
            }
            try (DirectoryReader first = DirectoryReader.open(writer)) {
                LeafReader before = SlowCompositeReaderWrapper.wrap(first);
                List<TimeItemId> all = new ArrayList<>();
                for (int day = 0; day < FIRST_TERMS; day++) {
                    all.add(row(before, day, timeStamp(day * 2 + 1), event(day % 3)));
                }
                // the second commit: a day before and a day between each, events a, c, e, g
                for (int day = 0; day < FIRST_TERMS; day++) {
                    add(writer, timeStamp(day * 2), "event-" + (char) ('a' + (day % 4) * 2));
                }
                try (DirectoryReader second = DirectoryReader.open(writer)) {
                    LeafReader after = SlowCompositeReaderWrapper.wrap(second);
                    List<TimelineRowKeys.Key> expected = new ArrayList<>();
                    for (int day = 0; day < FIRST_TERMS; day++) {
                        expected.add(TimelineRowKeys.keyOf(row(after, day, timeStamp(day * 2 + 1), event(day % 3))));
                    }
                    // many rows: one pass over the terms of the later reader
                    assertEquals(expected, TimelineRowKeys.keysIn(all, before, after));
                    // one row: its terms looked up
                    for (int day : new int[] { 0, 17, FIRST_TERMS - 1 }) {
                        assertEquals(List.of(expected.get(day)), TimelineRowKeys.keysIn(List.of(all.get(day)), before,
                                after), "day " + day);
                    }
                    assertTrue(all.get(1).getTimeStampOrd() != ord(after, BasicProps.TIMESTAMP, timeStamp(3)),
                            "the ordinals moved");
                }
            }
        }
    }

    @Test
    void aRowWhoseTimeStampTheLaterReaderLacksHasNoKey() throws IOException {
        try (Directory first = new ByteBuffersDirectory();
                IndexWriter firstWriter = new IndexWriter(first, new IndexWriterConfig());
                Directory other = new ByteBuffersDirectory();
                IndexWriter otherWriter = new IndexWriter(other, new IndexWriterConfig())) {
            add(firstWriter, timeStamp(1), event(0));
            add(firstWriter, timeStamp(2), event(1));
            add(otherWriter, timeStamp(2), event(1));
            try (DirectoryReader one = DirectoryReader.open(firstWriter);
                    DirectoryReader two = DirectoryReader.open(otherWriter)) {
                LeafReader before = SlowCompositeReaderWrapper.wrap(one);
                LeafReader after = SlowCompositeReaderWrapper.wrap(two);
                List<IItemId> rows = List.of(row(before, 5, timeStamp(1), event(0)),
                        row(before, 5, timeStamp(2), event(1)), new ItemId(0, 9));
                List<TimelineRowKeys.Key> keys = TimelineRowKeys.keysIn(rows, before, after);
                assertNull(keys.get(0), "a time stamp the later reader lacks");
                assertEquals(TimelineRowKeys.keyOf(row(after, 5, timeStamp(2), event(1))), keys.get(1));
                assertEquals(new TimelineRowKeys.Key(0, 9, -1, -1), keys.get(2), "a row out of the timeline view");
                List<TimelineRowKeys.Key> same = TimelineRowKeys.keysIn(rows, before, before);
                assertEquals(TimelineRowKeys.keyOf(rows.get(0)), same.get(0), "one reader: the ordinals as they are");
            }
        }
    }
}
