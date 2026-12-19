package iped.rcp.specialized.map;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import iped.engine.Version;
import iped.rcp.core.geo.MapTileSettings.TileSource;

/**
 * The tile delivery of the map (task T137): the network exception of the map
 * page under the dead proxy of the web engine (user decision of 2026-12-14,
 * option (c) of the row "T128 (rede do WebView2)"; the dead proxy is task
 * T128 (c), {@code BrowserDataFolder.EDGE_ARGS}). The browser process of the
 * application keeps no network (but the hosts of the Google Maps JavaScript API
 * and of its tiles, for the Google mode, task T137 (b)); the tile layer of the
 * map page asks this local delivery for each tile ({@code ipedmappage.js}), and
 * the delivery fetches it in Java from the source of tiles the user chose, and
 * only from it.
 *
 * <h2>Route</h2>
 * An HTTP server of the JDK on {@code 127.0.0.1} and a random port of its own
 * (not the port of the delivery of the web viewers, whose connections and
 * threads a slow tile server would hold), with a random token of 128 bits as
 * the first segment of every path: {@code /<token>/<stamp>/<tile URL>}, the
 * tile URL being the one Leaflet made from the template, encoded as one
 * segment ({@code encodeURIComponent}). A stamp is opened by a map page
 * ({@link #openStamp}) with its source, which a new choice of the user replaces
 * ({@link #allow}: the previous source is no longer served) and the end of the
 * page retires ({@link #retire}).
 *
 * <h2>Rules (the upstream precedent, PR #3036, applied to the local delivery)</h2>
 * <ul>
 * <li>only a URL that matches the template of the current source of its stamp
 * ({@link TileSource#urlPattern()}: each placeholder stands for part of one
 * segment, without {@code /}, {@code ?} nor {@code #}, and in the host without
 * {@code @} nor {@code :} either, so that no value adds a user, a port or a
 * path), with the scheme {@code http} or {@code https}; a source of Google (its
 * layer is no tile layer) and a template that names a user are never
 * served;</li>
 * <li>no redirect is followed (an answer 3xx is a failure), no cookie is sent
 * or kept (no cookie handler), no credential is sent (no authenticator, no
 * template with a user); the proxy is the one of the Java runtime
 * ({@link ProxySelector#getDefault()}, as the legacy JavaFX map used it),
 * which follows the proxy configured in the system: the JVM of the UI starts
 * with {@code -Djava.net.useSystemProxies=true} (task T266, see
 * {@link HttpFetcher}); the {@code User-Agent} names IPED;</li>
 * <li>only an image comes back ({@code image/*}), at most
 * {@value #MAX_TILE_BYTES} bytes, with {@code Cache-Control: no-store}: the
 * tiles, which say where the investigated items are, are kept in memory only
 * ({@link TileCache}, by the caching headers of the tile server, as the
 * policies of the public tile servers ask), never on the disk of the web
 * engine;</li>
 * <li>the hardening of the delivery of the viewers: the token compared in
 * constant time, the {@code Host} checked ({@code 127.0.0.1:<port>}), only GET
 * and HEAD, a bounded pool of daemon threads, never the UI thread, the tile
 * URLs (locations) in the log only at DEBUG and without the token.</li>
 * </ul>
 * The browser process asks only {@code 127.0.0.1}, which the dead proxy lets
 * pass for the local deliveries; a page of evidence cannot reach this delivery
 * (it knows no token, and its Content-Security-Policy loads nothing from
 * another origin), so the dead proxy keeps no exception.
 *
 * <p>
 * One delivery per process ({@link #get()}): it starts on demand and stops at
 * the end of the workbench (the map part runs {@link #stop()} when the display
 * is disposed). Thread-safe.
 */
public final class MapTileServer {

    private static final Logger LOGGER = LoggerFactory.getLogger(MapTileServer.class);

    /** Handler threads: as many as the connections a browser opens to one host. */
    static final int MAX_THREADS = 6;

    /** Name prefix of the handler threads. */
    static final String THREAD_PREFIX = "iped-map-tiles-"; //$NON-NLS-1$

    /** The largest tile served. */
    static final int MAX_TILE_BYTES = 8 * 1024 * 1024;

    /** The memory of the tiles kept for the session. */
    static final long CACHE_BYTES = 64L * 1024 * 1024;

    /** How long a tile is kept when its server gives no caching header. */
    static final Duration DEFAULT_TTL = Duration.ofHours(1);

    /** How long a tile is kept at most. */
    static final Duration MAX_TTL = Duration.ofHours(24);

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);

    /** The {@code User-Agent} of the tile requests: the application, as the policies of the public tile servers ask. */
    public static final String USER_AGENT = "IPED/" + Version.APP_VERSION + " (+https://github.com/sepinf-inc/IPED)"; //$NON-NLS-1$ //$NON-NLS-2$

    /** The Content-Security-Policy of every response: nothing loads from a tile. */
    static final String CSP_NONE = "default-src 'none'; base-uri 'none'; form-action 'none'"; //$NON-NLS-1$

    private static final MapTileServer PROCESS = new MapTileServer(new HttpFetcher());

    private final Fetcher fetcher;
    private final ConcurrentHashMap<Long, Allowed> stamps = new ConcurrentHashMap<>();
    private final AtomicLong nextStamp = new AtomicLong();
    private final TileCache cache = new TileCache(CACHE_BYTES);
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private final AtomicLong served = new AtomicLong();
    private final AtomicLong refused = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong fetches = new AtomicLong();
    private Delivery delivery;

    /** The source a stamp serves ({@code null}: none) and the pattern of its tile URLs. */
    private record Allowed(TileSource source, Pattern pattern) {

        static Allowed of(TileSource source) {
            return new Allowed(source, source == null ? null : source.urlPattern());
        }
    }

    /** Fetches the bytes of a tile URL (the seam of the unit tests). */
    @FunctionalInterface
    interface Fetcher {
        Fetched fetch(URI uri) throws IOException;
    }

    /**
     * What a tile server answered.
     *
     * @param status       the HTTP status
     * @param contentType  the media type, or {@code null}
     * @param body         the bytes (of a 200), else empty
     * @param cacheControl the {@code Cache-Control} header, or {@code null}
     * @param expires      the {@code Expires} header, or {@code null}
     */
    record Fetched(int status, String contentType, byte[] body, String cacheControl, String expires) {
    }

    /** What a request resolves to (no HTTP type: the unit tests call it). */
    record Resolved(int status, String contentType, byte[] body) {

        static Resolved of(int status) {
            return new Resolved(status, null, null);
        }
    }

    MapTileServer(Fetcher fetcher) {
        this.fetcher = fetcher;
    }

    /** The delivery of this process. */
    public static MapTileServer get() {
        return PROCESS;
    }

    // ------------------------------------------------------------------
    // stamps

    /**
     * Opens a stamp for a map page that shows the tiles of {@code source}
     * ({@code null}: none). Any thread; no I/O.
     */
    public long openStamp(TileSource source) {
        long stamp = nextStamp.incrementAndGet();
        stamps.put(stamp, Allowed.of(source));
        return stamp;
    }

    /**
     * Serves the tiles of {@code source} for {@code stamp} from now on, and no
     * longer those of the source it served (a new choice of the user). Nothing
     * when the stamp is not open. Any thread.
     */
    public void allow(long stamp, TileSource source) {
        stamps.computeIfPresent(stamp, (key, previous) -> Allowed.of(source));
    }

    /** Retires {@code stamp}: its tiles answer 404 from now on. Any thread. */
    public void retire(long stamp) {
        stamps.remove(stamp);
    }

    /** Whether {@code stamp} is open. */
    public boolean isOpen(long stamp) {
        return stamps.containsKey(stamp);
    }

    /** The source {@code stamp} serves, or {@code null}. */
    public TileSource sourceOf(long stamp) {
        Allowed allowed = stamps.get(stamp);
        return allowed == null ? null : allowed.source();
    }

    // ------------------------------------------------------------------
    // server

    /**
     * Starts the delivery if it is not running.
     *
     * @return its base URI, {@code http://127.0.0.1:<port>/<token>/}
     */
    public synchronized URI start() throws IOException {
        if (delivery == null) {
            delivery = Delivery.start(this);
        }
        return delivery.base;
    }

    /** Stops the delivery; the stamps stay open for a later start. Any thread. */
    public synchronized void stop() {
        Delivery running = delivery;
        delivery = null;
        if (running != null) {
            running.stop();
        }
    }

    /** Whether the delivery runs. */
    public synchronized boolean isRunning() {
        return delivery != null;
    }

    /**
     * The prefix of the tile URLs of {@code stamp}, which the page completes
     * with each tile URL encoded ({@code http://127.0.0.1:<port>/<token>/<stamp>/}),
     * starting the delivery if needed.
     */
    public URI tileBase(long stamp) throws IOException {
        return start().resolve(stamp + "/"); //$NON-NLS-1$
    }

    /** Tiles served (probe). */
    public long served() {
        return served.get();
    }

    /** Requests refused: no stamp, no source, a URL out of the template (probe). */
    public long refused() {
        return refused.get();
    }

    /** Tiles that could not be fetched (probe). */
    public long failed() {
        return failed.get();
    }

    /** Requests made to tile servers (probe). */
    public long fetches() {
        return fetches.get();
    }

    // ------------------------------------------------------------------
    // resolution (no HTTP type)

    /**
     * Resolves the raw segments after the token: {@code <stamp>/<encoded tile URL>}.
     * Any thread (a handler thread: it may fetch the tile).
     */
    Resolved resolve(List<String> segments, String rawQuery) {
        if (segments.size() != 2 || rawQuery != null) {
            return refuse("route"); //$NON-NLS-1$
        }
        long stamp = digits(segments.get(0));
        Allowed allowed = stamp < 0 ? null : stamps.get(stamp);
        if (allowed == null || allowed.source() == null) {
            return refuse("stamp"); //$NON-NLS-1$
        }
        TileSource source = allowed.source();
        if (!isServable(source)) {
            return refuse("source"); //$NON-NLS-1$
        }
        String url = decodeComponent(segments.get(1));
        if (url == null || !allowed.pattern().matcher(url).matches()) {
            return refuse("template"); //$NON-NLS-1$
        }
        URI uri = toUri(url);
        if (uri == null) {
            return refuse("url"); //$NON-NLS-1$
        }
        String key = uri.toString();
        TileCache.Tile cached = cache.get(key);
        if (cached != null) {
            served.incrementAndGet();
            return new Resolved(200, cached.contentType(), cached.body());
        }
        Fetched fetched;
        try {
            fetches.incrementAndGet();
            fetched = fetcher.fetch(uri);
        } catch (IOException | RuntimeException e) {
            return fail(uri, e.getClass().getSimpleName(), e.toString());
        }
        if (fetched.status() == 404) {
            failed.incrementAndGet();
            return Resolved.of(404);
        }
        if (fetched.status() != 200) {
            return fail(uri, "HTTP " + fetched.status(), "the tile server answered " + fetched.status() //$NON-NLS-1$ //$NON-NLS-2$
                    + (fetched.status() / 100 == 3 ? " (a redirect, which the map does not follow)" : "")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        String type = imageType(fetched.contentType());
        if (type == null) {
            return fail(uri, "type", "the tile server answered " + fetched.contentType() + ", not an image"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        Duration ttl = timeToLive(fetched.cacheControl(), fetched.expires(), ZonedDateTime.now());
        if (!ttl.isZero()) {
            cache.put(key, new TileCache.Tile(type, fetched.body(), System.nanoTime() + ttl.toNanos()));
        }
        served.incrementAndGet();
        return new Resolved(200, type, fetched.body());
    }

    /** Whether the tiles of {@code source} may be fetched: a template of http or https, without a user, not Google. */
    static boolean isServable(TileSource source) {
        String scheme = source.scheme();
        return !source.isGoogle() && !source.hasUserInfo() && ("http".equals(scheme) || "https".equals(scheme)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private Resolved refuse(String why) {
        refused.incrementAndGet();
        LOGGER.debug("Map tile request refused: {}", why); //$NON-NLS-1$
        return Resolved.of(404);
    }

    private Resolved fail(URI uri, String kind, String reason) {
        failed.incrementAndGet();
        String host = uri.getHost();
        if (warned.add(host + ' ' + kind)) {
            LOGGER.warn("Tiles of {} could not be fetched for the map: {}", host, reason); //$NON-NLS-1$
        } else {
            LOGGER.debug("Tile of {} not fetched: {}", host, reason); //$NON-NLS-1$
        }
        return Resolved.of(502);
    }

    /** The media type of an image ({@code image/...}, without parameters), else {@code null}. */
    static String imageType(String contentType) {
        if (contentType == null) {
            return null;
        }
        String type = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT); //$NON-NLS-1$
        return type.startsWith("image/") && type.length() > "image/".length() ? type : null; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * How long a tile is kept: none with {@code no-store} or {@code no-cache};
     * the {@code max-age} of {@code Cache-Control}, else the {@code Expires}
     * date, else {@link #DEFAULT_TTL}; at most {@link #MAX_TTL}.
     */
    static Duration timeToLive(String cacheControl, String expires, ZonedDateTime now) {
        if (cacheControl != null) {
            for (String directive : cacheControl.toLowerCase(Locale.ROOT).split(",")) { //$NON-NLS-1$
                String value = directive.trim();
                if (value.equals("no-store") || value.equals("no-cache")) { //$NON-NLS-1$ //$NON-NLS-2$
                    return Duration.ZERO;
                }
            }
            for (String directive : cacheControl.toLowerCase(Locale.ROOT).split(",")) { //$NON-NLS-1$
                String value = directive.trim();
                if (value.startsWith("max-age=")) { //$NON-NLS-1$
                    long seconds = digits(value.substring("max-age=".length()).trim()); //$NON-NLS-1$
                    if (seconds >= 0) {
                        return clamp(Duration.ofSeconds(seconds));
                    }
                }
            }
        }
        if (expires != null) {
            try {
                ZonedDateTime until = ZonedDateTime.parse(expires.trim(), DateTimeFormatter.RFC_1123_DATE_TIME);
                Duration left = Duration.between(now, until);
                return left.isNegative() ? Duration.ZERO : clamp(left);
            } catch (DateTimeParseException e) {
                return Duration.ZERO;
            }
        }
        return DEFAULT_TTL;
    }

    private static Duration clamp(Duration ttl) {
        return ttl.compareTo(MAX_TTL) > 0 ? MAX_TTL : ttl;
    }

    /**
     * A segment of a path decoded as {@code encodeURIComponent} encodes it:
     * the characters it leaves as they are, and {@code %XX} escapes of UTF-8;
     * {@code null} for anything else.
     */
    static String decodeComponent(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '%') {
                if (i + 2 >= raw.length()) {
                    return null;
                }
                int high = Character.digit(raw.charAt(i + 1), 16);
                int low = Character.digit(raw.charAt(i + 2), 16);
                if (high < 0 || low < 0) {
                    return null;
                }
                bytes.write((high << 4) | low);
                i += 2;
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || "-_.!~*'()".indexOf(c) >= 0) { //$NON-NLS-1$
                bytes.write(c);
            } else {
                return null;
            }
        }
        try {
            CharBuffer decoded = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray()));
            return decoded.toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /**
     * The URI to fetch for the tile URL {@code url}, as a browser would ask
     * it: the characters a URI cannot hold percent-encoded in UTF-8;
     * {@code null} unless it is an absolute {@code http} or {@code https} URI
     * with a host, without a user nor a fragment.
     */
    static URI toUri(String url) {
        URI uri;
        try {
            uri = new URI(encodeIllegal(url));
        } catch (URISyntaxException e) {
            return null;
        }
        String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) { //$NON-NLS-1$ //$NON-NLS-2$
            return null;
        }
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            return null;
        }
        return uri;
    }

    /** {@code url} with each character a URI cannot hold written as {@code %XX} of UTF-8. */
    static String encodeIllegal(String url) {
        StringBuilder out = new StringBuilder(url.length());
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            boolean legal = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || "-._~:/?#[]@!$&'()*+,;=%".indexOf(c) >= 0; //$NON-NLS-1$
            if (legal) {
                out.append(c);
            } else {
                int end = Character.isHighSurrogate(c) && i + 1 < url.length() ? i + 2 : i + 1;
                for (byte b : url.substring(i, end).getBytes(StandardCharsets.UTF_8)) {
                    out.append('%').append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xf, 16)))
                            .append(Character.toUpperCase(Character.forDigit(b & 0xf, 16)));
                }
                i = end - 1;
            }
        }
        return out.toString();
    }

    /** The value of a run of 1 to 18 ASCII digits, or -1. */
    static long digits(String text) {
        if (text == null || text.isEmpty() || text.length() > 18) {
            return -1;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
        }
        return Long.parseLong(text);
    }

    // ------------------------------------------------------------------
    // the tiles kept for the session

    /** The tiles in memory, by URL, the least recently used dropped first, at most a number of bytes. */
    static final class TileCache {

        /** A tile: its media type, its bytes and the {@link System#nanoTime()} it expires at. */
        record Tile(String contentType, byte[] body, long expiresAt) {
        }

        private final long maxBytes;
        private final LinkedHashMap<String, Tile> tiles = new LinkedHashMap<>(256, 0.75f, true);
        private long bytes;

        TileCache(long maxBytes) {
            this.maxBytes = maxBytes;
        }

        synchronized Tile get(String url) {
            Tile tile = tiles.get(url);
            if (tile == null) {
                return null;
            }
            if (System.nanoTime() - tile.expiresAt() >= 0) {
                tiles.remove(url);
                bytes -= tile.body().length;
                return null;
            }
            return tile;
        }

        synchronized void put(String url, Tile tile) {
            if (tile.body().length > maxBytes) {
                return;
            }
            Tile previous = tiles.put(url, tile);
            if (previous != null) {
                bytes -= previous.body().length;
            }
            bytes += tile.body().length;
            Iterator<Map.Entry<String, Tile>> eldest = tiles.entrySet().iterator();
            while (bytes > maxBytes && eldest.hasNext()) {
                bytes -= eldest.next().getValue().body().length;
                eldest.remove();
            }
        }

        synchronized int size() {
            return tiles.size();
        }

        synchronized long bytes() {
            return bytes;
        }
    }

    // ------------------------------------------------------------------
    // fetching

    /**
     * The fetcher of the application: the HTTP client of the JDK, without
     * redirects, cookies nor authenticator, with the proxy of the Java runtime:
     * the default {@link ProxySelector} of the JVM, taken when the client is
     * built, at the first fetch, and asked for every tile URL.
     *
     * <p>
     * Since task T266 the JVM of the UI starts with
     * {@code -Djava.net.useSystemProxies=true} (the {@code vmArgs} of
     * {@code iped-ui.product}, which the launcher {@code iped-ui} and the case
     * shims {@code IPED-SearchApp} use), as the legacy {@code Bootstrap} starts
     * the JVM of the Swing UI ({@code Bootstrap.java:270}, upstream #1446): the
     * default selector then follows the proxy configured in the system, so
     * behind a mandatory proxy the tiles of the URL-template sources come
     * through it, and without a proxy in the system they go direct, as before.
     * The other users of the network stack of Java in the JVM of the UI follow
     * the same selector: the content of the items of a case stored in MinIO
     * (the MinIO client of the engine, over OkHttp) and the BFAC client of task
     * T114 (the HTTP client of the JDK that {@code iped-bfac} builds). The web
     * engine of the {@code Browser} does not: it keeps the dead proxy of task
     * T128 (c), and the Google mode of the map goes direct to the hosts of its
     * bypass list (task T137 (b), divergence DV-136).
     *
     * <p>
     * Package-private for the unit test of T266 ({@code MapTileServerTest}),
     * which builds a fresh one under a default selector of its own.
     */
    static final class HttpFetcher implements Fetcher {

        private volatile HttpClient client;

        private HttpClient client() {
            HttpClient made = client;
            if (made == null) {
                synchronized (this) {
                    made = client;
                    if (made == null) {
                        HttpClient.Builder builder = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                                .connectTimeout(CONNECT_TIMEOUT);
                        ProxySelector proxies = ProxySelector.getDefault();
                        if (proxies != null) {
                            builder.proxy(proxies);
                        }
                        made = builder.build();
                        client = made;
                    }
                }
            }
            return made;
        }

        @Override
        public Fetched fetch(URI uri) throws IOException {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).header("User-Agent", USER_AGENT) //$NON-NLS-1$
                    .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8").GET().build(); //$NON-NLS-1$ //$NON-NLS-2$
            HttpResponse<InputStream> response;
            try {
                response = client().send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while fetching a tile", e); //$NON-NLS-1$
            }
            try (InputStream in = response.body()) {
                byte[] body = new byte[0];
                if (response.statusCode() == 200) {
                    body = in.readNBytes(MAX_TILE_BYTES + 1);
                    if (body.length > MAX_TILE_BYTES) {
                        throw new IOException("Tile larger than " + MAX_TILE_BYTES + " bytes"); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                }
                return new Fetched(response.statusCode(), response.headers().firstValue("Content-Type").orElse(null), //$NON-NLS-1$
                        body, response.headers().firstValue("Cache-Control").orElse(null), //$NON-NLS-1$
                        response.headers().firstValue("Expires").orElse(null)); //$NON-NLS-1$
            }
        }
    }

    // ------------------------------------------------------------------
    // HTTP

    /** A running HTTP server of the tile delivery. */
    private static final class Delivery {

        private static final int BACKLOG = 32;
        private static final long IDLE_THREAD_SECONDS = 30;
        private static final SecureRandom RANDOM = new SecureRandom();

        final HttpServer server;
        final ThreadPoolExecutor executor;
        final String token;
        final int port;
        final String host;
        final URI base;
        private final MapTileServer owner;
        private final byte[] tokenBytes;

        private Delivery(MapTileServer owner, HttpServer server, ThreadPoolExecutor executor, String token) {
            this.owner = owner;
            this.server = server;
            this.executor = executor;
            this.token = token;
            this.tokenBytes = token.getBytes(StandardCharsets.US_ASCII);
            this.port = server.getAddress().getPort();
            this.host = "127.0.0.1:" + port; //$NON-NLS-1$
            this.base = URI.create("http://" + host + '/' + token + '/'); //$NON-NLS-1$
        }

        static Delivery start(MapTileServer owner) throws IOException {
            AtomicInteger count = new AtomicInteger();
            ThreadFactory factory = runnable -> {
                Thread thread = new Thread(runnable, THREAD_PREFIX + count.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            };
            ThreadPoolExecutor executor = new ThreadPoolExecutor(MAX_THREADS, MAX_THREADS, IDLE_THREAD_SECONDS,
                    TimeUnit.SECONDS, new LinkedBlockingQueue<>(), factory);
            executor.allowCoreThreadTimeOut(true);
            HttpServer server;
            try {
                server = HttpServer.create(
                        new InetSocketAddress(InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }), 0), BACKLOG);
            } catch (IOException | RuntimeException e) {
                executor.shutdownNow();
                throw e;
            }
            byte[] secret = new byte[16];
            RANDOM.nextBytes(secret);
            Delivery delivery = new Delivery(owner, server, executor, HexFormat.of().formatHex(secret));
            server.createContext("/", delivery::handle); //$NON-NLS-1$
            server.setExecutor(executor);
            // the dispatcher thread takes the daemon flag of the thread that
            // starts it: start it from a (daemon) handler thread
            Future<?> started = executor.submit(server::start);
            try {
                started.get(30, TimeUnit.SECONDS);
            } catch (ExecutionException | TimeoutException e) {
                server.stop(0);
                executor.shutdownNow();
                throw new IOException("Could not start the tile delivery of the map", e); //$NON-NLS-1$
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                server.stop(0);
                executor.shutdownNow();
                throw new IOException("Interrupted while starting the tile delivery of the map", e); //$NON-NLS-1$
            }
            LOGGER.info("Tile delivery of the map started on 127.0.0.1:{}", delivery.port); //$NON-NLS-1$
            return delivery;
        }

        void stop() {
            server.stop(0);
            executor.shutdownNow();
            LOGGER.info("Tile delivery of the map on 127.0.0.1:{} stopped", port); //$NON-NLS-1$
        }

        private void handle(HttpExchange exchange) {
            String method = exchange.getRequestMethod();
            int status = 0;
            try (exchange) {
                List<String> segments = segmentsAfterToken(exchange.getRequestURI().getRawPath());
                Headers request = exchange.getRequestHeaders();
                List<String> hosts = request.get("Host"); //$NON-NLS-1$
                if (hosts == null || hosts.size() != 1 || !host.equals(hosts.get(0)) || segments == null) {
                    status = 403;
                    sendEmpty(exchange, status);
                    return;
                }
                boolean head = "HEAD".equals(method); //$NON-NLS-1$
                if (!head && !"GET".equals(method)) { //$NON-NLS-1$
                    exchange.getResponseHeaders().set("Allow", "GET, HEAD"); //$NON-NLS-1$ //$NON-NLS-2$
                    status = 405;
                    sendEmpty(exchange, status);
                    return;
                }
                Resolved resolved = owner.resolve(segments, exchange.getRequestURI().getRawQuery());
                status = resolved.status();
                if (resolved.body() == null) {
                    sendEmpty(exchange, status);
                    return;
                }
                Headers headers = exchange.getResponseHeaders();
                securityHeaders(headers);
                headers.set("Content-Type", resolved.contentType()); //$NON-NLS-1$
                if (head) {
                    headers.set("Content-Length", Integer.toString(resolved.body().length)); //$NON-NLS-1$
                    exchange.sendResponseHeaders(status, -1);
                    return;
                }
                exchange.sendResponseHeaders(status, resolved.body().length == 0 ? -1 : resolved.body().length);
                OutputStream out = exchange.getResponseBody();
                out.write(resolved.body());
                out.flush();
            } catch (IOException e) {
                // the engine closed the connection (a tile no longer shown)
                LOGGER.debug("Map tile request {} ended: {}", method, e.toString()); //$NON-NLS-1$
            } catch (RuntimeException e) {
                LOGGER.warn("Map tile request {} failed", method, e); //$NON-NLS-1$
            } finally {
                LOGGER.debug("Map tile request {} -> {}", method, status); //$NON-NLS-1$
            }
        }

        /** The raw segments after a correct token, or {@code null} (token compared in constant time). */
        private List<String> segmentsAfterToken(String rawPath) {
            if (rawPath == null || !rawPath.startsWith("/")) { //$NON-NLS-1$
                return null;
            }
            int end = rawPath.indexOf('/', 1);
            String candidate = end < 0 ? rawPath.substring(1) : rawPath.substring(1, end);
            if (!MessageDigest.isEqual(tokenBytes, candidate.getBytes(StandardCharsets.US_ASCII))) {
                return null;
            }
            if (end < 0) {
                return List.of();
            }
            return List.of(rawPath.substring(end + 1).split("/", -1)); //$NON-NLS-1$
        }

        private static void securityHeaders(Headers headers) {
            headers.set("Content-Security-Policy", CSP_NONE); //$NON-NLS-1$
            headers.set("X-DNS-Prefetch-Control", "off"); //$NON-NLS-1$ //$NON-NLS-2$
            headers.set("Referrer-Policy", "no-referrer"); //$NON-NLS-1$ //$NON-NLS-2$
            headers.set("Cache-Control", "no-store"); //$NON-NLS-1$ //$NON-NLS-2$
            headers.set("X-Content-Type-Options", "nosniff"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        private static void sendEmpty(HttpExchange exchange, int status) throws IOException {
            securityHeaders(exchange.getResponseHeaders());
            exchange.sendResponseHeaders(status, -1);
        }
    }
}
