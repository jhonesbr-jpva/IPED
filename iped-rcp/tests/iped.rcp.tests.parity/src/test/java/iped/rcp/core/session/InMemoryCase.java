package iped.rcp.core.session;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;

import org.apache.lucene.document.BinaryDocValuesField;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.util.BytesRef;

import iped.data.IIPEDSource;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.lucene.SlowCompositeReaderWrapper;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;

/**
 * A case source over an in-memory index, for the headless tests that read
 * the doc values of items through the source (tasks T223 and T224): the
 * facet aggregator, the column filters and the expansion of the timeline view
 * map each item to its document with the final
 * {@link IPEDMultiSource#getLuceneId(IItemId)}, which reads the atomic sources
 * of the multi-source. Here there is one, of source id 0, whose item ids are
 * the documents ({@code id == doc}).
 *
 * <p>
 * An {@link IPEDSource} opens a case on disk in its constructor (the
 * configuration of the case, the Sleuthkit database, the bookmarks), so the
 * atomic source is made without it, and only what the mapping reads is set:
 * the item ids of the documents, the documents of the item ids, its reader and
 * its source id. The multi-source opens nothing either ({@code init}) and
 * reads the given reader, wrapped as the engine wraps it, and searches it
 * ({@code IPEDSearcher}: the empty query lists the documents with an
 * {@link BasicProps#ID} point). Test code only: the source has no categories,
 * bookmarks nor analyzer, so only the empty query parses.
 */
public final class InMemoryCase {

    private InMemoryCase() {
    }

    /** A source over {@code reader}: item {@code (0, doc)} is document {@code doc}. */
    public static IPEDMultiSource of(IndexReader reader) throws IOException {
        LeafReader leaf = SlowCompositeReaderWrapper.wrap(reader);
        IndexSearcher searcher = new IndexSearcher(reader);
        IPEDSource atomic = allocate();
        int[] identity = IntStream.range(0, reader.maxDoc()).toArray();
        set(atomic, "ids", identity);
        set(atomic, "docs", identity.clone());
        set(atomic, "reader", reader);
        set(atomic, "atomicReader", leaf);
        set(atomic, "sourceId", 0);
        List<IIPEDSource> sources = new ArrayList<>();
        sources.add(atomic);
        return new IPEDMultiSource(sources) {
            @Override
            public void init() {
                // nothing to open: the base document of source 0, which the
                // engine keeps in a list of the class, is 0 in every case
                firstBaseDocument();
            }

            @Override
            public IndexReader getReader() {
                return reader;
            }

            @Override
            public LeafReader getAtomicReader() {
                return leaf;
            }

            @Override
            public LeafReader getLeafReader() {
                return leaf;
            }

            @Override
            public IndexSearcher getSearcher() {
                return searcher;
            }
        };
    }

    /**
     * Adds to {@code doc} the time stamps and events of an item as the engine
     * indexes them ({@code IndexItem.storeTimeStamps}), so the expansion of
     * the timeline view ({@code TimelineResults.expandTimestamps}) lists one
     * row per time stamp, with the group of its events: the time stamps and
     * the events ({@link BasicProps#TIMESTAMP}, {@link BasicProps#TIME_EVENT}),
     * the group of the events of each time stamp
     * ({@link ExtraProperties#TIME_EVENT_GROUPS}, joined by
     * {@link IndexItem#EVENT_SEPARATOR}) and, for each distinct group in
     * sorted order, the positions of its time stamps
     * ({@link ExtraProperties#TIME_EVENT_ORDS}).
     *
     * @param stampsAndEvents pairs of a time stamp and an event; the time
     *                        stamps sort as strings, as the engine sorts them
     */
    public static void addTimeline(Document doc, String... stampsAndEvents) {
        TreeMap<String, TreeSet<String>> byStamp = new TreeMap<>();
        for (int i = 0; i + 1 < stampsAndEvents.length; i += 2) {
            String stamp = stampsAndEvents[i];
            String event = stampsAndEvents[i + 1].toLowerCase(Locale.ROOT);
            byStamp.computeIfAbsent(stamp, key -> new TreeSet<>()).add(event);
            doc.add(new SortedSetDocValuesField(BasicProps.TIMESTAMP, new BytesRef(stamp)));
            doc.add(new SortedSetDocValuesField(BasicProps.TIME_EVENT, new BytesRef(event)));
        }
        // the group of each time stamp, in the order of the time stamps
        List<String> groups = new ArrayList<>();
        for (TreeSet<String> events : byStamp.values()) {
            String group = String.join(IndexItem.EVENT_SEPARATOR, events);
            groups.add(group);
            doc.add(new SortedSetDocValuesField(ExtraProperties.TIME_EVENT_GROUPS, new BytesRef(group)));
        }
        // for each distinct group, sorted, the positions of its time stamps
        StringBuilder positions = new StringBuilder();
        for (String group : new TreeSet<>(groups)) {
            if (positions.length() > 0) {
                positions.append(IndexItem.EVENT_IDX_SEPARATOR);
            }
            boolean first = true;
            for (int position = 0; position < groups.size(); position++) {
                if (groups.get(position).equals(group)) {
                    if (!first) {
                        positions.append(IndexItem.EVENT_IDX_SEPARATOR2);
                    }
                    positions.append(position);
                    first = false;
                }
            }
        }
        doc.add(new BinaryDocValuesField(ExtraProperties.TIME_EVENT_ORDS, new BytesRef(positions.toString())));
    }

    /** An {@link IPEDSource} made without its constructor. */
    private static IPEDSource allocate() {
        try {
            Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeType.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object unsafe = theUnsafe.get(null);
            return (IPEDSource) unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe,
                    IPEDSource.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not make the atomic source of the in-memory case", e);
        }
    }

    private static void set(IPEDSource atomic, String name, Object value) {
        try {
            Field field = IPEDSource.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(atomic, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not set " + name + " of the atomic source", e);
        }
    }

    /**
     * The base document of source 0 in the list the engine keeps for every
     * multi-source of the process ({@code IPEDMultiSource.baseDocCache}): the
     * first source of a case starts at document 0, so the first entry is 0
     * whoever added it; added here when no source was opened yet.
     */
    @SuppressWarnings("unchecked")
    private static void firstBaseDocument() {
        try {
            Field field = IPEDMultiSource.class.getDeclaredField("baseDocCache");
            field.setAccessible(true);
            List<Integer> cache = (List<Integer>) field.get(null);
            synchronized (IPEDMultiSource.class) {
                if (cache.isEmpty()) {
                    cache.add(0);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not read the base documents of the engine", e);
        }
    }
}
