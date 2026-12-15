package iped.rcp.core.geo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import iped.rcp.api.ItemId;

/**
 * T137 (1/2), golden tests of the command of a change of the lead item of the
 * map (inventory MP-10; defects D-1 and D-9 of research R15.7 corrected, D-7
 * hardened; divergences DV-92, DV-98 and DV-23): the command always takes the
 * feature of the previous lead off ({@code track.hideLastFeature()}) and draws
 * the feature of the new lead only when it has one, as a JSON string the page
 * parses; the trail goes through the first marker of each item; the feature of
 * a track folder, written by the engine with a comma after its last feature,
 * goes as strict JSON.
 */
class GeoLeadInfoTest {

    private static final ItemId LEAD = new ItemId(0, 8);

    @Test
    void everyChangeOfTheLeadTakesTheFeatureOfThePreviousLeadOff() {
        String withoutFeature = new GeoLeadInfo(LEAD, "marker_0_8", List.of(), null).command();
        assertEquals("track.updateLeadMarker(\"marker_0_8\");try{track.hideLastFeature();}catch(e){alert(e);}",
                withoutFeature, "a lead without a feature takes the feature of the previous one off (D-9)");

        String feature = "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[1.0,2.0]}}";
        String withFeature = new GeoLeadInfo(LEAD, "marker_0_8", List.of(), feature).command();
        assertEquals("track.updateLeadMarker(\"marker_0_8\");try{track.hideLastFeature();track.drawFeature("
                + "JSON.parse(" + GeoMarkerBatches.json(feature) + "));}catch(e){alert(e);}", withFeature);
        assertTrue(withFeature.indexOf("track.hideLastFeature()") < withFeature.indexOf("track.drawFeature("),
                withFeature);
    }

    @Test
    void theTrailGoesThroughTheFirstMarkerOfEachItem() {
        String command = new GeoLeadInfo(LEAD, null, List.of("0_9", "0_8", "0_7_0", "0_6"), null).command();
        assertEquals("track.updateLeadMarker(null);try{track.drawPolyline([\"0_9\",\"0_8\",\"0_7_0\",\"0_6\"]);}"
                + "catch(e){alert(e);}try{track.hideLastFeature();}catch(e){alert(e);}", command,
                "a lead without a location names no marker, as the legacy; drawPolyline adds the prefix");
        assertEquals(List.of(), new GeoLeadInfo(LEAD, null, null, null).trailIds());
    }

    @Test
    void theFeatureOfATrackFolderGoesAsStrictJson() {
        // the array GeofileParser.folderParser writes: a comma after each feature
        String folder = "[{\"type\":\"Feature\",\"id\":\"a\"},{\"type\":\"Feature\",\"id\":\"b\"},]";
        String json = GeoLeadInfo.featureJson(folder);
        assertEquals("[{\"type\":\"Feature\",\"id\":\"a\"},{\"type\":\"Feature\",\"id\":\"b\"}]", json);
        JsonElement parsed = JsonParser.parseString(json);
        assertTrue(parsed.isJsonArray());
        assertEquals(2, ((JsonArray) parsed).size(), "no null element for the comma");
        assertEquals("[{\"a\":1}]", GeoLeadInfo.featureJson(" [{\"a\":1} ,\n ] "));
        String feature = "{\"type\":\"Feature\"}";
        assertEquals(feature, GeoLeadInfo.featureJson(feature), "a feature goes as it is");
        assertNull(GeoLeadInfo.featureJson("[]"), "shorter than the legacy draws (length > 3)");
        assertNull(GeoLeadInfo.featureJson("{} "));
        assertNull(GeoLeadInfo.featureJson(null));
        assertEquals("[{}]", GeoLeadInfo.featureJson("[{}]"));
    }

    @Test
    void aHostileFeatureNeverRunsAsCode() {
        String hostile = "{\"type\":\"Feature\"}</script><script>window.app.selectMarkerBF(['0_1'])</script>"
                + "\");alert('x');(\"";
        String command = new GeoLeadInfo(LEAD, "marker_0_8", List.of(), GeoLeadInfo.featureJson(hostile)).command();
        assertTrue(command.contains("track.drawFeature(JSON.parse(\""), command);
        assertFalse(command.contains("<"), command);
        assertFalse(command.contains("'"), command);
        String literal = command.substring(command.indexOf("JSON.parse(") + "JSON.parse(".length(),
                command.lastIndexOf("));}catch"));
        assertEquals(hostile, JsonParser.parseString(literal).getAsString(),
                "the page gets the text of the feature as one string, which JSON.parse refuses");
    }
}
