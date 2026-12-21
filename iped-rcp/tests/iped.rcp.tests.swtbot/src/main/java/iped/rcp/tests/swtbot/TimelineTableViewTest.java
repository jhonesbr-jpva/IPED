package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.Arrays;
import java.util.Hashtable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.apache.lucene.index.SortedSetDocValues;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCanvas;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotToolbarToggleButton;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;

import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.ColumnValueListPopup;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.filters.FiltersPanelPart;

/**
 * The timeline view of the results table and the sort (task T153, inventory
 * TB-08; decision DS-07(k) of the user, 2026-12-08: in parity with the Swing
 * UI, legacy {@code TimelineListener.java:41-44,71-96} and
 * {@code App.java:852-859}):
 * <ul>
 * <li>sorted by name, turning the view on lists the rows of the view sorted by
 * the time stamp, oldest first, with the sort indicator on its column, and
 * turning it off gives the name sort back;</li>
 * <li>a sort chosen while the view is on stays when it goes off;</li>
 * <li>"Clear all filters" of the filters panel turns the view off, the toggle
 * of the table and the item of the context menu unchecked, in one listing;</li>
 * <li>the item "Toggle Table Timeline View" of the context menu
 * ({@code MenuClass.java:215-217}) toggles the view as the toggle does, from
 * the menu of the table and from the menu of the gallery, and shows its
 * state;</li>
 * <li>with the view on, the list of the header of the time events counts the
 * rows of the view, and an event checked and "Filter" list only the rows of
 * that event, as many as the list counted (task T224, inventories TB-08 and
 * TB-18: the legacy view expands the rows before the filterer of the header,
 * {@code App.java:852-853}).</li>
 * </ul>
 * The headless side (the sort keys kept and given back, the clear without a
 * listing of its own, a case close) is {@code SearchServiceTimelineSortTest}.
 * The widgets are looked up under the main window shell. Each test starts
 * without the view, in the engine order, and leaves the case so: the sort
 * keys belong to the session (task T164), so a test that sorted reopens the
 * case at the end.
 */
public class TimelineTableViewTest {

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long TIMEOUT_MS = 120_000;

    /** Folders of the case: a result with time stamps, neither empty nor the whole case. */
    private static final String FOLDERS = BasicProps.ISDIR + ":true";

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String GALLERY_TAB = Messages.getString("App.Gallery");
    private static final String FILTERS_TAB = Messages.getString("App.appliedFilters");
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** Event property of the payload ({@code IEventBroker.DATA}, as {@code UiEventPublisher} posts it). */
    private static final String EVENT_DATA = "org.eclipse.e4.data";

    /** The text of the item of the context menu, formatted as the legacy formats it. */
    private static final String TOGGLE_ITEM = Messages.getString("App.ToggleTimelineView", new Object[0]);

    /** How long a second listing has to show up after the one a test waited for. */
    private static final long QUIET_MS = 2_000;

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private final SWTBot bot = MainWindow.bot();

    @Before
    public void caseOpenWithoutTheViewNorASort() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the timeline view test",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        bot.cTabItem(RESULTS_TAB).activate();
        if (searchService.isTimelineView()) {
            searchService.setTimelineView(false);
        }
        ResultSet current = searchService.getCurrent();
        if (current != null && current.sortField() != null) {
            // a sort left by an earlier test: the tests below start from the engine order
            SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS);
        }
    }

    @After
    public void leaveTheCaseWithoutTheViewNorASort() {
        if (searchService == null) {
            return;
        }
        try {
            if (searchService.isTimelineView()) {
                searchService.setTimelineView(false);
            }
        } finally {
            try {
                ResultSet current = searchService.getCurrent();
                if (current != null && current.sortField() != null) {
                    SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS);
                }
            } finally {
                bot.cTabItem(RESULTS_TAB).activate();
            }
        }
    }

    /**
     * Sorted by name, turning the view on sorts by the time stamp, oldest
     * first, with the indicator on its column; turning it off gives the name
     * sort back, with the indicator on the name.
     */
    @Test
    public void turningTheViewOnSortsByTheTimeStampAndOffGivesTheNameSortBack() {
        SWTBotTable table = SearchBarDriver.runSearch(bot, FOLDERS, TIMEOUT_MS);
        assumeTrue("the case needs folders", table.rowCount() > 1);
        SearchBarDriver.sortByHeader(bot, table, BasicProps.NAME, TIMEOUT_MS);

        toggle().click();
        ResultSet on = waitForView(table, true, BasicProps.TIMESTAMP, true, "the toggle on");
        assumeTrue("the folders of the case have time stamps", on.size() > 0);
        assertEquals("the indicator on the time stamp column", BasicProps.TIMESTAMP + " up", sortIndicator(table));

        toggle().click();
        waitForView(table, false, BasicProps.NAME, true, "the toggle off");
        assertEquals("the indicator back on the name column", BasicProps.NAME + " up", sortIndicator(table));
    }

    /** With the view on, a sort by another column stays when the view goes off. */
    @Test
    public void aSortChosenWhileTheViewIsOnStaysWhenItGoesOff() {
        SWTBotTable table = SearchBarDriver.runSearch(bot, FOLDERS, TIMEOUT_MS);
        assumeTrue("the case needs folders", table.rowCount() > 1);
        SearchBarDriver.sortByHeader(bot, table, BasicProps.NAME, TIMEOUT_MS);
        toggle().click();
        waitForView(table, true, BasicProps.TIMESTAMP, true, "the toggle on");

        SearchBarDriver.sortByHeader(bot, table, BasicProps.TYPE, TIMEOUT_MS);
        toggle().click();
        waitForView(table, false, BasicProps.TYPE, true, "the toggle off after a sort by type");
        assertEquals("the indicator stays on the type column", BasicProps.TYPE + " up", sortIndicator(table));
    }

    /**
     * "Clear all filters" turns the view off, with the toggle and the item of
     * the context menu unchecked and the name sort given back, in a single
     * listing.
     */
    @Test
    public void clearAllFiltersTurnsTheViewOffInOneListing() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, FOLDERS, TIMEOUT_MS);
        assumeTrue("the case needs folders", table.rowCount() > 1);
        SearchBarDriver.sortByHeader(bot, table, BasicProps.NAME, TIMEOUT_MS);
        toggle().click();
        ResultSet on = waitForView(table, true, BasicProps.TIMESTAMP, true, "the toggle on");
        assertTrue("the item of the menu shows the view on", toggleItemChecked(table.contextMenu()));

        List<Long> listings = new CopyOnWriteArrayList<>();
        ServiceRegistration<EventHandler> registration = countListings(listings);
        try {
            bot.cTabItem(FILTERS_TAB).activate();
            bot.buttonWithId(FiltersPanelPart.CLEAR_ALL_WIDGET_ID).click();
            ResultSet off = waitForView(table, false, BasicProps.NAME, true, "clear all filters");
            Thread.sleep(QUIET_MS);
            List<Long> after = listings.stream().filter(generation -> generation > on.generation()).toList();
            assertEquals("one listing, the one of the clear: " + after, List.of(off.generation()), after);
        } finally {
            registration.unregister();
            bot.cTabItem(RESULTS_TAB).activate();
        }
        assertFalse("the toggle of the table is unchecked", toggleChecked());
        assertFalse("the item of the menu is unchecked", toggleItemChecked(table.contextMenu()));
    }

    /**
     * The item of the context menu toggles the view as the toggle does, from
     * the menu of the table and from the menu of the gallery, and both menus
     * show its state.
     */
    @Test
    public void theMenuItemTogglesTheViewLikeTheToggleInTheTableAndTheGallery() {
        SWTBotTable table = SearchBarDriver.runSearch(bot, FOLDERS, TIMEOUT_MS);
        int rows = table.rowCount();
        assumeTrue("the case needs folders", rows > 1);
        assertFalse("the item of the table menu shows the view off", toggleItemChecked(table.contextMenu()));

        table.contextMenu().menu(TOGGLE_ITEM).click();
        ResultSet on = waitForView(table, true, BasicProps.TIMESTAMP, true, "the item of the table menu");
        assertTrue("the toggle of the table follows the item", toggleChecked());
        assertTrue("the item of the table menu shows the view on", toggleItemChecked(table.contextMenu()));

        bot.cTabItem(GALLERY_TAB).activate();
        try {
            Gallery gallery = galleryListing(on.size());
            assertTrue("the item of the gallery menu shows the view on",
                    toggleItemChecked(new SWTBotCanvas(gallery).contextMenu()));
            new SWTBotCanvas(gallery).contextMenu().menu(TOGGLE_ITEM).click();
            // back to the engine order of before the view
            waitForView(table, false, null, true, "the item of the gallery menu");
            assertFalse("the item of the gallery menu shows the view off",
                    toggleItemChecked(new SWTBotCanvas(gallery).contextMenu()));
        } finally {
            bot.cTabItem(RESULTS_TAB).activate();
        }
        assertFalse("the toggle of the table follows the item", toggleChecked());
        assertEquals("the folders listed again", rows, table.rowCount());
    }

    /**
     * Task T224 (inventories TB-08 and TB-18): with the view on, over the
     * folders, the list of the header of the time events counts each event of
     * each row of the view; the least frequent event checked and "Filter" list
     * only the rows of that event, as many as the list counted, fewer than the
     * rows of the view, every one a row of the view whose events hold it, as
     * the legacy header filters the rows the legacy view expanded
     * ({@code App.java:852-853}, {@code MetadataSearch.java:275-284}).
     */
    @Test
    public void theListOfTheHeaderOfTheEventsFiltersTheRowsOfAnEvent() throws Exception {
        FilterStateService filters = service(FilterStateService.class);
        SWTBotTable table = SearchBarDriver.runSearch(bot, FOLDERS, TIMEOUT_MS);
        assumeTrue("the case needs folders", table.rowCount() > 1);
        toggle().click();
        ResultSet on = waitForView(table, true, BasicProps.TIMESTAMP, true, "the toggle on");
        assumeTrue("the folders of the case have time stamps", on.size() > 0);
        try {
            SWTBot list = HeaderListDriver.open(bot, table, BasicProps.TIME_EVENT, TIMEOUT_MS);
            List<String> rows = HeaderListDriver.rows(list);
            assumeTrue("the rows of the view of the folders have two events or more: " + rows, rows.size() > 1);
            int counted = 0;
            String least = null;
            for (String row : rows) {
                int count = HeaderListDriver.countOf(row);
                counted += count;
                if (least == null || count < HeaderListDriver.countOf(least)) {
                    least = row;
                }
            }
            assertTrue("the list counts each event of each row of the view: " + counted + " for " + on.size()
                    + " rows", counted >= on.size());
            String event = HeaderListDriver.valueOf(least);
            int count = HeaderListDriver.countOf(least);
            assumeTrue("the least frequent event of the folders is not in every row of the view: " + rows,
                    count < on.size());

            HeaderListDriver.check(list, least);
            list.buttonWithId(ColumnValueListPopup.FILTER_ID).click();
            ResultSet filtered = awaitListing(table, on.generation());
            assertTrue("'Filter' lists rows of the view", listsTheView(filtered, true));
            assertEquals("'Filter' of " + least + " lists the rows the list counted", count, filtered.size());
            assertEquals("every row listed is a row of the view of " + event, 0, rowsWithoutTheEvent(filtered, event));
        } finally {
            HeaderListDriver.closeAll();
            if (filters.getActiveFilters().containsKey(FilterStateService.COLUMNS)) {
                filters.clear(FilterStateService.COLUMNS);
                searchService.refresh();
            }
        }
    }

    /**
     * Waits until the table lists a result set newer than {@code generation}
     * with its columns settled, and returns it.
     */
    private ResultSet awaitListing(SWTBotTable table, long generation) {
        waitUntil("the table must list a new result", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > generation && table.rowCount() == current.size()
                    && SearchBarDriver.columnsSettled(table) >= current.generation();
        }, TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /** The rows of {@code listed} that are not rows of the view whose group of events holds {@code event}. */
    private int rowsWithoutTheEvent(ResultSet listed, String event) throws java.io.IOException {
        SortedSetDocValues groups = sessions.getSession().getSource().getLeafReader()
                .getSortedSetDocValues(ExtraProperties.TIME_EVENT_GROUPS);
        int without = 0;
        for (int i = 0; i < listed.size(); i++) {
            if (!(listed.result().getItem(i) instanceof TimeItemId row) || !Arrays
                    .asList(row.getTimeEventValue(groups).split(MetadataAggregator.EVENT_SEPARATOR)).contains(event)) {
                without++;
            }
        }
        return without;
    }

    // ------------------------------------------------------------------

    /**
     * The toggle of the timeline view in the toolbar of the results table, to
     * click while the tab of the table shows.
     */
    private static SWTBotToolbarToggleButton toggle() {
        ToolItem item = toggleItem();
        assertNotNull("the toggle of the results table", item);
        return new SWTBotToolbarToggleButton(item);
    }

    /** Whether the toggle of the results table is checked, read whether its tab shows or not. */
    private static boolean toggleChecked() {
        ToolItem item = toggleItem();
        return item != null
                && UIThreadRunnable.syncExec((Result<Boolean>) () -> !item.isDisposed() && item.getSelection());
    }

    /** The tool item of the toggle of the results table, or {@code null}. */
    private static ToolItem toggleItem() {
        return UIThreadRunnable.syncExec((Result<ToolItem>) () -> findToolItem(mainShell(),
                ResultsTablePart.TIMELINE_TOGGLE_WIDGET_ID));
    }

    private static ToolItem findToolItem(Composite parent, String id) {
        if (parent == null) {
            return null;
        }
        if (parent instanceof ToolBar bar) {
            for (ToolItem item : bar.getItems()) {
                if (id.equals(item.getData(SWTBOT_KEY))) {
                    return item;
                }
            }
        }
        for (Control child : parent.getChildren()) {
            if (child instanceof Composite composite) {
                ToolItem found = findToolItem(composite, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Whether the item "Toggle Table Timeline View" of {@code menu} is checked; the menu is closed after. */
    private static boolean toggleItemChecked(SWTBotRootMenu menu) {
        SWTBotMenu item = menu.menu(TOGGLE_ITEM);
        String id = UIThreadRunnable.syncExec((Result<String>) () -> (String) item.widget.getData(SWTBOT_KEY));
        assertEquals("the item of task T153", ResultMenu.TOGGLE_TIMELINE_WIDGET_ID, id);
        boolean checked = item.isChecked();
        item.hide();
        return checked;
    }

    /**
     * Waits until the session lists the results {@code on} or off the
     * timeline view, sorted by {@code field} ({@code null}: the engine order)
     * in the {@code ascending} direction, the table shows them with its
     * columns settled and the toggle shows the view.
     *
     * @return the result set listed
     */
    private ResultSet waitForView(SWTBotTable table, boolean on, String field, boolean ascending, String step) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return searchService.isTimelineView() == on && current != null && listsTheView(current, on)
                        && java.util.Objects.equals(field, current.sortField())
                        && (field == null || current.sortAscending() == ascending)
                        && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation()
                        && toggleChecked() == on;
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                return step + ": the view must be " + (on ? "on" : "off") + ", sorted by " + field + " "
                        + (ascending ? "ascending" : "descending") + "; service view=" + searchService.isTimelineView()
                        + ", active result "
                        + (current == null ? "none"
                                : "generation " + current.generation() + " sorted by " + current.sortField() + " "
                                        + current.sortAscending() + ", rows of the view on=" + listsTheView(current, true)
                                        + ", " + current.size() + " rows")
                        + ", table rows=" + table.rowCount() + ", toggle checked=" + toggleChecked();
            }
        }, TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /**
     * Whether the rows of {@code resultSet} are those of the view {@code on}
     * or off: rows of the timeline view, one per time stamp and event of an
     * item, or rows of items. An empty result is either.
     */
    private static boolean listsTheView(ResultSet resultSet, boolean on) {
        return resultSet.size() == 0 || (resultSet.result().getItem(0) instanceof TimeItemId) == on;
    }

    /** The field of the column with the sort indicator and its direction ("up"/"down"), or "none". */
    private static String sortIndicator(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            TableColumn column = table.widget.getSortColumn();
            if (column == null || table.widget.getSortDirection() == SWT.NONE) {
                return "none";
            }
            return column.getData() + (table.widget.getSortDirection() == SWT.UP ? " up" : " down");
        });
    }

    /** Records the generation of every {@code results/CHANGED} published while registered. */
    private static ServiceRegistration<EventHandler> countListings(List<Long> listings) {
        BundleContext context = FrameworkUtil.getBundle(TimelineTableViewTest.class).getBundleContext();
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(EventConstants.EVENT_TOPIC, UiEventTopics.RESULTS_CHANGED);
        return context.registerService(EventHandler.class, event -> {
            if (event.getProperty(EVENT_DATA) instanceof Long generation) {
                listings.add(generation);
            }
        }, properties);
    }

    /** The gallery of the main window once it lists {@code rows} cells. */
    private Gallery galleryListing(int rows) {
        Gallery gallery = UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(mainShell()));
        assertNotNull("the gallery part must publish its widget id", gallery);
        waitUntil("the gallery must list " + rows + " cells", () -> UIThreadRunnable
                .syncExec((Result<Integer>) () -> gallery.isDisposed() || gallery.getItemCount() == 0 ? -1
                        : gallery.getItem(0).getItemCount()) == rows,
                TIMEOUT_MS);
        return gallery;
    }

    private static Gallery findGallery(Composite parent) {
        if (parent == null) {
            return null;
        }
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery gallery && FiltersGalleryTest.GALLERY_ID.equals(child.getData(SWTBOT_KEY))) {
                return gallery;
            }
            if (child instanceof Composite composite) {
                Gallery nested = findGallery(composite);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /** The shell of the main window of the workbench, or {@code null}. UI thread. */
    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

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
        BundleContext context = FrameworkUtil.getBundle(TimelineTableViewTest.class).getBundleContext();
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
