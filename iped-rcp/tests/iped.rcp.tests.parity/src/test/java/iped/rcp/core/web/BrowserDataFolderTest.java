package iped.rcp.core.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
 * {@code BrowserDataCleanupTest}). The system properties of this JVM are put
 * back after each test.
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
    void argumentsGivenOnTheCommandLineAreKept() {
        System.setProperty(BrowserDataFolder.EDGE_ARGS_PROP, "--host-resolver-rules=\"MAP * ~NOTFOUND\"");
        BrowserDataFolder.configure();
        assertEquals("--host-resolver-rules=\"MAP * ~NOTFOUND\"", System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP));
    }

    @Test
    void theFolderAndItsLockAreTakenBeforeTheFirstBrowser() {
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
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
