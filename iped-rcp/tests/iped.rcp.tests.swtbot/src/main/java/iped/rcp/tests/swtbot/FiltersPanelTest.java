package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotList;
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
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SavedFiltersStore;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.filters.FiltersPanelPart;
import iped.search.IMultiSearchResult;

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
 */
public class FiltersPanelTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FiltersPanelTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;

    private static final String FILTERS_TAB = Messages.getString("App.appliedFilters");
    private static final String RESULTS_TAB = Messages.getString("App.Table");

    /** Id of the chat messages the test selects. */
    private static final String MESSAGE = "T112-swtbot";

    private final SWTBot bot = new SWTBot();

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
        if (filterState.hasFilters()) {
            // filters an earlier test left: the counts below are over the whole case
            clearAll();
        }
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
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
            String first = new SavedFiltersStore(sessions.getSession().getSource()).getAll().values().iterator()
                    .next();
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

    /** The row of the first saved filter whose expression parses in the case, or -1. */
    private static int firstParseableSavedFilterRow(IPEDMultiSource source) {
        int row = ComboFilters.Entry.values().length;
        for (String expression : new SavedFiltersStore(source).getAll().values()) {
            try {
                new QueryBuilder(source).getQuery(expression);
                return row;
            } catch (Exception e) {
                row++;
            }
        }
        return -1;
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
}
