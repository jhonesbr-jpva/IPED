package iped.rcp.core.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.util.BytesRef;

import iped.data.IItemId;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;

/**
 * What a row of the timeline view of the results table shows, as a key that
 * matches the rows of two result sets expanded by different readers (task
 * T196 (d), inventories TB-14 and FI-11, FR-029). A row of the timeline view
 * (task T081, {@code TimelineResults.expandTimestamps}) is a {@link TimeItemId}:
 * the item, the ordinal of one of its time stamps and the ordinal of the group
 * of events at that time stamp, both ordinals in the doc values of the reader
 * that expanded the rows. The engine compares two rows by the item and the
 * time stamp ordinal ({@code TimeItemId.compareTo}), which holds within one
 * reader only: a near-live reload opens a new reader, whose ordinals move when
 * its commit brings new time stamps or event groups, and the same ordinal then
 * names another time stamp. So the key of a row is the item and the ordinals
 * of the texts it shows in the doc values of one reader, the reader of the
 * rows a row is matched against: the time stamp and the event group of a row
 * of the earlier reader are read as texts there and looked up again in the
 * later one ({@link #keysIn}), and a row whose time stamp or event group the
 * later reader does not hold has no key.
 *
 * <p>
 * The texts are read from doc values of their own, never from the ones the
 * rows were expanded with, which the views read on other threads; reading
 * them needs the earlier reader open: the source a near-live reload replaced
 * stays open until the next reload. Ordinals are translated in bulk, so a
 * selection of every row of a large timeline costs one forward pass over the
 * terms of the later reader.
 */
public final class TimelineRowKeys {

    /**
     * The key of a row: the item and the ordinals of its time stamp and event
     * group in the reader of the rows it is compared with; {@code -1} for a
     * row that is not of the timeline view.
     */
    public record Key(int sourceId, int id, long timeStamp, long event) {
    }

    /**
     * Above this many ordinals to translate for every thirty-second term of the
     * later reader, a forward pass over its terms is cheaper than looking
     * each term up.
     */
    private static final int BULK_RATIO = 32;

    private TimelineRowKeys() {
    }

    /** The key of {@code row} in the terms of the reader that expanded it. */
    public static Key keyOf(IItemId row) {
        if (row instanceof TimeItemId time) {
            return new Key(row.getSourceId(), row.getId(), time.getTimeStampOrd(), time.getTimeEventOrd());
        }
        return new Key(row.getSourceId(), row.getId(), -1, -1);
    }

    /**
     * The keys of {@code rows}, expanded by {@code from}, in the terms of
     * {@code into}: comparable with {@link #keyOf} of the rows {@code into}
     * expanded. A row whose time stamp or event group {@code into} does not
     * hold has the key {@code null}. Rows that are not of the timeline view
     * keep their item. Reads the doc values of both readers; with the same
     * reader nothing is read.
     *
     * @throws IOException when a reader cannot be read, as a reader a
     *                     near-live reload closed
     */
    public static List<Key> keysIn(List<? extends IItemId> rows, LeafReader from, LeafReader into)
            throws IOException {
        List<Key> keys = new ArrayList<>(rows.size());
        if (from == into) {
            for (IItemId row : rows) {
                keys.add(keyOf(row));
            }
            return keys;
        }
        int[] timeStamps = new int[rows.size()];
        int[] events = new int[rows.size()];
        int count = 0;
        for (IItemId row : rows) {
            if (row instanceof TimeItemId time) {
                timeStamps[count] = time.getTimeStampOrd();
                events[count] = time.getTimeEventOrd();
                count++;
            }
        }
        Map<Integer, Long> timeStampOrds = translate(from, into, BasicProps.TIMESTAMP,
                Arrays.copyOf(timeStamps, count));
        Map<Integer, Long> eventOrds = translate(from, into, ExtraProperties.TIME_EVENT_GROUPS,
                Arrays.copyOf(events, count));
        for (IItemId row : rows) {
            if (row instanceof TimeItemId time) {
                Long timeStamp = timeStampOrds.get(time.getTimeStampOrd());
                Long event = eventOrds.get(time.getTimeEventOrd());
                keys.add(timeStamp == null || event == null ? null
                        : new Key(row.getSourceId(), row.getId(), timeStamp, event));
            } else {
                keys.add(keyOf(row));
            }
        }
        return keys;
    }

    /**
     * The ordinals in the doc values of {@code field} of {@code into} of the
     * terms that {@code ords} name in the ones of {@code from}; an ordinal
     * whose term {@code into} lacks is left out.
     */
    private static Map<Integer, Long> translate(LeafReader from, LeafReader into, String field, int[] ords)
            throws IOException {
        Map<Integer, Long> translated = new HashMap<>();
        int[] distinct = Arrays.stream(ords).filter(ord -> ord >= 0).sorted().distinct().toArray();
        if (distinct.length == 0) {
            return translated;
        }
        SortedSetDocValues before = from.getSortedSetDocValues(field);
        SortedSetDocValues after = into.getSortedSetDocValues(field);
        if (before == null || after == null) {
            return translated;
        }
        if ((long) distinct.length * BULK_RATIO < after.getValueCount()) {
            for (int ord : distinct) {
                if (ord < before.getValueCount()) {
                    long found = after.lookupTerm(before.lookupOrd(ord));
                    if (found >= 0) {
                        translated.put(ord, found);
                    }
                }
            }
            return translated;
        }
        // both term lists are sorted: one forward pass over each
        TermsEnum earlier = before.termsEnum();
        TermsEnum later = after.termsEnum();
        BytesRef laterTerm = later.next();
        for (int ord : distinct) {
            if (ord >= before.getValueCount()) {
                break;
            }
            earlier.seekExact(ord);
            BytesRef term = earlier.term();
            while (laterTerm != null && laterTerm.compareTo(term) < 0) {
                laterTerm = later.next();
            }
            if (laterTerm == null) {
                break;
            }
            if (laterTerm.equals(term)) {
                translated.put(ord, later.ord());
            }
        }
        return translated;
    }
}
