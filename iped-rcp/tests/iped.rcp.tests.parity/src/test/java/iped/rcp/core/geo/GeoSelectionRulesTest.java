package iped.rcp.core.geo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoIndex.Location;
import iped.rcp.core.geo.GeoSelectionRules.TableSelection;
import iped.rcp.core.session.SourceSnapshot;

/**
 * T137 (1/2), golden tests of what the map plots and highlights and of how
 * its clicks select in the table (inventory MP-01, MP-07, MP-08, MP-09;
 * defects D-1, D-2 and D-3 of research R15.7 corrected, divergences DV-92,
 * DV-93 and DV-94): the plotted items are the geo-referenced items of the
 * active result in the order of the table, each once; the highlight is the
 * whole selection of the table, and a selection without a geo-referenced item
 * keeps the one the map has; the marking reaches every marker of an item; a
 * click on a marker, Shift, Ctrl and the area select as the Swing map.
 */
class GeoSelectionRulesTest {

    private static final GeoItem ONE = item(0, 1, 1);
    private static final GeoItem THREE = item(0, 3, 3);
    private static final GeoItem SEVEN = item(0, 7, 1);
    private static final GeoItem OTHER_CASE = item(1, 3, 2);
    private static final GeoIndex INDEX = GeoIndex.of(new SourceSnapshot(null, null),
            List.of(SEVEN, ONE, OTHER_CASE, THREE));

    // ------------------------------------------------------------------
    // the plotted items (D-3)

    @Test
    void thePlottedItemsAreTheGeoItemsOfTheActiveResultInTheOrderOfTheTable() {
        // rows of the table: item 9 has no location, item 3 comes twice (the timeline view)
        MultiSearchResult rows = rows(id(0, 9), id(1, 3), id(0, 3), id(0, 9), id(0, 3), id(0, 7));
        List<GeoItem> plotted = GeoSelectionRules.plotted(rows, INDEX, () -> false);
        assertEquals(List.of(OTHER_CASE, THREE, SEVEN), plotted,
                "the geo items of the rows, in their order, each at its first row; item 1 is not in the result");
        assertEquals(List.of(), GeoSelectionRules.plotted(rows(), INDEX, null));
        assertEquals(List.of(), GeoSelectionRules.plotted(null, INDEX, null));
        assertEquals(List.of(), GeoSelectionRules.plotted(rows, GeoIndex.of(new SourceSnapshot(null, null),
                List.of()), null));
        assertThrows(CancellationException.class, () -> GeoSelectionRules.plotted(rows, INDEX, () -> true));
    }

    // ------------------------------------------------------------------
    // the highlight (D-2)

    @Test
    void theHighlightIsTheWholeSelectionOfTheTable() {
        // the selection moves from the row of item 3 to the row of item 7: only 7 stays highlighted
        List<GeoItem> before = GeoSelectionRules.highlighted(List.of(new ItemId(0, 3)), INDEX);
        assertEquals(List.of(THREE), before);
        List<GeoItem> after = GeoSelectionRules.highlighted(List.of(new ItemId(0, 7)), INDEX);
        assertEquals(List.of(SEVEN), after, "not the rows between the two (the legacy range of the event)");
        assertEquals("track.deselectAll();track.selecionaMarcador([\"marker_0_7\"],'true',false);"
                + "track.centralizaSelecao();", GeoSelectionRules.highlightCommand(after));

        // a Ctrl+click adds a row: both stay highlighted, every marker of the item of several locations
        List<GeoItem> both = GeoSelectionRules.highlighted(List.of(new ItemId(0, 3), new ItemId(0, 7)), INDEX);
        assertEquals(List.of(THREE, SEVEN), both);
        assertEquals("track.deselectAll();track.selecionaMarcador([\"marker_0_3_0\",\"marker_0_3_1\","
                + "\"marker_0_3_2\",\"marker_0_7\"],'true',false);track.centralizaSelecao();",
                GeoSelectionRules.highlightCommand(both));
    }

    @Test
    void aSelectionWithoutGeoItemsKeepsTheHighlight() {
        List<GeoItem> none = GeoSelectionRules.highlighted(List.of(new ItemId(0, 9), new ItemId(5, 5)), INDEX);
        assertEquals(List.of(), none);
        assertNull(GeoSelectionRules.highlightCommand(none), "nothing to send: the highlight stays (MP-08)");
        assertNull(GeoSelectionRules.highlightCommand(null));
        assertEquals(List.of(), GeoSelectionRules.highlighted(List.of(), INDEX));
        assertEquals(List.of(), GeoSelectionRules.highlighted(null, INDEX));
        assertEquals("track.deselectAll();", GeoSelectionRules.clearHighlightCommand(),
                "an empty result clears the highlight (the legacy clearSelection)");
        assertEquals(List.of(THREE), GeoSelectionRules.highlighted(
                List.of(new ItemId(0, 3), new ItemId(0, 3), new ItemId(0, 9)), INDEX), "each item once");
    }

    // ------------------------------------------------------------------
    // the marking (MP-09, D-1)

    @Test
    void theMarkingReachesEveryMarkerOfAnItem() {
        assertEquals("track.checkMarcador([\"marker_0_3_0\",\"marker_0_3_1\",\"marker_0_3_2\"],'true',false);"
                + "track.checkMarcador([\"marker_0_7\",\"marker_1_3_0\",\"marker_1_3_1\"],'false',false);",
                GeoSelectionRules.checkCommand(List.of(THREE), List.of(SEVEN, OTHER_CASE)));
        assertEquals("track.checkMarcador([\"marker_0_1\"],'false',false);",
                GeoSelectionRules.checkCommand(List.of(), List.of(ONE)));
        assertNull(GeoSelectionRules.checkCommand(List.of(), null));
    }

    // ------------------------------------------------------------------
    // the clicks of the map (MP-08)

    @Test
    void aClickOnAMarkerSelectsAsTheSwingMap() {
        ItemId a = new ItemId(0, 1);
        ItemId b = new ItemId(0, 3);
        ItemId c = new ItemId(0, 7);
        assertEquals(new TableSelection(List.of(b), b), GeoSelectionRules.afterMarkerClick(List.of(a), b, false, false),
                "a click selects the item alone");
        assertEquals(new TableSelection(List.of(), null),
                GeoSelectionRules.afterMarkerClick(List.of(a, b), b, false, false),
                "a click on a selected item clears the selection");
        assertEquals(new TableSelection(List.of(a, c), c), GeoSelectionRules.afterMarkerClick(List.of(a), c, true, false),
                "Shift adds the item");
        assertEquals(new TableSelection(List.of(a, c), c),
                GeoSelectionRules.afterMarkerClick(List.of(a, b, c), b, true, false), "Shift takes a selected item out");
        assertEquals(new TableSelection(List.of(), null), GeoSelectionRules.afterMarkerClick(List.of(b), b, true, false));
        assertNull(GeoSelectionRules.afterMarkerClick(List.of(a), b, false, true), "Ctrl marks, the selection stays");
        assertNull(GeoSelectionRules.afterMarkerClick(List.of(a), b, true, true));
        assertNull(GeoSelectionRules.afterMarkerClick(List.of(a), null, false, false));
        assertEquals(new TableSelection(List.of(b), b), GeoSelectionRules.afterMarkerClick(null, b, false, false));
    }

    @Test
    void anAreaAddsItsItemsToTheSelectionInTheOrderOfTheTable() {
        ItemId one = ONE.itemId();
        ItemId three = THREE.itemId();
        ItemId seven = SEVEN.itemId();
        List<GeoItem> plotted = List.of(SEVEN, ONE, THREE);
        // the page gives an item once per marker, each marker twice, and an item that is not plotted
        List<ItemId> picked = new ArrayList<>(List.of(three, three, three, one, one, new ItemId(4, 4)));
        TableSelection after = GeoSelectionRules.afterAreaPick(List.of(seven), seven, picked, plotted);
        assertEquals(List.of(seven, one, three), after.items(), "added after the selection, in the order of the table");
        assertEquals(three, after.active());
        TableSelection nothing = GeoSelectionRules.afterAreaPick(List.of(seven), seven, List.of(seven), plotted);
        assertEquals(new TableSelection(List.of(seven), seven), nothing, "an area of selected items changes nothing");
        assertEquals(new TableSelection(List.of(), null), GeoSelectionRules.afterAreaPick(null, null, null, null));
    }

    @Test
    void theItemsOfAnIndexAreFoundBySourceAndId() {
        assertEquals(THREE, INDEX.get(0, 3));
        assertEquals(OTHER_CASE, INDEX.get(new ItemId(1, 3)));
        assertEquals(SEVEN, INDEX.get(id(0, 7)));
        assertNull(INDEX.get(0, 9));
        assertNull(INDEX.get((ItemId) null));
        assertEquals(4, INDEX.size());
        assertEquals(1 + 3 + 1 + 2, INDEX.markerCount());
        assertEquals(List.of(SEVEN, ONE, OTHER_CASE, THREE), new ArrayList<>(INDEX.items()), "in the order of the query");
        assertTrue(INDEX.itemsNotIn(INDEX).isEmpty());
        assertEquals(4, INDEX.itemsNotIn(null).size());
    }

    private static GeoItem item(int sourceId, int id, int locations) {
        List<Location> list = new ArrayList<>();
        for (int i = 0; i < locations; i++) {
            list.add(new Location(sourceId + id + i, -(sourceId + id + i)));
        }
        return new GeoItem(sourceId, id, "item " + sourceId + "_" + id, list);
    }

    private static IItemId id(int sourceId, int id) {
        return new iped.engine.data.ItemId(sourceId, id);
    }

    private static MultiSearchResult rows(IItemId... ids) {
        return new MultiSearchResult(ids, new float[ids.length]);
    }
}
