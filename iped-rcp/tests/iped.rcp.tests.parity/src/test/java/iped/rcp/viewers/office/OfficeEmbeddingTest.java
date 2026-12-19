package iped.rcp.viewers.office;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.swt.SWT;
import org.junit.jupiter.api.Test;

/**
 * Task T095, step 3/4: the Wayland branch of the Office viewer
 * ({@link OfficeEmbedding}; decision "DS-02 (Wayland)" (a) of the user,
 * 2026-12-08; divergence DV-83), with the backend of GDK simulated: the window
 * of the office is embedded only on Windows, or on GTK with GDK on X11 (the
 * {@value OfficeEmbedding#GDK_BACKEND_PROPERTY} SWT writes) and with the X11
 * socket of the composite; anywhere else the viewer is degraded. The real
 * X11, XWayland and Wayland legs belong to the Linux phase (task T154).
 */
class OfficeEmbeddingTest {

    private static final long HANDLE = 0x1234L;

    @Test
    void onGtkTheOfficeEmbedsOnlyWithGdkOnX11AndASocket() {
        OfficeEmbedding x11 = new OfficeEmbedding("gtk", "x11"); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue(x11.supportsEmbedding());
        assertTrue(x11.canEmbed(HANDLE));
        assertFalse(x11.canEmbed(0), "no X11 socket (the composite not realized yet): no embedding"); //$NON-NLS-1$

        OfficeEmbedding wayland = new OfficeEmbedding("gtk", "wayland"); //$NON-NLS-1$ //$NON-NLS-2$
        assertFalse(wayland.supportsEmbedding(), "a native Wayland session degrades"); //$NON-NLS-1$
        assertFalse(wayland.canEmbed(HANDLE));
        assertFalse(wayland.canEmbed(0));

        OfficeEmbedding unknown = new OfficeEmbedding("gtk", null); //$NON-NLS-1$
        assertFalse(unknown.supportsEmbedding(), "no backend written by SWT: not X11, degraded"); //$NON-NLS-1$
        assertFalse(new OfficeEmbedding("gtk", "X11").supportsEmbedding(), "the value of SWT, exactly"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @Test
    void onWindowsTheOfficeEmbedsUnderTheHwndWhateverTheProperty() {
        for (String backend : new String[] { null, "x11", "wayland" }) { //$NON-NLS-1$ //$NON-NLS-2$
            OfficeEmbedding windows = new OfficeEmbedding("win32", backend); //$NON-NLS-1$
            assertTrue(windows.supportsEmbedding(), String.valueOf(backend));
            assertTrue(windows.canEmbed(HANDLE), String.valueOf(backend));
            assertFalse(windows.canEmbed(0), "no HWND, no embedding"); //$NON-NLS-1$
        }
    }

    @Test
    void theEmbeddingOfTheProcessReadsThePlatformAndTheSimulatedProperty() {
        String saved = System.getProperty(OfficeEmbedding.GDK_BACKEND_PROPERTY);
        try {
            System.setProperty(OfficeEmbedding.GDK_BACKEND_PROPERTY, "wayland"); //$NON-NLS-1$
            OfficeEmbedding current = OfficeEmbedding.current();
            assertEquals(SWT.getPlatform(), current.platform());
            assertEquals("wayland", current.gdkBackend()); //$NON-NLS-1$
            // the decision follows the platform: on GTK this session would degrade, on Windows it embeds
            assertEquals(!"gtk".equals(SWT.getPlatform()), current.supportsEmbedding()); //$NON-NLS-1$
            System.setProperty(OfficeEmbedding.GDK_BACKEND_PROPERTY, OfficeEmbedding.X11);
            assertTrue(OfficeEmbedding.current().supportsEmbedding());
        } finally {
            if (saved == null) {
                System.clearProperty(OfficeEmbedding.GDK_BACKEND_PROPERTY);
            } else {
                System.setProperty(OfficeEmbedding.GDK_BACKEND_PROPERTY, saved);
            }
        }
    }
}
