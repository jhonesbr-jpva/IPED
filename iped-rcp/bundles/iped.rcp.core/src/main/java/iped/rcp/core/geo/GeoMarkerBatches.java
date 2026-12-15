package iped.rcp.core.geo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoIndex.Location;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.search.ResultSorter;
import iped.utils.SimpleHTMLEncoder;

/**
 * The commands that put the markers of the geo-referenced items on the map
 * page (task T137; inventory MP-05, MP-06, MP-07 and MP-10; defects D-1, D-3
 * and D-5 of research R15.7 corrected): scripts for the {@code track} of the
 * Leaflet page of {@code iped-geo} ({@code L.KML.js}), which the bridge of the
 * map runs in order, each by one {@code execute}. Every literal goes in JSON
 * (hardening of defect D-7, divergence DV-23).
 *
 * <h2>Creation and display</h2>
 * The page creates a marker once per location of each geo-referenced item of
 * the session ({@link #createCommands}: {@code track.createMarkers}, in
 * batches of {@value #BATCH_SIZE} markers, as the legacy batches of 1000,
 * {@code GetResultsJSWorker.java:147,361}) and shows those of the items plotted
 * now ({@link #showCommands}: {@code track.clearVisibleMarkers},
 * {@code track.showMarkers} in batches, the order of the tour and
 * {@code track.orderVisibleMarkers}, then the range of the view), also the
 * first time: the plotted items are the geo-referenced items of the active
 * result in the order of the table from the first display on
 * ({@link GeoSelectionRules#plotted}; defect D-3 corrected — the legacy first
 * display shows every geo-referenced item of the case, in the order of the
 * search, {@code GetResultsJSWorker.java:343-348}).
 *
 * <h2>Ids and tour (defect D-1 corrected)</h2>
 * Each location is a marker of its own: {@code <source>_<id>} for an item of
 * one location, {@code <source>_<id>_<n>} for location {@code n} of an item of
 * several ({@link GeoItem#markerId}), the same in the creation and in every
 * display (the page prefixes it with {@value #PAGE_ID_PREFIX},
 * {@code L.KML.js:921,949}; the legacy reload sent the prefix too, so the page
 * looked for {@code marker_marker_...} and the markers of the items of several
 * locations vanished, {@code GetResultsJSWorker.java:222}). The index of the
 * tour is consecutive over the markers, in the order of the items and, within
 * an item, of its locations (the legacy gives all the locations of an item the
 * index of the item, and they overlap in {@code orderedVisiblePlacemarks},
 * {@code L.KML.js:837-841}). Every entry carries the marking of its item (the
 * legacy reload left it out for the items of several locations,
 * {@code GetResultsJSWorker.java:227}).
 *
 * <h2>Order label (defect D-5 corrected)</h2>
 * The order of the tour, the label of the toolbar ({@code main.html:188-191}),
 * goes to {@code track.tourOrder} in the same {@code execute} as, and before,
 * {@code track.orderVisibleMarkers()}, whose promise shows the label; the
 * legacy set it after that call ({@code MapCanvasOpenStreet.java:580,584}) and
 * not at all in the first display, so the label showed the order before
 * ({@code none} at first). The label goes HTML-encoded, since the page puts it
 * in {@code innerHTML} (D-7 hardening, DV-23).
 *
 * <p>
 * No toolkit, no state: any thread.
 */
public final class GeoMarkerBatches {

    /** Markers per command of creation or of display. */
    public static final int BATCH_SIZE = 1000;

    /** The prefix the page puts before the id of each marker ({@code L.KML.js:921,949}). */
    public static final String PAGE_ID_PREFIX = "marker_"; //$NON-NLS-1$

    /** The catalog of the texts of the legacy map. */
    public static final String GEO_BUNDLE = "iped-geo-messages"; //$NON-NLS-1$

    /** Key of the description of the markers (the legacy {@code GetResultsJSWorker.java:422,448}). */
    public static final String DESCRIPTION_KEY = "KMLResult.SearchResultsDescription"; //$NON-NLS-1$

    /** The descending suffix of the legacy order label ({@code GetResultsJSWorker.java:115-119}). */
    public static final String DESCENDING_SUFFIX = "-DESC"; //$NON-NLS-1$

    /**
     * The range of the view without any marker: the initial values of the
     * legacy range, never narrowed ({@code GetResultsJSWorker.java:121-124}).
     */
    static final float NO_MARKER_MIN = 190f;
    static final float NO_MARKER_MAX = -190f;

    private GeoMarkerBatches() {
    }

    /**
     * One marker of a display: location {@code location} of {@code item}, its
     * id and its index in the tour.
     */
    public record Marker(GeoItem item, int location, String markerId, int tour) {

        /** The location of the marker. */
        public Location position() {
            return item.locations().get(location);
        }
    }

    /**
     * The markers of {@code items}, in their order and, within an item, in
     * the order of its locations, with the indexes of the tour from 0 on.
     */
    public static List<Marker> markers(List<GeoItem> items) {
        List<Marker> markers = new ArrayList<>();
        int tour = 0;
        for (GeoItem item : items) {
            for (int location = 0; location < item.locations().size(); location++) {
                markers.add(new Marker(item, location, item.markerId(location), tour++));
            }
        }
        return markers;
    }

    /**
     * The commands that create the markers of {@code items} on the page:
     * {@code track.createMarkers([...]);} per batch of {@value #BATCH_SIZE}
     * markers, each entry
     * {@code [id, tour, name, description, latitude, longitude, checked, selected]}
     * ({@code L.KML.js:945-964}): the name HTML-encoded, as the legacy encodes
     * it for the popup ({@code GetResultsJSWorker.java:422}), the latitude and
     * the longitude as the legacy writes them ({@link Float#toString}), the
     * marking of the item and {@code false} for the selection, which the
     * highlight of the table sets after ({@link GeoSelectionRules}). Creating
     * also lists the markers on the page: a display ({@link #showCommands})
     * follows.
     *
     * @param checked     the marking of an item (the bookmarks of the case)
     * @param description the description of the popups ({@link #markerDescription()})
     */
    public static List<String> createCommands(Collection<GeoItem> items, Predicate<GeoItem> checked,
            String description) {
        List<String> commands = new ArrayList<>();
        StringBuilder batch = null;
        int inBatch = 0;
        int tour = 0;
        String descriptionJson = json(description == null ? "" : description); //$NON-NLS-1$
        for (GeoItem item : items) {
            String name = json(SimpleHTMLEncoder.htmlEncode(item.name()));
            String marked = Boolean.toString(checked.test(item));
            for (int location = 0; location < item.locations().size(); location++) {
                if (batch == null) {
                    batch = new StringBuilder("track.createMarkers(["); //$NON-NLS-1$
                } else {
                    batch.append(',');
                }
                Location position = item.locations().get(location);
                batch.append('[').append(json(item.markerId(location))).append(',').append(tour++).append(',')
                        .append(name).append(',').append(descriptionJson).append(',')
                        .append(number(position.latitude())).append(',').append(number(position.longitude()))
                        .append(',').append(marked).append(",false]"); //$NON-NLS-1$
                if (++inBatch == BATCH_SIZE) {
                    commands.add(batch.append("]);").toString()); //$NON-NLS-1$
                    batch = null;
                    inBatch = 0;
                }
            }
        }
        if (batch != null) {
            commands.add(batch.append("]);").toString()); //$NON-NLS-1$
        }
        return commands;
    }

    /**
     * The commands that show the markers of {@code plotted}, in its order, on
     * a page that created them: {@code track.clearVisibleMarkers();}, then
     * {@code track.showMarkers([...]);} per batch of {@value #BATCH_SIZE}
     * markers, each entry {@code [id, tour, checked]} ({@code L.KML.js:917-944}),
     * then the order label and the order of the tour in one command —
     * {@code track.tourOrder=...;track.orderVisibleMarkers();}, or, without a
     * marker, {@code track.tourOrder=...;doFullyLoaded();}, which shows the
     * label and the count of 0 (upstream #2237, inventory MP-05) — and last
     * {@code asyncCreatePaths();track.setAllRange(...);}, the range of the
     * view over the markers shown, as the legacy reload ends
     * ({@code MapCanvasOpenStreet.java:530-543,569-595}).
     *
     * @param checked   the marking of an item (the bookmarks of the case)
     * @param tourOrder the order label ({@link #tourOrderLabel}), not encoded
     */
    public static List<String> showCommands(List<GeoItem> plotted, Predicate<GeoItem> checked, String tourOrder) {
        List<String> commands = new ArrayList<>();
        commands.add("track.clearVisibleMarkers();"); //$NON-NLS-1$
        StringBuilder batch = null;
        int inBatch = 0;
        int tour = 0;
        float minLatitude = NO_MARKER_MIN;
        float minLongitude = NO_MARKER_MIN;
        float maxLatitude = NO_MARKER_MAX;
        float maxLongitude = NO_MARKER_MAX;
        for (GeoItem item : plotted) {
            String marked = Boolean.toString(checked.test(item));
            for (int location = 0; location < item.locations().size(); location++) {
                if (batch == null) {
                    batch = new StringBuilder("track.showMarkers(["); //$NON-NLS-1$
                } else {
                    batch.append(',');
                }
                batch.append('[').append(json(item.markerId(location))).append(',').append(tour++).append(',')
                        .append(marked).append(']');
                Location position = item.locations().get(location);
                minLatitude = Math.min(minLatitude, position.latitude());
                maxLatitude = Math.max(maxLatitude, position.latitude());
                minLongitude = Math.min(minLongitude, position.longitude());
                maxLongitude = Math.max(maxLongitude, position.longitude());
                if (++inBatch == BATCH_SIZE) {
                    commands.add(batch.append("]);").toString()); //$NON-NLS-1$
                    batch = null;
                    inBatch = 0;
                }
            }
        }
        if (batch != null) {
            commands.add(batch.append("]);").toString()); //$NON-NLS-1$
        }
        String label = "track.tourOrder=" + json(SimpleHTMLEncoder.htmlEncode(tourOrder)) + ";"; //$NON-NLS-1$ //$NON-NLS-2$
        commands.add(label + (tour > 0 ? "track.orderVisibleMarkers();" : "doFullyLoaded();")); //$NON-NLS-1$ //$NON-NLS-2$
        commands.add("asyncCreatePaths();track.setAllRange(" + number(minLongitude) + "," + number(minLatitude) + "," //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + number(maxLongitude) + "," + number(maxLatitude) + ");"); //$NON-NLS-1$ //$NON-NLS-2$
        return commands;
    }

    /**
     * The column of the order of the tour for the sort of the active result
     * set (legacy {@code App.getSortColumn}, {@code App.java:1642-1646}, through
     * {@code GetResultsJSWorker.java:105-113}): the field of the sort; the
     * header the legacy table gives the score and the bookmark columns
     * ({@link FieldGroups#legacyName}); and {@link BasicProps#ID} for the order
     * of the engine ({@code null}: the legacy table has no sort key, and
     * {@code getSortKeys().get(0)} fails into the catch) and for the column of
     * the check boxes (the legacy column 1, whose loaded column {@code -1}
     * fails the same way).
     */
    public static String sortColumn(String sortField) {
        if (sortField == null || ResultSorter.FIELD_CHECKED.equals(sortField)) {
            return BasicProps.ID;
        }
        return FieldGroups.legacyName(sortField);
    }

    /** Whether the order of the tour is descending: the legacy falls back to ascending with its column. */
    public static boolean isDescending(String sortField, boolean ascending) {
        return !ascending && sortField != null && !ResultSorter.FIELD_CHECKED.equals(sortField);
    }

    /**
     * The order label of the tour, as the legacy builds it
     * ({@code GetResultsJSWorker.java:115-119}): the column of the sort
     * ({@link #sortColumn}), with {@value #DESCENDING_SUFFIX} for a descending
     * one.
     */
    public static String tourOrderLabel(String sortField, boolean ascending) {
        return sortColumn(sortField) + (isDescending(sortField, ascending) ? DESCENDING_SUFFIX : ""); //$NON-NLS-1$
    }

    /** The description of the popups of the markers, from the catalog of the legacy map. */
    public static String markerDescription() {
        return Messages.getString(GEO_BUNDLE, DESCRIPTION_KEY);
    }

    /**
     * The item of a marker: {@code <source>_<id>} or {@code <source>_<id>_<n>},
     * with or without the prefix of the page ({@value #PAGE_ID_PREFIX}), as the
     * callbacks of the page give them; {@code null} for any other text. All the
     * markers of an item give the item (the legacy {@code getBaseGID}).
     */
    public static ItemId itemOf(String markerId) {
        if (markerId == null) {
            return null;
        }
        String id = markerId.startsWith(PAGE_ID_PREFIX) ? markerId.substring(PAGE_ID_PREFIX.length()) : markerId;
        String[] parts = id.split("_", -1); //$NON-NLS-1$
        if (parts.length != 2 && parts.length != 3) {
            return null;
        }
        try {
            int sourceId = Integer.parseInt(parts[0]);
            int itemId = Integer.parseInt(parts[1]);
            if (parts.length == 3) {
                Integer.parseInt(parts[2]);
            }
            return new ItemId(sourceId, itemId);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** A coordinate as the legacy map writes it ({@link Float#toString}): a JSON number. */
    static String number(float value) {
        return Float.toString(value);
    }

    /**
     * {@code value} as a JSON string ({@code null} as {@code null}) that is
     * ASCII and safe anywhere in a script of the page: quotes, backslashes,
     * control characters, {@code <}, {@code >}, {@code &}, {@code '}, U+2028,
     * U+2029 and every character above ASCII written as {@code \}{@code uXXXX}
     * (the rule of the shims of the web viewers, {@code BrowserShims.json}).
     * Every literal the map sends to its page goes through it (D-7 hardening,
     * DV-23).
     */
    public static String json(String value) {
        if (value == null) {
            return "null"; //$NON-NLS-1$
        }
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\""); //$NON-NLS-1$
                    break;
                case '\\':
                    out.append("\\\\"); //$NON-NLS-1$
                    break;
                case '\n':
                    out.append("\\n"); //$NON-NLS-1$
                    break;
                case '\r':
                    out.append("\\r"); //$NON-NLS-1$
                    break;
                case '\t':
                    out.append("\\t"); //$NON-NLS-1$
                    break;
                default:
                    if (c < 0x20 || c > 0x7e || c == '<' || c == '>' || c == '&' || c == '\'') {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c)); //$NON-NLS-1$
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.append('"').toString();
    }

    /** The JSON array of the strings {@code values}. */
    static String jsonArray(Collection<String> values) {
        StringBuilder out = new StringBuilder("["); //$NON-NLS-1$
        boolean first = true;
        for (String value : values) {
            if (!first) {
                out.append(',');
            }
            out.append(json(value));
            first = false;
        }
        return out.append(']').toString();
    }
}
