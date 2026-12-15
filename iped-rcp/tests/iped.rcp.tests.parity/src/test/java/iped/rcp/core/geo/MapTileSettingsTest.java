package iped.rcp.core.geo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.config.ConfigurationDirectory;
import iped.rcp.core.geo.MapTileSettings.GeoConfig;
import iped.rcp.core.geo.MapTileSettings.TileSource;

/**
 * T137 (1/2), the source of the tiles of the map (inventory MP-04, MP-12):
 * the last choice and the key of the Google Maps API go to the files of the
 * legacy map, first line, UTF-8, a line feed after it (the harnesses point
 * them into {@code target/}: the system properties are restored after each
 * test); a line of up to two characters is no choice; the key is saved only
 * with a source of Google; the first display takes the saved source, else the
 * default of {@code GEOConfig.txt}, else asks; the sources of
 * {@code GEOConfig.txt} come in the order of the legacy combo; and a source
 * tells the page and the network rules of the map its kind, its Google type
 * and key, its host and the pattern of the URLs of its tiles, whose
 * placeholders never add a user, a port or a path.
 */
class MapTileSettingsTest {

    private static final String OSM = "https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png";

    @TempDir
    Path folder;

    private String savedTiles;
    private String savedKey;

    @BeforeEach
    void pointTheFilesIntoTheTemporaryFolder() {
        savedTiles = System.getProperty(MapTileSettings.TILE_SERVER_FILE_PROP);
        savedKey = System.getProperty(MapTileSettings.GOOGLE_KEY_FILE_PROP);
        System.setProperty(MapTileSettings.TILE_SERVER_FILE_PROP, folder.resolve("t/last_tileserver.txt").toString());
        System.setProperty(MapTileSettings.GOOGLE_KEY_FILE_PROP, folder.resolve("k/googleApi.key").toString());
    }

    @AfterEach
    void restoreTheProperties() {
        restore(MapTileSettings.TILE_SERVER_FILE_PROP, savedTiles);
        restore(MapTileSettings.GOOGLE_KEY_FILE_PROP, savedKey);
    }

    @Test
    void theFilesAreTheOnesOfTheLegacyMapUnlessThePropertiesMoveThem() {
        String tiles = System.getProperty(MapTileSettings.TILE_SERVER_FILE_PROP);
        String key = System.getProperty(MapTileSettings.GOOGLE_KEY_FILE_PROP);
        assertEquals(Path.of(tiles), MapTileSettings.tileServerFile());
        assertEquals(Path.of(key), MapTileSettings.googleKeyFile());
        System.clearProperty(MapTileSettings.TILE_SERVER_FILE_PROP);
        System.clearProperty(MapTileSettings.GOOGLE_KEY_FILE_PROP);
        Path home = Path.of(System.getProperty("user.home"), ".iped");
        assertEquals(home.resolve("last_tileserver.txt"), MapTileSettings.tileServerFile());
        assertEquals(home.resolve("googleApi.key"), MapTileSettings.googleKeyFile());
    }

    @Test
    void theChoiceAndTheKeyAreTheFirstLinesOfTheirFiles() throws IOException {
        assertNull(MapTileSettings.savedUrl(), "no file: no choice");
        assertEquals("", MapTileSettings.googleKey(), "no file: no key");
        assertFalse(Files.exists(MapTileSettings.tileServerFile()), "reading creates no file");

        MapTileSettings.save(OSM, null);
        assertEquals(OSM + "\n", Files.readString(MapTileSettings.tileServerFile(), StandardCharsets.UTF_8));
        assertFalse(Files.exists(MapTileSettings.googleKeyFile()), "the key is saved only with a source of Google");
        assertEquals(OSM, MapTileSettings.savedUrl());

        String google = MapTileSettings.googleUrl("Hybrid", "  my keyé  ");
        assertEquals("https://maps.googleapis.com/maps/api/js?mapType=hybrid&key=my keyé", google);
        MapTileSettings.save(google, "my keyé");
        assertEquals(google, MapTileSettings.savedUrl());
        assertEquals("my keyé", MapTileSettings.googleKey());
        assertTrue(new String(Files.readAllBytes(MapTileSettings.googleKeyFile()), StandardCharsets.ISO_8859_1)
                .contains("keyÃ©"), "UTF-8");

        Files.writeString(MapTileSettings.tileServerFile(), "ab\nhttps://x/{z}/{x}/{y}.png\n", StandardCharsets.UTF_8);
        assertNull(MapTileSettings.savedUrl(), "a first line of up to two characters is no choice");
        Files.writeString(MapTileSettings.tileServerFile(), "abc", StandardCharsets.UTF_8);
        assertEquals("abc", MapTileSettings.savedUrl());
        Files.writeString(MapTileSettings.googleKeyFile(), "", StandardCharsets.UTF_8);
        assertEquals("", MapTileSettings.googleKey());
    }

    @Test
    void theFirstDisplayTakesTheSavedSourceElseTheDefaultElseAsks() {
        GeoConfig config = new GeoConfig("http://default/{z}/{x}/{y}.png", Map.of());
        assertEquals("http://default/{z}/{x}/{y}.png", MapTileSettings.initialUrl(config));
        assertNull(MapTileSettings.initialUrl(GeoConfig.empty()), "nothing: the dialog opens by itself");
        assertNull(MapTileSettings.initialUrl(null));
        MapTileSettings.save(OSM, null);
        assertEquals(OSM, MapTileSettings.initialUrl(config));
    }

    @Test
    void theSourcesOfGeoConfigComeInTheOrderOfTheLegacyCombo() throws IOException {
        Path conf = Files.createDirectories(folder.resolve("conf"));
        String text = "#default selected tile server URL pattern\n"
                + "tileServerUrlPattern=http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1\n"
                + "Bing=http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1\n"
                + "Open Street Maps=" + OSM + "\n"
                + "Esri_WorldImagery=https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}\n"
                + "São Paulo=https://sp.example/{z}/{x}/{y}.png\n";
        Files.writeString(conf.resolve("GEOConfig.txt"), text, StandardCharsets.UTF_8);
        GeoConfig config = MapTileSettings.geoConfig(new ConfigurationDirectory(conf));
        assertEquals("http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1", config.defaultUrl());
        // the legacy combo lists the keys of the HashMap of MapPanelConfig
        Map<String, String> legacy = new HashMap<>();
        legacy.put("Bing", "http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1");
        legacy.put("Open Street Maps", OSM);
        legacy.put("Esri_WorldImagery",
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}");
        legacy.put("São Paulo", "https://sp.example/{z}/{x}/{y}.png");
        assertEquals(new ArrayList<>(legacy.keySet()), new ArrayList<>(config.sources().keySet()));
        assertEquals(new LinkedHashMap<>(legacy), new LinkedHashMap<>(config.sources()));
        assertEquals("Open Street Maps", config.nameOf(OSM));
        assertNull(config.nameOf("https://other/{z}/{x}/{y}.png"));
        assertEquals(GeoConfig.empty(), MapTileSettings.geoConfig(new ConfigurationDirectory(folder.resolve("none"))),
                "a folder that cannot be read: no source");
    }

    @Test
    void aSourceTellsItsKindItsGoogleTypeAndKeyAndItsHost() {
        TileSource osm = new TileSource(OSM);
        assertFalse(osm.isGoogle());
        assertNull(osm.googleMapType());
        assertNull(osm.googleKey());
        assertEquals("{s}.tile.openstreetmap.org", osm.host());

        TileSource google = new TileSource(MapTileSettings.googleUrl("Terrain", "K1"));
        assertTrue(google.isGoogle());
        assertEquals("terrain", google.googleMapType());
        assertEquals("K1", google.googleKey());
        assertEquals("maps.googleapis.com", google.host());
        assertEquals("roadmap", new TileSource(MapTileSettings.googleUrl("Roadmap", "")).googleMapType());
        assertEquals("satellite", new TileSource(MapTileSettings.googleUrl("Satellite", "K")).googleMapType());
        assertEquals("hybrid", new TileSource(MapTileSettings.googleUrl("Hybrid", "K")).googleMapType());
        assertEquals("", new TileSource("https://maps.googleapis.com/maps/api/js?mapType=hybrid").googleKey());
        assertEquals("K", new TileSource("https://maps.googleapis.com/maps/api/js?key=K&mapType=hybrid").googleKey());

        assertEquals("r{s}.ortho.tiles.virtualearth.net",
                new TileSource("http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1").host());
        assertEquals("tiles.example", new TileSource("https://user@tiles.example:8443/{z}/{x}/{y}.png").host());
        assertNull(new TileSource("no scheme/{z}").host());
        assertThrows(IllegalArgumentException.class, () -> new TileSource(" "));
        assertEquals(List.of("Hybrid", "Satellite", "Roadmap", "Terrain"), MapTileSettings.GOOGLE_MAP_TYPES);
    }

    @Test
    void thePlaceholdersOfATemplateNeverAddAUserAPortOrAPath() {
        Pattern osm = new TileSource(OSM).urlPattern();
        assertTrue(osm.matcher("https://a.tile.openstreetmap.org/3/4/5.png").matches());
        assertTrue(osm.matcher("https://c.tile.openstreetmap.org/18/123456/654321.png").matches());
        assertFalse(osm.matcher("https://a.tile.openstreetmap.org@evil.example/3/4/5.png").matches(), "a user");
        assertFalse(osm.matcher("https://evil.example/x.tile.openstreetmap.org/3/4/5.png").matches(), "a path");
        assertFalse(osm.matcher("https://a.tile.openstreetmap.org:8080/3/4/5.png").matches(), "a port");
        assertFalse(osm.matcher("https://a.tile.openstreetmap.org/3/4/5/6.png").matches(), "a segment more");
        assertFalse(osm.matcher("https://a.tile.openstreetmap.org/3/4/5.png?x=1").matches(), "a query");

        Pattern legacyOsm = new TileSource("https://tile.openstreetmap.org/${z}/${x}/${y}.png").urlPattern();
        assertTrue(legacyOsm.matcher("https://tile.openstreetmap.org/1/2/3.png").matches(), "the ${x} placeholders");

        Pattern bing = new TileSource("http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1").urlPattern();
        assertTrue(bing.matcher("http://r0.ortho.tiles.virtualearth.net/tiles/r0123.png?g=1").matches());
        assertFalse(bing.matcher("http://r0.ortho.tiles.virtualearth.net/tiles/r0123.png?g=2").matches());

        Pattern retina = new TileSource("https://t.example/{z}/{x}/{y}{r}.png").urlPattern();
        assertTrue(retina.matcher("https://t.example/1/2/3.png").matches(), "a placeholder may be empty");
        assertTrue(retina.matcher("https://t.example/1/2/3@2x.png").matches(),
                "the {r} of Leaflet on a high-density screen: an @ in the path names no user");
        assertFalse(retina.matcher("https://t.example/1/2/3/x.png").matches(), "no placeholder spans a segment");

        Pattern subdomain = new TileSource("https://{s}.t.example/{z}.png").urlPattern();
        assertTrue(subdomain.matcher("https://b.t.example/3.png").matches());
        assertFalse(subdomain.matcher("https://u@b.t.example/3.png").matches(), "no user in the host");
        assertFalse(subdomain.matcher("https://b:1.t.example/3.png").matches(), "no port in the host");
    }

    private static void restore(String property, String value) {
        if (value == null) {
            System.clearProperty(property);
        } else {
            System.setProperty(property, value);
        }
    }
}
