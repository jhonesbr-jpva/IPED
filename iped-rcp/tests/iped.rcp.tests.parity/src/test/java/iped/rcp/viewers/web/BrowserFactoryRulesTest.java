package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.swt.SWT;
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
}
