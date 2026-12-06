package iped.rcp.views;

import java.util.ArrayList;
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
import iped.rcp.core.layout.LayoutReset;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.bookmarks.BookmarkFileActions;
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
 *
 * <p>
 * Task T153 (inventory TB-09 and BM-06) adds, in the legacy places, the
 * "advanced check" submenu, whose items do what Ctrl/Alt+R/P/F/D do
 * ({@link CheckActions#checkWithRelated}) and show those keys, and "Load
 * bookmarks" and "Save bookmarks" ({@link BookmarkFileActions}); then
 * (inventory FI-02, TB-10, TB-11, BU-06, BU-07, WS-09, VW-25 and TA-06)
 * "Manage filters", the "Manage columns" submenu (the columns dialog, "Pin
 * first columns", "Load last layout", "Save layout" and "Reset layout"),
 * "Import keywords", "Clear search history", the "Layout and appearance"
 * submenu ("Restore layout" and "Icon size"), "Copy viewer image", "Go to
 * parent" and "Go to chat", in the legacy order relative to the items the
 * menu had.
 */
public final class ResultMenu {

    /** SWTBot id of the "open view file" item (task T127). */
    public static final String OPEN_VIEW_FILE_WIDGET_ID = "iped.rcp.views.results.openViewFile";

    /** SWTBot id of the "check highlighted items" item (task T170). */
    public static final String CHECK_WIDGET_ID = "iped.rcp.views.results.checkHighlighted";

    /** SWTBot id of the "uncheck highlighted items" item (task T170). */
    public static final String UNCHECK_WIDGET_ID = "iped.rcp.views.results.uncheckHighlighted";

    /** SWTBot id of the "advanced check" submenu (task T153). */
    public static final String CHECK_ADVANCED_WIDGET_ID = "iped.rcp.views.results.checkAdvanced";

    /** SWTBot id of the "load bookmarks" item (task T153). */
    public static final String LOAD_BOOKMARKS_WIDGET_ID = "iped.rcp.views.results.loadBookmarks";

    /** SWTBot id of the "save bookmarks" item (task T153). */
    public static final String SAVE_BOOKMARKS_WIDGET_ID = "iped.rcp.views.results.saveBookmarks";

    /** SWTBot ids of the other items of task T153. */
    public static final String MANAGE_FILTERS_WIDGET_ID = "iped.rcp.views.results.manageFilters";
    public static final String COLUMNS_WIDGET_ID = "iped.rcp.views.results.columns";
    public static final String PIN_COLUMNS_WIDGET_ID = "iped.rcp.views.results.pinColumns";
    public static final String LOAD_COLUMN_LAYOUT_WIDGET_ID = "iped.rcp.views.results.loadColumnLayout";
    public static final String SAVE_COLUMN_LAYOUT_WIDGET_ID = "iped.rcp.views.results.saveColumnLayout";
    public static final String RESET_COLUMN_LAYOUT_WIDGET_ID = "iped.rcp.views.results.resetColumnLayout";
    public static final String IMPORT_KEYWORDS_WIDGET_ID = "iped.rcp.views.results.importKeywords";
    public static final String CLEAR_SEARCHES_WIDGET_ID = "iped.rcp.views.results.clearSearches";
    public static final String LAYOUT_APPEARANCE_WIDGET_ID = "iped.rcp.views.results.layoutAppearance";
    public static final String RESTORE_LAYOUT_WIDGET_ID = "iped.rcp.views.results.restoreLayout";
    public static final String ICON_SIZE_WIDGET_ID = "iped.rcp.views.results.iconSize";
    public static final String COPY_VIEWER_IMAGE_WIDGET_ID = "iped.rcp.views.results.copyViewerImage";
    public static final String GO_TO_PARENT_WIDGET_ID = "iped.rcp.views.results.goToParent";
    public static final String GO_TO_CHAT_WIDGET_ID = "iped.rcp.views.results.goToChat";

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

        /**
         * "Save layout" (task T153, TB-11): keeps the visible columns, in
         * order, with their widths ({@link ResultColumns#saveLayout}). UI
         * thread.
         */
        void saveLayout();

        /**
         * Shows {@code layout}: its columns, in its order, with its widths
         * ("Load last layout" and "Reset layout", task T153). UI thread.
         */
        void showLayout(ResultColumns.Layout layout);
    }

    /**
     * The "copy viewer image" of a viewer part (task T153, VW-25), which
     * "Copy viewer image" of this menu calls.
     */
    public interface ViewerImageCopier {

        /** Whether the part is shown with a viewer whose image can be copied. UI thread. */
        boolean canCopy();

        /** Puts the image of the viewer shown on the clipboard. UI thread. */
        void copy();
    }

    /** The services the items act through. */
    public record Services(SearchService searchService, BookmarkService bookmarkService,
            FilterStateService filterState, ICaseSessionManager sessionManager, MApplication application,
            UISynchronize uiSync) {
    }

    /** The columns of the live results tables; the last one registered wins. */
    private static final List<Columns> TABLE_COLUMNS = new CopyOnWriteArrayList<>();

    /**
     * "Copy viewer image" of the live viewer parts that have it (task T153);
     * the last one registered wins.
     */
    private static final List<ViewerImageCopier> VIEWER_IMAGE_COPIERS = new CopyOnWriteArrayList<>();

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
     * A viewer part offers its "copy viewer image" to "Copy viewer image" of
     * this menu (task T153, VW-25; legacy {@code MenuListener.java:360-362},
     * which copies the current viewer of the preview).
     *
     * @return the action that takes it out
     */
    public static Runnable registerViewerImageCopier(ViewerImageCopier copier) {
        VIEWER_IMAGE_COPIERS.add(copier);
        return () -> VIEWER_IMAGE_COPIERS.remove(copier);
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

        // legacy MenuClass.java:79-126: "advanced check", the items of
        // Ctrl/Alt+R/P/F/D with their keys (T153, TB-09)
        MenuItem advanced = new MenuItem(menu, SWT.CASCADE);
        advanced.setText(legacy("MenuClass.CheckAdvanced"));
        advanced.setData(SearchBarPart.SWTBOT_KEY, CHECK_ADVANCED_WIDGET_ID);
        Menu advancedMenu = new Menu(advanced);
        advanced.setMenu(advancedMenu);
        String[][] related = { { "MenuClass.CheckHighlightedAndSubItems", "MenuClass.UncheckHighlightedAndSubItems" },
                { "MenuClass.CheckHighlightedAndParent", "MenuClass.UncheckHighlightedAndParent" },
                { "MenuClass.CheckHighlightedAndReferences", "MenuClass.UncheckHighlightedAndReferences" },
                { "MenuClass.CheckHighlightedAndReferencedBy", "MenuClass.UncheckHighlightedAndReferencedBy" } };
        CheckActions.Related[] kinds = { CheckActions.Related.SUBITEMS, CheckActions.Related.PARENT,
                CheckActions.Related.REFERENCING, CheckActions.Related.REFERENCED_BY };
        char[] letters = { 'R', 'P', 'F', 'D' };
        for (int i = 0; i < kinds.length; i++) {
            if (i > 0) {
                new MenuItem(advancedMenu, SWT.SEPARATOR);
            }
            for (boolean value : new boolean[] { true, false }) {
                CheckActions.Related kind = kinds[i];
                MenuItem item = new MenuItem(advancedMenu, SWT.PUSH);
                item.setText(legacy(related[i][value ? 0 : 1]) + "\t" + keyText(value, letters[i])); //$NON-NLS-1$
                item.addListener(SWT.Selection,
                        event -> CheckActions.checkWithRelated(source.highlightedRows(), source.shown(), kind, value,
                                sessionManager, bookmarkService, source::repaint, uiSync));
            }
        }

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

        // legacy MenuClass.java:130-136: load and save the bookmarks of the
        // case to a file of the current format (T153, BM-06)
        MenuItem loadBookmarks = new MenuItem(menu, SWT.PUSH);
        loadBookmarks.setText(legacy("MenuClass.LoadBookmarks"));
        loadBookmarks.setData(SearchBarPart.SWTBOT_KEY, LOAD_BOOKMARKS_WIDGET_ID);
        loadBookmarks.addListener(SWT.Selection,
                event -> BookmarkFileActions.load(control.getShell(), bookmarkService, sessionManager));
        MenuItem saveBookmarks = new MenuItem(menu, SWT.PUSH);
        saveBookmarks.setText(legacy("MenuClass.SaveBookmarks"));
        saveBookmarks.setData(SearchBarPart.SWTBOT_KEY, SAVE_BOOKMARKS_WIDGET_ID);
        saveBookmarks.addListener(SWT.Selection,
                event -> BookmarkFileActions.save(control.getShell(), bookmarkService, sessionManager));

        MenuItem bookmarks = new MenuItem(menu, SWT.PUSH);
        bookmarks.setText(Messages.getString("MenuClass.ManageBookmarks"));
        bookmarks.addListener(SWT.Selection, event -> new BookmarkManagerDialog(control.getShell(), bookmarkService,
                () -> items(source), BoundKeys.of(services.application()), sessionManager).open());

        // legacy MenuClass.java:143-168: "Manage filters" and the "Manage
        // columns" submenu (T153, FI-02, TB-10 and TB-11)
        MenuItem manageFilters = new MenuItem(menu, SWT.PUSH);
        manageFilters.setText(legacy("MenuClass.ManageFilters"));
        manageFilters.setData(SearchBarPart.SWTBOT_KEY, MANAGE_FILTERS_WIDGET_ID);
        manageFilters.addListener(SWT.Selection, event -> NavigationActions.manageFilters(services.application()));

        MenuItem columnsItem = new MenuItem(menu, SWT.CASCADE);
        columnsItem.setText(legacy("MenuClass.ManageColumns"));
        columnsItem.setData(SearchBarPart.SWTBOT_KEY, COLUMNS_WIDGET_ID);
        Menu columnsMenu = new Menu(columnsItem);
        columnsItem.setMenu(columnsMenu);
        MenuItem manageColumns = new MenuItem(columnsMenu, SWT.PUSH);
        manageColumns.setText(legacy("MenuClass.ManageVisibleCols"));
        manageColumns.addListener(SWT.Selection, event -> tableColumns(sessionManager).manage(control.getShell()));
        MenuItem pinColumns = new MenuItem(columnsMenu, SWT.PUSH);
        pinColumns.setText(legacy("MenuClass.PinFirstCols"));
        pinColumns.setData(SearchBarPart.SWTBOT_KEY, PIN_COLUMNS_WIDGET_ID);
        pinColumns.addListener(SWT.Selection, event -> PinColumnsDialog.open(control.getShell()));
        MenuItem loadLayout = new MenuItem(columnsMenu, SWT.PUSH);
        loadLayout.setText(legacy("MenuClass.LoadLastColLayout"));
        loadLayout.setData(SearchBarPart.SWTBOT_KEY, LOAD_COLUMN_LAYOUT_WIDGET_ID);
        // the legacy reads the state file and logs a failure: without a saved
        // layout, nothing changes
        loadLayout.addListener(SWT.Selection, event -> ResultColumns.savedLayout()
                .ifPresent(layout -> tableColumns(sessionManager).showLayout(layout)));
        MenuItem saveLayout = new MenuItem(columnsMenu, SWT.PUSH);
        saveLayout.setText(legacy("MenuClass.SaveColLayout"));
        saveLayout.setData(SearchBarPart.SWTBOT_KEY, SAVE_COLUMN_LAYOUT_WIDGET_ID);
        saveLayout.addListener(SWT.Selection, event -> tableColumns(sessionManager).saveLayout());
        MenuItem resetLayout = new MenuItem(columnsMenu, SWT.PUSH);
        resetLayout.setText(legacy("MenuClass.ResetColLayout"));
        resetLayout.setData(SearchBarPart.SWTBOT_KEY, RESET_COLUMN_LAYOUT_WIDGET_ID);
        resetLayout.addListener(SWT.Selection,
                event -> tableColumns(sessionManager).showLayout(ResultColumns.defaultLayout()));

        new MenuItem(menu, SWT.SEPARATOR);

        // legacy MenuClass.java:201-207: the keywords of a list become
        // searches, and the history of the searches is cleared (T153, BU-06
        // and BU-07)
        MenuItem importKeywords = new MenuItem(menu, SWT.PUSH);
        importKeywords.setText(legacy("MenuClass.ImportKeywords"));
        importKeywords.setData(SearchBarPart.SWTBOT_KEY, IMPORT_KEYWORDS_WIDGET_ID);
        importKeywords.addListener(SWT.Selection,
                event -> KeywordImportUi.open(control.getShell(), bookmarkService, sessionManager, uiSync));
        MenuItem clearSearches = new MenuItem(menu, SWT.PUSH);
        clearSearches.setText(legacy("MenuClass.ClearSearches"));
        clearSearches.setData(SearchBarPart.SWTBOT_KEY, CLEAR_SEARCHES_WIDGET_ID);
        clearSearches.addListener(SWT.Selection, event -> SearchHistory.clear());

        new MenuItem(menu, SWT.SEPARATOR);

        // legacy MenuClass.java:219-267: the "Layout and appearance" submenu
        // with the items the RCP ports ("Restore layout" and "Icon size"; the
        // panel layouts and the disposition are the proposal DV-22, the
        // gallery columns are its zoom, theme and UI zoom are in the View
        // menu) and "Copy viewer image" (T153, WS-09 and VW-25)
        MenuItem layoutAppearance = new MenuItem(menu, SWT.CASCADE);
        layoutAppearance.setText(legacy("MenuClass.LayoutAppearance"));
        layoutAppearance.setData(SearchBarPart.SWTBOT_KEY, LAYOUT_APPEARANCE_WIDGET_ID);
        Menu layoutMenu = new Menu(layoutAppearance);
        layoutAppearance.setMenu(layoutMenu);
        MenuItem restoreLayout = new MenuItem(layoutMenu, SWT.PUSH);
        restoreLayout.setText(legacy("MenuClass.ResetLayout"));
        restoreLayout.setData(SearchBarPart.SWTBOT_KEY, RESTORE_LAYOUT_WIDGET_ID);
        restoreLayout.addListener(SWT.Selection, event -> LayoutReset.reset(services.application()));
        MenuItem iconSize = new MenuItem(layoutMenu, SWT.PUSH);
        iconSize.setText(legacy("MenuClass.IconSize"));
        iconSize.setData(SearchBarPart.SWTBOT_KEY, ICON_SIZE_WIDGET_ID);
        iconSize.addListener(SWT.Selection, event -> IconSizeDialog.open(control.getShell()));
        MenuItem copyViewerImage = new MenuItem(menu, SWT.PUSH);
        copyViewerImage.setText(legacy("MenuClass.CopyViewerImage"));
        copyViewerImage.setData(SearchBarPart.SWTBOT_KEY, COPY_VIEWER_IMAGE_WIDGET_ID);
        copyViewerImage.addListener(SWT.Selection, event -> {
            ViewerImageCopier copier = viewerImageCopier();
            if (copier != null) {
                copier.copy();
            }
        });

        new MenuItem(menu, SWT.SEPARATOR);

        // legacy MenuClass.java:271-286: the parent of the first highlighted
        // item in the evidence tree, and the chat of a message (T153, TA-06)
        MenuItem goToParent = new MenuItem(menu, SWT.PUSH);
        goToParent.setText(legacy("MenuClass.GoToParent"));
        goToParent.setData(SearchBarPart.SWTBOT_KEY, GO_TO_PARENT_WIDGET_ID);
        goToParent.addListener(SWT.Selection,
                event -> NavigationActions.goToParent(firstItem(source), services.application()));
        MenuItem goToChat = new MenuItem(menu, SWT.PUSH);
        goToChat.setText(legacy("MenuClass.GoToChat"));
        goToChat.setData(SearchBarPart.SWTBOT_KEY, GO_TO_CHAT_WIDGET_ID);
        goToChat.addListener(SWT.Selection, event -> NavigationActions.goToChat(control.getShell(), firstItem(source),
                sessionManager, services.application()));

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
            // without a case there are no bookmarks to load or save
            loadBookmarks.setEnabled(open);
            saveBookmarks.setEnabled(open);
            // nor keywords to search or a tree to go to (T153); the legacy
            // menu exists only with a case
            importKeywords.setEnabled(open);
            goToParent.setEnabled(open);
            goToChat.setEnabled(NavigationActions.hasChat(firstItem(source.shown(), rows), sessionManager));
            // a viewer whose image is on the screen: the preview shown beside
            // the view of the menu (the legacy viewer dock is always shown)
            copyViewerImage.setEnabled(viewerImageCopier() != null);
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

        @Override
        public void saveLayout() {
            ResultColumns columns = new ResultColumns();
            List<String> fields = columns.getVisibleFields();
            List<Integer> widths = new ArrayList<>();
            for (String field : fields) {
                widths.add(columns.widthOf(field));
            }
            ResultColumns.saveLayout(new ResultColumns.Layout(fields, widths));
        }

        @Override
        public void showLayout(ResultColumns.Layout layout) {
            new ResultColumns().setVisibleFields(layout.fields());
        }
    }

    /**
     * The viewer part whose image "Copy viewer image" copies, as the button
     * of its toolbar does: the last registered of the parts shown with a
     * viewer, or {@code null}.
     */
    private static ViewerImageCopier viewerImageCopier() {
        ViewerImageCopier found = null;
        for (ViewerImageCopier copier : VIEWER_IMAGE_COPIERS) {
            if (copier.canCopy()) {
                found = copier;
            }
        }
        return found;
    }

    /**
     * A legacy text of the desktop catalog, formatted as the legacy
     * {@code Messages.getString} formats every text (the catalogs escape the
     * apostrophe for {@code MessageFormat}, as in {@code d''origine}).
     */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    /**
     * The key of an item of "advanced check", shown after its text as the
     * legacy menu shows the accelerator ({@code KeyStroke} with
     * {@code CTRL_MASK} or {@code ALT_MASK}): the modifier as Swing names it
     * ({@code RcpKey.Ctrl}, {@code RcpKey.Alt}: the AWT names of the JDK), a
     * plus and the letter. Ctrl stands for the first modifier of SWT, which
     * the results views read: on macOS it is Command, shown with its symbol,
     * as is Option for Alt.
     */
    static String keyText(boolean check, char letter) {
        if (SWT.MOD1 == SWT.COMMAND) {
            return (check ? "⌘" : "⌥") + letter; //$NON-NLS-1$ //$NON-NLS-2$
        }
        return Messages.getString(check ? "RcpKey.Ctrl" : "RcpKey.Alt") + "+" + letter; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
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
