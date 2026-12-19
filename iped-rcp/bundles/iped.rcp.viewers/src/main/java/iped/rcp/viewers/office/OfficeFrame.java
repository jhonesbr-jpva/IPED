package iped.rcp.viewers.office;

import java.io.IOException;
import java.net.URI;

/**
 * An office frame embedded in a native window of the UI (task T095; see
 * {@link OfficeBridge#embed(long, boolean)}). As every UNO call, its methods
 * must never run on the UI thread.
 */
public interface OfficeFrame {

    /**
     * Loads {@code file} into the frame, read-only, with macros never run
     * ({@code MacroExecutionMode.NEVER_EXECUTE}) and links never updated
     * ({@code UpdateDocMode.NO_UPDATE}); the document that was in the frame is
     * closed. The container window is shown.
     *
     * @return the state of the loaded document
     * @throws IOException when the office cannot load it or the bridge is gone
     */
    OfficeDocumentState loadReadOnly(URI file) throws IOException;

    /**
     * Replaces the document of the frame by a new, empty, hidden Writer
     * document ({@code private:factory/swriter}), which closes the previous
     * one without writing any file, and hides the container window: the
     * legacy viewer loaded a blank document stored in a temporary file for the
     * same purpose ({@code LibreOfficeViewer.java:166-171,399-412}).
     *
     * @return the state of the blank document
     * @throws IOException when the office fails or the bridge is gone
     */
    OfficeDocumentState loadBlank() throws IOException;

    /** The state of the document shown in the frame, or {@code null} when there is none. */
    OfficeDocumentState state();

    /** Shows or hides the container window of the frame. */
    void setVisible(boolean visible);

    /**
     * The handle of the container window of the frame in the window system,
     * read from its peer ({@code XSystemDependentWindowPeer}): the HWND on
     * Windows, the XID on X11; 0 when it cannot be read.
     */
    long windowHandle();

    /** Closes the document and the frame. Idempotent; failures are only logged. */
    void dispose();
}
