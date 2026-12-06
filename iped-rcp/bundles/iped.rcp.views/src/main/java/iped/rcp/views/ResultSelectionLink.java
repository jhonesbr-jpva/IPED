package iped.rcp.views;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.SelectionContext;

/**
 * Selection link between the two views of the active result set, the results
 * table and the gallery (task T106, inventory GA-04): a selection made in one
 * selects the same rows in the other, which scrolls to the lead row, as the
 * legacy UI kept the gallery selection in step with the table
 * ({@code ResultTableListener.java:98-117}) and the table with the gallery
 * ({@code GalleryListener.java:38-61}). Rows are positions in a result set,
 * named by its generation: a view applies them only while it shows that same
 * result set.
 *
 * <p>
 * The shared item selection that drives the viewers still goes through
 * {@code UiEventTopics.SELECTION_KEY}, published by the view the user acted
 * on; this link only moves the other view. The follower also keeps that very
 * {@link SelectionContext} object as the selection of its own part: e4 replays
 * the selection of a part when the part is activated, and the identical object
 * changes nothing in the application context, so switching between the table
 * and the gallery never reloads the viewers nor brings back an older
 * selection. UI thread only.
 */
public final class ResultSelectionLink {

    /** A results view that follows the selection of the other. */
    @FunctionalInterface
    public interface Listener {

        /**
         * {@code rows} (ascending) of the result set of {@code generation}
         * were selected in another results view; {@code lead} is the row the
         * user acted on, to scroll to ({@code -1}: none); {@code selection}
         * is the item selection that view published (or followed). UI thread.
         */
        void rowsSelected(long generation, int[] rows, int lead, SelectionContext selection);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(ResultSelectionLink.class);

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private ResultSelectionLink() {
    }

    /** Starts following the selections of the other views. */
    public static void register(Listener listener) {
        LISTENERS.add(listener);
    }

    /** Stops following (the view was disposed). */
    public static void unregister(Listener listener) {
        LISTENERS.remove(listener);
    }

    /**
     * The view of {@code source} selected {@code rows} (ascending) of the
     * result set of {@code generation}, with {@code lead} as the row acted on
     * and {@code selection} as the item selection it published: every other
     * registered view follows.
     */
    public static void selected(Listener source, long generation, int[] rows, int lead, SelectionContext selection) {
        for (Listener listener : LISTENERS) {
            if (listener != source) {
                try {
                    listener.rowsSelected(generation, rows.clone(), lead, selection);
                } catch (RuntimeException e) {
                    // the view that acted keeps working when the other one cannot follow
                    LOGGER.warn("A results view could not follow the selection", e);
                }
            }
        }
    }
}
