package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.web.BrowserDataFolder;
import iped.rcp.tests.parity.webprobe.WebViewProbe;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.WebSurface;

/**
 * T128 (2/2; research R15.1 and R15.11, spike S1, Windows half) — what the
 * WebView2 runtime does with the data folder and the fixed arguments that
 * every UI of IPED gives it ({@code ~/.iped/webview},
 * {@link BrowserDataFolder#EDGE_ARGS}), measured with plain SWT programs in
 * child JVMs ({@link WebViewProbe}, class path by {@link ChildClassPath}):
 * <ul>
 * <li>two UIs at once with the same folder and the same arguments both make
 * their browsers and show their pages (the WebView2 environment is shared by
 * processes with the same options), the second as the viewers make their web
 * control ({@code BrowserFactory}), with the status bar of the WebView2 off
 * and the other settings of the engine as it gives them (script, default
 * context menu and DevTools on; task T272); a third UI with other arguments on the
 * same folder is refused (research R15.1: the {@code SWTError} 0x8007139F,
 * which is why the arguments are fixed, never per case), and, made as the
 * viewers make their web control ({@code BrowserFactory}, the probe in
 * {@code --factory}), its degraded viewer shows the notice of the data folder
 * in use ({@code RcpWeb.DataFolderInUse}, task T262), not the one of the
 * missing engine;</li>
 * <li>with the hook of the factory that fails every creation as on a system
 * without the engine ({@code -Diped.rcp.browser.forceFailure=true}), the
 * degraded viewer keeps the notice of the missing engine
 * ({@code RcpWeb.RuntimeMissing}; task T262);</li>
 * <li>opt-in ({@code -Diped.rcp.test.webTraffic=<seconds>}): the remote TCP
 * connections of the processes of the runtime of a UI with three browsers on
 * pages of a loopback server (opaque paths, as the local delivery gives them),
 * without arguments and with the fixed ones, sampled by {@code netstat} every
 * second, and their memory, for the record of spike S1 (the background
 * traffic of the runtime: SmartScreen, updates, telemetry).</li>
 * </ul>
 * Windows only; the folders go under {@code target/}.
 */
@EnabledOnOs(OS.WINDOWS)
class WebViewSharingTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebViewSharingTest.class);
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(3);
    private static final long READY_TIMEOUT_MS = 120_000;

    @Test
    void twoUisWithTheSameFolderAndArgumentsBothShowTheirPages() throws Exception {
        Path data = folder("webview-sharing");
        Holder first = Holder.start(data, BrowserDataFolder.EDGE_ARGS, 1, 600, false);
        try {
            // the second UI makes its browser as the viewers make their web control
            List<String> second = ChildJvm.run(WebViewProbe.class, CHILD_TIMEOUT, "--data", data.toString(), "--args",
                    BrowserDataFolder.EDGE_ARGS, "--swtlib", swtLibrary().toString(), "--factory");
            String result = probeLine(second);
            assertTrue(result.startsWith("PROBE OK edge"), "a second UI on the same folder: " + second);
            assertTrue(Files.isDirectory(data.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER)));
            // T272: the status bar of the WebView2 off after the factory made the
            // browser; the other settings as the engine gives them (DS-05 (b))
            assertTrue(second.contains(
                    "PROBE SETTINGS statusBar=false script=true defaultContextMenus=true devTools=true"),
                    "the settings of the engine after BrowserFactory: " + second);

            // T262: a third UI with other arguments on the same folder, made as the
            // viewers make their web control: refused by the WebView2, so the
            // degraded viewer, with the notice of the data folder in use
            List<String> other = ChildJvm.run(WebViewProbe.class, CHILD_TIMEOUT, "--data", data.toString(), "--args",
                    BrowserDataFolder.EDGE_ARGS + " --disable-gpu", "--swtlib", swtLibrary().toString(), "--factory");
            assertEquals("PROBE DEGRADED " + WebSurface.DATA_FOLDER_NOTICE_KEY, probeLine(other),
                    "a UI with other arguments on the folder another UI uses: " + other);
            assertTrue(other.stream().anyMatch(line -> line.toLowerCase(Locale.ROOT).contains("[0x8007139f]")),
                    "the refusal is the SWTError 0x8007139F of the WebView2, in the WARN of the factory: " + other);
            LOGGER.info("T128 S1: two UIs on one WebView2 data folder with the same arguments: {} / {}; a third UI"
                    + " with other arguments: {} (T262)", first.okLine, result, probeLine(other));
        } finally {
            first.stop();
        }
    }

    @Test
    void withoutAWebEngineTheDegradedViewerKeepsTheNoticeOfTheMissingEngine() throws Exception {
        // T262: the hook of the factory, as on a system without the WebView2 runtime
        List<String> output = ChildJvm.run(WebViewProbe.class, CHILD_TIMEOUT, Map.of(),
                List.of("-D" + BrowserFactory.FORCE_FAILURE_PROP + "=true"), "--data",
                folder("webview-forced").toString(), "--args", BrowserDataFolder.EDGE_ARGS, "--swtlib",
                swtLibrary().toString(), "--factory");
        assertEquals("PROBE DEGRADED " + WebSurface.NOTICE_KEY, probeLine(output),
                "the degraded viewer without a web engine: " + output);
        LOGGER.info("T262: without a web engine (-D{}=true): {}", BrowserFactory.FORCE_FAILURE_PROP, probeLine(output));
    }

    @Test
    @EnabledIfSystemProperty(named = "iped.rcp.test.webTraffic", matches = "\\d+")
    void theBackgroundTrafficOfTheRuntimeWithoutAndWithTheFixedArguments() throws Exception {
        int seconds = Integer.parseInt(System.getProperty("iped.rcp.test.webTraffic"));
        for (String arguments : List.of("-", BrowserDataFolder.EDGE_ARGS)) {
            Path data = folder("webview-traffic");
            Holder holder = Holder.start(data, arguments, 3, seconds + 60, true);
            Set<String> remote = new TreeSet<>();
            long memory = 0;
            try {
                long end = System.nanoTime() + seconds * 1_000_000_000L;
                while (System.nanoTime() < end) {
                    Set<Long> pids = runtimePids(holder.process);
                    remote.addAll(remoteEndpoints(pids));
                    memory = Math.max(memory, workingSetKb(pids));
                    Thread.sleep(1000);
                }
            } finally {
                holder.stop();
            }
            LOGGER.info("T128 S1 traffic: arguments '{}': {} s with 3 browsers, remote TCP endpoints of the runtime"
                    + " processes {}, largest working set of those processes {} MB", arguments, seconds, remote,
                    memory / 1024);
        }
    }

    // ------------------------------------------------------------------

    /** A probe UI that keeps its browsers until it is stopped. */
    private static final class Holder {

        final Process process;
        final List<String> lines = Collections.synchronizedList(new ArrayList<>());
        String okLine;

        private Holder(Process process) {
            this.process = process;
        }

        static Holder start(Path data, String arguments, int browsers, int seconds, boolean serve) throws Exception {
            String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe"
                    : "java";
            List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                    "-Xmx512m", "-Dfile.encoding=UTF-8", WebViewProbe.class.getName(), "--data", data.toString(),
                    "--args", arguments, "--swtlib", swtLibrary().toString(), "--browsers", Integer.toString(browsers),
                    "--hold", "--seconds", Integer.toString(seconds)));
            if (serve) {
                command.add("--serve");
            }
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
            Holder holder = new Holder(ChildClassPath.start(builder));
            Thread reader = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(
                        new InputStreamReader(holder.process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        holder.lines.add(line);
                    }
                } catch (IOException e) {
                    // the probe ended
                }
            }, "WebViewProbe output");
            reader.setDaemon(true);
            reader.start();
            long deadline = System.nanoTime() + READY_TIMEOUT_MS * 1_000_000;
            while (System.nanoTime() < deadline) {
                synchronized (holder.lines) {
                    if (holder.lines.contains("PROBE READY")) {
                        holder.okLine = holder.lines.stream().filter(l -> l.startsWith("PROBE OK")).findFirst()
                                .orElse("?");
                        return holder;
                    }
                    if (holder.lines.stream().anyMatch(l -> l.startsWith("PROBE FAIL"))) {
                        break;
                    }
                }
                if (!holder.process.isAlive()) {
                    break;
                }
                Thread.sleep(200);
            }
            List<String> seen = new ArrayList<>(holder.lines);
            holder.stop();
            throw new AssertionError("the first probe UI did not show its page: " + seen);
        }

        void stop() throws InterruptedException {
            try (OutputStream in = process.getOutputStream()) {
                in.write('\n');
            } catch (IOException e) {
                // already gone
            }
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(30, TimeUnit.SECONDS);
            }
        }
    }

    private static String probeLine(List<String> output) {
        return output.stream().filter(l -> l.startsWith("PROBE ")).collect(Collectors.joining(" | "));
    }

    private static Path folder(String prefix) throws IOException {
        Path base = Path.of("target").toAbsolutePath().normalize();
        return Files.createDirectories(base.resolve(prefix + '-' + System.nanoTime()));
    }

    private static Path swtLibrary() throws IOException {
        return Files.createDirectories(Path.of("target", "probe-swtlib").toAbsolutePath().normalize());
    }

    /** The processes of the WebView2 runtime of a probe: its descendants. */
    private static Set<Long> runtimePids(Process probe) {
        return probe.descendants().map(ProcessHandle::pid).collect(Collectors.toSet());
    }

    /** The remote TCP endpoints (not loopback) of {@code pids}, from {@code netstat -ano}. */
    private static Set<String> remoteEndpoints(Set<Long> pids) throws IOException, InterruptedException {
        Set<String> remote = new TreeSet<>();
        if (pids.isEmpty()) {
            return remote;
        }
        for (String line : run("netstat", "-ano", "-p", "TCP")) {
            remote.addAll(endpoint(line, pids));
        }
        for (String line : run("netstat", "-ano", "-p", "TCPv6")) {
            remote.addAll(endpoint(line, pids));
        }
        return remote;
    }

    private static Set<String> endpoint(String line, Set<Long> pids) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5 || !parts[0].startsWith("TCP")) {
            return Set.of();
        }
        long pid;
        try {
            pid = Long.parseLong(parts[parts.length - 1]);
        } catch (NumberFormatException e) {
            return Set.of();
        }
        String foreign = parts[2];
        if (!pids.contains(pid) || foreign.startsWith("127.") || foreign.startsWith("[::1]")
                || foreign.startsWith("0.0.0.0") || foreign.startsWith("[::]") || foreign.startsWith("*")) {
            return Set.of();
        }
        return Set.of(foreign + ' ' + parts[3]);
    }

    /** The largest working set (KB) of {@code pids}, from {@code tasklist}. */
    private static long workingSetKb(Set<Long> pids) throws IOException, InterruptedException {
        long total = 0;
        for (String line : run("tasklist", "/FO", "CSV", "/NH")) {
            String[] cells = line.split("\",\"");
            if (cells.length < 5) {
                continue;
            }
            try {
                long pid = Long.parseLong(cells[1].replace("\"", "").trim());
                if (pids.contains(pid)) {
                    total += Long.parseLong(cells[4].replaceAll("[^0-9]", ""));
                }
            } catch (NumberFormatException e) {
                // a header or an odd line
            }
        }
        return total;
    }

    private static List<String> run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        List<String> lines = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(process.getInputStream(), java.nio.charset.Charset.defaultCharset()))) {
            String line;
            while ((line = in.readLine()) != null) {
                lines.add(line);
            }
        }
        process.waitFor(30, TimeUnit.SECONDS);
        return lines;
    }
}
