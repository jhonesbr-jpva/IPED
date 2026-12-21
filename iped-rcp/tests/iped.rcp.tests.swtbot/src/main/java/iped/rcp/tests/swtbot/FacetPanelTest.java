package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.properties.BasicProps;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FacetScale;
import iped.rcp.core.metadata.FacetSort;
import iped.rcp.core.metadata.FacetValues;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.filters.FiltersPanelPart;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * T109 (inventory MD-06): the group, property, sort and scale controls of the
 * metadata facet panel, in the running workbench over the case copy.
 *
 * <ul>
 * <li>the group combo lists the legacy groups of the case fields and each
 * group lists its properties ({@link Group#facetLabels()}), with no property
 * chosen before the first count, and choosing a group counts nothing;</li>
 * <li>choosing {@code size} counts its values over the active result with the
 * scale enabled, and each scale (no ranges, linear, logarithmic) shows the
 * values the aggregator counts in that scale; choosing another group then
 * keeps {@code size} when the group lists it, else shows the first property,
 * without counting;</li>
 * <li>the categories disable the scale; the sort toggles between the counts
 * and the alphanumeric order (the localized category names) as the legacy
 * panel does, and the chosen values stay chosen;</li>
 * <li>"Clear" empties the panel: no group, property or value, the sort by
 * count and the linear scale, disabled;</li>
 * <li>with values chosen and filtered, "Update", another property and another
 * scale count over the listing without the facet filter, which the table
 * lists again, and choose the values again as the legacy panel does (task
 * T175);</li>
 * <li>the property filter lists, on each change of its text, the properties
 * of the group that contain it, ignoring case, without counting; the value
 * filter keeps, on Enter, the counted values that contain its text, with
 * their counts, and a count applies its text; the copy button puts the listed
 * values on the clipboard, one per line, in the order of the list; "Clear"
 * empties both fields (task T176);</li>
 * <li>a "Filter" requested while a recount lists the case again stays in the
 * table, though its listing ends first, and the count is abandoned (task
 * T194);</li>
 * <li>"Clear" of the filters panel, which clears every filter, empties the
 * list of values and its choice, with or without a facet filter, and keeps
 * the group, the property and the filter fields; the next count lists the
 * values anew, and another sort lists again the values counted before the
 * clear, as the legacy panel (task T193);</li>
 * <li>the box and "Clear filters" of the panel in the list of the applied
 * filters, which clear only the facet filter, empty the list of values and
 * its choice as that "Clear" does, each clear with one listing, the one of
 * the clear (task T260).</li>
 * </ul>
 * The parity of the groups, the scales and the orders with the legacy panel
 * is {@code FacetPanelParityTest} of the parity harness.
 */
public class FacetPanelTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FacetPanelTest.class);

    static final String RESULTS_PART_ID = TextHitsViewerTest.RESULTS_PART_ID;
    static final String RELATED_PART_ID = TextHitsViewerTest.RELATED_PART_ID;

    /** The metadata panel and its widgets ({@code MetadataPanelPart}; contract of the tests with the views bundle). */
    static final String FACETS_PART_ID = FacetHighlightViewerTest.FACETS_PART_ID;
    static final String GROUP_ID = FacetHighlightViewerTest.GROUP_ID;
    static final String FIELD_ID = FacetHighlightViewerTest.FIELD_ID;
    static final String UPDATE_ID = FacetHighlightViewerTest.UPDATE_ID;
    static final String SORT_ID = "iped.rcp.views.metadata.sort";
    static final String SCALE_ID = "iped.rcp.views.metadata.scale";
    static final String VALUES_ID = FacetHighlightViewerTest.VALUES_ID;
    static final String FILTER_ID = FacetHighlightViewerTest.FILTER_ID;
    static final String CLEAR_ID = FacetHighlightViewerTest.CLEAR_ID;
    static final String PROPERTY_FILTER_ID = "iped.rcp.views.metadata.propertyFilter";
    static final String VALUE_FILTER_ID = "iped.rcp.views.metadata.valueFilter";
    static final String COPY_ID = "iped.rcp.views.metadata.copy";

    /** The filters panel and its "Clear", which clears every filter (task T193). */
    static final String FILTERS_PART_ID = "iped.rcp.views.part.filterspanel";
    static final String CLEAR_ALL_ID = FiltersPanelPart.CLEAR_ALL_WIDGET_ID;

    /** The panel in the list of the applied filters (the id of {@code AppliedFilters}; task T260). */
    private static final String METADATA_FILTERER = "iped.app.ui.MetadataPanel";

    /**
     * The slot of a filter of no part that keeps every item: the filter that
     * shows "Clear" of the filters panel when the test has none (task T227).
     */
    private static final String SHOWS_CLEAR_SLOT = "t227.showsClear";

    /** A text no property and no value of the case contains. */
    private static final String NO_MATCH = "t176-no-such-text";

    /** What the test puts on the clipboard before a copy, to see the copy change it. */
    private static final String SENTINEL = "t176-clipboard-sentinel";

    /** The slot of the filter that holds the listing of a recount (a slot of no part, run after the known ones). */
    private static final String HOLD_SLOT = "t194.holdTheListing";

    /** The longest a held listing waits for the test: a test that died lets it go by itself. */
    private static final long HOLD_MAX_MS = 180_000;

    private static final long TIMEOUT_MS = 120_000;

    /** Rows compared one by one from the top of the list; the last row is compared too. */
    private static final int ROWS_COMPARED = 60;

    /**
     * The widgets of the main window, looked up under its shell
     * ({@link MainWindow}, task T232): a bot of the active shell finds nothing
     * while another window of the desktop is in front, and its lookups then
     * fail after 5 s (2026-12-08, wave 4 lane C: three such failures in two runs
     * of this class).
     */
    private final SWTBot bot = MainWindow.bot();
    private MWindow window;

    @Before
    public void openTheEmptyPanel() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        // the panel as the legacy panel starts
        clear();
    }

    @After
    public void restoreTheWorkbench() {
        if (window != null) {
            // a facet filter left behind would filter the searches of the next tests
            service(FilterStateService.class).clear(FilterStateService.METADATA);
            // and the filter that showed "Clear" (T227), if its click did not come
            service(FilterStateService.class).clear(SHOWS_CLEAR_SLOT);
            clear();
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
            showPart(FACETS_PART_ID);
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    @Test
    public void groupsListTheirPropertiesWithoutCounting() {
        List<Group> groups = FieldGroups.of(service(ICaseSessionManager.class).getSession().getSource());
        SWTBotCombo group = bot.comboBoxWithId(GROUP_ID);
        SWTBotCombo property = bot.comboBoxWithId(FIELD_ID);
        List<String> names = new ArrayList<>();
        for (Group g : groups) {
            names.add(g.label());
        }
        assertEquals("groups of the panel", names, Arrays.asList(group.items()));
        assertEquals("a group is chosen before any", -1, group.selectionIndex());

        int properties = 0;
        for (int i = 0; i < groups.size(); i++) {
            group.setSelection(i);
            assertEquals("properties of the group '" + names.get(i) + "'", groups.get(i).facetLabels(),
                    Arrays.asList(property.items()));
            assertEquals("a property is chosen in '" + names.get(i) + "' before the first count", -1,
                    property.selectionIndex());
            properties += property.itemCount();
        }
        assertEquals("choosing a group counted values", 0, bot.tableWithId(VALUES_ID).rowCount());
        LOGGER.info("T109: {} groups listing {} properties", groups.size(), properties);
    }

    @Test
    public void sizeCountsInEachScaleAndStaysChosenAcrossGroups() throws Exception {
        String size = FieldGroups.labelOf(BasicProps.LENGTH);
        chooseProperty(FieldGroups.ALL_GROUP, size);
        waitValues(size + ", linear scale", () -> expected(size, FacetScale.LINEAR, FacetSort.COUNT));
        assertTrue("the scale is disabled for " + size, bot.comboBoxWithId(SCALE_ID).isEnabled());

        List<String> counted = new ArrayList<>();
        for (FacetScale scale : List.of(FacetScale.NO_RANGES, FacetScale.LOG, FacetScale.LINEAR)) {
            bot.comboBoxWithId(SCALE_ID).setSelection(scale.label());
            int rows = waitValues(size + ", " + scale + " scale", () -> expected(size, scale, FacetSort.COUNT));
            counted.add(scale + " " + rows);
        }
        // the ranges in their own order, without counting
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.ALPHANUMERIC.label());
        assertShows(size + ", linear scale, alphanumeric order",
                expected(size, FacetScale.LINEAR, FacetSort.COUNT, FacetSort.ALPHANUMERIC));
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.COUNT.label());

        // another group keeps size when it lists it, else shows its first property, and counts nothing
        List<String> before = rowTexts();
        List<Group> groups = FieldGroups.of(service(ICaseSessionManager.class).getSession().getSource());
        SWTBotCombo group = bot.comboBoxWithId(GROUP_ID);
        SWTBotCombo property = bot.comboBoxWithId(FIELD_ID);
        int keeping = 0;
        for (int i = 0; i < groups.size(); i++) {
            group.setSelection(i);
            List<String> labels = groups.get(i).facetLabels();
            String expected = labels.isEmpty() ? "" : labels.contains(size) ? size : labels.get(0);
            assertEquals("property shown with the group '" + groups.get(i).label() + "'", expected, property.getText());
            keeping += labels.contains(size) ? 1 : 0;
        }
        assertTrue("choosing a group started a count", bot.buttonWithId(UPDATE_ID).isEnabled());
        assertEquals("choosing a group changed the values", before, rowTexts());
        LOGGER.info("T109: {} counted as the aggregator ({}); kept in {} of {} groups", size, counted, keeping,
                groups.size());
    }

    @Test
    public void sortTogglesAndKeepsTheChosenValues() throws Exception {
        String category = FieldGroups.labelOf(BasicProps.CATEGORY);
        chooseProperty(FieldGroups.ALL_GROUP, category);
        FacetValues values = expected(category, FacetScale.LINEAR, FacetSort.COUNT);
        waitValues(category, () -> values);
        assertFalse("the scale is enabled for " + category, bot.comboBoxWithId(SCALE_ID).isEnabled());
        assumeTrue("the case has fewer than 3 categories", values.size() >= 3);

        SWTBotTable table = bot.tableWithId(VALUES_ID);
        table.select(0, 2);
        Set<String> chosen = Set.of(values.shown().get(0).toString(), values.shown().get(2).toString());
        assertEquals("chosen values", chosen, selectedTexts());
        FacetValues sorted = values;
        for (FacetSort order : List.of(FacetSort.ALPHANUMERIC, FacetSort.COUNT, FacetSort.ALPHANUMERIC,
                FacetSort.COUNT)) {
            bot.comboBoxWithId(SORT_ID).setSelection(order.label());
            sorted = sorted.sortedBy(order);
            assertShows(category + " sorted " + order, sorted);
            assertEquals("chosen values after the sort " + order, chosen, selectedTexts());
        }

        // Ctrl+A chooses every value, as in the legacy JList: the native list
        // of Windows has no such key (review of the wave 3 integration)
        Table widget = (Table) table.widget;
        boolean reachedTheTable = sync(() -> {
            Event event = new Event();
            event.keyCode = 'a';
            event.character = (char) 1;
            event.stateMask = SWT.MOD1;
            event.doit = true;
            widget.notifyListeners(SWT.KeyDown, event);
            return event.doit;
        });
        assertFalse("Ctrl+A must be taken by the panel", reachedTheTable);
        assertEquals("Ctrl+A must choose every value", values.size(), selectedRows().size());
        LOGGER.info("T109: {} values of {} toggled between both orders, {} kept chosen", values.size(), category,
                chosen);
    }

    /**
     * With the rows sorted by a column, which the session keeps for every new
     * result set (task T164), the panel counts the same values as over the
     * engine order: the legacy panel counted {@code App.ipedResult}, which a
     * sort of the table never reorders, and the aggregator reads the doc
     * values forward, so counting the sorted rows failed.
     */
    @Test
    public void aSortedResultCountsLikeItsEngineOrder() throws Exception {
        showPart(RESULTS_PART_ID);
        SWTBotTable results = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        try {
            ResultSet byName = SearchBarDriver.sortByHeader(bot, results, BasicProps.NAME, TIMEOUT_MS);
            assumeTrue("the case must have rows to sort", byName.size() > 1);
            assertNotSame("the sort must reorder the rows", byName.engineOrder(), byName.result());
            String category = FieldGroups.labelOf(BasicProps.CATEGORY);
            chooseProperty(FieldGroups.ALL_GROUP, category);
            int rows = waitValues(category + " over the rows sorted by name",
                    () -> expected(category, FacetScale.LINEAR, FacetSort.COUNT));
            LOGGER.info("{} values of {} counted over {} rows sorted by name", rows, category, byName.size());
        } finally {
            // closing the case drops the sort of its session: the next tests
            // list in the engine order
            showPart(RESULTS_PART_ID);
            SearchBarDriver.reopenCase(bot, TIMEOUT_MS);
        }
    }

    /**
     * T175 (inventory MD-07): with values chosen and filtered, "Update",
     * another property and another scale count over the listing of the case
     * without the facet filter, which removes it and the table lists again;
     * the values chosen after the count follow the last action of the panel,
     * as in the legacy panel: none after "Update", nor after another scale
     * that follows it; after another property, and after another scale that
     * follows it, the rows the legacy {@code updateList} chooses again
     * ({@link #legacyRows}), which do not filter. Without values chosen a
     * recount lists nothing again. The counts and the rows against the
     * legacy panel itself are {@code FacetPanelParityTest}.
     */
    @Test
    public void recountsWithoutTheFacetFilterAndChoosesAsTheLegacyPanel() throws Exception {
        SearchService search = service(SearchService.class);
        FilterStateService filters = service(FilterStateService.class);
        ResultSet listing = search.getCurrent();
        assertNotNull("no listing of the case", listing);
        String category = FieldGroups.labelOf(BasicProps.CATEGORY);
        String size = FieldGroups.labelOf(BasicProps.LENGTH);
        String ext = FieldGroups.labelOf(BasicProps.EXT);

        // nothing chosen: "Update" lists nothing again
        chooseProperty(FieldGroups.ALL_GROUP, category);
        FacetValues categories = expected(listing, category, FacetScale.LINEAR);
        waitValues(category, () -> categories);
        assumeTrue("the case has fewer than 3 categories", categories.size() >= 3);
        QuietButton.click(bot.buttonWithId(UPDATE_ID));
        waitValues(category + ", Update", () -> categories);
        assertSame("Update listed the case again with nothing chosen", listing, search.getCurrent());

        // "Update" with two categories filtered: nothing chosen, the table lists the case
        long filtered = filterBy(filters, 0, 2);
        QuietButton.click(bot.buttonWithId(UPDATE_ID));
        waitRecount(category + ", Update with two categories filtered", categories, listing, filtered);
        assertEquals("rows chosen after Update", Set.of(), selectedRows());

        // another scale after "Update": nothing chosen
        bot.comboBoxWithId(FIELD_ID).setSelection(size);
        FacetValues linear = expected(listing, size, FacetScale.LINEAR);
        waitValues(size, () -> linear);
        QuietButton.click(bot.buttonWithId(UPDATE_ID));
        waitValues(size + ", Update", () -> linear);
        filtered = filterBy(filters, linear.size() > 1 ? 1 : 0);
        bot.comboBoxWithId(SCALE_ID).setSelection(FacetScale.LOG.label());
        waitRecount(size + ", log scale after Update", expected(listing, size, FacetScale.LOG), listing, filtered);
        assertEquals("rows chosen after another scale that follows Update", Set.of(), selectedRows());

        // another property: the rows equal to the chosen values, without filtering
        bot.comboBoxWithId(FIELD_ID).setSelection(ext);
        FacetValues extensions = expected(listing, ext, FacetScale.LOG);
        waitValues(ext, () -> extensions);
        int[] extremes = extremeOrds(extensions.shown());
        filtered = filterBy(filters, extremes);
        List<ValueCount> chosen = valuesOf(extensions, extremes);
        bot.comboBoxWithId(FIELD_ID).setSelection(category);
        FacetValues recounted = expected(listing, category, FacetScale.LOG);
        waitRecount(category + " after two extensions filtered", recounted, listing, filtered);
        Set<Integer> rows = legacyRows(chosen, recounted.shown());
        assertEquals("rows chosen after another property", rows, selectedRows());

        // another scale after another property: the rows equal to the chosen values
        bot.comboBoxWithId(FIELD_ID).setSelection(size);
        waitValues(size + " again", () -> expected(listing, size, FacetScale.LOG));
        bot.comboBoxWithId(SCALE_ID).setSelection(FacetScale.LINEAR.label());
        waitValues(size + ", linear scale", () -> linear);
        int[] ranges = linear.size() > 1 ? new int[] { 0, 1 } : new int[] { 0 };
        filtered = filterBy(filters, ranges);
        chosen = valuesOf(linear, ranges);
        bot.comboBoxWithId(SCALE_ID).setSelection(FacetScale.NO_RANGES.label());
        FacetValues numbers = expected(listing, size, FacetScale.NO_RANGES);
        waitRecount(size + ", no ranges after another property", numbers, listing, filtered);
        Set<Integer> numberRows = legacyRows(chosen, numbers.shown());
        assertEquals("rows chosen after another scale that follows another property", numberRows, selectedRows());
        LOGGER.info("T175: {} chosen again after two extensions filtered, {} after the linear ranges of {} filtered",
                rows, numberRows, size);
    }

    /**
     * T194 (inventory MD-07 and BU-03; found in task T175): a "Filter"
     * requested while the listing of a recount runs stays in the table. With
     * two categories filtered, "Update" suspends the facet filter and lists
     * the case again, and a filter of the test holds that listing; meanwhile
     * another category is chosen and filtered, and the listing of "Filter"
     * ends first. Once the listing of the recount goes on and ends, the table
     * still lists the filtered result, with the facet filter of "Filter" set,
     * the count is abandoned ("Update" is available again) and the panel keeps
     * the values the filter was chosen from, with its choice. Before the task
     * the listing of the recount, ended last, replaced the filtered one while
     * the slot stayed set.
     */
    @Test
    public void aFilterDuringTheListingOfARecountStaysListed() throws Exception {
        SearchService search = service(SearchService.class);
        FilterStateService filters = service(FilterStateService.class);
        ResultSet listing = search.getCurrent();
        assertNotNull("no listing of the case", listing);
        String category = FieldGroups.labelOf(BasicProps.CATEGORY);
        chooseProperty(FieldGroups.ALL_GROUP, category);
        FacetValues categories = expected(listing, category, FacetScale.LINEAR);
        waitValues(category, () -> categories);
        assumeTrue("the case has fewer than 3 categories", categories.size() >= 3);
        filterBy(filters, 0, 2);

        HoldingFilter hold = new HoldingFilter();
        filters.setResultSetFilter(HOLD_SLOT, hold, "T194 hold");
        try {
            QuietButton.click(bot.buttonWithId(UPDATE_ID));
            assertTrue("the listing of the recount must reach the filter that holds it",
                    hold.awaitReached(TIMEOUT_MS));
            assertNull("the recount must suspend the facet filter",
                    filters.getResultSetFilter(FilterStateService.METADATA));

            // "Filter" while the recount lists the case: its listing passes the hold
            long filteredGeneration = filterBy(filters, 1);
            ResultSet filtered = search.getCurrent();
            Object facetFilter = filters.getResultSetFilter(FilterStateService.METADATA);
            assertTrue("the filter must narrow the listing", filtered.size() < listing.size());

            hold.letGo();
            assertTrue("the listing of the recount must go on", hold.awaitPassed(TIMEOUT_MS));
            waitJobs(Messages.getString("MetadataPanel.Update"));
            assertTrue("the count must end", bot.buttonWithId(UPDATE_ID).isEnabled());
            assertSame("the listing of the recount, ended last, replaced the filtered one", filtered,
                    search.getCurrent());
            assertSame("the facet filter of Filter must stay set", facetFilter,
                    filters.getResultSetFilter(FilterStateService.METADATA));
            assertShows(category + " after the abandoned count", categories);
            assertEquals("values chosen after the abandoned count", Set.of(1), selectedRows());

            showPart(RESULTS_PART_ID);
            SWTBotTable results = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
            bot.waitUntil(new DefaultCondition() {
                @Override
                public boolean test() {
                    return results.rowCount() == filtered.size();
                }

                @Override
                public String getFailureMessage() {
                    return "the table lists " + results.rowCount() + " rows instead of the " + filtered.size()
                            + " filtered ones";
                }
            }, TIMEOUT_MS);
            assertEquals("the listing changed after the filtered one", filteredGeneration, generation(search));
            LOGGER.info("T194: Filter during the listing of a recount: {} of {} items stay listed", filtered.size(),
                    listing.size());
        } finally {
            hold.letGo();
            filters.clear(HOLD_SLOT);
        }
    }

    /**
     * T193 (inventory MD-11): "Clear" of the filters panel, which clears every
     * filter, empties the list of values and its choice, as the legacy "clear
     * all filters" button has the panel clear itself
     * ({@code MetadataPanel.clearFilter}): with the categories counted and
     * nothing chosen, and with two of them chosen and filtered, whose facet
     * filter goes while the table lists the case whole again. The group, the
     * property, the sort and the texts of both filter fields stay, and the
     * next count lists the values anew, with the text of the value filter and
     * none chosen. The values counted before the clear stay behind the empty
     * list, as the legacy arrays: another sort lists them again. The legacy
     * panel itself, also for the value filter after the clear, is
     * {@code FacetPanelParityTest.clearAllEmptiesTheListAsTheLegacyPanel}.
     */
    @Test
    public void clearingEveryFilterEmptiesTheValuesAndKeepsTheProperty() throws Exception {
        SearchService search = service(SearchService.class);
        FilterStateService filters = service(FilterStateService.class);
        ResultSet listing = search.getCurrent();
        assertNotNull("no listing of the case", listing);
        String category = FieldGroups.labelOf(BasicProps.CATEGORY);
        chooseProperty(FieldGroups.ALL_GROUP, category);
        FacetValues categories = expected(listing, category, FacetScale.LINEAR);
        waitValues(category, () -> categories);
        assumeTrue("the case has fewer than 3 categories", categories.size() >= 3);
        String group = bot.comboBoxWithId(GROUP_ID).getText();

        // texts in both filter fields, the value filter without its Enter: they stay
        Text propertyFilter = textWidget(PROPERTY_FILTER_ID);
        Text valueFilter = textWidget(VALUE_FILTER_ID);
        String propertyText = category.substring(0, Math.min(3, category.length()));
        String valueText = firstText(categories, 3).substring(0, 3).toUpperCase(Locale.ROOT);
        setText(propertyFilter, propertyText);
        setText(valueFilter, valueText);
        assertEquals("the property filter keeps the category shown", category,
                bot.comboBoxWithId(FIELD_ID).getText());

        // 1. the values counted, nothing chosen
        clearAllFilters(search);
        assertEmptied("the values counted, nothing chosen", group, category, propertyText, valueText);
        assertEquals("the table lists the case", listing.size(), search.getCurrent().size());

        // the next count lists the values anew, with the text of the value filter
        QuietButton.click(bot.buttonWithId(UPDATE_ID));
        FacetValues someCategories = categories.filteredBy(valueText).sortedBy(FacetSort.COUNT);
        waitValues(category + " counted after the clear, with '" + valueText + "' in the value filter",
                () -> someCategories);
        assertEquals("rows chosen after the count", Set.of(), selectedRows());

        // 2. two values chosen and filtered
        enterValueFilter(valueFilter, "");
        waitValues(category + " unfiltered", () -> categories);
        filterBy(filters, 0, 2);
        int filtered = search.getCurrent().size();
        assertTrue("the facet filter must narrow the listing", filtered < listing.size());
        clearAllFilters(search);
        assertEmptied("two values chosen and filtered", group, category, propertyText, "");
        assertNull("the facet filter stays applied", filters.getResultSetFilter(FilterStateService.METADATA));
        assertEquals("the table lists the case again", listing.size(), search.getCurrent().size());
        QuietButton.click(bot.buttonWithId(UPDATE_ID));
        waitValues(category + " counted after the clear of the facet filter", () -> categories);
        assertEquals("rows chosen after the count", Set.of(), selectedRows());

        // 3. the values counted before the clear stay behind the empty list: another sort lists them
        clearAllFilters(search);
        assertEmptied("the values counted again", group, category, propertyText, "");
        FacetValues byName = categories.sortedBy(FacetSort.ALPHANUMERIC);
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.ALPHANUMERIC.label());
        assertShows(category + " sorted alphanumerically after the clear", byName);
        assertEquals("rows chosen after the sort", Set.of(), selectedRows());
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.COUNT.label());
        assertShows(category + " sorted by count after the clear", byName.sortedBy(FacetSort.COUNT));
        LOGGER.info("T193: the clear of every filter emptied the {} values of {}, with nothing chosen and with 2 "
                + "chosen and filtered ({} of {} items); '{}' kept {} of them in the next count", categories.size(),
                category, filtered, listing.size(), valueText, someCategories.size());
    }

    /**
     * T260 (inventory FI-15, MD-11; legacy {@code MetadataPanel.clearFilter}):
     * with two categories chosen and filtered, each clear of the facet filter
     * that the panel does not make — "Clear" of the filters panel, the box of
     * the panel in the list of the applied filters and "Clear filters" of its
     * menu ({@link FiltererClears}) — empties the list of values and its
     * choice with one listing, the one of the clear, which lists the case
     * whole again; the group, the property and the sort stay, and "Update"
     * lists the values anew, none chosen, for the next clear. Before the task
     * the box and the menu, which clear only the facet filter, left the values
     * and their choice listed.
     */
    @Test
    public void eachClearOfTheFacetFilterEmptiesTheValues() throws Exception {
        SearchService search = service(SearchService.class);
        FilterStateService filters = service(FilterStateService.class);
        // the whole case, whatever an earlier test left
        sync(() -> {
            filters.clearAll();
            search.clearTimelineView();
            return null;
        });
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        ResultSet listing = search.getCurrent();
        assertNotNull("no listing of the case", listing);
        String category = FieldGroups.labelOf(BasicProps.CATEGORY);
        chooseProperty(FieldGroups.ALL_GROUP, category);
        FacetValues categories = expected(listing, category, FacetScale.LINEAR);
        waitValues(category, () -> categories);
        assumeTrue("the case has fewer than 3 categories", categories.size() >= 3);
        String group = bot.comboBoxWithId(GROUP_ID).getText();

        for (FiltererClears.Way way : FiltererClears.Way.values()) {
            String round = category + ", " + way;
            filterBy(filters, 0, 2);
            assertTrue(round + ": the facet filter narrows the listing", search.getCurrent().size() < listing.size());
            assertEquals(round + ": the values chosen", Set.of(0, 2), selectedRows());

            ResultSet cleared = FiltererClears.clear(way, METADATA_FILTERER, search);
            assertEquals(round + ": the clear lists the case whole again", listing.size(), cleared.size());
            assertNull(round + ": the facet filter goes", filters.getResultSetFilter(FilterStateService.METADATA));
            showPart(FACETS_PART_ID);
            assertEmptied(round, group, category, "", "");

            // the values counted anew, none chosen, for the next clear
            QuietButton.click(bot.buttonWithId(UPDATE_ID));
            waitValues(round + ": counted again", () -> categories);
            assertEquals(round + ": rows chosen after the count", Set.of(), selectedRows());
        }
        LOGGER.info("T260 FI-15: each clear of the facet filter of {} emptied the {} values, one listing each",
                category, categories.size());
    }

    @Test
    public void clearEmptiesThePanel() throws Exception {
        String size = FieldGroups.labelOf(BasicProps.LENGTH);
        chooseProperty(FieldGroups.ALL_GROUP, size);
        waitValues(size, () -> expected(size, FacetScale.LINEAR, FacetSort.COUNT));
        bot.comboBoxWithId(SCALE_ID).setSelection(FacetScale.LOG.label());
        waitValues(size + ", log scale", () -> expected(size, FacetScale.LOG, FacetSort.COUNT));
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.ALPHANUMERIC.label());
        // texts in both filter fields (task T176); the value filter without its Enter
        Text propertyFilter = textWidget(PROPERTY_FILTER_ID);
        Text valueFilter = textWidget(VALUE_FILTER_ID);
        sync(() -> {
            propertyFilter.setText(size);
            valueFilter.setText(NO_MATCH);
            return null;
        });

        clear();
        SWTBotCombo group = bot.comboBoxWithId(GROUP_ID);
        SWTBotCombo property = bot.comboBoxWithId(FIELD_ID);
        SWTBotCombo scale = bot.comboBoxWithId(SCALE_ID);
        assertEquals("group chosen after Clear", -1, group.selectionIndex());
        assertEquals("properties listed after Clear", 0, property.itemCount());
        assertEquals("values listed after Clear", 0, bot.tableWithId(VALUES_ID).rowCount());
        assertEquals("sort after Clear", FacetSort.COUNT.label(), bot.comboBoxWithId(SORT_ID).getText());
        assertEquals("scale after Clear", FacetScale.LINEAR.label(), scale.getText());
        assertFalse("the scale is enabled after Clear", scale.isEnabled());
        assertEquals("text of the property filter after Clear", "", sync(propertyFilter::getText));
        assertEquals("text of the value filter after Clear", "", sync(valueFilter::getText));

        // the next group chosen lists every property, shows none chosen and counts nothing
        group.setSelection(Messages.getString(FieldGroups.ALL_GROUP));
        List<Group> groups = FieldGroups.of(service(ICaseSessionManager.class).getSession().getSource());
        assertEquals("properties listed with the group after Clear",
                groups.get(FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP)).facetLabels(),
                Arrays.asList(property.items()));
        assertEquals("property chosen with the group after Clear", -1, property.selectionIndex());
        assertEquals("values listed with the group after Clear", 0, bot.tableWithId(VALUES_ID).rowCount());

        // a count after Clear lists every value: the value filter is empty
        property.setSelection(size);
        waitValues(size + " after Clear", () -> expected(size, FacetScale.LINEAR, FacetSort.COUNT));
    }

    /**
     * T176 (inventory MD-08..MD-10): the two filter fields and the copy
     * button, with the hints and the labels of the legacy panel.
     * <ul>
     * <li>the property filter lists, on each change of its text (each key
     * typed), the properties of the group whose label contains it, ignoring
     * case ({@link Group#facetLabels(String)}), in every group; before the
     * first count no property is chosen, after it the property counted last
     * when listed, else the first one ({@link FieldGroups#chosenFacetIndex});
     * it counts nothing;</li>
     * <li>the value filter keeps, on Enter, the counted values whose text
     * contains its text, ignoring case, with the counts of the count, by
     * count and alphanumerically; an empty text lists every value again; a
     * count applies the text in the field;</li>
     * <li>the copy button puts the text of the listed values on the
     * clipboard, one per line, in the order of the list
     * ({@link FacetValues#clipboardText()}); with nothing listed the clipboard
     * keeps what it had (DV-65);</li>
     * <li>with values chosen and filtered, the Enter chooses again the values
     * equal to the chosen ones that it lists (the legacy {@code updateList},
     * {@link #legacyRows}), lists nothing again and keeps the facet filter
     * "Filter" applied (DV-65).</li>
     * </ul>
     * The comparison with the legacy panel itself is
     * {@code FacetPanelParityTest.filtersAndCopiesAsTheLegacyPanel}.
     */
    @Test
    public void filtersThePropertiesAndTheValuesAndCopiesTheListedValues() throws Exception {
        List<Group> groups = FieldGroups.of(service(ICaseSessionManager.class).getSession().getSource());
        int allIndex = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
        Group all = groups.get(allIndex);
        String ext = FieldGroups.labelOf(BasicProps.EXT);
        String category = FieldGroups.labelOf(BasicProps.CATEGORY);
        showPart(FACETS_PART_ID);
        SWTBotCombo group = bot.comboBoxWithId(GROUP_ID);
        SWTBotCombo property = bot.comboBoxWithId(FIELD_ID);
        Text propertyFilter = textWidget(PROPERTY_FILTER_ID);
        Text valueFilter = textWidget(VALUE_FILTER_ID);

        // the hints and the labels of the legacy panel; the Filter button has its own
        assertEquals("hint of the property filter", "[" + Messages.getString("MetadataPanel.FilterProps") + "] \u2191",
                sync(propertyFilter::getMessage));
        assertEquals("hint of the value filter", "[" + Messages.getString("MetadataPanel.FilterValues") + "] \u2193",
                sync(valueFilter::getMessage));
        assertEquals("label of the copy button", Messages.getString("MetadataPanel.CopyClipboard"),
                bot.buttonWithId(COPY_ID).getText());
        assertEquals("label of the Filter button", Messages.getString("RcpMetadata.Filter"),
                bot.buttonWithId(FILTER_ID).getText());

        // MD-08 before the first count: each key typed lists the properties again, none chosen
        group.setSelection(allIndex);
        String fragment = ext.substring(0, Math.min(3, ext.length())).toUpperCase(Locale.ROOT);
        for (int length = 1; length <= fragment.length(); length++) {
            String typed = fragment.substring(0, length);
            setText(propertyFilter, typed);
            assertEquals("properties listed for '" + typed + "'", all.facetLabels(typed),
                    Arrays.asList(property.items()));
            assertEquals("a property is chosen for '" + typed + "' before the first count", -1,
                    property.selectionIndex());
        }
        assertTrue("'" + fragment + "' lists " + ext, all.facetLabels(fragment).contains(ext));
        assertTrue("'" + fragment + "' lists every property", all.facetLabels(fragment).size() < all.facetLabels().size());
        assertEquals("the property filter counted values", 0, bot.tableWithId(VALUES_ID).rowCount());

        // the extensions counted from the filtered list
        property.setSelection(ext);
        FacetValues extensions = expected(ext, FacetScale.LINEAR, FacetSort.COUNT);
        waitValues(ext, () -> extensions);
        assumeTrue("the case has fewer than 2 extensions", extensions.size() >= 2);

        // MD-08 after the count: every group, the property counted last when listed, no count
        List<String> counted = rowTexts();
        int keeping = 0;
        for (int i = 0; i < groups.size(); i++) {
            group.setSelection(i);
            List<String> labels = groups.get(i).facetLabels(fragment);
            assertEquals("properties listed for '" + fragment + "' in '" + groups.get(i).label() + "'", labels,
                    Arrays.asList(property.items()));
            int chosen = FieldGroups.chosenFacetIndex(labels, ext);
            assertEquals("property shown for '" + fragment + "' in '" + groups.get(i).label() + "'",
                    chosen < 0 ? "" : labels.get(chosen), property.getText());
            keeping += labels.contains(ext) ? 1 : 0;
        }
        group.setSelection(allIndex);
        setText(propertyFilter, NO_MATCH);
        assertEquals("properties listed for a text no property contains", 0, property.itemCount());
        assertEquals("property shown without properties listed", "", property.getText());
        setText(propertyFilter, "");
        assertEquals("properties listed with the filter emptied", all.facetLabels(), Arrays.asList(property.items()));
        assertEquals("property shown with the filter emptied", ext, property.getText());
        assertTrue("the property filter started a count", bot.buttonWithId(UPDATE_ID).isEnabled());
        assertEquals("the property filter changed the values", counted, rowTexts());

        // MD-09: the value filter on Enter, with the counts of the count, in both orders
        String valueText = firstText(extensions, 2).toUpperCase(Locale.ROOT);
        FacetValues filtered = extensions.filteredBy(valueText).sortedBy(FacetSort.COUNT);
        assertTrue("'" + valueText + "' keeps every extension", filtered.size() < extensions.size());
        enterValueFilter(valueFilter, valueText);
        waitValues(ext + " filtered by '" + valueText + "'", () -> filtered);
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.ALPHANUMERIC.label());
        assertShows(ext + " filtered by '" + valueText + "', alphanumeric order",
                filtered.sortedBy(FacetSort.ALPHANUMERIC));

        // MD-10: the copy, in the order of the list
        String saved = sync(() -> clipboard(c -> (String) c.getContents(TextTransfer.getInstance())));
        assumeTrue("the system clipboard is not writable in this session", trySetClipboardText(SENTINEL));
        try {
            bot.buttonWithId(COPY_ID).click();
            assertEquals("text copied from the values filtered by '" + valueText + "', alphanumeric order",
                    filtered.sortedBy(FacetSort.ALPHANUMERIC).clipboardText(), waitClipboardChange());
            bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.COUNT.label());
            assertShows(ext + " filtered by '" + valueText + "', by count", filtered);
            assumeTrue(trySetClipboardText(SENTINEL));
            bot.buttonWithId(COPY_ID).click();
            assertEquals("text copied from the values filtered by '" + valueText + "', by count",
                    filtered.clipboardText(), waitClipboardChange());

            // nothing listed: nothing copied (DV-65)
            enterValueFilter(valueFilter, NO_MATCH);
            waitValues(ext + " filtered by a text no value contains", () -> extensions.filteredBy(NO_MATCH)
                    .sortedBy(FacetSort.COUNT));
            assumeTrue(trySetClipboardText(SENTINEL));
            bot.buttonWithId(COPY_ID).click();
            waitJobs(Messages.getString("MetadataPanel.CopyClipboard"));
            assertEquals("the copy of no value changed the clipboard", SENTINEL,
                    sync(() -> clipboard(c -> (String) c.getContents(TextTransfer.getInstance()))));
        } finally {
            if (saved != null) {
                trySetClipboardText(saved);
            }
        }

        // an empty text lists every value again
        enterValueFilter(valueFilter, "");
        waitValues(ext + " unfiltered", () -> extensions);

        // a count applies the text in the field, without its Enter
        FacetValues categories = expected(category, FacetScale.LINEAR, FacetSort.COUNT);
        assumeTrue("the case has fewer than 3 categories", categories.size() >= 3);
        String categoryText = firstText(categories, 3).substring(0, 3).toUpperCase(Locale.ROOT);
        FacetValues someCategories = categories.filteredBy(categoryText).sortedBy(FacetSort.COUNT);
        assertTrue("'" + categoryText + "' keeps every category", someCategories.size() < categories.size());
        setText(valueFilter, categoryText);
        property.setSelection(category);
        waitValues(category + " counted with '" + categoryText + "' in the value filter", () -> someCategories);

        // values chosen and filtered, then the Enter: the rows chosen again, nothing listed again
        enterValueFilter(valueFilter, "");
        waitValues(category + " unfiltered", () -> categories);
        FilterStateService filters = service(FilterStateService.class);
        long filteredGeneration = filterBy(filters, 0, 1);
        Object facetFilter = filters.getResultSetFilter(FilterStateService.METADATA);
        List<ValueCount> chosen = valuesOf(categories, 0, 1);
        String chosenText = chosen.get(1).getVal().toLowerCase(Locale.ROOT);
        FacetValues kept = categories.filteredBy(chosenText).sortedBy(FacetSort.COUNT);
        enterValueFilter(valueFilter, chosenText);
        waitValues(category + " filtered by '" + chosenText + "' with two values chosen", () -> kept);
        assertEquals("rows chosen again by the value filter", legacyRows(chosen, kept.shown()), selectedRows());
        assertSame("the value filter changed the facet filter", facetFilter,
                filters.getResultSetFilter(FilterStateService.METADATA));
        assertEquals("the value filter listed the case again", filteredGeneration,
                generation(service(SearchService.class)));
        LOGGER.info("T176: '{}' lists {} of {} properties ({} groups keep {}); '{}' keeps {} of {} extensions; "
                + "'{}' {} of {} categories; rows {} chosen again with '{}'", fragment, all.facetLabels(fragment).size(),
                all.facetLabels().size(), keeping, ext, valueText, filtered.size(), extensions.size(), categoryText,
                someCategories.size(), categories.size(), selectedRows(), chosenText);
    }

    // ------------------------------------------------------------------
    // helpers: the panel

    /** Chooses the group of catalog key {@code groupKey}, then the property {@code label}, which counts it. */
    private void chooseProperty(String groupKey, String label) {
        showPart(FACETS_PART_ID);
        bot.comboBoxWithId(GROUP_ID).setSelection(Messages.getString(groupKey));
        bot.comboBoxWithId(FIELD_ID).setSelection(label);
    }

    /**
     * Waits until the count ends and the panel shows the values
     * {@code expected} computes; returns the number of rows.
     */
    private int waitValues(String what, ExpectedValues expected) {
        FacetValues values;
        try {
            values = expected.call();
        } catch (IOException e) {
            throw new AssertionError(what + ": the aggregator failed", e);
        }
        Button update = (Button) bot.buttonWithId(UPDATE_ID).widget;
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return sync(() -> update.isEnabled() && mismatch(table, values) == null);
            }

            @Override
            public String getFailureMessage() {
                return what + ": " + sync(() -> update.isEnabled() ? mismatch(table, values) : "the count did not end");
            }
        }, TIMEOUT_MS);
        return values.size();
    }

    /** The panel shows {@code expected} now (a sort counts nothing). */
    private void assertShows(String what, FacetValues expected) {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        assertNull(what, sync(() -> mismatch(table, expected)));
    }

    /**
     * How the rows of {@code table} differ from {@code expected} (count, the
     * first {@value #ROWS_COMPARED} rows and the last one), or {@code null}.
     * UI thread.
     */
    private static String mismatch(Table table, FacetValues expected) {
        List<ValueCount> shown = expected.shown();
        if (table.getItemCount() != shown.size()) {
            return table.getItemCount() + " rows instead of " + shown.size();
        }
        Set<Integer> rows = new HashSet<>();
        for (int row = 0; row < Math.min(ROWS_COMPARED, shown.size()); row++) {
            rows.add(row);
        }
        if (!shown.isEmpty()) {
            rows.add(shown.size() - 1);
        }
        for (int row : rows) {
            String text = table.getItem(row).getText();
            if (!text.equals(shown.get(row).toString())) {
                return "row " + row + " is '" + text + "' instead of '" + shown.get(row) + "'";
            }
        }
        return null;
    }

    /**
     * What the panel shows for {@code label} in {@code scale}: the aggregator
     * over the rows of the active result in the engine order.
     */
    private static FacetValues expected(String label, FacetScale scale, FacetSort... sorts) throws IOException {
        ResultSet active = service(SearchService.class).getCurrent();
        assertNotNull("no active result", active);
        FacetValues values = counted(active, label, scale);
        for (FacetSort sort : sorts) {
            values = values.sortedBy(sort);
        }
        return values;
    }

    /** What the panel shows for {@code label} in {@code scale} counted over {@code over}, by count. */
    private static FacetValues expected(ResultSet over, String label, FacetScale scale) throws IOException {
        return counted(over, label, scale).sortedBy(FacetSort.COUNT);
    }

    /** The aggregator over the rows of {@code over} in the engine order. */
    private static FacetValues counted(ResultSet over, String label, FacetScale scale) throws IOException {
        MetadataAggregator aggregator = new MetadataAggregator(
                service(ICaseSessionManager.class).getSession().getSource());
        scale.applyTo(aggregator);
        return FacetValues.counted(aggregator.countValues(FieldGroups.fieldOf(label), over.engineOrder()),
                aggregator);
    }

    /**
     * Chooses {@code rows} and "Filter", and waits for the filtered result;
     * returns its generation.
     */
    private long filterBy(FilterStateService filters, int... rows) {
        SearchService search = service(SearchService.class);
        SWTBotTable table = bot.tableWithId(VALUES_ID);
        table.unselect();
        table.select(rows);
        long before = generation(search);
        bot.buttonWithId(FILTER_ID).click();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return generation(search) > before;
            }

            @Override
            public String getFailureMessage() {
                return "Filter did not refresh the result";
            }
        }, TIMEOUT_MS);
        assertNotNull("the facet filter is not applied", filters.getResultSetFilter(FilterStateService.METADATA));
        return generation(search);
    }

    /**
     * Waits until a recount started with the facet filter applied ends: the
     * panel shows {@code values}, the facet filter is removed, and the table
     * lists the case again (as many items as {@code listing}) after the
     * filtered result of generation {@code filtered}.
     */
    private void waitRecount(String what, FacetValues values, ResultSet listing, long filtered) {
        waitValues(what, () -> values);
        assertNull(what + ": the facet filter stays applied",
                service(FilterStateService.class).getResultSetFilter(FilterStateService.METADATA));
        SearchService search = service(SearchService.class);
        assertTrue(what + ": the case was not listed again", generation(search) > filtered);
        assertEquals(what + ": items listed", listing.size(), search.getCurrent().size());
    }

    /** The rows of the values chosen in the panel. */
    private Set<Integer> selectedRows() {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        return sync(() -> {
            Set<Integer> rows = new HashSet<>();
            for (int row : table.getSelectionIndices()) {
                rows.add(row);
            }
            return rows;
        });
    }

    /**
     * The rows the legacy {@code MetadataPanel.updateList} chooses again
     * ({@code MetadataPanel.java:324-348}), written as it does: the rows whose
     * value the set of the chosen values contains, from the start of an array
     * as long as that set, whose zeros left at the end choose the first row
     * too.
     */
    private static Set<Integer> legacyRows(List<ValueCount> chosen, List<ValueCount> shown) {
        HashSet<ValueCount> selSet = new HashSet<>();
        selSet.addAll(chosen);
        int[] selIdx = new int[selSet.size()];
        int i = 0;
        for (int idx = 0; idx < shown.size(); idx++) {
            if (selSet.contains(shown.get(idx))) {
                selIdx[i++] = idx;
            }
        }
        Set<Integer> rows = new HashSet<>();
        if (i > 0) {
            for (int idx : selIdx) {
                rows.add(idx);
            }
        }
        return rows;
    }

    /** The rows of the values with the smallest and the largest ord, in ascending order. */
    private static int[] extremeOrds(List<ValueCount> shown) {
        int smallest = 0;
        int largest = 0;
        for (int row = 1; row < shown.size(); row++) {
            if (shown.get(row).getOrd() < shown.get(smallest).getOrd()) {
                smallest = row;
            }
            if (shown.get(row).getOrd() > shown.get(largest).getOrd()) {
                largest = row;
            }
        }
        return smallest == largest ? new int[] { smallest }
                : new int[] { Math.min(smallest, largest), Math.max(smallest, largest) };
    }

    private static List<ValueCount> valuesOf(FacetValues values, int... rows) {
        List<ValueCount> chosen = new ArrayList<>(rows.length);
        for (int row : rows) {
            chosen.add(values.shown().get(row));
        }
        return chosen;
    }

    /** Texts of the first {@value #ROWS_COMPARED} rows of the values. */
    private List<String> rowTexts() {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        return sync(() -> {
            List<String> texts = new ArrayList<>();
            for (int row = 0; row < Math.min(ROWS_COMPARED, table.getItemCount()); row++) {
                texts.add(table.getItem(row).getText());
            }
            return texts;
        });
    }

    private Set<String> selectedTexts() {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        return sync(() -> {
            Set<String> texts = new HashSet<>();
            for (TableItem item : table.getSelection()) {
                texts.add(item.getText());
            }
            return texts;
        });
    }

    // ------------------------------------------------------------------
    // helpers: the filter fields and the clipboard (task T176)

    private Text textWidget(String id) {
        return (Text) bot.textWithId(id).widget;
    }

    /** {@code value} in {@code text}, as typed: its listeners see the change. */
    private static void setText(Text text, String value) {
        sync(() -> {
            text.setText(value);
            return null;
        });
    }

    /** {@code value} in the value filter, then its Enter. */
    private static void enterValueFilter(Text text, String value) {
        sync(() -> {
            text.setText(value);
            text.notifyListeners(SWT.DefaultSelection, new Event());
            return null;
        });
    }

    /** The text of the first of {@code values} with at least {@code length} characters. */
    private static String firstText(FacetValues values, int length) {
        for (ValueCount value : values.shown()) {
            String val = value.getVal();
            if (val != null && val.length() >= length) {
                return val;
            }
        }
        assumeTrue("no value with " + length + " characters or more", false);
        return null;
    }

    /**
     * Waits until no job named {@code name} is waiting or running, then until
     * the UI thread ran what such a job left for it.
     */
    private void waitJobs(String name) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                for (Job job : Job.getJobManager().find(null)) {
                    if (name.equals(job.getName())) {
                        return false;
                    }
                }
                return true;
            }

            @Override
            public String getFailureMessage() {
                return "the job '" + name + "' did not end";
            }
        }, TIMEOUT_MS);
        sync(() -> null);
    }

    private static <T> T clipboard(Function<Clipboard, T> action) {
        Clipboard clipboard = new Clipboard(Display.getDefault());
        try {
            return action.apply(clipboard);
        } finally {
            clipboard.dispose();
        }
    }

    /** Puts {@code text} on the clipboard, retrying while another process holds it. */
    private static boolean trySetClipboardText(String text) throws InterruptedException {
        for (int attempt = 0; attempt < 12; attempt++) {
            try {
                sync(() -> clipboard(c -> {
                    c.setContents(new Object[] { text }, new Transfer[] { TextTransfer.getInstance() });
                    return null;
                }));
                return true;
            } catch (SWTException e) {
                Thread.sleep(250);
            }
        }
        return false;
    }

    /** The text the panel copied: the clipboard once it no longer holds {@link #SENTINEL}. */
    private String waitClipboardChange() {
        AtomicReference<String> text = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                String now = sync(() -> clipboard(c -> (String) c.getContents(TextTransfer.getInstance())));
                text.set(now);
                return now != null && !now.equals(SENTINEL);
            }

            @Override
            public String getFailureMessage() {
                return "nothing was copied";
            }
        }, TIMEOUT_MS);
        return text.get();
    }

    /** "Clear", and the refreshed result. */
    private void clear() {
        SearchService search = service(SearchService.class);
        showPart(FACETS_PART_ID);
        long before = generation(search);
        bot.buttonWithId(CLEAR_ID).click();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return generation(search) > before;
            }

            @Override
            public String getFailureMessage() {
                return "Clear did not refresh the result";
            }
        }, TIMEOUT_MS);
    }

    /**
     * "Clear" of the filters panel, which clears every filter, and the
     * refreshed result; then the metadata panel in front again (task T193).
     * Without a filter "Clear" is out of the layout, as the legacy button
     * (task T227, inventory FI-12): the test checks it, and a filter of a slot
     * of no part that keeps every item then stands for the filter that shows
     * it, as the facet panel has nothing chosen.
     */
    private void clearAllFilters(SearchService search) {
        showPart(FILTERS_PART_ID);
        FilterStateService filters = service(FilterStateService.class);
        if (filters.getNumFilters(search.isTimelineView()) == 0) {
            Control clear = MainWindow.control(CLEAR_ALL_ID);
            assertTrue("the filters panel has its 'Clear': " + clear, clear instanceof Button);
            assertFalse("without a filter 'Clear' is not shown", sync(() -> clear.getVisible()));
            filters.setResultSetFilter(SHOWS_CLEAR_SLOT, result -> result, "T227");
        }
        long before = generation(search);
        bot.buttonWithId(CLEAR_ALL_ID).click();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return generation(search) > before;
            }

            @Override
            public String getFailureMessage() {
                return "Clear of the filters panel did not refresh the result";
            }
        }, TIMEOUT_MS);
        showPart(FACETS_PART_ID);
    }

    /**
     * After the clear of every filter (task T193): no value listed nor chosen,
     * the count over (the "Update" button available), and the group, the
     * property, the sort by count and the texts of both filter fields as they
     * were.
     */
    private void assertEmptied(String what, String group, String property, String propertyText, String valueText) {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return sync(() -> table.getItemCount() == 0);
            }

            @Override
            public String getFailureMessage() {
                return what + ": " + sync(table::getItemCount) + " values listed after the clear of every filter";
            }
        }, TIMEOUT_MS);
        assertEquals(what + ": rows chosen", Set.of(), selectedRows());
        assertTrue(what + ": the Update button", bot.buttonWithId(UPDATE_ID).isEnabled());
        assertEquals(what + ": the group", group, bot.comboBoxWithId(GROUP_ID).getText());
        assertEquals(what + ": the property", property, bot.comboBoxWithId(FIELD_ID).getText());
        assertEquals(what + ": the sort", FacetSort.COUNT.label(), bot.comboBoxWithId(SORT_ID).getText());
        assertEquals(what + ": the text of the property filter", propertyText,
                sync(textWidget(PROPERTY_FILTER_ID)::getText));
        assertEquals(what + ": the text of the value filter", valueText, sync(textWidget(VALUE_FILTER_ID)::getText));
    }

    private static long generation(SearchService search) {
        ResultSet current = search.getCurrent();
        return current == null ? Long.MIN_VALUE : current.generation();
    }

    /** The values a test expects, computed by the aggregator. */
    @FunctionalInterface
    private interface ExpectedValues {
        FacetValues call() throws IOException;
    }

    /**
     * A result-set filter that holds the first listing that runs it (the
     * result-set filters run in the job of the listing,
     * {@code FilterStateService.postProcess}) until {@link #letGo}, then
     * passes the result on unchanged; the listings after it pass at once
     * (task T194, as the filter of {@code SearchBarTest}).
     */
    private static final class HoldingFilter implements IResultSetFilter {

        private final AtomicBoolean taken = new AtomicBoolean();
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final CountDownLatch passed = new CountDownLatch(1);

        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) {
            if (!taken.compareAndSet(false, true)) {
                return src;
            }
            reached.countDown();
            try {
                if (!release.await(HOLD_MAX_MS, TimeUnit.MILLISECONDS)) {
                    LOGGER.warn("The held listing went on by itself after {} ms", HOLD_MAX_MS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                passed.countDown();
            }
            return src;
        }

        boolean awaitReached(long timeoutMs) throws InterruptedException {
            return reached.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        boolean awaitPassed(long timeoutMs) throws InterruptedException {
            return passed.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        void letGo() {
            release.countDown();
        }

        @Override
        public String toString() {
            return "T194 hold";
        }
    }

    // ------------------------------------------------------------------
    // helpers: the workbench

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return sync(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) { //$NON-NLS-1$
                    return w;
                }
            }
            return null;
        });
    }

    private static <T> T sync(Result<T> result) {
        return UIThreadRunnable.syncExec(result);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(FacetPanelTest.class).getBundleContext();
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
