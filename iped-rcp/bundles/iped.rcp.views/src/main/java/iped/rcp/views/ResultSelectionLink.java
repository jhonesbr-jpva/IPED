package iped.rcp.views;

import java.lang.ref.WeakReference;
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
 *
 * <p>
 * Task T168: when a new result set is listed, the leading view (the results
 * table, {@link #registerLeader}) decides what stays highlighted
 * ({@link SelectionCarry}) and the other views follow it, as the legacy
 * gallery followed the table. A view lists a new result set in its own turn
 * on the UI thread, so a view can get the rows of a result set it has not
 * listed yet: it holds them ({@link LinkedRows}) and selects them once it lists
 * that result set.
 *
 * <p>
 * The link keeps the last selection a view made (task T233): e4 creates the
 * gallery the first time its tab shows, after the table may have selected
 * rows, and the legacy gallery, built with the window, always followed the
 * table. A view created later takes those rows ({@link #lastSelected}) as the
 * rows of a result set it has not listed yet. The related items part
 * ({@link AuxTablesPart}) created while the shared selection is one it does not
 * take ("Go to chat", an item of its own tables) lists the items of that last
 * selection (task T256). The views drop it when the case closes
 * ({@link #caseClosed}).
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

    /**
     * Rows of another view for the result set of {@code generation}, held by
     * a view that has not listed that result set yet (task T168).
     */
    public record LinkedRows(long generation, int[] rows, int lead, SelectionContext selection) {
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    /** The views that decide what stays highlighted in a new result set (task T168). */
    private static final List<Listener> LEADERS = new CopyOnWriteArrayList<>();

    /**
     * The last selection a view made (task T233), or {@code null} before the
     * first one of the open case (task T256).
     */
    private static volatile Selection last;

    /**
     * A selection a view made: the view, the rows of the result set of
     * {@code generation}, the lead row and the item selection. The item
     * selection is held weakly: the views and the application context drop it
     * when the case closes, and the selection of a closed case, which may hold
     * every item of it, is not kept here.
     */
    private record Selection(Listener source, long generation, int[] rows, int lead,
            WeakReference<SelectionContext> selection) {
    }

    private ResultSelectionLink() {
    }

    /** Starts following the selections of the other views. */
    public static void register(Listener listener) {
        LISTENERS.add(listener);
    }

    /**
     * Starts following the selections of the other views as the view that
     * decides what stays highlighted when a new result set is listed (task
     * T168): the other views wait for its rows instead of deciding.
     */
    public static void registerLeader(Listener listener) {
        LISTENERS.add(listener);
        LEADERS.add(listener);
    }

    /** Stops following (the view was disposed). */
    public static void unregister(Listener listener) {
        LISTENERS.remove(listener);
        LEADERS.remove(listener);
    }

    /**
     * Whether a view other than {@code listener} decides what stays
     * highlighted when a new result set is listed (task T168).
     */
    public static boolean followsLeader(Listener listener) {
        for (Listener leader : LEADERS) {
            if (leader != listener) {
                return true;
            }
        }
        return false;
    }

    /**
     * The view of {@code source} selected {@code rows} (ascending) of the
     * result set of {@code generation}, with {@code lead} as the row acted on
     * and {@code selection} as the item selection it published: every other
     * registered view follows.
     */
    public static void selected(Listener source, long generation, int[] rows, int lead, SelectionContext selection) {
        last = new Selection(source, generation, rows.clone(), lead,
                selection == null ? null : new WeakReference<>(selection));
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

    /**
     * The rows of the last selection a view other than {@code listener} made
     * (task T233), for a view created after it: the view selects them once it
     * lists their result set, and drops them when it lists another one, as
     * the rows of a result set it has not listed yet (task T168). A selection
     * made by a view since disposed counts: the other views followed it. A
     * part that lists no result set gives {@code null}, for the last selection
     * of any view, and reads its items (task T256, the related items).
     *
     * @return the rows, or {@code null} when no other view has selected rows
     *         in the open case or their item selection is gone
     */
    public static LinkedRows lastSelected(Listener listener) {
        Selection selection = last;
        if (selection == null || selection.source() == listener) {
            return null;
        }
        SelectionContext items = null;
        if (selection.selection() != null) {
            items = selection.selection().get();
            if (items == null) {
                return null;
            }
        }
        return new LinkedRows(selection.generation(), selection.rows().clone(), selection.lead(), items);
    }

    /**
     * The case closed: its last selection is given no more (task T256). The
     * item ids of a closed case name other items in the next one, and a part
     * created there before a view selects rows would take them while something
     * still holds that item selection, kept here weakly. Each results view
     * calls it as it lets go of its own selection: either may be the only one
     * created.
     */
    public static void caseClosed() {
        last = null;
    }
}
