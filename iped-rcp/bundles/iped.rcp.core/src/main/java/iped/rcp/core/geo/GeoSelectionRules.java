package iped.rcp.core.geo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import iped.data.IItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.core.geo.GeoIndex.GeoItem;

/**
 * What the map plots and highlights, and how its clicks select in the table
 * (task T137; inventory MP-01, MP-07, MP-08 and MP-09; defects D-2 and D-3 of
 * research R15.7 corrected).
 *
 * <ul>
 * <li><b>Plotted items</b> ({@link #plotted}, defect D-3 corrected): the
 * geo-referenced items of the active result, which the filters of the UI
 * already narrowed, in the order of the table, each once (the timeline view
 * lists an item once per time stamp: its markers come at its first row), from
 * the first display on. The legacy first display plots every geo-referenced
 * item of the case in the order of the search
 * ({@code GetResultsJSWorker.java:343-348}; divergence DV-94).</li>
 * <li><b>Highlight</b> ({@link #highlighted}, {@link #highlightCommand}, defect
 * D-2 corrected): after each change of the selection of the table, the
 * markers of every geo-referenced item of the whole selection, recentered on
 * them; a selection without a geo-referenced item keeps the highlight it
 * found (inventory MP-08, as the legacy), and an empty result clears it
 * ({@code MapViewer.java:210-212}). The legacy highlights the rows of the
 * range of the selection event, selected or not
 * ({@code MapViewer.java:213-227}; divergence DV-93): moving the selection
 * from row 3 to row 7 highlighted rows 3 to 7.</li>
 * <li><b>Marking</b> ({@link #checkCommand}, inventory MP-09): the icons of
 * every marker of the items whose marking changed.</li>
 * <li><b>Clicks of the map</b> ({@link #afterMarkerClick},
 * {@link #afterAreaPick}, inventory MP-08): the selection of the table after a
 * click on a marker — exclusive, or nothing if the item was selected; with
 * Shift, the item toggled; with Ctrl, no change (the click marks the item,
 * {@code checkMarkerBF}) — and after a selection by area or radius, which
 * adds the items to the selection ({@code AppMapMarkerEventListener.java:22-79},
 * {@code AppMapSelectionListener.java:21-44}). All the markers of an item
 * stand for it (defect D-1 corrected).</li>
 * </ul>
 *
 * <p>
 * The commands are scripts for the {@code track} of the page
 * ({@code L.KML.js:330-364,426-428,682-692}), literals in JSON (D-7 hardening,
 * DV-23); the bridge of the map runs a highlight before a marking and both
 * before the change of the lead item ({@link GeoLeadInfo}), the order of the
 * legacy {@code MapCanvasOpenStreet.update} ({@code :347-467}). No toolkit, no
 * state: any thread.
 */
public final class GeoSelectionRules {

    /** Rows of the result between two checks of the cancel. */
    private static final int CHECK_EVERY = 4096;

    private GeoSelectionRules() {
    }

    /**
     * A selection of the table: its items, in order, and the item the viewers
     * show ({@code null} when the selection is empty).
     */
    public record TableSelection(List<ItemId> items, ItemId active) {

        public TableSelection {
            items = List.copyOf(items);
        }
    }

    /**
     * The plotted items (defect D-3 corrected): the items of {@code result},
     * the active result in the order of the table, that {@code index} has, each
     * at its first row.
     *
     * @param canceled the cancel of the caller (a Job), checked between rows
     * @throws CancellationException when {@code canceled} says so
     */
    public static List<GeoItem> plotted(MultiSearchResult result, GeoIndex index, BooleanSupplier canceled) {
        List<GeoItem> plotted = new ArrayList<>();
        if (result == null || index == null || index.size() == 0) {
            return plotted;
        }
        Set<Long> seen = new HashSet<>();
        int rows = result.getLength();
        for (int row = 0; row < rows; row++) {
            if (row % CHECK_EVERY == 0 && canceled != null && canceled.getAsBoolean()) {
                throw new CancellationException("The plotted items of the map were canceled"); //$NON-NLS-1$
            }
            IItemId item = result.getItem(row);
            GeoItem geo = index.get(item);
            if (geo != null && seen.add(geo.key())) {
                plotted.add(geo);
            }
        }
        return plotted;
    }

    /**
     * The highlighted items for the selection {@code selection} of the table
     * (defect D-2 corrected): its geo-referenced items, in its order, each
     * once; empty when it has none, which keeps the highlight the map has.
     */
    public static List<GeoItem> highlighted(Collection<ItemId> selection, GeoIndex index) {
        Map<Long, GeoItem> highlighted = new LinkedHashMap<>();
        if (selection == null || index == null) {
            return new ArrayList<>();
        }
        for (ItemId item : selection) {
            GeoItem geo = index.get(item);
            if (geo != null) {
                highlighted.putIfAbsent(geo.key(), geo);
            }
        }
        return new ArrayList<>(highlighted.values());
    }

    /**
     * The command that highlights the markers of {@code items} and only them,
     * and recenters the map on them ({@code setView} for one marker,
     * {@code fitBounds} for more, {@code L.KML.js:407-428}):
     * {@code track.deselectAll();track.selecionaMarcador([...],'true',false);track.centralizaSelecao();},
     * every marker of every item; {@code null} when {@code items} is empty
     * (the highlight stays as it is, inventory MP-08).
     */
    public static String highlightCommand(List<GeoItem> items) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        return "track.deselectAll();track.selecionaMarcador(" + GeoMarkerBatches.jsonArray(pageIds(items)) //$NON-NLS-1$
                + ",'true',false);track.centralizaSelecao();"; //$NON-NLS-1$
    }

    /**
     * The command that takes the highlight off every marker: the empty
     * result ({@code MapViewer.java:210-212}, the legacy {@code clearSelection}).
     */
    public static String clearHighlightCommand() {
        return "track.deselectAll();"; //$NON-NLS-1$
    }

    /**
     * The command that sets the marking of the markers of {@code checked} and
     * of {@code unchecked} (inventory MP-09; {@code L.KML.js:354-364}): every
     * marker of every item (defect D-1 corrected: the legacy marked only a
     * marker without the location, which the items of several locations do
     * not have, and the error stopped the marking of the rest of the batch);
     * {@code null} when both are empty.
     */
    public static String checkCommand(Collection<GeoItem> checked, Collection<GeoItem> unchecked) {
        StringBuilder command = new StringBuilder();
        if (checked != null && !checked.isEmpty()) {
            command.append("track.checkMarcador(").append(GeoMarkerBatches.jsonArray(pageIds(checked))) //$NON-NLS-1$
                    .append(",'true',false);"); //$NON-NLS-1$
        }
        if (unchecked != null && !unchecked.isEmpty()) {
            command.append("track.checkMarcador(").append(GeoMarkerBatches.jsonArray(pageIds(unchecked))) //$NON-NLS-1$
                    .append(",'false',false);"); //$NON-NLS-1$
        }
        return command.length() == 0 ? null : command.toString();
    }

    /**
     * The selection of the table after a click on a marker of {@code clicked}
     * (the legacy {@code AppMapMarkerEventListener.onClicked} and
     * {@code doTableSelection}, {@code :22-79}): with Ctrl, {@code null} (no
     * change: the click toggles the marking of the item); with Shift, the item
     * toggled in {@code current}; else the item alone, or nothing when it was
     * selected. The item shown is the clicked one when it stays selected, else
     * the last item of the selection.
     */
    public static TableSelection afterMarkerClick(List<ItemId> current, ItemId clicked, boolean shift,
            boolean ctrl) {
        if (ctrl || clicked == null) {
            return null;
        }
        List<ItemId> selected = current == null ? List.of() : current;
        boolean wasSelected = selected.contains(clicked);
        List<ItemId> next = new ArrayList<>();
        if (shift) {
            for (ItemId item : selected) {
                if (!item.equals(clicked)) {
                    next.add(item);
                }
            }
            if (!wasSelected) {
                next.add(clicked);
            }
        } else if (!wasSelected) {
            next.add(clicked);
        }
        ItemId active = next.contains(clicked) ? clicked : next.isEmpty() ? null : next.get(next.size() - 1);
        return new TableSelection(next, active);
    }

    /**
     * The selection of the table after a selection by area or radius that
     * picked the markers of {@code picked} (the legacy
     * {@code AppMapSelectionListener.OnSelect}, {@code :21-44}): {@code current}
     * and then the picked items it does not have, in the order of
     * {@code plotted} (the order of the table), each once; the page may give
     * an item more than once (several markers, and its {@code markers} array
     * lists each marker twice, {@code L.KML.js:739,950}). The item shown is the
     * last one added, else the one of {@code current}.
     *
     * @param currentActive the item the viewers show now, or {@code null}
     */
    public static TableSelection afterAreaPick(List<ItemId> current, ItemId currentActive,
            Collection<ItemId> picked, List<GeoItem> plotted) {
        Set<ItemId> next = new LinkedHashSet<>(current == null ? List.of() : current);
        Set<ItemId> wanted = new HashSet<>(picked == null ? List.of() : picked);
        ItemId active = currentActive;
        if (plotted != null) {
            for (GeoItem item : plotted) {
                ItemId id = item.itemId();
                if (wanted.contains(id) && next.add(id)) {
                    active = id;
                }
            }
        }
        return new TableSelection(new ArrayList<>(next), active);
    }

    /** Every marker of {@code items}, as the page names them. */
    private static List<String> pageIds(Collection<GeoItem> items) {
        List<String> ids = new ArrayList<>();
        for (GeoItem item : items) {
            ids.addAll(item.pageIds());
        }
        return ids;
    }
}
