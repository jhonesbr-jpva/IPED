package iped.rcp.viewers.spi;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;

/**
 * A content viewer of the SWT viewer pipeline (task T126, FR-011/FR-031): the
 * SWT counterpart of the legacy {@code iped.viewers.api.AbstractViewer}, without
 * any AWT/Swing/JavaFX type. Internal SPI of {@code iped.rcp.viewers}
 * ({@code x-internal}), not part of the provisional extension API
 * ({@code iped.rcp.api}).
 *
 * <p>
 * Life cycle and threads (the legacy {@code FileProcessor} loaded the viewers
 * off the EDT; here the UI thread is never used for I/O):
 * <ol>
 * <li>{@link #createControl} once, on the UI thread, when the viewer is
 * registered in a {@link iped.rcp.viewers.SwtMultiViewer};</li>
 * <li>{@link #fillToolbar} once, on the UI thread, right after;</li>
 * <li>for every input: {@link #prepare} in a Job (reads and decodes the content,
 * never touches a widget), then {@link #show} on the UI thread, only if that
 * input is still the current one; a newer input cancels the monitor of the
 * previous {@code prepare}, and the multi-viewer runs its loads one at a time,
 * so two {@code prepare} calls of one viewer never overlap and the content a
 * {@code show} installs is the one its own {@code prepare} decoded;</li>
 * <li>{@link #clear} on the UI thread when another viewer becomes current or the
 * selection is emptied (legacy {@code MultiViewer.java:144-148});</li>
 * <li>{@link #dispose} on the UI thread, once.</li>
 * </ol>
 */
public interface ContentViewer {

    /** Stable id of the viewer, for logs and probes. */
    String id();

    /**
     * Whether this viewer renders the given media type itself, without looking
     * at its parent types: the multi-viewer walks the parent types (legacy
     * {@code AbstractViewer.isSupportedType(type, true)},
     * {@code AbstractViewer.java:82-98}). Called off the UI thread; must not
     * touch widgets.
     */
    boolean supports(String mediaType);

    /** Creates the control of the viewer under {@code parent}. UI thread, once. */
    Control createControl(Composite parent, ViewerHost host);

    /**
     * Contributes the viewer's own actions (zoom, rotation, pages...) to the
     * toolbar row the multi-viewer shows above the viewer control, which the
     * part's "show/hide toolbar" chrome toggles (legacy per-viewer toolbar).
     * UI thread, once, after {@link #createControl}. Default: no actions.
     */
    default void fillToolbar(IToolBarManager toolbar) {
        // no viewer toolbar by default
    }

    /**
     * Loads and decodes the content of {@code input} so that {@link #show} only
     * has to install it. Runs in a Job, never on the UI thread; must not touch
     * widgets and should return early when the monitor is canceled.
     *
     * @throws Exception any load failure: the multi-viewer logs it and shows
     *                   nothing for that input
     */
    void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception;

    /** Installs the content prepared for {@code input}. UI thread. */
    void show(ViewerInput input);

    /** Drops the shown content and its resources. UI thread. */
    void clear();

    /** Releases the viewer. UI thread, once. */
    void dispose();

    /**
     * Hit navigation of the shown content (previous/next hit of the query and
     * the in-viewer search), or {@code null} when the viewer has none (legacy
     * {@code getHitsSupported() == -1}).
     */
    default HitNavigator hits() {
        return null;
    }

    /** Whether the in-viewer search ("N/M") is available for the shown content (legacy HTML family). */
    default boolean supportsSearchInViewer() {
        return false;
    }

    /**
     * Whether the viewer has a toolbar of its own for the shown content that
     * the part's "show/hide toolbar" chrome can toggle (legacy
     * {@code getToolbarSupported() == 1}), besides the actions it contributed
     * through {@link #fillToolbar}. UI thread.
     */
    default boolean hasToolbar() {
        return false;
    }

    /** Whether that own toolbar is visible (legacy {@code isToolbarVisible()}). UI thread. */
    default boolean isToolbarVisible() {
        return false;
    }

    /** Shows or hides that own toolbar (legacy {@code setToolbarVisible}). UI thread. */
    default void setToolbarVisible(boolean visible) {
        // no own toolbar by default
    }

    /**
     * Image of the shown content for "copy viewer image" (legacy
     * {@code AbstractViewer.copyScreen()}), or {@code null} when there is
     * nothing to copy. UI thread.
     */
    default ImageData snapshot() {
        return null;
    }
}
