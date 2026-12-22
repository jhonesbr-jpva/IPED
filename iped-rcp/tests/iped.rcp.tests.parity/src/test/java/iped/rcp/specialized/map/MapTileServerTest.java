package iped.rcp.specialized.map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.rcp.tests.parity.NetworkLegs;

/**
 * Task T137 (2/2): the tile delivery of the map, the network exception of the
 * map page under the dead proxy of the web engine (option (c) of the row "T128
 * (rede do WebView2)", decided by the user on 2026-12-14; the rules of the
 * upstream precedent, PR #3036, applied to the local delivery).
 *
 * <ul>
 * <li>Only the URLs of the template of the current source of a stamp are
 * fetched: another host, a placeholder that would add a path, a user or a
 * port, a retired stamp, the previous source after a new choice, a source of
 * Google and a template with a user are refused, without any request to a tile
 * server.</li>
 * <li>No redirect is followed, no cookie is kept or sent, the
 * {@code User-Agent} names IPED, only images come back, at most the size
 * fixed, with {@code Cache-Control: no-store}; the tiles are kept in memory by
 * the caching headers of their server.</li>
 * <li>The hardening of the HTTP server: the token, the {@code Host}, GET and
 * HEAD only.</li>
 * <li>The three sources of the legacy {@code GEOConfig.txt} give an image
 * through the delivery (opt-in, {@link NetworkLegs}: the leg reaches the tile
 * servers of the internet; also skipped by assumption without them).</li>
 * <li>Task T266: the fetcher of the application follows the default
 * {@link ProxySelector} of the JVM, the one {@code -Djava.net.useSystemProxies=true}
 * of the product points at the proxy of the system: with a proxy, the tile
 * comes through it; without one, direct, as before.</li>
 * </ul>
 */
class MapTileServerTest {

    private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1, 2, 3 };

    private final List<HttpServer> servers = new ArrayList<>();
    private MapTileServer delivery;

    @AfterEach
    void stopServers() {
        servers.forEach(server -> server.stop(0));
        if (delivery != null) {
            delivery.stop();
        }
    }

    /** A delivery whose fetcher records the URIs and answers {@code answer}. */
    private static MapTileServer recording(List<URI> fetched, MapTileServer.Fetched answer) {
        return new MapTileServer(uri -> {
            fetched.add(uri);
            return answer;
        });
    }

    private static List<String> segments(long stamp, String url) {
        return List.of(Long.toString(stamp), encodeComponent(url));
    }

    /** As {@code encodeURIComponent} of the page. */
    static String encodeComponent(String url) {
        return URLEncoder.encode(url, StandardCharsets.UTF_8).replace("+", "%20").replace("%21", "!")
                .replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%7E", "~");
    }

    private static MapTileServer.Fetched image() {
        return new MapTileServer.Fetched(200, "image/png", PNG, "max-age=600", null);
    }

    @Test
    void onlyTheUrlsOfTheTemplateOfTheStampAreFetched() {
        List<URI> fetched = new ArrayList<>();
        MapTileServer server = recording(fetched, image());
        long stamp = server.openStamp(new TileSource("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"));

        MapTileServer.Resolved ok = server.resolve(segments(stamp, "https://a.tile.openstreetmap.org/5/10/12.png"), null);
        assertEquals(200, ok.status());
        assertEquals("image/png", ok.contentType());
        assertArrayEquals(PNG, ok.body());
        assertEquals(List.of(URI.create("https://a.tile.openstreetmap.org/5/10/12.png")), fetched);

        for (String other : List.of("https://evil.example.com/5/10/12.png",
                "https://a.tile.openstreetmap.org/5/10/12/x.png", // a placeholder that would add a path
                "https://a.tile.openstreetmap.org/5/10?/12.png", //
                "https://user@a.tile.openstreetmap.org/5/10/12.png", // a user before the host
                "https://evil.example.com:443@a.tile.openstreetmap.org/5/10/12.png", //
                "https://a.tile.openstreetmap.org:8443/5/10/12.png", // a port
                "http://a.tile.openstreetmap.org/5/10/12.png", // another scheme
                "https://a.tile.openstreetmap.org/5/10/12.png#frag")) {
            assertEquals(404, server.resolve(segments(stamp, other), null).status(), other);
        }
        assertEquals(1, fetched.size(), "no request for a refused URL: " + fetched);

        // a query, an unknown stamp, a bad encoding, a missing segment
        assertEquals(404, server.resolve(segments(stamp, "https://a.tile.openstreetmap.org/5/10/13.png"), "x=1").status());
        assertEquals(404, server.resolve(segments(stamp + 99, "https://a.tile.openstreetmap.org/5/10/13.png"), null).status());
        assertEquals(404, server.resolve(List.of(Long.toString(stamp), "https%3A%2F%2Fa.tile.openstreetmap.org%2F5%2F1%2F2.png%ZZ"), null).status());
        assertEquals(404, server.resolve(List.of(Long.toString(stamp), "https://a.tile.openstreetmap.org/5/1/2.png"), null).status());
        assertEquals(404, server.resolve(List.of(Long.toString(stamp)), null).status());
        assertEquals(1, fetched.size());
    }

    @Test
    void aNewChoiceServesTheNewSourceOnlyAndARetiredStampNothing() {
        List<URI> fetched = new ArrayList<>();
        MapTileServer server = recording(fetched, image());
        long stamp = server.openStamp(new TileSource("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"));
        String osm = "https://b.tile.openstreetmap.org/3/2/1.png";
        String esri = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/3/1/2";
        assertEquals(200, server.resolve(segments(stamp, osm), null).status());
        assertEquals(404, server.resolve(segments(stamp, esri), null).status());

        server.allow(stamp, new TileSource(
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"));
        assertEquals(200, server.resolve(segments(stamp, esri), null).status());
        assertEquals(404, server.resolve(segments(stamp, "https://b.tile.openstreetmap.org/3/2/2.png"), null).status());

        server.retire(stamp);
        assertFalse(server.isOpen(stamp));
        assertEquals(404, server.resolve(segments(stamp, esri), null).status());
        assertEquals(2, fetched.size(), "fetched: " + fetched);
    }

    @Test
    void theQuadOfBingAndTheRetinaSuffixMatchTheirPlaceholders() {
        List<URI> fetched = new ArrayList<>();
        MapTileServer server = recording(fetched, image());
        long bing = server.openStamp(new TileSource("http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1"));
        assertEquals(200, server.resolve(segments(bing, "http://r1.ortho.tiles.virtualearth.net/tiles/r0231.png?g=1"), null).status());
        assertEquals(404, server.resolve(segments(bing, "http://r1.ortho.tiles.virtualearth.net/tiles/r0231.png?g=2"), null).status());
        long retina = server.openStamp(new TileSource("https://tiles.example.org/{z}/{x}/{y}{r}.png"));
        assertEquals(200, server.resolve(segments(retina, "https://tiles.example.org/4/3/2@2x.png"), null).status());
        assertEquals(2, fetched.size());
    }

    @Test
    void googleSourcesTemplatesWithAUserAndOtherSchemesAreNeverServed() {
        List<URI> fetched = new ArrayList<>();
        MapTileServer server = recording(fetched, image());
        long google = server.openStamp(new TileSource("https://maps.googleapis.com/maps/api/js?mapType=roadmap&key=K"));
        assertEquals(404, server.resolve(segments(google, "https://maps.googleapis.com/maps/api/js?mapType=roadmap&key=K"), null).status());
        long user = server.openStamp(new TileSource("https://me:secret@tiles.example.org/{z}/{x}/{y}.png"));
        assertTrue(new TileSource("https://me:secret@tiles.example.org/{z}/{x}/{y}.png").hasUserInfo());
        assertEquals(404, server.resolve(segments(user, "https://me:secret@tiles.example.org/1/2/3.png"), null).status());
        long ftp = server.openStamp(new TileSource("ftp://tiles.example.org/{z}/{x}/{y}.png"));
        assertEquals(404, server.resolve(segments(ftp, "ftp://tiles.example.org/1/2/3.png"), null).status());
        long none = server.openStamp(null);
        assertEquals(404, server.resolve(segments(none, "https://tiles.example.org/1/2/3.png"), null).status());
        assertTrue(fetched.isEmpty(), "fetched: " + fetched);
    }

    @Test
    void redirectsNonImagesAndFailuresGiveNoTile() {
        long[] stamp = new long[1];
        AtomicInteger calls = new AtomicInteger();
        Map<String, MapTileServer.Fetched> answers = Map.of( //
                "/1.png", new MapTileServer.Fetched(302, null, new byte[0], null, null), //
                "/2.png", new MapTileServer.Fetched(200, "text/html", "<html>".getBytes(StandardCharsets.UTF_8), null, null), //
                "/3.png", new MapTileServer.Fetched(404, null, new byte[0], null, null));
        MapTileServer server = new MapTileServer(uri -> {
            calls.incrementAndGet();
            if (uri.getPath().equals("/4.png")) {
                throw new IOException("connection refused");
            }
            return answers.get(uri.getPath());
        });
        stamp[0] = server.openStamp(new TileSource("https://tiles.example.org/{z}.png"));
        assertEquals(502, server.resolve(segments(stamp[0], "https://tiles.example.org/1.png"), null).status());
        assertEquals(502, server.resolve(segments(stamp[0], "https://tiles.example.org/2.png"), null).status());
        assertEquals(404, server.resolve(segments(stamp[0], "https://tiles.example.org/3.png"), null).status());
        assertEquals(502, server.resolve(segments(stamp[0], "https://tiles.example.org/4.png"), null).status());
        assertEquals(4, calls.get());
        assertEquals(4, server.failed());
    }

    @Test
    void tilesAreKeptInMemoryByTheirCachingHeaders() {
        AtomicInteger calls = new AtomicInteger();
        MapTileServer server = new MapTileServer(uri -> {
            calls.incrementAndGet();
            return new MapTileServer.Fetched(200, "image/jpeg; charset=binary", PNG,
                    uri.getPath().startsWith("/nostore") ? "no-store" : "public, max-age=3600", null);
        });
        long stamp = server.openStamp(new TileSource("https://tiles.example.org/{z}/{x}.png"));
        MapTileServer.Resolved first = server.resolve(segments(stamp, "https://tiles.example.org/1/2.png"), null);
        assertEquals("image/jpeg", first.contentType());
        server.resolve(segments(stamp, "https://tiles.example.org/1/2.png"), null);
        assertEquals(1, calls.get(), "the second request comes from memory");
        long other = server.openStamp(new TileSource("https://tiles.example.org/nostore/{z}.png"));
        server.resolve(segments(other, "https://tiles.example.org/nostore/1.png"), null);
        server.resolve(segments(other, "https://tiles.example.org/nostore/1.png"), null);
        assertEquals(3, calls.get(), "no-store is not kept");
    }

    @Test
    void theTimeToLiveFollowsCacheControlThenExpires() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 15, 12, 0, 0, 0, ZoneOffset.UTC);
        assertEquals(Duration.ofSeconds(600), MapTileServer.timeToLive("max-age=600, stale-while-revalidate=604800", null, now));
        // the answer of tile.openstreetmap.org: a day and more, kept a day at most
        assertEquals(MapTileServer.MAX_TTL, MapTileServer.timeToLive("max-age=87859, stale-while-revalidate=604800", null, now));
        assertEquals(MapTileServer.MAX_TTL, MapTileServer.timeToLive("public, max-age=31536000", null, now));
        assertEquals(Duration.ZERO, MapTileServer.timeToLive("no-cache", null, now));
        assertEquals(Duration.ZERO, MapTileServer.timeToLive("private, no-store", null, now));
        String expires = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusMinutes(30));
        assertEquals(Duration.ofMinutes(30), MapTileServer.timeToLive(null, expires, now));
        assertEquals(Duration.ZERO, MapTileServer.timeToLive(null, "not a date", now));
        assertEquals(MapTileServer.DEFAULT_TTL, MapTileServer.timeToLive(null, null, now));
    }

    @Test
    void decodingIsTheOneOfEncodeUriComponentOnly() {
        assertEquals("https://a.b/1/2.png?x=1&y=é", MapTileServer.decodeComponent(encodeComponent("https://a.b/1/2.png?x=1&y=é")));
        assertNull(MapTileServer.decodeComponent("https://a.b/1.png"), "a raw / is no encoded segment");
        assertNull(MapTileServer.decodeComponent("%E9"), "not UTF-8");
        assertNull(MapTileServer.decodeComponent("%4"));
        assertNull(MapTileServer.decodeComponent(""));
        assertEquals("https://a.b/x%20y/%7Bz%7D", MapTileServer.toUri("https://a.b/x y/{z}").toString());
        assertNull(MapTileServer.toUri("https://u@a.b/1.png"));
        assertNull(MapTileServer.toUri("file:///c:/x.png"));
        assertNull(MapTileServer.toUri("https:///1.png"));
    }

    // ------------------------------------------------------------------
    // HTTP

    @Test
    void theServerChecksTheTokenTheHostAndTheMethod() throws Exception {
        List<URI> fetched = Collections.synchronizedList(new ArrayList<>());
        delivery = recording(fetched, image());
        long stamp = delivery.openStamp(new TileSource("https://tiles.example.org/{z}/{x}/{y}.png"));
        URI base = delivery.tileBase(stamp);
        String tile = base + encodeComponent("https://tiles.example.org/1/2/3.png");
        HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();

        HttpResponse<byte[]> ok = client.send(HttpRequest.newBuilder(URI.create(tile)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, ok.statusCode());
        assertArrayEquals(PNG, ok.body());
        assertEquals("no-store", ok.headers().firstValue("Cache-Control").orElse(null));
        assertEquals("nosniff", ok.headers().firstValue("X-Content-Type-Options").orElse(null));
        assertEquals("image/png", ok.headers().firstValue("Content-Type").orElse(null));

        HttpResponse<Void> head = client.send(HttpRequest.newBuilder(URI.create(tile)).method("HEAD",
                HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
        assertEquals(200, head.statusCode());

        String wrongToken = tile.replace(base.getPath().substring(1, 33), "f".repeat(32));
        assertEquals(403, client.send(HttpRequest.newBuilder(URI.create(wrongToken)).GET().build(),
                HttpResponse.BodyHandlers.discarding()).statusCode());
        assertEquals(405, client.send(HttpRequest.newBuilder(URI.create(tile)).POST(HttpRequest.BodyPublishers.noBody())
                .build(), HttpResponse.BodyHandlers.discarding()).statusCode());
        assertEquals(403, rawStatus(base.getPort(), "GET " + URI.create(tile).getRawPath() + " HTTP/1.1\r\nHost: localhost:"
                + base.getPort() + "\r\nConnection: close\r\n\r\n"));
        assertEquals(1, fetched.size(), "one fetch for the GET, the HEAD from memory: " + fetched);
    }

    @Test
    void theJavaFetcherFollowsNoRedirectKeepsNoCookieAndNamesIped() throws Exception {
        List<Map<String, List<String>>> requests = Collections.synchronizedList(new ArrayList<>());
        Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
        HttpServer tiles = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 8);
        tiles.createContext("/", exchange -> {
            requests.add(Map.copyOf(exchange.getRequestHeaders()));
            String path = exchange.getRequestURI().getPath();
            hits.computeIfAbsent(path, key -> new AtomicInteger()).incrementAndGet();
            if (path.startsWith("/redirect")) {
                exchange.getResponseHeaders().set("Location", "/elsewhere/1.png");
                send(exchange, 302, new byte[0], null);
            } else {
                exchange.getResponseHeaders().set("Set-Cookie", "track=1; Path=/");
                send(exchange, 200, PNG, "image/png");
            }
        });
        tiles.start();
        servers.add(tiles);
        int port = tiles.getAddress().getPort();
        delivery = MapTileServer.get();
        long stamp = delivery.openStamp(new TileSource("http://127.0.0.1:" + port + "/{z}/{x}/{y}.png"));
        long redirect = delivery.openStamp(new TileSource("http://127.0.0.1:" + port + "/redirect/{z}.png"));
        try {
            HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
            for (String tile : List.of("1/2/3", "1/2/4")) {
                HttpResponse<byte[]> answer = client.send(HttpRequest.newBuilder(URI.create(delivery.tileBase(stamp)
                        + encodeComponent("http://127.0.0.1:" + port + "/" + tile + ".png"))).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(200, answer.statusCode());
                assertArrayEquals(PNG, answer.body());
            }
            HttpResponse<Void> moved = client.send(HttpRequest.newBuilder(URI.create(delivery.tileBase(redirect)
                    + encodeComponent("http://127.0.0.1:" + port + "/redirect/1.png"))).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            assertEquals(502, moved.statusCode());
        } finally {
            delivery.retire(stamp);
            delivery.retire(redirect);
        }
        assertNull(hits.get("/elsewhere/1.png"), "the redirect was followed");
        assertEquals(3, requests.size(), "requests: " + requests);
        for (Map<String, List<String>> headers : requests) {
            assertEquals(List.of(MapTileServer.USER_AGENT), headers.get("User-agent"), headers.toString());
            assertNull(headers.get("Cookie"), "a cookie was sent: " + headers);
            assertNull(headers.get("Authorization"), headers.toString());
            assertNull(headers.get("Referer"), headers.toString());
        }
        assertTrue(MapTileServer.USER_AGENT.startsWith("IPED/"));
    }

    /**
     * T266: the fetcher of the application ({@link MapTileServer.HttpFetcher})
     * takes the default {@link ProxySelector} of the JVM, which the product
     * points at the proxy of the system ({@code -Djava.net.useSystemProxies=true}
     * in the {@code vmArgs} of {@code iped-ui.product}, as the legacy
     * {@code Bootstrap} starts the JVM of the Swing UI). A test selector set as
     * the default stands for the proxy of the system (the tests never change a
     * system setting): with it pointing at a recording proxy on the loopback,
     * the tile of a source of a host that does not exist ({@code .invalid}, never
     * resolved: the client hands it to the proxy) comes through that proxy, as
     * a proxy request with the URL of the tile and the {@code User-Agent} of
     * IPED; with a selector without proxy (no proxy in the system), the tile of
     * a loopback tile server comes direct, as before, and the proxy sees
     * nothing. Each fetcher is built under its selector (the client takes the
     * default at the first fetch); the default of the JVM is restored at the
     * end.
     */
    @Test
    void theJavaFetcherFollowsTheDefaultProxySelectorOfTheJvm() throws Exception {
        List<String> proxied = Collections.synchronizedList(new ArrayList<>());
        HttpServer proxy = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 8);
        proxy.createContext("/", exchange -> {
            proxied.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " Host="
                    + exchange.getRequestHeaders().getFirst("Host") + " UA="
                    + exchange.getRequestHeaders().getFirst("User-Agent"));
            exchange.getResponseHeaders().set("Cache-Control", "max-age=600");
            send(exchange, 200, PNG, "image/png");
        });
        proxy.start();
        servers.add(proxy);
        List<String> direct = Collections.synchronizedList(new ArrayList<>());
        HttpServer tiles = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 8);
        tiles.createContext("/", exchange -> {
            direct.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            send(exchange, 200, PNG, "image/png");
        });
        tiles.start();
        servers.add(tiles);

        RecordingSelector systemProxy = new RecordingSelector(
                new Proxy(Proxy.Type.HTTP, new InetSocketAddress(InetAddress.getLoopbackAddress(), proxy.getAddress().getPort())));
        RecordingSelector noProxy = new RecordingSelector(Proxy.NO_PROXY);
        String remoteTile = "http://tiles.t266.invalid/5/10/12.png";
        String localTile = "http://127.0.0.1:" + tiles.getAddress().getPort() + "/5/10/12.png";
        ProxySelector previous = ProxySelector.getDefault();
        try {
            ProxySelector.setDefault(systemProxy);
            MapTileServer behindProxy = new MapTileServer(new MapTileServer.HttpFetcher());
            long stamp = behindProxy.openStamp(new TileSource("http://tiles.t266.invalid/{z}/{x}/{y}.png"));
            MapTileServer.Resolved through = behindProxy.resolve(segments(stamp, remoteTile), null);
            assertEquals(200, through.status(), "the tile through the proxy of the JVM: " + proxied);
            assertArrayEquals(PNG, through.body());
            assertEquals(List.of(URI.create(remoteTile)), systemProxy.asked);
            assertEquals(List.of(), systemProxy.failed, "no connection to the proxy failed");
            assertEquals(List.of("GET " + remoteTile + " Host=tiles.t266.invalid UA=" + MapTileServer.USER_AGENT), proxied);

            ProxySelector.setDefault(noProxy);
            MapTileServer withoutProxy = new MapTileServer(new MapTileServer.HttpFetcher());
            long local = withoutProxy.openStamp(new TileSource("http://127.0.0.1:" + tiles.getAddress().getPort()
                    + "/{z}/{x}/{y}.png"));
            MapTileServer.Resolved straight = withoutProxy.resolve(segments(local, localTile), null);
            assertEquals(200, straight.status(), "the tile without a proxy: " + direct);
            assertArrayEquals(PNG, straight.body());
            assertEquals(List.of(URI.create(localTile)), noProxy.asked);
            assertEquals(List.of("GET /5/10/12.png"), direct);
            assertEquals(1, proxied.size(), "the proxy saw the direct fetch: " + proxied);
        } finally {
            ProxySelector.setDefault(previous);
        }
        assertSame(previous, ProxySelector.getDefault(), "the default selector of the JVM is restored");
    }

    /**
     * A selector that stands for the proxy configuration of the system: it
     * answers {@code proxy} for every URI and records the URIs it is asked for
     * and the connections that failed.
     */
    private static final class RecordingSelector extends ProxySelector {

        final List<URI> asked = Collections.synchronizedList(new ArrayList<>());
        final List<String> failed = Collections.synchronizedList(new ArrayList<>());
        private final Proxy proxy;

        RecordingSelector(Proxy proxy) {
            this.proxy = proxy;
        }

        @Override
        public List<Proxy> select(URI uri) {
            asked.add(uri);
            return List.of(proxy);
        }

        @Override
        public void connectFailed(URI uri, SocketAddress address, IOException failure) {
            failed.add(uri + " " + address + " " + failure);
        }
    }

    /**
     * The three sources of the legacy {@code GEOConfig.txt} give an image
     * through the delivery, with the URLs the page makes (Bing by its quad
     * key, as {@code L.KML.js:12-27} makes it). Needs network: each source is
     * fetched only when its own host and port can be reached (Bing on port 80,
     * the others on 443), and the leg is skipped by assumption when none can
     * (wave 5 integration, 2026-12-18: before, one host stood for the three, and
     * a network that filters one of them failed the leg). Opt-in since the wave 6
     * integration (2026-12-22, {@link NetworkLegs}).
     */
    @Test
    void theLegacySourcesGiveTilesThroughTheDelivery() throws Exception {
        NetworkLegs.assumeOptedIn("the tile servers of the internet");
        Map<String, String> sources = Map.of( //
                "https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", "https://a.tile.openstreetmap.org/5/10/12.png", //
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/5/12/10", //
                "http://r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}.png?g=1",
                "http://r1.ortho.tiles.virtualearth.net/tiles/r0231.png?g=1");
        Map<String, String> reachable = new java.util.TreeMap<>();
        List<String> unreachable = new ArrayList<>();
        for (Map.Entry<String, String> source : sources.entrySet()) {
            URI tile = URI.create(source.getValue());
            int port = tile.getPort() >= 0 ? tile.getPort() : "https".equals(tile.getScheme()) ? 443 : 80;
            if (reachable(tile.getHost(), port)) {
                reachable.put(source.getKey(), source.getValue());
            } else {
                unreachable.add(tile.getHost() + ":" + port);
            }
        }
        assumeTrue(!reachable.isEmpty(), "no network to the tile servers " + unreachable);
        if (!unreachable.isEmpty()) {
            System.out.println("T137 tile servers not reached, their sources not fetched: " + unreachable);
        }
        delivery = MapTileServer.get();
        HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
        List<String> failures = new ArrayList<>();
        for (Map.Entry<String, String> source : reachable.entrySet()) {
            long stamp = delivery.openStamp(new TileSource(source.getKey()));
            try {
                HttpResponse<byte[]> answer = client.send(HttpRequest.newBuilder(URI.create(delivery.tileBase(stamp)
                        + encodeComponent(source.getValue()))).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                String type = answer.headers().firstValue("Content-Type").orElse("");
                if (answer.statusCode() != 200 || !type.startsWith("image/") || answer.body().length < 100) {
                    failures.add(source.getValue() + " -> " + answer.statusCode() + " " + type + " " + answer.body().length);
                }
            } finally {
                delivery.retire(stamp);
            }
        }
        assertTrue(failures.isEmpty(), "tiles not served: " + failures);
    }

    private static boolean reachable(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 5000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static int rawStatus(int port, String request) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            String line = new String(socket.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);
            return Integer.parseInt(line.substring(9, 12));
        }
    }

    private static void send(HttpExchange exchange, int status, byte[] body, String type) throws IOException {
        if (type != null) {
            exchange.getResponseHeaders().set("Content-Type", type);
        }
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
        exchange.close();
    }
}
