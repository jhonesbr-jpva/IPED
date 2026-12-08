package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.apache.lucene.index.FieldInfos;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotList;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.config.AgeEstimationConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.EnableTaskProperty;
import iped.engine.config.FaceRecognitionConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SavedFiltersStore;
import iped.rcp.core.filters.SkippedSavedFilters;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.filters.FiltersPanelPart;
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

    /**
     * The widgets of the main window, looked up under its shell once the
     * case is open: a bot of the active shell ({@code new SWTBot()}) finds
     * nothing while another window of the desktop is in front (2026-12-08,
     * wave 4 lane C, as in {@code FacetPanelTest}). The dialogs of "New" are
     * found among the shells of the display.
     */
    private SWTBot bot = new SWTBot();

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
        Shell mainShell = UIThreadRunnable.syncExec((Result<Shell>) FiltersPanelTest::mainWindowShell);
        assertNotNull("the shell of the main window", mainShell);
        bot = new SWTBot(mainShell);
        searchService = service(SearchService.class);
        filterState = service(FilterStateService.class);
        bookmarks = service(BookmarkService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        SWTBotCTabItem filtersTab = bot.cTabItem(FILTERS_TAB);
        tabBefore = UIThreadRunnable.syncExec((Result<CTabItem>) () -> filtersTab.widget.getParent().getSelection());
        SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        if (filterState.hasFilters()) {
            // filters an earlier test left: the counts below are over the whole case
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

    /** Clicks "New" of the saved filters and waits for the dialog that asks the name. */
    private SWTBotShell clickNew() {
        bot.buttonWithId(FiltersPanelPart.NEW_WIDGET_ID).click();
        String title = Messages.getString("FilterManager.Title");
        bot.waitUntil(Conditions.shellIsActive(title), SEARCH_TIMEOUT_MS);
        return bot.shell(title);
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

    /** The shell of the main window of the workbench, or {@code null}. UI thread. */
    private static Shell mainWindowShell() {
        for (Shell shell : Display.getDefault().getShells()) {
            if (shell.getData("modelElement") instanceof MWindow) { //$NON-NLS-1$
                return shell;
            }
        }
        return null;
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(FiltersPanelTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
