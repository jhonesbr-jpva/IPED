package iped.rcp.specialized.map;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.utils.SimpleHTMLEncoder;

/**
 * The map page of the RCP analysis UI (task T137; research R15.7; user
 * decision DS-06 of 2026-12-08): the {@code main.html} of {@code iped-geo}
 * assembled as the legacy {@code MapCanvasOpenStreet.getMainHtml} assembles it
 * ({@code MapCanvasOpenStreet.java:235-277}), for {@code Browser.setText}
 * (about 480 KB, below the 2 MB of {@code NavigateToString} on Edge).
 *
 * <ul>
 * <li>The resources of {@code iped-geo} are read through the class without
 * toolkit {@code iped.geo.localization.Messages}, as an anchor
 * ({@link GeoResources#anchored()}), never through a class of the legacy map;
 * the placeholders {@code {{...}}} are replaced as in the legacy, with every
 * literal that goes into a script in JSON (the URL of the tiles; hardening of
 * defect D-7, divergence DV-23) and the texts of the toolbar HTML-encoded.</li>
 * <li>DS-06(a): each {@code <link>}/{@code <script src>} of the unpkg CDN of
 * {@code main.html} becomes a {@code <style>}/{@code <script>} with the
 * embedded content, at the same place, so {@code document.styleSheets[2]} of
 * {@code applyDarkTheme}/{@code applyLightTheme} is still
 * {@code MarkerCluster.css}: {@code leaflet.css} and {@code leaflet.js} of
 * Leaflet 1.9.4 ({@code vendor/leaflet-1.9.4}, the bytes of the npm package,
 * whose SHA-256 are the {@code integrity} of {@code main.html:7,17}) with the
 * {@code url(images/...)} of the style sheet in {@code data:}, then the
 * default icons of Leaflet in {@code data:} ({@code L.Icon.Default}, used by the
 * points of the GeoJSON features of the lead item, {@code L.KML.js:278-284}),
 * and the two style sheets of the marker clusters of {@code iped-geo}. No URL of
 * the unpkg CDN is left.</li>
 * <li>DS-06(b): {@code {{googlemaps_scripts}}} is empty, except with a source of
 * Google ({@link TileSource#isGoogle()}), where it carries the script of the
 * Maps JavaScript API (the key encoded in the URL,
 * {@code MapCanvasOpenStreet.java:260}) and the embedded GoogleMutant 0.15.0,
 * without the {@code ipedgoogletile:} script of the legacy
 * ({@code MapCanvasOpenStreet.java:259}): the engines of the {@code Browser}
 * decode WebP. Only then the Content-Security-Policy of the page names hosts of
 * Google (the policy Google documents for that API).</li>
 * <li>The shim of the page ({@code ipedmap.js}) is the first child of the
 * {@code <head>}, followed by the Content-Security-Policy in a {@code <meta>};
 * after {@code L.KML.js} come the tile route and the theme helper of the
 * application ({@code ipedmappage.js}). {@code {{applyTheme}}} stays
 * {@code applyLightTheme();}, whose benign exception in the head of the page
 * (defect D-6: {@code barra_content} does not exist yet) goes to the log at
 * DEBUG.</li>
 * </ul>
 *
 * <p>
 * The tiles: the browser process of the application has no network (the dead
 * proxy of task T128 (c)); the tile layer asks the local tile delivery of the
 * map ({@link MapTileServer}) for each tile, whose origin the policy lets the
 * images load from. In the Google mode the Maps JavaScript API makes its own
 * requests, which reach the hosts of the API and of its tiles directly: the
 * bypass list of the dead proxy names them (task T137 (b),
 * {@code BrowserDataFolder.GOOGLE_MAPS_HOSTS}), and the page reports a script of
 * the API that does not load ({@code ipedmap.js}, {@link MapBridge#API_FUNCTION}).
 *
 * <p>
 * No toolkit, no state: any thread.
 */
public final class MapPage {

    /** The folder of the resources of {@code iped-geo} on its class path. */
    static final String GEO_ROOT = "/iped/geo/"; //$NON-NLS-1$

    static final String MAIN_HTML = "openstreet/main.html"; //$NON-NLS-1$
    static final String L_KML = "openstreet/L.KML.js"; //$NON-NLS-1$
    static final String MARKERCLUSTER_JS = "openstreet/leaflet.markercluster.js"; //$NON-NLS-1$
    static final String GEOMETRYUTIL_JS = "openstreet/leaflet.geometryutil.js"; //$NON-NLS-1$
    static final String ARROWHEADS_JS = "openstreet/leaflet-arrowheads.js"; //$NON-NLS-1$
    static final String MARKERCLUSTER_CSS = "openstreet/MarkerCluster.css"; //$NON-NLS-1$
    static final String MARKERCLUSTER_DEFAULT_CSS = "openstreet/MarkerCluster.Default.css"; //$NON-NLS-1$
    static final String LAYERS_PNG = "openstreet/layers.png"; //$NON-NLS-1$
    static final String TOOLBAR_HTML = "toolbar.html"; //$NON-NLS-1$

    /** The marker icons of the legacy map ({@code MapCanvasOpenStreet.java:184-191}). */
    static final String ICON_NORMAL = "openstreet/marcador_normal.png"; //$NON-NLS-1$
    static final String ICON_SELECTED = "openstreet/marcador_selecionado.png"; //$NON-NLS-1$
    static final String ICON_SELECTED_CHECKED = "openstreet/marcador_selecionado_m.png"; //$NON-NLS-1$
    static final String ICON_CHECKED = "openstreet/marcador_marcado.png"; //$NON-NLS-1$

    /** The embedded third-party files (decision DS-06(a)), on the class path of this bundle. */
    public static final String VENDOR = "/iped/rcp/specialized/map/vendor/"; //$NON-NLS-1$
    public static final String LEAFLET_JS = VENDOR + "leaflet-1.9.4/leaflet.js"; //$NON-NLS-1$
    public static final String LEAFLET_CSS = VENDOR + "leaflet-1.9.4/leaflet.css"; //$NON-NLS-1$
    public static final String LEAFLET_IMAGES = VENDOR + "leaflet-1.9.4/images/"; //$NON-NLS-1$
    public static final String GOOGLEMUTANT_JS = VENDOR + "googlemutant-0.15.0/Leaflet.GoogleMutant.js"; //$NON-NLS-1$

    /** The shim of the page and the additions after {@code L.KML.js}. */
    static final String SHIM = "/iped/rcp/specialized/map/ipedmap.js"; //$NON-NLS-1$
    static final String PAGE_SCRIPT = "/iped/rcp/specialized/map/ipedmappage.js"; //$NON-NLS-1$

    /** The script of the Maps JavaScript API, its key appended ({@code MapCanvasOpenStreet.java:260}). */
    public static final String MAPS_API = "https://maps.googleapis.com/maps/api/js?key="; //$NON-NLS-1$

    /** The CDN of the legacy page, which the assembled page never names. */
    public static final String UNPKG = "unpkg.com"; //$NON-NLS-1$

    /** The catalog of the texts of the toolbar ({@code toolbar.*}). */
    public static final String TOOLBAR_KEY_PREFIX = "toolbar."; //$NON-NLS-1$

    /** A placeholder of the legacy page. */
    public static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{[A-Za-z0-9_.]+\\}\\}"); //$NON-NLS-1$

    private static final Pattern TOOLBAR_PLACEHOLDER = Pattern.compile("\\{\\{(toolbar\\.[A-Za-z0-9_]+)\\}\\}"); //$NON-NLS-1$

    /** The elements of the unpkg CDN of {@code main.html} ({@code :6-8,16-18,22-23}). */
    private static final Pattern LEAFLET_CSS_LINK = Pattern
            .compile("<link[^>]*https://unpkg\\.com/leaflet@1\\.9\\.4/dist/leaflet\\.css[^>]*>"); //$NON-NLS-1$
    private static final Pattern LEAFLET_JS_SCRIPT = Pattern
            .compile("<script[^>]*https://unpkg\\.com/leaflet@1\\.9\\.4/dist/leaflet\\.js[^>]*>\\s*</script>"); //$NON-NLS-1$
    private static final Pattern MARKERCLUSTER_CSS_LINK = Pattern.compile(
            "<link[^>]*https://unpkg\\.com/leaflet\\.markercluster@1\\.4\\.1/dist/MarkerCluster\\.css[^>]*>(</script>)?"); //$NON-NLS-1$
    private static final Pattern MARKERCLUSTER_DEFAULT_CSS_LINK = Pattern.compile(
            "<link[^>]*https://unpkg\\.com/leaflet\\.markercluster@1\\.4\\.1/dist/MarkerCluster\\.Default\\.css[^>]*>(</script>)?"); //$NON-NLS-1$

    /** The images of the Leaflet style sheet ({@code url(images/...)}). */
    private static final Pattern CSS_IMAGE = Pattern.compile("url\\(images/([A-Za-z0-9_.-]+\\.png)\\)"); //$NON-NLS-1$

    private static final Pattern HEAD = Pattern.compile("<head>", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    /**
     * The Content-Security-Policy of the map page outside the Google mode: the
     * inline scripts and style sheets of the page (its handlers included),
     * images from {@code data:} and from the tile delivery of the map, the
     * {@code swt:} bridge of WebKitGTK and nothing else.
     */
    static final String CSP_BASE = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " //$NON-NLS-1$
            + "font-src data:; connect-src swt:; object-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'; img-src data:"; //$NON-NLS-1$

    /**
     * The Content-Security-Policy of the Google mode: the allowlist policy that
     * Google documents for the Maps JavaScript API (its scripts, its images,
     * its fonts, its frames and its connections), with the rules of the page.
     */
    static final String CSP_GOOGLE = "default-src 'none'; " //$NON-NLS-1$
            + "script-src 'unsafe-inline' 'unsafe-eval' blob: https://*.googleapis.com https://*.gstatic.com *.google.com https://*.ggpht.com *.googleusercontent.com; " //$NON-NLS-1$
            + "img-src data: blob: https://*.googleapis.com https://*.gstatic.com *.google.com *.googleusercontent.com; " //$NON-NLS-1$
            + "style-src 'unsafe-inline' https://fonts.googleapis.com; font-src data: https://fonts.gstatic.com; " //$NON-NLS-1$
            + "connect-src swt: data: blob: https://*.googleapis.com *.google.com https://*.gstatic.com; worker-src blob:; " //$NON-NLS-1$
            + "frame-src *.google.com; object-src 'none'; form-action 'none'; base-uri 'none'"; //$NON-NLS-1$

    private MapPage() {
    }

    /** The resources of {@code iped-geo}. */
    @FunctionalInterface
    public interface GeoResources {

        /**
         * The bytes of {@code path} under {@code iped/geo/} ({@code toolbar.html},
         * {@code openstreet/main.html}...), or {@code null} without it.
         */
        byte[] read(String path) throws IOException;

        /**
         * The resources of the {@code iped-geo} jar of the application, read
         * through the class without toolkit {@code iped.geo.localization.Messages}
         * as an anchor (the legacy map reads them through its own classes,
         * which the RCP does not load).
         */
        static GeoResources anchored() {
            return path -> {
                try (InputStream in = iped.geo.localization.Messages.class.getResourceAsStream(GEO_ROOT + path)) {
                    return in == null ? null : in.readAllBytes();
                }
            };
        }
    }

    /**
     * What a page is made of.
     *
     * @param source     the source of the tiles, or {@code null} for a map
     *                   without tiles (no source chosen)
     * @param generation the generation of the page, which its callbacks give
     *                   back ({@link MapBridge})
     * @param tileBase   the prefix of the tile URLs of the page in the tile
     *                   delivery ({@link MapTileServer#tileBase}), or
     *                   {@code null} (the Google mode, or no delivery: no tile
     *                   is asked)
     * @param texts      the texts of the catalog of the legacy map by key (the
     *                   {@code toolbar.*} of the toolbar)
     * @param geo        the resources of {@code iped-geo}
     */
    public record Options(TileSource source, long generation, URI tileBase, Function<String, String> texts,
            GeoResources geo) {

        public Options {
            Objects.requireNonNull(texts, "texts"); //$NON-NLS-1$
            Objects.requireNonNull(geo, "geo"); //$NON-NLS-1$
        }

        /** Whether the page is in the Google mode (a source of Google). */
        public boolean google() {
            return source != null && source.isGoogle();
        }
    }

    /**
     * The map page for {@code options}: {@code main.html} of {@code iped-geo}
     * assembled, as described in the class comment.
     *
     * @throws IllegalStateException when a resource is missing or
     *                               {@code main.html} no longer has the element
     *                               of the CDN it should (a new version of the
     *                               upstream page: the embedded copies follow
     *                               it, {@code iped-geo/CLAUDE.md} checklist)
     */
    public static String assemble(Options options) {
        GeoResources geo = options.geo();
        String html = text(geo, MAIN_HTML);

        // DS-06(a): the CDN elements replaced by the embedded content, at their place
        html = replaceOnce(html, LEAFLET_CSS_LINK, "<style>" + leafletCss() + "</style>"); //$NON-NLS-1$ //$NON-NLS-2$
        html = replaceOnce(html, LEAFLET_JS_SCRIPT, "<script>" + vendorText(LEAFLET_JS) + "</script>\n<script>" //$NON-NLS-1$ //$NON-NLS-2$
                + iconDefaults() + "</script>"); //$NON-NLS-1$
        html = replaceOnce(html, MARKERCLUSTER_CSS_LINK, "<style>" + text(geo, MARKERCLUSTER_CSS) + "</style>"); //$NON-NLS-1$ //$NON-NLS-2$
        html = replaceOnce(html, MARKERCLUSTER_DEFAULT_CSS_LINK,
                "<style>" + text(geo, MARKERCLUSTER_DEFAULT_CSS) + "</style>"); //$NON-NLS-1$ //$NON-NLS-2$

        // the placeholders, in the order of the legacy getMainHtml; the URL of
        // the tiles, the only value the user typed, goes last, so no
        // placeholder-like text of it is replaced
        html = html.replace("{{layers_img}}", dataUri(bytes(geo, LAYERS_PNG))); //$NON-NLS-1$
        html = html.replace("{{markerclusterjs}}", text(geo, MARKERCLUSTER_JS)); //$NON-NLS-1$
        html = html.replace("{{leafletgeometryutil}}", text(geo, GEOMETRYUTIL_JS)); //$NON-NLS-1$
        html = html.replace("{{leafletarrowheads}}", text(geo, ARROWHEADS_JS)); //$NON-NLS-1$
        html = html.replace("{{googlemaps_scripts}}", options.google() ? googleScripts(options.source()) : ""); //$NON-NLS-1$ //$NON-NLS-2$
        html = html.replace("{{applyTheme}}", "try{applyLightTheme();}catch(e){if(window.__ipedMapLog){" //$NON-NLS-1$ //$NON-NLS-2$
                + "window.__ipedMapLog('applyLightTheme in the head of the page: '+e);}}"); //$NON-NLS-1$
        html = html.replace("{{toolbar}}", toolbar(geo, options.texts())); //$NON-NLS-1$
        html = html.replace("{{L.KML}}", text(geo, L_KML) + "\n" + resource(PAGE_SCRIPT)); //$NON-NLS-1$ //$NON-NLS-2$
        html = html.replace("{{tilelayer_script}}", //$NON-NLS-1$
                options.source() == null ? "" : "setTileServerUrl(" + GeoMarkerBatches.json(options.source().url()) + ");"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

        // the shim first in the head, then the policy
        Matcher head = HEAD.matcher(html);
        if (!head.find()) {
            throw new IllegalStateException("The map page has no <head>"); //$NON-NLS-1$
        }
        String injection = "\n<script>window.__ipedMapConfig=" + config(options) + ";\n" + resource(SHIM) //$NON-NLS-1$ //$NON-NLS-2$
                + "</script>\n<meta http-equiv=\"Content-Security-Policy\" content=\"" //$NON-NLS-1$
                + policy(options.google(), tileOrigin(options.tileBase())) + "\">\n"; //$NON-NLS-1$
        html = html.substring(0, head.end()) + injection + html.substring(head.end());
        if (html.contains(UNPKG)) {
            throw new IllegalStateException("The assembled map page still names " + UNPKG); //$NON-NLS-1$
        }
        return html;
    }

    /**
     * The command that gives the page the icons of its markers (normal,
     * selected, selected and checked, checked), as the legacy load does after
     * the page loads ({@code MapCanvasOpenStreet.java:184-219}):
     * {@code track.parseStylesFromXmlString(...)} with the KML of the four
     * styles, the icons in {@code data:}, the KML as a JSON string.
     */
    public static String stylesCommand(GeoResources geo) {
        String kml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><kml xmlns=\"http://www.opengis.net/kml/2.2\">" //$NON-NLS-1$
                + "<Document>" //$NON-NLS-1$
                + style("item", dataUri(bytes(geo, ICON_NORMAL))) //$NON-NLS-1$
                + style("itemSelecionado", dataUri(bytes(geo, ICON_SELECTED))) //$NON-NLS-1$
                + style("itemSelecionadoMarcado", dataUri(bytes(geo, ICON_SELECTED_CHECKED))) //$NON-NLS-1$
                + style("itemMarcado", dataUri(bytes(geo, ICON_CHECKED))) //$NON-NLS-1$
                + "</Document></kml>"; //$NON-NLS-1$
        return "track.parseStylesFromXmlString(" + GeoMarkerBatches.json(kml) + ");"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static String style(String id, String href) {
        return "<Style id=\"" + id + "\"><IconStyle><Icon><href>" + href + "</href></Icon></IconStyle></Style>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * The Content-Security-Policy of the page: {@link #CSP_GOOGLE} in the
     * Google mode, else {@link #CSP_BASE} with the images of {@code tileOrigin}
     * (the tile delivery of the map, {@code http://127.0.0.1:<port>}) when
     * given.
     */
    public static String policy(boolean google, String tileOrigin) {
        if (google) {
            return CSP_GOOGLE;
        }
        return tileOrigin == null ? CSP_BASE : CSP_BASE + ' ' + tileOrigin;
    }

    /** The origin ({@code scheme://host:port}) of {@code tileBase}, or {@code null}. */
    static String tileOrigin(URI tileBase) {
        if (tileBase == null) {
            return null;
        }
        return tileBase.getScheme() + "://" + tileBase.getRawAuthority(); //$NON-NLS-1$
    }

    /** {@code window.__ipedMapConfig}: the generation and the prefix of the tile URLs. */
    static String config(Options options) {
        return "{\"gen\":" + options.generation() + ",\"tiles\":" //$NON-NLS-1$ //$NON-NLS-2$
                + GeoMarkerBatches.json(options.tileBase() == null ? null : options.tileBase().toString()) + '}';
    }

    /**
     * The scripts of the Google mode: the Maps JavaScript API with the key of
     * the source, encoded in its URL, and the embedded GoogleMutant.
     */
    static String googleScripts(TileSource source) {
        String key = source.googleKey() == null ? "" : source.googleKey(); //$NON-NLS-1$
        return "<script id=\"mapsapi\" src=\"" + MAPS_API + URLEncoder.encode(key, StandardCharsets.UTF_8) //$NON-NLS-1$
                + "\" async defer></script>\n<script>" + vendorText(GOOGLEMUTANT_JS) + "</script>"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** {@code toolbar.html} with each {@code {{toolbar.*}}} replaced by its text, HTML-encoded. */
    static String toolbar(GeoResources geo, Function<String, String> texts) {
        String html = text(geo, TOOLBAR_HTML);
        Matcher placeholder = TOOLBAR_PLACEHOLDER.matcher(html);
        StringBuilder out = new StringBuilder(html.length());
        int last = 0;
        while (placeholder.find()) {
            String value = texts.apply(placeholder.group(1));
            out.append(html, last, placeholder.start())
                    .append(SimpleHTMLEncoder.htmlEncode(value == null ? placeholder.group(1) : value));
            last = placeholder.end();
        }
        return out.append(html, last, html.length()).toString();
    }

    /** {@code leaflet.css} with its images in {@code data:}. */
    static String leafletCss() {
        String css = vendorText(LEAFLET_CSS);
        Matcher image = CSS_IMAGE.matcher(css);
        StringBuilder out = new StringBuilder(css.length() + 8 * 1024);
        int last = 0;
        while (image.find()) {
            out.append(css, last, image.start()).append("url(") //$NON-NLS-1$
                    .append(dataUri(vendorBytes(LEAFLET_IMAGES + image.group(1)))).append(')');
            last = image.end();
        }
        out.append(css, last, css.length());
        if (out.indexOf("url(images/") >= 0) { //$NON-NLS-1$
            throw new IllegalStateException("An image of leaflet.css is left outside data:"); //$NON-NLS-1$
        }
        return out.toString();
    }

    /**
     * The default icons of Leaflet in {@code data:}: no image path (its
     * detection reads the style sheet) and the three images of the default
     * marker, for the points of the GeoJSON features.
     */
    static String iconDefaults() {
        return "L.Icon.Default.imagePath='';L.Icon.Default.mergeOptions({iconUrl:" //$NON-NLS-1$
                + GeoMarkerBatches.json(dataUri(vendorBytes(LEAFLET_IMAGES + "marker-icon.png"))) //$NON-NLS-1$
                + ",iconRetinaUrl:" + GeoMarkerBatches.json(dataUri(vendorBytes(LEAFLET_IMAGES + "marker-icon-2x.png"))) //$NON-NLS-1$ //$NON-NLS-2$
                + ",shadowUrl:" + GeoMarkerBatches.json(dataUri(vendorBytes(LEAFLET_IMAGES + "marker-shadow.png"))) //$NON-NLS-1$ //$NON-NLS-2$
                + "});"; //$NON-NLS-1$
    }

    /** A PNG as a {@code data:} URI. */
    static String dataUri(byte[] png) {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(png); //$NON-NLS-1$
    }

    private static String replaceOnce(String html, Pattern element, String replacement) {
        Matcher matcher = element.matcher(html);
        if (!matcher.find()) {
            throw new IllegalStateException("The map page of iped-geo has no " + element.pattern()); //$NON-NLS-1$
        }
        int start = matcher.start();
        int end = matcher.end();
        if (matcher.find()) {
            throw new IllegalStateException("The map page of iped-geo has more than one " + element.pattern()); //$NON-NLS-1$
        }
        return html.substring(0, start) + replacement + html.substring(end);
    }

    /** A resource of {@code iped-geo} as text (UTF-8, line feeds only). */
    static String text(GeoResources geo, String path) {
        return new String(bytes(geo, path), StandardCharsets.UTF_8).replace("\r\n", "\n"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    static byte[] bytes(GeoResources geo, String path) {
        byte[] bytes;
        try {
            bytes = geo.read(path);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + GEO_ROOT + path, e); //$NON-NLS-1$
        }
        if (bytes == null) {
            throw new IllegalStateException("Resource of iped-geo not found: " + GEO_ROOT + path); //$NON-NLS-1$
        }
        return bytes;
    }

    /** An embedded file of {@link #VENDOR} as text (UTF-8, as it is). */
    static String vendorText(String path) {
        return new String(vendorBytes(path), StandardCharsets.UTF_8);
    }

    /** The bytes of an embedded file of this bundle. */
    public static byte[] vendorBytes(String path) {
        try (InputStream in = MapPage.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Embedded file of the map not found: " + path); //$NON-NLS-1$
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + path, e); //$NON-NLS-1$
        }
    }

    /**
     * A script of this bundle ({@code ipedmap.js}, {@code ipedmappage.js}):
     * ASCII and without a closing script tag, as it goes inline.
     */
    static String resource(String path) {
        String text = vendorText(path).replace("\r\n", "\n"); //$NON-NLS-1$ //$NON-NLS-2$
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7f) {
                throw new IllegalStateException("Script " + path + " is not ASCII at index " + i); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        if (text.toLowerCase(Locale.ROOT).contains("</script")) { //$NON-NLS-1$
            throw new IllegalStateException("Script " + path + " closes its script element"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return text;
    }
}
