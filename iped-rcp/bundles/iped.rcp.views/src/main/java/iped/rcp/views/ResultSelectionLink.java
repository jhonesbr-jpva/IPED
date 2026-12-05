package iped.rcp.views;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Selection link between the two views of the active result set, the results
 * table and the gallery (task T106, inventory GA-04): a selection made in one
 * selects the same rows in the other, which scrolls to the lead row, as the
 * legacy UI kept the gallery selection in step with the table
 * ({@code ResultTableListener.java:98-117}) and the table with the gallery
 * ({@code GalleryListener}). Rows are positions in a result set, named by its
 * generation: a view applies them only while it shows that same result set.
 * The shared item selection that drives the viewers still goes through
 * {@code UiEventTopics.SELECTION_KEY}, published by the view the user acted
 * on; this link only moves the other view. UI thread only.
 */
public final class ResultSelectionLink {

    /** A results view that follows the selection of the other. */
    @FunctionalInterface
    public interface Listener {

        /**
         * {@code rows} (ascending) of the result set of {@code generation}
         * were selected in another results view; {@code lead} is the row to
         * scroll to ({@code -1}: none). UI thread.
         */
        void rowsSelected(long generation, int[] rows, int lead);
    }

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
     * The view of {@code source} selected {@code rows} of the result set of
     * {@code generation}: every other registered view follows.
     */
    public static void selected(Listener source, long generation, int[] rows, int lead) {
        for (Listener listener : LISTENERS) {
            if (listener != source) {
                listener.rowsSelected(generation, rows.clone(), lead);
            }
        }
    }
}
