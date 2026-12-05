package iped.rcp.core.items;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Blur and gray filters of the image views (task T132, inventory VW-03; the
 * gallery and the global shortcuts join in task T105): one state per
 * {@link Scope}, shared by every view of that scope.
 *
 * <p>
 * Legacy model ({@code App.java:932-946}, {@code MultiViewer.java:213-226}):
 * the gallery buttons filter the gallery, the buttons of the image viewers
 * filter the preview, and the global toggles (Ctrl+Q blur, Ctrl+W gray) set
 * both to the opposite of the gallery state. In the legacy UI each image viewer
 * (image and TIFF) kept a flag of its own; here the preview has one state that
 * both follow.
 *
 * <p>
 * Thread-safe; listeners run on the thread that changed the state (the UI
 * thread in the application).
 */
@Component(service = ViewFilterState.class)
public class ViewFilterState {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewFilterState.class);

    /** Which views a state applies to. */
    public enum Scope {
        /** The image viewers of the preview. */
        PREVIEW,
        /** The thumbnails of the gallery. */
        GALLERY
    }

    /** The filters. */
    public enum Filter {
        /** Blur ({@code ImageUtil.blur} through {@code AwtImages.blur}). */
        BLUR,
        /** Gray ({@code ImageUtil.grayscale} through {@code AwtImages.grayscale}). */
        GRAY
    }

    /** Receives every change of a state. */
    public interface Listener {
        /** {@code filter} of {@code scope} is now {@code enabled}. */
        void changed(Scope scope, Filter filter, boolean enabled);
    }

    private final boolean[][] enabled = new boolean[Scope.values().length][Filter.values().length];
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    /** Whether {@code filter} is on for {@code scope}. */
    public synchronized boolean isEnabled(Scope scope, Filter filter) {
        return enabled[scope.ordinal()][filter.ordinal()];
    }

    /** Turns {@code filter} of {@code scope} on or off; listeners hear of actual changes only. */
    public void setEnabled(Scope scope, Filter filter, boolean value) {
        synchronized (this) {
            if (enabled[scope.ordinal()][filter.ordinal()] == value) {
                return;
            }
            enabled[scope.ordinal()][filter.ordinal()] = value;
        }
        fire(scope, filter, value);
    }

    /**
     * Inverts {@code filter} of {@code scope} (the buttons of the views).
     *
     * @return the new state
     */
    public boolean toggle(Scope scope, Filter filter) {
        boolean value;
        synchronized (this) {
            value = !enabled[scope.ordinal()][filter.ordinal()];
            enabled[scope.ordinal()][filter.ordinal()] = value;
        }
        fire(scope, filter, value);
        return value;
    }

    /**
     * Global toggle (legacy {@code toggleGlobalBlurFilter} and
     * {@code toggleGlobalGrayScale}): both scopes take the opposite of the
     * gallery state.
     *
     * @return the new state
     */
    public boolean toggleGlobal(Filter filter) {
        boolean value = !isEnabled(Scope.GALLERY, filter);
        setEnabled(Scope.GALLERY, filter, value);
        setEnabled(Scope.PREVIEW, filter, value);
        return value;
    }

    /**
     * Subscribes to the changes.
     *
     * @return the unsubscriber
     */
    public Runnable addListener(Listener listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    private void fire(Scope scope, Filter filter, boolean value) {
        for (Listener listener : listeners) {
            try {
                listener.changed(scope, filter, value);
            } catch (RuntimeException e) {
                LOGGER.warn("View filter listener failed", e);
            }
        }
    }
}
