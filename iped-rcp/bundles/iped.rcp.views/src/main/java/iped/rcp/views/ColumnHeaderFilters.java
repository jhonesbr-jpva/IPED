package iped.rcp.views;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.ScrollBar;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.filters.ColumnChoices;
import iped.rcp.core.filters.ColumnFilter;
import iped.rcp.core.filters.ColumnFilters;
import iped.rcp.core.filters.ColumnValueList;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.common.FilterIcon;

/**
 * The column filters of the results table from its header (task T187,
 * inventory TB-18): the legacy header of the table
 * ({@code FilterTableHeaderRenderer.java:38-377},
 * {@code FilterTableHeaderController}) and its list of values
 * ({@code MetadataValueSearchList}, {@link ColumnValueListPopup}).
 * <ul>
 * <li>The right button on the header of a column of a field opens the list of
 * the values of the column, counted in a Job over the rows the table lists
 * ({@link ColumnValueList#count}), as the legacy header opens it
 * ({@code FilterTableHeaderRenderer.java:137-142}); the header never opens the
 * menu of the table, also over the row number, score and bookmark columns,
 * which have no list, as the legacy columns 0 to 3 ({@code :187}).</li>
 * <li>The header of each column with a filter, of the list or of the menu of a
 * cell ({@link CellValueMenu}), shows the filter icon ({@link FilterIcon}),
 * and the other headers none, as the slot of the column filters changes
 * (legacy {@code isFieldFiltered}, {@code :186}). The legacy header draws the
 * icon on every column that can be filtered, opens the list also by a click
 * on the icon and paints the header of a filtered column red; the native
 * header of the SWT table has neither a click on its icon nor a color per
 * column (inventory divergence DV-81).</li>
 * <li>The values checked in the list of a column, applied by "Filter" or
 * not, are kept for its next list ({@link ColumnChoices}, the legacy
 * {@code lastFilteredValuesPerField}) and forgotten when every column filter
 * is cleared and at every clear of all the filters ("Clear" of the filters
 * panel, also without a column filter, and the close of the case), as the
 * legacy "clear all filters" button forgets them through the
 * {@code clearFilter} of the header filters
 * ({@code TableHeaderFilterManager.java:275-283}); the texts checked in a list
 * counted on a source that a near-live reload replaced are forgotten when the
 * next list is counted ({@link ColumnChoices#of(String, Object)}).</li>
 * </ul>
 * The filters of the list go to the slot of the column filters
 * ({@link ColumnFilters}), and the results are listed again, as the legacy
 * list calls {@code updateFileListing}.
 */
final class ColumnHeaderFilters {

    private static final Logger LOGGER = LoggerFactory.getLogger(ColumnHeaderFilters.class);

    /** The services the lists act through. */
    record Services(SearchService searchService, FilterStateService filterState,
            ICaseSessionManager sessionManager) {
    }

    private final Table table;
    private final Supplier<ResultSet> listed;
    private final Services services;
    private final Display display;
    private final Image filterIcon;
    private final ColumnChoices choices = new ColumnChoices();
    private final Runnable stopChanges;
    private final Runnable stopCleared;
    private final Runnable stopClearAll;

    /** The list open, or null. UI thread. */
    private ColumnValueListPopup popup;

    /**
     * Set while a list takes the filter of its column out itself: the values
     * checked in the lists of the other columns stay, as the legacy
     * {@code removeFilter} leaves them. UI thread.
     */
    private boolean removing;

    private ColumnHeaderFilters(Table table, Supplier<ResultSet> listed, Services services) {
        this.table = table;
        this.listed = listed;
        this.services = services;
        display = table.getDisplay();
        filterIcon = FilterIcon.create(display);
        table.addListener(SWT.MenuDetect, this::onMenuDetect);
        stopChanges = services.filterState().addChangeListener(this::filtersChanged);
        stopCleared = services.filterState().addSlotClearedListener(this::slotCleared);
        stopClearAll = services.filterState().addClearAllListener(this::clearedAll);
        table.addListener(SWT.Dispose, event -> dispose());
    }

    /**
     * Has the header of {@code table} open the lists of values of its columns
     * and show the filter icon on the filtered ones; {@code listed} gives the
     * result set the table lists. Install it after the menu of the table, whose
     * listener sets the menu the header then suppresses.
     */
    static ColumnHeaderFilters install(Table table, Supplier<ResultSet> listed, Services services) {
        ColumnHeaderFilters filters = new ColumnHeaderFilters(table, listed, services);
        filters.updateIcons();
        return filters;
    }

    /**
     * Shows the filter icon on the header of each column with a filter, and
     * none on the others (also after the columns were made again). UI thread.
     */
    void updateIcons() {
        if (table.isDisposed()) {
            return;
        }
        ColumnFilters filters = ColumnFilters.of(services.filterState());
        for (TableColumn column : table.getColumns()) {
            if (column.getData() instanceof String field) {
                Image wanted = filters.isFiltered(field) ? filterIcon : null;
                if (column.getImage() != wanted) {
                    column.setImage(wanted);
                }
            }
        }
    }

    /** The case closed: the list goes, and the values checked in it are forgotten. UI thread. */
    void caseClosed() {
        closePopup();
        choices.clear();
    }

    /** The list open, or null (tests). UI thread. */
    ColumnValueListPopup popup() {
        return popup != null && !popup.isDisposed() ? popup : null;
    }

    /** The filters changed, on any thread: the icons follow on the UI thread. */
    private void filtersChanged() {
        if (!display.isDisposed()) {
            display.asyncExec(this::updateIcons);
        }
    }

    /**
     * The slot of the column filters lost its last filter, on any thread:
     * unless a list took the filter of its own column out, every column filter
     * was cleared, and the values checked in the lists are forgotten (legacy
     * {@code clearFilter} and {@code MetadataValueSearchList.clearSelectedValues}).
     */
    private void slotCleared(String key) {
        if (!FilterStateService.COLUMNS.equals(key) || display.isDisposed()) {
            return;
        }
        if (Display.getCurrent() == display && removing) {
            return;
        }
        display.asyncExec(() -> {
            if (!table.isDisposed()) {
                choices.clear();
            }
        });
    }

    /**
     * Every filter was cleared, on any thread ("Clear" of the filters panel,
     * also when no column filter was set, or the close of the case): the
     * values checked in the lists, also the ones "Filter" never applied, are
     * forgotten, as the legacy "clear all filters" button calls the
     * {@code clearFilter} of the header filters whatever they filter
     * ({@code ClearFilterButton.java:55-62},
     * {@code TableHeaderFilterManager.java:275-283}; audit of the wave 4
     * integration, 2026-12-12, which withdrew item (f) of the inventory
     * divergence DV-81).
     */
    private void clearedAll() {
        if (display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (!table.isDisposed()) {
                choices.clear();
            }
        });
    }

    /**
     * The right button on the header (the menu event at a point of the
     * header, as {@code Snippet311} of SWT finds it): the list of the values
     * of the column of a field, and no menu of the table anywhere on the
     * header. The key of the menu and the rows keep the menu of the table.
     */
    private void onMenuDetect(Event event) {
        if (event.detail != SWT.MENU_MOUSE) {
            return;
        }
        Point at = table.toControl(event.x, event.y);
        Rectangle area = table.getClientArea();
        if (at.y < area.y || at.y >= area.y + table.getHeaderHeight()) {
            return;
        }
        // as the legacy header, which has no menu of its own
        event.doit = false;
        int index = columnAt(at.x);
        if (index < 0) {
            return;
        }
        TableColumn column = table.getColumn(index);
        if (column.getData() instanceof String field && isFilterable(field)) {
            Rectangle span = spanOf(index);
            Point origin = table.toDisplay(span.x, area.y);
            open(column, field, new Rectangle(origin.x, origin.y, span.width, table.getHeaderHeight()));
        }
    }

    /** Whether the column of {@code field} has a list: every field but the score and the bookmarks. */
    static boolean isFilterable(String field) {
        return !ResultColumns.SCORE.equals(field) && !ResultColumns.BOOKMARK.equals(field);
    }

    /** The index of the column at {@code x} of the table, or -1. */
    private int columnAt(int x) {
        for (int index : table.getColumnOrder()) {
            Rectangle span = spanOf(index);
            if (x >= span.x && x < span.x + span.width) {
                return index;
            }
        }
        return -1;
    }

    /**
     * The left edge and the width of column {@code index} in the coordinates
     * of the table, scrolled: from the top row when the table has rows, else
     * from the widths of the columns in their order and the horizontal scroll.
     */
    private Rectangle spanOf(int index) {
        int width = table.getColumn(index).getWidth();
        if (table.getItemCount() > 0 && index > 0) {
            TableItem top = table.getItem(Math.max(0, table.getTopIndex()));
            Rectangle bounds = top.getBounds(index);
            return new Rectangle(bounds.x, 0, width, 0);
        }
        ScrollBar bar = table.getHorizontalBar();
        int left = bar == null ? 0 : -bar.getSelection();
        for (int column : table.getColumnOrder()) {
            if (column == index) {
                break;
            }
            left += table.getColumn(column).getWidth();
        }
        return new Rectangle(left, 0, width, 0);
    }

    /**
     * Opens the list of the values of {@code field} under {@code header} (the
     * cell of its header, in display coordinates) and counts them in a Job
     * over the rows the table lists, read from their own source.
     */
    private void open(TableColumn column, String field, Rectangle header) {
        closePopup();
        ResultSet shown = listed.get();
        CaseSession session = services.sessionManager().getSession();
        if (shown == null || session == null) {
            return;
        }
        MultiSearchResult rows = shown.engineOrder();
        IPEDMultiSource source = rows.getIPEDSource() instanceof IPEDMultiSource own ? own : session.getSource();
        ColumnFilters filters = ColumnFilters.of(services.filterState());
        // the texts checked on a source a near-live reload replaced are forgotten (their ords are of that source)
        Set<ValueCount> chosen = choices.of(field, source);
        ListActions actions = new ListActions(field, chosen);
        ColumnValueListPopup opened = new ColumnValueListPopup(table.getShell(), column.getText(), chosen,
                filters.isEmptyFilter(field), filters.isNonEmptyFilter(field), actions);
        actions.opened = opened;
        popup = opened;
        opened.open(header);

        String title = column.getText();
        Job count = new Job(title) {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    ColumnValueList list = ColumnValueList.count(source, rows, field);
                    display.asyncExec(() -> {
                        if (popup == opened && !opened.isDisposed()) {
                            opened.show(list);
                        }
                    });
                    return Status.OK_STATUS;
                } catch (IOException | RuntimeException e) {
                    if (services.sessionManager().getSession() != session) {
                        // the case closed or changed while the values were counted
                        LOGGER.debug("Values of column {} not counted: {}", field, e.toString());
                    } else {
                        LOGGER.warn("The values of column {} could not be counted", field, e);
                    }
                    return Status.CANCEL_STATUS;
                }
            }

            @Override
            public boolean belongsTo(Object family) {
                return family == ColumnValueListPopup.FAMILY;
            }
        };
        count.setSystem(true);
        count.schedule();
    }

    private void closePopup() {
        if (popup != null) {
            popup.close();
            popup = null;
        }
    }

    /** Takes the filter of {@code field} out, keeping the values checked in the other lists. UI thread. */
    private void removeOwn(String field) {
        removing = true;
        try {
            ColumnFilters.remove(services.filterState(), field);
        } finally {
            removing = false;
        }
    }

    private void dispose() {
        closePopup();
        stopChanges.run();
        stopCleared.run();
        stopClearAll.run();
        if (!filterIcon.isDisposed()) {
            filterIcon.dispose();
        }
    }

    /** What the controls of the list of one column do; each one closes the list and lists the results again. */
    private final class ListActions implements ColumnValueListPopup.Actions {

        private final String field;
        private final Set<ValueCount> chosen;
        /** The list these actions belong to, set once it is made. */
        ColumnValueListPopup opened;

        ListActions(String field, Set<ValueCount> chosen) {
            this.field = field;
            this.chosen = chosen;
        }

        /** "Empty" ({@code MetadataValueSearchList.java:63-75}). */
        @Override
        public void empty(boolean checked) {
            presence(checked, false);
        }

        /** "Non empty" ({@code :81-93}). */
        @Override
        public void nonEmpty(boolean checked) {
            presence(checked, true);
        }

        /**
         * Checked, the filter of the items with ({@code nonEmpty}) or without
         * the field takes the place of the filter of the column; unchecked, the
         * column loses its filter (legacy {@code removeEmptyFilter} and
         * {@code removeNonEmptyFilter}).
         */
        private void presence(boolean checked, boolean nonEmpty) {
            opened.close();
            CaseSession session = services.sessionManager().getSession();
            if (session == null) {
                return;
            }
            if (checked) {
                ColumnFilter filter;
                try {
                    filter = nonEmpty ? ColumnFilters.nonEmpty(session.getSource(), field)
                            : ColumnFilters.empty(session.getSource(), field);
                } catch (Exception e) {
                    // an expression the parser refuses: nothing filtered (DV-80)
                    LOGGER.warn("The {} filter of {} could not be made; nothing filtered",
                            nonEmpty ? "non empty" : "empty", field, e);
                    return;
                }
                ColumnFilters.set(services.filterState(), filter);
            } else {
                removeOwn(field);
            }
            SearchJobs.refresh(services.searchService());
        }

        /**
         * "Filter" ({@code :116-130}): the values checked, or none, which takes
         * the filter of the column out. The filter of the values reads the
         * terms of the chosen texts, so it is made in a Job, before the
         * listing; a case closed or changed meanwhile gets nothing, since the
         * close cleared the column filters and the values belong to the case
         * of the list.
         */
        @Override
        public void filter(ColumnValueList list) {
            opened.close();
            // the legacy clone of the checked values, in the order of their set
            List<ValueCount> snapshot = new ArrayList<>(chosen);
            if (snapshot.isEmpty()) {
                removeOwn(field);
                SearchJobs.refresh(services.searchService());
                return;
            }
            CaseSession session = services.sessionManager().getSession();
            if (session == null) {
                return;
            }
            Job job = new Job(Messages.getString("FieldValuePopupMenu.Filter")) { //$NON-NLS-1$
                @Override
                protected IStatus run(IProgressMonitor monitor) {
                    try {
                        ColumnFilter.Values filter = list.filterOf(snapshot);
                        if (services.sessionManager().getSession() != session) {
                            LOGGER.debug("The case closed or changed before the filter of column {} was set", field);
                            return Status.CANCEL_STATUS;
                        }
                        ColumnFilters.set(services.filterState(), filter);
                    } catch (IOException | RuntimeException e) {
                        if (services.sessionManager().getSession() != session) {
                            // the source of the list closed with its case
                            LOGGER.debug("Filter of column {} not made: the case closed or changed: {}", field,
                                    e.toString());
                        } else {
                            LOGGER.warn("The filter of the values of column {} could not be made; nothing filtered",
                                    field, e);
                        }
                        return Status.CANCEL_STATUS;
                    }
                    SearchJobs.refresh(services.searchService());
                    return Status.OK_STATUS;
                }

                @Override
                public boolean belongsTo(Object family) {
                    return family == ColumnValueListPopup.FAMILY;
                }
            };
            job.setSystem(true);
            job.schedule();
        }

        /** "Clear" ({@code :136-142}): nothing checked, and no filter of the column. */
        @Override
        public void clear() {
            opened.close();
            chosen.clear();
            removeOwn(field);
            SearchJobs.refresh(services.searchService());
        }
    }
}
