package iped.rcp.core.trees;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The names of the bookmarks selected in the bookmark tree (task T100;
 * inventory TL-03): the time chart, split by bookmark, draws one subplot per
 * name. As the legacy {@code BookmarksTreeListener.getSelectedBookmarkNames}
 * ({@code BookmarksTreeListener.java:39-41}), which {@code App.getSelectedBookmarks}
 * gives the chart ({@code App.java:1690-1703}), the names leave out the root
 * and "[No Bookmarks]", whether the bookmark filter applies or not (the root
 * selected with a bookmark filters nothing and still names the bookmark). They
 * come in the order the tree shows them.
 *
 * <p>
 * The bookmark tree publishes them at each change of its selection, and none
 * when the case closes or the part goes ({@code BookmarkTreePart}); a listener
 * is told whether the change also lists the results again (a change of the
 * bookmark filter), so a view that follows the listings, as the legacy chart
 * does ({@code IpedChartsPanel.tableChanged}), waits for that listing instead
 * of acting on the change with the listing of before. Nothing is written to
 * the case nor to the user's folder.
 *
 * <p>
 * Thread-safe. The listeners run on the thread that changed the names (the UI
 * thread in the application), outside the lock.
 */
@Component(service = BookmarkTreeSelectionState.class)
public class BookmarkTreeSelectionState {

    private static final Logger LOGGER = LoggerFactory.getLogger(BookmarkTreeSelectionState.class);

    /** Told of each change of the names. */
    @FunctionalInterface
    public interface Listener {

        /**
         * @param names   the names selected now, in the order of the tree
         * @param listing whether the change also lists the results again right
         *                after it (the bookmark filter changed): a view that
         *                follows the listings acts at that listing
         */
        void changed(List<String> names, boolean listing);
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private List<String> names = List.of();

    /** The names selected in the bookmark tree, in its order; empty when none. */
    public synchronized List<String> getSelectedNames() {
        return names;
    }

    /**
     * Publishes the names selected in the bookmark tree (repeated names once,
     * in the order given); the listeners hear of an actual change only.
     *
     * @param selected the names, in the order of the tree, without the root
     *                 and "[No Bookmarks]"
     * @param listing  whether the results are listed again right after this
     *                 change (see {@link Listener#changed})
     * @return whether the names changed
     */
    public boolean setSelectedNames(Collection<String> selected, boolean listing) {
        Objects.requireNonNull(selected, "selected");
        List<String> next = List.copyOf(new LinkedHashSet<>(selected));
        synchronized (this) {
            if (names.equals(next)) {
                return false;
            }
            names = next;
        }
        LOGGER.debug("Bookmarks selected in the tree: {} (listing again: {})", next, listing);
        for (Listener listener : listeners) {
            try {
                listener.changed(next, listing);
            } catch (RuntimeException e) {
                LOGGER.warn("Listener of the bookmark tree selection failed", e);
            }
        }
        return true;
    }

    /** Subscribes to the changes of the names; returns the unsubscriber. */
    public Runnable addListener(Listener listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }
}
