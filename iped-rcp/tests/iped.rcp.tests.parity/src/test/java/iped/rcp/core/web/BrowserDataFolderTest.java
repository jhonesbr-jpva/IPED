package iped.rcp.core.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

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
 * and the SWTBot {@code WebContentSafetyTest}). Since task T137 (b) (user
 * decision of 2026-12-16, option (b) of the row "T137 (rede do modo Google)")
 * the bypass list of the dead proxy also names the hosts of the Google Maps
 * JavaScript API and of its tiles, the decided list (a golden here), one rule
 * of https on port 443 each, after the loopback rules. The system properties
 * of this JVM are put back after each test.
 */
class BrowserDataFolderTest {

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT)
            .startsWith("windows");

    /**
     * The hosts of Google Maps the user decided on 2026-12-16 (the list of the
     * upstream map: maps and fonts of googleapis.com and gstatic.com; khm,
     * khms, mt and mts, with optional digits, of google.com and
     * googleapis.com), as the bypass list names them: no digit or one digit.
     * Written out on its own: changing the list changes the fixed arguments of
     * every UI (task T262).
     */
    private static final List<String> DECIDED_HOSTS = List.of(
            "maps.googleapis.com", "fonts.googleapis.com", "maps.gstatic.com", "fonts.gstatic.com",
            "khm.google.com", "khm0.google.com", "khm1.google.com", "khm2.google.com",
            "khm3.google.com", "khm4.google.com", "khm5.google.com", "khm6.google.com",
            "khm7.google.com", "khm8.google.com", "khm9.google.com", "khms.google.com",
            "khms0.google.com", "khms1.google.com", "khms2.google.com", "khms3.google.com",
            "khms4.google.com", "khms5.google.com", "khms6.google.com", "khms7.google.com",
            "khms8.google.com", "khms9.google.com", "mt.google.com", "mt0.google.com",
            "mt1.google.com", "mt2.google.com", "mt3.google.com", "mt4.google.com",
            "mt5.google.com", "mt6.google.com", "mt7.google.com", "mt8.google.com",
            "mt9.google.com", "mts.google.com", "mts0.google.com", "mts1.google.com",
            "mts2.google.com", "mts3.google.com", "mts4.google.com", "mts5.google.com",
            "mts6.google.com", "mts7.google.com", "mts8.google.com", "mts9.google.com",
            "khm.googleapis.com", "khm0.googleapis.com", "khm1.googleapis.com", "khm2.googleapis.com",
            "khm3.googleapis.com", "khm4.googleapis.com", "khm5.googleapis.com", "khm6.googleapis.com",
            "khm7.googleapis.com", "khm8.googleapis.com", "khm9.googleapis.com", "khms.googleapis.com",
            "khms0.googleapis.com", "khms1.googleapis.com", "khms2.googleapis.com", "khms3.googleapis.com",
            "khms4.googleapis.com", "khms5.googleapis.com", "khms6.googleapis.com", "khms7.googleapis.com",
            "khms8.googleapis.com", "khms9.googleapis.com", "mt.googleapis.com", "mt0.googleapis.com",
            "mt1.googleapis.com", "mt2.googleapis.com", "mt3.googleapis.com", "mt4.googleapis.com",
            "mt5.googleapis.com", "mt6.googleapis.com", "mt7.googleapis.com", "mt8.googleapis.com",
            "mt9.googleapis.com", "mts.googleapis.com", "mts0.googleapis.com", "mts1.googleapis.com",
            "mts2.googleapis.com", "mts3.googleapis.com", "mts4.googleapis.com", "mts5.googleapis.com",
            "mts6.googleapis.com", "mts7.googleapis.com", "mts8.googleapis.com", "mts9.googleapis.com");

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
        assertTrue(BrowserDataFolder.PROXY_BYPASS_LIST.startsWith("<-loopback>;127.0.0.1;"),
                "the implicit bypass of loopback and link-local taken away, then 127.0.0.1 direct (the later rule wins): "
                        + BrowserDataFolder.PROXY_BYPASS_LIST);
        assertEquals("--proxy-server=http://127.0.0.1:0 --proxy-bypass-list=" + BrowserDataFolder.PROXY_BYPASS_LIST,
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
    void theBypassListNamesTheDecidedHostsOfGoogleMapsInRulesOfHttpsOnly() {
        assertEquals(DECIDED_HOSTS, BrowserDataFolder.GOOGLE_MAPS_HOSTS, "the hosts the user decided on 2026-12-16");
        assertEquals(DECIDED_HOSTS.size(), new HashSet<>(DECIDED_HOSTS).size(), "each host once");
        Pattern decided = Pattern.compile("(maps|fonts)\\.(googleapis|gstatic)\\.com"
                + "|(khm|khms|mt|mts)[0-9]?\\.(google|googleapis)\\.com");
        for (String host : BrowserDataFolder.GOOGLE_MAPS_HOSTS) {
            assertTrue(decided.matcher(host).matches(), "a plain name of the decided list: " + host);
        }
        String[] rules = BrowserDataFolder.PROXY_BYPASS_LIST.split(";");
        assertEquals(2 + DECIDED_HOSTS.size(), rules.length, BrowserDataFolder.PROXY_BYPASS_LIST);
        assertEquals("<-loopback>", rules[0], "the implicit bypass of the loopback taken away first");
        assertEquals("127.0.0.1", rules[1], "then the local delivery, direct");
        for (int i = 0; i < DECIDED_HOSTS.size(); i++) {
            assertEquals("https://" + DECIDED_HOSTS.get(i) + ":443", rules[2 + i],
                    "after the loopback rules, one rule of https on port 443 for each host, without a wildcard");
        }
        assertFalse(BrowserDataFolder.PROXY_BYPASS_LIST.contains("*"), "no wildcard: * matches dots too");
        assertFalse(BrowserDataFolder.PROXY_BYPASS_LIST.contains("?"), "no wildcard: ? matches any character");
        for (String other : List.of("storage.googleapis.com", "www.google.com", "maps.google.com", "mtalk.google.com",
                "www.gstatic.com", "ssl.gstatic.com", "fonts.google.com", "mt0.gstatic.com", "khm10.google.com",
                "lh3.ggpht.com", "google.com", "googleapis.com", "gstatic.com")) {
            assertFalse(BrowserDataFolder.GOOGLE_MAPS_HOSTS.contains(other), "not a decided host: " + other);
        }
        assertTrue(BrowserDataFolder.EDGE_ARGS.endsWith(" --proxy-bypass-list=" + BrowserDataFolder.PROXY_BYPASS_LIST),
                "the bypass list closes the fixed arguments");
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
