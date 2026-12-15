package iped.rcp.core.geo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import iped.rcp.api.ItemId;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoIndex.Location;
import iped.rcp.core.geo.GeoMarkerBatches.Marker;
import iped.rcp.core.metadata.FieldGroups;

/**
 * T137 (1/2), golden tests of the commands that put the markers on the map
 * page (inventory MP-05, MP-06, MP-07, MP-10; defects D-1, D-3 and D-5 of
 * research R15.7 corrected, D-7 hardened, divergences DV-92, DV-94, DV-96 and
 * DV-23): every location of an item is a marker of its own, with the same id
 * in the creation and in every display and a consecutive index of the tour;
 * every entry carries the marking of its item; the creation and the display go
 * in batches of 1000 markers; a display clears the markers shown before, and
 * the order label goes to {@code track.tourOrder}, HTML-encoded, in the same
 * command as and before {@code track.orderVisibleMarkers()} (or
 * {@code doFullyLoaded()} without a marker); the label is the legacy column of
 * the sort; and every literal is a JSON value that is ASCII and safe inside a
 * script, so the name of an item never runs as code.
 */
class GeoMarkerBatchesTest {

    private static final GeoItem SAO_PAULO = new GeoItem(0, 5, "S\u00e3o Paulo",
            List.of(new Location(-23.55f, -46.63f)));
    private static final GeoItem CHAT = new GeoItem(0, 7, "Chat",
            List.of(new Location(1f, 2f), new Location(3f, 4f), new Location(5f, 6f)));
    private static final GeoItem OTHER_CASE = new GeoItem(1, 3, "x<y", List.of(new Location(-10.5f, 20.25f)));

    // ------------------------------------------------------------------
    // ids and tour (D-1)

    @Test
    void everyLocationIsAMarkerWithAnIdOfItsOwnAndTheTourIsConsecutive() {
        List<Marker> markers = GeoMarkerBatches.markers(List.of(SAO_PAULO, CHAT, OTHER_CASE));
        List<String> ids = new ArrayList<>();
        List<Integer> tour = new ArrayList<>();
        for (Marker marker : markers) {
            ids.add(marker.markerId());
            tour.add(marker.tour());
        }
        assertEquals(List.of("0_5", "0_7_0", "0_7_1", "0_7_2", "1_3"), ids,
                "an item of one location keeps the legacy id, each location of an item of several has its own");
        assertEquals(List.of(0, 1, 2, 3, 4), tour, "the tour goes through every marker, in order");
        assertEquals(new Location(5f, 6f), markers.get(3).position());
        assertEquals(List.of("marker_0_7_0", "marker_0_7_1", "marker_0_7_2"), CHAT.pageIds(),
                "the page prefixes each id with marker_");
        assertEquals(List.of("0_5"), SAO_PAULO.markerIds());
    }

    @Test
    void theCreationListsEveryMarkerWithTheMarkingOfItsItem() {
        List<String> commands = GeoMarkerBatches.createCommands(List.of(SAO_PAULO, CHAT), item -> item == CHAT,
                "GPS Search Results.");
        assertEquals(List.of("track.createMarkers(["
                + "[\"0_5\",0,\"S\\u00e3o Paulo\",\"GPS Search Results.\",-23.55,-46.63,false,false],"
                + "[\"0_7_0\",1,\"Chat\",\"GPS Search Results.\",1.0,2.0,true,false],"
                + "[\"0_7_1\",2,\"Chat\",\"GPS Search Results.\",3.0,4.0,true,false],"
                + "[\"0_7_2\",3,\"Chat\",\"GPS Search Results.\",5.0,6.0,true,false]]);"), commands);
    }

    @Test
    void aDisplayClearsTheMarkersShownAndSetsTheOrderBeforeOrderingThem() {
        List<String> commands = GeoMarkerBatches.showCommands(List.of(CHAT, SAO_PAULO), item -> item == CHAT,
                GeoMarkerBatches.tourOrderLabel("name", false));
        assertEquals(List.of("track.clearVisibleMarkers();",
                "track.showMarkers([[\"0_7_0\",0,true],[\"0_7_1\",1,true],[\"0_7_2\",2,true],[\"0_5\",3,false]]);",
                "track.tourOrder=\"name-DESC\";track.orderVisibleMarkers();",
                "asyncCreatePaths();track.setAllRange(-46.63,-23.55,6.0,5.0);"), commands,
                "every entry of an item of several locations carries its marking (D-1); the order label goes in"
                        + " the command of orderVisibleMarkers, before it (D-5)");
        String order = commands.get(2);
        assertTrue(order.indexOf("track.tourOrder=") < order.indexOf("track.orderVisibleMarkers()"), order);
    }

    @Test
    void aDisplayWithoutMarkersShowsTheOrderAndTheCountOfZero() {
        List<String> commands = GeoMarkerBatches.showCommands(List.of(), item -> true,
                GeoMarkerBatches.tourOrderLabel(null, true));
        assertEquals(List.of("track.clearVisibleMarkers();", "track.tourOrder=\"id\";doFullyLoaded();",
                "asyncCreatePaths();track.setAllRange(190.0,190.0,-190.0,-190.0);"), commands,
                "no marker: doFullyLoaded shows the label and the count (upstream #2237, MP-05), and the legacy"
                        + " range never narrowed");
    }

    @Test
    void creationAndDisplayGoInBatchesOfAThousandMarkers() {
        List<GeoItem> items = new ArrayList<>();
        for (int id = 0; id < 1500; id++) {
            items.add(new GeoItem(0, 100 + id, "item " + id, List.of(new Location(id / 100f, -id / 100f))));
        }
        items.add(CHAT);
        List<String> created = GeoMarkerBatches.createCommands(items, item -> false, "d");
        assertEquals(2, created.size(), "1503 markers: two batches");
        assertEquals(1000, count(created.get(0), "\\[\"0_"));
        assertEquals(503, count(created.get(1), "\\[\"0_"));
        assertTrue(created.get(1).contains("[\"0_7_2\",1502,"), "the tour goes on across the batches");

        List<String> shown = GeoMarkerBatches.showCommands(items, item -> false, "id");
        assertEquals(5, shown.size(), "clear, two batches, the order and the range");
        assertEquals(1000, count(shown.get(1), "\\[\"0_"));
        assertEquals(503, count(shown.get(2), "\\[\"0_"));
        assertTrue(shown.get(2).endsWith("[\"0_7_2\",1502,false]]);"), shown.get(2));
    }

    // ------------------------------------------------------------------
    // the order label (D-5)

    @Test
    void theOrderLabelIsTheLegacyColumnOfTheSort() {
        assertEquals("id", GeoMarkerBatches.tourOrderLabel(null, true), "no sort key: the legacy falls back to id");
        assertEquals("id", GeoMarkerBatches.tourOrderLabel(null, false));
        assertEquals("name", GeoMarkerBatches.tourOrderLabel("name", true));
        assertEquals("created-DESC", GeoMarkerBatches.tourOrderLabel("created", false));
        assertEquals("id", GeoMarkerBatches.tourOrderLabel("$checked", false),
                "the check box column: the legacy falls back to id, ascending");
        assertEquals(FieldGroups.legacyName(FieldGroups.SCORE) + "-DESC",
                GeoMarkerBatches.tourOrderLabel(FieldGroups.SCORE, false), "the header of the score column");
        assertEquals(FieldGroups.legacyName(FieldGroups.BOOKMARK),
                GeoMarkerBatches.tourOrderLabel(FieldGroups.BOOKMARK, true));
    }

    @Test
    void theOrderLabelGoesHtmlEncodedAsAJsonString() {
        String field = "<img src=x onerror=window.app.markerMouseClickedBF('0_5',1,'')>";
        String command = GeoMarkerBatches.showCommands(List.of(SAO_PAULO), item -> false,
                GeoMarkerBatches.tourOrderLabel(field, true)).get(2);
        assertEquals("track.tourOrder=\"\\u0026lt;img src=x onerror=window.app.markerMouseClickedBF(\\u0026#39;0_5"
                + "\\u0026#39;,1,\\u0026#39;\\u0026#39;)\\u0026gt;\";track.orderVisibleMarkers();", command,
                "the page puts the label in innerHTML: it goes HTML-encoded (D-7 hardening, DV-23)");
        assertFalse(command.contains("<"), command);
        assertFalse(command.contains("'"), command);
    }

    // ------------------------------------------------------------------
    // literals (D-7)

    @Test
    void theNameOfAnItemNeverRunsAsCode() {
        GeoItem hostile = new GeoItem(0, 9, "</script><script>window.app.selectMarkerBF(['0_9'])</script>\u2028'\"\\",
                List.of(new Location(1.5f, 2.5f)));
        String command = GeoMarkerBatches.createCommands(List.of(hostile), item -> false, "d").get(0);
        assertFalse(command.contains("<"), command);
        assertFalse(command.contains(">"), command);
        assertFalse(command.contains("'"), command);
        assertFalse(command.contains("\u2028"), command);
        assertTrue(command.contains("\"\\u0026lt;/script\\u0026gt;\\u0026lt;script\\u0026gt;"), command);
        for (char c : command.toCharArray()) {
            assertTrue(c >= 0x20 && c < 0x7f, "ASCII only: " + (int) c);
        }
    }

    @Test
    void jsonStringsAreAsciiAndSafeInAScript() {
        assertEquals("null", GeoMarkerBatches.json(null));
        assertEquals("\"a\\\"b\\\\c\\n\\r\\t\"", GeoMarkerBatches.json("a\"b\\c\n\r\t"));
        assertEquals("\"\\u003c/script\\u003e\\u0026\\u0027\\u2028\\u00e9\"",
                GeoMarkerBatches.json("</script>&'\u2028\u00e9"));
        assertEquals("[\"a\",\"b\"]", GeoMarkerBatches.jsonArray(List.of("a", "b")));
        assertEquals("[]", GeoMarkerBatches.jsonArray(Set.of()));
    }

    // ------------------------------------------------------------------
    // the markers of an item

    @Test
    void everyMarkerOfAnItemGivesTheItem() {
        assertEquals(new ItemId(0, 7), GeoMarkerBatches.itemOf("marker_0_7_2"));
        assertEquals(new ItemId(0, 7), GeoMarkerBatches.itemOf("0_7_0"));
        assertEquals(new ItemId(3, 5), GeoMarkerBatches.itemOf("marker_3_5"));
        assertNull(GeoMarkerBatches.itemOf("marker_x_5"));
        assertNull(GeoMarkerBatches.itemOf("0_7_1_2"));
        assertNull(GeoMarkerBatches.itemOf("0"));
        assertNull(GeoMarkerBatches.itemOf(null));
        assertNull(GeoMarkerBatches.itemOf("marker_0_7_x"));
    }

    @Test
    void aLocationParsesAsTheLegacyMapParsesIt() {
        assertEquals(new Location(-43.2307f, -22.9f), Location.parse(" -043.2307 ; -22.9"));
        assertEquals(new Location(1f, 2f), Location.parse("1;2;100"));
        assertNull(Location.parse("1"));
        assertNull(Location.parse("a;b"));
        assertNull(Location.parse("NaN;1"));
        assertNull(Location.parse(null));
        assertEquals("-43.2307", GeoMarkerBatches.number(Location.parse("-043.2307;1").latitude()),
                "written as the legacy writes it (Float.toString)");
    }

    private static int count(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }
}
