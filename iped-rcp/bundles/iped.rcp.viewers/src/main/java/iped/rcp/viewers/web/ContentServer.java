package iped.rcp.viewers.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import iped.io.IStreamSource;
import iped.io.SeekableInputStream;

/**
 * Local delivery of the web content of the viewers (task T128; user decision
 * DS-04 (a) of 2026-12-08; research R15.2 and R15.3): an HTTP server of the
 * JDK ({@code com.sun.net.httpserver}, module {@code jdk.httpserver}, reached
 * under OSGi through the boot delegation of {@code com.sun.*} of the product)
 * on {@code 127.0.0.1} and a random port, inside the UI process. The
 * {@code Browser} of a viewer loads its page from here: the same origin for
 * the page, its attachments and the item (the PDF of pdf.js), no 2 MB limit of
 * {@code setText}, no resource extracted from a jar and no temporary file
 * written for the engine.
 *
 * <p>
 * Routes, under a random token of 128 bits (the first segment of every path):
 * <ul>
 * <li>{@code doc/<stamp>/}: the document published for a stamp;</li>
 * <li>{@code att/<stamp>/<n>}: attachment {@code n} of a stamp;</li>
 * <li>{@code item/<stamp>}: the content of the item of a stamp, by byte
 * ranges (pdf.js);</li>
 * <li>{@code res/<path>}: resources of the application (scripts and style
 * sheets of the viewers, {@code iped/rcp/viewers/web/} of this bundle);</li>
 * <li>{@code pdfjs/<path>}: the pdf.js distribution (task T136,
 * {@code web/vendor/pdfjs/} of this bundle).</li>
 * </ul>
 * The paths are opaque — token, stamp and index, never the name, hash or path
 * of an item or of the case, which the SmartScreen filter and the DevTools of
 * the engine would see. A <em>stamp</em> is the stamp of an input of the
 * viewer coordinator ({@code ViewerLoadCoordinator}, task T126), which opens it
 * when it publishes the input and retires it when it releases the input: the
 * routes of a retired or unknown stamp answer 404, and content published for
 * it later is refused.
 *
 * <p>
 * Hardening (research R15.2): a request without the token, or with a
 * {@code Host} other than {@code 127.0.0.1:<port>} (DNS rebinding), gets 403
 * without a body; only GET and HEAD (405 otherwise); single byte ranges
 * ({@code Range}/206, 416 when unsatisfiable); every response carries
 * {@code Content-Security-Policy} (the policy of the document, else
 * {@link #CSP_NONE}), {@code X-DNS-Prefetch-Control: off},
 * {@code Referrer-Policy: no-referrer}, {@code Cache-Control: no-store} and
 * {@code X-Content-Type-Options: nosniff}; every body has an explicit media
 * type, with UTF-8 for the textual ones; the content is read only through the
 * engine APIs ({@link IStreamSource}/{@link SeekableInputStream}: an item
 * reads through the {@code SleuthkitClient}); requests are served by a bounded
 * pool of daemon threads, never on the UI thread; URLs go to the log only at
 * DEBUG, without the token.
 *
 * <p>
 * One delivery per process ({@link #get()}): it starts on demand
 * ({@link #start()}, implied by the URI methods) and stops at the end of the
 * workbench ({@link #stop()}, which {@link BrowserFactory} runs when the
 * display is disposed). The stamp registry works without the server, so the
 * coordinator never starts it. Thread-safe.
 */
public final class ContentServer {

    private static final Logger LOGGER = LoggerFactory.getLogger(ContentServer.class);

    /** Handler threads of the delivery: a bounded pool of daemon threads. */
    static final int MAX_THREADS = 4;

    /** Name prefix of the handler threads. */
    static final String THREAD_PREFIX = "iped-content-server-"; //$NON-NLS-1$

    /**
     * Content-Security-Policy of the responses that are not a document
     * (resources, attachments, items, errors): nothing loads from them.
     */
    public static final String CSP_NONE = "default-src 'none'; base-uri 'none'; form-action 'none'"; //$NON-NLS-1$

    /**
     * Content-Security-Policy of the viewers whose pages run scripts of their
     * own (chats, e-mail, MSG, audio; research R15.3): inline scripts and
     * handlers allowed, nothing from the network ({@code connect-src swt:} is
     * the {@code BrowserFunction} bridge of WebKitGTK). Since task T134 the
     * scripts may also fetch {@code data:} URLs, which read nothing from the
     * network: the {@code lottie-player.js} of the Discord chats loads the
     * animation of a sticker from the {@code data:} URL in its {@code src}.
     */
    public static final String CSP_WITH_PAGE_SCRIPTS = "default-src 'none'; img-src 'self' data:; " //$NON-NLS-1$
            + "style-src 'self' 'unsafe-inline' data:; font-src 'self' data:; script-src 'self' 'unsafe-inline'; " //$NON-NLS-1$
            + "connect-src swt: data:; object-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'"; //$NON-NLS-1$

    /**
     * Content-Security-Policy of the pdf.js page and of the files of its
     * distribution (task T136; research R15.3, confirmed by the Windows half of
     * spike S2): the scripts of the dist and of the application, WebAssembly
     * (the qcms, OpenJPEG and JBIG2 decoders) but no {@code eval}, the module
     * worker of the same origin, fetches of the same origin (the item by byte
     * ranges, locales, cmaps, fonts, profiles) and the {@code swt:} bridge of
     * WebKitGTK, nothing from the network.
     */
    public static final String CSP_PDFJS = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; " //$NON-NLS-1$
            + "worker-src 'self'; connect-src 'self' swt:; img-src 'self' data: blob:; " //$NON-NLS-1$
            + "style-src 'self' 'unsafe-inline'; font-src 'self' data:; object-src 'none'; frame-src 'none'; " //$NON-NLS-1$
            + "form-action 'none'; base-uri 'none'"; //$NON-NLS-1$

    /** Route of the documents. */
    static final String DOC = "doc"; //$NON-NLS-1$
    /** Route of the attachments. */
    static final String ATT = "att"; //$NON-NLS-1$
    /** Route of the item contents. */
    static final String ITEM = "item"; //$NON-NLS-1$
    /** Route of the resources of the application. */
    static final String RES = "res"; //$NON-NLS-1$
    /** Route of the pdf.js distribution. */
    static final String PDFJS = "pdfjs"; //$NON-NLS-1$

    /** Classpath folder of the resources of the application ({@code res/}). */
    static final String RESOURCE_FOLDER = "/iped/rcp/viewers/web/"; //$NON-NLS-1$
    /** Classpath folder of the pdf.js distribution ({@code pdfjs/}, task T136). */
    static final String PDFJS_FOLDER = "/web/vendor/pdfjs/"; //$NON-NLS-1$

    /** Media types of the resources, by extension; a resource of another extension is not served. */
    private static final Map<String, String> MEDIA_TYPES = Map.ofEntries(Map.entry("html", "text/html"), //$NON-NLS-1$ //$NON-NLS-2$
            Map.entry("htm", "text/html"), Map.entry("js", "text/javascript"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Map.entry("mjs", "text/javascript"), Map.entry("css", "text/css"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Map.entry("json", "application/json"), Map.entry("ftl", "text/plain"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Map.entry("properties", "text/plain"), Map.entry("txt", "text/plain"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Map.entry("svg", "image/svg+xml"), Map.entry("png", "image/png"), Map.entry("gif", "image/gif"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"), Map.entry("webp", "image/webp"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            Map.entry("ico", "image/x-icon"), Map.entry("wasm", "application/wasm"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Map.entry("woff", "font/woff"), Map.entry("woff2", "font/woff2"), Map.entry("ttf", "font/ttf"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            Map.entry("otf", "font/otf"), Map.entry("pfb", "application/x-font-type1"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Map.entry("bcmap", "application/octet-stream"), Map.entry("pdf", "application/pdf"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            Map.entry("icc", "application/vnd.iccprofile")); //$NON-NLS-1$ //$NON-NLS-2$

    /** The range of a satisfiable request is outside the body: 416. */
    static final ByteRange UNSATISFIABLE = new ByteRange(-1, -1);

    private static final ContentServer PROCESS = new ContentServer(classpath(RESOURCE_FOLDER), classpath(PDFJS_FOLDER));

    private final ConcurrentMap<Long, Entry> entries = new ConcurrentHashMap<>();
    private final ResourceRoot resources;
    private final ResourceRoot pdfjs;
    private Delivery delivery;

    /**
     * Body of a response: a media type and the bytes, opened on demand as a
     * seekable stream (the content of an item is read through the engine).
     */
    public interface Content {

        /**
         * Media type of the body; a textual type without a {@code charset}
         * parameter is sent with UTF-8.
         */
        String mediaType();

        /**
         * Opens the bytes, positioned at the start; the caller closes the
         * stream. Any thread.
         */
        SeekableInputStream open() throws IOException;

        /** A body of bytes held in memory (e.g. an assembled document). */
        static Content ofBytes(byte[] bytes, String mediaType) {
            byte[] copy = bytes.clone();
            return new Content() {
                @Override
                public String mediaType() {
                    return mediaType;
                }

                @Override
                public SeekableInputStream open() {
                    return new BytesStream(copy);
                }
            };
        }

        /**
         * A body read through a stream source of the engine, such as an
         * {@code IItem}: every request opens its own seekable stream.
         */
        static Content ofSource(IStreamSource source, String mediaType) {
            return new Content() {
                @Override
                public String mediaType() {
                    return mediaType;
                }

                @Override
                public SeekableInputStream open() throws IOException {
                    return source.getSeekableInputStream();
                }
            };
        }
    }

    /** Lookup of the resources of a route ({@code res/}, {@code pdfjs/}). */
    @FunctionalInterface
    interface ResourceRoot {
        /** The resource at {@code path} (slash-separated, already checked), or {@code null}. */
        URL find(String path);
    }

    /** A byte range of a body, both ends included. */
    record ByteRange(long first, long last) {
        long length() {
            return last - first + 1;
        }
    }

    /** What the delivery holds for an open stamp. */
    private static final class Entry {
        volatile Content document;
        volatile String documentPolicy;
        volatile List<Content> attachments = List.of();
        volatile Content item;
        /** Bytes of the item sent in responses (probe of the PDF of task T136, read by byte ranges). */
        final AtomicLong itemBytes = new AtomicLong();
        /** Requests of the item answered with its bytes. */
        final AtomicInteger itemRequests = new AtomicInteger();
    }

    ContentServer(ResourceRoot resources, ResourceRoot pdfjs) {
        this.resources = resources;
        this.pdfjs = pdfjs;
    }

    /** The delivery of this process. */
    public static ContentServer get() {
        return PROCESS;
    }

    // ------------------------------------------------------------------
    // stamps

    /**
     * Opens {@code stamp}: content may be published for it until it is
     * retired. Called by the viewer coordinator when it publishes an input.
     * Any thread; no I/O.
     */
    public void openStamp(long stamp) {
        entries.putIfAbsent(stamp, new Entry());
    }

    /**
     * Retires {@code stamp}: its routes answer 404 from now on, and content
     * published for it later is refused. Called by the viewer coordinator when
     * it releases an input. Any thread; no I/O.
     */
    public void retireStamp(long stamp) {
        if (entries.remove(stamp) != null) {
            LOGGER.debug("Content stamp {} retired", stamp); //$NON-NLS-1$
        }
    }

    /** Whether {@code stamp} is open. Any thread. */
    public boolean isOpen(long stamp) {
        return entries.containsKey(stamp);
    }

    /**
     * Bytes of the item of {@code stamp} sent so far (the PDF viewer of task
     * T136 reads it by byte ranges), or -1 when the stamp is not open. Probe;
     * any thread.
     */
    public long itemBytesServed(long stamp) {
        Entry entry = entries.get(stamp);
        return entry == null ? -1 : entry.itemBytes.get();
    }

    /** Requests of the item of {@code stamp} answered with its bytes, or -1. Probe; any thread. */
    public int itemRequests(long stamp) {
        Entry entry = entries.get(stamp);
        return entry == null ? -1 : entry.itemRequests.get();
    }

    /**
     * Publishes the document of {@code stamp} ({@code doc/<stamp>/}), sent
     * with the Content-Security-Policy {@code policy}.
     *
     * @return {@code false} when the stamp is not open (retired or unknown):
     *         nothing is published
     */
    public boolean publishDocument(long stamp, Content document, String policy) {
        Entry entry = entries.get(stamp);
        if (entry == null) {
            return false;
        }
        entry.documentPolicy = policy == null ? CSP_NONE : policy;
        entry.document = document;
        return true;
    }

    /**
     * Publishes the attachments of {@code stamp} ({@code att/<stamp>/<n>},
     * {@code n} from 0).
     *
     * @return {@code false} when the stamp is not open: nothing is published
     */
    public boolean publishAttachments(long stamp, List<Content> attachments) {
        Entry entry = entries.get(stamp);
        if (entry == null) {
            return false;
        }
        entry.attachments = List.copyOf(attachments);
        return true;
    }

    /**
     * Publishes the content of the item of {@code stamp} ({@code item/<stamp>}).
     *
     * @return {@code false} when the stamp is not open: nothing is published
     */
    public boolean publishItem(long stamp, Content item) {
        Entry entry = entries.get(stamp);
        if (entry == null) {
            return false;
        }
        entry.item = item;
        return true;
    }

    // ------------------------------------------------------------------
    // server

    /**
     * Starts the delivery if it is not running.
     *
     * @return the base URI, {@code http://127.0.0.1:<port>/<token>/}
     * @throws IOException when the server cannot start (the viewers then
     *                     degrade, research R15.1)
     */
    public synchronized URI start() throws IOException {
        if (delivery == null) {
            delivery = Delivery.start(this);
        }
        return delivery.base;
    }

    /** Stops the delivery; open stamps stay open for a later start. Any thread. */
    public synchronized void stop() {
        Delivery running = delivery;
        delivery = null;
        if (running != null) {
            running.stop();
        }
    }

    /** Whether the delivery is running. */
    public synchronized boolean isRunning() {
        return delivery != null;
    }

    /** URI of the document of {@code stamp}, starting the delivery if needed. */
    public URI documentUri(long stamp) throws IOException {
        return start().resolve(DOC + '/' + stamp + '/');
    }

    /** URI of attachment {@code index} of {@code stamp}, starting the delivery if needed. */
    public URI attachmentUri(long stamp, int index) throws IOException {
        return start().resolve(ATT + '/' + stamp + '/' + index);
    }

    /** URI of the item content of {@code stamp}, starting the delivery if needed. */
    public URI itemUri(long stamp) throws IOException {
        return start().resolve(ITEM + '/' + stamp);
    }

    /** URI of a resource of the application ({@code iped/rcp/viewers/web/<path>}), starting the delivery if needed. */
    public URI resourceUri(String path) throws IOException {
        return start().resolve(RES + '/' + path);
    }

    /** URI of a file of the pdf.js distribution, starting the delivery if needed. */
    public URI pdfjsUri(String path) throws IOException {
        return start().resolve(PDFJS + '/' + path);
    }

    /** Port of the running delivery, or -1. */
    synchronized int port() {
        return delivery == null ? -1 : delivery.port;
    }

    /** Token of the running delivery, or {@code null}. */
    synchronized String token() {
        return delivery == null ? null : delivery.token;
    }

    // ------------------------------------------------------------------
    // helpers (static, without HTTP types: the unit tests call them)

    /** A random nonce of 128 bits for a {@code script-src 'nonce-…'} policy (base64url, no padding). */
    public static String newNonce() {
        byte[] bytes = new byte[16];
        Secrets.RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Content-Security-Policy of the viewers without page scripts (plain
     * HTML, Help; research R15.3): only the scripts of the application, by
     * {@code nonce}, run.
     */
    public static String cspWithoutPageScripts(String nonce) {
        return "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline' data:; " //$NON-NLS-1$
                + "font-src 'self' data:; script-src 'nonce-" + nonce + "'; connect-src swt:; object-src 'none'; " //$NON-NLS-1$ //$NON-NLS-2$
                + "frame-src 'none'; form-action 'none'; base-uri 'none'"; //$NON-NLS-1$
    }

    /**
     * {@code url} with the token of the delivery replaced by {@code <token>},
     * for the DEBUG lines that name a URL of the delivery.
     */
    public static String redact(String url) {
        if (url == null) {
            return null;
        }
        return url.replaceAll("(http://127\\.0\\.0\\.1:\\d+/)[0-9a-f]{32}(/|$)", "$1<token>$2"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** Media type of a resource by its extension, with UTF-8 for a textual type, or {@code null} when not served. */
    static String resourceMediaType(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot <= slash + 1 || dot == path.length() - 1) {
            return null;
        }
        String type = MEDIA_TYPES.get(path.substring(dot + 1).toLowerCase(Locale.ROOT));
        return type == null ? null : withCharset(type);
    }

    /** {@code mediaType} with {@code charset=UTF-8} when it is textual and names no charset. */
    static String withCharset(String mediaType) {
        if (mediaType == null || mediaType.isBlank()) {
            return "application/octet-stream"; //$NON-NLS-1$
        }
        String lower = mediaType.toLowerCase(Locale.ROOT);
        if (lower.contains("charset=")) { //$NON-NLS-1$
            return mediaType;
        }
        String base = lower.split(";", 2)[0].trim(); //$NON-NLS-1$
        boolean textual = base.startsWith("text/") || base.equals("application/json") //$NON-NLS-1$ //$NON-NLS-2$
                || base.equals("application/javascript") || base.equals("image/svg+xml") //$NON-NLS-1$ //$NON-NLS-2$
                || base.endsWith("+xml") || base.equals("application/xml"); //$NON-NLS-1$ //$NON-NLS-2$
        return textual ? mediaType + "; charset=UTF-8" : mediaType; //$NON-NLS-1$
    }

    /**
     * The byte range a {@code Range} header asks of a body of {@code length}
     * bytes: {@code null} to send the whole body (no header, a unit other than
     * bytes, several ranges or a malformed one: a server may ignore them),
     * {@link #UNSATISFIABLE} when no byte of the range is in the body.
     */
    static ByteRange parseRange(String header, long length) {
        if (header == null) {
            return null;
        }
        String value = header.trim();
        if (!value.regionMatches(true, 0, "bytes=", 0, 6)) { //$NON-NLS-1$
            return null;
        }
        String spec = value.substring(6).trim();
        if (spec.isEmpty() || spec.indexOf(',') >= 0) {
            return null;
        }
        int dash = spec.indexOf('-');
        if (dash < 0 || spec.indexOf('-', dash + 1) >= 0) {
            return null;
        }
        String first = spec.substring(0, dash).trim();
        String last = spec.substring(dash + 1).trim();
        if (first.isEmpty()) {
            long suffix = digits(last);
            if (suffix < 0) {
                return null;
            }
            if (suffix == 0 || length == 0) {
                return UNSATISFIABLE;
            }
            return new ByteRange(Math.max(0, length - suffix), length - 1);
        }
        long start = digits(first);
        if (start < 0) {
            return null;
        }
        long end;
        if (last.isEmpty()) {
            end = Long.MAX_VALUE;
        } else {
            end = digits(last);
            if (end < 0 || end < start) {
                return null;
            }
        }
        if (start >= length) {
            return UNSATISFIABLE;
        }
        return new ByteRange(start, Math.min(end, length - 1));
    }

    /** The value of a run of 1 to 18 ASCII digits, or -1. */
    private static long digits(String text) {
        if (text.isEmpty() || text.length() > 18) {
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

    /**
     * The path below a route ({@code res/}, {@code pdfjs/}) when every segment
     * is a plain name ({@code [A-Za-z0-9._-]}, not {@code .} nor {@code ..}),
     * else {@code null}.
     */
    static String plainPath(List<String> segments) {
        if (segments.isEmpty()) {
            return null;
        }
        StringBuilder path = new StringBuilder();
        for (String segment : segments) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) { //$NON-NLS-1$ //$NON-NLS-2$
                return null;
            }
            for (int i = 0; i < segment.length(); i++) {
                char c = segment.charAt(i);
                boolean plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.'
                        || c == '_' || c == '-';
                if (!plain) {
                    return null;
                }
            }
            if (path.length() > 0) {
                path.append('/');
            }
            path.append(segment);
        }
        return path.toString();
    }

    /** A stamp segment: 1 to 18 ASCII digits, else -1. */
    static long stampOf(String segment) {
        return digits(segment);
    }

    private static ResourceRoot classpath(String folder) {
        return path -> ContentServer.class.getResource(folder + path);
    }

    // ------------------------------------------------------------------
    // resolution of a route (no HTTP type)

    /**
     * What a request resolves to: a body and its policy, or a status without a
     * body; {@code entry} is the open stamp whose item the body is, or
     * {@code null} (it counts the bytes sent).
     */
    record Resolved(int status, Content content, String policy, Entry entry) {
        Resolved(int status, Content content, String policy) {
            this(status, content, policy, null);
        }

        static Resolved notFound() {
            return new Resolved(404, null, CSP_NONE);
        }
    }

    /**
     * Resolves the segments of a path after the token. Any thread.
     */
    Resolved resolve(List<String> segments) {
        if (segments.isEmpty()) {
            return Resolved.notFound();
        }
        String route = segments.get(0);
        switch (route) {
            case DOC: {
                // doc/<stamp>/ : the trailing slash gives an empty last segment
                if (segments.size() != 3 || !segments.get(2).isEmpty()) {
                    return Resolved.notFound();
                }
                Entry entry = entryOf(segments.get(1));
                Content document = entry == null ? null : entry.document;
                return document == null ? Resolved.notFound() : new Resolved(200, document, entry.documentPolicy);
            }
            case ATT: {
                if (segments.size() != 3) {
                    return Resolved.notFound();
                }
                Entry entry = entryOf(segments.get(1));
                long index = digits(segments.get(2));
                if (entry == null || index < 0 || index >= entry.attachments.size()) {
                    return Resolved.notFound();
                }
                return new Resolved(200, entry.attachments.get((int) index), CSP_NONE);
            }
            case ITEM: {
                if (segments.size() != 2) {
                    return Resolved.notFound();
                }
                Entry entry = entryOf(segments.get(1));
                Content item = entry == null ? null : entry.item;
                return item == null ? Resolved.notFound() : new Resolved(200, item, CSP_NONE, entry);
            }
            case RES:
                return resource(resources, segments.subList(1, segments.size()), CSP_NONE);
            case PDFJS:
                return resource(pdfjs, segments.subList(1, segments.size()), CSP_PDFJS);
            default:
                return Resolved.notFound();
        }
    }

    private Entry entryOf(String stampSegment) {
        long stamp = stampOf(stampSegment);
        return stamp < 0 ? null : entries.get(stamp);
    }

    private static Resolved resource(ResourceRoot root, List<String> segments, String policy) {
        String path = plainPath(segments);
        String mediaType = path == null ? null : resourceMediaType(path);
        if (mediaType == null) {
            return Resolved.notFound();
        }
        URL url = root.find(path);
        if (url == null) {
            return Resolved.notFound();
        }
        return new Resolved(200, new Content() {
            @Override
            public String mediaType() {
                return mediaType;
            }

            @Override
            public SeekableInputStream open() throws IOException {
                try (InputStream in = url.openStream()) {
                    return new BytesStream(in.readAllBytes());
                }
            }
        }, policy);
    }

    // ------------------------------------------------------------------
    // HTTP (the only class that names com.sun.net.httpserver: the stamp
    // registry above never loads it)

    /** A running HTTP server of the delivery. */
    private static final class Delivery {

        private static final int BACKLOG = 32;
        private static final int COPY_BUFFER = 64 * 1024;
        private static final long IDLE_THREAD_SECONDS = 30;

        final HttpServer server;
        final ThreadPoolExecutor executor;
        final String token;
        final int port;
        final String host;
        final URI base;
        private final ContentServer owner;
        private final byte[] tokenBytes;

        private Delivery(ContentServer owner, HttpServer server, ThreadPoolExecutor executor, String token) {
            this.owner = owner;
            this.server = server;
            this.executor = executor;
            this.token = token;
            this.tokenBytes = token.getBytes(StandardCharsets.US_ASCII);
            this.port = server.getAddress().getPort();
            this.host = "127.0.0.1:" + port; //$NON-NLS-1$
            this.base = URI.create("http://" + host + '/' + token + '/'); //$NON-NLS-1$
        }

        static Delivery start(ContentServer owner) throws IOException {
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
            Secrets.RANDOM.nextBytes(secret);
            Delivery delivery = new Delivery(owner, server, executor, HexFormat.of().formatHex(secret));
            server.createContext("/", delivery::handle); //$NON-NLS-1$
            server.setExecutor(executor);
            // the dispatcher thread of the JDK server takes the daemon flag of the
            // thread that starts it: start it from a (daemon) handler thread, so it
            // never keeps the JVM alive after the workbench
            Future<?> started = executor.submit(server::start);
            try {
                started.get(30, TimeUnit.SECONDS);
            } catch (ExecutionException | java.util.concurrent.TimeoutException e) {
                server.stop(0);
                executor.shutdownNow();
                throw new IOException("Could not start the local content delivery", e); //$NON-NLS-1$
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                server.stop(0);
                executor.shutdownNow();
                throw new IOException("Interrupted while starting the local content delivery", e); //$NON-NLS-1$
            }
            LOGGER.info("Local content delivery started on 127.0.0.1:{}", delivery.port); //$NON-NLS-1$
            return delivery;
        }

        void stop() {
            server.stop(0);
            executor.shutdownNow();
            LOGGER.info("Local content delivery on 127.0.0.1:{} stopped", port); //$NON-NLS-1$
        }

        private void handle(HttpExchange exchange) {
            String method = exchange.getRequestMethod();
            String route = "?"; //$NON-NLS-1$
            int status = 0;
            try (exchange) {
                String rawPath = exchange.getRequestURI().getRawPath();
                List<String> segments = segmentsAfterToken(rawPath);
                route = segments == null ? "<no token>" : String.join("/", segments); //$NON-NLS-1$ //$NON-NLS-2$
                Headers request = exchange.getRequestHeaders();
                List<String> hosts = request.get("Host"); //$NON-NLS-1$
                if (hosts == null || hosts.size() != 1 || !host.equals(hosts.get(0)) || segments == null) {
                    status = 403;
                    sendEmpty(exchange, status, CSP_NONE);
                    return;
                }
                boolean head = "HEAD".equals(method); //$NON-NLS-1$
                if (!head && !"GET".equals(method)) { //$NON-NLS-1$
                    exchange.getResponseHeaders().set("Allow", "GET, HEAD"); //$NON-NLS-1$ //$NON-NLS-2$
                    status = 405;
                    sendEmpty(exchange, status, CSP_NONE);
                    return;
                }
                Resolved resolved = owner.resolve(segments);
                if (resolved.content() == null) {
                    status = resolved.status();
                    sendEmpty(exchange, status, resolved.policy());
                    return;
                }
                status = send(exchange, resolved, request.getFirst("Range"), head); //$NON-NLS-1$
            } catch (IOException e) {
                // the engine closed the connection (a superseded page) or the
                // content could not be read
                LOGGER.debug("Content request {} {} ended: {}", method, route, e.toString()); //$NON-NLS-1$
            } catch (RuntimeException e) {
                LOGGER.warn("Content request {} {} failed", method, route, e); //$NON-NLS-1$
            } finally {
                LOGGER.debug("Content request {} {} -> {}", method, route, status); //$NON-NLS-1$
            }
        }

        /**
         * The raw (not decoded) segments of {@code rawPath} after a correct
         * token, or {@code null} when the token is missing or wrong (compared
         * in constant time). A percent-encoded character is never decoded: no
         * route accepts one.
         */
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
            // split keeps the trailing empty segment of doc/<stamp>/
            return List.of(rawPath.substring(end + 1).split("/", -1)); //$NON-NLS-1$
        }

        private static void securityHeaders(Headers headers, String policy) {
            headers.set("Content-Security-Policy", policy); //$NON-NLS-1$
            headers.set("X-DNS-Prefetch-Control", "off"); //$NON-NLS-1$ //$NON-NLS-2$
            headers.set("Referrer-Policy", "no-referrer"); //$NON-NLS-1$ //$NON-NLS-2$
            headers.set("Cache-Control", "no-store"); //$NON-NLS-1$ //$NON-NLS-2$
            headers.set("X-Content-Type-Options", "nosniff"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        private static void sendEmpty(HttpExchange exchange, int status, String policy) throws IOException {
            securityHeaders(exchange.getResponseHeaders(), policy);
            exchange.sendResponseHeaders(status, -1);
        }

        private static int send(HttpExchange exchange, Resolved resolved, String rangeHeader, boolean head)
                throws IOException {
            Headers headers = exchange.getResponseHeaders();
            SeekableInputStream opened;
            long size;
            try {
                opened = resolved.content().open();
            } catch (IOException e) {
                LOGGER.debug("Content could not be opened: {}", e.toString()); //$NON-NLS-1$
                sendEmpty(exchange, 500, CSP_NONE);
                return 500;
            }
            try (SeekableInputStream in = opened) {
                try {
                    size = in.size();
                } catch (IOException e) {
                    LOGGER.debug("Size of the content could not be read: {}", e.toString()); //$NON-NLS-1$
                    sendEmpty(exchange, 500, CSP_NONE);
                    return 500;
                }
                ByteRange range = parseRange(rangeHeader, size);
                if (range == UNSATISFIABLE) {
                    headers.set("Content-Range", "bytes */" + size); //$NON-NLS-1$ //$NON-NLS-2$
                    sendEmpty(exchange, 416, resolved.policy());
                    return 416;
                }
                int status = range == null ? 200 : 206;
                long first = range == null ? 0 : range.first();
                long length = range == null ? size : range.length();
                securityHeaders(headers, resolved.policy());
                headers.set("Content-Type", withCharset(resolved.content().mediaType())); //$NON-NLS-1$
                headers.set("Accept-Ranges", "bytes"); //$NON-NLS-1$ //$NON-NLS-2$
                if (range != null) {
                    headers.set("Content-Range", "bytes " + range.first() + '-' + range.last() + '/' + size); //$NON-NLS-1$ //$NON-NLS-2$
                }
                if (head) {
                    // the JDK sends no body for HEAD and leaves this header as set
                    headers.set("Content-Length", Long.toString(length)); //$NON-NLS-1$
                    exchange.sendResponseHeaders(status, -1);
                    return status;
                }
                if (length == 0) {
                    exchange.sendResponseHeaders(status, -1);
                    return status;
                }
                exchange.sendResponseHeaders(status, length);
                in.seek(first);
                Entry counted = resolved.entry();
                if (counted != null) {
                    counted.itemRequests.incrementAndGet();
                }
                OutputStream out = exchange.getResponseBody();
                byte[] buffer = new byte[(int) Math.min(COPY_BUFFER, length)];
                long remaining = length;
                while (remaining > 0) {
                    int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                    if (read < 0) {
                        throw new IOException("Content ended " + remaining + " bytes before its size"); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                    out.write(buffer, 0, read);
                    if (counted != null) {
                        counted.itemBytes.addAndGet(read);
                    }
                    remaining -= read;
                }
                out.flush();
                return status;
            }
        }
    }

    /** Seekable stream over bytes held in memory. */
    private static final class BytesStream extends SeekableInputStream {

        private final byte[] bytes;
        private int position;

        BytesStream(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public void seek(long pos) throws IOException {
            if (pos < 0 || pos > bytes.length) {
                throw new IOException("Position out of the content: " + pos); //$NON-NLS-1$
            }
            position = (int) pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return bytes.length;
        }

        @Override
        public int read() {
            return position < bytes.length ? bytes[position++] & 0xff : -1;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            if (length == 0) {
                return 0;
            }
            if (position >= bytes.length) {
                return -1;
            }
            int count = Math.min(length, bytes.length - position);
            System.arraycopy(bytes, position, buffer, offset, count);
            position += count;
            return count;
        }

        @Override
        public int available() {
            return bytes.length - position;
        }
    }

    /** Holder of the random source of the tokens and nonces, created on first use. */
    private static final class Secrets {
        static final SecureRandom RANDOM = new SecureRandom();
    }
}
