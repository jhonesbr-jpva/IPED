package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.index.MultiDocValues;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.util.BytesRef;
import org.apache.tika.mime.MediaType;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MPartStack;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.IPresentationEngine;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.nebula.widgets.gallery.AbstractGridGroupRenderer;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.swt.SWT;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.ImageTransfer;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Spinner;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCanvas;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotSpinner;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.IndexTaskConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.parsers.vcard.VCardParser;
import iped.properties.BasicProps;
import iped.properties.MediaTypes;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ParentChat;
import iped.rcp.core.layout.LayoutReset;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.core.trees.EvidenceTreeModel;
import iped.rcp.views.ResultColumns;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.SearchHistory;
import iped.rcp.views.common.IconSizes;
import iped.rcp.views.filters.FiltersPanelPart;
import iped.rcp.views.gallery.GalleryPart;
import iped.rcp.views.trees.CategoryTreePart;
import iped.rcp.views.trees.EvidenceTreePart;

/**
 * SWTBot test of the items task T153 (2/2) adds to the context menu of the
 * results views (legacy {@code MenuClass.java:143-286}):
 * <ul>
 * <li>the items, in the groups of the legacy menu, in the table and in the
 * gallery, and "Go to chat" enabled only for a chat message;</li>
 * <li>"Manage filters" (FI-02): the filters panel, with its saved filters;</li>
 * <li>the "Manage columns" submenu (TB-10, TB-11): "Pin first columns" and the
 * saved, default and last layouts;</li>
 * <li>"Import keywords" (BU-06): the dialog, the searches, the bookmarks of the
 * two options, the legacy messages and the keywords with hits in the search
 * history; "Clear search history" (BU-07) empties it;</li>
 * <li>"Layout and appearance" (WS-09): "Reset to default layout" puts back the
 * parts, the sashes, the minimized stacks and the size of the gallery cells,
 * and "Icon size" applies each size at once, in the file of the legacy UI;</li>
 * <li>"Copy viewer image" (VW-25): the image of the preview shown beside the
 * results, on the clipboard;</li>
 * <li>"Go to parent" and "Go to chat" (TA-06): the folder of the item selected
 * in the evidence tree, and the chat of a message in the viewers (the scroll
 * of the chat viewer to the message, over a case with chats, is
 * {@code GoToChatTest});</li>
 * <li>"Find similar documents" (SI-03, task T153 of wave 5): disabled without
 * the term vectors of the index and without a case.</li>
 * </ul>
 * The keyword import against the legacy importer is the parity harness
 * {@code KeywordImportParityTest}, the file of the icon sizes against the
 * legacy one {@code IconSizesParityTest}. The icon sizes are the file of the
 * {@code argLine} of this module ({@link IconSizes#FILE_PROP}), never
 * {@code ~/.iped}. Each test puts back what it changed: the bookmarks of the
 * case (byte for byte, {@link CaseBookmarkFiles}), the search history, the
 * pinned columns, the columns and their saved layout, the icon sizes, the
 * layout of the window and the selection of the evidence tree.
 */
public class ContextMenuViewsTest {

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    private static final long TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;

    /** Parts and stacks of {@code Application.e4xmi}. */
    private static final String RESULTS_PART = "iped.rcp.views.part.results";
    private static final String GALLERY_PART = "iped.rcp.views.part.gallery";
    private static final String PREVIEW_PART = "iped.rcp.viewers.part.preview";
    private static final String HITS_PART = "iped.rcp.viewers.part.hits";
    private static final String EVIDENCE_PART = "iped.rcp.views.part.evidencetree";
    private static final String CATEGORY_PART = "iped.rcp.views.part.categorytree";
    private static final String FILTERS_PART = "iped.rcp.views.part.filterspanel";
    private static final String METADATA_PART = "iped.rcp.views.part.metadata";
    private static final String LEFT_STACK = "iped.rcp.app.partstack.left";
    private static final String CENTER_STACK = "iped.rcp.app.partstack.center";
    private static final String BOTTOM_STACK = "iped.rcp.app.partstack.bottom";
    private static final String RIGHT_STACK = "iped.rcp.app.partstack.right";

    /** SWTBot ids of the dialogs (contract of this test with the views bundle). */
    private static final String PIN_SPINNER_ID = "iped.rcp.views.results.pinColumns.spinner";
    private static final String[] ICON_SPINNER_IDS = { "iped.rcp.views.iconSize.categories",
            "iped.rcp.views.iconSize.gallery", "iped.rcp.views.iconSize.tables" };
    private static final String[] ICON_LABEL_KEYS = { "CategoryTreeModel.RootName", "App.Gallery",
            "MenuListener.TableAndOthers" };
    private static final String KEYWORDS_FILE_ID = "iped.rcp.views.keywords.file";
    private static final String KEYWORDS_LIST_ID = "iped.rcp.views.keywords.listBookmark";
    private static final String KEYWORDS_EACH_ID = "iped.rcp.views.keywords.keywordBookmarks";

    /** The saved column layout ({@code ResultColumns}, preferences of the workspace area). */
    private static final String PREFS_NODE = "iped.rcp.views";
    private static final String LAYOUT_PREF = "results.columnLayout";

    /** The origin of the selection of "Go to chat" ({@code NavigationActions}). */
    private static final String GO_TO_CHAT_ORIGIN = "iped.rcp.views.results.goToChat";

    /** The list of the keyword import. */
    private static final String LIST_FILE = "T153 palavras.txt";

    private final SWTBot bot = MainWindow.bot();
    private ICaseSessionManager sessions;
    private BookmarkService bookmarks;
    private CaseBookmarkFiles files;
    private Path folder;

    // what the tests change, put back after each test
    private List<String> historyBefore;
    private int pinnedBefore;
    private String layoutPrefBefore;
    private List<String> savedColumnsBefore;
    private ResultColumns.Layout liveColumnsBefore;
    private final List<String> createdBookmarks = new ArrayList<>();
    /** The icon sizes when the icon size leg started, put back at the end; null when it did not run. */
    private int[] iconSizesBefore;
    private boolean layoutChanged;
    private boolean evidenceTreeSelected;

    @Before
    public void recordTheState() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the context menu tests",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY);
        bookmarks = service(BookmarkService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        historyBefore = ui(SearchHistory::load);
        pinnedBefore = ui(ResultColumns::getPinnedSetting);
        layoutPrefBefore = prefs().get(LAYOUT_PREF, null);
        savedColumnsBefore = ui(() -> new ResultColumns().getVisibleFields());
        folder = Files.createTempDirectory("iped-rcp-t153-menu-");
    }

    @After
    public void putTheStateBack() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        attempt(failures, this::closeOpenDialogs);
        if (iconSizesBefore != null) {
            // the sizes in use when the leg started, which the file of the harness may hold
            int[] sizes = iconSizesBefore;
            iconSizesBefore = null;
            attempt(failures, () -> ui(() -> {
                for (int kind : new int[] { IconSizes.CATEGORIES, IconSizes.GALLERY, IconSizes.TABLES }) {
                    IconSizes.set(kind, sizes[kind]);
                }
            }));
        }
        if (sessions == null) {
            return;
        }
        attempt(failures, () -> ui(() -> ResultColumns.setPinnedSetting(pinnedBefore)));
        if (liveColumnsBefore != null) {
            attempt(failures, this::putTheColumnsBack);
        }
        attempt(failures, () -> {
            IEclipsePreferences prefs = prefs();
            if (layoutPrefBefore == null) {
                prefs.remove(LAYOUT_PREF);
            } else {
                prefs.put(LAYOUT_PREF, layoutPrefBefore);
            }
            prefs.flush();
            ui(() -> new ResultColumns().setVisibleFields(savedColumnsBefore));
        });
        attempt(failures, () -> ui(() -> {
            SearchHistory.clear();
            List<String> oldestFirst = new ArrayList<>(historyBefore);
            Collections.reverse(oldestFirst);
            SearchHistory.addAll(oldestFirst);
        }));
        attempt(failures, () -> {
            waitUntil("the keyword import must end", () -> !keywordImportRunning());
            for (String name : createdBookmarks) {
                if (bookmarks.getBookmarkNames().contains(name)) {
                    bookmarks.deleteBookmark(name);
                }
            }
        });
        if (evidenceTreeSelected) {
            // the root of the tree: no folder filters the results
            attempt(failures, () -> bot.treeWithId(EvidenceTreePart.TREE_WIDGET_ID).getAllItems()[0].select());
        }
        if (layoutChanged) {
            attempt(failures, () -> ui(() -> {
                LayoutReset.reset(application());
            }));
        }
        attempt(failures, () -> ui(() -> {
            showPart(EVIDENCE_PART, PartState.VISIBLE);
            showPart(METADATA_PART, PartState.VISIBLE);
            showPart(RESULTS_PART, PartState.ACTIVATE);
        }));
        attempt(failures, () -> files.restore());
        attempt(failures, () -> deleteTree(folder));
        try {
            bot.cTabItem(RESULTS_TAB).activate();
        } catch (RuntimeException e) {
            // workbench in a bad state: the test already failed elsewhere
        }
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the state of the workbench was not put back");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    /**
     * The items, in the groups of the legacy menu, in the table and in the
     * gallery (with the exports of task T152 in their legacy places); "Go to
     * chat" only for a chat message. Since the T153 step of wave 4 (TB-08 and
     * the order of the similarity items): "Toggle Table Timeline View" after
     * "Export indexed words" and a separator, before "Layout and appearance"
     * ({@code MenuClass.java:209-219}), and "Find similar documents" before
     * the submenus of the similar images and faces
     * ({@code MenuClass.java:286-320}).
     */
    @Test
    public void theMenuHasTheLegacyItemsInTheirGroups() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs an item", table.rowCount() > 0);
        table.select(0);
        List<String> expected = List.of(Messages.getString("MenuClass.ManageBookmarks"),
                legacy("MenuClass.ManageFilters"), legacy("MenuClass.ManageColumns"),
                "  " + legacy("MenuClass.ManageVisibleCols"), "  " + legacy("MenuClass.PinFirstCols"),
                "  " + legacy("MenuClass.LoadLastColLayout"), "  " + legacy("MenuClass.SaveColLayout"),
                "  " + legacy("MenuClass.ResetColLayout"), "----", legacy("MenuClass.ExportItens"),
                "  " + legacy("MenuClass.ExportHighlighted"), "  " + legacy("MenuClass.ExportChecked"),
                "  " + legacy("MenuClass.ExportCheckedToZip"), "  " + legacy("MenuClass.ExportTree"),
                "  " + legacy("MenuClass.ExportTree.Checked"), "  " + legacy("MenuClass.ExportTreeToZip.Checked"),
                "----", legacy("MenuClass.ExportProps.Highlighed"), legacy("MenuClass.ExportProps.Checked"), "----",
                legacy("MenuClass.ImportKeywords"), legacy("MenuClass.ClearSearches"),
                legacy("MenuClass.ExportIndexedWords"), "----", legacy("App.ToggleTimelineView"),
                legacy("MenuClass.LayoutAppearance"), "  " + legacy("MenuClass.ResetLayout"),
                "  " + legacy("MenuClass.IconSize"), legacy("MenuClass.CopyViewerImage"), "----",
                legacy("MenuClass.GoToParent"), legacy("MenuClass.GoToChat"), "----",
                Messages.getString("MenuClass.FindSimilarDocs"), Messages.getString("MenuClass.FindSimilarImages"),
                "  " + Messages.getString("MenuClass.FindSimilarImages.Current"),
                "  " + Messages.getString("MenuClass.FindSimilarImages.External"),
                Messages.getString("MenuClass.FindSimilarFaces"),
                "  " + Messages.getString("MenuClass.FindSimilarFaces.Current"),
                "  " + Messages.getString("MenuClass.FindSimilarFaces.External"), "----",
                Messages.getString("MenuClass.OpenViewFile"));
        assertEquals("the items of the table menu", expected, itemsFrom(describe(table.contextMenu()), expected));

        // "Go to chat" of the legacy enableGoToChat: a message, a UFED message or a vCard with a sender and a recipient
        IItem first = source().getItemByItemId(engineItemOfRow(0));
        SWTBotMenu goToChat = table.contextMenu(legacy("MenuClass.GoToChat"));
        boolean enabled = goToChat.isEnabled();
        goToChat.hide();
        assertEquals("'Go to chat' for " + first.getMediaType(), ParentChat.isEnabledFor(first), enabled);

        // the gallery shows the same menu
        ui(() -> showPart(GALLERY_PART, PartState.ACTIVATE));
        Gallery gallery = waitForGallery();
        assertEquals("the items of the gallery menu", expected,
                itemsFrom(describe(new SWTBotCanvas(gallery).contextMenu()), expected));
        ui(() -> showPart(RESULTS_PART, PartState.ACTIVATE));
    }

    /** FI-02: "Manage filters" brings the filters panel, with its saved filters, to the front. */
    @Test
    public void manageFiltersBringsTheFiltersPanelToTheFront() {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        table.contextMenu(legacy("MenuClass.ManageFilters")).click();
        waitUntil("the filters panel must be the active part", () -> FILTERS_PART.equals(activePartId()));
        assertTrue("the filters panel must be on the screen", ui(() -> parts().isPartVisible(part(FILTERS_PART))));
        assertNotNull("the panel lists the saved filters", bot.listWithId(FiltersPanelPart.SAVED_LIST_WIDGET_ID));
    }

    /**
     * TB-10 and TB-11: "Pin first columns" opens the legacy dialog and its
     * value applies when it closes; "Save layout" keeps the columns of the
     * table with their widths, "Reset layout" shows the default columns and
     * widths and "Load last layout" the saved ones again.
     */
    @Test
    public void theColumnsSubmenuPinsSavesResetsAndLoadsTheLayout() {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        String columns = legacy("MenuClass.ManageColumns");

        table.contextMenu().menu(columns).menu(legacy("MenuClass.PinFirstCols")).click();
        SWTBotShell pin = waitForShell(legacy("MenuListener.PinFirstCols"));
        assertTrue("the label of the legacy dialog", hasLabel(pin, legacy("MenuListener.PinFirstCols") + ":"));
        SWTBotSpinner spinner = pin.bot().spinnerWithId(PIN_SPINNER_ID);
        assertEquals("the dialog starts at the current value", pinnedBefore, spinner.getSelection());
        assertEquals("the range of the legacy dialog", List.of(ResultColumns.MIN_PINNED_SETTING,
                ResultColumns.MAX_PINNED_SETTING), ui(() -> List.of(spinner.widget.getMinimum(), spinner.widget.getMaximum())));
        int chosen = pinnedBefore == 6 ? 7 : 6;
        spinner.setSelection(chosen);
        pin.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(pin), TIMEOUT_MS);
        assertEquals("the pinned columns", chosen, (int) ui(ResultColumns::getPinnedSetting));
        assertEquals("the pinned field columns", chosen - ResultColumns.FIXED_COLUMNS,
                (int) ui(ResultColumns::getPinnedColumns));

        ResultColumns.Layout original = liveColumns(table);
        liveColumnsBefore = original;
        table.contextMenu().menu(columns).menu(legacy("MenuClass.SaveColLayout")).click();
        assertEquals("'Save layout' keeps the columns of the table, with their widths", Optional.of(original),
                ui(ResultColumns::savedLayout));

        table.contextMenu().menu(columns).menu(legacy("MenuClass.ResetColLayout")).click();
        waitUntil("'Reset layout' must show the default columns",
                () -> liveColumns(table).fields().equals(ResultColumns.DEFAULT_FIELDS));
        assertWidths("the default widths", ResultColumns.DEFAULT_WIDTHS, liveColumns(table).widths());

        table.contextMenu().menu(columns).menu(legacy("MenuClass.LoadLastColLayout")).click();
        List<String> expected = new ArrayList<>(original.fields());
        // the score and bookmark columns of the default layout stay
        for (String kept : List.of(ResultColumns.SCORE, ResultColumns.BOOKMARK)) {
            if (!expected.contains(kept)) {
                expected.add(kept);
            }
        }
        waitUntil("'Load last layout' must show the saved columns", () -> liveColumns(table).fields().equals(expected));
        assertWidths("the saved widths", original.widths(),
                liveColumns(table).widths().subList(0, original.widths().size()));
    }

    /**
     * BU-06: the dialog of "Import keywords" takes an existing file and the
     * two options; the keywords run as searches, the legacy messages list the
     * refused keywords and count the imported ones, the hits go to a bookmark
     * for the list and to one per keyword, and the keywords with hits go to
     * the search history.
     */
    @Test
    public void importKeywordsBookmarksTheHitsAndFillsTheHistory() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        String withHits = typeKeyword(Math.min(table.rowCount(), 500));
        assumeTrue("the case needs an item with a type among the first rows", withHits != null);
        String without = "t153zzqqxxkk";
        String broken = "name:(";
        List<String> keywords = List.of(withHits, without, broken);
        List<String> imported = new ArrayList<>();
        List<String> refused = new ArrayList<>();
        for (String keyword : keywords) {
            try {
                if (new IPEDSearcher(source(), keyword).multiSearch().getLength() > 0) {
                    imported.add(keyword);
                }
            } catch (Exception e) {
                refused.add(keyword);
            }
        }
        assertTrue("the type of an item must have hits: " + withHits, imported.contains(withHits));
        int hits = new IPEDSearcher(source(), withHits).multiSearch().getLength();
        String prefix = legacy("KeywordListImporter.BookmarkPrefix");
        String listBookmark = prefix + " " + LIST_FILE;
        List<String> keywordBookmarks = imported.stream().map(keyword -> prefix + " " + keyword).toList();
        for (String name : Stream.concat(Stream.of(listBookmark), keywordBookmarks.stream()).toList()) {
            assumeTrue("the case already has the bookmark " + name, !bookmarks.getBookmarkNames().contains(name));
            createdBookmarks.add(name);
        }
        Path list = folder.resolve(LIST_FILE);
        Files.write(list, List.of("  " + withHits + "  ", "", "   ", without, broken), StandardCharsets.UTF_8);

        table.contextMenu(legacy("MenuClass.ImportKeywords")).click();
        SWTBotShell dialog = waitForShell(legacy("MenuClass.ImportKeywords"));
        SWTBotButton ok = dialog.bot().button(IDialogConstants.OK_LABEL);
        assertFalse("OK waits for the file", ok.isEnabled());
        dialog.bot().textWithId(KEYWORDS_FILE_ID).setText(folder.resolve("missing.txt").toString());
        assertFalse("OK waits for an existing file", ok.isEnabled());
        dialog.bot().textWithId(KEYWORDS_FILE_ID).setText(list.toString());
        assertTrue("an existing file enables OK", ok.isEnabled());
        SWTBotCheckBox listBox = dialog.bot().checkBoxWithId(KEYWORDS_LIST_ID);
        SWTBotCheckBox eachBox = dialog.bot().checkBoxWithId(KEYWORDS_EACH_ID);
        assertEquals(legacy("MenuListener.CheckAddKeywordsAsSingleBookmark"), listBox.getText());
        assertEquals(legacy("MenuListener.CheckAddKeywordsAsMultipleBookmarks"), eachBox.getText());
        if (!listBox.isChecked()) {
            listBox.click();
        }
        if (!eachBox.isChecked()) {
            eachBox.click();
        }
        ok.click();
        bot.waitUntil(Conditions.shellCloses(dialog), TIMEOUT_MS);

        // the legacy done(): the refused keywords, then the count
        String title = legacy("MenuClass.ImportKeywords");
        if (!refused.isEmpty()) {
            closeMessage(title, legacy("KeywordListImporter.SyntaxError") + "\n" + String.join("\n", refused));
        }
        closeMessage(title, legacy("KeywordListImporter.Msg.1") + imported.size() + legacy("KeywordListImporter.Msg.2")
                + keywords.size());

        assertEquals("the list bookmark has the hits of the keywords", hits, bookmarks.getBookmarkCount(listBookmark));
        assertEquals("the list bookmark lists the imported keywords", Optional.of(prefix + " " + imported),
                bookmarks.getComment(listBookmark));
        assertEquals("the bookmark of the keyword has its hits", hits,
                bookmarks.getBookmarkCount(prefix + " " + withHits));
        assertEquals("the bookmark of the keyword is commented with its name", Optional.of(prefix + " " + withHits),
                bookmarks.getComment(prefix + " " + withHits));
        assertFalse("no bookmark for a keyword without hits",
                bookmarks.getBookmarkNames().contains(prefix + " " + without));

        List<String> history = ui(SearchHistory::load);
        assertEquals("the imported keywords go first in the history, the last first",
                reversed(imported), history.subList(0, imported.size()));
        waitUntil("the search bar must list the history",
                () -> List.of(comboItems()).equals(searchBarEntries(ui(SearchHistory::load))));
    }

    /** BU-07: "Clear search history" empties the history and the list of the search bar. */
    @Test
    public void clearSearchHistoryEmptiesTheListOfTheSearchBar() {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        ui(() -> SearchHistory.addAll(List.of("t153 older", "t153 newer")));
        waitUntil("the search bar must list the history",
                () -> List.of(comboItems()).equals(searchBarEntries(ui(SearchHistory::load)))
                        && ui(SearchHistory::load).get(0).equals("t153 newer"));
        table.contextMenu(legacy("MenuClass.ClearSearches")).click();
        waitUntil("the history must be empty", () -> ui(SearchHistory::load).isEmpty()
                && List.of(comboItems()).equals(searchBarEntries(List.of())));
    }

    /**
     * The entries of the search bar for {@code history} (task T200, legacy
     * {@code BookmarksController.updateUIHistory}): the keywords of the case
     * as the engine reads them, then the separator and the history when it has
     * a query.
     */
    private List<String> searchBarEntries(List<String> history) {
        List<String> entries = new ArrayList<>(sessions.getSession().getSource().getKeywords());
        if (!history.isEmpty()) {
            entries.add(legacy("BookmarksController.HistoryDelimiter"));
            entries.addAll(history);
        }
        return entries;
    }

    /**
     * WS-09: "Reset to default layout", from the menu of the gallery, puts
     * back a part dragged to another stack, the weight of a sash and a
     * minimized stack, activates the results and brings the gallery cells
     * back to their first size.
     */
    @Test
    public void restoreLayoutPutsThePartsAndTheGalleryBack() {
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        layoutChanged = true;
        // the default arrangement to start from, with the stack of each part
        assertTrue("the default arrangement must be kept", ui(() -> LayoutReset.reset(application())));
        List<String> partIds = List.of(RESULTS_PART, GALLERY_PART, PREVIEW_PART, HITS_PART, EVIDENCE_PART,
                CATEGORY_PART, FILTERS_PART, METADATA_PART);
        List<String> stacks = ui(() -> partIds.stream().map(this::stackOf).toList());
        assertEquals(List.of(CENTER_STACK, CENTER_STACK, CENTER_STACK, BOTTOM_STACK, LEFT_STACK, LEFT_STACK,
                RIGHT_STACK, RIGHT_STACK), stacks);
        String leftWeight = ui(() -> find(LEFT_STACK).getContainerData());

        ui(() -> showPart(GALLERY_PART, PartState.ACTIVATE));
        Gallery gallery = waitForGallery();
        int firstSize = cellWidth(gallery);
        clickGalleryZoomIn(gallery);
        waitUntil("the zoom must enlarge the cells", () -> cellWidth(gallery) > firstSize);

        ui(() -> {
            MPartStack left = (MPartStack) find(LEFT_STACK);
            MPart hits = part(HITS_PART);
            left.getChildren().add(hits);
            left.setSelectedElement(hits);
            left.setContainerData("1000");
            find(RIGHT_STACK).getTags().add(IPresentationEngine.MINIMIZED);
        });
        assertEquals("the hits were dragged to the left", LEFT_STACK, ui(() -> stackOf(HITS_PART)));

        new SWTBotCanvas(gallery).contextMenu().menu(legacy("MenuClass.LayoutAppearance"))
                .menu(legacy("MenuClass.ResetLayout")).click();
        waitUntil("the hits must go back to the bottom stack", () -> BOTTOM_STACK.equals(ui(() -> stackOf(HITS_PART))));
        assertEquals("every part back in its stack", stacks, ui(() -> partIds.stream().map(this::stackOf).toList()));
        assertEquals("the weight of the left stack", leftWeight, ui(() -> find(LEFT_STACK).getContainerData()));
        assertFalse("the right stack is no longer minimized",
                ui(() -> find(RIGHT_STACK).getTags().contains(IPresentationEngine.MINIMIZED)));
        assertTrue("the right stack is on the screen", ui(() -> parts().isPartVisible(part(METADATA_PART))));
        assertEquals("the results are the active part", RESULTS_PART, activePartId());
        assertEquals("the gallery cells are back to their first size", firstSize, cellWidth(gallery));
    }

    /**
     * VW-25: "Copy viewer image" copies the image of the preview when it is on
     * the screen beside the results (the legacy viewer dock), as its toolbar
     * button does, and is disabled while the preview is behind the results.
     */
    @Test
    public void copyViewerImageCopiesThePreviewBesideTheResults() {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "type:jpg", TIMEOUT_MS);
        assumeTrue("the case needs a JPEG image", table.rowCount() > 0);
        layoutChanged = true;
        ui(() -> LayoutReset.reset(application()));
        table.select(0);
        String copy = legacy("MenuClass.CopyViewerImage");
        assertFalse("the preview behind the results has nothing on the screen to copy", menuItemEnabled(table, copy));

        ui(() -> {
            MPart preview = part(PREVIEW_PART);
            ((MPartStack) find(RIGHT_STACK)).getChildren().add(preview);
            parts().showPart(preview, PartState.VISIBLE);
            showPart(RESULTS_PART, PartState.ACTIVATE);
        });
        waitUntil("the preview beside the results must show the image", () -> menuItemEnabled(table, copy));
        ui(() -> {
            Clipboard clipboard = new Clipboard(Display.getDefault());
            try {
                clipboard.setContents(new Object[] { "t153" }, new Transfer[] { TextTransfer.getInstance() });
            } finally {
                clipboard.dispose();
            }
        });
        // the image viewer may still be decoding: the item copies what it shows
        waitUntil("the clipboard must hold the image of the preview", () -> {
            if (clipboardImage() == null) {
                table.contextMenu(copy).click();
            }
            return clipboardImage() != null;
        });
        ImageData image = clipboardImage();
        assertTrue("the image has pixels: " + image.width + "x" + image.height, image.width > 0 && image.height > 0);

        table.contextMenu().menu(legacy("MenuClass.LayoutAppearance")).menu(legacy("MenuClass.ResetLayout")).click();
        waitUntil("the preview back behind the results has nothing to copy", () -> !menuItemEnabled(table, copy));
    }

    /**
     * WS-09: "Icon size" opens the legacy dialog over the current sizes; each
     * change applies at once (the categories and the tables) and is kept in
     * the file of the legacy UI.
     */
    @Test
    public void iconSizeAppliesEachSizeAtOnceAndKeepsItInTheLegacyFile() throws Exception {
        String property = System.getProperty(IconSizes.FILE_PROP);
        assumeTrue("the icon size file of the tests must be set (argLine of the module)",
                property != null && !property.isBlank());
        Path file = Path.of(property).toAbsolutePath().normalize();
        assertFalse("never the icon sizes of the user: " + file,
                file.startsWith(Path.of(System.getProperty("user.home"), ".iped").toAbsolutePath().normalize()));
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs an item", table.rowCount() > 0);
        ui(() -> showPart(CATEGORY_PART, PartState.VISIBLE));
        SWTBotTree categories = bot.treeWithId(CategoryTreePart.TREE_WIDGET_ID);
        waitUntil("the category tree must show its icons", () -> categoryIconWidth(categories) > 0);
        int[] before = ui(() -> new int[] { IconSizes.get(IconSizes.CATEGORIES), IconSizes.get(IconSizes.GALLERY),
                IconSizes.get(IconSizes.TABLES) });
        assertEquals("the categories start at their size", before[IconSizes.CATEGORIES], categoryIconWidth(categories));
        assertEquals("the table starts at its size", before[IconSizes.TABLES], tableIconWidth(table));

        iconSizesBefore = before;
        table.contextMenu().menu(legacy("MenuClass.LayoutAppearance")).menu(legacy("MenuClass.IconSize")).click();
        SWTBotShell dialog = waitForShell(legacy("MenuClass.IconSize"));
        SWTBotSpinner[] spinners = new SWTBotSpinner[ICON_SPINNER_IDS.length];
        for (int kind = 0; kind < spinners.length; kind++) {
            assertTrue("the legacy label " + ICON_LABEL_KEYS[kind], hasLabel(dialog, legacy(ICON_LABEL_KEYS[kind])));
            spinners[kind] = dialog.bot().spinnerWithId(ICON_SPINNER_IDS[kind]);
            assertEquals("the spinner starts at the current size", before[kind], spinners[kind].getSelection());
            Spinner widget = spinners[kind].widget;
            assertEquals("the range and step of the legacy spinner", List.of(IconSizes.MIN, IconSizes.MAX,
                    IconSizes.STEP), ui(() -> List.of(widget.getMinimum(), widget.getMaximum(), widget.getIncrement())));
        }
        int[] chosen = { before[0] == 28 ? 26 : 28, before[1] == 30 ? 28 : 30, before[2] == 26 ? 24 : 26 };

        spinners[IconSizes.TABLES].setSelection(chosen[IconSizes.TABLES]);
        waitUntil("the table icons must take the new size at once",
                () -> tableIconWidth(table) == chosen[IconSizes.TABLES]);
        spinners[IconSizes.CATEGORIES].setSelection(chosen[IconSizes.CATEGORIES]);
        waitUntil("the category icons must take the new size at once",
                () -> categoryIconWidth(categories) == chosen[IconSizes.CATEGORIES]);
        spinners[IconSizes.GALLERY].setSelection(chosen[IconSizes.GALLERY]);
        assertEquals("the gallery size is kept", chosen[IconSizes.GALLERY],
                (int) ui(() -> IconSizes.get(IconSizes.GALLERY)));
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(dialog), TIMEOUT_MS);

        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertTrue("the categories in the file: " + lines, lines.contains("CatIconSize = " + chosen[0]));
        assertTrue("the gallery in the file: " + lines, lines.contains("GalleryIconSize = " + chosen[1]));
        assertTrue("the tables in the file: " + lines, lines.contains("TableIconSize = " + chosen[2]));
        assertTrue("the time of the save in the file: " + lines, lines.get(lines.size() - 1).startsWith("LastSaved = "));
    }

    /**
     * TA-06: "Go to parent" brings the evidence tree to the front with the
     * folder of the item selected (the folders above it expanded), which
     * filters the results to that folder, as a click on it does.
     */
    @Test
    public void goToParentSelectsTheFolderOfTheItemInTheEvidenceTree() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        int row = rowWithGrandparent(2_000);
        assumeTrue("the case needs an item two folders deep among the first rows", row >= 0);
        IItemId item = engineItemOfRow(row);
        int parentDoc = parentDocOf(item);
        int listed = table.rowCount();
        table.select(row);
        evidenceTreeSelected = true;
        table.contextMenu(legacy("MenuClass.GoToParent")).click();
        SWTBotTree tree = bot.treeWithId(EvidenceTreePart.TREE_WIDGET_ID);
        waitUntil("the evidence tree must select the parent of the item",
                () -> List.of(parentDoc).equals(selectedDocIds(tree)));
        assertTrue("the evidence tree must be on the screen", ui(() -> parts().isPartVisible(part(EVIDENCE_PART))));
        FilterStateService filters = service(FilterStateService.class);
        waitUntil("the folder must filter the results to its items", () -> filters.getActiveFilters()
                .containsKey(FilterStateService.EVIDENCE_TREE)
                && service(SearchService.class).getCurrent().size() < listed && currentResultHas(item));
    }

    /**
     * SI-03 (task T153): "Find similar documents" is enabled only with a case
     * whose index stores the term vectors the search needs (legacy
     * {@code MenuClass.java:288-291}, {@code IndexTaskConfig.isStoreTermVectors}):
     * enabled with the setting on, disabled with the setting turned off in the
     * engine configuration in memory (as {@code ExternalSimilarityTest} turns
     * the similarity tasks on and off), and disabled without a case. The
     * setting is put back; the case is closed and opened again, with the
     * bookmark files the close saves put back before it opens.
     */
    @Test
    public void findSimilarDocumentsFollowsTheTermVectorsOfTheIndexAndTheCase() throws Exception {
        // the legacy enablement does not depend on the highlighted item: no row is selected, so no
        // refresh of the related items runs into the close of the case below
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs an item", table.rowCount() > 0);
        IndexTaskConfig index = ConfigurationManager.get().findObject(IndexTaskConfig.class);
        assertNotNull("the index configuration of the case", index);
        boolean stored = index.isStoreTermVectors();
        try {
            setStoreTermVectors(index, true);
            assertEquals("with the term vectors the item is enabled", Boolean.TRUE,
                    menuItemEnabledById(table, ResultMenu.SIMILAR_DOCS_WIDGET_ID));
            setStoreTermVectors(index, false);
            assertEquals("without the term vectors the item is disabled", Boolean.FALSE,
                    menuItemEnabledById(table, ResultMenu.SIMILAR_DOCS_WIDGET_ID));
        } finally {
            setStoreTermVectors(index, stored);
        }

        Boolean[] withoutCase = new Boolean[1];
        waitUntil("the refresh of the related items of an earlier selection must end", () -> !auxRefreshRunning());
        SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS, () -> {
            try {
                withoutCase[0] = menuItemEnabledById(table, ResultMenu.SIMILAR_DOCS_WIDGET_ID);
            } finally {
                files.restore();
            }
        });
        assertEquals("without a case the item is disabled", Boolean.FALSE, withoutCase[0]);
        assertEquals("the case copy stores the term vectors: enabled again with the case", stored,
                menuItemEnabledById(table, ResultMenu.SIMILAR_DOCS_WIDGET_ID));
    }

    /**
     * TA-06: "Go to chat" shows the chat of a message in the viewers and
     * leaves the rows of the results (the scroll of the chat viewer to the
     * message, task T134, over a case with chats: {@code GoToChatTest}).
     */
    @Test
    public void goToChatShowsTheChatOfAMessageInTheViewers() throws Exception {
        IItemId message = firstMessageWithChat();
        assumeTrue("the case needs a chat message with its chat", message != null);
        SWTBotTable table = SearchBarDriver.runSearch(bot, BasicProps.ID + ":" + message.getId(), TIMEOUT_MS);
        assumeTrue("the search must list the message alone", table.rowCount() == 1);
        table.select(0);
        IItemId chat = ParentChat.chatOf(source(), message);
        ItemId expected = new ItemId(chat.getSourceId(), chat.getId());
        table.contextMenu(legacy("MenuClass.GoToChat")).click();
        waitUntil("the viewers must get the chat of the message", () -> {
            SelectionContext shared = ui(() -> (SelectionContext) application().getContext()
                    .get(UiEventTopics.SELECTION_KEY));
            return shared != null && GO_TO_CHAT_ORIGIN.equals(shared.originPartId())
                    && expected.equals(shared.activeItem());
        });
        assertEquals("the results keep their rows", 1, table.rowCount());
    }

    // ------------------------------------------------------------------
    // the menu

    /** The items of a menu as shown: the text, submenus indented, separators as "----". */
    private static List<String> describe(SWTBotRootMenu menu) {
        List<String> lines = UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> items = new ArrayList<>();
            describe(menu.widget, "", items);
            return items;
        });
        menu.hide();
        return lines;
    }

    private static void describe(Menu menu, String indent, List<String> lines) {
        for (MenuItem item : menu.getItems()) {
            lines.add(indent + ((item.getStyle() & SWT.SEPARATOR) != 0 ? "----" : item.getText()));
            if (item.getMenu() != null) {
                describe(item.getMenu(), indent + "  ", lines);
            }
        }
    }

    /** The lines of {@code shown} from the first one of {@code expected}, as many as it has. */
    private static List<String> itemsFrom(List<String> shown, List<String> expected) {
        int at = shown.indexOf(expected.get(0));
        assertTrue("the menu must have '" + expected.get(0) + "': " + shown, at >= 0);
        return shown.subList(at, Math.min(shown.size(), at + expected.size()));
    }

    private static boolean menuItemEnabled(SWTBotTable table, String text) {
        SWTBotMenu item = table.contextMenu(text);
        boolean enabled = item.isEnabled();
        item.hide();
        return enabled;
    }

    /**
     * Whether the item {@code widgetId} of the context menu of the results
     * table is enabled, as the menu shows it (its {@code SWT.Show} ran), or
     * {@code null} when the menu has no such item.
     */
    private static Boolean menuItemEnabledById(SWTBotTable table, String widgetId) {
        SWTBotRootMenu menu = table.contextMenu();
        try {
            return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
                for (MenuItem item : menu.widget.getItems()) {
                    if (widgetId.equals(item.getData(SWTBOT_KEY))) {
                        return item.getEnabled();
                    }
                }
                return null;
            });
        } finally {
            menu.hide();
        }
    }

    /**
     * Whether a refresh of the related items tables ({@code AuxTablesPart}, a
     * job named {@code aux-tables-refresh}) is waiting or running: one that
     * runs into the close of the case fails on the closed index reader (finding
     * of wave 5, lane D, step 4).
     */
    private static boolean auxRefreshRunning() {
        for (Job job : Job.getJobManager().find(null)) {
            if ("aux-tables-refresh".equals(job.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Turns the term vectors setting of the index configuration of the case on
     * or off in memory ({@code IndexTaskConfig} has no setter).
     */
    private static void setStoreTermVectors(IndexTaskConfig index, boolean value) throws ReflectiveOperationException {
        Field field = IndexTaskConfig.class.getDeclaredField("storeTermVectors");
        field.setAccessible(true);
        field.setBoolean(index, value);
    }

    // ------------------------------------------------------------------
    // dialogs

    private SWTBotShell waitForShell(String title) {
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** Waits for the information {@code message} titled {@code title} and closes it. */
    private void closeMessage(String title, String message) {
        waitUntil("the message must open: " + message, () -> messageShell(title, message) != null);
        SWTBotShell shell = new SWTBotShell(messageShell(title, message));
        shell.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(shell), TIMEOUT_MS);
    }

    private static Shell messageShell(String title, String message) {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())
                        && hasLabel(shell, message)) {
                    return shell;
                }
            }
            return null;
        });
    }

    private static boolean hasLabel(SWTBotShell shell, String text) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> hasLabel(shell.widget, text));
    }

    private static boolean hasLabel(Composite parent, String text) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Label label && text.equals(label.getText())) {
                return true;
            }
            if (child instanceof Composite composite && hasLabel(composite, text)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Closes the dialogs a failed step left open, the innermost first, then
     * activates the workbench window again (as {@code BookmarkActionsTest}).
     */
    private void closeOpenDialogs() {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            Shell dialog = UIThreadRunnable.syncExec((Result<Shell>) ContextMenuViewsTest::innermostDialog);
            if (dialog == null) {
                break;
            }
            try {
                new SWTBotShell(dialog).close();
            } catch (RuntimeException e) {
                // already gone, or not closed yet: tried again
            }
        }
        UIThreadRunnable.syncExec((VoidResult) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.getData("modelElement") instanceof MWindow) {
                    shell.forceActive();
                    return;
                }
            }
        });
    }

    /** UI thread: the visible shell, not a workbench window, with the most parent shells, or {@code null}. */
    private static Shell innermostDialog() {
        Shell innermost = null;
        int innermostDepth = -1;
        for (Shell shell : Display.getDefault().getShells()) {
            if (shell.isDisposed() || !shell.isVisible() || shell.getData("modelElement") instanceof MWindow) {
                continue;
            }
            int depth = 0;
            for (Composite parent = shell.getParent(); parent != null; parent = parent.getParent()) {
                depth++;
            }
            if (depth > innermostDepth) {
                innermost = shell;
                innermostDepth = depth;
            }
        }
        return innermost;
    }

    /** Whether the job of the keyword import is waiting or running. */
    private static boolean keywordImportRunning() {
        String name = legacy("MenuClass.ImportKeywords");
        return Stream.of(org.eclipse.core.runtime.jobs.Job.getJobManager().find(null))
                .anyMatch(job -> name.equals(job.getName()));
    }

    // ------------------------------------------------------------------
    // the views

    /** The columns of the results table: the field of each column and its width. */
    private static ResultColumns.Layout liveColumns(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<ResultColumns.Layout>) () -> {
            List<String> fields = new ArrayList<>();
            List<Integer> widths = new ArrayList<>();
            for (TableColumn column : table.widget.getColumns()) {
                if (column.getData() instanceof String field) {
                    fields.add(field);
                    widths.add(column.getWidth());
                }
            }
            return new ResultColumns.Layout(fields, widths);
        });
    }

    /** Widths within a point: the table may round a width at a scale other than 100%. */
    private static void assertWidths(String message, List<Integer> expected, List<Integer> actual) {
        assertEquals(message + ": " + actual, expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertTrue(message + ": " + expected + " but was " + actual, Math.abs(expected.get(i) - actual.get(i)) <= 1);
        }
    }

    /** Puts the columns of the table back through "Load last layout" over the layout they had. */
    private void putTheColumnsBack() {
        SWTBotTable table = bot.tableWithId(ColumnsDialogTest.RESULTS_TABLE_ID);
        if (liveColumns(table).equals(liveColumnsBefore)) {
            return;
        }
        ui(() -> ResultColumns.saveLayout(liveColumnsBefore));
        table.contextMenu().menu(legacy("MenuClass.ManageColumns")).menu(legacy("MenuClass.LoadLastColLayout")).click();
    }

    /** The entries of the list of the search bar: the keywords of the case, the separator and the history (T200). */
    private String[] comboItems() {
        return UIThreadRunnable.syncExec((Result<String[]>) () -> {
            Combo combo = (Combo) bot.comboBoxWithId(TriageFlowTest.SEARCH_COMBO_ID).widget;
            return combo.getItems();
        });
    }

    /** The width of the icon of the first row of the name column of the results, or -1. */
    private static int tableIconWidth(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<Integer>) () -> {
            TableColumn[] columns = table.widget.getColumns();
            for (int i = 0; i < columns.length; i++) {
                if (BasicProps.NAME.equals(columns[i].getData()) && table.widget.getItemCount() > 0) {
                    Image image = table.widget.getItem(0).getImage(i);
                    return image == null ? -1 : image.getBounds().width;
                }
            }
            return -1;
        });
    }

    /** The width of the first icon of the category tree, or -1. */
    private static int categoryIconWidth(SWTBotTree tree) {
        return UIThreadRunnable.syncExec((Result<Integer>) () -> firstIconWidth(tree.widget.getItems()));
    }

    private static int firstIconWidth(TreeItem[] items) {
        for (TreeItem item : items) {
            if (item.getImage() != null) {
                return item.getImage().getBounds().width;
            }
            if (item.getExpanded()) {
                int width = firstIconWidth(item.getItems());
                if (width > 0) {
                    return width;
                }
            }
        }
        return -1;
    }

    /** The doc ids of the folders selected in the evidence tree. */
    private static List<Integer> selectedDocIds(SWTBotTree tree) {
        return UIThreadRunnable.syncExec((Result<List<Integer>>) () -> {
            List<Integer> ids = new ArrayList<>();
            for (TreeItem item : tree.widget.getSelection()) {
                if (item.getData() instanceof EvidenceTreeModel.Node node) {
                    ids.add(node.docId);
                }
            }
            return ids;
        });
    }

    private Gallery waitForGallery() {
        waitUntil("the gallery must be on the screen", () -> findGallery() != null);
        return findGallery();
    }

    private static Gallery findGallery() {
        return UIThreadRunnable.syncExec((Result<Gallery>) () -> {
            Shell shell = mainShell();
            return shell == null ? null : findGallery(shell);
        });
    }

    private static Gallery findGallery(Composite parent) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery gallery && GalleryPart.GALLERY_WIDGET_ID.equals(child.getData(SWTBOT_KEY))
                    && child.isVisible()) {
                return gallery;
            }
            if (child instanceof Composite composite) {
                Gallery found = findGallery(composite);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static int cellWidth(Gallery gallery) {
        return UIThreadRunnable.syncExec(
                (Result<Integer>) () -> ((AbstractGridGroupRenderer) gallery.getGroupRenderer()).getItemWidth());
    }

    /** The zoom in button of the toolbar of the gallery part. */
    private static void clickGalleryZoomIn(Gallery gallery) {
        String tooltip = Messages.getString("RcpGallery.ZoomIn");
        UIThreadRunnable.syncExec((VoidResult) () -> {
            for (Control child : gallery.getParent().getChildren()) {
                if (child instanceof ToolBar bar) {
                    for (ToolItem item : bar.getItems()) {
                        if (tooltip.equals(item.getToolTipText())) {
                            item.notifyListeners(SWT.Selection, new Event());
                            return;
                        }
                    }
                }
            }
            throw new AssertionError("the gallery has no zoom in button");
        });
    }

    private static ImageData clipboardImage() {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            Clipboard clipboard = new Clipboard(Display.getDefault());
            try {
                return (ImageData) clipboard.getContents(ImageTransfer.getInstance());
            } finally {
                clipboard.dispose();
            }
        });
    }

    // ------------------------------------------------------------------
    // the case

    private IPEDMultiSource source() {
        return sessions.getSession().getSource();
    }

    private static IItemId engineItemOfRow(int row) {
        return service(SearchService.class).getCurrent().result().getItem(row);
    }

    private boolean currentResultHas(IItemId item) {
        MultiSearchResult result = service(SearchService.class).getCurrent().result();
        for (int i = 0; i < result.getLength(); i++) {
            IItemId listed = result.getItem(i);
            if (listed.getSourceId() == item.getSourceId() && listed.getId() == item.getId()) {
                return true;
            }
        }
        return false;
    }

    /** The first of {@code limit} rows whose item has a parent folder with a parent, or -1. */
    private int rowWithGrandparent(int limit) throws IOException {
        IPEDMultiSource source = source();
        MultiSearchResult result = service(SearchService.class).getCurrent().result();
        for (int row = 0; row < Math.min(limit, result.getLength()); row++) {
            Document doc = document(result.getItem(row));
            String parentId = doc.get(BasicProps.PARENTID);
            if (parentId == null) {
                continue;
            }
            IItemId parent = new iped.engine.data.ItemId(result.getItem(row).getSourceId(), Integer.parseInt(parentId));
            if (source.getLuceneId(parent) < 0) {
                continue;
            }
            Document parentDoc = document(parent);
            boolean folder = Boolean.parseBoolean(parentDoc.get(BasicProps.ISDIR))
                    || Boolean.parseBoolean(parentDoc.get(BasicProps.HASCHILD));
            if (folder && parentDoc.get(BasicProps.PARENTID) != null) {
                return row;
            }
        }
        return -1;
    }

    private int parentDocOf(IItemId item) throws IOException {
        int parentId = Integer.parseInt(document(item).get(BasicProps.PARENTID));
        return source().getLuceneId(new iped.engine.data.ItemId(item.getSourceId(), parentId));
    }

    private Document document(IItemId item) throws IOException {
        IPEDMultiSource source = source();
        return source.getReader().document(source.getLuceneId(item),
                Set.of(BasicProps.PARENTID, BasicProps.ISDIR, BasicProps.HASCHILD));
    }

    /** {@code type:<type>} for the first of {@code rows} rows whose item has a plain type, or {@code null}. */
    private String typeKeyword(int rows) {
        for (int row = 0; row < rows; row++) {
            IItem item = source().getItemByItemId(engineItemOfRow(row));
            String type = item == null ? null : item.getType();
            if (type != null && type.matches("[a-z0-9]{2,8}")) {
                return "type:" + type;
            }
        }
        return null;
    }

    /**
     * The first item for which "Go to chat" is enabled and finds a chat, or
     * {@code null}: the content types of the index that the legacy rule takes
     * (chat messages and their subtypes, UFED messages and vCards), then up
     * to 200 items of each.
     */
    private IItemId firstMessageWithChat() throws Exception {
        IPEDMultiSource source = source();
        // the whole types are in the doc values of the content type: its indexed field is tokenized
        // (wave 5, lane D, step 4: the terms of the field never parsed as a message type)
        List<String> types = new ArrayList<>();
        SortedDocValues values = MultiDocValues.getSortedValues(source.getReader(), BasicProps.CONTENTTYPE);
        if (values != null) {
            TermsEnum each = values.termsEnum();
            for (BytesRef term = each.next(); term != null; term = each.next()) {
                MediaType type = MediaType.parse(term.utf8ToString());
                if (type != null && (MediaTypes.isInstanceOf(type, MediaTypes.CHAT_MESSAGE_MIME)
                        || MediaTypes.UFED_MESSAGE_MIME.equals(type) || VCardParser.VCARD_MIME.equals(type))) {
                    types.add(term.utf8ToString());
                }
            }
        }
        for (String type : types) {
            IPEDSearcher searcher = new IPEDSearcher(source,
                    SortedDocValuesField.newSlowExactQuery(BasicProps.CONTENTTYPE, new BytesRef(type)));
            searcher.setRewritequery(false);
            MultiSearchResult candidates = searcher.multiSearch();
            for (int i = 0; i < Math.min(200, candidates.getLength()); i++) {
                IItemId candidate = candidates.getItem(i);
                if (ParentChat.isEnabledFor(source.getItemByItemId(candidate))
                        && ParentChat.chatOf(source, candidate) != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // the workbench

    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (!candidate.isDisposed() && candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

    /** UI thread: the main window of the model. */
    private static MWindow window() {
        Shell shell = mainShell();
        if (shell == null) {
            throw new IllegalStateException("the main window must be open");
        }
        return (MWindow) shell.getData("modelElement");
    }

    private static MApplication application() {
        return window().getContext().get(MApplication.class);
    }

    private static EPartService parts() {
        return window().getContext().get(EPartService.class);
    }

    private static MUIElement find(String id) {
        MUIElement element = window().getContext().get(EModelService.class).find(id, window());
        if (element == null) {
            throw new IllegalStateException("no " + id + " in the window");
        }
        return element;
    }

    private static MPart part(String id) {
        return (MPart) find(id);
    }

    /** UI thread: the id of the stack of a part. */
    private String stackOf(String partId) {
        MElementContainer<?> parent = part(partId).getParent();
        return parent == null ? null : parent.getElementId();
    }

    private static void showPart(String id, PartState state) {
        parts().showPart(part(id), state);
    }

    private static String activePartId() {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            MPart active = parts().getActivePart();
            return active == null ? null : active.getElementId();
        });
    }

    // ------------------------------------------------------------------

    private static IEclipsePreferences prefs() {
        return InstanceScope.INSTANCE.getNode(PREFS_NODE);
    }

    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private static List<String> reversed(List<String> list) {
        List<String> copy = new ArrayList<>(list);
        Collections.reverse(copy);
        return copy;
    }

    private static <T> T ui(java.util.function.Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static void ui(Runnable runnable) {
        UIThreadRunnable.syncExec((VoidResult) runnable::run);
    }

    /** A cleanup step that cannot stop the other ones. */
    private interface Step {
        void run() throws Exception;
    }

    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Exception | AssertionError e) {
            failures.add(e);
        }
    }

    private void waitUntil(String message, BooleanSupplier condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return message;
            }
        }, TIMEOUT_MS);
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ContextMenuViewsTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
