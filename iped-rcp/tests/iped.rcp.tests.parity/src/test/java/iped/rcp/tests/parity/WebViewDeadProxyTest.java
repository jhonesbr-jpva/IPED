package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import iped.rcp.core.geo.MapTileSettings;
import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.rcp.core.web.BrowserDataFolder;
import iped.rcp.specialized.map.MapPage;
import iped.rcp.tests.parity.webprobe.WebViewProbe;

/**
 * T128 (c) (user decision of 2026-12-14, option (c) of the row "T128 (rede do
 * WebView2)"; research R15.11, spike S1, item (ii)) — the dead proxy of the
 * fixed browser arguments of the WebView2 ({@link BrowserDataFolder#EDGE_ARGS}),
 * measured with plain SWT programs in child JVMs ({@link WebViewProbe}, each
 * with a data folder of its own under {@code target/}), whose pages come from
 * a loopback server of the probe, under opaque paths, as the local delivery of
 * the viewers gives them:
 * <ul>
 * <li>without the dead proxy, a page reaches a trap that listens on a
 * non-loopback address of this machine (the control: the trap sees the
 * engine);</li>
 * <li>with the fixed arguments, the same page reaches nothing — not its
 * images, frames, scripts or navigations, the vetoed ones included, nor a
 * speculative connection — while it still loads from {@code 127.0.0.1}, and
 * every blocked request fails at once (port 0, where nothing listens: Chromium
 * keeps the rule, a rule it refused would have left the requests direct);</li>
 * <li>with the port of the dead proxy replaced by the one of a recording
 * listener, every request but the ones to {@code 127.0.0.1} arrives there as a
 * proxy request — {@code GET} in absolute form, {@code CONNECT} for TLS and
 * WebSocket, with the name of the host, never resolved here — the loopback
 * names and addresses and the link-local ones included ({@code <-loopback>}),
 * and the request to another port of {@code 127.0.0.1} goes direct (the bypass
 * of the delivery);</li>
 * <li>WebRTC sends its UDP outside the proxy: with the fixed arguments alone a
 * peer connection still sends STUN to a UDP trap of this machine, and with the
 * profile preference that {@link BrowserDataFolder#keepWebRtcOffUdp} writes
 * before the first browser it sends nothing;</li>
 * <li>the pages load as fast with the dead proxy as without it (the failing
 * background services of the runtime slow nothing down).</li>
 * </ul>
 * T137 (b) (user decision of 2026-12-16, option (b) of the row "T137 (rede do
 * modo Google)"; research R15.7 and R15.11): the bypass list of the dead proxy
 * also names the hosts of the Google Maps JavaScript API and of its tiles
 * ({@link BrowserDataFolder#GOOGLE_MAPS_HOSTS}, https on port 443 each):
 * <ul>
 * <li>with the recording listener in place of the dead proxy and every name a
 * direct connection resolves mapped to a TLS listener of the loopback (the
 * switch {@code --host-resolver-rules}, which acts only on what goes direct:
 * the proxy gets the name, never resolved here), every decided host arrives at
 * the TLS listener, named in the server name of its TLS hello, and nothing
 * else does: the other hosts of the same domains, a decided host on
 * {@code http} or on another port, and the names that contain a decided one
 * arrive at the proxy. A navigation the page starts by itself (vetoed) and a
 * preconnect to a decided host go direct as well: the residual the user
 * accepted, without the network;</li>
 * <li>with the network (opt-in, {@link NetworkLegs}; also skipped without it):
 * the map page of the Google mode, assembled as the map part assembles it, asks
 * only hosts of the decided list when every request goes through a recording
 * proxy that tunnels the hosts of Google, and the Maps JavaScript API loads and
 * shows the tiles of Google as well with the fixed arguments, the decided hosts
 * direct and every other request refused by the recording listener.</li>
 * </ul>
 * Windows only (WebKitGTK ignores those arguments: the Linux half of the task
 * is task T154); the legs that need a non-loopback address of this machine are
 * skipped when it has none.
 */
@EnabledOnOs(OS.WINDOWS)
class WebViewDeadProxyTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebViewDeadProxyTest.class);
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(3);
    /** How long a probe keeps its page before it reports: the meta refresh and the vetoed navigation come by then. */
    private static final int REPORT_SECONDS = 5;
    /** A request the dead proxy refuses fails within this time (measured: about 10 ms). */
    private static final long FAIL_FAST_MS = 3_000;
    private static final Pattern TIMING = Pattern.compile("([a-z]+)-(ok|err|open):(\\d+)"); //$NON-NLS-1$
    /** The browser arguments of task T128 2/2, the fixed ones without the dead proxy. */
    private static final String WITHOUT_DEAD_PROXY = argumentsWithoutDeadProxy();
    /** The bypass list of task T128 (c), without the hosts of Google Maps of task T137 (b). */
    private static final String LOOPBACK_BYPASS = "<-loopback>;127.0.0.1"; //$NON-NLS-1$
    /** How long a probe keeps the map page of the Google mode before it reports (the API, its modules and tiles). */
    private static final int MAP_REPORT_SECONDS = 20;
    /** The domains whose hosts the tunnel of the recording proxy reaches (any other request is refused). */
    private static final List<String> TUNNELED_DOMAINS = List.of("google.com", "googleapis.com", "gstatic.com", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "ggpht.com", "googleusercontent.com"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Pattern CONNECT = Pattern.compile("CONNECT ([^ :]+):(\\d+) .*"); //$NON-NLS-1$

    private static String argumentsWithoutDeadProxy() {
        String args = BrowserDataFolder.EDGE_ARGS;
        int at = args.indexOf(BrowserDataFolder.DEAD_PROXY_ARGS);
        return at < 0 ? args : args.substring(0, at).strip();
    }

    @Test
    void withoutTheDeadProxyAPageReachesATrapOfThisMachine() throws Exception {
        InetAddress address = networkAddress();
        assumeTrue(address != null, "this machine has no non-loopback IPv4 address of an up interface");
        try (Trap trap = new Trap(address); Trap second = new Trap(address)) {
            List<String> output = probe(WITHOUT_DEAD_PROXY, page(trap, second), "--veto", "--report",
                    Integer.toString(REPORT_SECONDS));
            assertTrue(probeLine(output).startsWith("PROBE OK edge"), "the probe showed its page: " + output);
            List<String> seen = trap.local();
            LOGGER.info("T128 (c) control: without the dead proxy the trap on a non-loopback address of this machine saw"
                    + " {} connection(s): {}; the second trap {}; report {}", seen.size(), seen, second.local(),
                    report(output));
            assertFalse(seen.isEmpty(), "without the dead proxy the page reaches the trap (the control of the"
                    + " other legs): " + output);
        }
    }

    @Test
    void theDeadProxyKeepsThePageOffTheNetworkAndFailsItsRequestsAtOnce() throws Exception {
        InetAddress address = networkAddress();
        assumeTrue(address != null, "this machine has no non-loopback IPv4 address of an up interface");
        try (Trap trap = new Trap(address); Trap second = new Trap(address)) {
            List<String> output = probe(BrowserDataFolder.EDGE_ARGS, page(trap, second), "--veto", "--report",
                    Integer.toString(REPORT_SECONDS));
            assertTrue(probeLine(output).startsWith("PROBE OK edge"),
                    "the page of 127.0.0.1 loads through the bypass of the dead proxy: " + output);
            String report = report(output);
            LOGGER.info("T128 (c) dead proxy: the trap saw {}, the second trap {}, the foreign peers {}; the page"
                    + " measured {}", trap.local(), second.local(), trap.foreign(), report);
            assertEquals(List.of(), trap.local(), "nothing the page asks reaches the trap, not even a vetoed"
                    + " navigation or a speculative connection");
            assertEquals(List.of(), second.local(), "nor the host of a preconnect");
            Matcher matcher = TIMING.matcher(report);
            int errors = 0;
            while (matcher.find()) {
                assertFalse(matcher.group(2).equals("ok") || matcher.group(2).equals("open"),
                        "a request of the page succeeded: " + report);
                long ms = Long.parseLong(matcher.group(3));
                assertTrue(ms < FAIL_FAST_MS, "a blocked request fails at once (" + matcher.group(1) + ": " + ms
                        + " ms): " + report);
                errors++;
            }
            assertTrue(errors >= 4, "the fetch, the image, the XHR and the WebSocket of the page failed: " + report);
        }
    }

    @Test
    void everyRequestButTheOnesTo127001GoesToTheProxy() throws Exception {
        InetAddress address = networkAddress();
        assumeTrue(address != null, "this machine has no non-loopback IPv4 address of an up interface");
        try (Trap trap = new Trap(address);
                Trap recorder = new Trap(InetAddress.getLoopbackAddress());
                Trap loopback = new Trap(InetAddress.getLoopbackAddress())) {
            String arguments = BrowserDataFolder.EDGE_ARGS.replace(BrowserDataFolder.DEAD_PROXY_SERVER,
                    "http://127.0.0.1:" + recorder.port()); //$NON-NLS-1$
            assertFalse(arguments.equals(BrowserDataFolder.EDGE_ARGS), "the port of the dead proxy is in the arguments");
            int q = loopback.port();
            String lan = trap.base();
            String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 proxy</title></head><body>" //$NON-NLS-1$
                    + img(lan + "/lan.png") + img("http://localhost:" + q + "/localhost.png") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + img("http://127.0.0.2:" + q + "/loopback2.png") + img("http://[::1]:" + q + "/v6.png") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    + img("http://169.254.169.254/latest/meta-data/") + img("http://[fe80::1]:" + q + "/fe80.png") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + img("http://0.0.0.0:" + q + "/zero.png") + img("https://t128-dead-proxy.invalid/secure.png") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + img("http://127.0.0.1:" + q + "/direct.png") //$NON-NLS-1$ //$NON-NLS-2$
                    + "<script>try { new WebSocket('ws://" + address.getHostAddress() + ":" + trap.port() //$NON-NLS-1$ //$NON-NLS-2$
                    + "/ws'); } catch (e) {}</script></body></html>"; //$NON-NLS-1$
            List<String> output = probe(arguments, html, "--veto", "--report", "3"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            assertTrue(probeLine(output).startsWith("PROBE OK edge"), "the page of 127.0.0.1 loads: " + output);
            List<String> proxied = recorder.local().stream().map(WebViewDeadProxyTest::requestLine)
                    .collect(Collectors.toList());
            List<String> direct = loopback.local().stream().map(WebViewDeadProxyTest::requestLine)
                    .collect(Collectors.toList());
            LOGGER.info("T128 (c) recording proxy: requests that reached the proxy {}; direct to another port of"
                    + " 127.0.0.1 {}; the trap {}", proxied, direct, trap.local());
            String host = address.getHostAddress() + ":" + trap.port();
            for (String expected : List.of("GET http://" + host + "/lan.png HTTP/1.1", //$NON-NLS-1$ //$NON-NLS-2$
                    "GET http://localhost:" + q + "/localhost.png HTTP/1.1", //$NON-NLS-1$ //$NON-NLS-2$
                    "GET http://127.0.0.2:" + q + "/loopback2.png HTTP/1.1", //$NON-NLS-1$ //$NON-NLS-2$
                    "GET http://[::1]:" + q + "/v6.png HTTP/1.1", //$NON-NLS-1$ //$NON-NLS-2$
                    "GET http://169.254.169.254/latest/meta-data/ HTTP/1.1", //$NON-NLS-1$
                    "CONNECT t128-dead-proxy.invalid:443 HTTP/1.1", //$NON-NLS-1$
                    "CONNECT " + host + " HTTP/1.1")) { //$NON-NLS-1$ //$NON-NLS-2$
                assertTrue(proxied.contains(expected), "the proxy gets " + expected + ": " + proxied);
            }
            assertEquals(List.of("GET /direct.png HTTP/1.1"),
                    direct.stream().filter(r -> !r.startsWith("(")).collect(Collectors.toList()), //$NON-NLS-1$
                    "only 127.0.0.1, the address of the local delivery, stays direct");
            assertFalse(proxied.stream().anyMatch(r -> r.contains("127.0.0.1:" + q)),
                    "a request to 127.0.0.1 never goes to the proxy: " + proxied);
            assertEquals(List.of(), trap.local(), "everything for the trap went to the proxy");
        }
    }

    @Test
    void webRtcStaysOffUdpWithTheProfilePreference() throws Exception {
        InetAddress address = networkAddress();
        assumeTrue(address != null, "this machine has no non-loopback IPv4 address of an up interface");
        try (UdpTrap control = new UdpTrap(address); UdpTrap kept = new UdpTrap(address)) {
            List<String> withoutPreference = probe(BrowserDataFolder.EDGE_ARGS, rtcPage(address, control.port()), (Path) null,
                    "--report", "4"); //$NON-NLS-1$ //$NON-NLS-2$
            Path data = folder("webview-webrtc"); //$NON-NLS-1$
            assertTrue(BrowserDataFolder.keepWebRtcOffUdp(data), "the preference is written before the first browser");
            List<String> withPreference = probe(BrowserDataFolder.EDGE_ARGS, rtcPage(address, kept.port()), data,
                    "--report", "4"); //$NON-NLS-1$ //$NON-NLS-2$
            LOGGER.info("T128 (c) WebRTC: with the dead proxy alone {} datagram(s) reached the UDP trap (candidates {});"
                    + " with the profile preference {} (candidates {})", control.count(), report(withoutPreference),
                    kept.count(), report(withPreference));
            assertTrue(probeLine(withoutPreference).startsWith("PROBE OK edge"), withoutPreference.toString());
            assertTrue(probeLine(withPreference).startsWith("PROBE OK edge"), withPreference.toString());
            assertTrue(control.count() > 0, "the dead proxy does not hold the UDP of WebRTC (the control of the leg"
                    + " with the preference): " + withoutPreference);
            assertEquals(0, kept.count(), "the profile preference keeps WebRTC off UDP: " + withPreference);
        }
    }

    @Test
    void thePagesLoadAsFastWithTheDeadProxy() throws Exception {
        List<Long> without = new ArrayList<>();
        List<Long> with = new ArrayList<>();
        for (int round = 0; round < 3; round++) {
            without.add(loadMillis(WITHOUT_DEAD_PROXY));
            with.add(loadMillis(BrowserDataFolder.EDGE_ARGS));
        }
        long medianWithout = median(without);
        long medianWith = median(with);
        LOGGER.info("T128 (c) load times of 3 browsers with pages of 127.0.0.1 (ms): without the dead proxy {}"
                + " (median {}), with it {} (median {})", without, medianWithout, with, medianWith);
        assertTrue(medianWith <= Math.max(3 * medianWithout, medianWithout + 5_000),
                "the dead proxy does not slow the pages down: " + without + " / " + with);
    }

    @Test
    void theHostsOfGoogleMapsGoDirectAndNoOtherHostDoes() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        try (Trap recorder = new Trap(loopback); TlsTrap direct = new TlsTrap(loopback)) {
            String arguments = BrowserDataFolder.EDGE_ARGS.replace(BrowserDataFolder.DEAD_PROXY_SERVER,
                    "http://127.0.0.1:" + recorder.port()) //$NON-NLS-1$
                    + " --host-resolver-rules=\"MAP * 127.0.0.1:" + direct.port() + ",EXCLUDE 127.0.0.1\""; //$NON-NLS-1$ //$NON-NLS-2$
            assertTrue(arguments.contains(BrowserDataFolder.PROXY_BYPASS_LIST), "the bypass list of the product");
            // one decided host only by a navigation of the page (vetoed), one only by a preconnect
            String navigated = "mt3.google.com"; //$NON-NLS-1$
            String preconnected = "fonts.gstatic.com"; //$NON-NLS-1$
            assertTrue(BrowserDataFolder.GOOGLE_MAPS_HOSTS.containsAll(List.of(navigated, preconnected)));
            StringBuilder html = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T137 (b)" //$NON-NLS-1$
                    + "</title><link rel=\"preconnect\" href=\"https://" + preconnected + "\">" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<link rel=\"preconnect\" href=\"https://www.gstatic.com\">" //$NON-NLS-1$
                    + "<meta http-equiv=\"refresh\" content=\"1;url=https://www.google.com/refresh\"></head><body>"); //$NON-NLS-1$
            for (String host : BrowserDataFolder.GOOGLE_MAPS_HOSTS) {
                if (!host.equals(navigated) && !host.equals(preconnected)) {
                    html.append(img("https://" + host + "/t137b.png")); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
            for (String host : OTHER_HOSTS) {
                html.append(img("https://" + host + "/other.png")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            html.append(img("http://maps.googleapis.com/http.png")).append(img("http://mt0.google.com/http.png")) //$NON-NLS-1$ //$NON-NLS-2$
                    .append(img("https://maps.googleapis.com:8443/port.png")) //$NON-NLS-1$
                    .append("<script>setTimeout(function () { location.href = 'https://").append(navigated) //$NON-NLS-1$
                    .append("/navigation'; }, 2500);</script></body></html>"); //$NON-NLS-1$
            List<String> output = probe(arguments, html.toString(), "--veto", "--report", "4"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            assertTrue(probeLine(output).startsWith("PROBE OK edge"), "the page of 127.0.0.1 loads: " + output);
            Set<String> directNames = new TreeSet<>(direct.names());
            List<String> proxied = recorder.local().stream().map(WebViewDeadProxyTest::requestLine)
                    .collect(Collectors.toList());
            List<String> vetoed = output.stream().filter(l -> l.startsWith("PROBE VETOED ")) //$NON-NLS-1$
                    .map(l -> l.substring(13)).collect(Collectors.toList());
            LOGGER.info("T137 (b) bypass of the hosts of Google Maps: direct (server names of the TLS hellos) {}; to the"
                    + " proxy {}; vetoed {}", directNames, new TreeSet<>(proxied), vetoed);
            assertEquals(new TreeSet<>(BrowserDataFolder.GOOGLE_MAPS_HOSTS), directNames,
                    "every decided host goes direct, by an image, a vetoed navigation or a preconnect, and no other");
            assertTrue(vetoed.contains("https://" + navigated + "/navigation"), "the navigation was vetoed: " + vetoed); //$NON-NLS-1$
            for (String host : OTHER_HOSTS) {
                assertTrue(proxied.contains("CONNECT " + host + ":443 HTTP/1.1"), "the proxy gets " + host + ": " + proxied); //$NON-NLS-1$ //$NON-NLS-2$
            }
            for (String expected : List.of("GET http://maps.googleapis.com/http.png HTTP/1.1", //$NON-NLS-1$
                    "GET http://mt0.google.com/http.png HTTP/1.1", "CONNECT maps.googleapis.com:8443 HTTP/1.1", //$NON-NLS-1$ //$NON-NLS-2$
                    "CONNECT www.google.com:443 HTTP/1.1", "CONNECT www.gstatic.com:443 HTTP/1.1")) { //$NON-NLS-1$ //$NON-NLS-2$
                assertTrue(proxied.contains(expected), "http, another port, a navigation and a preconnect of other hosts"
                        + " go to the proxy (" + expected + "): " + proxied);
            }
            for (String line : proxied) {
                Matcher connect = CONNECT.matcher(line);
                assertFalse(connect.matches() && connect.group(2).equals("443") //$NON-NLS-1$
                        && BrowserDataFolder.GOOGLE_MAPS_HOSTS.contains(connect.group(1)),
                        "no decided host on https reaches the proxy: " + line);
            }
        }
    }

    @Test
    void theMapsApiShowsTheMapOfGoogleWithTheDecidedHostsAlone() throws Exception {
        NetworkLegs.assumeOptedIn("the hosts of Google Maps");
        assumeTrue(reachable("maps.googleapis.com", 443), //$NON-NLS-1$
                "no network to maps.googleapis.com: the Google mode of the map needs it");
        String page = googleModePage();
        // every host the page asks for: every request through a recording proxy that tunnels the hosts of Google
        Map<String, Object> all;
        List<String> asked;
        try (TunnelProxy tunnel = new TunnelProxy()) {
            String arguments = BrowserDataFolder.EDGE_ARGS
                    .replace(BrowserDataFolder.PROXY_BYPASS_LIST, LOOPBACK_BYPASS)
                    .replace(BrowserDataFolder.DEAD_PROXY_SERVER, "http://127.0.0.1:" + tunnel.port()); //$NON-NLS-1$
            List<String> output = probeText(arguments, page);
            assertTrue(probeLine(output).startsWith("PROBE OK edge"), "the map page shows: " + output);
            all = mapReport(output);
            asked = tunnel.requests();
        }
        // the fixed arguments: the decided hosts direct, every other request refused by a recording listener
        Map<String, Object> decided;
        List<String> refused;
        try (Trap recorder = new Trap(InetAddress.getLoopbackAddress())) {
            String arguments = BrowserDataFolder.EDGE_ARGS.replace(BrowserDataFolder.DEAD_PROXY_SERVER,
                    "http://127.0.0.1:" + recorder.port()); //$NON-NLS-1$
            List<String> output = probeText(arguments, page);
            assertTrue(probeLine(output).startsWith("PROBE OK edge"), "the map page shows: " + output);
            decided = mapReport(output);
            refused = recorder.local().stream().map(WebViewDeadProxyTest::requestLine).collect(Collectors.toList());
        }
        Set<String> hosts = new TreeSet<>();
        for (String line : asked) {
            Matcher connect = CONNECT.matcher(line);
            hosts.add(connect.matches() ? connect.group(1) + (connect.group(2).equals("443") ? "" : ':' + connect.group(2)) //$NON-NLS-1$
                    : line);
        }
        Set<String> outside = new TreeSet<>(hosts);
        outside.removeAll(BrowserDataFolder.GOOGLE_MAPS_HOSTS);
        LOGGER.info("T137 (b) Google mode of the map: through the recording tunnel the page asked {} (outside the decided"
                + " list: {}) and measured {}; with the fixed arguments it measured {} and the proxy refused {}", hosts,
                outside, all, decided, refused);
        assumeTrue(Boolean.TRUE.equals(all.get("map")), "the Maps JavaScript API did not load even with every host of"
                + " Google reachable (" + all + "): nothing to compare");
        assertTrue(hosts.contains("maps.googleapis.com"), "the page asked the API: " + hosts); //$NON-NLS-1$
        assertEquals(Boolean.TRUE, decided.get("map"),
                "the Maps JavaScript API loads with the decided hosts alone: " + decided + "; refused " + refused);
        if (((Number) all.get("tiles")).intValue() > 0) {
            assertTrue(((Number) decided.get("tiles")).intValue() > 0,
                    "the map shows tiles of Google with the decided hosts alone: " + decided + "; refused " + refused);
        }
        for (String line : refused) {
            Matcher connect = CONNECT.matcher(line);
            assertFalse(connect.matches() && BrowserDataFolder.GOOGLE_MAPS_HOSTS.contains(connect.group(1)),
                    "no decided host reaches the proxy: " + line);
        }
    }

    // ------------------------------------------------------------------

    /**
     * Hosts outside the decided list (task T137 (b)): other hosts of the same
     * domains, a decided name with two digits, names that contain a decided
     * one, and hosts of Google of other domains.
     */
    private static final List<String> OTHER_HOSTS = List.of("storage.googleapis.com", "maps.google.com", //$NON-NLS-1$ //$NON-NLS-2$
            "ssl.gstatic.com", "mtalk.google.com", "fonts.google.com", "mt0.gstatic.com", "khms10.googleapis.com", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            "xmaps.googleapis.com", "maps.googleapis.com.t137b.invalid", "khm0.google.com.t137b.invalid", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "lh3.ggpht.com", "mapsresources-pa.googleapis.com"); //$NON-NLS-1$ //$NON-NLS-2$

    /**
     * The map page of the Google mode (the road map, without a key), as the
     * map part assembles it ({@link MapPage#assemble}; the resources of
     * {@code iped-geo} read from its source tree), with a script of the test
     * that reports what the page has: the Maps JavaScript API, its map class,
     * its version and the images of the tile layer of Leaflet.
     */
    private static String googleModePage() throws IOException {
        Path geoRoot = null;
        for (Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath(); base != null; base = base.getParent()) { //$NON-NLS-1$
            if (Files.isDirectory(base.resolve("iped-geo/src/main/resources/iped/geo/openstreet"))) { //$NON-NLS-1$
                geoRoot = base.resolve("iped-geo/src/main/resources"); //$NON-NLS-1$
                break;
            }
        }
        assumeTrue(geoRoot != null, "the source tree of iped-geo is not found from " + System.getProperty("user.dir"));
        Path geo = geoRoot.resolve("iped/geo"); //$NON-NLS-1$
        String html = MapPage.assemble(new MapPage.Options(new TileSource(MapTileSettings.googleUrl("Roadmap", "")), 1, //$NON-NLS-1$ //$NON-NLS-2$
                null, key -> key, path -> {
                    Path file = geo.resolve(path);
                    return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
                }));
        String report = "<script>window.__probe = function () {" //$NON-NLS-1$
                + " var api = typeof google === 'object' && !!google && !!google.maps;" //$NON-NLS-1$
                + " return JSON.stringify({api: api, map: api && typeof google.maps.Map === 'function'," //$NON-NLS-1$
                + " version: api ? String(google.maps.version) : null," //$NON-NLS-1$
                + " tiles: document.querySelectorAll('.leaflet-layer img').length}); };</script>"; //$NON-NLS-1$
        int body = html.lastIndexOf("</body>"); //$NON-NLS-1$
        assertTrue(body > 0, "the map page has a body");
        return html.substring(0, body) + report + html.substring(body);
    }

    /** What the report script of {@link #googleModePage} gave: api, map, version, tiles. */
    private static Map<String, Object> mapReport(List<String> output) {
        String report = report(output);
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        try {
            JsonObject json = JsonParser.parseString(report).getAsJsonObject();
            values.put("api", json.get("api").getAsBoolean()); //$NON-NLS-1$ //$NON-NLS-2$
            values.put("map", json.get("map").getAsBoolean()); //$NON-NLS-1$ //$NON-NLS-2$
            values.put("version", json.get("version").isJsonNull() ? null : json.get("version").getAsString()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            values.put("tiles", json.get("tiles").getAsInt()); //$NON-NLS-1$ //$NON-NLS-2$
        } catch (RuntimeException e) {
            throw new AssertionError("the map page gave no report: " + output, e);
        }
        return values;
    }

    /** Runs a probe UI with {@code arguments} that shows {@code html} by {@code setText}, as the map page is shown. */
    private static List<String> probeText(String arguments, String html) throws Exception {
        Path data = folder("webview-t137b"); //$NON-NLS-1$
        Path page = data.resolveSibling(data.getFileName() + ".html"); //$NON-NLS-1$
        Files.writeString(page, html, StandardCharsets.UTF_8);
        Path argumentsFile = data.resolveSibling(data.getFileName() + ".args"); //$NON-NLS-1$
        Files.writeString(argumentsFile, arguments, StandardCharsets.UTF_8);
        return ChildJvm.run(WebViewProbe.class, CHILD_TIMEOUT, "--data", data.toString(), "--argsfile", //$NON-NLS-1$ //$NON-NLS-2$
                argumentsFile.toString(), "--swtlib", swtLibrary().toString(), "--text", page.toString(), "--report", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                Integer.toString(MAP_REPORT_SECONDS));
    }

    /** Whether this JVM opens a TCP connection to {@code host}:{@code port} within 5 s (the network). */
    private static boolean reachable(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 5_000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** The page of the probe: what reaches the network without the dead proxy, timed by the page. */
    private static String page(Trap trap, Trap second) {
        String t = trap.base();
        String ws = t.replace("http://", "ws://"); //$NON-NLS-1$ //$NON-NLS-2$
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 dead proxy</title>" //$NON-NLS-1$
                + "<meta http-equiv=\"refresh\" content=\"1;url=" + t + "/refresh\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "<link rel=\"stylesheet\" href=\"" + t + "/sheet.css\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "<link rel=\"preconnect\" href=\"" + second.base() + "/\"></head><body>" //$NON-NLS-1$ //$NON-NLS-2$
                + img(t + "/image.png") + "<iframe src=\"" + t + "/frame\"></iframe>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<script>var t = []; var start = performance.now();" //$NON-NLS-1$
                + "function mark(n) { return function () { t.push(n + ':' + Math.round(performance.now() - start)); }; }" //$NON-NLS-1$
                + "fetch('" + t + "/fetch', {mode: 'no-cors'}).then(mark('fetch-ok'), mark('fetch-err'));" //$NON-NLS-1$ //$NON-NLS-2$
                + "var i = new Image(); i.onload = mark('image-ok'); i.onerror = mark('image-err'); i.src = '" + t //$NON-NLS-1$
                + "/timed.png';" //$NON-NLS-1$
                + "var x = new XMLHttpRequest(); x.onload = mark('xhr-ok'); x.onerror = mark('xhr-err');" //$NON-NLS-1$
                + " x.open('GET', '" + t + "/xhr'); x.send();" //$NON-NLS-1$ //$NON-NLS-2$
                + "try { var w = new WebSocket('" + ws + "/ws'); w.onopen = mark('socket-open');" //$NON-NLS-1$ //$NON-NLS-2$
                + " w.onerror = mark('socket-err'); } catch (e) { t.push('socket-ex'); }" //$NON-NLS-1$
                + "setTimeout(function () { location.href = '" + t + "/location'; }, 1500);" //$NON-NLS-1$ //$NON-NLS-2$
                + "window.__probe = function () { return t.join(','); };</script></body></html>"; //$NON-NLS-1$
    }

    /** A page whose peer connection asks a STUN server on the UDP trap, reporting its candidates. */
    private static String rtcPage(InetAddress address, int port) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 webrtc</title></head><body><script>" //$NON-NLS-1$
                + "var seen = [];" //$NON-NLS-1$
                + "try { var pc = new RTCPeerConnection({iceServers: [{urls: 'stun:" + address.getHostAddress() + ":" //$NON-NLS-1$ //$NON-NLS-2$
                + port + "'}]}); pc.createDataChannel('t128');" //$NON-NLS-1$
                + " pc.onicecandidate = function (e) { seen.push(e.candidate ? e.candidate.type : 'end'); };" //$NON-NLS-1$
                + " pc.createOffer().then(function (o) { return pc.setLocalDescription(o); })" //$NON-NLS-1$
                + ".catch(function () { seen.push('error'); }); } catch (e) { seen.push('refused'); }" //$NON-NLS-1$
                + "window.__probe = function () { return seen.join(','); };</script></body></html>"; //$NON-NLS-1$
    }

    private static String img(String url) {
        return "<img src=\"" + url + "\" alt=\"\">"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** Runs a probe UI with {@code arguments} and the page {@code html}, in a data folder of its own. */
    private static List<String> probe(String arguments, String html, String... more) throws Exception {
        return probe(arguments, html, null, more);
    }

    /** Runs a probe UI with {@code arguments} and the page {@code html} in {@code dataFolder} (or a new one). */
    private static List<String> probe(String arguments, String html, Path dataFolder, String... more) throws Exception {
        Path data = dataFolder != null ? dataFolder : folder("webview-deadproxy"); //$NON-NLS-1$
        Path page = data.resolveSibling(data.getFileName() + ".html");
        Files.writeString(page, html, StandardCharsets.UTF_8);
        // in a file: the arguments may have quotes (--host-resolver-rules), which a command line would not carry
        Path argumentsFile = data.resolveSibling(data.getFileName() + ".args"); //$NON-NLS-1$
        Files.writeString(argumentsFile, arguments, StandardCharsets.UTF_8);
        List<String> args = new ArrayList<>(List.of("--data", data.toString(), "--argsfile", argumentsFile.toString(), //$NON-NLS-1$ //$NON-NLS-2$
                "--swtlib", swtLibrary().toString(), "--serve", "--page", page.toString())); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        args.addAll(List.of(more));
        return ChildJvm.run(WebViewProbe.class, CHILD_TIMEOUT, args.toArray(String[]::new));
    }

    /** The time a probe UI takes to show three pages of its loopback server with {@code arguments}. */
    private static long loadMillis(String arguments) throws Exception {
        Path data = folder("webview-loadtime");
        List<String> output = ChildJvm.run(WebViewProbe.class, CHILD_TIMEOUT, "--data", data.toString(), "--args", //$NON-NLS-1$ //$NON-NLS-2$
                arguments, "--swtlib", swtLibrary().toString(), "--serve", "--browsers", "3"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        String line = probeLine(output);
        assertTrue(line.startsWith("PROBE OK edge "), "the probe showed its pages: " + output);
        return Long.parseLong(line.split(" ")[3]); //$NON-NLS-1$
    }

    private static long median(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    private static String probeLine(List<String> output) {
        return output.stream().filter(l -> l.startsWith("PROBE OK") || l.startsWith("PROBE FAIL")).findFirst() //$NON-NLS-1$ //$NON-NLS-2$
                .orElse("no probe line"); //$NON-NLS-1$
    }

    private static String report(List<String> output) {
        return output.stream().filter(l -> l.startsWith("PROBE REPORT ")).map(l -> l.substring(13)).findFirst() //$NON-NLS-1$
                .orElse(""); //$NON-NLS-1$
    }

    /** The request line of a record of a trap (the head is joined with " | "). */
    private static String requestLine(String record) {
        int bar = record.indexOf(" | "); //$NON-NLS-1$
        return bar < 0 ? record : record.substring(0, bar);
    }

    private static Path folder(String prefix) throws IOException {
        Path base = Path.of("target").toAbsolutePath().normalize(); //$NON-NLS-1$
        return Files.createDirectories(base.resolve(prefix + '-' + System.nanoTime()));
    }

    private static Path swtLibrary() throws IOException {
        return Files.createDirectories(Path.of("target", "probe-swtlib").toAbsolutePath().normalize()); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** The first IPv4 address of an up, non-loopback interface that is not link-local, or {@code null}. */
    static InetAddress networkAddress() throws IOException {
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!network.isUp() || network.isLoopback()) {
                continue;
            }
            for (InetAddress address : Collections.list(network.getInetAddresses())) {
                if (address instanceof Inet4Address && !address.isLoopbackAddress() && !address.isLinkLocalAddress()
                        && !address.isAnyLocalAddress()) {
                    return address;
                }
            }
        }
        return null;
    }

    /** The addresses of this machine: a connection from one of them was made here. */
    static Set<InetAddress> localAddresses() throws IOException {
        Set<InetAddress> local = new HashSet<>();
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InetAddress address : Collections.list(network.getInetAddresses())) {
                local.add(address instanceof Inet6Address six && six.getScopeId() != 0
                        ? InetAddress.getByAddress(six.getAddress())
                        : address);
            }
        }
        return local;
    }

    /** A UDP socket that counts the datagrams this machine sends to it. */
    private static final class UdpTrap implements AutoCloseable {

        private final DatagramSocket socket;
        private final AtomicInteger count = new AtomicInteger();

        UdpTrap(InetAddress address) throws IOException {
            Set<InetAddress> machine = localAddresses();
            socket = new DatagramSocket(new InetSocketAddress(address, 0));
            Thread receiver = new Thread(() -> {
                byte[] buffer = new byte[2048];
                while (!socket.isClosed()) {
                    try {
                        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                        socket.receive(packet);
                        if (machine.contains(packet.getAddress())) {
                            count.incrementAndGet();
                        }
                    } catch (IOException e) {
                        return;
                    }
                }
            }, "T128 (c) UDP trap " + socket.getLocalPort()); //$NON-NLS-1$
            receiver.setDaemon(true);
            receiver.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        int count() {
            return count.get();
        }

        @Override
        public void close() {
            socket.close();
        }
    }

    /**
     * A listener that records every connection made to it, with the request
     * line and headers (joined with " | ") or a mark when none came, and
     * answers {@code 204} (a {@code CONNECT}: {@code 403}). A connection from
     * another machine is kept apart ({@link #foreign()}).
     */
    private static final class Trap implements AutoCloseable {

        private final List<String> local = Collections.synchronizedList(new ArrayList<>());
        private final List<String> foreign = Collections.synchronizedList(new ArrayList<>());
        private final ServerSocket socket;
        private final Set<InetAddress> machine;

        Trap(InetAddress address) throws IOException {
            machine = localAddresses();
            socket = new ServerSocket(0, 50, address);
            Thread acceptor = new Thread(this::accept, "T128 (c) trap " + socket.getLocalPort()); //$NON-NLS-1$
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        String base() {
            InetAddress address = socket.getInetAddress();
            String host = address instanceof Inet6Address ? '[' + address.getHostAddress() + ']'
                    : address.getHostAddress();
            return "http://" + host + ':' + port(); //$NON-NLS-1$
        }

        List<String> local() {
            synchronized (local) {
                return new ArrayList<>(local);
            }
        }

        List<String> foreign() {
            synchronized (foreign) {
                return new ArrayList<>(foreign);
            }
        }

        private void accept() {
            while (!socket.isClosed()) {
                try (Socket client = socket.accept()) {
                    client.setSoTimeout(2_000);
                    StringBuilder request = new StringBuilder();
                    try {
                        BufferedReader in = new BufferedReader(
                                new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                        for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                            request.append(request.length() == 0 ? "" : " | ").append(line); //$NON-NLS-1$ //$NON-NLS-2$
                        }
                        String answer = request.toString().startsWith("CONNECT ") //$NON-NLS-1$
                                ? "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" //$NON-NLS-1$
                                : "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"; //$NON-NLS-1$
                        client.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
                    } catch (IOException e) {
                        // a connection that sent nothing (a preconnect)
                    }
                    String record = request.length() == 0 ? "(a connection without a request)" : request.toString(); //$NON-NLS-1$
                    InetAddress peer = client.getInetAddress();
                    if (machine.contains(peer)) {
                        local.add(record);
                    } else {
                        foreign.add(peer.getHostAddress() + ": " + record); //$NON-NLS-1$
                    }
                } catch (IOException e) {
                    if (socket.isClosed()) {
                        return;
                    }
                }
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    /**
     * A listener of the loopback that records, for every connection made to
     * it, the server name of its TLS hello (task T137 (b): the hosts that go
     * direct, which a rule of the host resolver maps to it), or a mark of what
     * came instead.
     */
    private static final class TlsTrap implements AutoCloseable {

        private final Set<String> names = Collections.synchronizedSet(new LinkedHashSet<>());
        private final ServerSocket socket;

        TlsTrap(InetAddress address) throws IOException {
            socket = new ServerSocket(0, 50, address);
            Thread acceptor = new Thread(this::accept, "T137 (b) TLS trap " + socket.getLocalPort()); //$NON-NLS-1$
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        List<String> names() {
            synchronized (names) {
                return new ArrayList<>(names);
            }
        }

        private void accept() {
            while (!socket.isClosed()) {
                try {
                    Socket client = socket.accept();
                    Thread reader = new Thread(() -> read(client), "T137 (b) TLS hello"); //$NON-NLS-1$
                    reader.setDaemon(true);
                    reader.start();
                } catch (IOException e) {
                    if (socket.isClosed()) {
                        return;
                    }
                }
            }
        }

        private void read(Socket client) {
            try (client) {
                client.setSoTimeout(3_000);
                names.add(serverName(client.getInputStream()));
            } catch (IOException | RuntimeException e) {
                names.add("(" + e + ")"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    /**
     * The server name of the TLS hello at the start of {@code in} (its
     * {@code server_name} extension), or a mark of what came instead.
     */
    static String serverName(InputStream in) throws IOException {
        DataInputStream data = new DataInputStream(in);
        int contentType = data.read();
        if (contentType < 0) {
            return "(a connection without bytes)"; //$NON-NLS-1$
        }
        if (contentType != 0x16) {
            return "(not TLS: " + contentType + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        }
        data.readUnsignedShort(); // the version of the record
        byte[] record = new byte[data.readUnsignedShort()];
        data.readFully(record);
        ByteBuffer hello = ByteBuffer.wrap(record);
        if (hello.get() != 1) {
            return "(not a client hello)"; //$NON-NLS-1$
        }
        skip(hello, 3 + 2 + 32); // its length, its version, the random
        skip(hello, hello.get() & 0xff); // the session id
        skip(hello, hello.getShort() & 0xffff); // the cipher suites
        skip(hello, hello.get() & 0xff); // the compression methods
        int extensions = hello.getShort() & 0xffff;
        int end = hello.position() + extensions;
        while (hello.position() + 4 <= end) {
            int extension = hello.getShort() & 0xffff;
            int length = hello.getShort() & 0xffff;
            if (extension == 0) {
                // server_name: the length of the list, the type of the name, its length, the name
                skip(hello, 3);
                byte[] name = new byte[hello.getShort() & 0xffff];
                hello.get(name);
                return new String(name, StandardCharsets.US_ASCII).toLowerCase(Locale.ROOT);
            }
            skip(hello, length);
        }
        return "(no server name)"; //$NON-NLS-1$
    }

    /** Moves {@code buffer} {@code bytes} ahead (the count read before the position is taken). */
    private static void skip(ByteBuffer buffer, int bytes) {
        buffer.position(buffer.position() + bytes);
    }

    /**
     * A recording proxy on the loopback (task T137 (b)): it records the
     * request line of every request and tunnels a {@code CONNECT} to port 443
     * of a host of Google ({@link #TUNNELED_DOMAINS}) to the network, so the
     * page works as with no proxy; any other request is refused ({@code 403}).
     */
    private static final class TunnelProxy implements AutoCloseable {

        private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
        private final List<Socket> sockets = Collections.synchronizedList(new ArrayList<>());
        private final ServerSocket socket;

        TunnelProxy() throws IOException {
            socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread acceptor = new Thread(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket client = socket.accept();
                        sockets.add(client);
                        Thread handler = new Thread(() -> handle(client), "T137 (b) tunnel"); //$NON-NLS-1$
                        handler.setDaemon(true);
                        handler.start();
                    } catch (IOException e) {
                        if (socket.isClosed()) {
                            return;
                        }
                    }
                }
            }, "T137 (b) tunnel " + socket.getLocalPort()); //$NON-NLS-1$
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        List<String> requests() {
            synchronized (requests) {
                return new ArrayList<>(requests);
            }
        }

        private void handle(Socket client) {
            try {
                client.setSoTimeout(30_000);
                InputStream in = client.getInputStream();
                String first = line(in);
                for (String header = first; header != null && !header.isEmpty(); header = line(in)) {
                    // the headers of the request
                }
                if (first == null) {
                    requests.add("(a connection without a request)"); //$NON-NLS-1$
                    client.close();
                    return;
                }
                requests.add(first);
                Matcher connect = CONNECT.matcher(first);
                OutputStream out = client.getOutputStream();
                if (connect.matches() && connect.group(2).equals("443") && isTunneled(connect.group(1))) { //$NON-NLS-1$
                    Socket upstream = new Socket();
                    sockets.add(upstream);
                    upstream.connect(new InetSocketAddress(connect.group(1), 443), 10_000);
                    out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1)); //$NON-NLS-1$
                    out.flush();
                    client.setSoTimeout(0);
                    relay(upstream.getInputStream(), out, client, upstream);
                    relay(in, upstream.getOutputStream(), client, upstream);
                    return;
                }
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" //$NON-NLS-1$
                        .getBytes(StandardCharsets.ISO_8859_1));
                client.close();
            } catch (IOException e) {
                quietlyClose(client);
            }
        }

        private static boolean isTunneled(String host) {
            String name = host.toLowerCase(Locale.ROOT);
            return TUNNELED_DOMAINS.stream().anyMatch(domain -> name.equals(domain) || name.endsWith('.' + domain));
        }

        /** Copies {@code from} to {@code to} in a daemon thread, then closes both sockets. */
        private static void relay(InputStream from, OutputStream to, Socket one, Socket other) {
            Thread copier = new Thread(() -> {
                byte[] buffer = new byte[16_384];
                try {
                    for (int read = from.read(buffer); read >= 0; read = from.read(buffer)) {
                        to.write(buffer, 0, read);
                        to.flush();
                    }
                } catch (IOException e) {
                    // one side closed
                } finally {
                    quietlyClose(one);
                    quietlyClose(other);
                }
            }, "T137 (b) relay"); //$NON-NLS-1$
            copier.setDaemon(true);
            copier.start();
        }

        /** One line of the head of a request, read byte by byte: what follows stays in the stream (the tunnel). */
        private static String line(InputStream in) throws IOException {
            StringBuilder text = new StringBuilder();
            for (int c = in.read(); c >= 0; c = in.read()) {
                if (c == '\n') {
                    int length = text.length();
                    if (length > 0 && text.charAt(length - 1) == '\r') {
                        text.setLength(length - 1);
                    }
                    return text.toString();
                }
                text.append((char) c);
            }
            return text.length() == 0 ? null : text.toString();
        }

        private static void quietlyClose(Socket socket) {
            try {
                socket.close();
            } catch (IOException e) {
                // closed already
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
            synchronized (sockets) {
                sockets.forEach(TunnelProxy::quietlyClose);
            }
        }
    }
}
