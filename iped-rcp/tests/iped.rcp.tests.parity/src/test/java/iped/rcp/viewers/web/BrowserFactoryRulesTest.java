package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.SWTException;
import org.junit.jupiter.api.Test;

/**
 * T128 (1/2; research R15.1; user decision DS-03 (a) of 2026-12-08) — the
 * rules of {@link BrowserFactory} that need no display: the engine asked for
 * on each platform ({@code SWT.EDGE} on Windows, where the default of SWT
 * 3.126 is Internet Explorer; {@code SWT.NONE}, WebKitGTK, on Linux) and the
 * engines a web viewer accepts ({@code edge} on Windows, {@code webkit}
 * elsewhere): Internet Explorer, or no engine, gives the degraded viewer. The
 * creation itself, the degraded viewer and the engine at work are the SWTBot
 * {@code WebContentSafetyTest}.
 *
 * <p>
 * T262 (inventory VW-10): the refusal of a data folder another UI uses with
 * other options is the {@link SWTError} the {@code Edge} of SWT 3.126 throws
 * for the HRESULT 0x8007139F ({@code Edge.error}, made here by
 * {@link SWT#error(int, Throwable, String)} as SWT makes it), and only it: its
 * notice is {@code RcpWeb.DataFolderInUse}; every other failure keeps
 * {@code RcpWeb.RuntimeMissing}. The refusal by a real WebView2 is the parity
 * {@code WebViewSharingTest}.
 */
class BrowserFactoryRulesTest {

    @Test
    void eachPlatformAsksForItsEngine() {
        assertEquals(SWT.EDGE, BrowserFactory.engineStyle("win32"));
        assertEquals(SWT.NONE, BrowserFactory.engineStyle("gtk"));
        assertEquals(SWT.NONE, BrowserFactory.engineStyle("cocoa"));
    }

    @Test
    void onlyEdgeOnWindowsAndWebKitElsewhereAreAccepted() {
        assertTrue(BrowserFactory.isSupported("edge", "win32"));
        assertFalse(BrowserFactory.isSupported("ie", "win32"), "the silent fallback of SWT degrades");
        assertFalse(BrowserFactory.isSupported("webkit", "win32"));
        assertFalse(BrowserFactory.isSupported(null, "win32"));
        assertTrue(BrowserFactory.isSupported("webkit", "gtk"));
        assertFalse(BrowserFactory.isSupported("edge", "gtk"));
        assertTrue(BrowserFactory.isSupported("webkit", "cocoa"));
        assertFalse(BrowserFactory.isSupported("", "gtk"));
    }

    @Test
    void onlyTheRefusalOfADataFolderInUseWithOtherOptionsHasTheNoticeOfTheDataFolder() {
        // the error of the Edge of SWT 3.126 for an HRESULT it got (Edge.java:195-196)
        SWTError refused = edgeError(0x8007139F);
        assertEquals("No more handles [0x8007139f]", refused.getMessage(), "the form of SWT 3.126");
        assertTrue(BrowserFactory.isDataFolderInUseWithOtherOptions(refused));
        assertEquals(WebSurface.DATA_FOLDER_NOTICE_KEY, WebSurface.noticeKeyFor(refused));
        assertEquals("RcpWeb.DataFolderInUse", WebSurface.DATA_FOLDER_NOTICE_KEY);

        // the missing runtime (Edge.java:347), another HRESULT, the test hook
        SWTError missing = assertThrows(SWTError.class,
                () -> SWT.error(SWT.ERROR_NOT_IMPLEMENTED, null, " [WebView2 runtime not found]"));
        SWTError denied = edgeError(0x80070005);
        SWTError forced = new SWTError(SWT.ERROR_NOT_IMPLEMENTED,
                " [web engine disabled by -D" + BrowserFactory.FORCE_FAILURE_PROP + "]");
        SWTError otherCode = new SWTError(SWT.ERROR_NOT_IMPLEMENTED, "No more handles [0x8007139f]");
        SWTException exception = new SWTException(SWT.ERROR_NO_HANDLES, "No more handles [0x8007139f]");
        for (Throwable other : new Throwable[] { missing, denied, forced, otherCode, exception,
                new UnsatisfiedLinkError("no swt-win32"), new IOException("The local content delivery could not start"),
                null }) {
            assertFalse(BrowserFactory.isDataFolderInUseWithOtherOptions(other), String.valueOf(other));
            assertEquals(WebSurface.NOTICE_KEY, WebSurface.noticeKeyFor(other), String.valueOf(other));
        }
        assertEquals("RcpWeb.RuntimeMissing", WebSurface.NOTICE_KEY);
    }

    /** The {@link SWTError} that the {@code Edge} of SWT 3.126 throws for {@code hresult} ({@code Edge.error}). */
    private static SWTError edgeError(int hresult) {
        return assertThrows(SWTError.class,
                () -> SWT.error(SWT.ERROR_NO_HANDLES, null, String.format(" [0x%08x]", hresult)));
    }
}
