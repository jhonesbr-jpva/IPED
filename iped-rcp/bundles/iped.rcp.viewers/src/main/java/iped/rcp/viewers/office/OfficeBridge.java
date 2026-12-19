package iped.rcp.viewers.office;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/**
 * The UNO side of the Office viewer (task T095, decision DS-02 (a) of the user,
 * 2026-12-08; spike S3, research R15.11), seen from the bundle without any UNO
 * type: the implementation ({@code iped.rcp.viewers.office.uno.UnoOfficeBridge})
 * is defined by the child-first {@link UnoClassLoader}, over the UNO runtime jar
 * of the wrapper and the {@code unoinfo java} entries of the installation, so
 * the native {@code jpipe} library of the {@code pipe} connector is found beside
 * the jars of a {@link java.net.URLClassLoader}, as on the flat class path of the
 * legacy UI. This interface, {@link OfficeFrame} and {@link OfficeDocumentState}
 * come from the bundle class loader on both sides.
 *
 * <p>
 * <b>Threads</b>: every method is a UNO call and must never run on the UI
 * thread. On Windows the window that {@code soffice} creates as a child of an
 * SWT control sends synchronous messages to the thread that owns the parent,
 * which is the UI thread (research R15.9): a UI thread waiting for a UNO call
 * would deadlock with it.
 */
public interface OfficeBridge {

    /**
     * Connects to the office that accepts {@code pipe,name=<pipeName>;urp;},
     * trying again until it accepts, the process ends or the time runs out.
     *
     * @param pipeName      the name given to {@code --accept}
     * @param timeoutMillis how long to try
     * @param processAlive  whether the office process still runs
     * @throws IOException          when the office does not accept in time or
     *                              ends first
     * @throws InterruptedException when the calling thread is interrupted
     */
    void connect(String pipeName, long timeoutMillis, BooleanSupplier processAlive)
            throws IOException, InterruptedException;

    /** Whether the bridge is connected and was not disposed. */
    boolean isConnected();

    /**
     * Has {@code listener} run once when the bridge goes: the office process
     * ended or the connection broke (the UNO {@code disposing} of the bridge),
     * or {@link #dispose()} was called. Runs on a UNO thread.
     */
    void addDisposeListener(Runnable listener);

    /**
     * Creates an office frame whose container window is a child of the native
     * window {@code parentWindow}: {@code XSystemChildFactory.createSystemChild},
     * then {@code Frame.initialize}, {@code setCreator} and
     * {@code Desktop.getFrames().append}, as the {@code LocalOfficeConnection}
     * of NOA does without NOA.
     *
     * @param parentWindow the window handle: the HWND of the control on Windows,
     *                     the XID of its {@code GtkSocket} on X11
     * @param xEmbed       whether the parent is an X11 socket
     *                     ({@code SYSTEM_XWINDOW} with the {@code WINDOW} and
     *                     {@code XEMBED} named values) instead of an HWND
     *                     ({@code SYSTEM_WIN32})
     * @throws IOException when the office refuses the parent window or the
     *                     bridge is gone
     */
    OfficeFrame embed(long parentWindow, boolean xEmbed) throws IOException;

    /**
     * Disposes the bridge (the office process is not stopped here: see
     * {@link OfficeRuntime#close()}). Idempotent.
     */
    void dispose();
}
