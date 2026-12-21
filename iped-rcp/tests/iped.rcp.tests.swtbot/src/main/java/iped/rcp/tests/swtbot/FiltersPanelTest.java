package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotList;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTreeItem;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.AgeEstimationConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.EnableTaskProperty;
import iped.engine.config.FaceRecognitionConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.Item;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.SimilarDocumentSearch;
import iped.engine.task.ImageThumbTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.AppliedFilters;
import iped.rcp.core.filters.AppliedFilters.Filter;
import iped.rcp.core.filters.AppliedFilters.Filterer;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.ExternalReferences;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SavedFiltersStore;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.filters.SkippedSavedFilters;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.filters.AppliedFiltersTree;
import iped.rcp.views.filters.FiltererMenu;
import iped.rcp.views.filters.FiltersPanelPart;
import iped.rcp.views.trees.BookmarkTreePart;
import iped.rcp.views.trees.CategoryTreePart;
import iped.search.IMultiSearchResult;
import iped.utils.UTF8Properties;

/**
 * The special entries of the legacy filter combo in the filters panel (task
 * T112, inventory FI-08 and FI-05; legacy {@code FilterManager.updateFilter},
 * {@code CheckedFilter} and {@code ChatsSelMessagesFilter}): the list of saved
 * filters starts with {@code [Checked]} and
 * {@code [Chats with Selected Messages]}, with the legacy labels and no
 * expression (typing one unselects the entry); "Update" with an entry lists
 * what the engine filter of the entry
 * ({@code filterChecked}, {@code filterChatsWithSelectedMessages}) lists over
 * the whole case; an entry and a saved filter replace each other, as the one
 * selection of the combo; "Clear" (the legacy {@code [No filter]}) lists the
 * whole case again.
 *
 * <p>
 * The workbench is shared by every UI test class: the items the test checks
 * and the chat messages it selects go through {@code BookmarkService} and are
 * put back, then the bookmark files byte for byte ({@link CaseBookmarkFiles});
 * the session then reads the bookmark state again from them, because a chat
 * message selected and unselected leaves an empty set of messages in memory
 * that a later save would write. The filters end cleared, and the filters
 * stack shows the tab it showed before.
 *
 * <p>
 * Task T151 (inventory FI-02): the saved filters are made, applied, changed
 * and removed with the buttons of the panel, the buttons of the legacy
 * {@code FilterManager} dialog, and each change is in the file of the saved
 * filters at once. That file is the file of the {@code argLine} of this
 * module ({@link SavedFiltersStore#FILE_PROP}), never
 * {@code ~/.iped/ipedFilters*.txt}: the test puts its bytes back, or removes
 * it when there was none.
 *
 * <p>
 * Task T192 (inventory FI-10): the list leaves out the default filters of the
 * face features the case lacks, as the legacy combo does; the test turns the
 * face recognition on in the configuration of the engine of the process and
 * reopens the case, then puts it back and reopens the case again.
 *
 * <p>
 * Task T233 (inventory FI-13): the part of the panel made after a filter was
 * applied shows the active filters from its creation on (in the list of the
 * applied filters since task T235). The workbench is one for every UI test
 * class and the part may exist already, so the test takes it out of the
 * rendering (e4 disposes it), applies the filter and puts it back; the stacks
 * it touched show the parts they showed before.
 *
 * <p>
 * Task T235 (inventory FI-14): the list of the applied filters of the legacy —
 * the legacy filterers by their names, the checked box on the alert color of
 * those with filters, which takes out only their filters, the filters as
 * children, the menu with "Clear filters", "Go to the referenced item" and the
 * threshold of the similar documents — over the case copy; the threshold leg
 * runs where the case stores the term vectors (the copies do), the leg of the
 * similar faces waits for a case with faces (decision "Faces (T173/T174)").
 * The menu opens through the menu-detect event of the tree and the box takes
 * a mouse-down event at its image, as a click there gives.
 *
 * <p>
 * Task T260 (inventory FI-15): the clears of the filter of the combo that the
 * panel does not make — "Clear" of every filter, the box and "Clear filters"
 * of the combo filterer in the list — leave the list of the saved filters
 * without a choice and the expression empty (the legacy combo back on
 * {@code [No filter]}), with one listing each ({@link FiltererClears}); the
 * trees whose filters "Clear" and the list take out lose their selection.
 */
public class FiltersPanelTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FiltersPanelTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;

    private static final String FILTERS_TAB = Messages.getString("App.appliedFilters");
    private static final String RESULTS_TAB = Messages.getString("App.Table");

    /** Id of the chat messages the test selects. */
    private static final String MESSAGE = "T112-swtbot";

    /** The saved filter the FI-02 test makes, and the two expressions it keeps under it. */
    private static final String SAVED_NAME = "T151 folders";
    private static final String FOLDERS = BasicProps.ISDIR + ":true";
    private static final String NOT_FOLDERS = BasicProps.ISDIR + ":false";

    /** The default filters of the face features (legacy names in {@code conf/DefaultFilters.txt}; task T192). */
    private static final String FILES_WITH_FACES = "Files with Faces";
    private static final String FILES_WITH_CHILD_FACES = "Files with Child Faces";

    /** The parts of the right stack and the part of the category tree ({@code Application.e4xmi}; task T233). */
    private static final String FILTERS_PART_ID = "iped.rcp.views.part.filterspanel";
    private static final String METADATA_PART_ID = "iped.rcp.views.part.metadata";
    private static final String CATEGORY_PART_ID = "iped.rcp.views.part.categorytree";
    private static final String BOOKMARK_PART_ID = "iped.rcp.views.part.bookmarktree";

    /** A node of the category tree: the name of the category and the count of its items. */
    private static final Pattern CATEGORY_LABEL = Pattern.compile("^(.*) \\(([\\d.,\\u00A0\\u202F]+)\\)$");

    /**
     * The widgets of the main window, looked up under its shell
     * ({@link MainWindow}, task T232): a bot of the active shell finds nothing
     * while another window of the desktop is in front (2026-12-08, wave 4 lane
     * C, as in {@code FacetPanelTest}). The dialogs of "New" are found among the
     * shells of the display.
     */
    private final SWTBot bot = MainWindow.bot();

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private FilterStateService filterState;
    private BookmarkService bookmarks;
    private CaseBookmarkFiles files;

    /** The checked state, before the test, of the items the test checks. */
    private final Map<ItemId, Boolean> checkedBefore = new LinkedHashMap<>();
    /** The items whose message {@link #MESSAGE} the test selected. */
    private final List<ItemId> chats = new ArrayList<>();

    /** The tab the filters stack showed before the test. */
    private CTabItem tabBefore;

    /** The file of the saved filters and its bytes before the FI-02 test ({@code null}: there was none). */
    private Path userFilters;
    private byte[] userFiltersBefore;

    @Before
    public void caseOpenWithoutFilters() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the filters panel test",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        filterState = service(FilterStateService.class);
        bookmarks = service(BookmarkService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        SWTBotCTabItem filtersTab = bot.cTabItem(FILTERS_TAB);
        tabBefore = UIThreadRunnable.syncExec((Result<CTabItem>) () -> filtersTab.widget.getParent().getSelection());
        SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        if (filterState.hasFilters() || searchService.isTimelineView()) {
            // filters, or the timeline view, an earlier test left: the counts
            // below are over the whole case, and "Clear" shows (task T227)
            clearAll();
        }
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        try {
            putTheSavedFiltersBack();
        } finally {
            leaveTheBookmarksAndTheFiltersAsFound();
        }
    }

    private void leaveTheBookmarksAndTheFiltersAsFound() throws Exception {
        try {
            try {
                for (Map.Entry<ItemId, Boolean> entry : checkedBefore.entrySet()) {
                    if (bookmarks.isChecked(entry.getKey()) != entry.getValue()) {
                        bookmarks.setChecked(entry.getKey(), entry.getValue());
                    }
                }
                for (ItemId chat : chats) {
                    bookmarks.setChatMessageSelected(chat, MESSAGE, false);
                }
            } finally {
                if (files != null) {
                    files.restore();
                    if (!chats.isEmpty()) {
                        // drops the empty sets of messages the unselection left in memory
                        sessions.getSession().getSource().getMultiBookmarks().loadState();
                    }
                }
            }
        } finally {
            try {
                if (filterState != null && filterState.hasFilters()) {
                    clearAll();
                }
                UIThreadRunnable.syncExec(() -> {
                    if (tabBefore != null && !tabBefore.isDisposed()) {
                        tabBefore.getParent().setSelection(tabBefore);
                    }
                });
                bot.cTabItem(RESULTS_TAB).activate();
            } catch (RuntimeException e) {
                // workbench in a bad state: the test already failed elsewhere
                LOGGER.warn("Could not restore the workbench after the test", e);
            }
        }
    }

    /**
     * The list starts with the two special entries of the combo, with the
     * legacy labels; an entry has no expression, and an expression typed with
     * an entry chosen unselects it, to be applied as an expression of its own.
     */
    @Test
    public void theSpecialEntriesOfTheComboOpenTheList() {
        bot.cTabItem(FILTERS_TAB).activate();
        SWTBotList list = bot.listWithId(FiltersPanelPart.SAVED_LIST_WIDGET_ID);
        assertTrue("the list must have the special entries", list.itemCount() >= 2);
        assertEquals("[" + Messages.getString("App.Checked") + "]", list.itemAt(0));
        assertEquals("[" + Messages.getString("App.ChatsWithSelectedMessages") + "]", list.itemAt(1));
        assertEquals(ComboFilters.Entry.CHECKED.label(), list.itemAt(0));
        assertEquals(ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES.label(), list.itemAt(1));

        SWTBotText expression = bot.textWithId(FiltersPanelPart.EXPRESSION_WIDGET_ID);
        list.select(1);
        assertEquals("an entry has no expression", "", expression.getText());
        expression.setText(BasicProps.ISDIR + ":true");
        assertEquals("an expression typed with an entry chosen must unselect it", 0, list.selectionCount());
        expression.setText("");
        if (list.itemCount() > 2) {
            list.select(2);
            String first = listedSavedFilters(sessions.getSession().getSource()).values().iterator().next();
            assertEquals("a saved filter shows its expression", first, expression.getText());
            list.select(0);
            assertEquals("choosing an entry empties the expression", "", expression.getText());
            assertEquals("the entry stays chosen", 1, list.selectionCount());
        }
    }

    /**
     * {@code [Checked]} lists the checked items of the case, as the engine
     * {@code filterChecked} over the whole case, and the filter shows among
     * the active filters with the legacy label.
     */
    @Test
    public void theCheckedEntryListsTheCheckedItems() throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        assumeTrue("the case needs items", all.getLength() >= 3);
        for (int i = 0; i < 3; i++) {
            ItemId item = toItemId(all.getItem(i));
            checkedBefore.put(item, bookmarks.isChecked(item));
            bookmarks.setChecked(item, true);
        }

        ResultSet result = applyEntry(0);
        IMultiSearchResult expected = source.getMultiBookmarks().filterChecked(all);
        assertEquals("[Checked] must count the checked items", expected.getLength(), result.size());
        assertEquals("[Checked] must list the checked items", keys(expected), keys(result.result()));
        for (ItemId item : checkedBefore.keySet()) {
            assertTrue("a checked item must be listed: " + item,
                    keys(result.result()).contains(item.sourceId() + ":" + item.id()));
        }
        assertEquals(ComboFilters.Entry.CHECKED, ComboFilters.active(filterState));
        assertEquals(ComboFilters.Entry.CHECKED.label(),
                filterState.getActiveFilters().get(FilterStateService.COMBO));
        LOGGER.info("T112 [Checked]: {} of {} items listed", result.size(), all.getLength());
    }

    /**
     * {@code [Chats with Selected Messages]} lists the chats with a message
     * selected through {@code BookmarkService} (the path of the chat viewer),
     * as the engine {@code filterChatsWithSelectedMessages}; a saved filter
     * then replaces the entry, and "Clear" lists the whole case again.
     */
    @Test
    public void theChatsEntryListsTheChatsWithSelectedMessages() throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        assumeTrue("the case needs items", all.getLength() >= 5);
        // the engine does not check that the item is a chat
        for (int row : new int[] { 3, 4 }) {
            ItemId chat = toItemId(all.getItem(row));
            chats.add(chat);
            bookmarks.setChatMessageSelected(chat, MESSAGE, true);
        }
        assertTrue(bookmarks.isChatMessageSelected(chats.get(0), MESSAGE));

        ResultSet result = applyEntry(1);
        IMultiSearchResult expected = source.getMultiBookmarks().filterChatsWithSelectedMessages(all);
        assertEquals("[Chats with Selected Messages] must count the chats with selected messages",
                expected.getLength(), result.size());
        Set<String> listed = keys(result.result());
        assertEquals("[Chats with Selected Messages] must list the chats with selected messages", keys(expected),
                listed);
        for (ItemId chat : chats) {
            assertTrue("a chat with a selected message must be listed: " + chat,
                    listed.contains(chat.sourceId() + ":" + chat.id()));
        }
        assertEquals(ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES, ComboFilters.active(filterState));

        int savedRow = firstParseableSavedFilterRow(source);
        if (savedRow >= 0) {
            // one entry at a time, as the combo: the saved filter replaces the special entry
            ResultSet saved = apply(savedRow);
            assertNull("a saved filter must replace the entry of the combo", ComboFilters.active(filterState));
            assertTrue("the saved filter must be applied",
                    filterState.getActiveFilters().containsKey(FilterStateService.SAVED_FILTER));
            LOGGER.info("T112 saved filter of row {} replaced [Chats with Selected Messages]: {} items", savedRow,
                    saved.size());
            applyEntry(1);
            assertFalse("an entry of the combo must replace the saved filter",
                    filterState.getActiveFilters().containsKey(FilterStateService.SAVED_FILTER));
        } else {
            LOGGER.info("T112: no saved filter of the case parses, the replacement leg is left to the harness");
        }

        ResultSet cleared = clearAll();
        assertFalse("Clear must leave no filter", filterState.hasFilters());
        assertEquals("Clear must list the whole case again", all.getLength(), cleared.size());
    }

    /**
     * FI-10 (task T192; legacy {@code FilterManager.registerSkipComboFilterCondition}
     * and {@code updateFilter}, {@code FilterManager.java:142-144,151-159,175-178}):
     * with the face recognition and the age estimation disabled and neither
     * {@code face_count} nor {@code faceAge:labels} in the index, as in the
     * copy of the case, the list leaves out "Files with Faces" and "Files with
     * Child Faces" and lists every other saved filter in its order, while the
     * saved filters keep both. With the face recognition turned on in the
     * configuration of the engine, the case opened again lists "Files with
     * Faces" and still leaves out "Files with Child Faces", whose feature
     * stays off; turned off again, the case opened again leaves both out. The
     * condition with the fields in the index is {@code SkippedSavedFiltersTest}
     * (the copies of the case have no faces).
     */
    @Test
    public void theFaceFiltersAreListedOnlyWithTheirFeature() throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        FieldInfos fields = source.getLeafReader().getFieldInfos();
        assumeTrue("the case must have no faces", fields.fieldInfo(ExtraProperties.FACE_COUNT) == null
                && fields.fieldInfo(ExtraProperties.FACE_AGE_LABELS) == null);
        EnableTaskProperty faces = ConfigurationManager.get()
                .getEnableTaskConfigurable(FaceRecognitionConfig.enableParam);
        EnableTaskProperty ages = ConfigurationManager.get().getEnableTaskConfigurable(AgeEstimationConfig.enableParam);
        assertNotNull("the configuration must have the enable property of the face recognition", faces);
        assertNotNull("the configuration must have the enable property of the age estimation", ages);
        assumeTrue("the case must have the face features off", !faces.isEnabled() && !ages.isEnabled());
        Map<String, String> saved = new SavedFiltersStore(source).getAll();
        assumeTrue("the case must have the default filters of the faces",
                saved.containsKey(FILES_WITH_FACES) && saved.containsKey(FILES_WITH_CHILD_FACES));

        List<String> withoutFaces = listOf(saved, Set.of(FILES_WITH_FACES, FILES_WITH_CHILD_FACES));
        assertEquals("the special entries and the saved filters", saved.size() + ComboFilters.Entry.values().length - 2,
                withoutFaces.size());
        waitForTheList("the list without the filters of the faces", withoutFaces);
        try {
            SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS, () -> faces.setEnabled(true));
            waitForTheList("the list with the face recognition on", listOf(saved, Set.of(FILES_WITH_CHILD_FACES)));
        } finally {
            faces.setEnabled(false);
            SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS);
        }
        waitForTheList("the list with the face recognition off again", withoutFaces);
        LOGGER.info("T192: {} saved filters, {} listed without the face features, '{}' listed with the face "
                + "recognition on", saved.size(), withoutFaces.size() - ComboFilters.Entry.values().length,
                SavedFiltersStore.localizedName(FILES_WITH_FACES));
    }

    /**
     * What the list shows: the special entries of the combo, then the
     * localized name of each saved filter of {@code saved} in its order,
     * without those of {@code skipped}.
     */
    private static List<String> listOf(Map<String, String> saved, Set<String> skipped) {
        List<String> items = new ArrayList<>();
        for (ComboFilters.Entry entry : ComboFilters.Entry.values()) {
            items.add(entry.label());
        }
        for (String name : saved.keySet()) {
            if (!skipped.contains(name)) {
                items.add(SavedFiltersStore.localizedName(name));
            }
        }
        return items;
    }

    /** Waits until the list of the panel shows {@code expected} (the case of a reopen loads it later). */
    private void waitForTheList(String what, List<String> expected) {
        bot.cTabItem(FILTERS_TAB).activate();
        SWTBotList list = bot.listWithId(FiltersPanelPart.SAVED_LIST_WIDGET_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return expected.equals(List.of(list.getItems()));
            }

            @Override
            public String getFailureMessage() {
                return what + ": the list shows " + List.of(list.getItems()) + " instead of " + expected;
            }
        }, SEARCH_TIMEOUT_MS);
    }

    /**
     * FI-02 (task T151; legacy {@code FilterManager.actionPerformed},
     * {@code FilterManager.java:293-318}): "New" asks the name, with the name
     * of the selected filter to start from, and keeps the expression under it,
     * unless the list has a filter of that name; "Update" applies the new
     * filter; "Save" keeps another expression under the selected name;
     * "Delete" removes it. Each change is in the file of the saved filters at
     * once, in the format of the legacy dialog (the properties it reads with
     * {@code UTF8Properties}), and a store read anew from it lists the change.
     */
    @Test
    public void newUpdateSaveAndDeleteKeepTheSavedFiltersInTheirFile() throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        int existingRow = firstParseableSavedFilterRow(source);
        assumeTrue("the case needs a saved filter", existingRow >= 0);
        rememberTheSavedFilters();
        bot.cTabItem(FILTERS_TAB).activate();
        SWTBotList list = bot.listWithId(FiltersPanelPart.SAVED_LIST_WIDGET_ID);
        SWTBotText expression = bot.textWithId(FiltersPanelPart.EXPRESSION_WIDGET_ID);
        assumeTrue("the list must not have the filter of the test", list.indexOf(SAVED_NAME) < 0);

        // New: the name of the selected filter to start from, the expression of the field
        list.select(existingRow);
        String existingName = list.itemAt(existingRow);
        expression.setText(FOLDERS);
        SWTBotShell dialog = clickNew();
        assertEquals("New starts from the name of the selected filter", existingName, dialog.bot().text().getText());
        dialog.bot().text().setText(SAVED_NAME);
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(dialog), SEARCH_TIMEOUT_MS);
        assertTrue("the list must show the new filter", list.indexOf(SAVED_NAME) >= 0);
        assertEquals("the file keeps the new filter", FOLDERS, savedInTheFile(SAVED_NAME));
        assertEquals("a store read anew lists it", FOLDERS, new SavedFiltersStore(source).getExpression(SAVED_NAME));

        // New with a name the list has saves nothing
        list.select(list.indexOf(SAVED_NAME));
        assertEquals("the new filter shows its expression", FOLDERS, expression.getText());
        expression.setText(NOT_FOLDERS);
        dialog = clickNew();
        assertEquals("New starts from the name of the selected filter", SAVED_NAME, dialog.bot().text().getText());
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(dialog), SEARCH_TIMEOUT_MS);
        assertEquals("a name the list has saves nothing", FOLDERS, savedInTheFile(SAVED_NAME));

        // Update applies the new filter
        list.select(list.indexOf(SAVED_NAME));
        ResultSet applied = clickAndWait(FiltersPanelPart.APPLY_WIDGET_ID, "'" + SAVED_NAME + "'");
        assertEquals("the new filter lists its items", new IPEDSearcher(source, FOLDERS).multiSearch().getLength(),
                applied.size());
        assertEquals("the new filter is the saved filter applied", SAVED_NAME,
                filterState.getActiveFilters().get(FilterStateService.SAVED_FILTER));

        // Save keeps another expression under the selected name
        bot.cTabItem(FILTERS_TAB).activate();
        list.select(list.indexOf(SAVED_NAME));
        expression.setText(NOT_FOLDERS);
        bot.buttonWithId(FiltersPanelPart.SAVE_WIDGET_ID).click();
        assertEquals("Save keeps the expression in the file", NOT_FOLDERS, savedInTheFile(SAVED_NAME));
        assertEquals("a store read anew lists it", NOT_FOLDERS,
                new SavedFiltersStore(source).getExpression(SAVED_NAME));
        assertEquals("the filter stays selected", List.of(SAVED_NAME), List.of(list.selection()));

        // Delete removes it
        bot.buttonWithId(FiltersPanelPart.DELETE_WIDGET_ID).click();
        assertTrue("the list drops the filter", list.indexOf(SAVED_NAME) < 0);
        assertNull("the file drops the filter", savedInTheFile(SAVED_NAME));
        assertNull("a store read anew drops it", new SavedFiltersStore(source).getExpression(SAVED_NAME));
        assertEquals("the expression field empties", "", expression.getText());
        LOGGER.info("T151 FI-02: '{}' made, applied ({} items), saved and deleted in {}", SAVED_NAME, applied.size(),
                userFilters);
    }

    /**
     * Clicks "New" of the saved filters and waits for the dialog that asks the
     * name, by its shell, active or not (task T232).
     */
    private SWTBotShell clickNew() {
        bot.buttonWithId(FiltersPanelPart.NEW_WIDGET_ID).click();
        String title = Messages.getString("FilterManager.Title");
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, SEARCH_TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /**
     * Records the bytes of the file of the saved filters, the file the panel
     * writes ({@link SavedFiltersStore#userFile()}, the file of the legacy
     * {@code FilterManager.getGlobalFilterFile} out of the tests): the file of
     * the {@code argLine} of this module, never the one of the user.
     */
    private void rememberTheSavedFilters() throws IOException {
        String property = System.getProperty(SavedFiltersStore.FILE_PROP);
        assumeTrue("the saved filters file of the tests must be set (argLine of the module)",
                property != null && !property.isBlank());
        Path file = SavedFiltersStore.userFile().toPath().toAbsolutePath().normalize();
        assertFalse("never the saved filters of the user: " + file,
                file.startsWith(Path.of(System.getProperty("user.home"), ".iped").toAbsolutePath().normalize()));
        userFiltersBefore = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        userFilters = file;
    }

    /** The expression the file of the saved filters keeps under {@code name}, or {@code null}. */
    private String savedInTheFile(String name) throws IOException {
        UTF8Properties saved = new UTF8Properties();
        if (Files.isRegularFile(userFilters)) {
            saved.load(userFilters.toFile());
        }
        return saved.getProperty(name);
    }

    /**
     * After the FI-02 test: the filter of the test removed from the panel (its
     * store writes the file), then the bytes of the file put back.
     */
    private void putTheSavedFiltersBack() throws IOException {
        if (userFilters == null) {
            return;
        }
        try {
            bot.cTabItem(FILTERS_TAB).activate();
            SWTBotList list = bot.listWithId(FiltersPanelPart.SAVED_LIST_WIDGET_ID);
            int row = list.indexOf(SAVED_NAME);
            if (row >= 0) {
                list.select(row);
                bot.buttonWithId(FiltersPanelPart.DELETE_WIDGET_ID).click();
            }
        } finally {
            if (userFiltersBefore == null) {
                Files.deleteIfExists(userFilters);
            } else {
                Files.write(userFilters, userFiltersBefore);
            }
        }
    }

    /**
     * FI-13 (task T233; legacy {@code FiltersPanel}, built with the window,
     * {@code App.java:728,863-864}, whose tree reads the filterers at each
     * paint, {@code FiltersTreeModel.java:43-58}): with the metadata tab in
     * front, a category applied through the category tree while the part of
     * the filters panel does not exist (taken out of the rendering, as
     * {@code TriageExportTest.createTheSearchBarAnew} does) is in the label of
     * the active filters as soon as the part is back and its tab comes to the
     * front, before any other change of the filters. Without the fill at the
     * creation of the part the label stays empty until the next change (smoke
     * C of the release {@code rel-4}). "Clear" of every filter says then "Clear
     * Filter" for the one filter (task T227, inventory FI-12): without the
     * fill at the creation it would stay out of the layout. The right stack
     * then shows the part it showed before.
     */
    @Test
    public void thePartMadeAfterAFilterShowsTheActiveFilters() throws Exception {
        MPart rightBefore = shownInTheStackOf(FILTERS_PART_ID);
        MPart leftBefore = shownInTheStackOf(CATEGORY_PART_ID);
        SWTBotTreeItem root = null;
        try {
            showPart(METADATA_PART_ID);
            renderFiltersPart(false);
            assertNull("the part of the filters panel is out of the rendering", filtersPartObject());
            root = categoryRoot();
            String category = applyACategory(root);

            AtomicInteger changes = new AtomicInteger();
            Runnable stopCounting = filterState.addChangeListener(changes::incrementAndGet);
            Shown categories;
            String clear;
            Map<String, String> active;
            try {
                renderFiltersPart(true);
                bot.cTabItem(FILTERS_TAB).activate();
                assertNotNull("the tab of the filters panel made the part", filtersPartObject());
                // T235: the list of the applied filters in place of the label
                categories = node(shown(bot.treeWithId(FiltersPanelPart.ACTIVE_FILTERS_WIDGET_ID)),
                        CATEGORY_FILTERER);
                clear = clearAllShown();
                active = filterState.getActiveFilters();
                assertEquals("no other change of the filters while the part was made", 0, changes.get());
            } finally {
                stopCounting.run();
            }
            assertTrue("the category is an active filter: " + active,
                    active.containsKey(FilterStateService.CATEGORIES));
            assertTrue("the list of the part made after the filter shows the category filter with its box ('Clear'"
                    + " shows " + clear + "): " + categories, categories.box());
            assertEquals("the list of the part made after the filter shows the category",
                    termsOfTheCategoryFilter(), categories.filters());
            String label = categories.name() + " " + categories.filters();
            // T227: "Clear" follows the filters of the moment from the creation on
            assertEquals("'Clear' of the part made after the filter, one filter", 1,
                    filterState.getNumFilters(searchService.isTimelineView()));
            assertEquals("'Clear' of the part made after the filter", Messages.getString("App.ClearFilter"), clear);
            LOGGER.info("T233 FI-13: the part made after the category '{}' shows '{}' and '{}'", category, label,
                    clear);
        } finally {
            renderFiltersPart(true);
            if (root != null) {
                takeTheCategoryOut(root);
            }
            showPart(rightBefore);
            showPart(leftBefore);
        }
        assertSame("the right stack shows the part it showed before", rightBefore,
                shownInTheStackOf(FILTERS_PART_ID));
    }

    /**
     * FI-12 (task T227; legacy {@code ClearFilterButton.setNumberOfFilters},
     * {@code ClearFilterButton.java:39-53}, with the number of filters of the
     * listing, {@code UICaseSearchFilterListener.java:44}): without a filter
     * "Clear" is out of the layout; with a category of the category tree it
     * says "Clear Filter"; with it and the bookmark filter of the bookmark tree
     * ("[No Bookmarks]"), "Clear Filters"; its click lists the whole case
     * without filters, and it goes, as in the Swing UI. The count itself
     * against the legacy {@code getNumFilters} is
     * {@code ClearFilterCountParityTest}.
     */
    @Test
    public void clearSaysHowManyFiltersAndGoesWithoutOne() throws Exception {
        MPart leftBefore = shownInTheStackOf(CATEGORY_PART_ID);
        SWTBotTreeItem categories = null;
        SWTBotTreeItem bookmarkNodes = null;
        try {
            bot.cTabItem(FILTERS_TAB).activate();
            int total = searchService.getCurrent().size();
            assertEquals("no filter", 0, filterState.getNumFilters(searchService.isTimelineView()));
            waitForClearAll("without a filter", null);

            SWTBotTreeItem categoryNodes = categoryRoot();
            String category = applyACategory(categoryNodes);
            categories = categoryNodes;
            waitForClearAll("with the category " + category, Messages.getString("App.ClearFilter"));

            SWTBotTreeItem bookmarkTree = bookmarkRoot();
            applyNoBookmarks(bookmarkTree);
            bookmarkNodes = bookmarkTree;
            waitForClearAll("with the category and the bookmark filter", Messages.getString("App.ClearFilters"));
            assertEquals("two filters", 2, filterState.getNumFilters(searchService.isTimelineView()));

            ResultSet cleared = clearAll();
            assertFalse("'Clear' takes every filter out: " + filterState.getActiveFilters(),
                    filterState.hasFilters());
            assertEquals("'Clear' lists the whole case again", total, cleared.size());
            // T260: the trees whose filters 'Clear' took out keep no selection
            assertEquals("the category tree after 'Clear'", 0, treeSelectionCount(CategoryTreePart.TREE_WIDGET_ID));
            assertEquals("the bookmark tree after 'Clear'", 0, treeSelectionCount(BookmarkTreePart.TREE_WIDGET_ID));
            bot.cTabItem(FILTERS_TAB).activate();
            waitForClearAll("after its click", null);
            LOGGER.info("T227 FI-12: '{}' with the category {}, '{}' with the bookmark filter too, out after the"
                    + " click ({} items listed)", Messages.getString("App.ClearFilter"), category,
                    Messages.getString("App.ClearFilters"), cleared.size());
        } finally {
            // the trees that filtered lose their selection with their filters (task
            // T260): their roots, as they started, which list only for a filter left
            if (bookmarkNodes != null) {
                selectTheRootAgain(BOOKMARK_PART_ID, bookmarkNodes, FilterStateService.BOOKMARKS);
            }
            if (categories != null) {
                selectTheRootAgain(CATEGORY_PART_ID, categories, FilterStateService.CATEGORIES);
            }
            showPart(leftBefore);
        }
    }

    // ------------------------------------------------------------------
    // the list of the applied filters (task T235)

    /** The legacy filterers of the list the legs use (the ids of {@link AppliedFilters}). */
    private static final String CATEGORY_FILTERER = "iped.app.ui.CategoryTreeListener";
    private static final String BOOKMARK_FILTERER = "iped.app.ui.BookmarksTreeListener";
    private static final String DUPLICATES_FILTERER = "iped.app.ui.App$DuplicatesFilterer";
    private static final String SEARCH_FILTERER = "iped.app.ui.App$SearchFilterer";
    private static final String DOCUMENTS_FILTERER = "iped.app.ui.App$SimilarDocumentFilterer";
    private static final String IMAGES_FILTERER = "iped.app.ui.App$SimilarImagesQueryFilterer";

    /**
     * FI-14 (task T235; legacy {@code FiltersPanel.java:80-127},
     * {@code CheckBoxTreeCellRenderer.java:58-100}, {@code FiltererMenu.java:
     * 28-57}): with a category, the bookmark filter "[No Bookmarks]" and the
     * duplicates filter on, the list shows the legacy filterers in the legacy
     * order by their names ("Filtro de Categorias", "Filtro de Marcadores"...
     * in Portuguese), those three with the checked box on the alert color of
     * the legacy and their filters — the normalized name of the category the
     * query searches, "[No Bookmarks]", the text of the duplicates filter —,
     * the others without box nor filters. The box of the category takes out
     * only it and lists again; "Clear filters" of the menu of the bookmark
     * filterer takes out only it and lists again; the box of the duplicates
     * takes it out, and the duplicates box of the panel follows its slot.
     */
    @Test
    public void theListShowsTheFiltersOfEachFiltererAndItsBoxAndMenuTakeOutOnlyThem() throws Exception {
        MPart leftBefore = shownInTheStackOf(CATEGORY_PART_ID);
        SWTBotTreeItem categories = null;
        SWTBotTreeItem bookmarkNodes = null;
        try {
            SWTBotTree list = appliedFilters();
            List<String> names = AppliedFilters.LEGACY_IDS.stream().map(AppliedFilters::name).toList();
            List<Shown> before = shown(list);
            assertTrue("the legacy filterers come first: " + before, before.size() >= names.size());
            assertEquals("the legacy filterers by their names, in the legacy order", names,
                    before.stream().map(Shown::name).toList().subList(0, names.size()));
            for (Shown node : before) {
                assertFalse("no filter yet: " + node, node.box());
                assertEquals("no filter yet: " + node, List.of(), node.filters());
            }

            SWTBotTreeItem categoryNodes = categoryRoot();
            String category = applyACategory(categoryNodes);
            categories = categoryNodes;
            SWTBotTreeItem bookmarkTree = bookmarkRoot();
            applyNoBookmarks(bookmarkTree);
            bookmarkNodes = bookmarkTree;
            long beforeDuplicates = searchService.getCurrent().generation();
            bot.cTabItem(FILTERS_TAB).activate();
            bot.checkBoxWithId(FiltersPanelPart.DUPLICATES_WIDGET_ID).click();
            waitForListing(beforeDuplicates, "the duplicates filter",
                    listed -> filterState.getActiveFilters().containsKey(FilterStateService.DUPLICATES));

            list = appliedFilters();
            List<String> category0 = termsOfTheCategoryFilter();
            String noBookmarks = Messages.getString("BookmarksTreeModel.NoBookmarks", new Object[0]);
            String duplicates = Messages.getString("FilterValue.Duplicates");
            Shown categoryNode = waitForNode(list, CATEGORY_FILTERER,
                    node -> node.box() && node.filters().equals(category0),
                    "the category filterer with the category " + category);
            Shown bookmarkNode = waitForNode(list, BOOKMARK_FILTERER,
                    node -> node.box() && node.filters().equals(List.of(noBookmarks)), "the bookmark filterer");
            Shown duplicatesNode = waitForNode(list, DUPLICATES_FILTERER,
                    node -> node.box() && node.filters().equals(List.of(duplicates)), "the duplicates filterer");
            RGB alert = new RGB(AppliedFiltersTree.ALERT_RED, AppliedFiltersTree.ALERT_GREEN,
                    AppliedFiltersTree.ALERT_BLUE);
            for (Shown node : List.of(categoryNode, bookmarkNode, duplicatesNode)) {
                assertEquals("the alert color of the legacy on " + node.name(), alert, node.background());
            }
            for (Shown node : shown(list)) {
                if (!List.of(CATEGORY_FILTERER, BOOKMARK_FILTERER, DUPLICATES_FILTERER).contains(node.id())) {
                    assertFalse("no box on " + node, node.box());
                    assertEquals("no filter on " + node, List.of(), node.filters());
                }
            }
            LOGGER.info("T235 FI-14: {} {}, {} {}, {} {}", categoryNode.name(), categoryNode.filters(),
                    bookmarkNode.name(), bookmarkNode.filters(), duplicatesNode.name(), duplicatesNode.filters());

            // the box of the category takes out only it
            long beforeBox = searchService.getCurrent().generation();
            clickTheBox(list, CATEGORY_FILTERER);
            waitForListing(beforeBox, "the box of the category",
                    listed -> !filterState.getActiveFilters().containsKey(FilterStateService.CATEGORIES)
                            && filterState.getActiveFilters().containsKey(FilterStateService.BOOKMARKS)
                            && filterState.getActiveFilters().containsKey(FilterStateService.DUPLICATES));
            list = appliedFilters();
            waitForNode(list, CATEGORY_FILTERER, node -> !node.box() && node.filters().isEmpty(),
                    "the category filterer without filters");
            // T260: the category tree keeps no selection
            assertEquals("the category tree after its box", 0, treeSelectionCount(CategoryTreePart.TREE_WIDGET_ID));

            // "Clear filters" of the menu of the bookmark filterer takes out only it
            SWTBotShell menu = openTheMenu(list, BOOKMARK_FILTERER, -1);
            assertFalse("no 'Go to' on a filterer", hasWidget(menu, FiltererMenu.GO_TO_WIDGET_ID));
            assertFalse("no threshold on a filterer", hasWidget(menu, FiltererMenu.THRESHOLD_WIDGET_ID));
            long beforeMenu = searchService.getCurrent().generation();
            menu.bot().buttonWithId(FiltererMenu.CLEAR_WIDGET_ID).click();
            waitForListing(beforeMenu, "'Clear filters' of the bookmark filterer",
                    listed -> !filterState.getActiveFilters().containsKey(FilterStateService.BOOKMARKS)
                            && filterState.getActiveFilters().containsKey(FilterStateService.DUPLICATES));
            list = appliedFilters();
            waitForNode(list, BOOKMARK_FILTERER, node -> !node.box(), "the bookmark filterer without filters");
            waitForNode(list, DUPLICATES_FILTERER, Shown::box, "the duplicates filterer still on");
            // T260: the bookmark tree keeps no selection
            assertEquals("the bookmark tree after its menu", 0, treeSelectionCount(BookmarkTreePart.TREE_WIDGET_ID));
            assertTrue("the duplicates box of the panel stays on",
                    bot.checkBoxWithId(FiltersPanelPart.DUPLICATES_WIDGET_ID).isChecked());

            // the box of the duplicates takes it out, and the box of the panel follows its slot
            long beforeDuplicatesBox = searchService.getCurrent().generation();
            clickTheBox(list, DUPLICATES_FILTERER);
            waitForListing(beforeDuplicatesBox, "the box of the duplicates", listed -> !filterState.hasFilters());
            bot.cTabItem(FILTERS_TAB).activate();
            waitUntil("the duplicates box of the panel must follow its slot",
                    () -> !bot.checkBoxWithId(FiltersPanelPart.DUPLICATES_WIDGET_ID).isChecked(), SEARCH_TIMEOUT_MS);
        } finally {
            // the trees that filtered lose their selection with their filters (task
            // T260): their roots, as they started, which list only for a filter left
            if (bookmarkNodes != null) {
                selectTheRootAgain(BOOKMARK_PART_ID, bookmarkNodes, FilterStateService.BOOKMARKS);
            }
            if (categories != null) {
                selectTheRootAgain(CATEGORY_PART_ID, categories, FilterStateService.CATEGORIES);
            }
            showPart(leftBefore);
        }
    }

    // ------------------------------------------------------------------
    // the clears of the filter of the combo (task T260)

    /** The combo filterer of the list: the saved filter and the special entry (the id of {@code AppliedFilters}). */
    private static final String COMBO_FILTERER = "iped.app.ui.ComboFilterer";

    /**
     * FI-15 (task T260; legacy {@code FilterManager.clearFilter}, which puts
     * the combo back on its first entry, {@code [No filter]}, without listing
     * again): a saved filter applied with "Update" keeps its row chosen and its
     * expression; each clear of the filter of the combo that the panel does
     * not make — "Clear" of every filter, the box of the combo filterer in the
     * list of the applied filters and "Clear filters" of its menu
     * ({@link FiltererClears}) — leaves no row chosen and the expression
     * empty, with one listing, the one of the clear, which lists the whole
     * case; the special entry {@code [Checked]} likewise, by its box. A saved
     * filter and the special entry that replace each other through "Update"
     * keep the row chosen: those clears are the panel's own.
     */
    @Test
    public void eachClearOfTheComboFilterTakesTheChoiceOfTheSavedFiltersOut() throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        int row = firstParseableSavedFilterRow(source);
        assumeTrue("the case needs a saved filter whose expression parses", row >= 0);
        String expression = new ArrayList<>(listedSavedFilters(source).values())
                .get(row - ComboFilters.Entry.values().length);
        int total = searchService.getCurrent().size();

        for (FiltererClears.Way way : FiltererClears.Way.values()) {
            String round = "the saved filter, " + way;
            apply(row);
            assertTrue(round + ": the saved filter applies",
                    filterState.getActiveFilters().containsKey(FilterStateService.SAVED_FILTER));
            assertSavedChoice(round + ", applied", row, expression);
            ResultSet cleared = FiltererClears.clear(way, COMBO_FILTERER, searchService);
            assertEquals(round + ": the clear lists the whole case", total, cleared.size());
            assertNoComboFilter(round);
            assertSavedChoice(round + ", cleared", -1, "");
        }

        // [Checked] with an item checked (put back after the test), by its box
        ItemId checked = toItemId(new IPEDSearcher(source, "").multiSearch().getItem(0));
        checkedBefore.put(checked, bookmarks.isChecked(checked));
        bookmarks.setChecked(checked, true);
        applyEntry(0);
        assertSavedChoice("[Checked], applied", 0, "");
        ResultSet cleared = FiltererClears.clear(FiltererClears.Way.BOX, COMBO_FILTERER, searchService);
        assertEquals("[Checked]: the clear lists the whole case", total, cleared.size());
        assertNoComboFilter("[Checked]");
        assertSavedChoice("[Checked], cleared", -1, "");

        // replacing each other through "Update": the panel's own clears keep the row chosen
        apply(row);
        applyEntry(0);
        assertSavedChoice("[Checked] in place of the saved filter", 0, "");
        assertFalse("[Checked] takes the saved filter out",
                filterState.getActiveFilters().containsKey(FilterStateService.SAVED_FILTER));
        apply(row);
        assertSavedChoice("the saved filter in place of [Checked]", row, expression);
        assertNull("the saved filter takes [Checked] out", ComboFilters.active(filterState));
        LOGGER.info("T260 FI-15: '{}' and [Checked] left the list of the saved filters without a choice with each"
                + " clear, one listing each", expression);
    }

    /** The row chosen in the list of the saved filters ({@code -1}: none) and the expression shown. */
    private void assertSavedChoice(String what, int row, String expression) {
        bot.cTabItem(FILTERS_TAB).activate();
        SWTBotList list = bot.listWithId(FiltersPanelPart.SAVED_LIST_WIDGET_ID);
        assertEquals(what + ": the row chosen in the saved filters", row,
                (int) UIThreadRunnable.syncExec((Result<Integer>) () -> list.widget.getSelectionIndex()));
        assertEquals(what + ": the expression", expression,
                bot.textWithId(FiltersPanelPart.EXPRESSION_WIDGET_ID).getText());
    }

    /** No filter of the combo: neither the saved filter nor a special entry. */
    private void assertNoComboFilter(String what) {
        Map<String, String> active = filterState.getActiveFilters();
        assertFalse(what + ": the saved filter goes: " + active, active.containsKey(FilterStateService.SAVED_FILTER));
        assertFalse(what + ": the special entry goes: " + active, active.containsKey(FilterStateService.COMBO));
    }

    /** The number of nodes selected in the tree {@code treeId} of the main window (shown or not). */
    private static int treeSelectionCount(String treeId) {
        Control tree = MainWindow.control(treeId);
        assertTrue("the main window has the tree " + treeId, tree instanceof org.eclipse.swt.widgets.Tree);
        return UIThreadRunnable.syncExec(
                (Result<Integer>) () -> ((org.eclipse.swt.widgets.Tree) tree).getSelectionCount());
    }

    /**
     * FI-14 (task T235; legacy {@code App.SearchFilterer}, {@code App.java:
     * 2049-2105}): the search of the bar is the keyword search filterer of the
     * list, with the query as its filter; its box empties the field of the bar
     * and lists the whole case without a query.
     */
    @Test
    public void theSearchOfTheBarIsAFiltererWhoseBoxEmptiesTheBar() {
        int total = searchService.getCurrent().size();
        String query = BasicProps.ISDIR + ":true";
        SearchBarDriver.runSearch(bot, query, SEARCH_TIMEOUT_MS);
        assumeTrue("the case must have folders and other items", searchService.getCurrent().size() < total);
        SWTBotTree list = appliedFilters();
        waitForNode(list, SEARCH_FILTERER, node -> node.box() && node.filters().equals(List.of(query)),
                "the keyword search filterer with the query");

        long before = searchService.getCurrent().generation();
        clickTheBox(list, SEARCH_FILTERER);
        ResultSet listed = waitForListing(before, "the box of the search",
                current -> current.queryText().isEmpty() && current.size() == total);
        assertEquals("the field of the bar empties", "",
                bot.comboBoxWithId(TriageFlowTest.SEARCH_COMBO_ID).getText());
        waitForNode(appliedFilters(), SEARCH_FILTERER, node -> !node.box() && node.filters().isEmpty(),
                "the keyword search filterer without the query");
        LOGGER.info("T235 FI-14: the box of the search listed the case without '{}': {} items", query,
                listed.size());
    }

    /**
     * FI-14 (task T235; legacy {@code SimilarDocumentFilter}, {@code App.java:
     * 2118-2183}, {@code FiltererMenu.java:59-105}, {@code SliderMenuItem}):
     * on the case copy, which stores the term vectors, a similar documents
     * search of a text document shows its filter in the list; its menu has
     * "Go to the referenced item" and the threshold at 70 under the text
     * {@code <Value>:70}; the threshold at 50 makes the search again when the
     * menu closes and lists what the legacy query with 50% lists; "Go to the
     * referenced item" highlights the reference in the table and gives it to
     * the viewers, and gives the legacy message when the listing does not hold
     * it.
     */
    @Test
    public void theSimilarDocumentsGoToTheirReferenceAndTakeTheThresholdOfTheMenu() throws Exception {
        assumeTrue("the case stores no term vectors", SimilarityFilters.isSimilarDocumentsEnabled());
        IPEDMultiSource source = sessions.getSession().getSource();
        SimilarDocumentSearch legacy = new SimilarDocumentSearch();
        IItemId reference = documentWithTerms(source, legacy);
        assumeTrue("no document with enough terms of its own among the text documents", reference != null);
        String name = source.getItemByItemId(reference).getName();
        try {
            assertTrue(SimilarityFilters.setSimilarDocument(filterState, source, reference, name, 70));
            long before = searchService.getCurrent().generation();
            searchService.refresh();
            waitForListing(before, "the similar documents at 70%", listed -> true);
            String label70 = SimilarityFilters.similarDocumentLabel(70, name);
            SWTBotTree list = appliedFilters();
            Shown documents = waitForNode(list, DOCUMENTS_FILTERER,
                    node -> node.box() && node.filters().equals(List.of(label70)), "the similar documents filterer");
            Filter filter = documents.data().get(0);
            assertEquals(70, (int) filter.threshold());
            assertEquals(reference.getId(), filter.item().getId());

            // the threshold of the menu, from 70 to 50, applied when the menu closes
            SWTBotShell menu = openTheMenu(list, DOCUMENTS_FILTERER, 0);
            assertTrue("'Go to the referenced item' on the filter", hasWidget(menu, FiltererMenu.GO_TO_WIDGET_ID));
            assertFalse("no 'Clear filters' on a filter", hasWidget(menu, FiltererMenu.CLEAR_WIDGET_ID));
            assertEquals(70, menu.bot().scaleWithId(FiltererMenu.THRESHOLD_WIDGET_ID).getValue());
            String value = Messages.getString("GraphAnalysis.Value");
            assertEquals(value + ":70", menu.bot().labelWithId(FiltererMenu.THRESHOLD_LABEL_WIDGET_ID).getText());
            menu.bot().scaleWithId(FiltererMenu.THRESHOLD_WIDGET_ID).setValue(50);
            assertEquals(value + ":50", menu.bot().labelWithId(FiltererMenu.THRESHOLD_LABEL_WIDGET_ID).getText());
            long beforeThreshold = searchService.getCurrent().generation();
            menu.close();
            String label50 = SimilarityFilters.similarDocumentLabel(50, name);
            Query legacy50 = legacy.getQueryForSimilarDocs(reference, 50, source);
            int expected = composed(source, legacy50).getLength();
            ResultSet at50 = waitForListing(beforeThreshold, "the similar documents at 50%", listed -> label50
                    .equals(filterState.getActiveFilters().get(FilterStateService.SIMILAR_DOCUMENT)));
            assertEquals("the legacy query with 50% lists as many items", expected, at50.size());
            assertEquals("the query of the legacy with 50%", legacy50,
                    filterState.getQueryFilter(FilterStateService.SIMILAR_DOCUMENT));
            list = appliedFilters();
            waitForNode(list, DOCUMENTS_FILTERER, node -> node.filters().equals(List.of(label50)),
                    "the filter at 50%");

            // "Go to the referenced item": its row highlighted in the table, the viewers on it
            int row = rowOf(at50, reference);
            assertTrue("the reference is listed by its own similar documents", row >= 0);
            openTheMenu(list, DOCUMENTS_FILTERER, 0).bot().buttonWithId(FiltererMenu.GO_TO_WIDGET_ID).click();
            SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
            ItemId expectedItem = new ItemId(reference.getSourceId(), reference.getId());
            waitUntil("'Go to' must highlight the row " + row + " of the reference", () -> {
                int[] selected = UIThreadRunnable.syncExec((Result<int[]>) () -> table.widget.getSelectionIndices());
                SelectionContext shared = UIThreadRunnable.syncExec(
                        (Result<SelectionContext>) () -> (SelectionContext) application().getContext()
                                .get(UiEventTopics.SELECTION_KEY));
                return selected.length == 1 && selected[0] == row && shared != null
                        && expectedItem.equals(shared.activeItem());
            }, SEARCH_TIMEOUT_MS);

            // a listing without the reference: the legacy message
            SearchBarDriver.runSearch(bot, BasicProps.NAME + ":t235nothingnamedso", SEARCH_TIMEOUT_MS);
            list = appliedFilters();
            openTheMenu(list, DOCUMENTS_FILTERER, 0).bot().buttonWithId(FiltererMenu.GO_TO_WIDGET_ID).click();
            WaitForObjectCondition<Shell> message = Conditions
                    .waitForShell(WidgetMatcherFactory.withText(Messages.getString("FiltererMenu.goToItem")));
            bot.waitUntil(message, SEARCH_TIMEOUT_MS);
            SWTBotShell dialog = new SWTBotShell(message.get(0));
            assertTrue("the legacy message of an item out of the listing",
                    dialog.bot().label(Messages.getString("FiltererMenu.ItemNotInRS")).isVisible());
            dialog.bot().button(IDialogConstants.OK_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(dialog), SEARCH_TIMEOUT_MS);
            LOGGER.info("T235 FI-14: '{}' at 70%, then {} items at 50% (the legacy query: {}), 'Go to' row {}",
                    name, at50.size(), expected, row);
        } finally {
            filterState.clear(FilterStateService.SIMILAR_DOCUMENT);
            SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        }
    }

    /**
     * FI-14 (task T235; legacy {@code CheckBoxTreeCellRenderer.java:74-76}
     * and {@code FiltersPanel.java:193-198}, the thumbnail of an
     * {@code IMiniaturizable} scaled to 16 x 16): the filter of a similar
     * images search shows the thumbnail of its reference as the image of its
     * node, 16 x 16 — here of an image file outside the case, since the copies
     * of the case have no similarity features (the reference of the case, with
     * "Go to", waits for a case with them) —, and the box of its filterer
     * takes it out. An external reference goes to no item and has no
     * threshold: its node opens no menu.
     */
    @Test
    public void theFilterOfASimilarImagesSearchShowsTheThumbnailOfItsReference() throws Exception {
        Set<String> attributes;
        synchronized (Item.getAllExtraAttributes()) {
            attributes = new HashSet<>(Item.getAllExtraAttributes());
        }
        Path work = Files.createTempDirectory("iped-rcp-t235-swtbot");
        try {
            IItem reference = ExternalReferences.similarImage(writePng(work.resolve("t235-reference.png")));
            assertNotNull("the picture decodes", reference);
            IPEDMultiSource source = sessions.getSession().getSource();
            assumeTrue("the picture has similarity features",
                    SimilarityFilters.setSimilarImages(filterState, source, reference));
            long before = searchService.getCurrent().generation();
            searchService.refresh();
            waitForListing(before, "the similar images of the picture", listed -> true);
            String label = Messages.getString("FilterValue.SimilarImage") + " t235-reference.png";
            SWTBotTree list = appliedFilters();
            Shown images = waitForNode(list, IMAGES_FILTERER, node -> node.box()
                    && node.filters().equals(List.of(label)) && node.icons().get(0) != null,
                    "the similar images filterer with the thumbnail of its reference");
            assertEquals("the thumbnail scaled as the legacy scales it",
                    new Point(AppliedFiltersTree.ICON_SIZE, AppliedFiltersTree.ICON_SIZE), images.icons().get(0));
            Filter filter = images.data().get(0);
            assertNotNull("the reference of the thumbnail", filter.reference());
            assertTrue("an image outside the case", filter.reference().external());
            assertNull("an external reference goes to no item", filter.item());
            assertNull("no threshold for the similar images", filter.threshold());

            long beforeBox = searchService.getCurrent().generation();
            clickTheBox(list, IMAGES_FILTERER);
            waitForListing(beforeBox, "the box of the similar images",
                    listed -> !filterState.getActiveFilters().containsKey(FilterStateService.SIMILAR_IMAGES));
            waitForNode(appliedFilters(), IMAGES_FILTERER, node -> !node.box() && node.filters().isEmpty(),
                    "the similar images filterer without filters");
            LOGGER.info("T235 FI-14: {} {} with a thumbnail of {}", images.name(), images.filters(),
                    images.icons().get(0));
        } finally {
            filterState.clear(FilterStateService.SIMILAR_IMAGES);
            SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
            // the attributes the reference recorded in the shared set of the engine
            for (String name : List.of(ImageSimilarityTask.IMAGE_FEATURES, ImageThumbTask.HAS_THUMB)) {
                if (!attributes.contains(name)) {
                    Item.getAllExtraAttributes().remove(name);
                }
            }
            try (var files = Files.walk(work)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
            }
        }
    }

    /** A PNG of 320 x 240 with a gradient, written to {@code file}. */
    private static Path writePng(Path file) {
        ImageData data = new ImageData(320, 240, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
        for (int y = 0; y < data.height; y++) {
            for (int x = 0; x < data.width; x++) {
                data.setPixel(x, y, (x * 255 / data.width) << 16 | (y * 255 / data.height) << 8 | 0x60);
            }
        }
        ImageLoader loader = new ImageLoader();
        loader.data = new ImageData[] { data };
        loader.save(file.toString(), SWT.IMAGE_PNG);
        return file;
    }

    /**
     * A node of a filterer of the list, as the tree shows it: the size of the
     * image of each filter, {@code null} without one.
     */
    private record Shown(String id, String name, boolean box, RGB background, List<String> filters,
            List<Filter> data, List<Point> icons) {
    }

    /** The list of the applied filters, with the filters tab in front. */
    private SWTBotTree appliedFilters() {
        bot.cTabItem(FILTERS_TAB).activate();
        return bot.treeWithId(FiltersPanelPart.ACTIVE_FILTERS_WIDGET_ID);
    }

    /** The nodes of the filterers of {@code list}, as it shows them now. */
    private static List<Shown> shown(SWTBotTree list) {
        return UIThreadRunnable.syncExec((Result<List<Shown>>) () -> {
            List<Shown> nodes = new ArrayList<>();
            for (TreeItem item : list.widget.getItems()) {
                List<String> filters = new ArrayList<>();
                List<Filter> data = new ArrayList<>();
                List<Point> icons = new ArrayList<>();
                for (TreeItem child : item.getItems()) {
                    filters.add(child.getText());
                    data.add((Filter) child.getData(AppliedFiltersTree.FILTER_KEY));
                    Rectangle icon = child.getImage() == null ? null : child.getImage().getBounds();
                    icons.add(icon == null ? null : new Point(icon.width, icon.height));
                }
                Filterer filterer = (Filterer) item.getData(AppliedFiltersTree.FILTERER_KEY);
                nodes.add(new Shown(filterer == null ? null : filterer.id(), item.getText(),
                        item.getImage() != null, item.getBackground().getRGB(), filters, data, icons));
            }
            return nodes;
        });
    }

    /** The node of the filterer {@code id} among {@code nodes}. */
    private static Shown node(List<Shown> nodes, String id) {
        for (Shown node : nodes) {
            if (id.equals(node.id())) {
                return node;
            }
        }
        throw new AssertionError("the list has no filterer " + id + ": " + nodes);
    }

    /** Waits until the node of the filterer {@code id} meets {@code condition}, and returns it. */
    private Shown waitForNode(SWTBotTree list, String id, Predicate<Shown> condition, String what) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.test(node(shown(list), id));
            }

            @Override
            public String getFailureMessage() {
                return what + ": the list shows " + node(shown(list), id) + " with "
                        + filterState.getActiveFilters();
            }
        }, SEARCH_TIMEOUT_MS);
        return node(shown(list), id);
    }

    /**
     * A click on the box of the filterer {@code id}: a mouse-down event of the
     * first button at its image ({@link FiltererClears#clickTheBox}, shared
     * since task T260).
     */
    private static void clickTheBox(SWTBotTree list, String id) {
        FiltererClears.clickTheBox(list.widget, id);
    }

    /**
     * Opens the menu of the filterer {@code id}, or of its filter
     * {@code filter} (-1: the filterer), as a click of the right button over
     * it does, and returns its shell ({@link FiltererClears#openTheMenu},
     * shared since task T260).
     */
    private static SWTBotShell openTheMenu(SWTBotTree list, String id, int filter) {
        return FiltererClears.openTheMenu(list.widget, id, filter);
    }

    /** Whether the menu {@code menu} has the widget {@code id}. */
    private static boolean hasWidget(SWTBotShell menu, String id) {
        return !menu.bot().getFinder().findControls(menu.widget, WidgetMatcherFactory.withId(id), true).isEmpty();
    }

    /**
     * Waits for a listing newer than {@code before} that meets
     * {@code condition}, listed by the table with its columns settled.
     */
    private ResultSet waitForListing(long before, String what, Predicate<ResultSet> condition) {
        bot.cTabItem(RESULTS_TAB).activate();
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        waitUntil(what + " did not list a new result", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > before && table.rowCount() == current.size()
                    && SearchBarDriver.columnsSettled(table) >= current.generation() && condition.test(current);
        }, SEARCH_TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /** The normalized categories the category filter searches (its term queries), as the legacy lists them. */
    private List<String> termsOfTheCategoryFilter() {
        Query query = filterState.getQueryFilter(FilterStateService.CATEGORIES);
        List<String> terms = new ArrayList<>();
        if (query instanceof BooleanQuery bool) {
            for (BooleanClause clause : bool.clauses()) {
                assertEquals(Occur.SHOULD, clause.getOccur());
                terms.add(((TermQuery) clause.getQuery()).getTerm().text());
            }
        }
        assertFalse("the category filter searches categories: " + query, terms.isEmpty());
        for (String term : terms) {
            assertEquals("a normalized name", IndexItem.normalize(term, true), term);
        }
        return terms;
    }

    /**
     * A text document of the case whose similar documents query at 70% has at
     * least 8 terms, or {@code null}.
     */
    private static IItemId documentWithTerms(IPEDMultiSource source, SimilarDocumentSearch legacy)
            throws Exception {
        for (String candidates : List.of(BasicProps.TYPE + ":txt", BasicProps.TYPE + ":html",
                BasicProps.TYPE + ":pdf")) {
            MultiSearchResult found = new IPEDSearcher(source, candidates).multiSearch();
            for (int i = 0; i < Math.min(found.getLength(), 40); i++) {
                if (legacy.getQueryForSimilarDocs(found.getItem(i), 70, source) instanceof BooleanQuery bool
                        && bool.clauses().size() >= 8) {
                    return found.getItem(i);
                }
            }
        }
        return null;
    }

    /** The legacy listing of {@code filter} over the whole case: the empty query AND the filter. */
    private static MultiSearchResult composed(IPEDMultiSource source, Query filter) throws Exception {
        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        builder.add(filter, Occur.MUST);
        builder.add(new QueryBuilder(source).getQuery(""), Occur.MUST);
        return new IPEDSearcher(source, builder.build()).multiSearch();
    }

    /** The row of {@code item} in {@code listed}, or -1. */
    private static int rowOf(ResultSet listed, IItemId item) {
        for (int i = 0; i < listed.size(); i++) {
            IItemId row = listed.result().getItem(i);
            if (row.getSourceId() == item.getSourceId() && row.getId() == item.getId()) {
                return i;
            }
        }
        return -1;
    }

    /** UI thread: the application model. */
    private static MApplication application() {
        return ((MWindow) MainWindow.find().getData("modelElement")).getContext().get(MApplication.class); //$NON-NLS-1$
    }


    // ------------------------------------------------------------------
    // the part of the filters panel and the category tree (task T233)

    /** UI thread: the part service of the main window. */
    private static EPartService partService() {
        return ((MWindow) MainWindow.find().getData("modelElement")).getContext().get(EPartService.class); //$NON-NLS-1$
    }

    /** The part the stack of the part {@code partId} shows, or {@code null}. */
    private static MPart shownInTheStackOf(String partId) {
        return UIThreadRunnable.syncExec((Result<MPart>) () -> {
            MElementContainer<MUIElement> stack = partService().findPart(partId).getParent();
            return stack != null && stack.getSelectedElement() instanceof MPart shown ? shown : null;
        });
    }

    /** Shows the part {@code id} in its stack, without activating it. */
    private static void showPart(String id) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(id, PartState.VISIBLE));
    }

    /** Shows {@code part} in its stack, without activating it; nothing for {@code null}. */
    private static void showPart(MPart part) {
        if (part != null) {
            UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(part, PartState.VISIBLE));
        }
    }

    /** Takes the part of the filters panel out of the rendering (e4 disposes it), or puts it back. */
    private static void renderFiltersPart(boolean rendered) {
        UIThreadRunnable
                .syncExec((VoidResult) () -> partService().findPart(FILTERS_PART_ID).setToBeRendered(rendered));
    }

    /** The object e4 made for the part of the filters panel, or {@code null} while it has none. */
    private static Object filtersPartObject() {
        return UIThreadRunnable.syncExec((Result<Object>) () -> partService().findPart(FILTERS_PART_ID).getObject());
    }

    /** The root of the category tree, shown and expanded once it lists the categories. */
    private SWTBotTreeItem categoryRoot() {
        showPart(CATEGORY_PART_ID);
        SWTBotTree tree = bot.treeWithId(CategoryTreePart.TREE_WIDGET_ID);
        SWTBotTreeItem root = tree.getAllItems()[0];
        root.expand();
        waitUntil("the category tree must list the categories", () -> root.getItems().length > 0,
                SEARCH_TIMEOUT_MS);
        return root;
    }

    /**
     * Selects in the category tree a category with items and fewer than the
     * case, and waits until the table lists its items.
     *
     * @return the text of the node of the category
     */
    private String applyACategory(SWTBotTreeItem root) {
        int total = searchService.getCurrent().size();
        SWTBotTreeItem node = filterableCategory(root, total, 2);
        assumeTrue("the case needs a category with items and fewer than the case", node != null);
        String text = node.getText();
        int count = categoryCount(text);
        long before = searchService.getCurrent().generation();
        node.select();
        waitUntil("the category '" + text + "' must list its " + count + " items", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > before && current.size() == count
                    && filterState.getActiveFilters().containsKey(FilterStateService.CATEGORIES);
        }, SEARCH_TIMEOUT_MS);
        return text;
    }

    /** Selects the root of the category tree, which takes the category filter out, and waits for the listing. */
    private void takeTheCategoryOut(SWTBotTreeItem root) {
        boolean filtered = filterState.getActiveFilters().containsKey(FilterStateService.CATEGORIES);
        long before = searchService.getCurrent().generation();
        showPart(CATEGORY_PART_ID);
        root.select();
        if (filtered) {
            waitUntil("the root of the category tree must take the category out", () -> {
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > before
                        && !filterState.getActiveFilters().containsKey(FilterStateService.CATEGORIES);
            }, SEARCH_TIMEOUT_MS);
        }
    }

    /** A node of the category tree, at most {@code depth} levels down, with items and fewer than {@code total}. */
    private static SWTBotTreeItem filterableCategory(SWTBotTreeItem node, int total, int depth) {
        for (SWTBotTreeItem item : node.getItems()) {
            int count = categoryCount(item.getText());
            if (count > 0 && count < total) {
                return item;
            }
            if (depth > 1 && !item.getText().isBlank()) {
                item.expand();
                SWTBotTreeItem nested = filterableCategory(item, total, depth - 1);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /** The count of items of a node of the category tree, or -1. */
    private static int categoryCount(String label) {
        Matcher matcher = CATEGORY_LABEL.matcher(label);
        if (!matcher.matches()) {
            return -1;
        }
        String digits = matcher.group(2).replaceAll("\\D", "");
        return digits.isEmpty() ? -1 : Integer.parseInt(digits);
    }

    /** The root of the bookmark tree, shown and expanded once it lists its nodes. */
    private SWTBotTreeItem bookmarkRoot() {
        showPart(BOOKMARK_PART_ID);
        SWTBotTree tree = bot.treeWithId(BookmarkTreePart.TREE_WIDGET_ID);
        SWTBotTreeItem root = tree.getAllItems()[0];
        root.expand();
        waitUntil("the bookmark tree must list its nodes", () -> root.getItems().length > 0, SEARCH_TIMEOUT_MS);
        return root;
    }

    /**
     * Selects the node of the items without a bookmark in the bookmark tree
     * (the legacy "[No Bookmarks]"), a bookmark filter every case has, and
     * waits for the listing.
     */
    private void applyNoBookmarks(SWTBotTreeItem root) {
        String name = Messages.getString("BookmarksTreeModel.NoBookmarks");
        SWTBotTreeItem node = null;
        for (SWTBotTreeItem item : root.getItems()) {
            if (item.getText().equals(name)) {
                node = item;
            }
        }
        assertNotNull("the bookmark tree has the node '" + name + "'", node);
        long before = searchService.getCurrent().generation();
        node.select();
        waitUntil("'" + name + "' must list the items without a bookmark", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > before
                    && filterState.getActiveFilters().containsKey(FilterStateService.BOOKMARKS);
        }, SEARCH_TIMEOUT_MS);
    }

    /**
     * Selects the root of a tree whose node filtered, as the tree started, and
     * waits for the listing the tree asks while its filter ({@code slot}) is
     * still applied. Since task T260 a clear of the filter takes the selection
     * of the tree out with it, and the root then lists nothing.
     */
    private void selectTheRootAgain(String partId, SWTBotTreeItem root, String slot) {
        boolean filtered = filterState.getActiveFilters().containsKey(slot);
        long before = searchService.getCurrent().generation();
        showPart(partId);
        root.select();
        if (filtered) {
            waitUntil("the root of " + partId + " must list again", () -> {
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > before;
            }, SEARCH_TIMEOUT_MS);
        }
    }

    /**
     * What "Clear" of the panel shows (task T227): its text while it is in the
     * layout and visible, {@code null} while it is out (a bot finds only the
     * controls shown: {@link MainWindow#control}).
     */
    private static String clearAllShown() {
        Control control = MainWindow.control(FiltersPanelPart.CLEAR_ALL_WIDGET_ID);
        assertTrue("the panel has its 'Clear' button: " + control, control instanceof Button);
        Button button = (Button) control;
        return UIThreadRunnable.syncExec((Result<String>) () -> !button.isDisposed() && button.getVisible()
                && !((GridData) button.getLayoutData()).exclude ? button.getText() : null);
    }

    /** Waits until "Clear" shows {@code text}, or is out of the layout when {@code text} is {@code null}. */
    private void waitForClearAll(String what, String text) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return Objects.equals(text, clearAllShown());
            }

            @Override
            public String getFailureMessage() {
                return what + ": 'Clear' must " + (text == null ? "be out of the layout" : "say '" + text + "'")
                        + ", it shows " + clearAllShown() + " with " + filterState.getActiveFilters()
                        + (searchService.isTimelineView() ? " and the timeline view" : "");
            }
        }, SEARCH_TIMEOUT_MS);
    }

    // ------------------------------------------------------------------
    // the filters panel

    /** Selects the special entry of row {@code row} and applies it with "Update". */
    private ResultSet applyEntry(int row) {
        ResultSet result = apply(row);
        assertNotNull("the entry must be applied", ComboFilters.active(filterState));
        return result;
    }

    /** Selects row {@code row} of the list, clicks "Update" and waits for the new result. */
    private ResultSet apply(int row) {
        bot.cTabItem(FILTERS_TAB).activate();
        SWTBotList list = bot.listWithId(FiltersPanelPart.SAVED_LIST_WIDGET_ID);
        list.select(row);
        return clickAndWait(FiltersPanelPart.APPLY_WIDGET_ID, "'" + list.itemAt(row) + "'");
    }

    /** Clicks "Clear" of the filters panel and waits for the new result. */
    private ResultSet clearAll() {
        bot.cTabItem(FILTERS_TAB).activate();
        return clickAndWait(FiltersPanelPart.CLEAR_ALL_WIDGET_ID, "Clear");
    }

    private ResultSet clickAndWait(String buttonId, String what) {
        long before = searchService.getCurrent().generation();
        bot.buttonWithId(buttonId).click();
        bot.cTabItem(RESULTS_TAB).activate();
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        waitUntil(what + " did not list a new result", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > before && table.rowCount() == current.size()
                    && SearchBarDriver.columnsSettled(table) >= current.generation();
        }, SEARCH_TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /** The row of the first listed saved filter whose expression parses in the case, or -1. */
    private static int firstParseableSavedFilterRow(IPEDMultiSource source) {
        int row = ComboFilters.Entry.values().length;
        for (String expression : listedSavedFilters(source).values()) {
            try {
                new QueryBuilder(source).getQuery(expression);
                return row;
            } catch (Exception e) {
                row++;
            }
        }
        return -1;
    }

    /**
     * The saved filters the list shows, raw name to expression, in its order:
     * those of the store without the face filters the case leaves out (task
     * T192).
     */
    private static Map<String, String> listedSavedFilters(IPEDMultiSource source) {
        Map<String, String> listed = new LinkedHashMap<>(new SavedFiltersStore(source).getAll());
        listed.keySet().removeAll(SkippedSavedFilters.of(source));
        return listed;
    }

    private static ItemId toItemId(IItemId item) {
        return new ItemId(item.getSourceId(), item.getId());
    }

    private static Set<String> keys(IMultiSearchResult result) {
        Set<String> keys = new HashSet<>();
        for (IItemId item : result.getIterator()) {
            keys.add(item.getSourceId() + ":" + item.getId());
        }
        return keys;
    }

    // ------------------------------------------------------------------
    // workbench

    private void waitUntil(String failureMessage, BooleanSupplier check, long timeoutMs) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage;
            }
        }, timeoutMs);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(FiltersPanelTest.class).getBundleContext();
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
