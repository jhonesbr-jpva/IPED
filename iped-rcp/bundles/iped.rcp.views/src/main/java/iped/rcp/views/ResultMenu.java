package iped.rcp.views;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;
import iped.rcp.views.bookmarks.BoundKeys;
import iped.rcp.views.common.ExternalOpenUi;
import iped.rcp.views.export.ExportActions;
import iped.rcp.views.report.ReportWizard;
import iped.rcp.views.similarity.SimilarityActions;

/**
 * The context menu of the results views (task T170, inventory GA-06,
 * FR-007/FR-008): the results table and the gallery open the same menu, built
 * here, with the same items and the same enablement, over the items
 * highlighted in the view the menu opens on. In the legacy UI the gallery
 * passes its mouse releases to the listeners of the results table
 * ({@code GalleryListener.java:87-92}), which shows the {@code MenuClass} of
 * the highlighted item at the point of the click
 * ({@code ResultTableListener.java:155-171,186-205}); an item added here
 * reaches both views.
 *
 * <p>
 * The items act on the highlighted rows of the result set the view lists
 * (task T168, {@link SelectionCarry}), read when the menu shows and when an
 * item is chosen. The export of properties and the columns dialog act on the
 * columns of the results table, also from the gallery, as in the legacy UI:
 * the table registers them ({@link #registerTableColumns}); while it does not
 * exist yet (e4 creates a part of a stack when it is first shown) they are
 * the saved columns, which the table reads when it is created.
 */
public final class ResultMenu {

    /** SWTBot id of the "open view file" item (task T127). */
    public static final String OPEN_VIEW_FILE_WIDGET_ID = "iped.rcp.views.results.openViewFile";

    /** SWTBot id of the "check highlighted items" item (task T170). */
    public static final String CHECK_WIDGET_ID = "iped.rcp.views.results.checkHighlighted";

    /** SWTBot id of the "uncheck highlighted items" item (task T170). */
    public static final String UNCHECK_WIDGET_ID = "iped.rcp.views.results.uncheckHighlighted";

    /** The view a menu opens on. */
    public interface Source {

        /** The result set the view lists, or {@code null}. */
        ResultSet shown();

        /**
         * The highlighted rows of {@link #shown()}, ascending and in its range:
         * the items the menu acts on.
         */
        int[] highlightedRows();

        /** Shows the checked states anew (UI thread). */
        void repaint();
    }

    /** The columns of the results table, which the menus of every results view act on. */
    public interface Columns {

        /** The fields of the visible columns, in order: the properties the export writes. */
        List<String> visibleFields();

        /** Opens the columns dialog over the columns and applies what it changed. UI thread. */
        void manage(Shell shell);
    }

    /** The services the items act through. */
    public record Services(SearchService searchService, BookmarkService bookmarkService,
            FilterStateService filterState, ICaseSessionManager sessionManager, MApplication application,
            UISynchronize uiSync) {
    }

    /** The columns of the live results tables; the last one registered wins. */
    private static final List<Columns> TABLE_COLUMNS = new CopyOnWriteArrayList<>();

    private ResultMenu() {
    }

    /** The results table offers its columns to the menus of the results views. */
    public static void registerTableColumns(Columns columns) {
        TABLE_COLUMNS.add(columns);
    }

    /** The results table is gone. */
    public static void unregisterTableColumns(Columns columns) {
        TABLE_COLUMNS.remove(columns);
    }

    /**
     * Opens the columns dialog over {@code columns}, with the field groups of
     * the open case, as the legacy dialog computes them when it opens (index
     * metadata already in memory).
     *
     * @return whether the columns changed (OK)
     */
    public static boolean openColumnsDialog(Shell shell, ResultColumns columns, ICaseSessionManager sessionManager) {
        CaseSession session = sessionManager.getSession();
        ColumnsConfigDialog dialog = new ColumnsConfigDialog(shell, columns,
                FieldGroups.of(session == null ? null : session.getSource()));
        return dialog.open() == ColumnsConfigDialog.OK;
    }

    /**
     * Builds the menu of {@code control} and sets it as its pop-up menu, which
     * SWT shows at the point of the right click.
     */
    public static Menu create(Control control, Source source, Services services) {
        ICaseSessionManager sessionManager = services.sessionManager();
        BookmarkService bookmarkService = services.bookmarkService();
        SearchService searchService = services.searchService();
        FilterStateService filterState = services.filterState();
        UISynchronize uiSync = services.uiSync();
        Menu menu = new Menu(control);

        // legacy MenuClass.java:69-77: the top items, with the key that does
        // the same (Space toggles, these set; T170, from the T153 list)
        String space = "\t" + Messages.getString("RcpKey.Space"); //$NON-NLS-1$ //$NON-NLS-2$
        MenuItem check = new MenuItem(menu, SWT.PUSH);
        check.setText(Messages.getString("MenuClass.CheckHighlighted") + space);
        check.setData(SearchBarPart.SWTBOT_KEY, CHECK_WIDGET_ID);
        check.addListener(SWT.Selection, event -> CheckActions.setChecked(source.highlightedRows(), source.shown(),
                true, bookmarkService, source::repaint, uiSync));
        MenuItem uncheck = new MenuItem(menu, SWT.PUSH);
        uncheck.setText(Messages.getString("MenuClass.UnCheckHighlighted") + space);
        uncheck.setData(SearchBarPart.SWTBOT_KEY, UNCHECK_WIDGET_ID);
        uncheck.addListener(SWT.Selection, event -> CheckActions.setChecked(source.highlightedRows(), source.shown(),
                false, bookmarkService, source::repaint, uiSync));

        new MenuItem(menu, SWT.SEPARATOR);

        MenuItem export = new MenuItem(menu, SWT.PUSH);
        export.setText(Messages.getString("MenuClass.ExportItens"));
        export.addListener(SWT.Selection,
                event -> ExportActions.exportSelectedItems(control.getShell(), items(source), sessionManager));

        MenuItem exportProps = new MenuItem(menu, SWT.PUSH);
        exportProps.setText(Messages.getString("MenuClass.ExportProps.Highlighed"));
        exportProps.addListener(SWT.Selection, event -> ExportActions.exportSelectedProperties(control.getShell(),
                items(source), tableColumns(sessionManager).visibleFields(), sessionManager));

        new MenuItem(menu, SWT.SEPARATOR);

        MenuItem bookmarks = new MenuItem(menu, SWT.PUSH);
        bookmarks.setText(Messages.getString("MenuClass.ManageBookmarks"));
        bookmarks.addListener(SWT.Selection, event -> new BookmarkManagerDialog(control.getShell(), bookmarkService,
                () -> items(source), BoundKeys.of(services.application())).open());

        MenuItem manageColumns = new MenuItem(menu, SWT.PUSH);
        manageColumns.setText(Messages.getString("MenuClass.ManageColumns"));
        manageColumns.addListener(SWT.Selection, event -> tableColumns(sessionManager).manage(control.getShell()));

        new MenuItem(menu, SWT.SEPARATOR);

        // similarity searches (T032, FR-013) over the highlighted item or an
        // image file outside the case (T107), in the submenus of the legacy
        // MenuClass, enabled when the case was processed with the task
        MenuItem similarImages = new MenuItem(menu, SWT.CASCADE);
        similarImages.setText(Messages.getString("MenuClass.FindSimilarImages"));
        Menu similarImagesMenu = new Menu(similarImages);
        similarImages.setMenu(similarImagesMenu);
        MenuItem similarImagesCurrent = new MenuItem(similarImagesMenu, SWT.PUSH);
        similarImagesCurrent.setText(Messages.getString("MenuClass.FindSimilarImages.Current"));
        similarImagesCurrent.addListener(SWT.Selection, event -> SimilarityActions.searchSimilarImages(
                control.getShell(), firstItem(source), sessionManager, filterState, searchService, uiSync));
        MenuItem similarImagesExternal = new MenuItem(similarImagesMenu, SWT.PUSH);
        similarImagesExternal.setText(Messages.getString("MenuClass.FindSimilarImages.External"));
        similarImagesExternal.addListener(SWT.Selection, event -> SimilarityActions
                .searchSimilarImagesExternal(control.getShell(), sessionManager, filterState, searchService, uiSync));

        MenuItem similarFaces = new MenuItem(menu, SWT.CASCADE);
        similarFaces.setText(Messages.getString("MenuClass.FindSimilarFaces"));
        Menu similarFacesMenu = new Menu(similarFaces);
        similarFaces.setMenu(similarFacesMenu);
        MenuItem similarFacesCurrent = new MenuItem(similarFacesMenu, SWT.PUSH);
        similarFacesCurrent.setText(Messages.getString("MenuClass.FindSimilarFaces.Current"));
        similarFacesCurrent.addListener(SWT.Selection, event -> SimilarityActions.searchSimilarFaces(
                control.getShell(), firstItem(source), sessionManager, filterState, searchService, uiSync));
        MenuItem similarFacesExternal = new MenuItem(similarFacesMenu, SWT.PUSH);
        similarFacesExternal.setText(Messages.getString("MenuClass.FindSimilarFaces.External"));
        similarFacesExternal.addListener(SWT.Selection, event -> SimilarityActions
                .searchSimilarFacesExternal(control.getShell(), sessionManager, filterState, searchService, uiSync));

        MenuItem similarDocs = new MenuItem(menu, SWT.PUSH);
        similarDocs.setText(Messages.getString("MenuClass.FindSimilarDocs"));
        similarDocs.addListener(SWT.Selection, event -> SimilarityActions.searchSimilarDocuments(control.getShell(),
                firstItem(source), sessionManager, filterState, searchService, uiSync));

        new MenuItem(menu, SWT.SEPARATOR);

        // the view file or preview of the processing (T127, legacy
        // MenuClass.java:324-327), enabled for the first highlighted item
        MenuItem openViewFile = new MenuItem(menu, SWT.PUSH);
        openViewFile.setText(Messages.getString("MenuClass.OpenViewFile"));
        openViewFile.setData(SearchBarPart.SWTBOT_KEY, OPEN_VIEW_FILE_WIDGET_ID);
        openViewFile.addListener(SWT.Selection,
                event -> ExternalOpenUi.openViewFile(control.getShell(), firstItem(source), sessionManager));

        new MenuItem(menu, SWT.SEPARATOR);

        MenuItem report = new MenuItem(menu, SWT.PUSH);
        report.setText(Messages.getString("MenuClass.GenerateReport"));
        report.addListener(SWT.Selection, event -> new WizardDialog(control.getShell(),
                new ReportWizard(sessionManager, bookmarkService)).open());

        menu.addListener(SWT.Show, event -> {
            // legacy MenuClass: a submenu per task enabled by the configuration of
            // the case, its "Highlighted item" only with a highlighted item (the
            // legacy also asks the item for the features; the search does nothing
            // without them); the view file of the first highlighted item
            int[] rows = source.highlightedRows();
            boolean open = sessionManager.getSession() != null;
            boolean highlighted = rows.length > 0;
            similarImages.setEnabled(open && SimilarityFilters.isImageSimilarityEnabled());
            similarImagesCurrent.setEnabled(highlighted);
            similarFaces.setEnabled(open && SimilarityFilters.isFaceRecognitionEnabled());
            similarFacesCurrent.setEnabled(highlighted);
            openViewFile.setEnabled(ExternalOpenUi.hasViewFile(firstItem(source.shown(), rows), sessionManager));
        });

        control.setMenu(menu);
        return menu;
    }

    /**
     * The columns the menu acts on: the ones of the results table, or the
     * saved ones while the table does not exist.
     */
    static Columns tableColumns(ICaseSessionManager sessionManager) {
        Columns live = null;
        for (Columns columns : TABLE_COLUMNS) {
            live = columns;
        }
        return live != null ? live : new SavedColumns(sessionManager);
    }

    /**
     * The saved columns: the columns dialog saves what it changes, and the
     * results table reads it when it is created.
     */
    private record SavedColumns(ICaseSessionManager sessionManager) implements Columns {

        @Override
        public List<String> visibleFields() {
            return new ResultColumns().getVisibleFields();
        }

        @Override
        public void manage(Shell shell) {
            openColumnsDialog(shell, new ResultColumns(), sessionManager);
        }
    }

    /** The items of every highlighted row, painted or not (task T168). */
    private static List<ItemId> items(Source source) {
        return SelectionCarry.itemsOf(source.shown(), source.highlightedRows());
    }

    /** The item of the first highlighted row, or {@code null}. */
    private static ItemId firstItem(Source source) {
        return firstItem(source.shown(), source.highlightedRows());
    }

    private static ItemId firstItem(ResultSet shown, int[] rows) {
        List<ItemId> first = SelectionCarry.itemsOf(shown, rows.length == 0 ? rows : new int[] { rows[0] });
        return first.isEmpty() ? null : first.get(0);
    }
}
