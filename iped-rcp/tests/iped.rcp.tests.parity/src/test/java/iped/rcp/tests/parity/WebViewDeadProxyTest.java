package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.web.BrowserDataFolder;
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

    // ------------------------------------------------------------------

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
        List<String> args = new ArrayList<>(List.of("--data", data.toString(), "--args", arguments, "--swtlib", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                swtLibrary().toString(), "--serve", "--page", page.toString())); //$NON-NLS-1$ //$NON-NLS-2$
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
}
