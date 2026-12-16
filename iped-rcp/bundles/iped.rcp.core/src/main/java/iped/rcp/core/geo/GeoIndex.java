package iped.rcp.core.geo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import org.apache.lucene.document.Document;
import org.apache.lucene.store.AlreadyClosedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SourceSnapshot;

/**
 * The geo-referenced items of the source of a case session (task T137;
 * inventory MP-06, MP-07 and MP-13; finding G11, US3-AS1): every item of the
 * case with a location in {@link ExtraProperties#LOCATIONS}, with its name and
 * its locations, read once per source and kept for the map of the session.
 *
 * <p>
 * The items are those of the legacy query {@value #QUERY_TEXT} searched
 * without the filters of the UI, as the first load of the legacy map searches
 * them ({@code GetResultsJSWorker.java:343-346}); the map creates a marker for
 * each location of each of them ({@link GeoMarkerBatches#createCommands}) and
 * then shows the markers of the geo-referenced items of the active result
 * ({@link GeoSelectionRules#plotted}, defect D-3 of research R15.7 corrected).
 * Each location of an item is one marker with an id of its own
 * ({@link GeoItem#markerId}, defect D-1 corrected).
 *
 * <p>
 * Life cycle, per case session: the map builds the index of the session the
 * first time it shows ({@link #build}, in a cancelable Job); a near-live
 * reload ({@code case/RELOADED}) builds it again over the new source with the
 * index it replaces, which reads only the items that index did not have (an
 * indexed item never changes) and tells which of them still need markers
 * ({@link #itemsNotIn}); the close of the session ({@code case/CLOSED}) drops
 * it, and a switch of case builds the index of the new session from nothing.
 * The index is bound to the source it read ({@link #snapshot()}): its caller
 * installs it only while {@link #isCurrent} holds.
 *
 * <p>
 * The locations are the stored values of {@link ExtraProperties#LOCATIONS},
 * {@code "lat;lon"}, in the order the engine stored them, read as the legacy
 * map reads them: each part trimmed and parsed as a {@code float}
 * ({@code GetResultsJSWorker.java:410-412,437-438}, "fix invalid values such
 * as -043.2307"). A location that does not parse is left out (the engine
 * indexes only valid coordinates, {@code IndexItem.addExtraAttributeToDoc}).
 *
 * <p>
 * No toolkit. Immutable once built: any thread.
 */
public final class GeoIndex {

    private static final Logger LOGGER = LoggerFactory.getLogger(GeoIndex.class);

    /** The text of the query of the geo-referenced items (legacy {@code GetResultsJSWorker.java:343}). */
    public static final String QUERY_TEXT = "common\\:geo\\:locations:*"; //$NON-NLS-1$

    /** The stored fields of an item the index reads. */
    private static final Set<String> FIELDS = Set.of(ExtraProperties.LOCATIONS, BasicProps.NAME);

    /** Items between two checks of the cancel. */
    private static final int CHECK_EVERY = 256;

    private final SourceSnapshot snapshot;
    private final Map<Long, GeoItem> items;
    private final int markerCount;

    private GeoIndex(SourceSnapshot snapshot, Map<Long, GeoItem> items) {
        this.snapshot = snapshot;
        this.items = Collections.unmodifiableMap(items);
        int markers = 0;
        for (GeoItem item : items.values()) {
            markers += item.locations().size();
        }
        this.markerCount = markers;
    }

    /**
     * One location of an item, as the legacy map plots it: the latitude and
     * the longitude parsed as {@code float}s.
     *
     * @param latitude  the latitude, finite
     * @param longitude the longitude, finite
     */
    public record Location(float latitude, float longitude) {

        public Location {
            if (!Float.isFinite(latitude) || !Float.isFinite(longitude)) {
                throw new IllegalArgumentException("Location not finite: " + latitude + ";" + longitude); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }

        /**
         * The location of a stored value {@code "lat;lon"}, or {@code null}
         * when it has no two parts or a part does not parse as a finite
         * {@code float}.
         */
        public static Location parse(String value) {
            if (value == null) {
                return null;
            }
            String[] parts = value.split(";"); //$NON-NLS-1$
            if (parts.length < 2) {
                return null;
            }
            try {
                float latitude = Float.parseFloat(parts[0].trim());
                float longitude = Float.parseFloat(parts[1].trim());
                if (!Float.isFinite(latitude) || !Float.isFinite(longitude)) {
                    return null;
                }
                return new Location(latitude, longitude);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    /**
     * A geo-referenced item: its id, its name and its locations, in the order
     * the engine stored them.
     *
     * <p>
     * Its markers (defect D-1 of research R15.7 corrected): an item of one
     * location has the marker {@code <source>_<id>}, the id of the legacy map
     * for it; an item of {@code k} locations has one marker per location,
     * {@code <source>_<id>_<n>} with {@code n} from 0 to {@code k-1}. The legacy
     * map gives all the locations of an item the id {@code <source>_<id>_-1}
     * (the index never advances, {@code GetResultsJSWorker.java:212,222,430,440}),
     * so the page keeps only the last of them ({@code L.KML.js:739}). The page
     * prefixes the ids with {@link GeoMarkerBatches#PAGE_ID_PREFIX}.
     *
     * @param sourceId  the case of the item in the multicase
     * @param id        the id of the item in its case
     * @param name      the name of the item ({@link BasicProps#NAME}), or
     *                  {@code null}
     * @param locations the locations, at least one
     */
    public record GeoItem(int sourceId, int id, String name, List<Location> locations) {

        public GeoItem {
            locations = List.copyOf(locations);
            if (locations.isEmpty()) {
                throw new IllegalArgumentException("A geo-referenced item has a location: " + sourceId + "_" + id); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }

        /** The marker of location {@code location} (0-based), without the prefix of the page. */
        public String markerId(int location) {
            Objects.checkIndex(location, locations.size());
            if (locations.size() == 1) {
                return sourceId + "_" + id; //$NON-NLS-1$
            }
            return sourceId + "_" + id + "_" + location; //$NON-NLS-1$ //$NON-NLS-2$
        }

        /** The markers of the item, one per location, in the order of the locations. */
        public List<String> markerIds() {
            List<String> ids = new ArrayList<>(locations.size());
            for (int i = 0; i < locations.size(); i++) {
                ids.add(markerId(i));
            }
            return ids;
        }

        /**
         * The markers of the item as the page names them
         * ({@link GeoMarkerBatches#PAGE_ID_PREFIX} and the marker id: the keys
         * of {@code track.markers} and the ids its callbacks give).
         */
        public List<String> pageIds() {
            List<String> ids = new ArrayList<>(locations.size());
            for (int i = 0; i < locations.size(); i++) {
                ids.add(GeoMarkerBatches.PAGE_ID_PREFIX + markerId(i));
            }
            return ids;
        }

        /** The item, as the selections of the RCP name it. */
        public ItemId itemId() {
            return new ItemId(sourceId, id);
        }

        long key() {
            return GeoIndex.key(sourceId, id);
        }
    }

    /**
     * The index of the geo-referenced items of the source of {@code snapshot}:
     * the items of the query {@value #QUERY_TEXT} over that source, without the
     * filters of the UI.
     *
     * @param previous the index of the same session over the source a
     *                 near-live reload replaced, whose items are taken as
     *                 they are instead of read again; {@code null}, or an
     *                 index of another session, reads every item
     * @param canceled the cancel of the caller (a Job), checked between items
     * @throws CancellationException when {@code canceled} says so
     * @throws SessionClosedException when the source closed while it was read
     *                                (the session closed or was replaced: a
     *                                cancellation)
     * @throws IOException            when the index cannot be read
     */
    public static GeoIndex build(SourceSnapshot snapshot, GeoIndex previous, BooleanSupplier canceled)
            throws IOException {
        Objects.requireNonNull(snapshot, "snapshot"); //$NON-NLS-1$
        MultiSearchResult found;
        try {
            found = new IPEDSearcher(snapshot.source(), QUERY_TEXT).multiSearch();
        } catch (AlreadyClosedException e) {
            throw new SessionClosedException("The source closed before its geo-referenced items were searched", e); //$NON-NLS-1$
        }
        return build(snapshot, found.getIterator(), previous, canceled);
    }

    /**
     * The index of {@code candidates}, the items of the query
     * {@value #QUERY_TEXT} over the source of {@code snapshot} (also the test
     * seam: an in-memory source parses no query, so its test passes the items
     * itself). A candidate without a location that parses is left out.
     *
     * @see #build(SourceSnapshot, GeoIndex, BooleanSupplier)
     */
    public static GeoIndex build(SourceSnapshot snapshot, Iterable<IItemId> candidates, GeoIndex previous,
            BooleanSupplier canceled) throws IOException {
        Objects.requireNonNull(snapshot, "snapshot"); //$NON-NLS-1$
        long start = System.nanoTime();
        IPEDMultiSource source = snapshot.source();
        Map<Long, GeoItem> reusable = previous != null && previous.session() == snapshot.session() ? previous.items
                : Map.of();
        Map<Long, GeoItem> items = new LinkedHashMap<>();
        int read = 0;
        int kept = 0;
        int seen = 0;
        try {
            for (IItemId candidate : candidates) {
                if (++seen % CHECK_EVERY == 0 && canceled != null && canceled.getAsBoolean()) {
                    throw new CancellationException("The geo index of the case was canceled"); //$NON-NLS-1$
                }
                long key = key(candidate.getSourceId(), candidate.getId());
                if (items.containsKey(key)) {
                    continue;
                }
                GeoItem known = reusable.get(key);
                if (known != null) {
                    items.put(key, known);
                    kept++;
                    continue;
                }
                GeoItem item = read(source, candidate);
                read++;
                if (item != null) {
                    items.put(key, item);
                }
            }
        } catch (AlreadyClosedException e) {
            throw new SessionClosedException("The source closed while its geo-referenced items were read", e); //$NON-NLS-1$
        }
        GeoIndex index = new GeoIndex(snapshot, items);
        LOGGER.info("Geo index of {} items and {} markers built in {} ms ({} items read, {} kept from the previous index)", //$NON-NLS-1$
                index.size(), index.markerCount(), (System.nanoTime() - start) / 1_000_000, read, kept);
        return index;
    }

    /** The item {@code candidate} read from {@code source}, or {@code null} without a location. */
    private static GeoItem read(IPEDMultiSource source, IItemId candidate) throws IOException {
        int luceneId = source.getLuceneId(candidate);
        if (luceneId < 0) {
            return null;
        }
        Document doc = source.getSearcher().doc(luceneId, FIELDS);
        String[] values = doc.getValues(ExtraProperties.LOCATIONS);
        List<Location> locations = new ArrayList<>(values.length);
        for (String value : values) {
            Location location = Location.parse(value);
            if (location != null) {
                locations.add(location);
            } else {
                LOGGER.debug("Location '{}' of item {}_{} left out: it does not parse", value, //$NON-NLS-1$
                        candidate.getSourceId(), candidate.getId());
            }
        }
        if (locations.isEmpty()) {
            return null;
        }
        return new GeoItem(candidate.getSourceId(), candidate.getId(), doc.get(BasicProps.NAME), locations);
    }

    /**
     * An index of {@code items}, in their order, without reading a source: the
     * test seam of the rules over the index, and of the map part of task T137
     * (its SWTBot harness gives items of the case copy, which has no
     * geo-referenced item, locations of its own). Never used by the
     * application.
     */
    public static GeoIndex of(SourceSnapshot snapshot, Collection<GeoItem> items) {
        Map<Long, GeoItem> byKey = new LinkedHashMap<>();
        for (GeoItem item : items) {
            byKey.putIfAbsent(item.key(), item);
        }
        return new GeoIndex(snapshot, byKey);
    }

    static long key(int sourceId, int id) {
        return (((long) sourceId) << 32) | (id & 0xFFFFFFFFL);
    }

    /** The session and the source this index was read from. */
    public SourceSnapshot snapshot() {
        return snapshot;
    }

    /** The session this index belongs to. */
    public CaseSession session() {
        return snapshot.session();
    }

    /** The source this index was read from. */
    public IPEDMultiSource source() {
        return snapshot.source();
    }

    /**
     * True while {@code sessions} holds the session of this index and the
     * session reads the source it was read from: false once the session closed
     * or was replaced, or once a near-live reload replaced the source.
     */
    public boolean isCurrent(ICaseSessionManager sessions) {
        return snapshot.isCurrent(sessions);
    }

    /** The item {@code (sourceId, id)}, or {@code null} when it has no location. */
    public GeoItem get(int sourceId, int id) {
        return items.get(key(sourceId, id));
    }

    /** The item {@code item}, or {@code null} when it has no location. */
    public GeoItem get(IItemId item) {
        return item == null ? null : get(item.getSourceId(), item.getId());
    }

    /** The item {@code item}, or {@code null} when it has no location. */
    public GeoItem get(ItemId item) {
        return item == null ? null : get(item.sourceId(), item.id());
    }

    /** The geo-referenced items, in the order of the query. */
    public Collection<GeoItem> items() {
        return items.values();
    }

    /** The number of geo-referenced items. */
    public int size() {
        return items.size();
    }

    /** The number of markers: the locations of all the items. */
    public int markerCount() {
        return markerCount;
    }

    /**
     * The items whose markers a page that has those of {@code earlier} lacks:
     * every item when {@code earlier} is {@code null} or belongs to another
     * session (a switch of case: the page starts over), else the items of this
     * index that {@code earlier} does not have (the items a near-live reload
     * added). In the order of the query.
     */
    public List<GeoItem> itemsNotIn(GeoIndex earlier) {
        if (earlier == null || earlier.session() != session()) {
            return new ArrayList<>(items.values());
        }
        List<GeoItem> added = new ArrayList<>();
        for (Map.Entry<Long, GeoItem> entry : items.entrySet()) {
            if (!earlier.items.containsKey(entry.getKey())) {
                added.add(entry.getValue());
            }
        }
        return added;
    }
}
