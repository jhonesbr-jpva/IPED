package iped.rcp.core.filters;

import iped.data.IIPEDSource;
import iped.data.IMultiBookmarks;
import iped.rcp.core.i18n.Messages;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * The special entries of the legacy filter combo (task T112, inventory FI-08
 * and FI-05; legacy {@code FilterManager.CheckedFilter} and
 * {@code FilterManager.ChatsSelMessagesFilter}, {@code FilterManager.java:493-513}):
 * {@code [Checked]} keeps the checked items and
 * {@code [Chats with Selected Messages]} the chats with a message selected in
 * the chat viewer, both through the engine's {@link IMultiBookmarks} filters.
 *
 * <p>
 * The legacy combo holds one entry at a time: {@code [No filter]}, a special
 * entry or a saved filter. The RCP lists the special entries first among the
 * saved filters of the filters panel, applies them in the
 * {@link FilterStateService#COMBO} slot, first in the result-set pipeline as
 * the legacy combo filterer, and a special entry and a saved filter replace
 * each other ({@link #apply}); {@code [No filter]} is the "Clear" of the
 * panel.
 */
public final class ComboFilters {

    /** The special entries, in the order of the legacy combo ({@code FilterManager.updateFilter}). */
    public enum Entry {
        /** {@code [Checked]} ({@code App.FILTER_CHECKED}). */
        CHECKED("App.Checked"),
        /** {@code [Chats with Selected Messages]} ({@code App.FILTER_CHATS_CHECKED_MESSAGES}). */
        CHATS_WITH_SELECTED_MESSAGES("App.ChatsWithSelectedMessages");

        private final String key;

        Entry(String key) {
            this.key = key;
        }

        /** The legacy label: the catalog text in brackets. */
        public String label() {
            return "[" + Messages.getString(key) + "]";
        }

        /** A new filter of the entry ({@link EntryFilter}). */
        public IResultSetFilter filter() {
            return new EntryFilter(this);
        }
    }

    /**
     * The filter of an entry. It reads the bookmarks of the source of the
     * result it filters, the source the search ran on (the legacy reads those
     * of the open case), so it never keeps a source a near-live reload
     * replaced.
     */
    private static final class EntryFilter implements IResultSetFilter {

        private final Entry entry;

        EntryFilter(Entry entry) {
            this.entry = entry;
        }

        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) {
            IIPEDSource source = src.getIPEDSource();
            if (source == null) {
                throw new IllegalStateException("The result to filter by " + entry + " has no source");
            }
            IMultiBookmarks bookmarks = source.getMultiBookmarks();
            return entry == Entry.CHECKED ? bookmarks.filterChecked(src)
                    : bookmarks.filterChatsWithSelectedMessages(src);
        }

        @Override
        public String toString() {
            return entry.label();
        }
    }

    private ComboFilters() {
    }

    /**
     * Applies {@code entry} to the combo slot and clears the saved filter, the
     * other kind of entry of the legacy combo; {@code null} clears the combo
     * slot only. The caller then runs the search again.
     */
    public static void apply(FilterStateService state, Entry entry) {
        if (entry == null) {
            state.clear(FilterStateService.COMBO);
            return;
        }
        state.clear(FilterStateService.SAVED_FILTER);
        state.setResultSetFilter(FilterStateService.COMBO, entry.filter(), entry.label());
    }

    /** The entry applied in the combo slot of {@code state}, or {@code null}. */
    public static Entry active(FilterStateService state) {
        return state.getResultSetFilter(FilterStateService.COMBO) instanceof EntryFilter filter ? filter.entry
                : null;
    }
}
