package iped.rcp.viewers.spi;

import org.eclipse.swt.widgets.Display;

/**
 * What a {@link ContentViewer} may ask of the part hosting it (task T126).
 * Implemented by the viewer parts; every method runs on the UI thread unless
 * stated otherwise.
 */
public interface ViewerHost {

    /** Display of the hosting window. Any thread. */
    Display getDisplay();

    /**
     * A service of the hosting part's context (case session, search, item
     * access...), or {@code null} when absent. Any thread.
     */
    <T> T getService(Class<T> type);

    /**
     * Tells the host that the state its chrome reflects changed for the shown
     * content (hit support, toolbar, in-viewer search), e.g. after a load that
     * completes asynchronously inside the viewer. UI thread.
     */
    void chromeChanged(ContentViewer viewer);
}
