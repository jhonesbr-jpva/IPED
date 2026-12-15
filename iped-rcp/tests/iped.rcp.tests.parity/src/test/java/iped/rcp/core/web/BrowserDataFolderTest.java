package iped.rcp.core.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * T128 (1/2; user decision DS-06(d) of 2026-12-08) — the data folder of the
 * web engine of the SWT {@code Browser}: {@code <user.home>/.iped/webview},
 * replaced by {@code -Diped.rcp.webview.dir} (the test harness), set as
 * {@code org.eclipse.swt.browser.EdgeDataDir} on Windows only, never over a
 * value given on the command line, and made only when the first
 * {@code Browser} is created; with it, on Windows, the fixed arguments of the
 * WebView2 browser process ({@code org.eclipse.swt.browser.EdgeArgs}, T128
 * 2/2), never over arguments given on the command line. Since task T208 the
 * first {@code Browser} also takes the shared lock of the folder
 * ({@code .lock}), released after each test (in a UI it stays until the
 * process ends; the cleanup and the helper process are
 * {@code BrowserDataCleanupTest}). Since task T128 (c) the fixed arguments end
 * with the dead proxy ({@link BrowserDataFolder#DEAD_PROXY_ARGS}), which also
 * follows arguments given on the command line, the switches that would undo it
 * are reported, and the first {@code Browser} writes the profile preference
 * that keeps WebRTC off UDP (the WebView2 legs are {@code WebViewDeadProxyTest}
 * and the SWTBot {@code WebContentSafetyTest}). The system properties of this
 * JVM are put back after each test.
 */
class BrowserDataFolderTest {

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT)
            .startsWith("windows");

    @TempDir
    Path folder;

    private String savedOverride;
    private String savedEdge;
    private String savedArgs;

    @BeforeEach
    void saveTheProperties() {
        savedOverride = System.getProperty(BrowserDataFolder.FOLDER_PROP);
        savedEdge = System.getProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP);
        savedArgs = System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP);
        System.clearProperty(BrowserDataFolder.FOLDER_PROP);
        System.clearProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP);
        System.clearProperty(BrowserDataFolder.EDGE_ARGS_PROP);
    }

    @AfterEach
    void restoreTheProperties() {
        // the lock file is open in this JVM: released, the temporary folder can go
        BrowserDataFolder.releaseSharedLock();
        restore(BrowserDataFolder.FOLDER_PROP, savedOverride);
        restore(BrowserDataFolder.EDGE_DATA_DIR_PROP, savedEdge);
        restore(BrowserDataFolder.EDGE_ARGS_PROP, savedArgs);
    }

    @Test
    void theFolderIsWebviewInTheIpedFolderOfTheUserUnlessTheHarnessMovesIt() {
        Path expected = Path.of(System.getProperty("user.home"), ".iped", "webview").toAbsolutePath().normalize();
        assertEquals(expected, BrowserDataFolder.defaultFolder());
        assertEquals(expected, BrowserDataFolder.folder());

        Path moved = folder.resolve("target").resolve("webview");
        System.setProperty(BrowserDataFolder.FOLDER_PROP, moved.toString());
        assertEquals(moved.toAbsolutePath().normalize(), BrowserDataFolder.defaultFolder());
        assertEquals(moved.toAbsolutePath().normalize(), BrowserDataFolder.folder());

        System.setProperty(BrowserDataFolder.FOLDER_PROP, " ");
        assertEquals(expected, BrowserDataFolder.defaultFolder(), "a blank override is no override");
    }

    @Test
    void configureSetsTheEdgeDataFolderOnWindowsOnlyAndMakesNoFolder() {
        Path moved = folder.resolve("webview");
        System.setProperty(BrowserDataFolder.FOLDER_PROP, moved.toString());
        BrowserDataFolder.configure();
        if (WINDOWS) {
            assertEquals(moved.toAbsolutePath().normalize().toString(),
                    System.getProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP));
            assertEquals(moved.toAbsolutePath().normalize(), BrowserDataFolder.folder());
        } else {
            assertNull(System.getProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP),
                    "WebKitGTK keeps the default XDG folders: nothing to set");
        }
        assertFalse(Files.exists(moved), "configure does no I/O");
        BrowserDataFolder.configure();
        if (WINDOWS) {
            assertEquals(moved.toAbsolutePath().normalize().toString(),
                    System.getProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP), "idempotent");
        }
    }

    @Test
    void aFolderGivenOnTheCommandLineIsKept() {
        Path explicit = folder.resolve("explicit");
        System.setProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP, explicit.toString());
        System.setProperty(BrowserDataFolder.FOLDER_PROP, folder.resolve("moved").toString());
        BrowserDataFolder.configure();
        assertEquals(explicit.toString(), System.getProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP));
        if (WINDOWS) {
            assertEquals(explicit.toAbsolutePath().normalize(), BrowserDataFolder.folder(),
                    "the folder in force is the one WebView2 gets");
        }
    }

    @Test
    void configureGivesTheFixedArgumentsOfTheBrowserProcessOnWindowsOnly() {
        BrowserDataFolder.configure();
        if (WINDOWS) {
            assertEquals(BrowserDataFolder.EDGE_ARGS, System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP));
            assertTrue(BrowserDataFolder.EDGE_ARGS.contains("--disable-features=msSmartScreenProtection"),
                    "no SmartScreen check of the URLs of the pages");
            assertTrue(BrowserDataFolder.EDGE_ARGS.contains("--disable-background-networking"));
            assertTrue(BrowserDataFolder.EDGE_ARGS.contains("--disable-component-update"));
            assertTrue(BrowserDataFolder.EDGE_ARGS.endsWith(" " + BrowserDataFolder.DEAD_PROXY_ARGS),
                    "the dead proxy closes the fixed arguments (T128 (c))");
        } else {
            assertNull(System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP), "no WebView2 outside Windows");
        }
        BrowserDataFolder.configure();
        if (WINDOWS) {
            assertEquals(BrowserDataFolder.EDGE_ARGS, System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP),
                    "idempotent");
        }
    }

    @Test
    void argumentsGivenOnTheCommandLineAreKeptWithTheDeadProxyAfterThem() {
        String given = "--host-resolver-rules=\"MAP * ~NOTFOUND\"";
        System.setProperty(BrowserDataFolder.EDGE_ARGS_PROP, given);
        BrowserDataFolder.configure();
        if (WINDOWS) {
            assertEquals(given + " " + BrowserDataFolder.DEAD_PROXY_ARGS,
                    System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP),
                    "the browser process of a UI never goes without the dead proxy (T128 (c))");
            BrowserDataFolder.configure();
            assertEquals(given + " " + BrowserDataFolder.DEAD_PROXY_ARGS,
                    System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP), "idempotent");
        } else {
            assertEquals(given, System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP), "no WebView2 outside Windows");
        }
    }

    @Test
    void theDeadProxyIsAProxyOnPortZeroOfTheLoopbackWithTheDeliveryDirect() {
        assertEquals("http://127.0.0.1:0", BrowserDataFolder.DEAD_PROXY_SERVER,
                "nothing can listen on port 0: a proxied request fails at once");
        assertEquals("<-loopback>;127.0.0.1", BrowserDataFolder.PROXY_BYPASS_LIST,
                "the implicit bypass of loopback and link-local taken away, then 127.0.0.1 direct (the later rule wins)");
        assertEquals("--proxy-server=http://127.0.0.1:0 --proxy-bypass-list=<-loopback>;127.0.0.1",
                BrowserDataFolder.DEAD_PROXY_ARGS);
        assertFalse(BrowserDataFolder.EDGE_ARGS.contains("direct://"), "no direct fallback");
        assertEquals(List.of("proxy-server", "proxy-bypass-list"), BrowserDataFolder.proxySwitches(BrowserDataFolder.EDGE_ARGS),
                "no switch of the fixed arguments undoes the dead proxy");
        assertEquals(List.of(), BrowserDataFolder.proxyOverrides(BrowserDataFolder.EDGE_ARGS, null));

        assertEquals(BrowserDataFolder.DEAD_PROXY_ARGS, BrowserDataFolder.withDeadProxy(""));
        assertEquals("--a " + BrowserDataFolder.DEAD_PROXY_ARGS, BrowserDataFolder.withDeadProxy(" --a "));
        assertEquals(BrowserDataFolder.EDGE_ARGS, BrowserDataFolder.withDeadProxy(BrowserDataFolder.EDGE_ARGS));
        assertEquals("--a", BrowserDataFolder.withoutDeadProxy("--a " + BrowserDataFolder.DEAD_PROXY_ARGS));
    }

    @Test
    void theSwitchesThatUndoTheDeadProxyAreReported() {
        assertEquals(List.of("no-proxy-server", "proxy-pac-url", "proxy-auto-detect", "proxy-server"),
                BrowserDataFolder.proxySwitches("--no-proxy-server /proxy-pac-url=file:///x.pac -PROXY-AUTO-DETECT"
                        + " \"--proxy-server=http://h:1\" --proxy-servers --disable-gpu proxy-server"),
                "the prefixes, the case and the quotes of a command line of Chromium on Windows");
        List<String> fromTheCommandLine = BrowserDataFolder
                .proxyOverrides("--no-proxy-server --proxy-server=http://h:1 --proxy-bypass-list=*", null);
        assertEquals(1, fromTheCommandLine.size(), "a --proxy-server before the dead proxy is overridden by it: "
                + fromTheCommandLine);
        assertTrue(fromTheCommandLine.get(0).endsWith("--no-proxy-server"), fromTheCommandLine.toString());
        List<String> fromTheEnvironment = BrowserDataFolder.proxyOverrides(null, "--proxy-server=http://h:1");
        assertEquals(1, fromTheEnvironment.size(), "the runtime appends the variable after the dead proxy");
        assertTrue(fromTheEnvironment.get(0).contains("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"), fromTheEnvironment.toString());
        assertEquals(List.of(), BrowserDataFolder.proxyOverrides(" ", "--disable-gpu"));
    }

    @Test
    void theProfilePreferenceKeepsWebRtcOffUdpAndTheOtherPreferencesAsTheyAre() throws Exception {
        Path preferences = folder.resolve("EBWebView").resolve("Default").resolve("Preferences");
        assertTrue(BrowserDataFolder.keepWebRtcOffUdp(folder), "a profile without preferences gets the file");
        JsonObject made = JsonParser.parseString(Files.readString(preferences, StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("disable_non_proxied_udp", made.getAsJsonObject("webrtc").get("ip_handling_policy").getAsString());

        String engine = "{\"browser\":{\"window_placement\":{\"top\":10}},\"profile\":{\"name\":\"Pessoa 1 \u00e7\"},"
                + "\"account_tracker_service_last_update\":\"13410000000000000\",\"big\":13410000000000000123,"
                + "\"webrtc\":{\"udp_port_range\":\"0-0\"}}";
        Files.writeString(preferences, engine, StandardCharsets.UTF_8);
        assertTrue(BrowserDataFolder.keepWebRtcOffUdp(folder));
        String merged = Files.readString(preferences, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(merged).getAsJsonObject();
        assertEquals("disable_non_proxied_udp", root.getAsJsonObject("webrtc").get("ip_handling_policy").getAsString());
        assertEquals("0-0", root.getAsJsonObject("webrtc").get("udp_port_range").getAsString(), "the engine's own key stays");
        assertEquals(10, root.getAsJsonObject("browser").getAsJsonObject("window_placement").get("top").getAsInt());
        assertEquals("Pessoa 1 \u00e7", root.getAsJsonObject("profile").get("name").getAsString());
        assertTrue(merged.contains("13410000000000000123"), "a number keeps its digits: " + merged);
        try (var files = Files.list(preferences.getParent())) {
            assertEquals(List.of(preferences), files.toList(), "no temporary file is left");
        }

        long written = Files.getLastModifiedTime(preferences).toMillis();
        Thread.sleep(20);
        assertTrue(BrowserDataFolder.keepWebRtcOffUdp(folder));
        assertEquals(merged, Files.readString(preferences, StandardCharsets.UTF_8), "a profile that has it is left");
        assertEquals(written, Files.getLastModifiedTime(preferences).toMillis(), "and not written again");

        Files.writeString(preferences, "{not json", StandardCharsets.UTF_8);
        assertFalse(BrowserDataFolder.keepWebRtcOffUdp(folder), "an unreadable file is reported");
        assertEquals("{not json", Files.readString(preferences, StandardCharsets.UTF_8), "and left alone");
    }

    @Test
    void theFolderAndItsLockAreTakenBeforeTheFirstBrowser() throws Exception {
        Path moved = folder.resolve("a").resolve("webview");
        System.setProperty(BrowserDataFolder.FOLDER_PROP, moved.toString());
        BrowserDataFolder.configure();
        assertFalse(BrowserDataFolder.holdsSharedLock(), "no lock before the first Browser");
        BrowserDataFolder.ensureExists();
        assertTrue(Files.isDirectory(moved), "made on Windows, and elsewhere as the folder of the lock file (T208)");
        assertTrue(BrowserDataFolder.holdsSharedLock(), "the first Browser takes the shared lock of the folder (T208)");
        assertEquals(moved.toAbsolutePath().normalize().resolve(BrowserDataFolder.LOCK_FILE),
                BrowserDataFolder.lockFile().toAbsolutePath().normalize());
        assertTrue(Files.isRegularFile(moved.resolve(BrowserDataFolder.LOCK_FILE)), "the lock file is in the folder");
        BrowserDataFolder.ensureExists();
        assertTrue(Files.isDirectory(moved), "making it again changes nothing");
        assertTrue(BrowserDataFolder.holdsSharedLock(), "the lock stays taken");
        assertTrue(BrowserDataFolder.EDGE_PROFILE_FOLDER.equals("EBWebView"));
        Path preferences = moved.resolve("EBWebView").resolve("Default").resolve("Preferences");
        if (WINDOWS) {
            assertTrue(Files.readString(preferences, StandardCharsets.UTF_8)
                    .contains("\"ip_handling_policy\":\"disable_non_proxied_udp\""),
                    "the first Browser has the profile preference that keeps WebRTC off UDP (T128 (c))");
        } else {
            assertFalse(Files.exists(preferences), "WebKitGTK keeps its own folders");
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
