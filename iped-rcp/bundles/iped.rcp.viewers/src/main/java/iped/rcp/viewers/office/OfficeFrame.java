package iped.rcp.viewers.office;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.function.BooleanSupplier;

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
    default OfficeDocumentState loadReadOnly(URI file) throws IOException {
        return loadReadOnly(file, null, null);
    }

    /**
     * Loads {@code file} as {@link #loadReadOnly(URI)} does, with the import
     * filter {@code filterName} and its {@code filterOptions} when they are not
     * {@code null} (the CSV and dBase imports, which would otherwise ask for
     * their options, {@link OfficeTypes#importOptions}).
     *
     * @return the state of the loaded document
     * @throws IOException when the office cannot load it or the bridge is gone
     */
    default OfficeDocumentState loadReadOnly(URI file, String filterName, String filterOptions) throws IOException {
        return load(file, filterName, filterOptions, false);
    }

    /**
     * Loads {@code file} as {@link #loadReadOnly(URI, String, String)} does,
     * writable when {@code writable}: the copy of a spreadsheet of less than
     * 20 MB, which Calc highlights only when the document can be changed (the
     * legacy viewer loaded such a copy with {@code setReadOnly(false)},
     * {@code LibreOfficeViewer.java:362-365}; task T095, step 3/4). The
     * document that was in the frame is closed without being saved, even when
     * it was changed (see {@link #highlight}).
     *
     * @return the state of the loaded document
     * @throws IOException when the office cannot load it or the bridge is gone
     */
    OfficeDocumentState load(URI file, String filterName, String filterOptions, boolean writable) throws IOException;

    /**
     * Highlights {@code terms} in the document of the frame and shows the
     * first hit, with the rules of the legacy {@code highlightText}
     * ({@code LibreOfficeViewer.java:636-849}; task T095, step 3/4): in a text
     * (Writer), each range the search of the document finds, with a yellow
     * background, and the view cursor on the first one; in a spreadsheet
     * (Calc), each cell the search of each sheet finds, with a yellow
     * background and the term in red, bold and underlined, and the first cell
     * selected on its sheet; in a presentation (Impress), the term in red, bold
     * and underlined, one hit per slide and term, and the first slide shown;
     * nothing in any other document. The terms are searched one after the other,
     * in the order given (the legacy order of the terms), case-insensitively and
     * not as whole words. The hits are kept for {@link #showHit} until another
     * document is loaded. A failure stops the highlight and keeps the hits found
     * until then, as in the legacy viewer. The document is left unmodified
     * ({@code XModifiable.setModified(false)}), so loading the next one never
     * asks to save the highlight of a writable copy.
     *
     * @param terms     the terms, in the legacy order
     * @param cancelled polled between hits: the highlight stops when it says
     *                  {@code true} (a newer document waits)
     * @return the number of hits (the legacy {@code totalHits})
     */
    int highlight(List<String> terms, BooleanSupplier cancelled);

    /**
     * Shows hit {@code index} of the last {@link #highlight}, as the legacy
     * {@code scrollToNextHit} ({@code LibreOfficeViewer.java:851-919}): the view
     * cursor on the range of a text, the cell selected on its sheet, the slide
     * shown.
     *
     * @return whether the hit is shown; {@code false} for an index out of the
     *         hits or when the office failed
     */
    boolean showHit(int index);

    /** What the view of the frame shows now, read over UNO (probe of the tests). */
    OfficeView view();

    /**
     * The hits of the last {@link #highlight}, in order, with their highlight
     * read back over UNO (probe of the tests).
     */
    List<OfficeHit> describeHits();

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

    /**
     * Adjusts the frame to the loaded document as the legacy viewer did
     * ({@code adjustLayout}, {@code LibreOfficeViewer.java:566-580}): every bar
     * of the legacy list is hidden through the layout manager of the frame
     * (NOA {@code ILayoutManager.hideAll()}, persistent in the profile of the
     * process), and a text document is zoomed to the page width
     * ({@code DocumentZoomType.PAGE_WIDTH}); failures are only logged, as in
     * the legacy viewer.
     *
     * @return the layout read back after the change
     */
    OfficeLayoutState adjustLayout();

    /**
     * Whether a presentation runs as a slide show in the frame
     * ({@code XPresentation2.isRunning}); {@code false} for any other document.
     */
    boolean isSlideShowRunning();

    /**
     * An image of the container window of the frame, as the legacy
     * {@code copyScreen} took it ({@code LibreOfficeViewer.java:598-632}):
     * {@code XDevice.createBitmap} over the whole window and
     * {@code XBitmap.getDIB}, a BMP file in memory (with its file header).
     *
     * @return the BMP bytes, or {@code null} when the office gives no image
     */
    byte[] snapshot();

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
