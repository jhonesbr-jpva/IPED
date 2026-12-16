package iped.rcp.core.geo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.store.AlreadyClosedException;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.geo.parsers.GeofileParser;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.session.SessionClosedException;

/**
 * What the map shows for the lead item of the table (task T137; inventory
 * MP-10; defects D-1 and D-9 of research R15.7 corrected, D-7 hardened): the
 * marker the toolbar navigates from, the trail of the item when its parent is
 * a track, and its GeoJSON feature.
 *
 * <ul>
 * <li><b>Lead marker</b>: the first marker of the lead item
 * ({@code track.updateLeadMarker}, {@code L.KML.js:693-701}); the navigation
 * of the toolbar (first, previous, next, last) goes on from it through every
 * marker of an item of several locations (defect D-1 corrected: the legacy
 * looked for a marker without the location, which those items do not have,
 * {@code MapViewer.java:193}). A lead without a location has none, as in the
 * legacy, where the page finds no marker for it.</li>
 * <li><b>Trail</b>: when the parent of the lead item is a track
 * ({@link GeofileParser#ISTRACK} {@code "1"}), the items of that parent by
 * name, joined by a line ({@code track.drawPolyline}, {@code L.KML.js:885-916};
 * legacy {@code AppMapPanel.getTrackSiblings}, {@code :499-531}); an item of
 * several locations joins it by its first location (D-1 corrected). An item of
 * the parent without a location keeps its legacy id, which names no marker:
 * the page draws no trail then, as in the legacy.</li>
 * <li><b>Feature</b> (defect D-9 corrected): every change of the lead takes the
 * feature of the previous lead off ({@code track.hideLastFeature}) and draws
 * the feature of the new one ({@link GeofileParser#FEATURE_STRING}) only when
 * it has one; the legacy changed it only when the new lead had a feature
 * ({@code AppMapMarkerEventListener.java:54-57}), so the feature of the
 * previous lead stayed (divergence DV-98). The feature goes to the page as a
 * JSON string that the page parses ({@code JSON.parse}), never as code (D-7
 * hardening, divergence DV-23; the legacy concatenated it into the script,
 * {@code MapCanvasOpenStreet.java:645}).</li>
 * </ul>
 *
 * @param item         the lead item
 * @param leadPageId   the first marker of the lead item as the page names it,
 *                     or {@code null} when the item has no location
 * @param trailIds     the markers of the trail, without the prefix of the page
 *                     ({@code track.drawPolyline} adds it), in the order of
 *                     the names; empty without a track
 * @param featureJson  the GeoJSON feature of the lead in strict JSON
 *                     ({@link #featureJson}), or {@code null}
 */
public record GeoLeadInfo(ItemId item, String leadPageId, List<String> trailIds, String featureJson) {

    /** The stored field of the GeoJSON feature of an item ({@link GeofileParser#FEATURE_STRING}). */
    public static final String FEATURE_FIELD = GeofileParser.FEATURE_STRING;

    /** The stored field that marks a track, {@code "1"} ({@link GeofileParser#ISTRACK}). */
    public static final String TRACK_FIELD = GeofileParser.ISTRACK;

    /** The stored fields of the lead item the map reads. */
    private static final Set<String> LEAD_FIELDS = Set.of(BasicProps.PARENTID, FEATURE_FIELD);

    /** The stored field of the parent of the lead item the map reads. */
    private static final Set<String> PARENT_FIELDS = Set.of(TRACK_FIELD);

    /** The sort of the items of a track (legacy {@code AppMapPanel.trackSortFields}). */
    private static final String[] TRAIL_SORT = { BasicProps.NAME };

    /**
     * The shortest feature the legacy draws: it draws a text longer than 3
     * characters ({@code MapCanvasOpenStreet.java:644}).
     */
    static final int MIN_FEATURE_LENGTH = 4;

    public GeoLeadInfo {
        trailIds = trailIds == null ? List.of() : List.copyOf(trailIds);
    }

    /**
     * What the map shows for the lead item {@code lead} of the table, read
     * from {@code source} (the source {@code index} was read from). Blocking:
     * a Job of the caller.
     *
     * @throws SessionClosedException when the source closed meanwhile (a
     *                                cancellation)
     * @throws IOException            when the index cannot be read
     */
    public static GeoLeadInfo of(IPEDMultiSource source, GeoIndex index, ItemId lead) throws IOException {
        GeoItem geo = index == null ? null : index.get(lead);
        String leadPageId = geo == null ? null : GeoMarkerBatches.PAGE_ID_PREFIX + geo.markerId(0);
        try {
            int luceneId = source.getLuceneId(new iped.engine.data.ItemId(lead.sourceId(), lead.id()));
            if (luceneId < 0) {
                return new GeoLeadInfo(lead, leadPageId, List.of(), null);
            }
            Document doc = source.getSearcher().doc(luceneId, LEAD_FIELDS);
            String feature = featureJson(doc.get(FEATURE_FIELD));
            List<String> trail = trail(source, index, lead, doc.get(BasicProps.PARENTID));
            return new GeoLeadInfo(lead, leadPageId, trail, feature);
        } catch (AlreadyClosedException e) {
            throw new SessionClosedException("The source closed while the lead item of the map was read", e); //$NON-NLS-1$
        }
    }

    /**
     * The markers of the trail of an item whose parent is {@code parentId}:
     * the items of the parent by name when the parent is a track, else none.
     */
    private static List<String> trail(IPEDMultiSource source, GeoIndex index, ItemId lead, String parentId)
            throws IOException {
        if (parentId == null) {
            return List.of();
        }
        int parent;
        try {
            parent = Integer.parseInt(parentId.trim());
        } catch (NumberFormatException e) {
            return List.of();
        }
        int parentLuceneId = source.getLuceneId(new iped.engine.data.ItemId(lead.sourceId(), parent));
        if (parentLuceneId < 0) {
            return List.of();
        }
        Document parentDoc = source.getSearcher().doc(parentLuceneId, PARENT_FIELDS);
        if (!"1".equals(parentDoc.get(TRACK_FIELD))) { //$NON-NLS-1$
            return List.of();
        }
        // the legacy query of the items of the track, sorted by name
        MultiSearchResult siblings = new IPEDSearcher(source, BasicProps.PARENTID + ":" + parentId, TRAIL_SORT) //$NON-NLS-1$
                .multiSearch();
        List<String> trail = new ArrayList<>(siblings.getLength());
        for (int i = 0; i < siblings.getLength(); i++) {
            IItemId sibling = siblings.getItem(i);
            GeoItem geo = index == null ? null : index.get(sibling);
            trail.add(geo != null ? geo.markerId(0) : sibling.getSourceId() + "_" + sibling.getId()); //$NON-NLS-1$
        }
        return trail;
    }

    /**
     * The feature {@code featureString} in strict JSON, which the page parses,
     * or {@code null} when there is none to draw (shorter than the legacy
     * draws). The feature of a track folder is the array the engine writes
     * with a comma after each feature ({@code GeofileParser.folderParser}),
     * valid as the JavaScript code the legacy ran but not as JSON: that last
     * comma goes. Any other text goes as it is, and the page draws nothing
     * from a text it cannot parse.
     */
    public static String featureJson(String featureString) {
        if (featureString == null || featureString.length() < MIN_FEATURE_LENGTH) {
            return null;
        }
        String feature = featureString.strip();
        if (feature.startsWith("[") && feature.endsWith("]")) { //$NON-NLS-1$ //$NON-NLS-2$
            String body = feature.substring(0, feature.length() - 1).stripTrailing();
            if (body.endsWith(",")) { //$NON-NLS-1$
                feature = body.substring(0, body.length() - 1).stripTrailing() + "]"; //$NON-NLS-1$
            }
        }
        return feature;
    }

    /**
     * The command of the change of the lead item, run after the highlight and
     * the marking ({@link GeoSelectionRules}):
     * {@code track.updateLeadMarker(<id>);}, then, with a trail,
     * {@code try{track.drawPolyline([...]);}catch(e){alert(e);}}, then always
     * {@code try{track.hideLastFeature();}} and, with a feature,
     * {@code track.drawFeature(JSON.parse(<the feature as a JSON string>));},
     * closed by {@code }catch(e){alert(e);}} (the page logs what it cannot
     * draw, as the legacy {@code MapCanvasOpenStreet.java:621-656}).
     */
    public String command() {
        return "track.updateLeadMarker(" + GeoMarkerBatches.json(leadPageId) + ");" + trailAndFeatureCommand(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * {@link #command()} without {@code track.updateLeadMarker}: after a click
     * on a marker, which the page already made its lead marker, the legacy map
     * draws the trail and the feature of the lead item of the table without
     * moving the lead marker ({@code AppMapMarkerEventListener.java:36-57}).
     */
    public String trailAndFeatureCommand() {
        StringBuilder command = new StringBuilder();
        if (!trailIds.isEmpty()) {
            command.append("try{track.drawPolyline(").append(GeoMarkerBatches.jsonArray(trailIds)) //$NON-NLS-1$
                    .append(");}catch(e){alert(e);}"); //$NON-NLS-1$
        }
        command.append("try{track.hideLastFeature();"); //$NON-NLS-1$
        if (featureJson != null) {
            command.append("track.drawFeature(JSON.parse(").append(GeoMarkerBatches.json(featureJson)).append("));"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return command.append("}catch(e){alert(e);}").toString(); //$NON-NLS-1$
    }
}
