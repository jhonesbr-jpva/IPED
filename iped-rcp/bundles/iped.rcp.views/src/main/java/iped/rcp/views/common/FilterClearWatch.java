package iped.rcp.views.common;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import org.eclipse.swt.SWTException;
import org.eclipse.swt.widgets.Display;

import iped.rcp.core.filters.FilterStateService;

/**
 * Empties the choice of the UI of a filterer when its filter is cleared (task
 * T260, inventory FI-15), as the legacy {@code clearFilter} of each filterer
 * does: the "clear all filters" button and, in the list of the applied
 * filters, the box and "Clear filters" of a filterer call it
 * ({@code ClearFilterButton.java:55-62},
 * {@code CheckBoxTreeCellRenderer.java:84-90},
 * {@code FiltererMenu.java:43-57}), and it empties the UI of the filterer
 * without listing again, the listing being the one of the clear (the
 * {@code clearing} flag of {@code TreeListener.java:211-216},
 * {@code CategoryTreeListener.java:101-107},
 * {@code BookmarksTreeListener.java:150-155},
 * {@code AIFiltersTreeListener.java:97-103}; {@code MetadataPanel.java:495-499};
 * {@code FilterManager.java:554-559}).
 *
 * <p>
 * In the RCP those clears go through the {@link FilterStateService}: the
 * watch hears each slot of the filterer that loses its filter
 * ({@link FilterStateService#addSlotClearedListener}) and every clear of all
 * the filters, also when the slots of the filterer hold none, as the legacy
 * button calls every filterer ({@link FilterStateService#addClearAllListener}),
 * and then runs the emptying of the part, which never lists again: the clear
 * lists by itself.
 *
 * <p>
 * The clears a part makes itself while it applies its own choice (the root of
 * a tree, which takes the filter of the tree out; a saved filter, which takes
 * the special entry of the combo out; the facet filter a recount suspends)
 * are not the clear of the filterer: the part makes them through
 * {@link #own(Runnable)}, and the watch leaves its choice as it is.
 *
 * <p>
 * Threads: the listeners of the filters run on the thread that cleared. A
 * clear on the UI thread (the "Clear" of the filters panel, the box and the
 * menu of the list of the applied filters) empties the choice at once, so the
 * UI shows no choice before the listing of the clear starts; a clear on
 * another thread (the close of the case, a test) empties it when the UI thread
 * runs it, unless a slot of the filterer was given a filter again meanwhile.
 */
public final class FilterClearWatch {

    private final FilterStateService filters;
    private final Display display;
    private final List<String> slots;
    private final Runnable emptyChoice;
    private final Runnable stopSlots;
    private final Runnable stopAll;

    /** Set on the UI thread while the part changes its own filters ({@link #own(Runnable)}). */
    private boolean own;

    /**
     * Starts watching the clears of {@code slots} and of all the filters.
     *
     * @param filters     the filters of the session
     * @param display     the display of the part
     * @param emptyChoice empties the choice of the UI of the filterer without
     *                    listing again; runs on the UI thread, also after the
     *                    widgets of the part are disposed, so it checks them
     * @param slots       the slots of the filterer
     */
    public FilterClearWatch(FilterStateService filters, Display display, Runnable emptyChoice, String... slots) {
        this.filters = Objects.requireNonNull(filters, "filters"); //$NON-NLS-1$
        this.display = Objects.requireNonNull(display, "display"); //$NON-NLS-1$
        this.emptyChoice = Objects.requireNonNull(emptyChoice, "emptyChoice"); //$NON-NLS-1$
        this.slots = List.of(slots);
        stopSlots = filters.addSlotClearedListener(slot -> {
            if (this.slots.contains(slot)) {
                cleared();
            }
        });
        stopAll = filters.addClearAllListener(this::cleared);
    }

    /**
     * Runs {@code change}, a change the part makes to its own filters to apply
     * its choice: a clear of its slots during it leaves the choice as it is.
     * UI thread.
     */
    public void own(Runnable change) {
        boolean outer = own;
        own = true;
        try {
            change.run();
        } finally {
            own = outer;
        }
    }

    /**
     * {@link #own(Runnable)} for a change that gives a result back, which it
     * returns. UI thread.
     */
    public <T> T ownGet(Supplier<T> change) {
        boolean outer = own;
        own = true;
        try {
            return change.get();
        } finally {
            own = outer;
        }
    }

    /** Stops watching: the part goes. */
    public void close() {
        stopSlots.run();
        stopAll.run();
    }

    /** A slot of the filterer lost its filter, or every filter was cleared, on the thread that cleared. */
    private void cleared() {
        if (display.isDisposed()) {
            return;
        }
        if (Display.getCurrent() == display) {
            if (!own) {
                emptyChoice.run();
            }
            return;
        }
        try {
            display.asyncExec(() -> {
                if (!holdsAFilter()) {
                    emptyChoice.run();
                }
            });
        } catch (SWTException e) {
            // the display went meanwhile: no UI left to empty
        }
    }

    /** Whether a slot of the filterer holds a filter now (given again after a clear on another thread). */
    private boolean holdsAFilter() {
        Map<String, String> active = filters.getActiveFilters();
        for (String slot : slots) {
            if (active.containsKey(slot)) {
                return true;
            }
        }
        return false;
    }
}
