package iped.rcp.viewers.office;

import org.eclipse.swt.SWT;

/**
 * Whether the window of LibreOffice can be embedded in the composite of the
 * Office viewer (task T095, step 3/4; decision "DS-02 (Wayland)" (a) of the
 * user, 2026-12-08; divergence DV-83): on Windows, by the HWND of the
 * composite; on Linux, only with GDK on X11 (or XWayland) and with the X11
 * socket of the composite, {@code Composite.embeddedHandle} ≠ 0. SWT 3.126 for
 * GTK writes {@value #GDK_BACKEND_PROPERTY}{@code =x11} when GDK runs on X11
 * ({@code OS.java:680-683}), and in a native Wayland session
 * {@link SWT#EMBEDDED} creates no socket ({@code Composite.java:393-411}): there
 * the viewer shows the degraded notice with the remedy ({@code GDK_BACKEND=x11})
 * and "Open externally", and starts no office.
 *
 * <p>
 * Pure: the platform and the backend are given (the tests simulate them);
 * {@link #current()} reads them from SWT and from the system property.
 *
 * @param platform   the SWT platform ({@code win32}, {@code gtk},
 *                   {@code cocoa})
 * @param gdkBackend the value of {@value #GDK_BACKEND_PROPERTY}, {@code null}
 *                   when SWT did not write it
 */
public record OfficeEmbedding(String platform, String gdkBackend) {

    /** The system property where SWT for GTK writes the backend of GDK ({@code x11} or {@code wayland}). */
    public static final String GDK_BACKEND_PROPERTY = "org.eclipse.swt.internal.gdk.backend"; //$NON-NLS-1$

    /** The value of {@value #GDK_BACKEND_PROPERTY} on X11 (and on XWayland). */
    public static final String X11 = "x11"; //$NON-NLS-1$

    /** The SWT platform of GTK. */
    static final String GTK = "gtk"; //$NON-NLS-1$

    /** The embedding of this process: the platform of SWT and the backend SWT wrote. */
    public static OfficeEmbedding current() {
        return new OfficeEmbedding(SWT.getPlatform(), System.getProperty(GDK_BACKEND_PROPERTY));
    }

    /**
     * Whether a window of another process can be embedded on this platform at
     * all: on GTK only with GDK on X11 (in a native Wayland session, or when SWT
     * wrote no backend, never); on any other platform, yes. The viewer decides
     * it once, when it is created: degraded, it starts no office.
     */
    public boolean supportsEmbedding() {
        return !GTK.equals(platform) || X11.equals(gdkBackend);
    }

    /**
     * Whether the window of the office can be embedded under the native window
     * {@code handle} of the composite of the viewer: never without a handle (on
     * GTK the X11 socket exists once the composite is realized), and only where
     * {@link #supportsEmbedding()}.
     */
    public boolean canEmbed(long handle) {
        return handle != 0 && supportsEmbedding();
    }
}
