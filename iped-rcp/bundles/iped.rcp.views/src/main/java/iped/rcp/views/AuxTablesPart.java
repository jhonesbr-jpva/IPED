package iped.rcp.views;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.apache.lucene.document.Document;
import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemIcons;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.bookmarks.BookmarkIcons;
import iped.rcp.views.common.ExternalOpenUi;
import iped.rcp.views.common.IconSizes;
import iped.rcp.views.common.ItemIconImages;
import iped.utils.LocalizedFormat;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * Auxiliary tables part (task T019, FR-007): subitems, parent item,
 * duplicates and reference tables synchronized with the current selection.
 * The Lucene queries are exact ports of the legacy table models
 * ({@code SubitemTableModel}, {@code ParentTableModel},
 * {@code DuplicatesTableModel}, {@code ReferencingTableModel},
 * {@code ReferencedByTableModel}); searches run in a Job off the UI thread.
 *
 * <p>
 * Display is capped at {@value #MAX_ROWS} rows per table in this increment
 * (tab titles always show the real totals) — recorded in the parity
 * inventory.
 *
 * <p>
 * The cells render as the legacy {@code TableCellRenderer} renders the
 * auxiliary tables (task T110): a bookmark icon column with the icon of the
 * colors of the item's bookmarks and their names as the tooltip
 * ({@code BaseTableModel} column {@code $BookmarkIcon}), and the icon of each
 * item beside its name ({@link ItemIcons}).
 *
 * <p>
 * Each row has the check box of the legacy {@code BaseTableModel} column 1
 * (task T172): the checked state of its item, the same state as the check
 * column of the results table and the check boxes of the gallery
 * ({@link BookmarkService}). A click sets it, and every view shows it.
 *
 * <p>
 * Task T151 (inventory TA-01..TA-04): the rows come in the order of the legacy
 * tables ({@code BaseTableModel.listItems}): sorted by name, the duplicates by
 * path, with the query run as built ({@code setRewritequery(false)}); the
 * sequence column counts them without separators, as the legacy row counter;
 * and each tab title has the legacy form: the subitems and the duplicates with
 * the count before the title, the parent tab without a count, the references
 * tabs with the count after it ({@code onListItemsResultsComplete} of each
 * model).
 *
 * <p>
 * Task T134 (inventory TA-05): an item chosen in the "referenced by" tab is
 * shown with the request that its preview scrolls to the entry of the item
 * whose references are listed ({@link RelatedItemsQueries#referencedByScrollName},
 * legacy {@code ReferencedByTableModel.java:61-75}): the request goes to the
 * application context right before the selection ({@link ViewerScroll}).
 *
 * <p>
 * Task T258: a refresh still under way when the case closes ends as a
 * cancellation ({@link #failed}) and leaves the tabs alone: the close empties
 * them, with the shared selection ({@code UiEventsAddon}).
 */
public class AuxTablesPart {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuxTablesPart.class);

    private static final int MAX_ROWS = 1000;

    /** Row data key of the bookmark names, the tooltip of the bookmark icon (task T110). */
    public static final String BOOKMARK_NAMES_KEY = "iped.rcp.views.aux.bookmarkNames";

    /** Column of the bookmark icon (task T110). */
    public static final int BOOKMARK_ICON_COLUMN = 1;

    /** Column of the name, with the item icon (task T110). */
    public static final int NAME_COLUMN = 2;

    private static final int SEQ_COLUMN = 0;
    private static final int PATH_COLUMN = 3;

    /** Width of the sequence column, which also holds the check box (task T172). */
    private static final int SEQ_COLUMN_WIDTH = 70;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private MPart part;

    @Inject
    private ESelectionService selectionService;

    @Inject
    private MApplication application;

    @Inject
    private BookmarkService bookmarkService;

    @Inject
    private IEventBroker eventBroker;

    /** The topics of the tables (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    private CTabFolder folder;
    private final List<AuxTab> tabs = new ArrayList<>();
    private final AtomicLong refreshStamp = new AtomicLong();

    /**
     * The last selection the part took (task T234), also the one e4 gives it
     * before {@link #createComposite}: e4 injects the selection of the moment
     * before the tabs exist and then only each change of it, so a part made
     * after an item was highlighted (its tab brought to the front for the
     * first time, "Restore layout") lists that item once its tabs are made.
     * {@code null} there when the selection of the moment is one the part does
     * not take: the tabs then list the last selection of a results view (task
     * T256). UI thread.
     */
    private SelectionContext lastSelection;

    /** Icons beside the names (task T110). */
    private ItemIconImages itemIcons;

    @PostConstruct
    public void createComposite(Composite parent) {
        parent.setLayout(new FillLayout());
        folder = new CTabFolder(parent, SWT.BORDER | SWT.BOTTOM);
        itemIcons = new ItemIconImages(parent.getDisplay());
        folder.addListener(SWT.Dispose, event -> {
            itemIcons.dispose();
            for (AuxTab tab : tabs) {
                tab.disposeIcons();
            }
        });

        // the query ports of the legacy table models are in RelatedItemsQueries (T046), so the
        // check-with-related shortcuts share the exact same queries
        tabs.add(new AuxTab("SubitemTableModel.Subitens", RelatedItemsQueries::subitems, BasicProps.NAME,
                TitleForm.COUNT_FIRST, false));
        tabs.add(new AuxTab("ParentTableModel.ParentCount", RelatedItemsQueries::parent, BasicProps.NAME,
                TitleForm.NO_COUNT, false));
        tabs.add(new AuxTab("DuplicatesTableModel.Duplicates", RelatedItemsQueries::duplicates, BasicProps.PATH,
                TitleForm.RAW_COUNT_FIRST, false));
        tabs.add(new AuxTab("ReferencesTab.Title", RelatedItemsQueries::referencing, BasicProps.NAME,
                TitleForm.COUNT_LAST, false));
        // the preview of an item chosen here scrolls to the entry of the item (task T134)
        tabs.add(new AuxTab("ReferencedByTab.Title", RelatedItemsQueries::referencedBy, BasicProps.NAME,
                TitleForm.COUNT_LAST, true));

        for (AuxTab tab : tabs) {
            tab.create(folder);
        }
        folder.setSelection(0);
        // "Icon size" (task T153): the names take a new size at once
        Runnable stopIconSize = IconSizes.addListener(IconSizes.TABLES, this::applyIconSize);
        folder.addListener(SWT.Dispose, event -> stopIconSize.run());

        // T195: the topic through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while it was being
        // delivered); the cells read the bookmarks when they are drawn
        subscriptions = new UiEventSubscriptions(eventBroker).on(UiEventTopics.BOOKMARKS_CHANGED, Object.class,
                this::onBookmarksChanged);

        // T234: the item highlighted before the part was made, as the legacy
        // tables list each item selected from the start of the UI
        // (FileProcessor.java:187-198); without a selection the tabs stay empty
        SelectionContext highlighted = lastSelection;
        if (highlighted == null) {
            // T256: the shared selection is the chat of "Go to chat" or an item of
            // these tables, or there is none: the item a results view selected
            // last, whose related items the legacy tables keep then, because only
            // the results table lists them (ResultTableListener.java:146; the
            // chat, MenuListener.java:488, and the items of these tables go to the
            // viewers alone)
            ResultSelectionLink.LinkedRows linked = ResultSelectionLink.lastSelected(null);
            highlighted = linked == null ? null : linked.selection();
        }
        if (highlighted != null) {
            list(highlighted);
        }
    }

    /** The part goes: no event reaches it any more (task T195). */
    @PreDestroy
    void unsubscribe() {
        if (subscriptions != null) {
            subscriptions.close();
        }
    }

    /**
     * Shows the names with icons of the size "Icon size" set (task T153,
     * legacy {@code App.updateIconContainersUI}, which also sets the row
     * height and the width of the bookmark icon column of the auxiliary
     * tables): new icons and the rows made again, because the native table
     * keeps the size of its first image (on Windows, emptying the table
     * releases its image list, and the rows take the height of the new
     * icons). UI thread.
     */
    private void applyIconSize() {
        if (folder == null || folder.isDisposed()) {
            return;
        }
        ItemIconImages previous = itemIcons;
        itemIcons = new ItemIconImages(folder.getDisplay());
        for (AuxTab tab : tabs) {
            tab.applyIconSize();
        }
        previous.dispose();
    }

    /**
     * Selection sync: refresh all aux tables for the new active item. The
     * selection e4 gives before the tabs exist is kept and listed by
     * {@link #createComposite} (task T234), which lists the last selection of a
     * results view in place of one the part does not take (task T256).
     */
    @Inject
    @Optional
    public void onSelectionChanged(
            @Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext selection) {
        if (selection != null && part.getElementId().equals(selection.originPartId())) {
            return; // no echo
        }
        if (selection != null && NavigationActions.GO_TO_CHAT_ORIGIN.equals(selection.originPartId())) {
            // "Go to chat" shows the chat in the viewers only, as the legacy
            // FileProcessor without listRelated (MenuListener.java:476-491):
            // the related items stay those of the message (task T153)
            return;
        }
        lastSelection = selection;
        if (folder == null || folder.isDisposed()) {
            // before the tabs exist (createComposite lists it) or once the part went
            return;
        }
        list(selection);
    }

    /** Lists the related items of the active item of {@code selection} in every tab (none: the tabs empty). */
    private void list(SelectionContext selection) {
        ItemId active = selection == null ? null : selection.activeItem();
        long stamp = refreshStamp.incrementAndGet();
        if (active == null) {
            for (AuxTab tab : tabs) {
                tab.show(stamp, "", List.of(), 0, null);
            }
            return;
        }
        // the session the item is of: the case may close, or another one open, under the Job (T258)
        CaseSession session = sessionManager.getSession();
        Job job = Job.create("aux-tables-refresh", (IProgressMonitor monitor) -> {
            try {
                refresh(session, stamp, active);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return failed(session, e);
            }
        });
        job.setSystem(true);
        job.schedule();
    }

    /**
     * The status of a refresh over {@code session} that failed with {@code e}
     * (task T258); the tabs stay as they are. It is a cancellation when the case
     * was closed or replaced meanwhile: a {@link SessionClosedException}, or any
     * failure once {@code session} is no longer the open one, most likely the
     * read of its closed index. That read fails in more than one form: the
     * {@code AlreadyClosedException} of Lucene comes alone or as the cause of
     * what a search over several threads throws. Any other failure is logged as
     * a warning.
     */
    private IStatus failed(CaseSession session, Exception e) {
        if (e instanceof SessionClosedException || sessionManager.getSession() != session) {
            LOGGER.debug("Aux tables refresh canceled: the case session was closed or replaced", e);
            return Status.CANCEL_STATUS;
        }
        LOGGER.warn("Aux tables refresh failed", e);
        return Status.OK_STATUS; // aux views degrade silently
    }

    private void refresh(CaseSession session, long stamp, ItemId active) throws Exception {
        if (session == null || sessionManager.getSession() != session) {
            throw new SessionClosedException("The case session was closed before the related items were listed");
        }
        // one source for the whole refresh: a near-live reload replaces the source of the session, and
        // the replaced one stays open until the next reload
        IPEDMultiSource source = session.getSource();
        int luceneId = source.getLuceneId(new iped.engine.data.ItemId(active.sourceId(), active.id()));
        Document doc = source.getReader().document(luceneId);
        for (AuxTab tab : tabs) {
            if (stamp != refreshStamp.get()) {
                return; // a newer selection superseded this refresh
            }
            Query query = tab.queryFactory.create(source, doc);
            if (query == null) {
                tab.show(stamp, "", List.of(), 0, doc);
                continue;
            }
            // legacy BaseTableModel.listItems: sorted, the query as built
            IPEDSearcher searcher = new IPEDSearcher(source, query, tab.sortField);
            searcher.setRewritequery(false);
            MultiSearchResult result = searcher.multiSearch();
            List<Row> rows = new ArrayList<>(Math.min(result.getLength(), MAX_ROWS));
            Set<String> fieldsToLoad = new HashSet<>(Set.of(BasicProps.NAME, BasicProps.PATH, BasicProps.CONTENTTYPE));
            fieldsToLoad.addAll(ItemIcons.FIELDS);
            for (int i = 0; i < result.getLength() && i < MAX_ROWS; i++) {
                IItemId itemId = result.getItem(i);
                Document rowDoc = source.getReader().document(source.getLuceneId(itemId), fieldsToLoad);
                // the legacy row counter shows the number as it is (BaseTableModel column 0)
                rows.add(new Row(new ItemId(itemId.getSourceId(), itemId.getId()), String.valueOf(i + 1),
                        rowDoc.get(BasicProps.NAME), rowDoc.get(BasicProps.PATH), ItemIcons.forDocument(rowDoc),
                        rowDoc.get(BasicProps.CONTENTTYPE)));
            }
            tab.show(stamp, tab.titleForm.count(result.getLength()), rows, result.getLength(), doc);
        }
    }

    /**
     * The bookmarks of the items changed (here, in the results views or in
     * the bookmark manager): the bookmark icons show them anew, as the legacy
     * cells read the bookmarks on each paint.
     */
    private void onBookmarksChanged(Object payload) {
        if (folder == null || folder.isDisposed()) {
            return;
        }
        for (AuxTab tab : tabs) {
            tab.refreshBookmarks();
        }
    }

    /**
     * One row of an auxiliary table, read off the UI thread; {@code mediaType}
     * picks the entry its preview scrolls to in the "referenced by" tab (task
     * T134).
     */
    private record Row(ItemId id, String seq, String name, String path, ItemIcons.Icon icon, String mediaType) {
    }

    /**
     * Publishes the selected related item so the content viewers update, like
     * {@code ResultsTablePart}/{@code GalleryPart}. Sets the shared key too (the
     * {@code UiEventsAddon} takes the selections of the active part of the
     * window only, task T253); the own-origin echo guard in
     * {@link #onSelectionChanged} stops the aux tables from refreshing
     * themselves into a loop.
     *
     * <p>
     * With {@code scrollName}, the name of the entry the preview of the
     * selected item scrolls to (the "referenced by" tab, task T134), the
     * request goes to the application context before the selection is
     * published anywhere, which the viewers take with it ({@link ViewerScroll}):
     * also before the e4 selection service, which hands the selection of the
     * active part over at once to its listeners, among them the
     * {@code UiEventsAddon}, which sets the shared key (task T253).
     */
    private void publishSelection(Table table, Function<TableItem, String> scrollName) {
        TableItem[] selection = table.getSelection();
        List<ItemId> selected = new ArrayList<>(selection.length);
        TableItem activeRow = null;
        for (TableItem item : selection) {
            if (item.getData() instanceof ItemId id) {
                selected.add(id);
                if (activeRow == null) {
                    activeRow = item;
                }
            }
        }
        if (selected.isEmpty()) {
            return;
        }
        ItemId active = selected.get(0);
        SelectionContext context = new SelectionContext(active, selected, part.getElementId());
        // the scroll request first: it is for this very selection (ViewerScroll
        // matches it by identity), and any publication below may reach the
        // viewers at once
        String name = scrollName == null ? null : scrollName.apply(activeRow);
        application.getContext().set(ViewerScroll.KEY, ViewerScroll.of(context, ViewerScroll.byName(name)));
        selectionService.setSelection(context);
        application.getContext().set(UiEventTopics.SELECTION_KEY, context);
    }

    /**
     * Where a tab title shows the count of its rows (task T151), as each
     * legacy model writes it in {@code onListItemsResultsComplete}.
     */
    private enum TitleForm {
        /** {@code SubitemTableModel}: the count formatted, then the title. */
        COUNT_FIRST,
        /** {@code DuplicatesTableModel}: the count as it is, then the title. */
        RAW_COUNT_FIRST,
        /** {@code ParentTableModel}: the title alone. */
        NO_COUNT,
        /** {@code ReferencingTableModel}, {@code ReferencedByTableModel}: the title, then the count as it is. */
        COUNT_LAST;

        /** The count as this form writes it. */
        String count(int total) {
            return this == COUNT_FIRST ? LocalizedFormat.format(total) : String.valueOf(total);
        }

        /** The title with {@code count} (empty: no rows, the title alone, as the legacy reset title). */
        String title(String base, String count) {
            if (count.isEmpty() || this == NO_COUNT) {
                return base;
            }
            return this == COUNT_LAST ? base + " " + count : count + " " + base;
        }
    }

    /** One tab: localized title + query factory + result table. */
    private final class AuxTab {

        private final String titleKey;
        private final QueryFactory queryFactory;
        /** The field the rows are sorted by (legacy {@code BaseTableModel.sortResultsBy}). */
        private final String sortField;
        private final TitleForm titleForm;
        /** The preview of a chosen row scrolls to the entry of the listed item (the "referenced by" tab, task T134). */
        private final boolean scrollsToReference;
        /**
         * The document of the item whose related items the rows are (legacy
         * {@code BaseTableModel.refDoc}), or {@code null}. UI thread.
         */
        private Document refDoc;
        private CTabItem tabItem;
        private Table table;
        /** Bookmark icons of the rows shown, renewed with the rows. */
        private BookmarkIcons bookmarkIcons;
        /** The rows shown, made again for a new icon size (task T153). UI thread. */
        private List<Row> shownRows = List.of();
        private TableColumn seqColumn;
        private TableColumn bookmarkIconColumn;

        AuxTab(String titleKey, QueryFactory queryFactory, String sortField, TitleForm titleForm,
                boolean scrollsToReference) {
            this.titleKey = titleKey;
            this.queryFactory = queryFactory;
            this.sortField = sortField;
            this.titleForm = titleForm;
            this.scrollsToReference = scrollsToReference;
        }

        void create(CTabFolder parent) {
            tabItem = new CTabItem(parent, SWT.NONE);
            tabItem.setText(title(""));
            // the platform check box of each row renders in the first column,
            // beside the sequence (T172)
            table = new Table(parent, SWT.BORDER | SWT.FULL_SELECTION | SWT.CHECK);
            table.setHeaderVisible(true);
            bookmarkIcons = new BookmarkIcons(table.getDisplay());
            // on Windows the first column of a table with images keeps the
            // room of an image (T110)
            seqColumn = new TableColumn(table, SWT.RIGHT);
            // legacy BaseTableModel column $BookmarkIcon (T110)
            bookmarkIconColumn = new TableColumn(table, SWT.LEFT);
            setIconColumnWidths();
            TableColumn name = new TableColumn(table, SWT.LEFT);
            name.setText(ResultColumns.labelOf(BasicProps.NAME));
            name.setWidth(250);
            TableColumn path = new TableColumn(table, SWT.LEFT);
            path.setText(ResultColumns.labelOf(BasicProps.PATH));
            path.setWidth(500);
            // the bookmark names as the tooltip of the bookmark icon (legacy
            // TableCellRenderer.java:72-81)
            table.addListener(SWT.MouseMove, e -> {
                TableItem row = table.getItem(new Point(e.x, e.y));
                String tip = null;
                if (row != null && row.getBounds(BOOKMARK_ICON_COLUMN).contains(e.x, e.y)
                        && row.getData(BOOKMARK_NAMES_KEY) instanceof String names) {
                    tip = names;
                }
                if (!Objects.equals(tip, table.getToolTipText())) {
                    table.setToolTipText(tip);
                }
            });
            table.addListener(SWT.MouseExit, e -> table.setToolTipText(null));
            // Selecting a related item drives the content viewers, like the
            // results table (legacy: the aux tables share the viewer); its
            // check box sets the checked state of the item only (T172)
            table.addListener(SWT.Selection, e -> {
                if (e.detail == SWT.CHECK) {
                    onCheck((TableItem) e.item);
                } else {
                    publishSelection(table, scrollsToReference ? this::scrollNameOf : null);
                }
            });
            // double click opens the item externally, as in the results
            // table (T127, legacy BaseTableModel.java:121-125)
            table.addListener(SWT.MouseDoubleClick, e -> {
                TableItem row = e.button == 1 ? table.getItem(new Point(e.x, e.y)) : null;
                if (row != null && row.getData() instanceof ItemId itemId) {
                    ExternalOpenUi.openItem(table.getShell(), itemId, sessionManager);
                }
            });
            tabItem.setControl(table);
        }

        void show(long stamp, String countLabel, List<Row> rows, int total, Document listedDoc) {
            uiSync.asyncExec(() -> {
                if (table.isDisposed() || stamp != refreshStamp.get()) {
                    return;
                }
                refDoc = listedDoc;
                fill(rows);
                tabItem.setText(title(total > 0 ? countLabel : ""));
            });
        }

        /**
         * The name of the entry of the listed item in the preview of the item
         * of {@code row} (task T134; legacy {@code ReferencedByTableModel.valueChanged}),
         * or {@code null}. UI thread.
         */
        private String scrollNameOf(TableItem row) {
            if (row == null || row.isDisposed()) {
                return null;
            }
            int index = table.indexOf(row);
            String mediaType = index >= 0 && index < shownRows.size() ? shownRows.get(index).mediaType() : null;
            return RelatedItemsQueries.referencedByScrollName(refDoc, mediaType);
        }

        /** Lists {@code rows}, with new bookmark icons. UI thread. */
        private void fill(List<Row> rows) {
            shownRows = rows;
            BookmarkIcons previous = bookmarkIcons;
            bookmarkIcons = new BookmarkIcons(table.getDisplay());
            table.setRedraw(false);
            table.removeAll();
            for (Row row : rows) {
                TableItem item = new TableItem(table, SWT.NONE);
                item.setText(SEQ_COLUMN, row.seq() == null ? "" : row.seq());
                item.setText(NAME_COLUMN, row.name() == null ? "" : row.name());
                item.setImage(NAME_COLUMN, itemIcons.get(row.icon()));
                item.setText(PATH_COLUMN, row.path() == null ? "" : row.path());
                item.setData(row.id()); // ItemId for selection publishing
                showBookmarks(item);
                showChecked(item);
            }
            table.setRedraw(true);
            previous.dispose();
        }

        /**
         * The rows shown made again with the icons of the new size, keeping
         * the highlighted rows and the scroll position (task T153). UI thread.
         */
        void applyIconSize() {
            if (table == null || table.isDisposed()) {
                return;
            }
            int[] highlighted = table.getSelectionIndices();
            int top = table.getTopIndex();
            setIconColumnWidths();
            fill(shownRows);
            table.setSelection(highlighted);
            table.setTopIndex(top);
        }

        /**
         * The widths that follow the icon size: on Windows the first column
         * of a table with images keeps the room of an image (T110), and the
         * bookmark icon column fits an icon.
         */
        private void setIconColumnWidths() {
            int size = IconSizes.get(IconSizes.TABLES);
            seqColumn.setWidth(SEQ_COLUMN_WIDTH + ("win32".equals(SWT.getPlatform()) ? size : 0));
            bookmarkIconColumn.setWidth(size + 8);
        }

        /** Shows the current bookmarks and checked state of every row. UI thread. */
        void refreshBookmarks() {
            if (table == null || table.isDisposed()) {
                return;
            }
            BookmarkIcons previous = bookmarkIcons;
            bookmarkIcons = new BookmarkIcons(table.getDisplay());
            for (TableItem item : table.getItems()) {
                showBookmarks(item);
                showChecked(item);
            }
            previous.dispose();
        }

        /**
         * The check box of a row (task T172): the checked state of its item,
         * as the legacy {@code BaseTableModel.getValueAt} reads it for column
         * 1 ({@code BaseTableModel.java:85-87}).
         */
        private void showChecked(TableItem item) {
            boolean checked = false;
            if (item.getData() instanceof ItemId id) {
                try {
                    checked = bookmarkService.isChecked(id);
                } catch (RuntimeException e) {
                    // the case is closing: the rows go away with the next selection
                    LOGGER.debug("Checked state of an auxiliary table row unavailable", e);
                }
            }
            item.setChecked(checked);
        }

        /**
         * A click on the check box of a row (task T172, legacy
         * {@code BaseTableModel.setValueAt}, {@code BaseTableModel.java:71-76}):
         * sets the checked state of its item. {@link BookmarkService} saves it
         * and posts {@code bookmarks/CHANGED}, so the results table, the
         * gallery and the auxiliary tables show it, as the legacy
         * {@code BookmarksController.updateUISelection} repaints every table
         * view. As in the check column of the results table, the check event
         * itself publishes no selection.
         */
        private void onCheck(TableItem item) {
            if (item == null || item.isDisposed()) {
                return;
            }
            if (!(item.getData() instanceof ItemId id)) {
                item.setChecked(false);
                return;
            }
            try {
                bookmarkService.setChecked(id, item.getChecked());
            } catch (RuntimeException e) {
                // the case is closing: the box shows the state the item keeps
                LOGGER.debug("Checked state of an auxiliary table row not set", e);
                showChecked(item);
            }
        }

        /**
         * The bookmark icon of a row (legacy {@code BookmarkIcon.getIcon}: one
         * color, or a slice per bookmark) and its tooltip, the names joined
         * by " | " with "|" doubled ({@code Util.concatStrings(names, true)}).
         */
        private void showBookmarks(TableItem item) {
            item.setImage(BOOKMARK_ICON_COLUMN, null);
            item.setData(BOOKMARK_NAMES_KEY, null);
            if (!(item.getData() instanceof ItemId id)) {
                return;
            }
            List<String> names;
            List<Integer> colors = new ArrayList<>();
            List<String> escaped = new ArrayList<>();
            try {
                names = bookmarkService.getBookmarksOf(id);
                for (String name : names) {
                    colors.add(BookmarkColors.orDefault(bookmarkService.getColor(name)));
                    escaped.add(name.replace("|", "||"));
                }
            } catch (RuntimeException e) {
                // the case is closing: the rows go away with the next selection
                LOGGER.debug("Bookmarks of an auxiliary table row unavailable", e);
                return;
            }
            if (names.isEmpty()) {
                return;
            }
            item.setImage(BOOKMARK_ICON_COLUMN, bookmarkIcons.get(colors, table.getForeground().getRGB()));
            item.setData(BOOKMARK_NAMES_KEY, String.join(" | ", escaped));
        }

        void disposeIcons() {
            if (bookmarkIcons != null) {
                bookmarkIcons.dispose();
            }
        }

        private String title(String count) {
            return titleForm.title(Messages.getString(titleKey).trim(), count);
        }
    }

    /** The query of a tab for the item of {@code doc}, a document of {@code source}; {@code null}: no rows. */
    @FunctionalInterface
    private interface QueryFactory {
        Query create(IPEDMultiSource source, Document doc) throws Exception;
    }
}
