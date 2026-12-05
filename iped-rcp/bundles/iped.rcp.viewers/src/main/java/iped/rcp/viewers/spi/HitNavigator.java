package iped.rcp.viewers.spi;

/**
 * Hit navigation of the content a {@link ContentViewer} shows (task T126): the
 * previous/next hit of the query terms, driven by the part chrome, and the
 * in-viewer search ("N/M") of the HTML family. Every method runs on the UI
 * thread; implementations that work on another thread report back through the
 * {@link SearchHits} callback on the UI thread.
 */
public interface HitNavigator {

    /** No hit navigation (legacy {@code getHitsSupported() == -1}). */
    int SUPPORT_NONE = -1;

    /**
     * Navigation of the query hits, enabled only when the input carries
     * highlight terms (legacy {@code getHitsSupported() == 0}).
     */
    int SUPPORT_QUERY_HITS = 0;

    /**
     * Navigation always enabled: the viewer keeps hits of its own (legacy
     * {@code getHitsSupported() == 1}, e.g. the hex viewer).
     */
    int SUPPORT_ALWAYS = 1;

    /**
     * One of {@link #SUPPORT_NONE}, {@link #SUPPORT_QUERY_HITS} or
     * {@link #SUPPORT_ALWAYS} for the shown content. The part enables
     * previous/next with the legacy rule ({@code ViewerController.java:308}):
     * {@code input shown && ((input.hasHits() && support == 0) || support == 1)}.
     */
    int support();

    /** Scrolls to the next ({@code forward}) or previous hit of the query. */
    void next(boolean forward);

    /**
     * Searches {@code term} in the shown content (legacy
     * {@code AbstractViewer.searchInViewer}); an empty term clears the search.
     * Only called when the viewer {@linkplain ContentViewer#supportsSearchInViewer()
     * supports} it. Default: nothing found.
     */
    default void search(String term, SearchHits listener) {
        listener.update(-1, -1);
    }

    /**
     * Moves to the next ({@code forward}) or previous match of the in-viewer
     * search, wrapping around (legacy {@code scrollToNextHit(forward, true, updater)}).
     */
    default void nextSearchHit(boolean forward, SearchHits listener) {
        // no in-viewer search by default
    }

    /** Receiver of the in-viewer search position ("N/M"), called on the UI thread. */
    @FunctionalInterface
    interface SearchHits {

        /**
         * @param current 1-based position of the current match, 0 when there is none
         * @param total   number of matches, or -1 when no search is active
         *                (the counter shows nothing, legacy {@code SearchPanel.setHits})
         */
        void update(int current, int total);
    }
}
