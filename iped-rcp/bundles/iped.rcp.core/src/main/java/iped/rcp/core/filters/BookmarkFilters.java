package iped.rcp.core.filters;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import iped.data.IIPEDSource;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.search.MultiSearchResult;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * Bookmark selection filters (task T029, AR-03, legacy
 * {@code BookmarksTreeListener}): keep items belonging to any of the
 * selected bookmarks and/or items with no bookmarks. Uses the engine's
 * {@code IMultiBookmarks} filtering, with the union semantics of the legacy
 * bitmap path for "no bookmarks" with bookmarks (DV-05,
 * {@link #withoutBookmarksOrIn}).
 *
 * <p>
 * The filter keeps the selection by bookmark name and reads the bookmarks of
 * the source of the result it filters (task T156, inventory FI-09), as the
 * entries of the filter combo do ({@link ComboFilters}): after a near-live
 * reload it reads the bookmarks of the new source, where the bookmark changes
 * made since go, and never a source the reload replaced (closed one reload
 * later).
 *
 * <p>
 * The filter tells its selection ({@link Selection#names},
 * {@link Selection#includesNoBookmarks}): the list of the applied filters of
 * the filters panel shows one filter for each bookmark and one for the items
 * without bookmarks, as the legacy {@code BookmarksTreeListener.getDefinedFilters}
 * (task T235, inventory FI-14).
 */
public final class BookmarkFilters {

    private BookmarkFilters() {
    }

    /**
     * @param names              selected bookmark names (may be empty when
     *                           only "no bookmarks" is selected)
     * @param includeNoBookmarks true when the "no bookmarks" node is selected
     */
    public static IResultSetFilter selection(Set<String> names, boolean includeNoBookmarks) {
        return new Selection(names, includeNoBookmarks);
    }

    /**
     * The filter of a selection of the bookmark tree: the items of the
     * selected bookmarks and/or the items without bookmarks, read from the
     * bookmarks of the source of the result it filters.
     */
    public static final class Selection implements IResultSetFilter {

        private final Set<String> selected;
        private final boolean includeNoBookmarks;

        private Selection(Set<String> names, boolean includeNoBookmarks) {
            this.selected = Collections.unmodifiableSet(new LinkedHashSet<>(names));
            this.includeNoBookmarks = includeNoBookmarks;
        }

        /** The names of the selected bookmarks, in the order of the selection. */
        public Set<String> names() {
            return selected;
        }

        /** Whether the items without bookmarks are selected too (the "no bookmarks" node). */
        public boolean includesNoBookmarks() {
            return includeNoBookmarks;
        }

        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) {
            IIPEDSource source = src.getIPEDSource();
            if (source == null) {
                throw new IllegalStateException("The result to filter by the bookmarks " + this + " has no source");
            }
            IMultiBookmarks bookmarks = source.getMultiBookmarks();
            if (includeNoBookmarks && selected.isEmpty()) {
                return bookmarks.filterNoBookmarks(src);
            }
            if (includeNoBookmarks) {
                return withoutBookmarksOrIn(bookmarks, src, selected);
            }
            return bookmarks.filterBookmarks(src, selected);
        }

        @Override
        public String toString() {
            return includeNoBookmarks && selected.isEmpty() ? "[no bookmarks]" : selected.toString();
        }
    }

    /**
     * The items of {@code src} without a bookmark or with one of the
     * {@code selected} bookmarks, in the order of {@code src} and with its
     * scores: the union of the legacy bitmap path, whose
     * {@code NoBookMarkFilter} filters out the items of every bookmark but the
     * selected ones ({@code BookmarksTreeListener.java:186-195,264-279}). It merges the
     * two engine filters, which keep the order of {@code src} and never share
     * an item.
     *
     * <p>
     * Not the engine's {@code filterBookmarksOrNoBookmarks} (task T151,
     * inventory BM-04): for the bookmarks of the current format its set of the
     * items without a bookmark ends at an id one past the larger of the two
     * item counts ({@code BitmapBookmarks.getBookmarksOrNoBookmarksUnion}, an
     * {@code orNot} with that bound), so it keeps only the items without a
     * bookmark below that id.
     */
    static IMultiSearchResult withoutBookmarksOrIn(IMultiBookmarks bookmarks, IMultiSearchResult src,
            Set<String> selected) {
        IMultiSearchResult none = bookmarks.filterNoBookmarks(src);
        IMultiSearchResult chosen = bookmarks.filterBookmarks(src, selected);
        int size = none.getLength() + chosen.getLength();
        IItemId[] items = new IItemId[size];
        float[] scores = new float[size];
        int kept = 0;
        int nextNone = 0;
        int nextChosen = 0;
        for (int i = 0; i < src.getLength() && kept < size; i++) {
            IItemId item = src.getItem(i);
            if (nextNone < none.getLength() && item.equals(none.getItem(nextNone))) {
                nextNone++;
            } else if (nextChosen < chosen.getLength() && item.equals(chosen.getItem(nextChosen))) {
                nextChosen++;
            } else {
                continue;
            }
            items[kept] = item;
            scores[kept] = src.getScore(i);
            kept++;
        }
        return new MultiSearchResult(Arrays.copyOf(items, kept), Arrays.copyOf(scores, kept));
    }
}
