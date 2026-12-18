package iped.rcp.specialized.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.rcp.core.geo.MapTileSettings;
import iped.rcp.core.geo.MapTileSettings.TileSource;

/**
 * Task T137 (2/2): the map page of the RCP (inventory MP-03, MP-04, MP-10,
 * MP-12; user decision DS-06 (a) and (b); hardening D-7, divergence DV-23).
 *
 * <ul>
 * <li>The embedded files have the SHA-256 fixed here, and those of
 * {@code leaflet.js} and {@code leaflet.css} are the {@code integrity} values
 * of {@code main.html:7,17} of {@code iped-geo}.</li>
 * <li>The assembled page names no {@code unpkg.com}; outside the Google mode it
 * has neither the Maps JavaScript API nor GoogleMutant, and its
 * Content-Security-Policy names no host of Google; in the Google mode it has
 * both, the key encoded in the URL, and the policy Google documents.</li>
 * <li>No placeholder {@code {{...}}} is left; the shim is the first child of the
 * {@code <head>}, the policy right after it; the embedded style sheets keep the
 * places of the CDN ones (so {@code document.styleSheets[2]} of the theme
 * functions is still {@code MarkerCluster.css}); the images of Leaflet are
 * {@code data:} URIs.</li>
 * <li>The contract of the shim: every {@code window.app.*} the resources call
 * has an implementation; the scripts of this bundle are ASCII and never close
 * their script element; since task T137 (b), a script of the Maps JavaScript
 * API that does not load ({@code script#mapsapi}) is reported to the bridge.</li>
 * <li>The URL of the tiles goes in JSON, never between single quotes, and the
 * texts of the toolbar HTML-encoded (D-7).</li>
 * </ul>
 * The resources of {@code iped-geo} are read from its source tree (the jar of
 * {@code iped-geo} is not on this class path: its {@code GeofileParser}
 * without geotools breaks the case opens of the other tests).
 */
class MapPageTest {

    private static final Map<String, String> SHA256 = new LinkedHashMap<>();

    static {
        SHA256.put(MapPage.LEAFLET_JS, "db49d009c841f5ca34a888c96511ae936fd9f5533e90d8b2c4d57596f4e5641a");
        SHA256.put(MapPage.LEAFLET_CSS, "a7837102824184820dfa198d1ebcd109ff6d0ff9a2672a074b9a1b4d147d04c6");
        SHA256.put(MapPage.LEAFLET_IMAGES + "layers.png", "1dbbe9d028e292f36fcba8f8b3a28d5e8932754fc2215b9ac69e4cdecf5107c6");
        SHA256.put(MapPage.LEAFLET_IMAGES + "layers-2x.png", "066daca850d8ffbef007af00b06eac0015728dee279c51f3cb6c716df7c42edf");
        SHA256.put(MapPage.LEAFLET_IMAGES + "marker-icon.png", "574c3a5cca85f4114085b6841596d62f00d7c892c7b03f28cbfa301deb1dc437");
        SHA256.put(MapPage.LEAFLET_IMAGES + "marker-icon-2x.png", "00179c4c1ee830d3a108412ae0d294f55776cfeb085c60129a39aa6fc4ae2528");
        SHA256.put(MapPage.LEAFLET_IMAGES + "marker-shadow.png", "264f5c640339f042dd729062cfc04c17f8ea0f29882b538e3848ed8f10edb4da");
        SHA256.put(MapPage.GOOGLEMUTANT_JS, "524632a3cf5e0024af47c9aeefde271d2a55f5a9485929b5ac357f61f1503b71");
    }

    private static final String BING = "http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1";
    private static final String GOOGLE = MapTileSettings.googleUrl("Roadmap", "KEY\"><script>x</script>&k=1");
    private static final URI TILE_BASE = URI.create("http://127.0.0.1:4321/0123456789abcdef0123456789abcdef/7/");

    private static Path geoRoot;

    @BeforeAll
    static void findGeoResources() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            Path dir = base.resolve("iped-geo/src/main/resources");
            if (Files.isDirectory(dir.resolve("iped/geo/openstreet"))) {
                geoRoot = dir;
                return;
            }
            base = base.getParent();
        }
    }

    static MapPage.GeoResources geo() {
        assumeTrue(geoRoot != null, "the source tree of iped-geo is not found from " + System.getProperty("user.dir"));
        return path -> {
            Path file = geoRoot.resolve("iped/geo").resolve(path);
            return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        };
    }

    static String page(String source, URI tileBase) {
        return MapPage.assemble(new MapPage.Options(source == null ? null : new TileSource(source), 3, tileBase,
                key -> "T[" + key + "]", geo()));
    }

    @Test
    void embeddedFilesHaveTheirFixedHashes() {
        for (Map.Entry<String, String> file : SHA256.entrySet()) {
            assertEquals(file.getValue(), sha256Hex(MapPage.vendorBytes(file.getKey())), file.getKey());
        }
    }

    @Test
    void leafletFilesAreTheOnesTheIntegrityOfMainHtmlNames() throws IOException {
        String main = new String(geo().read(MapPage.MAIN_HTML), StandardCharsets.UTF_8);
        assertEquals(integrityOf(main, "leaflet@1.9.4/dist/leaflet.css"),
                "sha256-" + Base64.getEncoder().encodeToString(sha256(MapPage.vendorBytes(MapPage.LEAFLET_CSS))));
        assertEquals(integrityOf(main, "leaflet@1.9.4/dist/leaflet.js"),
                "sha256-" + Base64.getEncoder().encodeToString(sha256(MapPage.vendorBytes(MapPage.LEAFLET_JS))));
    }

    @Test
    void thePageNamesNoCdnAndOutsideTheGoogleModeNoGoogle() {
        for (String source : new String[] { BING, "https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", null }) {
            String html = page(source, TILE_BASE);
            assertFalse(html.contains(MapPage.UNPKG), "the page names unpkg.com: " + source);
            assertFalse(html.contains("maps.googleapis.com"), "the API of Google in the page of " + source);
            assertFalse(html.contains("GoogleMutant"), "GoogleMutant in the page of " + source);
            String policy = policyOf(html);
            assertFalse(policy.contains("google"), "a host of Google in the policy: " + policy);
            assertEquals(MapPage.policy(false, "http://127.0.0.1:4321"), policy);
            assertTrue(policy.contains("img-src data: http://127.0.0.1:4321"), policy);
            assertTrue(html.contains("Leaflet 1.9.4"), "the embedded Leaflet 1.9.4");
        }
        String withoutTiles = page(BING, null);
        assertEquals(MapPage.policy(false, null), policyOf(withoutTiles));
        assertTrue(withoutTiles.contains("window.__ipedMapConfig={\"gen\":3,\"tiles\":null};"));
    }

    @Test
    void theGoogleModeHasTheApiWithTheKeyEncodedAndTheGooglePolicy() {
        String html = page(GOOGLE, null);
        assertFalse(html.contains(MapPage.UNPKG));
        Matcher api = Pattern.compile("<script id=\"mapsapi\" src=\"([^\"]*)\" async defer></script>").matcher(html);
        assertTrue(api.find(), "the script of the Maps JavaScript API");
        assertEquals("https://maps.googleapis.com/maps/api/js?key=KEY%22%3E%3Cscript%3Ex%3C%2Fscript%3E", api.group(1));
        assertTrue(html.contains("GoogleMutant by Iv"), "the embedded GoogleMutant");
        assertFalse(html.contains("ipedgoogletile"), "no ipedgoogletile: script of the legacy");
        assertEquals(MapPage.CSP_GOOGLE, policyOf(html));
        assertTrue(policyOf(html).contains("https://*.googleapis.com"));
    }

    @Test
    void everyPlaceholderIsReplaced() {
        for (String html : List.of(page(BING, TILE_BASE), page(GOOGLE, null), page(null, null))) {
            Matcher left = MapPage.PLACEHOLDER.matcher(html);
            assertFalse(left.find(), () -> "placeholder left: " + left.group());
        }
    }

    @Test
    void theShimIsTheFirstChildOfTheHeadAndThePolicyFollowsIt() {
        String html = page(BING, TILE_BASE);
        int head = html.toLowerCase(Locale.ROOT).indexOf("<head>");
        String after = html.substring(head + "<head>".length()).stripLeading();
        assertTrue(after.startsWith("<script>window.__ipedMapConfig={\"gen\":3,\"tiles\":"
                + "\"http://127.0.0.1:4321/0123456789abcdef0123456789abcdef/7/\"};"), after.substring(0, 120));
        int shimEnd = after.indexOf("</script>");
        String rest = after.substring(shimEnd + "</script>".length()).stripLeading();
        assertTrue(rest.startsWith("<meta http-equiv=\"Content-Security-Policy\""), rest.substring(0, 80));
        // the shim runs before any script of the page
        assertTrue(html.indexOf("window.app = {") < html.indexOf("Leaflet 1.9.4"));
    }

    @Test
    void theEmbeddedStyleSheetsKeepThePlacesOfTheCdnOnes() throws IOException {
        String html = page(BING, TILE_BASE);
        String head = html.substring(0, html.indexOf("</head>"));
        assertFalse(head.contains("<link"), "no style sheet link left");
        List<String> sheets = new ArrayList<>();
        Matcher style = Pattern.compile("<style[^>]*>(.*?)</style>", Pattern.DOTALL).matcher(head);
        while (style.find()) {
            sheets.add(style.group(1));
        }
        String markerCluster = new String(geo().read(MapPage.MARKERCLUSTER_CSS), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        String markerClusterDefault = new String(geo().read(MapPage.MARKERCLUSTER_DEFAULT_CSS), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertTrue(sheets.size() >= 4, "style sheets: " + sheets.size());
        assertTrue(sheets.get(0).contains(".leaflet-pane"), "styleSheets[0] is leaflet.css");
        assertTrue(sheets.get(1).contains("mix-blend-mode: normal"), "styleSheets[1] is the style of main.html");
        assertEquals(markerCluster, sheets.get(2), "styleSheets[2] is MarkerCluster.css");
        assertEquals(markerClusterDefault, sheets.get(3), "styleSheets[3] is MarkerCluster.Default.css");
        assertFalse(html.contains("url(images/"), "an image of leaflet.css outside data:");
        assertTrue(sheets.get(0).contains("url(data:image/png;base64,"));
        assertTrue(html.contains("L.Icon.Default.imagePath='';L.Icon.Default.mergeOptions({iconUrl:\"data:image/png;base64,"));
    }

    @Test
    void theUrlOfTheTilesGoesInJson() {
        String source = "https://tiles.example.org/{z}/{x}/{y}.png?n='x'</script><script>bad()</script>";
        String html = page(source, TILE_BASE);
        assertTrue(html.contains("setTileServerUrl(\"https://tiles.example.org/{z}/{x}/{y}.png?n=\\u0027x\\u0027"
                + "\\u003c/script\\u003e\\u003cscript\\u003ebad()\\u003c/script\\u003e\");"), "the URL in JSON");
        assertFalse(html.contains("bad()</script>"), "the URL closes no script");
    }

    @Test
    void toolbarTextsAreHtmlEncoded() {
        String html = MapPage.toolbar(geo(), key -> key.equals("toolbar.Area") ? "Ar\"ea<b>&" : "T[" + key + "]");
        assertTrue(html.contains("title=\"Ar&quot;ea&lt;b&gt;&amp;\""), "the encoded title");
        assertTrue(html.contains("T[toolbar.MappedItensCount]"));
        assertFalse(MapPage.PLACEHOLDER.matcher(html).find());
    }

    @Test
    void everyCallOfWindowAppInTheResourcesHasAnImplementation() throws IOException {
        Set<String> called = new LinkedHashSet<>();
        Pattern call = Pattern.compile("window\\.app\\.([A-Za-z_]\\w*)");
        for (String path : List.of(MapPage.L_KML, MapPage.MAIN_HTML, MapPage.TOOLBAR_HTML)) {
            Matcher matcher = call.matcher(new String(geo().read(path), StandardCharsets.UTF_8));
            while (matcher.find()) {
                called.add(matcher.group(1));
            }
        }
        assertTrue(called.containsAll(Set.of("markerMouseClickedBF", "checkMarkerBF", "selectMarkerBF",
                "exportKmlBF", "getMap")), "calls found: " + called);
        String shim = MapPage.resource(MapPage.SHIM);
        String app = shim.substring(shim.indexOf("window.app = {"), shim.indexOf("\n    };", shim.indexOf("window.app = {")));
        Set<String> implemented = new LinkedHashSet<>();
        Matcher method = Pattern.compile("\n        ([A-Za-z_]\\w*): function").matcher(app);
        while (method.find()) {
            implemented.add(method.group(1));
        }
        for (String name : called) {
            assertTrue(implemented.contains(name), "window.app." + name + " has no implementation: " + implemented);
        }
        // the methods of the legacy JSInterfaceFunctionsOpenStreet, alert and getMap included
        assertTrue(implemented.containsAll(Set.of("selectMarkerBF", "markerMouseClickedBF", "markerMouseDblClickedBF",
                "markerMousePressedBF", "markerMouseReleasedBF", "markerMouseEnteredBF", "markerMouseExitedBF",
                "checkMarkerBF", "exportKmlBF", "alert", "getMap")), "implemented: " + implemented);
        assertTrue(app.contains("fireChangeTileServer: function"), "getMap().fireChangeTileServer()");
        // every function the shim and the page script call is a function of the bridge
        for (String function : List.of(MapBridge.READY_FUNCTION, MapBridge.CLICK_FUNCTION, MapBridge.CHECK_FUNCTION,
                MapBridge.SELECT_FUNCTION, MapBridge.KML_FUNCTION, MapBridge.TILES_FUNCTION, MapBridge.NOTE_FUNCTION,
                MapBridge.API_FUNCTION)) {
            assertTrue(shim.contains("'" + function + "'"), "the shim calls " + function);
        }
    }

    /**
     * T137 (b): the shim reports a failure to load the script of the Maps
     * JavaScript API of the Google mode by the id the page gives it
     * ({@code mapsapi}), from the capture phase of the window (the error event
     * of a script does not bubble), through the function of the bridge.
     */
    @Test
    void theShimReportsTheScriptOfTheApiOfTheGoogleModeThatDoesNotLoad() {
        assertTrue(page(GOOGLE, null).contains("<script id=\"mapsapi\" src=\"" + MapPage.MAPS_API),
                "the script of the API has the id the shim watches");
        String shim = MapPage.resource(MapPage.SHIM);
        int listener = shim.indexOf("window.addEventListener('error', function (event) {");
        assertTrue(listener > 0, "a listener of the error events of the window");
        String body = shim.substring(listener, shim.indexOf("}, true);", listener));
        assertTrue(body.contains("target.id === 'mapsapi'"), body);
        assertTrue(body.contains("target.localName === 'script'"), body);
        assertTrue(shim.contains("call('" + MapBridge.API_FUNCTION + "', [generation]);"), "reported with the generation");
    }

    @Test
    void theScriptsOfTheBundleAreAsciiWithoutClosingTag() {
        for (String script : List.of(MapPage.SHIM, MapPage.PAGE_SCRIPT)) {
            String text = MapPage.resource(script);
            assertFalse(text.isEmpty(), script);
            assertFalse(text.toLowerCase(Locale.ROOT).contains("</script"), script);
        }
    }

    @Test
    void theStylesCommandCarriesTheFourMarkerIcons() throws IOException {
        String command = MapPage.stylesCommand(geo());
        assertTrue(command.startsWith("track.parseStylesFromXmlString(\"") && command.endsWith("\");"), command.substring(0, 60));
        for (String id : List.of("item", "itemSelecionado", "itemSelecionadoMarcado", "itemMarcado")) {
            assertTrue(command.contains("\\u003cStyle id=\\\"" + id + "\\\"\\u003e"), "style " + id);
        }
        String normal = Base64.getEncoder().encodeToString(geo().read(MapPage.ICON_NORMAL));
        assertTrue(command.contains(normal), "the normal icon");
    }

    @Test
    void thePagesStayBelowTheLimitOfSetText() {
        // NavigateToString of Edge takes at most 2 MB
        int plain = page(BING, TILE_BASE).length();
        int google = page(GOOGLE, null).length();
        assertTrue(plain < 1_000_000 && google < 1_000_000, plain + " and " + google + " characters");
        assertTrue(google > plain, "GoogleMutant only in the Google mode");
    }

    private static String policyOf(String html) {
        Matcher meta = Pattern.compile("<meta http-equiv=\"Content-Security-Policy\" content=\"([^\"]*)\">").matcher(html);
        assertTrue(meta.find(), "the policy of the page");
        String policy = meta.group(1);
        assertFalse(meta.find(), "one policy only");
        return policy;
    }

    private static String integrityOf(String main, String file) {
        Matcher element = Pattern.compile("(?s)<(?:link|script)[^>]*unpkg\\.com/" + Pattern.quote(file)
                + "\"[^>]*integrity=\"([^\"]+)\"").matcher(main);
        assertTrue(element.find(), "the element of " + file + " in main.html");
        assertNotNull(element.group(1));
        return element.group(1);
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256(bytes));
    }
}
