package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.Socket;
import java.net.URI;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.io.IStreamSource;
import iped.io.SeekableInputStream;
import iped.rcp.viewers.web.ContentServer.ByteRange;
import iped.rcp.viewers.web.ContentServer.Content;

/**
 * T128 (1/2; user decision DS-04 (a) of 2026-12-08; research R15.2 and R15.3)
 * — the local delivery of the web viewers, headless, over raw sockets (the
 * HTTP clients of the JDK refuse to send a {@code Host} of their own):
 * <ul>
 * <li>it listens on {@code 127.0.0.1} only, under a random token of 128
 * bits;</li>
 * <li>a request without the token, or with a {@code Host} other than
 * {@code 127.0.0.1:<port>}, gets 403 without a body; only GET and HEAD;</li>
 * <li>{@code Range} gets 206 with the right {@code Content-Range} (416 when
 * unsatisfiable, the whole body for what a server may ignore), HEAD the
 * headers without a body;</li>
 * <li>every response carries the Content-Security-Policy and the other
 * security headers; resources have their media type ({@code .mjs},
 * {@code .wasm}...) with an explicit charset, and nothing but plain names of
 * served extensions is reachable;</li>
 * <li>a retired stamp answers 404 and refuses later content;</li>
 * <li>500 items in sequence leave no item stream open and no thread of the
 * delivery beyond its pool, and stopping ends every thread;</li>
 * <li>no log line names the token.</li>
 * </ul>
 */
class ContentServerTest {

    private static final int ITEM_SIZE = 1000;
    private static final String CSP_HEADER = "content-security-policy";

    @TempDir
    Path folder;

    private ContentServer server;
    private Path resources;
    private Path pdfjs;

    @BeforeEach
    void startTheDelivery() throws IOException {
        resources = Files.createDirectories(folder.resolve("res"));
        pdfjs = Files.createDirectories(folder.resolve("pdfjs"));
        server = new ContentServer(root(resources), root(pdfjs));
        server.start();
    }

    @AfterEach
    void stopTheDelivery() {
        if (server != null) {
            server.stop();
        }
    }

    // ------------------------------------------------------------------
    // listening and token

    @Test
    void itListensOnTheLoopbackOnlyUnderARandomTokenOf128Bits() throws IOException {
        URI base = server.start();
        assertEquals("127.0.0.1", base.getHost());
        assertEquals(server.port(), base.getPort());
        assertTrue(server.port() > 0);
        String token = server.token();
        assertTrue(token.matches("[0-9a-f]{32}"), "128 bits in hex: " + token);
        assertEquals("/" + token + "/", base.getPath());
        assertSame(base, server.start(), "a running delivery keeps its base");

        ContentServer other = new ContentServer(root(resources), root(pdfjs));
        try {
            other.start();
            assertNotEquals(token, other.token(), "every delivery draws its own token");
            assertNotEquals(server.port(), other.port());
        } finally {
            other.stop();
        }

        InetAddress local = InetAddress.getLocalHost();
        if (!local.isLoopbackAddress()) {
            // a non-loopback address of this machine does not reach the delivery
            try (Socket socket = new Socket()) {
                assertThrows(IOException.class,
                        () -> socket.connect(new InetSocketAddress(local, server.port()), 3_000),
                        "the delivery answered on " + local);
            }
        }
    }

    @Test
    void aRequestWithoutTheTokenGets403WithoutABody() throws IOException {
        long stamp = openDocument("<p>doc</p>");
        String token = server.token();
        for (String path : List.of("/doc/" + stamp + "/", "/" + "0".repeat(32) + "/doc/" + stamp + "/",
                "/" + token.substring(1) + "/doc/" + stamp + "/", "/" + token + "x/doc/" + stamp + "/",
                "/" + token.toUpperCase(Locale.ROOT) + "/doc/" + stamp + "/", "/", "")) {
            Response response = request("GET", path.isEmpty() ? "/" : path, host(), null);
            assertEquals(403, response.status, path);
            assertEquals(0, response.body.length, "no body: " + path);
            assertEquals("0", response.header("content-length"), path);
            assertSecurityHeaders(response, ContentServer.CSP_NONE);
        }
        assertEquals(200, get("doc/" + stamp + "/").status, "the right token");
    }

    @Test
    void aHostOtherThanTheLoopbackAndPortGets403() throws IOException {
        long stamp = openDocument("<p>doc</p>");
        String path = path("doc/" + stamp + "/");
        int other = server.port() == 65535 ? 65534 : server.port() + 1;
        for (String host : List.of("localhost:" + server.port(), "127.0.0.1:" + other, "127.0.0.1",
                "evil.example", "evil.example:" + server.port(), "[::1]:" + server.port(), "")) {
            Response response = request("GET", path, host, null);
            assertEquals(403, response.status, "Host: " + host);
            assertEquals(0, response.body.length, "no body for Host: " + host);
        }
        // HTTP/1.0 without a Host header, and two Host headers
        assertEquals(403, raw("GET " + path + " HTTP/1.0\r\n\r\n").status, "no Host");
        assertEquals(403, raw("GET " + path + " HTTP/1.1\r\nHost: " + host() + "\r\nHost: " + host()
                + "\r\nConnection: close\r\n\r\n").status, "two Host headers");
        assertEquals(200, request("GET", path, host(), null).status, "Host: " + host());
    }

    @Test
    void onlyGetAndHeadAreServed() throws IOException {
        long stamp = openDocument("<p>doc</p>");
        for (String method : List.of("POST", "PUT", "DELETE", "OPTIONS", "PATCH", "TRACE")) {
            Response response = request(method, path("doc/" + stamp + "/"), host(), null);
            assertEquals(405, response.status, method);
            assertEquals("GET, HEAD", response.header("allow"), method);
            assertEquals(0, response.body.length, method);
        }
    }

    // ------------------------------------------------------------------
    // ranges and HEAD

    @Test
    void rangesAnswer206WithTheirContentRange() throws IOException {
        byte[] bytes = pattern(ITEM_SIZE);
        long stamp = openItem(bytes);
        String item = "item/" + stamp;

        Response whole = get(item);
        assertEquals(200, whole.status);
        assertArrayEquals(bytes, whole.body);
        assertEquals("bytes", whole.header("accept-ranges"));
        assertNull(whole.header("content-range"));
        assertEquals("application/pdf", whole.header("content-type"));

        assertRange(item, "bytes=10-19", bytes, 10, 19);
        assertRange(item, "bytes=990-", bytes, 990, 999);
        assertRange(item, "bytes=-5", bytes, 995, 999);
        assertRange(item, "bytes=0-0", bytes, 0, 0);
        assertRange(item, "bytes=500-5000", bytes, 500, 999);
        assertRange(item, "bytes=-5000", bytes, 0, 999);
        assertRange(item, "BYTES=3-4", bytes, 3, 4);

        for (String unsatisfiable : List.of("bytes=1000-", "bytes=1000-1001", "bytes=-0")) {
            Response response = request("GET", path(item), host(), unsatisfiable);
            assertEquals(416, response.status, unsatisfiable);
            assertEquals("bytes */" + ITEM_SIZE, response.header("content-range"), unsatisfiable);
            assertEquals(0, response.body.length, unsatisfiable);
        }
        // what a server may ignore: the whole body
        for (String ignored : List.of("bytes=0-1,5-6", "bytes=abc", "items=0-1", "bytes=5-2", "bytes=", "bytes=1-2-3",
                "bytes=99999999999999999999-", "bytes = 3-4")) {
            Response response = request("GET", path(item), host(), ignored);
            assertEquals(200, response.status, ignored);
            assertArrayEquals(bytes, response.body, ignored);
        }
    }

    @Test
    void headSendsTheHeadersWithoutTheBody() throws IOException {
        byte[] bytes = pattern(ITEM_SIZE);
        long stamp = openItem(bytes);
        Response head = request("HEAD", path("item/" + stamp), host(), null);
        assertEquals(200, head.status);
        assertEquals(String.valueOf(ITEM_SIZE), head.header("content-length"));
        assertEquals("bytes", head.header("accept-ranges"));
        assertEquals(0, head.body.length, "HEAD has no body");
        assertSecurityHeaders(head, ContentServer.CSP_NONE);

        Response ranged = request("HEAD", path("item/" + stamp), host(), "bytes=100-199");
        assertEquals(206, ranged.status);
        assertEquals("100", ranged.header("content-length"));
        assertEquals("bytes 100-199/" + ITEM_SIZE, ranged.header("content-range"));
        assertEquals(0, ranged.body.length);
    }

    // ------------------------------------------------------------------
    // headers, media types and routes

    @Test
    void aDocumentIsSentWithItsPolicyCharsetAndTheSecurityHeaders() throws IOException {
        String nonce = ContentServer.newNonce();
        assertTrue(nonce.matches("[A-Za-z0-9_-]{22}"), "128 bits in base64url: " + nonce);
        assertNotEquals(nonce, ContentServer.newNonce());
        String policy = ContentServer.cspWithoutPageScripts(nonce);
        assertTrue(policy.contains("script-src 'nonce-" + nonce + "'"), policy);
        assertTrue(policy.contains("connect-src swt:"), policy);
        assertTrue(policy.startsWith("default-src 'none'"), policy);

        long stamp = 41;
        server.openStamp(stamp);
        byte[] html = "<!DOCTYPE html><title>ação</title>".getBytes(StandardCharsets.UTF_8);
        assertTrue(server.publishDocument(stamp, Content.ofBytes(html, "text/html"), policy));
        Response response = get("doc/" + stamp + "/");
        assertEquals(200, response.status);
        assertArrayEquals(html, response.body);
        assertEquals("text/html; charset=UTF-8", response.header("content-type"));
        assertSecurityHeaders(response, policy);

        Response missing = get("doc/" + (stamp + 1) + "/");
        assertEquals(404, missing.status);
        assertEquals(0, missing.body.length);
        assertSecurityHeaders(missing, ContentServer.CSP_NONE);
    }

    @Test
    void resourcesHaveTheirMediaTypeAndOnlyPlainNamesOfServedExtensionsAreReachable() throws IOException {
        Files.writeString(resources.resolve("shim.js"), "var a=1;", StandardCharsets.UTF_8);
        Files.writeString(resources.resolve("theme.css"), "p{}", StandardCharsets.UTF_8);
        Files.writeString(resources.resolve("Klass.class"), "cafebabe", StandardCharsets.UTF_8);
        Files.writeString(resources.resolve("noextension"), "x", StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("secret.txt"), "secret", StandardCharsets.UTF_8);
        Files.createDirectories(pdfjs.resolve("build"));
        Files.createDirectories(pdfjs.resolve("web/locale/pt-BR"));
        Files.writeString(pdfjs.resolve("build/pdf.mjs"), "export{};", StandardCharsets.UTF_8);
        Files.write(pdfjs.resolve("build/openjpeg.wasm"), new byte[] { 0, 'a', 's', 'm', 1, 0, 0, 0 });
        Files.writeString(pdfjs.resolve("web/viewer.html"), "<!DOCTYPE html>", StandardCharsets.UTF_8);
        Files.writeString(pdfjs.resolve("web/locale/pt-BR/viewer.ftl"), "a = b", StandardCharsets.UTF_8);

        Map<String, String> types = new LinkedHashMap<>();
        types.put("res/shim.js", "text/javascript; charset=UTF-8");
        types.put("res/theme.css", "text/css; charset=UTF-8");
        types.put("pdfjs/build/pdf.mjs", "text/javascript; charset=UTF-8");
        types.put("pdfjs/build/openjpeg.wasm", "application/wasm");
        types.put("pdfjs/web/viewer.html", "text/html; charset=UTF-8");
        types.put("pdfjs/web/locale/pt-BR/viewer.ftl", "text/plain; charset=UTF-8");
        for (Map.Entry<String, String> type : types.entrySet()) {
            Response response = get(type.getKey());
            assertEquals(200, response.status, type.getKey());
            assertEquals(type.getValue(), response.header("content-type"), type.getKey());
            assertSecurityHeaders(response, type.getKey().startsWith("pdfjs/") ? ContentServer.CSP_PDFJS
                    : ContentServer.CSP_NONE);
        }
        assertEquals(ContentServer.CSP_PDFJS, get("pdfjs/web/viewer.html").header(CSP_HEADER));

        for (String unreachable : List.of("res/Klass.class", "res/noextension", "res/missing.js", "res/../secret.txt",
                "res/%2e%2e/secret.txt", "res/..%2fsecret.txt", "res/a%2Fb.js", "res//shim.js", "res/./shim.js",
                "res/shim.js/", "res/", "res", "pdfjs/../res/shim.js", "pdfjs/build", "doc", "doc/", "doc/x/",
                "doc/-1/", "doc/+1/", "att/1", "item", "item/1/2", "unknown/1", "res/sh%69m.js", "res/shim.JS%00")) {
            Response response = get(unreachable);
            assertEquals(404, response.status, unreachable);
            assertEquals(0, response.body.length, unreachable);
        }
    }

    @Test
    void aContentThatCannotBeOpenedGets500WithoutABody() throws IOException {
        long stamp = 77;
        server.openStamp(stamp);
        server.publishItem(stamp, new Content() {
            @Override
            public String mediaType() {
                return "application/octet-stream";
            }

            @Override
            public SeekableInputStream open() throws IOException {
                throw new IOException("the image is gone");
            }
        });
        Response response = get("item/" + stamp);
        assertEquals(500, response.status);
        assertEquals(0, response.body.length);
        assertSecurityHeaders(response, ContentServer.CSP_NONE);
    }

    // ------------------------------------------------------------------
    // stamps

    @Test
    void aRetiredStampAnswers404AndRefusesLaterContent() throws IOException {
        long stamp = 900_000_000_000_000_007L;
        assertFalse(server.isOpen(stamp));
        assertFalse(server.publishDocument(stamp, html("<p>early</p>"), null), "content for an unknown stamp");
        assertEquals(404, get("doc/" + stamp + "/").status);

        server.openStamp(stamp);
        assertTrue(server.isOpen(stamp));
        assertTrue(server.publishDocument(stamp, html("<p>shown</p>"), ContentServer.CSP_WITH_PAGE_SCRIPTS));
        assertTrue(server.publishAttachments(stamp, List.of(Content.ofBytes(new byte[] { 1, 2, 3 }, "image/png"))));
        assertTrue(server.publishItem(stamp, Content.ofBytes(pattern(10), "application/pdf")));
        assertEquals(200, get("doc/" + stamp + "/").status);
        assertEquals(ContentServer.CSP_WITH_PAGE_SCRIPTS, get("doc/" + stamp + "/").header(CSP_HEADER));
        Response attachment = get("att/" + stamp + "/0");
        assertEquals(200, attachment.status);
        assertArrayEquals(new byte[] { 1, 2, 3 }, attachment.body);
        assertEquals(404, get("att/" + stamp + "/1").status, "no second attachment");
        assertEquals(200, get("item/" + stamp).status);
        assertEquals(404, get("doc/" + stamp).status, "the document is at doc/<stamp>/");
        assertEquals(404, get("doc/" + stamp + "/other.html").status, "nothing below the document");

        server.retireStamp(stamp);
        assertFalse(server.isOpen(stamp));
        for (String route : List.of("doc/" + stamp + "/", "att/" + stamp + "/0", "item/" + stamp)) {
            assertEquals(404, get(route).status, route);
        }
        assertFalse(server.publishDocument(stamp, html("<p>late</p>"), null), "content for a retired stamp");
        assertFalse(server.publishItem(stamp, html("late")));
        assertFalse(server.publishAttachments(stamp, List.of()));
        assertEquals(404, get("doc/" + stamp + "/").status, "a late publish does not bring the stamp back");
    }

    @Test
    void fiveHundredItemsLeaveNoStreamOpenAndNoThreadBeyondThePool() throws Exception {
        CountingSource source = new CountingSource(pattern(4096));
        int peakHandlers = 0;
        for (int i = 0; i < 500; i++) {
            long stamp = 1_000 + i;
            server.openStamp(stamp);
            assertTrue(server.publishItem(stamp, Content.ofSource(source, "application/pdf")));
            String item = path("item/" + stamp);
            switch (i % 3) {
                case 0 -> assertEquals(200, request("GET", item, host(), null).status);
                case 1 -> assertEquals(206, request("GET", item, host(), "bytes=100-2099").status);
                default -> assertEquals(200, request("HEAD", item, host(), null).status);
            }
            server.retireStamp(stamp);
            assertEquals(404, request("GET", item, host(), null).status);
            if (i % 50 == 0) {
                peakHandlers = Math.max(peakHandlers, handlerThreads().size());
            }
        }
        // the handler closes the stream before it closes the exchange; the
        // last response may reach the client a moment before that
        waitUntil(() -> source.open.get() == 0, 5_000);
        assertEquals(0, source.open.get(), "item streams left open: " + source.open.get());
        assertEquals(500, source.opened.get(), "one stream per request that reached an item");
        peakHandlers = Math.max(peakHandlers, handlerThreads().size());
        assertTrue(peakHandlers <= ContentServer.MAX_THREADS, "handler threads: " + peakHandlers);
        assertTrue(deliveryThreads().size() <= ContentServer.MAX_THREADS + 2,
                "threads of the delivery (handlers, dispatcher, idle timer): " + names(deliveryThreads()));

        server.stop();
        assertFalse(server.isRunning());
        waitUntil(() -> deliveryThreads().isEmpty(), 10_000);
        assertEquals(List.of(), names(deliveryThreads()), "every thread of the delivery ends with it");
        for (Thread thread : allThreads()) {
            if (thread.getName().startsWith(ContentServer.THREAD_PREFIX)) {
                assertTrue(thread.isDaemon(), thread.getName());
            }
        }
        server = null;
    }

    @Test
    void theThreadsOfTheDeliveryAreDaemons() throws IOException {
        long stamp = openDocument("<p>doc</p>");
        assertEquals(200, get("doc/" + stamp + "/").status);
        List<Thread> threads = deliveryThreads();
        assertFalse(threads.isEmpty());
        for (Thread thread : threads) {
            assertTrue(thread.isDaemon(), "a thread of the delivery keeps the JVM alive: " + thread.getName());
        }
    }

    // ------------------------------------------------------------------
    // log

    @Test
    void theTokenIsInNoLogLineAndUrlsOnlyAtDebug() throws IOException {
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration configuration = context.getConfiguration();
        String name = ContentServer.class.getName();
        AbstractAppender appender = new AbstractAppender("ContentServerTest-" + System.nanoTime(), null, null, true,
                Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                lines.add(event.getLevel() + " " + event.getMessage().getFormattedMessage()
                        + (event.getThrown() != null ? " " + event.getThrown() : ""));
            }
        };
        appender.start();
        // not additive: the DEBUG lines stay out of the console of the run
        LoggerConfig logger = new LoggerConfig(name, Level.DEBUG, false);
        logger.addAppender(appender, Level.DEBUG, null);
        configuration.addLogger(name, logger);
        context.updateLoggers();
        try {
            server.stop();
            URI base = server.start();
            String token = server.token();
            long stamp = openDocument("<p>doc</p>");
            get("doc/" + stamp + "/");
            get("doc/" + (stamp + 1) + "/");
            request("GET", "/" + "f".repeat(32) + "/doc/" + stamp + "/", host(), null);
            request("POST", path("doc/" + stamp + "/"), host(), null);
            server.retireStamp(stamp);
            String redacted = ContentServer.redact(base.resolve("doc/" + stamp + "/").toString());
            assertEquals("http://127.0.0.1:" + server.port() + "/<token>/doc/" + stamp + "/", redacted);
            assertEquals("about:blank", ContentServer.redact("about:blank"));
            assertNull(ContentServer.redact(null));

            waitUntil(() -> lines.stream().filter(l -> l.startsWith("DEBUG Content request")).count() >= 4, 5_000);
            List<String> snapshot;
            synchronized (lines) {
                snapshot = List.copyOf(lines);
            }
            assertFalse(snapshot.isEmpty());
            for (String line : snapshot) {
                assertFalse(line.contains(token), "the token in the log: " + line);
                if (!line.startsWith("DEBUG ")) {
                    assertFalse(line.contains("doc/"), "a route above DEBUG: " + line);
                    assertFalse(line.contains("http://"), "a URL above DEBUG: " + line);
                }
            }
            assertTrue(snapshot.stream().anyMatch(l -> l.startsWith("DEBUG Content request GET doc/" + stamp + "/")),
                    "the route of a request at DEBUG: " + snapshot);
        } finally {
            configuration.removeLogger(name);
            context.updateLoggers();
            appender.stop();
        }
    }

    // ------------------------------------------------------------------
    // helpers without HTTP

    @Test
    void theRangeParserFollowsTheSingleRangeRules() {
        assertNull(ContentServer.parseRange(null, 10));
        assertEquals(new ByteRange(2, 5), ContentServer.parseRange("bytes=2-5", 10));
        assertEquals(new ByteRange(2, 9), ContentServer.parseRange("bytes=2-", 10));
        assertEquals(new ByteRange(7, 9), ContentServer.parseRange("bytes=-3", 10));
        assertEquals(new ByteRange(0, 9), ContentServer.parseRange("bytes=-30", 10));
        assertEquals(new ByteRange(9, 9), ContentServer.parseRange("bytes=9-100", 10));
        assertSame(ContentServer.UNSATISFIABLE, ContentServer.parseRange("bytes=10-", 10));
        assertSame(ContentServer.UNSATISFIABLE, ContentServer.parseRange("bytes=-0", 10));
        assertSame(ContentServer.UNSATISFIABLE, ContentServer.parseRange("bytes=0-", 0));
        assertSame(ContentServer.UNSATISFIABLE, ContentServer.parseRange("bytes=-1", 0));
        for (String ignored : List.of("", "bytes", "bytes=", "bytes=a-b", "bytes=5-2", "bytes=1-2,3-4", "bytes=--1",
                "bytes=1-2-3", "chars=1-2", "bytes=+1-2", "bytes=1234567890123456789-")) {
            assertNull(ContentServer.parseRange(ignored, 10), ignored);
        }
    }

    @Test
    void mediaTypesNameTheirCharsetAndOnlyServedExtensionsHaveOne() {
        assertEquals("text/javascript; charset=UTF-8", ContentServer.resourceMediaType("build/pdf.mjs"));
        assertEquals("text/javascript; charset=UTF-8", ContentServer.resourceMediaType("ipedshim.js"));
        assertEquals("application/wasm", ContentServer.resourceMediaType("wasm/openjpeg.wasm"));
        assertEquals("text/css; charset=UTF-8", ContentServer.resourceMediaType("ipedtheme.css"));
        assertEquals("image/svg+xml; charset=UTF-8", ContentServer.resourceMediaType("images/a.SVG"));
        assertEquals("application/x-font-type1", ContentServer.resourceMediaType("standard_fonts/a.pfb"));
        assertEquals("application/octet-stream", ContentServer.resourceMediaType("cmaps/78-H.bcmap"));
        for (String notServed : List.of("Klass.class", "a.jar", "a.map", "noext", ".hidden", "dir.d/noext", "a.",
                "MANIFEST.MF")) {
            assertNull(ContentServer.resourceMediaType(notServed), notServed);
        }
        assertEquals("text/html; charset=UTF-8", ContentServer.withCharset("text/html"));
        assertEquals("text/html; charset=ISO-8859-1", ContentServer.withCharset("text/html; charset=ISO-8859-1"));
        assertEquals("application/pdf", ContentServer.withCharset("application/pdf"));
        assertEquals("application/json; charset=UTF-8", ContentServer.withCharset("application/json"));
        assertEquals("application/octet-stream", ContentServer.withCharset(null));
        assertEquals("application/octet-stream", ContentServer.withCharset(" "));
    }

    @Test
    void routesAcceptOnlyPlainNamesAndDecimalStamps() {
        assertEquals("a/b.js", ContentServer.plainPath(List.of("a", "b.js")));
        assertEquals("locale/pt-BR/viewer.ftl", ContentServer.plainPath(List.of("locale", "pt-BR", "viewer.ftl")));
        for (List<String> bad : List.of(List.<String>of(), List.of(""), List.of(".."), List.of("."),
                List.of("a", ""), List.of("a%2fb"), List.of("a b"), List.of("a\\b"), List.of("a:b"))) {
            assertNull(ContentServer.plainPath(bad), bad.toString());
        }
        assertEquals(12, ContentServer.stampOf("12"));
        assertEquals(900_000_000_000_000_007L, ContentServer.stampOf("900000000000000007"));
        for (String bad : List.of("", "-1", "+1", "1a", "0x1", "1234567890123456789", " 1")) {
            assertEquals(-1, ContentServer.stampOf(bad), bad);
        }
    }

    // ------------------------------------------------------------------
    // support

    private long nextStamp = 100;

    private long openDocument(String body) {
        long stamp = nextStamp++;
        server.openStamp(stamp);
        assertTrue(server.publishDocument(stamp, html(body), ContentServer.CSP_NONE));
        return stamp;
    }

    private long openItem(byte[] bytes) {
        long stamp = nextStamp++;
        server.openStamp(stamp);
        assertTrue(server.publishItem(stamp, Content.ofBytes(bytes, "application/pdf")));
        return stamp;
    }

    private static Content html(String body) {
        return Content.ofBytes(("<!DOCTYPE html><html><body>" + body + "</body></html>").getBytes(StandardCharsets.UTF_8),
                "text/html");
    }

    private void assertRange(String route, String range, byte[] bytes, int first, int last) throws IOException {
        Response response = request("GET", path(route), host(), range);
        assertEquals(206, response.status, range);
        assertEquals("bytes " + first + "-" + last + "/" + bytes.length, response.header("content-range"), range);
        assertEquals(String.valueOf(last - first + 1), response.header("content-length"), range);
        assertArrayEquals(Arrays.copyOfRange(bytes, first, last + 1), response.body, range);
        assertEquals("bytes", response.header("accept-ranges"), range);
    }

    private static void assertSecurityHeaders(Response response, String policy) {
        assertEquals(policy, response.header(CSP_HEADER), "Content-Security-Policy");
        assertEquals("off", response.header("x-dns-prefetch-control"));
        assertEquals("no-referrer", response.header("referrer-policy"));
        assertEquals("no-store", response.header("cache-control"));
        assertEquals("nosniff", response.header("x-content-type-options"));
    }

    private String host() {
        return "127.0.0.1:" + server.port();
    }

    private String path(String route) {
        return "/" + server.token() + "/" + route;
    }

    private Response get(String route) throws IOException {
        return request("GET", path(route), host(), null);
    }

    private Response request(String method, String path, String host, String range) throws IOException {
        StringBuilder head = new StringBuilder(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        if (!host.isEmpty()) {
            head.append("Host: ").append(host).append("\r\n");
        } else {
            head.append("Host:\r\n");
        }
        if (range != null) {
            head.append("Range: ").append(range).append("\r\n");
        }
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            head.append("Content-Length: 0\r\n");
        }
        head.append("Connection: close\r\n\r\n");
        return raw(head.toString());
    }

    /** Sends {@code head} as is and reads the response until the server closes the connection. */
    private Response raw(String head) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }), server.port()),
                    5_000);
            socket.setSoTimeout(15_000);
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            in.transferTo(all);
            return Response.parse(all.toByteArray(), head.startsWith("HEAD "));
        }
    }

    /** An HTTP/1.1 response read off the wire. */
    private record Response(int status, Map<String, String> headers, byte[] body) {

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        static Response parse(byte[] bytes, boolean head) {
            int end = -1;
            for (int i = 0; i + 3 < bytes.length; i++) {
                if (bytes[i] == '\r' && bytes[i + 1] == '\n' && bytes[i + 2] == '\r' && bytes[i + 3] == '\n') {
                    end = i;
                    break;
                }
            }
            assertTrue(end > 0, "no end of the headers in " + new String(bytes, StandardCharsets.ISO_8859_1));
            String[] lines = new String(bytes, 0, end, StandardCharsets.ISO_8859_1).split("\r\n");
            int status = Integer.parseInt(lines[0].split(" ")[1]);
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        lines[i].substring(colon + 1).trim());
            }
            byte[] body = Arrays.copyOfRange(bytes, end + 4, bytes.length);
            if (!head && headers.containsKey("content-length")) {
                assertEquals(Long.parseLong(headers.get("content-length")), body.length, "body against its length");
            }
            return new Response(status, headers, body);
        }
    }

    private static byte[] pattern(int size) {
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) {
            bytes[i] = (byte) (i * 31 + 7);
        }
        return bytes;
    }

    private static ContentServer.ResourceRoot root(Path base) {
        return path -> {
            Path file = base.resolve(path.replace('/', File.separatorChar)).normalize();
            if (!file.startsWith(base) || !Files.isRegularFile(file)) {
                return null;
            }
            try {
                return file.toUri().toURL();
            } catch (MalformedURLException e) {
                throw new AssertionError(e);
            }
        };
    }

    private static List<Thread> allThreads() {
        return new ArrayList<>(Thread.getAllStackTraces().keySet());
    }

    private static List<Thread> handlerThreads() {
        return allThreads().stream().filter(t -> t.isAlive() && t.getName().startsWith(ContentServer.THREAD_PREFIX))
                .toList();
    }

    /** Handler threads, the dispatcher and the idle timer of the JDK server. */
    private static List<Thread> deliveryThreads() {
        return allThreads().stream()
                .filter(t -> t.isAlive() && (t.getName().startsWith(ContentServer.THREAD_PREFIX)
                        || t.getName().equals("HTTP-Dispatcher") || t.getName().equals("idle-timeout-task")))
                .toList();
    }

    private static List<String> names(List<Thread> threads) {
        return threads.stream().map(Thread::getName).sorted().toList();
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition, long timeoutMs) {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000;
        while (!condition.getAsBoolean() && System.nanoTime() - deadline < 0) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** A stream source of the engine API that counts the streams it opens and that are closed. */
    private static final class CountingSource implements IStreamSource {

        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger open = new AtomicInteger();
        private final byte[] bytes;

        CountingSource(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public SeekableInputStream getSeekableInputStream() {
            opened.incrementAndGet();
            open.incrementAndGet();
            return new SeekableInputStream() {
                private int position;
                private boolean closed;

                @Override
                public void seek(long pos) {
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
                    if (position >= bytes.length) {
                        return -1;
                    }
                    int count = Math.min(length, bytes.length - position);
                    System.arraycopy(bytes, position, buffer, offset, count);
                    position += count;
                    return count;
                }

                @Override
                public void close() {
                    if (!closed) {
                        closed = true;
                        open.decrementAndGet();
                    }
                }
            };
        }

        @Override
        public SeekableByteChannel getSeekableByteChannel() {
            throw new UnsupportedOperationException();
        }

        @Override
        public File getTempFile() {
            throw new UnsupportedOperationException();
        }
    }
}
