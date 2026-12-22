package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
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
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CLabel;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Link;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Sash;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.localization.LocaleResolver;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.app.theme.ThemeManager;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.DefinedFilter;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.CellText;
import iped.rcp.core.search.QuerySyntaxException;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineAggregator.Counts;
import iped.rcp.core.timeline.TimelineAggregator.Request;
import iped.rcp.core.timeline.TimelineQueries;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.core.timeline.TimelineState.Interval;
import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.specialized.parts.TimelinePart;
import iped.rcp.specialized.timeline.IntervalDialog;
import iped.rcp.specialized.timeline.LegendStrip;
import iped.rcp.specialized.timeline.TimelineCanvas;
import iped.rcp.specialized.timeline.TimelineCanvas.Bar;
import iped.rcp.specialized.timeline.TimelineActions;
import iped.rcp.specialized.timeline.TimelineActions.FailurePoint;
import iped.rcp.specialized.timeline.TimelineMenus;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.trees.BookmarkTreePart;

/**
 * SWTBot flow of the SWT time chart of the timeline (task T141;
 * inventories TL-01, TL-02, TL-04 to TL-13; FR-012/FR-031; user decision DS-07
 * of 2026-12-08), on the copy of the case ({@code -Dcase.dir}). SWTBot does
 * not see what a canvas draws: the legs read the probes of the part, of the
 * chart and of the legend, send synthetic mouse events to them, open the
 * menus through a recorder ({@link TimelineMenus#setOpener}: a native popup
 * would run a modal loop only a real click ends) and click their items with
 * {@link SWTBotMenu}; the confirmations of a switch of scale are answered by
 * a hook ({@link TimelineCanvas#setConfirmer}).
 *
 * <ul>
 * <li>{@code a_}: the part draws the counts of the core over the listing, in
 * SWT (no embedded AWT frame), and writes nothing to the case
 * ({@code iped/data/timecache}, CI-02, TL-13);</li>
 * <li>{@code b_}: Shift+drag defines an interval snapped to the period, the
 * menu of the interval filters, the slot of the chart takes the legacy text of
 * the interval and the table lists its items (TL-02);</li>
 * <li>{@code c_}: any click without a drag, the left one too, opens the menu
 * of what is under it (DS-07(i)); the date of the plot menu at 31/12/2024
 * shows 2024 (DV-101);</li>
 * <li>{@code d_}: "filter before" has an open start, and the table lists the
 * items before 1970 the copy has, if any (DV-101);</li>
 * <li>{@code e_}: the dialog of the intervals keeps 15:30 when the date of an
 * interval changes (DV-102), shows the open start empty, flashes an invalid
 * time, puts it back with Esc, adds and deletes;</li>
 * <li>{@code f_}: the legend wraps its items, selects several, and turns with
 * Shift+click on the divider (DS-07(j)); hide, show, leave out of the result
 * and include again through its menu (TL-05);</li>
 * <li>{@code g_}: the wheel zooms at the mouse (Shift the dates, Ctrl the
 * counts), Ctrl+drag pans, a drag zooms and a drag to the left does nothing
 * (TL-01);</li>
 * <li>{@code h_}: the menu of the date axis changes the scale and the zone,
 * and the counts follow (TL-07, DV-100);</li>
 * <li>{@code i_}: clearing all the filters clears the intervals and the events
 * left out (TL-10);</li>
 * <li>{@code j_}: "highlight items in range" highlights the items of the bars
 * drawn in one day from the bar, the hidden series out (DS-07(c)/(d));</li>
 * <li>{@code k_}: "check items in range" toggles each item and saves
 * (DS-07(e));</li>
 * <li>{@code l_}: the dark theme draws the chart and the legend in its colors
 * (AN-06);</li>
 * <li>{@code m_}: a near-live reload and a case switch count again (TL-13);</li>
 * <li>{@code n_}: with the highlights of the table shown, a selection of the
 * table widens the visible range to the time stamps of its items (TL-08);</li>
 * <li>{@code o_}: the range of an older selection, read after the range of a
 * newer one, is dropped (TL-08; wave 5 integration);</li>
 * <li>{@code p_}: a search that does not parse lists nothing and the chart
 * counts no item; a filter of the chart then stays in its slot, the listing
 * after it lists nothing, and the chart, filtering, counts no item, without a
 * dialog nor an ERROR in the log of the RCP (wave 5 integration; task T257,
 * BU-08);</li>
 * <li>{@code q_}: the gestures of the intervals the inventory marked manual
 * (TL-02; task T142): a Shift+drag started inside an interval extends it, one
 * from right to left defines nothing, the menu of the interval highlights its
 * items and deletes it, and two intervals filter the table with the OR of
 * their ranges;</li>
 * <li>{@code r_}: "highlight items in range" of a bar of the busiest day of the
 * copy (some hundreds of thousands of items) highlights in the table every row
 * of the items of the bars drawn in that day, with the UI thread held at most
 * 1 s (task T263, TL-06; the probe of T168, {@link UiThreadHold});</li>
 * <li>{@code s_}: the same in the timeline view of the table, where an item has
 * a row per time stamp and event: every row of each of those items (task T263,
 * TB-08);</li>
 * <li>{@code t_}: while the table highlights in slices, the keys, the menus and
 * the bookmark manager act on the items of the highlight (review of wave 6
 * lane C);</li>
 * <li>{@code u_}: with a failure forced by the test hook of the chart in the
 * count, in the reading of the items of the bars and in the filter of the
 * chart, no text of the exception reaches the screen and the log has the error
 * (task T261, TL-04, TL-06; DV-16 for insufficient memory);</li>
 * <li>{@code v_}: in Portuguese and in English, the end of "after a date" in the
 * dialog of the intervals shows, reads and puts back in {@code dd/MM/yyyy}
 * (task T269, TL-11, DV-144);</li>
 * <li>{@code w_}: a click on the items axis, or left of it, opens the menu of
 * the split by bookmark, on by default, and each choice counts again (task
 * T100, TL-03);</li>
 * <li>{@code x_}: the subplots follow the bookmarks selected in the tree, one
 * per bookmark, each over the items of its bookmark, with its own range axis
 * and the same height, the date axis shared; the root with a bookmark splits
 * without a listing; no bookmark, the single series "Items"; the event items
 * of a bar of a subplot are those of its bookmark (task T100, TL-03, TL-01).</li>
 * </ul>
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class TimelinePartTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TimelinePartTest.class);

    private static final String PART_ID = "iped.rcp.specialized.part.timeline";
    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final long TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long DAY = 86_400_000L;
    private static final long HOUR = 3_600_000L;

    /** Longest the UI thread may be held while the table highlights a day of the chart (the Aceite of T263). */
    private static final long MAX_HOLD_MS = 1_000;

    /** The part of the bookmark tree (task T100). */
    private static final String BOOKMARK_PART_ID = "iped.rcp.views.part.bookmarktree";
    /** The name the legs give the root of the bookmark tree (task T100). */
    private static final String ROOT = "<root>";
    /** The bookmarks of the split legs (task T100): in the order of the tree, A before B. */
    private static final String SUBPLOT_A = "T100 subplot A";
    private static final String SUBPLOT_B = "T100 subplot B";
    /** A click on the range axis: this many points left of the data area (the axis ticks are 4 points long). */
    private static final int TICK_POINTS = 6;

    /** A query that does not parse, an open parenthesis (leg {@code p_}, task T257). */
    private static final String UNPARSABLE = "type:pdf AND (";

    private final SWTBot bot = MainWindow.bot();
    private final List<Menu> opened = new CopyOnWriteArrayList<>();
    private MWindow window;
    private TimelinePart part;
    private TimelineCanvas canvas;
    private Consumer<Menu> previousOpener;
    private Predicate<String> previousConfirmer;
    private ZoneId zone;
    private CaseBookmarkFiles files;
    private long wheelTime = 10_000;

    private ICaseSessionManager sessions;
    private SearchService search;
    private FilterStateService filters;

    /** The bookmarks the split legs make (task T100), deleted after the leg. */
    private final List<String> createdBookmarks = new ArrayList<>();
    /** Whether a leg selected nodes of the bookmark tree (task T100): the root is selected again after it. */
    private boolean bookmarkTreeTouched;

    @Before
    public void showTheChart() {
        assumeTrue("set -Dcase.dir=<copy of the case> to run the timeline flow",
                System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP) != null);
        sessions = service(ICaseSessionManager.class);
        search = service(SearchService.class);
        filters = service(FilterStateService.class);
        assertNotNull(sessions);
        assertNotNull(search);
        assertNotNull(filters);
        assumeTrue("no case is open", sessions.getSession() != null);
        Shell main = MainWindow.shell();
        window = ui(() -> (MWindow) main.getData("modelElement"));
        previousOpener = ui(() -> TimelineMenus.setOpener(opened::add));
        previousConfirmer = TimelineCanvas.setConfirmer(text -> true);
        ui(() -> {
            filters.clearAll();
            return null;
        });
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        ui(() -> {
            partService().showPart(PART_ID, PartState.ACTIVATE);
            return null;
        });
        waitFor("the timeline part was not created", () -> ui(() -> {
            MPart found = partService().findPart(PART_ID);
            return found != null && found.getObject() instanceof TimelinePart;
        }));
        part = ui(() -> (TimelinePart) partService().findPart(PART_ID).getObject());
        canvas = ui(part::canvas);
        // a chart as just opened: the default scale over the whole extent, no filter
        long installs = ui(canvas::installs);
        ui(() -> {
            state().clearFilters();
            state().reset();
            part.refreshChart();
            return null;
        });
        waitInstall(installs);
        settle();
        zone = ui(() -> state().getZone());
    }

    /** Every step runs, whatever happened to the ones before it: the bookmark files are always put back. */
    @After
    public void putBack() {
        TearDown tearDown = new TearDown();
        // task T261: no failure forced after a leg
        tearDown.step(() -> TimelineActions.setFailureHook(null));
        tearDown.step(() -> {
            if (previousOpener != null) {
                ui(() -> TimelineMenus.setOpener(previousOpener));
            }
        });
        tearDown.step(() -> TimelineCanvas.setConfirmer(previousConfirmer));
        tearDown.step(this::closeDialogs);
        // task T100: the bookmark tree and the bookmarks of the split legs
        tearDown.step(this::putTheBookmarkTreeBack);
        tearDown.step(this::deleteTheCreatedBookmarks);
        tearDown.step(() -> {
            if (part != null) {
                ui(() -> {
                    state().clearFilters();
                    state().reset();
                    state().setZone(ZoneId.systemDefault());
                    filters.clearAll();
                    return null;
                });
            }
        });
        tearDown.step(() -> {
            if (files != null) {
                files.restore();
            }
        });
        try {
            bot.cTabItem(RESULTS_TAB).activate();
        } catch (RuntimeException e) {
            // the workbench is in a bad state: the test failed elsewhere
        }
        tearDown.end();
    }

    // ------------------------------------------------------------------
    // a_

    @Test
    public void a_theChartCountsTheListingInSwtAndWritesNothingToTheCase() throws Exception {
        Path caseDir = sessions.getCasePaths().get(0);
        Map<String, String> timecache = listing(caseDir.resolve("iped").resolve("data").resolve("timecache"));
        Map<String, String> userCache = listing(Path.of(System.getProperty("user.home"), ".iped", "timecache"));

        Composite host = (Composite) MainWindow.control(TimelinePart.HOST_WIDGET_ID);
        assertNotNull("the host of the chart keeps its widget id", host);
        assertFalse("no embedded AWT frame under the SWT chart", ui(() -> hasEmbedded(host)));
        Counts shown = ui(canvas::counts);
        assertNotNull("the chart shows counts", shown);
        assertEquals(TimePeriodUnit.DAY, shown.request().unit());
        assertFalse("the copy has items with time stamps", shown.isEmpty());
        assertEquals("the legend lists the series", shown.events(), ui(() -> part.legend().getItems()));

        // the counts are those of the core over the listing (the harness checks the core)
        Counts direct = part.chart().aggregator().count(
                TimelineAggregator.base(sessions, search, filters), shown.request(), null);
        assertEquals(direct.byEvent(), shown.byEvent());

        ui(canvas::render);
        String label = ui(canvas::axisLabel);
        assertTrue(label, label.contains(Messages.getString("TimeLineGraph.Day")));
        assertFalse("bars are drawn", ui(canvas::bars).isEmpty());

        // a count in another zone and back: nothing goes to the case nor to ~/.iped (DS-07(g))
        long before = ui(canvas::installs);
        ui(() -> {
            state().setZone(ZoneId.of("UTC"));
            part.refreshChart();
            return null;
        });
        waitInstall(before);
        assertEquals("the chart writes nothing to <case>/iped/data/timecache", timecache,
                listing(caseDir.resolve("iped").resolve("data").resolve("timecache")));
        assertEquals("nor to ~/.iped/timecache", userCache,
                listing(Path.of(System.getProperty("user.home"), ".iped", "timecache")));
        LOGGER.info("T141 chart: {} periods of {} events, {} items", shown.periodCount(), shown.events().size(),
                shown.items());
    }

    // ------------------------------------------------------------------
    // b_

    @Test
    public void b_shiftDragDefinesAnIntervalAndItsMenuFiltersTheTable() throws Exception {
        long period = busiestDay();
        showRange(period - 3 * DAY, period + 4 * DAY);
        int size = ui(() -> search.getCurrent().size());
        int x0 = ui(() -> canvas.xOf(period + 2 * HOUR));
        int x1 = ui(() -> canvas.xOf(period + 20 * HOUR));
        int y = ui(() -> canvas.plotArea().y + 5);
        opened.clear();
        drag(x0, y, x1, y, SWT.SHIFT);

        long last = ui(() -> state().periodMath().lastMillisecond(period));
        assertEquals("the interval is snapped to the period", List.of(Interval.of(period, last)),
                ui(() -> state().getIntervals()));
        Menu menu = lastMenu();
        assertEquals("the menu of the interval opens (the chart does not filter yet)",
                List.of("TimeLineGraph.filterAllDefinedIntervals", "TimeLineGraph.selectItensOnThisInterval",
                        "TimeLineGraph.deleteInterval", "TimeLineGraph.continueIntervalSelection"),
                keys(menu));

        ResultSet listed = search.getCurrent();
        click(menu, "TimeLineGraph.filterAllDefinedIntervals");
        ResultSet filtered = waitListing(listed);
        String text = TimelineQueries.formatBound(period) + " TO " + TimelineQueries.formatBound(last);
        assertEquals("the slot of the chart has the legacy text of the interval", List.of(text), definedTexts());
        assertEquals(TimelineActions.slotLabel(), filters.getActiveFilters().get(TimelineState.SLOT));
        assertEquals("the table lists the items of the interval", engineCount("timeStamp:[" + text + "]"),
                filtered.size());
        assertTrue(filtered.size() < size);

        // the menu of the button of the chart clears it
        opened.clear();
        clickButton();
        click(lastMenu(), "TimeLineGraph.clearDefinedFilters");
        ResultSet cleared = waitListing(filtered);
        assertEquals(size, cleared.size());
        assertFalse(filters.getActiveFilters().containsKey(TimelineState.SLOT));
        assertTrue(ui(() -> state().getIntervals()).isEmpty());
    }

    // ------------------------------------------------------------------
    // c_

    @Test
    public void c_anyClickWithoutADragOpensTheMenuOfWhatIsUnderIt() throws Exception {
        long period = busiestDay();
        showRange(period - 3 * DAY, period + 4 * DAY);
        Bar bar = tallestBar();
        int barX = bar.bounds().x + bar.bounds().width / 2;
        int barY = bar.bounds().y + bar.bounds().height - 1;
        List<String> barKeys = List.of("TimeLineGraph.highlightEventItensOnPeriod",
                "TimeLineGraph.highlightItensOnPeriod", "TimeLineGraph.checkEventItensOnPeriod",
                "TimeLineGraph.checkItensOnPeriod");
        for (int button : new int[] { 1, 3 }) {
            opened.clear();
            clickAt(barX, barY, button, 0);
            assertEquals("button " + button + " on a bar", barKeys, keys(lastMenu()));
        }

        int plotY = ui(() -> canvas.plotArea().y + 2);
        opened.clear();
        clickAt(barX, plotY, 1, 0);
        Menu plot = lastMenu();
        assertEquals(List.of("TimeLineGraph.openIntervalsDialogMenu", "TimeLineGraph.filterBefore",
                "TimeLineGraph.selectBefore", "TimeLineGraph.filterAfter", "TimeLineGraph.selectAfter"), keys(plot));

        Rectangle area = ui(canvas::plotArea);
        opened.clear();
        clickAt(area.x + area.width / 2, area.y + area.height + 6, 1, 0);
        Menu axis = lastMenu();
        assertEquals(List.of("TimeLineGraph.PeriodGranularity", "TimeLineGraph.Timezone"), keys(axis));
        assertEquals("the scale of the chart is the chosen one", Messages.getString("TimeLineGraph.Day"),
                ui(() -> chosen(axis.getItems()[0].getMenu())));

        // inside an interval, over no bar
        ui(() -> {
            state().addInterval(Interval.of(period - 2 * DAY, period - DAY));
            canvas.invalidate();
            return null;
        });
        int inside = ui(() -> canvas.xOf(period - 2 * DAY + 12 * HOUR));
        opened.clear();
        clickAt(inside, plotY, 1, 0);
        assertEquals("TimeLineGraph.filterAllDefinedIntervals", keys(lastMenu()).get(0));

        // DV-101: the date of the plot menu at 31/12/2024 shows 2024 (the legacy week year shows 2025)
        long eve = ZonedDateTime.of(2024, 12, 31, 12, 0, 0, 0, zone).toInstant().toEpochMilli();
        ui(() -> {
            state().clearFilters();
            return null;
        });
        showRange(eve - 2 * DAY, eve + 2 * DAY);
        opened.clear();
        clickAt(ui(() -> canvas.xOf(eve)), plotY, 1, 0);
        List<String> texts = ui(() -> texts(lastMenu()));
        assertTrue(texts.toString(), texts.get(1).endsWith(" 31/12/2024"));
        assertTrue(texts.toString(), texts.get(3).endsWith(" 31/12/2024"));
    }

    // ------------------------------------------------------------------
    // d_

    @Test
    public void d_filterBeforeHasAnOpenStartAndListsTheItemsBefore1970() throws Exception {
        Counts counts = ui(canvas::counts);
        long middle = counts.periodStart(counts.periodCount() / 2);
        showRange(middle - 10 * DAY, middle + 10 * DAY);
        int size = ui(() -> search.getCurrent().size());
        opened.clear();
        clickAt(ui(() -> canvas.xOf(middle)), ui(() -> canvas.plotArea().y + 2), 1, 0);
        long date = ui(() -> canvas.valueAt(canvas.xOf(middle)));
        ResultSet listed = search.getCurrent();
        click(lastMenu(), "TimeLineGraph.filterBefore");
        ResultSet filtered = waitListing(listed);
        String text = "* TO " + TimelineQueries.formatBound(date);
        assertEquals("the open start of 'before' (DV-101)", List.of(text), definedTexts());
        assertEquals(engineCount("timeStamp:[" + text + "]"), filtered.size());
        assertTrue(filtered.size() < size);
        long before1970 = engineCount("timeStamp:[* TO 1969-12-31T23:59:59Z]");
        long epoch = engineCount("timeStamp:[1970-01-01T00:00:00Z TO " + TimelineQueries.formatBound(date) + "]");
        assertTrue("the items before 1970 are listed with the others", filtered.size() >= Math.max(before1970, epoch));
        LOGGER.info("T141 'before': {} items, {} before 1970 in the copy", filtered.size(), before1970);
    }

    // ------------------------------------------------------------------
    // e_

    @Test
    public void e_theDialogKeepsTheTimeOfADateItEditsAndShowsTheOpenStartEmpty() throws Exception {
        long start = ZonedDateTime.of(2021, 5, 10, 15, 30, 0, 0, zone).toInstant().toEpochMilli();
        long end = ZonedDateTime.of(2021, 5, 12, 15, 30, 0, 0, zone).toInstant().toEpochMilli();
        long cut = ZonedDateTime.of(2022, 1, 1, 0, 0, 0, 0, zone).toInstant().toEpochMilli();
        ui(() -> {
            state().setIntervals(List.of(Interval.of(start, end), Interval.before(cut), Interval.after(cut)));
            return null;
        });
        opened.clear();
        clickButton();
        MenuItem open = item(lastMenu(), "TimeLineGraph.openIntervalsDialogMenu");
        Display.getDefault().asyncExec(() -> open.notifyListeners(SWT.Selection, new Event()));
        SWTBot dialog = dialog(Messages.getString("IntervalDefinitionDialog.Title"));

        // the date of the start moves to the 9th: the time stays 15:30 (DV-102)
        Calendar ninth = Calendar.getInstance();
        ninth.clear();
        ninth.set(2021, Calendar.MAY, 9, 12, 0, 0);
        dialog.dateTimeWithId(IntervalDialog.ID_PREFIX + "0.startDate").setDate(ninth.getTime());
        assertEquals("15:30:00", dialog.textWithId(IntervalDialog.ID_PREFIX + "0.startTime").getText());

        // the open start of "before" is empty, with its tip; the end of "after" a text without a sign
        Text openStart = (Text) dialog.textWithId(IntervalDialog.ID_PREFIX + "1.startDate").widget;
        assertEquals("", ui(openStart::getText));
        assertEquals(Messages.getString("IntervalDefinitionDialog.openStartTip"), ui(openStart::getMessage));
        String farEnd = dialog.textWithId(IntervalDialog.ID_PREFIX + "2.endDate").getText();
        assertTrue(farEnd, farEnd.contains("292278994") && !farEnd.contains("+"));

        // an invalid time flashes, Esc puts the time back
        Text endTime = (Text) dialog.textWithId(IntervalDialog.ID_PREFIX + "0.endTime").widget;
        int alerts = IntervalDialog.alerts();
        ui(() -> {
            endTime.setText("25:99:00");
            traverse(endTime, SWT.TRAVERSE_RETURN);
            return null;
        });
        assertEquals("an invalid time flashes red", alerts + 1, IntervalDialog.alerts());
        ui(() -> {
            traverse(endTime, SWT.TRAVERSE_ESCAPE);
            return null;
        });
        assertEquals("Esc puts the time back", "15:30:00", ui(endTime::getText));

        // add and delete a line
        Shell dialogShell = ui(() -> findShell(Messages.getString("IntervalDefinitionDialog.Title")));
        dialog.buttonWithId(IntervalDialog.ADD_ID).click();
        // SWTBot.widgets waits for a match and fails without one: the lines are looked up directly
        waitFor("the line of the new interval",
                () -> ui(() -> findById(dialogShell, IntervalDialog.ID_PREFIX + "3.delete")) != null);
        dialog.buttonWithId(IntervalDialog.ID_PREFIX + "3.delete").click();
        waitFor("the line of the new interval goes",
                () -> ui(() -> findById(dialogShell, IntervalDialog.ID_PREFIX + "3.delete")) == null);
        dialog.button(Messages.getString("IntervalDefinitionDialog.Exit")).click();
        waitFor("the dialog closes", () -> ui(() -> findShell(Messages.getString("IntervalDefinitionDialog.Title"))) == null);

        long ninthAt1530 = ZonedDateTime.of(2021, 5, 9, 15, 30, 0, 0, zone).toInstant().toEpochMilli();
        assertEquals(List.of(Interval.of(ninthAt1530, end), Interval.before(cut), Interval.after(cut)),
                ui(() -> state().getIntervals()));
    }

    // ------------------------------------------------------------------
    // f_

    @Test
    public void f_theLegendWrapsSelectsSeveralAndTurnsWithShiftClickOnTheDivider() throws Exception {
        LegendStrip legend = ui(part::legend);
        List<String> items = ui(legend::getItems);
        assumeTrue("the legend needs three series", items.size() >= 3);
        assertEquals(SWT.VERTICAL, (int) ui(part::legendOrientation));

        // Shift+click on the divider puts the legend beside the chart, narrow: its items wrap
        shiftClickDivider();
        waitFor("the legend turns beside the chart", () -> ui(part::legendOrientation) == SWT.HORIZONTAL);
        waitFor("the narrow legend wraps its items", () -> ui(legend::rows) > 1);
        assertTrue(ui(legend::columns) < items.size());

        // a click, Ctrl+click and the right button select several
        Rectangle first = ui(() -> legend.cell(0));
        Rectangle second = ui(() -> legend.cell(1));
        Rectangle third = ui(() -> legend.cell(2));
        legendMouse(legend, SWT.MouseDown, 1, first, 0);
        legendMouse(legend, SWT.MouseDown, 1, second, SWT.MOD1);
        assertEquals(items.subList(0, 2), ui(legend::getSelection));
        opened.clear();
        legendMouse(legend, SWT.MouseDown, 3, third, 0);
        legendMouse(legend, SWT.MouseUp, 3, third, 0);
        assertEquals("the right button adds the item under the mouse", items.subList(0, 3), ui(legend::getSelection));
        Menu menu = lastMenu();
        assertEquals(List.of("TimeLineGraph.hideSeriesOnChart", "TimeLineGraph.showSeriesOnChart",
                "TimeLineGraph.filterEventFromResultSet", "TimeLineGraph.unfilterEventFromResultSet",
                "TimeLineGraph.selectAllEventTypes", "TimeLineGraph.unselectAllEventTypes",
                "TimeLineGraph.checkEventItems", "TimeLineGraph.uncheckEventItems"), keys(menu));
        assertFalse("nothing hidden to show", ui(() -> item(menu, "TimeLineGraph.showSeriesOnChart").isEnabled()));

        // hide: the series leave the bars; show: they come back
        click(menu, "TimeLineGraph.hideSeriesOnChart");
        assertEquals(new HashSet<>(items.subList(0, 3)), ui(() -> state().getHiddenEvents()));
        ui(canvas::render);
        assertTrue(ui(canvas::bars).stream().noneMatch(bar -> items.subList(0, 3).contains(bar.event())));
        opened.clear();
        legendMouse(legend, SWT.MouseDown, 3, first, 0);
        legendMouse(legend, SWT.MouseUp, 3, first, 0);
        click(lastMenu(), "TimeLineGraph.showSeriesOnChart");
        assertTrue(ui(() -> state().getHiddenEvents()).isEmpty());

        // one event out of the result, struck through, and in again
        String event = items.get(0);
        legendMouse(legend, SWT.MouseDown, 1, first, 0);
        opened.clear();
        legendMouse(legend, SWT.MouseUp, 3, first, 0);
        ResultSet listed = search.getCurrent();
        click(lastMenu(), "TimeLineGraph.filterEventFromResultSet");
        ResultSet filtered = waitListing(listed);
        assertEquals(List.of("-eventType:" + event), definedTexts());
        assertEquals(engineCount(filters.getQueryFilter(TimelineState.SLOT)), filtered.size());
        opened.clear();
        legendMouse(legend, SWT.MouseUp, 3, first, 0);
        assertTrue(ui(() -> item(lastMenu(), "TimeLineGraph.unfilterEventFromResultSet").isEnabled()));
        click(lastMenu(), "TimeLineGraph.unfilterEventFromResultSet");
        waitListing(filtered);
        assertFalse(filters.getActiveFilters().containsKey(TimelineState.SLOT));

        // Shift+click again: the legend goes back below the chart
        shiftClickDivider();
        waitFor("the legend turns back below the chart", () -> ui(part::legendOrientation) == SWT.VERTICAL);
    }

    // ------------------------------------------------------------------
    // g_

    @Test
    public void g_theWheelZoomsAtTheMouseCtrlDragPansAndADragZooms() throws Exception {
        long period = busiestDay();
        showRange(period - 30 * DAY, period + 30 * DAY);
        Rectangle area = ui(canvas::plotArea);
        int x = area.x + area.width / 2;
        int y = area.y + area.height / 2;
        long[] before = visible();
        double top = ui(canvas::yTop);
        long anchor = ui(() -> canvas.valueAt(x));

        wheel(x, y, 3, 0);
        long[] zoomed = visible();
        assertTrue("the wheel up zooms in", zoomed[1] - zoomed[0] < before[1] - before[0]);
        assertEquals("anchored at the mouse: the start", anchor - (anchor - before[0]) / 1.10, zoomed[0], 2.0);
        assertEquals("anchored at the mouse: the end", anchor + (before[1] - anchor) / 1.10, zoomed[1], 2.0);
        assertTrue("both axes", ui(canvas::yTop) < top);

        double shiftTop = ui(canvas::yTop);
        wheel(x, y, -3, SWT.SHIFT);
        assertEquals("Shift zooms the dates only", shiftTop, ui(canvas::yTop), 1e-9);
        long[] shifted = visible();
        assertTrue(shifted[1] - shifted[0] > zoomed[1] - zoomed[0]);
        wheel(x, y, 3, SWT.CTRL);
        assertEquals("Ctrl zooms the counts only", shifted[0], visible()[0]);
        assertTrue(ui(canvas::yTop) < shiftTop);

        // Ctrl+drag pans the dates by the drag
        long[] panFrom = visible();
        drag(x, y, x + 100, y, SWT.CTRL);
        long[] panned = visible();
        assertEquals("a pan keeps the width", panFrom[1] - panFrom[0], panned[1] - panned[0], 2);
        assertTrue("dragging right shows earlier dates", panned[0] < panFrom[0]);

        // a drag to the left does nothing; to the right zooms to the dragged dates
        long[] still = visible();
        drag(x + 150, y, x - 150, y, 0);
        assertEquals(still[0], visible()[0]);
        long from = ui(() -> canvas.valueAt(x - 150));
        long to = ui(() -> canvas.valueAt(x + 150));
        drag(x - 150, y, x + 150, y, 0);
        long[] dragged = visible();
        assertEquals(from, dragged[0], 2 * HOUR);
        assertEquals(to, dragged[1], 2 * HOUR);
    }

    // ------------------------------------------------------------------
    // h_

    @Test
    public void h_theMenuOfTheDateAxisChangesTheScaleAndTheZone() throws Exception {
        Rectangle area = ui(canvas::plotArea);
        int axisX = area.x + area.width / 2;
        int axisY = area.y + area.height + 6;
        long installs = ui(canvas::installs);
        opened.clear();
        clickAt(axisX, axisY, 1, 0);
        new SWTBotMenu(item(lastMenu(), "TimeLineGraph.PeriodGranularity"))
                .menu(Messages.getString("TimeLineGraph.Month")).click();
        waitInstall(installs);
        assertEquals(TimePeriodUnit.MONTH, ui(() -> canvas.counts().request().unit()));

        installs = ui(canvas::installs);
        opened.clear();
        clickAt(axisX, axisY, 1, 0);
        new SWTBotMenu(item(lastMenu(), "TimeLineGraph.Timezone")).menu("UTC").menu("UTC(+00:00)").click();
        waitInstall(installs);
        assertEquals(ZoneId.of("UTC"), ui(() -> canvas.counts().request().zone()));
        ui(canvas::render);
        assertTrue(ui(canvas::axisLabel), ui(canvas::axisLabel).contains("+00:00"));

        // Reset zoom of the button of the chart: the scale Day
        installs = ui(canvas::installs);
        opened.clear();
        clickButton();
        click(lastMenu(), "TimeLineGraph.resetZoom");
        waitInstall(installs);
        assertEquals(TimePeriodUnit.DAY, ui(() -> canvas.counts().request().unit()));
    }

    // ------------------------------------------------------------------
    // i_

    @Test
    public void i_clearingAllTheFiltersClearsTheIntervalsAndTheEventsLeftOut() throws Exception {
        Counts counts = ui(canvas::counts);
        long period = busiestDay();
        String event = counts.events().get(0);
        ResultSet listed = search.getCurrent();
        ui(() -> {
            state().addInterval(Interval.of(period, period + DAY - 1));
            state().setExcluded(event, true);
            part.actions().filterIntervals();
            return null;
        });
        ResultSet filtered = waitListing(listed);
        assertEquals(List.of(TimelineQueries.formatBound(period) + " TO " + TimelineQueries.formatBound(period + DAY - 1),
                "-eventType:" + event), definedTexts());
        ui(() -> {
            filters.clearAll();
            return null;
        });
        waitFor("the state follows the clear of all the filters",
                () -> ui(() -> state().getIntervals().isEmpty() && state().getExcludedEvents().isEmpty()));
        assertFalse(ui(() -> state().isApplyFilters()));
        assertNotNull(filtered);
    }

    // ------------------------------------------------------------------
    // j_

    @Test
    public void j_highlightingTheRangeOfABarHighlightsTheItemsOfTheBarsDrawnInADay() throws Exception {
        // a day of some hundreds of items (the busiest day is the leg r_, task T263)
        long period = dayOf(200, 5_000);
        showRange(period - 3 * DAY, period + 4 * DAY);
        Bar bar = tallestBar();
        Counts counts = ui(canvas::counts);
        String hidden = counts.events().stream().filter(e -> !e.equals(bar.event())).findFirst().orElse(null);
        if (hidden != null) {
            ui(() -> {
                state().setHidden(hidden, true);
                canvas.invalidate();
                return null;
            });
        }
        ui(canvas::render);
        Bar shown = ui(() -> canvas.bars()).stream().filter(b -> b.periodStart() == bar.periodStart()
                && b.event().equals(bar.event())).findFirst().orElseThrow();
        opened.clear();
        clickAt(shown.bounds().x + shown.bounds().width / 2, shown.bounds().y + shown.bounds().height - 1, 1, 0);
        click(lastMenu(), "TimeLineGraph.highlightItensOnPeriod");

        // the oracle: items of the listing with a stamp of a shown event in a period that starts in
        // [bar, bar + 1 day] and meets the visible range (DS-07(c)/(d))
        long[] range = visible();
        long dayLater = Instant.ofEpochMilli(bar.periodStart()).atZone(zone).plusDays(1).toInstant().toEpochMilli();
        Set<String> hiddenEvents = ui(() -> state().getHiddenEvents());
        PeriodMath math = ui(() -> state().periodMath());
        Set<ItemId> expected = listedItems((p, e) -> p >= bar.periodStart() && p <= dayLater
                && !hiddenEvents.contains(e) && p <= range[1] && math.lastMillisecond(p) >= range[0]);
        waitFor("the shared selection is the highlight of the chart", () -> {
            Object selection = ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY));
            return selection instanceof SelectionContext context
                    && "iped.rcp.specialized.timeline".equals(context.originPartId());
        });
        SelectionContext context = (SelectionContext) ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY));
        assertEquals(expected, new HashSet<>(context.selectedItems()));
        LOGGER.info("T141 highlight of a day: {} items", expected.size());
    }

    // ------------------------------------------------------------------
    // k_

    @Test
    public void k_checkingTheItemsOfAPeriodTogglesEachOneAndSaves() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        long period = quietDay();
        showRange(period - 3 * DAY, period + 4 * DAY);
        assertTrue("the period has a bar", ui(canvas::bars).stream().anyMatch(b -> b.periodStart() == period));
        Set<ItemId> items = listedItems((p, e) -> p == period);
        assumeTrue("a period with a few items", !items.isEmpty() && items.size() < 5_000);
        BookmarkService bookmarks = service(BookmarkService.class);
        Set<ItemId> checkedBefore = new HashSet<>();
        for (ItemId item : items) {
            if (bookmarks.isChecked(item)) {
                checkedBefore.add(item);
            }
        }
        for (int round = 1; round <= 2; round++) {
            // the bar where it is drawn now: a count of the chart between the rounds (the check saves
            // the bookmarks) puts the counts back to their own range, which moves a short bar
            settle();
            Bar now = ui(() -> {
                canvas.render();
                return canvas.bars().stream().filter(b -> b.periodStart() == period).findFirst().orElseThrow();
            });
            opened.clear();
            clickAt(now.bounds().x + now.bounds().width / 2, now.bounds().y + now.bounds().height / 2, 1, 0);
            click(lastMenu(), "TimeLineGraph.checkItensOnPeriod");
            boolean toggled = round == 1;
            waitFor("round " + round + ": each item of the period is toggled", () -> {
                for (ItemId item : items) {
                    boolean was = checkedBefore.contains(item);
                    if (bookmarks.isChecked(item) != (toggled ? !was : was)) {
                        return false;
                    }
                }
                return true;
            });
        }
    }

    // ------------------------------------------------------------------
    // l_

    @Test
    public void l_theDarkThemeDrawsTheChartAndTheLegendInItsColors() throws Exception {
        IThemeEngine engine = ui(() -> window.getContext().get(IThemeEngine.class));
        assumeTrue("no theme engine in the workbench under test", engine != null);
        ITheme before = ui(engine::getActiveTheme);
        assumeTrue("no active theme to put back", before != null);
        try {
            ui(() -> {
                engine.setTheme(ThemeManager.DARK_THEME_ID, false);
                return null;
            });
            waitFor("the chart turns dark", () -> ui(() -> {
                canvas.render();
                RGB[] colors = canvas.themeColors();
                return colors[0] != null && dark(colors[0]) && dark(colors[1]) && !dark(colors[2]);
            }));
            assertTrue("the legend is dark", ui(() -> dark(part.legend().paintBackground().getRGB())));
        } finally {
            ui(() -> {
                engine.setTheme(before, false);
                return null;
            });
        }
        waitFor("the chart follows the theme back", () -> ui(() -> {
            canvas.render();
            return canvas.themeColors()[0].equals(canvas.getParent().getBackground().getRGB());
        }));
    }

    // ------------------------------------------------------------------
    // m_

    @Test
    public void m_aNearLiveReloadAndACaseSwitchCountAgain() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        Counts before = ui(canvas::counts);
        long installs = ui(canvas::installs);
        assertTrue("the near-live reload swaps the source", ((CaseSessionService) sessions).reloadSources());
        waitFor("the chart counts the new source", () -> ui(() -> {
            Counts now = canvas.counts();
            return canvas.installs() > installs && !canvas.isLoading() && now != null
                    && now.basis().source() == sessions.getSession().getSource();
        }));
        assertEquals(before.byEvent(), ui(canvas::counts).byEvent());
        files.restore();
        files = null;

        CaseSession previous = sessions.getSession();
        // the close of the reopen saves the bookmarks of the session: the files go back after the test
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        // the driver waits on the results table, which the tab of the chart hides
        bot.cTabItem(RESULTS_TAB).activate();
        SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS);
        ui(() -> {
            partService().showPart(PART_ID, PartState.ACTIVATE);
            return null;
        });
        waitFor("the chart counts the case opened again", () -> ui(() -> {
            Counts now = canvas.counts();
            return now != null && !canvas.isLoading() && now.basis().session() == sessions.getSession()
                    && sessions.getSession() != previous;
        }));
        assertEquals(before.byEvent(), ui(canvas::counts).byEvent());
        assertTrue("a new session starts a new chart", ui(() -> state().getIntervals()).isEmpty());
    }

    // ------------------------------------------------------------------
    // n_

    /**
     * TL-08: with "show table highlights in time chart" on, a selection of
     * the table widens the visible range to the time stamps of its items, with
     * the margin of two percent; off, it leaves the range as it is.
     */
    @Test
    public void n_theHighlightsOfTheTableWidenTheVisibleRange() throws Exception {
        long period = busiestDay();
        showRange(period - DAY, period + 2 * DAY);
        long[] narrow = visible();
        // an item of the listing with time stamps only long before the visible range
        StampedItem early = itemBefore(narrow[0]);
        assumeTrue("an item with time stamps before the visible range", early != null);

        opened.clear();
        clickButton();
        click(lastMenu(), "TimeLineGraph.syncTableSelectionInChartView");
        assertTrue(ui(() -> part.chart().isShowTableHighlights()));
        ItemId selected = early.item();
        ui(() -> {
            application().getContext().set(UiEventTopics.SELECTION_KEY,
                    new SelectionContext(selected, List.of(selected), "iped.rcp.views.results.table"));
            return null;
        });
        long first = early.range()[0];
        waitFor("the visible range widens to the time stamps of the highlighted item", () -> {
            long[] now = visible();
            return now[0] <= first && now[1] >= narrow[1];
        });
        long[] widened = visible();
        long width = narrow[1] - first;
        assertEquals("the margin of two percent", first - width * 2 / 100, widened[0], 2.0 + width / 1000.0);

        // off: a new selection leaves the range
        opened.clear();
        clickButton();
        click(lastMenu(), "TimeLineGraph.syncTableSelectionInChartView");
        assertFalse(ui(() -> part.chart().isShowTableHighlights()));
        showRange(period - DAY, period + 2 * DAY);
        ui(() -> {
            application().getContext().set(UiEventTopics.SELECTION_KEY,
                    new SelectionContext(selected, List.of(selected), "iped.rcp.views.results.table"));
            return null;
        });
        assertEquals(narrow[0], visible()[0]);
    }

    // ------------------------------------------------------------------
    // o_

    /**
     * TL-08 (wave 5 integration, 2026-12-18; finding of the cross-lane audit):
     * with the highlights of the table shown, only the range of the newest
     * selection is applied: the selection of every listed item, whose range
     * takes the longest to read and is wider than the visible range, and right
     * after it the selection of one item with time stamps only inside the
     * visible range, which widens nothing. Once both ranges are read, the
     * visible range is the one before them: the range of every item, read
     * after the range of the newer selection, is dropped.
     */
    @Test
    public void o_theRangeOfAnOlderSelectionReadAfterANewerOneIsDropped() throws Exception {
        long period = busiestDay();
        showRange(period - DAY, period + 2 * DAY);
        long[] narrow = visible();
        CaseSession session = sessions.getSession();
        IPEDMultiSource source = session.getSource();
        ResultSet listing = search.getCurrent();
        List<ItemId> every = new ArrayList<>(listing.size());
        int[] docs = new int[listing.size()];
        for (int i = 0; i < listing.size(); i++) {
            IItemId item = listing.result().getItem(i);
            every.add(new ItemId(item.getSourceId(), item.getId()));
            docs[i] = source.getLuceneId(item);
        }
        long[] wide = TimelineAggregator.timeStampRange(source.getLeafReader(), docs);
        assumeTrue("a listing of many items, with time stamps outside the visible range",
                every.size() >= 10_000 && wide != null && (wide[0] < narrow[0] || wide[1] > narrow[1]));
        StampedItem inside = itemWithin(narrow[0], narrow[1]);
        assumeTrue("an item with time stamps only inside the visible range", inside != null);
        SelectionContext one = new SelectionContext(inside.item(), List.of(inside.item()),
                "iped.rcp.views.results.table");

        // the selection of the one item first, so that showing the highlights widens nothing
        ui(() -> {
            application().getContext().set(UiEventTopics.SELECTION_KEY, one);
            return null;
        });
        opened.clear();
        clickButton();
        click(lastMenu(), "TimeLineGraph.syncTableSelectionInChartView");
        assertTrue(ui(() -> part.chart().isShowTableHighlights()));
        try {
            waitFor("the Jobs of the ranges end", () -> !hasJob("timeline-highlights"));
            ui(() -> null);
            long[] before = visible();
            ui(() -> {
                application().getContext().set(UiEventTopics.SELECTION_KEY,
                        new SelectionContext(every.get(0), every, "iped.rcp.views.results.table"));
                application().getContext().set(UiEventTopics.SELECTION_KEY,
                        new SelectionContext(inside.item(), List.of(inside.item()), "iped.rcp.views.results.table"));
                return null;
            });
            // both Jobs end, and what they post runs before the check
            waitFor("the Jobs of the ranges end", () -> !hasJob("timeline-highlights"));
            ui(() -> null);
            long[] now = visible();
            assertEquals("the range of the older selection, read after the newer one, moved the start of the visible"
                    + " range (every item starts at " + wide[0] + ")", before[0], now[0]);
            assertEquals("the range of the older selection, read after the newer one, moved the end of the visible"
                    + " range (every item ends at " + wide[1] + ")", before[1], now[1]);
        } finally {
            opened.clear();
            clickButton();
            click(lastMenu(), "TimeLineGraph.syncTableSelectionInChartView");
            assertFalse(ui(() -> part.chart().isShowTableHighlights()));
        }
    }

    // ------------------------------------------------------------------
    // p_

    /**
     * A search of the bar that does not parse stays the query of the listings
     * (task T222), and lists nothing (task T257, inventory BU-08): the table
     * lists the empty result set and the chart counts it, without a bar. Then
     * a filter of the chart: it stays in its slot, as the filters of the other
     * filterers do (wave 5 integration, 2026-12-18; finding of the cross-lane
     * audit), the listing after it lists nothing, and the chart, which counts
     * the query of the listings without its own filter while it filters
     * ({@code TimelineAggregator.base}), counts no item either. No dialog
     * opens, as the legacy listings show none, and the log of the RCP gets no
     * ERROR: the search service and the chart log the message of the parser
     * in WARN lines.
     */
    @Test
    public void p_aSearchThatDoesNotParseListsNothingAndTheFilterOfTheChartStaysInItsSlotWithoutADialog()
            throws Exception {
        long period = busiestDay();
        String errorTitle = Messages.getString("TimeLineGraph.errorTitle");
        try (UiLogCapture rcpLog = UiLogCapture.startPackage("iped.rcp")) {
            long installs = ui(canvas::installs);
            // the search of the bar, without the bar (its own dialog is DV-135): the service takes the query as
            // the query of the listings, lists its empty result set, then fails
            try {
                search.runSearch(UNPARSABLE);
                throw new AssertionError("the search was expected not to parse");
            } catch (QuerySyntaxException expected) {
                assertEquals("the query that does not parse", UNPARSABLE, expected.queryText());
            }
            ResultSet empty = search.getCurrent();
            assertEquals("the search lists nothing", 0, empty.size());
            assertEquals("the query of the listings", UNPARSABLE, empty.queryText());
            waitInstall(installs);
            settle();
            assertNoItemCounted("after the search");

            installs = ui(canvas::installs);
            ui(() -> {
                state().addInterval(Interval.of(period, period + DAY - 1));
                part.actions().filterIntervals();
                return null;
            });
            waitFor("the filter of the chart is put in its slot",
                    () -> ui(() -> filters.getActiveFilters().containsKey(TimelineState.SLOT)));
            waitFor("the Job of the filter of the chart ends", () -> !hasJob("timeline-filter"));
            ResultSet filtered = waitListing(empty);
            assertEquals("the listing after the filter of the chart lists nothing", 0, filtered.size());
            assertEquals(UNPARSABLE, filtered.queryText());
            waitInstall(installs);
            settle();
            assertNoItemCounted("while the chart filters");
            assertEquals("no dialog of the chart", null, ui(() -> findShell(errorTitle)));
            assertTrue("the filter of the chart stays in its slot",
                    ui(() -> filters.getActiveFilters().containsKey(TimelineState.SLOT)));

            List<String> errors = rcpLog.recordsAt("ERROR");
            assertTrue("no ERROR in the log of the RCP: " + errors, errors.isEmpty());
            List<String> warnings = rcpLog.recordsAt("WARN");
            assertTrue("the search service logs the query that does not parse: " + warnings,
                    warnings.stream().anyMatch(record -> record.contains(SearchService.class.getName())
                            && record.contains("does not parse")));
            assertTrue("the chart that filters logs that it counts no item: " + warnings,
                    warnings.stream().anyMatch(record -> record.contains(TimelineAggregator.class.getName())
                            && record.contains("counts no item")));
            for (String record : warnings) {
                if (record.contains("does not parse")) {
                    assertFalse("the WARN has no stack: " + record, record.contains("\n\tat "));
                }
            }
        } finally {
            ui(() -> {
                Shell dialog = findShell(errorTitle);
                if (dialog != null) {
                    dialog.close();
                }
                return null;
            });
            // the query of the listings back to the empty one before the filters are cleared
            search.runSearch("");
        }
    }

    // ------------------------------------------------------------------
    // q_

    /**
     * TL-02 (task T142: the interactions inside the canvas that the inventory
     * marked manual get a leg): a Shift+drag started inside a defined interval
     * starts at the start of that interval and replaces it, so the interval
     * extends to the period where the drag ends ({@code IpedChartPanel}
     * through {@code TimelineCanvas.startInterval} and
     * {@code finishInterval}); a Shift+drag from right to left defines nothing
     * and opens no menu; "highlight items in this interval" of the menu of an
     * interval highlights the items of the bars drawn in it, with the origin
     * of the chart; "delete interval" removes it; two intervals filter the
     * table with the OR of their ranges ({@code timeStamp:[a TO b]}, the text
     * of each in the slot of the chart).
     */
    @Test
    public void q_theGesturesOfTheIntervalsExtendIgnoreHighlightDeleteAndFilter() throws Exception {
        // a day of some hundreds of items: the table highlights each row of the interval
        long period = dayOf(200, 5_000);
        showRange(period - 3 * DAY, period + 4 * DAY);
        PeriodMath math = ui(() -> state().periodMath());
        int y = ui(() -> canvas.plotArea().y + 5);
        int size = ui(() -> search.getCurrent().size());

        // an interval of the period, and "highlight items in this interval" of its menu: the items of the bars
        // drawn in it, with the origin of the chart, added to the selection (empty here)
        ui(() -> {
            application().getContext().set(UiEventTopics.SELECTION_KEY,
                    new SelectionContext(null, List.of(), "iped.rcp.views.results.table"));
            return null;
        });
        opened.clear();
        drag(ui(() -> canvas.xOf(period + 2 * HOUR)), y, ui(() -> canvas.xOf(period + 20 * HOUR)), y, SWT.SHIFT);
        Interval first = Interval.of(period, math.lastMillisecond(period));
        assertEquals(List.of(first), ui(() -> state().getIntervals()));
        click(lastMenu(), "TimeLineGraph.selectItensOnThisInterval");
        long[] range = visible();
        Set<String> hiddenEvents = ui(() -> state().getHiddenEvents());
        Set<ItemId> expected = listedItems((p, e) -> p >= first.start() && p <= first.end()
                && !hiddenEvents.contains(e) && p <= range[1] && math.lastMillisecond(p) >= range[0]);
        assertFalse("the interval has items", expected.isEmpty());
        waitFor("the shared selection is the highlight of the interval", () -> {
            Object selection = ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY));
            return selection instanceof SelectionContext context && TimelineActions.ORIGIN.equals(context.originPartId())
                    && new HashSet<>(context.selectedItems()).equals(expected);
        });
        assertEquals("the highlight filters nothing", size, (int) ui(() -> search.getCurrent().size()));

        // a Shift+drag started inside the interval to the next period extends it
        long next = math.floor(period + DAY + 10 * HOUR);
        opened.clear();
        drag(ui(() -> canvas.xOf(period + 10 * HOUR)), y, ui(() -> canvas.xOf(next + 10 * HOUR)), y, SWT.SHIFT);
        Interval extended = Interval.of(period, math.lastMillisecond(next));
        assertEquals("a drag started inside the interval extends it", List.of(extended),
                ui(() -> state().getIntervals()));
        assertEquals("the menu of the extended interval", List.of("TimeLineGraph.filterAllDefinedIntervals",
                "TimeLineGraph.selectItensOnThisInterval", "TimeLineGraph.deleteInterval",
                "TimeLineGraph.continueIntervalSelection"), keys(lastMenu()));

        // a Shift+drag from right to left, ending before the start of the period where it began, defines
        // nothing and opens no menu
        long later = math.floor(period + 3 * DAY + 10 * HOUR);
        opened.clear();
        drag(ui(() -> canvas.xOf(later + 20 * HOUR)), y, ui(() -> canvas.xOf(later - 10 * HOUR)), y, SWT.SHIFT);
        assertEquals("a drag to the left defines nothing", List.of(extended), ui(() -> state().getIntervals()));
        assertTrue("and opens no menu", opened.isEmpty());

        // "delete interval" of its menu, opened by a click inside it
        opened.clear();
        clickAt(ui(() -> canvas.xOf(period + 12 * HOUR)), ui(() -> canvas.plotArea().y + 2), 1, 0);
        Menu inside = lastMenu();
        assertEquals("TimeLineGraph.filterAllDefinedIntervals", keys(inside).get(0));
        click(inside, "TimeLineGraph.deleteInterval");
        waitFor("the interval is deleted", () -> ui(() -> state().getIntervals().isEmpty()));

        // two intervals filter the table with the OR of their ranges: the second in a period with items two or
        // three days away, when the week shown has one (a period next to the first would extend it)
        long before = otherPeriod(period);
        opened.clear();
        drag(ui(() -> canvas.xOf(before + 2 * HOUR)), y, ui(() -> canvas.xOf(before + 20 * HOUR)), y, SWT.SHIFT);
        opened.clear();
        drag(ui(() -> canvas.xOf(period + 2 * HOUR)), y, ui(() -> canvas.xOf(period + 20 * HOUR)), y, SWT.SHIFT);
        List<Interval> both = List.of(Interval.of(before, math.lastMillisecond(before)), first);
        assertEquals(new HashSet<>(both), new HashSet<>(ui(() -> state().getIntervals())));
        ResultSet listed = search.getCurrent();
        click(lastMenu(), "TimeLineGraph.filterAllDefinedIntervals");
        ResultSet filtered = waitListing(listed);
        List<String> texts = new ArrayList<>();
        for (Interval interval : both) {
            texts.add(TimelineQueries.formatBound(interval.start()) + " TO " + TimelineQueries.formatBound(interval.end()));
        }
        assertEquals("the slot of the chart has the text of each interval", new HashSet<>(texts),
                new HashSet<>(definedTexts()));
        long union = engineCount("timeStamp:[" + texts.get(0) + "] OR timeStamp:[" + texts.get(1) + "]");
        assertEquals("the table lists the items of either interval", union, filtered.size());
        LOGGER.info("T142 TL-02: {} items highlighted from an interval, extended to {}; two intervals list {} items"
                + " ({} and {} alone)", expected.size(), extended, filtered.size(),
                engineCount("timeStamp:[" + texts.get(0) + "]"), engineCount("timeStamp:[" + texts.get(1) + "]"));
    }

    /**
     * A period with items two or three days before or after {@code period},
     * inside the week the test shows; else the period two days before it.
     */
    private long otherPeriod(long period) {
        PeriodMath math = ui(() -> state().periodMath());
        Counts counts = ui(canvas::counts);
        for (long offset : new long[] { -2 * DAY, -3 * DAY, 2 * DAY, 3 * DAY }) {
            long candidate = math.floor(period + offset + 10 * HOUR);
            for (int p = 0; p < counts.periodCount(); p++) {
                if (counts.periodStart(p) == candidate) {
                    int total = 0;
                    for (int e = 0; e < counts.events().size(); e++) {
                        total += counts.count(p, e);
                    }
                    if (total > 0) {
                        return candidate;
                    }
                }
            }
        }
        return math.floor(period - 2 * DAY + 10 * HOUR);
    }

    // ------------------------------------------------------------------
    // r_ and s_ (task T263)

    /**
     * Task T263 (inventory TL-06): "highlight items in range" of a bar of the
     * busiest day of the copy, a day of some hundreds of thousands of items,
     * highlights in the table every row of the items of the bars drawn in that
     * day (one row per item), with the UI thread held at most
     * {@value #MAX_HOLD_MS} ms from the click on the item of the menu until
     * the table highlighted the last row (until T263 the table highlighted
     * them in one call on the UI thread, about 30 s for 224,131 items).
     */
    @Test
    public void r_highlightingTheBusiestDayHighlightsEveryRowOfItsItemsWithTheUiThreadHeldAtMostOneSecond()
            throws Exception {
        assertFalse("the table lists items, not the rows of its timeline view", search.isTimelineView());
        try {
            DayHighlight day = highlightTheBusiestDay(false);
            assertEquals("one row per item", day.items().size(), day.rows().length);
            assertArrayEquals("every row of the items of the day is highlighted", day.rows(), day.highlighted());
            assertTrue("the UI thread was held for " + day.holdMs() + " ms (at most " + MAX_HOLD_MS + " ms)",
                    day.holdMs() <= MAX_HOLD_MS);
        } finally {
            unhighlight();
        }
    }

    /**
     * Task T263 (inventory TB-08): in the timeline view of the table, where an
     * item has a row per time stamp and event, the highlight of the busiest
     * day from the chart highlights every row of each of its items (until
     * T263 the table stopped after as many rows as the highlight had items,
     * so the rows of the first items took the places of the others), with the
     * UI thread held at most {@value #MAX_HOLD_MS} ms.
     */
    @Test
    public void s_inTheTimelineViewTheBusiestDayHighlightsEveryRowOfItsItemsWithTheUiThreadHeldAtMostOneSecond()
            throws Exception {
        ResultSet listed = search.getCurrent();
        search.setTimelineView(true);
        try {
            ResultSet view = waitListing(listed);
            assertTrue("the table lists the rows of its timeline view",
                    view.size() > 0 && view.result().getItem(0) instanceof TimeItemId);
            try {
                DayHighlight day = highlightTheBusiestDay(false);
                assertTrue("the items of the day have more rows than items in the timeline view ("
                        + day.rows().length + " rows, " + day.items().size() + " items)",
                        day.rows().length > day.items().size());
                assertArrayEquals("every row of each item of the day is highlighted", day.rows(), day.highlighted());
                assertTrue("the UI thread was held for " + day.holdMs() + " ms (at most " + MAX_HOLD_MS + " ms)",
                        day.holdMs() <= MAX_HOLD_MS);
            } finally {
                unhighlight();
            }
        } finally {
            if (search.isTimelineView()) {
                ResultSet view = search.getCurrent();
                search.setTimelineView(false);
                waitListing(view);
            }
        }
    }

    /**
     * Task T263 (review of wave 6 lane C): while the table still gives the
     * rows of a highlight of the chart to the widget in slices, what the keys,
     * the menus and the bookmark manager act on is the highlight asked for,
     * not the rows given so far: in the timeline view the busiest day takes
     * most rows, so the table first highlights every row and then takes the
     * others out, slice by slice (until the review, an action in those seconds
     * acted on every row). The legacy UI let nothing act before the end of
     * the highlight (the modal progress dialog of {@code BitSetHighlightWorker}).
     */
    @Test
    public void t_whileTheTableHighlightsInSlicesTheActionsActOnTheItemsOfTheHighlight() throws Exception {
        ResultSet listed = search.getCurrent();
        search.setTimelineView(true);
        try {
            ResultSet view = waitListing(listed);
            assertTrue("the table lists the rows of its timeline view",
                    view.size() > 0 && view.result().getItem(0) instanceof TimeItemId);
            try {
                DayHighlight day = highlightTheBusiestDay(true);
                assertNotNull("the items the actions act on were read once the highlight started", day.midway());
                // else the leg shows nothing: the busiest day of the case takes about 30 slices of 200 ms
                assertTrue("the slices of the highlight had ended when the items were read", day.midwayInProgress());
                assertEquals("the keys, the menus and the bookmark manager act on the items of the highlight, also"
                        + " between two slices", day.items(), day.midway());
                assertArrayEquals("every row of each item of the day is highlighted", day.rows(), day.highlighted());
                LOGGER.info("T263 review: the items acted on, read between the slices of the highlight: {} of {} items",
                        day.midway().size(), day.items().size());
            } finally {
                unhighlight();
            }
        } finally {
            if (search.isTimelineView()) {
                ResultSet view = search.getCurrent();
                search.setTimelineView(false);
                waitListing(view);
            }
        }
    }

    /**
     * What "highlight items in range" of a bar of the busiest day gave (task
     * T263): the items of the oracle of {@code j_}, the rows of the listing
     * that show them, the rows the table highlighted, both ascending, the
     * longest hold of the UI thread and the milliseconds it all took; and,
     * when asked, the items an action would act on, read once the table
     * started the highlight ({@code null} otherwise), and whether its slices
     * were still giving the rows to the widget then.
     */
    private record DayHighlight(Set<ItemId> items, int[] rows, int[] highlighted, long holdMs, long millis,
            Set<ItemId> midway, boolean midwayInProgress) {
    }

    /**
     * Highlights from the tallest bar of the busiest day of the listing the
     * items of the bars drawn in that day ({@code TimeLineGraph.highlightItensOnPeriod},
     * DS-07(c)/(d)), with nothing highlighted before, and times the UI thread
     * with the probe of T168 from the click on the item of the menu until the
     * Job of the table ended with the rows highlighted. With {@code actMidway},
     * once the table started the highlight, the items the keys, the menus and
     * the bookmark manager act on ({@code ResultMenu.managerHighlighted}, the
     * highlighted rows of the table) are read once, in the same task of the UI
     * thread as the highlighted row count that tells whether the slices were
     * still giving the rows to the widget (review of wave 6 lane C).
     */
    private DayHighlight highlightTheBusiestDay(boolean actMidway) throws Exception {
        long period = busiestDay();
        showRange(period - 3 * DAY, period + 4 * DAY);
        Bar bar = ui(() -> {
            canvas.render();
            Bar tallest = null;
            for (Bar candidate : canvas.bars()) {
                if (candidate.periodStart() == period
                        && (tallest == null || candidate.bounds().height > tallest.bounds().height)) {
                    tallest = candidate;
                }
            }
            return tallest;
        });
        assertNotNull("the busiest day has a bar", bar);
        // the oracle of j_: items of the listing with a stamp of a shown event in a period that starts in
        // [bar, bar + 1 day] and meets the visible range (DS-07(c)/(d))
        long[] range = visible();
        long dayLater = Instant.ofEpochMilli(bar.periodStart()).atZone(zone).plusDays(1).toInstant().toEpochMilli();
        Set<String> hiddenEvents = ui(() -> state().getHiddenEvents());
        PeriodMath math = ui(() -> state().periodMath());
        Set<ItemId> expected = listedItems((p, e) -> p >= bar.periodStart() && p <= dayLater
                && !hiddenEvents.contains(e) && p <= range[1] && math.lastMillisecond(p) >= range[0]);
        ResultSet listing = search.getCurrent();
        int[] rows = rowsOf(listing, expected);
        Table table = (Table) MainWindow.control(TriageFlowTest.RESULTS_TABLE_ID);
        assertNotNull("the results table has its widget id", table);
        // nothing highlighted before, and the empty selection of the table shared
        unhighlight();
        opened.clear();
        clickAt(bar.bounds().x + bar.bounds().width / 2, bar.bounds().y + bar.bounds().height - 1, 1, 0);
        Menu menu = lastMenu();
        long start = System.nanoTime();
        UiThreadHold hold = new UiThreadHold(Display.getDefault());
        Set<ItemId> midway = null;
        boolean midwayInProgress = false;
        try {
            click(menu, "TimeLineGraph.highlightItensOnPeriod");
            waitFor("the shared selection is the highlight of the chart", () -> {
                Object selection = ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY));
                return selection instanceof SelectionContext context
                        && TimelineActions.ORIGIN.equals(context.originPartId())
                        && context.selectedItems().size() == expected.size();
            });
            if (actMidway) {
                waitFor("the table starts the highlight", () -> ui(table::getSelectionCount) > 0);
                Object[] read = ui(() -> new Object[] { table.getSelectionCount() != rows.length,
                        new HashSet<>(ResultMenu.managerHighlighted(List::of)) });
                midwayInProgress = (Boolean) read[0];
                @SuppressWarnings("unchecked")
                Set<ItemId> acted = (Set<ItemId>) read[1];
                midway = acted;
            }
            waitFor("the table highlights every row of the items of the day ("
                    + rows.length + " rows)", () -> Job.getJobManager().find(ResultsTablePart.SPECIALIZED_SELECTION_FAMILY).length == 0
                            && ui(table::getSelectionCount) == rows.length);
        } finally {
            hold.close();
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        SelectionContext context = (SelectionContext) ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY));
        assertEquals("the highlight is the items of the bars drawn in the day", expected,
                new HashSet<>(context.selectedItems()));
        int[] highlighted = ui(() -> {
            int[] indices = table.getSelectionIndices();
            Arrays.sort(indices);
            return indices;
        });
        LOGGER.info("T263 highlight of the busiest day ({}): {} items, {} rows of {}, highlighted in {} ms; the UI"
                + " thread was held for {} ms at most", Instant.ofEpochMilli(period), expected.size(), rows.length,
                listing.size(), millis, hold.longestMs());
        // SWT asks the data of the rows whose highlight changes (on Windows): the table left them while it
        // highlighted them and has them asked again, so they show their data
        for (int row : sample(rows, listing.size())) {
            assertEquals("row " + row + " shows its data after the highlight", CellText.rowNumber(row),
                    ui(() -> table.getItem(row).getText(0)));
        }
        return new DayHighlight(expected, rows, highlighted, hold.longestMs(), millis, midway, midwayInProgress);
    }

    /**
     * Rows of a listing of {@code count} rows to read after a highlight of the
     * ascending {@code rows}: the first, middle and last of them and of the
     * rows left out (task T263).
     */
    private static Set<Integer> sample(int[] rows, int count) {
        Set<Integer> sample = new TreeSet<>();
        if (rows.length > 0) {
            sample.add(rows[0]);
            sample.add(rows[rows.length / 2]);
            sample.add(rows[rows.length - 1]);
        }
        BitSet in = new BitSet(count);
        for (int row : rows) {
            in.set(row);
        }
        for (int row : new int[] { in.nextClearBit(0), in.nextClearBit(count / 2), in.previousClearBit(count - 1) }) {
            if (row >= 0 && row < count) {
                sample.add(row);
            }
        }
        return sample;
    }

    /** The rows of {@code listing} that show one of {@code items}, ascending (several per item in the timeline view). */
    private static int[] rowsOf(ResultSet listing, Set<ItemId> items) {
        int[] rows = new int[listing.size()];
        int found = 0;
        for (int i = 0; i < listing.size(); i++) {
            IItemId item = listing.result().getItem(i);
            if (items.contains(new ItemId(item.getSourceId(), item.getId()))) {
                rows[found++] = i;
            }
        }
        return Arrays.copyOf(rows, found);
    }

    // ------------------------------------------------------------------
    // u_ (task T261)

    /**
     * Task T261 (inventories TL-04 and TL-06): no text of an exception reaches
     * the screen, as the legacy chart only prints its failures. A failure is
     * forced in each path by the test hook of the chart
     * ({@link TimelineActions#setFailureHook}): the count that fails leaves the
     * chart without bars and without text, the legend empty; a failure reading
     * the items of the bars highlights nothing; the filter of the chart that
     * does not parse leaves its slot, the intervals kept, and the listing goes
     * on without it. No dialog opens, no window shows the text of the
     * exception, and the log has each error. Insufficient memory keeps the
     * warning of the catalogs (DV-16), in the count and in the reading of the
     * items, never the text of the error. The UI log gets the five ERROR lines
     * of these forced failures, their exceptions saying "T261 forced".
     */
    @Test
    public void u_aFailureOfTheChartShowsNoTextOfTheExceptionAndGoesToTheLog() throws Exception {
        String errorTitle = Messages.getString("TimeLineGraph.errorTitle");
        String lackOfMemory = Messages.getString("TimeLineGraph.insufficientMemory");
        TimelineActions.setFailureHook(null);
        try (UiLogCapture partLog = UiLogCapture.start(TimelinePart.class);
                UiLogCapture actionsLog = UiLogCapture.start(TimelineActions.class)) {
            // (1) the count: no bars, no text, the legend empty, the error in the log
            String countFailure = "T261 forced failure of the count (test hook)";
            assertFalse("the chart shows bars before the failure", ui(() -> {
                canvas.render();
                return canvas.bars();
            }).isEmpty());
            long installs = ui(canvas::installs);
            failAt(FailurePoint.COUNT, () -> new IllegalStateException(countFailure));
            ui(() -> {
                part.refreshChart();
                return null;
            });
            waitFor("the count fails", () -> partLog.text().contains(countFailure));
            waitFor("the Job of the count ends", () -> !hasJob(TimelinePart.COUNT_JOB_NAME));
            ui(() -> null);
            assertEquals("no count installed", installs, (long) ui(canvas::installs));
            assertNull("no counts", ui(canvas::counts));
            assertTrue("no bars drawn", ui(() -> {
                canvas.render();
                return canvas.bars();
            }).isEmpty());
            assertFalse("not loading", ui(canvas::isLoading));
            assertTrue("the legend is empty", ui(() -> part.legend().getItems()).isEmpty());
            assertNoTextOf(countFailure, errorTitle);
            assertTrue(partLog.text(), partLog.text()
                    .contains("ERROR " + TimelinePart.class.getName() + " - Error counting the time chart"));
            countAgain();

            // (1b) the count out of memory: the warning of the catalogs on the chart and in a dialog (DV-16)
            String countMemory = "T261 forced lack of memory in the count (test hook)";
            failAt(FailurePoint.COUNT, () -> new OutOfMemoryError(countMemory));
            ui(() -> {
                part.refreshChart();
                return null;
            });
            assertTheWarningOfMemory(errorTitle, lackOfMemory, countMemory);
            assertEquals("the warning of the catalogs in place of the chart", lackOfMemory, ui(canvas::message));
            countAgain();
            assertNull("the counts take the place of the warning", ui(canvas::message));

            // (2) the items of the bars: nothing highlighted, no dialog, the error in the log
            long period = dayOf(200, 5_000);
            showRange(period - 3 * DAY, period + 4 * DAY);
            Bar bar = tallestBar();
            assertNotNull("a bar to click", bar);
            SelectionContext before = new SelectionContext(null, List.of(), "iped.rcp.views.results.table");
            ui(() -> {
                application().getContext().set(UiEventTopics.SELECTION_KEY, before);
                return null;
            });
            String itemsFailure = "T261 forced failure reading the items of the bars (test hook)";
            failAt(FailurePoint.BAR_ITEMS, () -> new IllegalStateException(itemsFailure));
            opened.clear();
            clickAt(bar.bounds().x + bar.bounds().width / 2, bar.bounds().y + bar.bounds().height - 1, 1, 0);
            click(lastMenu(), "TimeLineGraph.highlightItensOnPeriod");
            waitFor("the reading of the items fails", () -> actionsLog.text().contains(itemsFailure));
            ui(() -> null);
            assertNoTextOf(itemsFailure, errorTitle);
            assertTrue("nothing highlighted from the chart",
                    ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY)) == before);
            assertTrue(actionsLog.text(), actionsLog.text()
                    .contains("ERROR " + TimelineActions.class.getName() + " - Error reading the items of the time chart"));

            // (2b) the items of the bars out of memory: the warning of the catalogs in a dialog (DV-16)
            String itemsMemory = "T261 forced lack of memory reading the items of the bars (test hook)";
            failAt(FailurePoint.BAR_ITEMS, () -> new OutOfMemoryError(itemsMemory));
            opened.clear();
            clickAt(bar.bounds().x + bar.bounds().width / 2, bar.bounds().y + bar.bounds().height - 1, 1, 0);
            click(lastMenu(), "TimeLineGraph.highlightItensOnPeriod");
            assertTheWarningOfMemory(errorTitle, lackOfMemory, itemsMemory);
            assertTrue("nothing highlighted from the chart",
                    ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY)) == before);

            // (3) the filter of the chart that does not parse: out of its slot, the listing goes on without it
            TimelineActions.setFailureHook(null);
            ResultSet all = search.getCurrent();
            PeriodMath math = ui(() -> state().periodMath());
            Interval interval = Interval.of(period, math.lastMillisecond(period));
            ui(() -> {
                state().addInterval(interval);
                part.actions().filterIntervals();
                return null;
            });
            ResultSet filtered = waitListing(all);
            assertTrue("the filter of the chart is in its slot",
                    ui(() -> filters.getActiveFilters().containsKey(TimelineState.SLOT)));
            assertTrue("the filter narrows the listing", filtered.size() < all.size());
            String filterFailure = "T261 forced failure: the filter of the chart does not parse (test hook)";
            failAt(FailurePoint.FILTER, () -> new IllegalArgumentException(filterFailure));
            ui(() -> {
                part.actions().filterIntervals();
                return null;
            });
            ResultSet without = waitListing(filtered);
            waitFor("the Job of the filter of the chart ends", () -> !hasJob("timeline-filter"));
            ui(() -> null);
            assertFalse("the filter of the chart left its slot",
                    ui(() -> filters.getActiveFilters().containsKey(TimelineState.SLOT)));
            assertEquals("the listing goes on without it", all.size(), without.size());
            assertEquals("the intervals stay, as the legacy keeps them", List.of(interval),
                    ui(() -> state().getIntervals()));
            assertNoTextOf(filterFailure, errorTitle);
            assertTrue(actionsLog.text(), actionsLog.text().contains("ERROR " + TimelineActions.class.getName()
                    + " - The filter of the time chart does not parse: the listing goes on without it"));
            assertTrue(actionsLog.text(), actionsLog.text().contains(filterFailure));
            LOGGER.info("T261: the count, the items of the bars and the filter of the chart failed by the hook with no"
                    + " text of the exception on screen; the filter left its slot and the listing went back from {}"
                    + " to {} items", filtered.size(), without.size());
        } finally {
            TimelineActions.setFailureHook(null);
        }
    }

    /** The test hook of the chart throws {@code failure} at {@code point}, and nowhere else (task T261). */
    private static void failAt(FailurePoint point, Supplier<? extends Throwable> failure) {
        TimelineActions.setFailureHook(at -> {
            if (at == point) {
                Throwable thrown = failure.get();
                if (thrown instanceof Error error) {
                    throw error;
                }
                throw (RuntimeException) thrown;
            }
        });
    }

    /** Without the test hook, the chart counts again and shows the counts of the session. */
    private void countAgain() {
        TimelineActions.setFailureHook(null);
        long installs = ui(canvas::installs);
        ui(() -> {
            part.refreshChart();
            return null;
        });
        waitInstall(installs);
        settle();
    }

    /**
     * Task T261: the dialog of the chart shows the warning of insufficient
     * memory of the catalogs (DV-16), not the text of the error
     * ({@code forced}), and is closed.
     */
    private void assertTheWarningOfMemory(String errorTitle, String lackOfMemory, String forced) {
        waitFor("the warning of insufficient memory", () -> ui(() -> findShell(errorTitle)) != null);
        try {
            String shown = ui(() -> textsUnder(findShell(errorTitle)));
            assertTrue("the warning of the catalogs: " + shown, shown.contains(lackOfMemory));
            assertFalse("not the text of the error: " + shown, shown.contains(forced));
        } finally {
            ui(() -> {
                Shell warning = findShell(errorTitle);
                if (warning != null) {
                    warning.close();
                }
                return null;
            });
        }
        waitFor("the warning closes", () -> ui(() -> findShell(errorTitle)) == null);
    }

    /**
     * Task T261: no dialog of the chart, no text in place of the chart, and no
     * window shows {@code text}, the message of a forced exception.
     */
    private void assertNoTextOf(String text, String errorTitle) {
        assertNull("no dialog of the chart", ui(() -> findShell(errorTitle)));
        assertNull("no text in place of the chart", ui(canvas::message));
        String shown = ui(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && textsUnder(shell).contains(text)) {
                    return shell.getText() + ": " + textsUnder(shell);
                }
            }
            return null;
        });
        assertNull("a window shows the text of the exception", shown);
    }

    /**
     * UI thread: the texts of {@code parent} and of the controls under it that
     * show a short text (the title of a shell, labels, text fields and links),
     * one per line.
     */
    private static String textsUnder(Control parent) {
        StringBuilder texts = new StringBuilder();
        if (parent instanceof Shell shell) {
            texts.append(shell.getText()).append('\n');
        } else if (parent instanceof Label label) {
            texts.append(label.getText()).append('\n');
        } else if (parent instanceof CLabel label) {
            texts.append(label.getText()).append('\n');
        } else if (parent instanceof Text field) {
            texts.append(field.getText()).append('\n');
        } else if (parent instanceof Link link) {
            texts.append(link.getText()).append('\n');
        }
        if (parent instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                if (!child.isDisposed()) {
                    texts.append(textsUnder(child));
                }
            }
        }
        return texts.toString();
    }

    // ------------------------------------------------------------------
    // v_ (task T269)

    /**
     * Task T269 (inventory TL-11; DV-144): in Portuguese and in English, whose
     * catalogs give the dialog the date pattern {@code MM/dd/yyyy}, the end of
     * "after a date" — out of the range of the native picker, the year
     * 292278994 — shows in the dialog of the intervals as
     * {@code 17/08/292278994}, the {@code dd/MM/yyyy} of the legacy
     * {@code JDateChooser}; a date typed in that pattern applies (the time of
     * the bound kept), the text in the pattern of the catalog flashes red and
     * applies nothing, and Esc puts the text back in {@code dd/MM/yyyy}. The
     * chart in UTC, so the end is the 17th of August at 07:12:55.807.
     */
    @Test
    public void v_theEndOfAfterADateShowsReadsAndPutsBackDayMonthYearInPortugueseAndInEnglish() throws Exception {
        ZoneId utc = ZoneId.of("UTC");
        long cut = ZonedDateTime.of(2022, 1, 1, 0, 0, 0, 0, utc).toInstant().toEpochMilli();
        ui(() -> {
            state().setZone(utc);
            return null;
        });
        for (String tag : List.of("pt-BR", "en")) {
            withUiLocale(Locale.forLanguageTag(tag), () -> {
                assertEquals(tag + ": the pattern of the catalog", "MM/dd/yyyy",
                        Messages.getString("IntervalDefinitionDialog.dateFormat"));
                ui(() -> {
                    state().setIntervals(List.of(Interval.after(cut)));
                    return null;
                });
                String title = Messages.getString("IntervalDefinitionDialog.Title");
                String endId = IntervalDialog.ID_PREFIX + "0.endDate";
                SWTBot dialog = openIntervalDialog(title);
                Shell dialogShell = ui(() -> findShell(title));
                Text farEnd = (Text) dialog.textWithId(endId).widget;
                assertEquals(tag + ": the end of 'after a date'", "17/08/292278994", ui(farEnd::getText));
                assertTrue(tag + ": editable", ui(farEnd::getEditable));

                // a date typed in dd/MM/yyyy applies: the line is made again with it
                ui(() -> {
                    farEnd.setText("16/08/292278994");
                    traverse(farEnd, SWT.TRAVERSE_RETURN);
                    return null;
                });
                waitFor(tag + ": the date typed applies", () -> ui(() -> farEnd.isDisposed()
                        && findById(dialogShell, endId) instanceof Text field && "16/08/292278994".equals(field.getText())));
                Text edited = (Text) ui(() -> findById(dialogShell, endId));

                // the text in the pattern of the catalog is not a date in dd/MM/yyyy: it flashes red
                int alerts = IntervalDialog.alerts();
                ui(() -> {
                    edited.setText("08/17/292278994");
                    traverse(edited, SWT.TRAVERSE_RETURN);
                    return null;
                });
                assertEquals(tag + ": the pattern of the catalog flashes red", alerts + 1, IntervalDialog.alerts());
                assertFalse(tag + ": and applies nothing", ui(edited::isDisposed));
                // Esc puts the date back in dd/MM/yyyy, not in the pattern of the catalog (DV-144)
                ui(() -> {
                    traverse(edited, SWT.TRAVERSE_ESCAPE);
                    return null;
                });
                assertEquals(tag + ": Esc puts the date back in dd/MM/yyyy", "16/08/292278994", ui(edited::getText));

                dialog.button(Messages.getString("IntervalDefinitionDialog.Exit")).click();
                waitFor(tag + ": the dialog closes", () -> ui(() -> findShell(title)) == null);
                assertEquals(tag + ": the end edited, its time kept",
                        List.of(Interval.of(cut, Long.MAX_VALUE - DAY)), ui(() -> state().getIntervals()));
            });
        }
    }

    /** Opens the dialog of the intervals through the menu of the chart, and gives its bot. */
    private SWTBot openIntervalDialog(String title) {
        opened.clear();
        clickButton();
        MenuItem open = item(lastMenu(), "TimeLineGraph.openIntervalsDialogMenu");
        Display.getDefault().asyncExec(() -> open.notifyListeners(SWT.Selection, new Event()));
        return dialog(title);
    }

    /** A body of a leg that may throw. */
    private interface LegBody {
        void run() throws Exception;
    }

    /**
     * Runs {@code body} with the UI in {@code locale} (task T269): the
     * {@code iped-locale} the catalogs of the RCP resolve, which the menus and
     * the dialogs made meanwhile read; then closes the dialog of the intervals
     * left open, puts the language of the UI back and has the chart drawn
     * again in it. The default locale of the JVM does not change: the catalogs
     * of the RCP have no fallback to it.
     */
    private void withUiLocale(Locale locale, LegBody body) throws Exception {
        String previous = System.getProperty(LocaleResolver.LOCALE_SYS_PROP);
        try {
            System.setProperty(LocaleResolver.LOCALE_SYS_PROP, locale.toLanguageTag());
            Messages.reset();
            assertEquals("the language of the UI", locale, Messages.getLocale());
            body.run();
        } finally {
            try {
                closeDialogs();
            } finally {
                if (previous == null) {
                    System.clearProperty(LocaleResolver.LOCALE_SYS_PROP);
                } else {
                    System.setProperty(LocaleResolver.LOCALE_SYS_PROP, previous);
                }
                Messages.reset();
                Messages.getLocale();
                ui(() -> {
                    canvas.invalidate();
                    canvas.redraw();
                    return null;
                });
            }
        }
    }

    // ------------------------------------------------------------------
    // w_ and x_ (task T100)

    /**
     * Task T100 (inventory TL-03): a click on the items axis, or to the left
     * of it, opens the menu of the split — "Do not split chart" and "Split
     * chart by bookmark", the second chosen by default — and each choice
     * counts the chart again: not split, the single series "Items" with the
     * bookmark selected in the tree; split again, its subplot.
     */
    @Test
    public void w_theMenuOfTheItemsAxisSplitsByBookmarkOrNot() throws Exception {
        Set<ItemId> a = makeSubplotBookmarks().get(0);
        Tree tree = bookmarkTree();
        long installs = ui(canvas::installs);
        ResultSet listed = search.getCurrent();
        selectInBookmarkTree(tree, List.of(SUBPLOT_A));
        waitListing(listed);
        waitSubplots(List.of(SUBPLOT_A), installs);
        assertTrue("split by bookmark by default", ui(() -> state().isSplitByBookmark()));

        // the items axis: left of the data area, beside the subplot
        Rectangle area = ui(() -> {
            canvas.render();
            return canvas.subplotAreas().get(0);
        });
        opened.clear();
        clickAt(area.x - TICK_POINTS, area.y + area.height / 2, 1, 0);
        Menu menu = lastMenu();
        assertEquals("the menu of the items axis", List.of("TimeLineGraph.donotBreak", "TimeLineGraph.breakByBookmark"),
                keys(menu));
        assertEquals(List.of(Messages.getString("TimeLineGraph.donotBreak"),
                Messages.getString("TimeLineGraph.breakByBookmark")), ui(() -> texts(menu)));
        assertEquals("split by bookmark chosen", Messages.getString("TimeLineGraph.breakByBookmark"),
                ui(() -> chosen(menu)));

        installs = ui(canvas::installs);
        click(menu, "TimeLineGraph.donotBreak");
        String items = Messages.getString("TimeLineGraph.itemsSeries");
        waitSubplots(List.of(items), installs);
        assertFalse(ui(() -> state().isSplitByBookmark()));
        Counts single = ui(canvas::counts);
        assertNull("the single series names no bookmark", single.bookmark());
        assertEquals("the single series counts the listing (the items of the bookmark)",
                countOfListed(null, single.request()).byEvent(), single.byEvent());

        // to the left of the axis, below the data area: the menu again, "do not split" chosen
        Rectangle plot = ui(canvas::plotArea);
        opened.clear();
        clickAt(2, plot.y + plot.height + 10, 1, 0);
        Menu again = lastMenu();
        assertEquals(Messages.getString("TimeLineGraph.donotBreak"), ui(() -> chosen(again)));
        installs = ui(canvas::installs);
        click(again, "TimeLineGraph.breakByBookmark");
        waitSubplots(List.of(SUBPLOT_A), installs);
        assertTrue(ui(() -> state().isSplitByBookmark()));
        Counts subplot = ui(canvas::counts);
        assertEquals(SUBPLOT_A, subplot.bookmark());
        assertEquals(countOfListed(a, subplot.request()).byEvent(), subplot.byEvent());
        LOGGER.info("T100 menu of the items axis: not split and split again over {} items of {}", subplot.items(),
                SUBPLOT_A);
    }

    /**
     * Task T100 (inventory TL-03, TL-01): the subplots follow the selection
     * of the bookmark tree, one per bookmark selected, in the order of the
     * tree, each counting the items of the listing in its bookmark, with its
     * own range axis named after it and the same height as the others over
     * the date axis they share; the root with a bookmark filters nothing and
     * splits the chart all the same, without a listing; with no bookmark
     * selected, the single series "Items". The event items of a bar of a
     * subplot are those of its bookmark.
     */
    @Test
    public void x_theSubplotsFollowTheBookmarksSelectedInTheTree() throws Exception {
        List<Set<ItemId>> made = makeSubplotBookmarks();
        Set<ItemId> a = made.get(0);
        Set<ItemId> b = made.get(1);
        Tree tree = bookmarkTree();

        // one bookmark: one subplot
        long installs = ui(canvas::installs);
        ResultSet listed = search.getCurrent();
        selectInBookmarkTree(tree, List.of(SUBPLOT_A));
        ResultSet onlyA = waitListing(listed);
        waitSubplots(List.of(SUBPLOT_A), installs);
        assertEquals("the listing is the bookmark", a.size(), onlyA.size());

        // two bookmarks: two subplots, in the order of the tree, each of its own items
        installs = ui(canvas::installs);
        selectInBookmarkTree(tree, List.of(SUBPLOT_B, SUBPLOT_A));
        ResultSet both = waitListing(onlyA);
        waitSubplots(List.of(SUBPLOT_A, SUBPLOT_B), installs);
        Set<ItemId> union = new HashSet<>(a);
        union.addAll(b);
        assertEquals("the listing is the union of the bookmarks", union.size(), both.size());
        List<Counts> subplots = ui(canvas::subplotCounts);
        assertEquals(countOfListed(a, subplots.get(0).request()).byEvent(), subplots.get(0).byEvent());
        assertEquals(countOfListed(b, subplots.get(1).request()).byEvent(), subplots.get(1).byEvent());
        assertEquals(a.size(), subplots.get(0).items());
        assertEquals(b.size(), subplots.get(1).items());
        assertEquals("the legend lists the events of both subplots", TimelineAggregator.legendEvents(subplots),
                ui(() -> part.legend().getItems()));

        // the layout: the same height, the gap of the legacy combined plot, the date axis shared
        Rectangle plot = ui(() -> {
            canvas.render();
            return canvas.plotArea();
        });
        List<Rectangle> areas = ui(canvas::subplotAreas);
        assertEquals(2, areas.size());
        for (Rectangle r : areas) {
            assertEquals("the date axis is shared: the same x", plot.x, r.x);
            assertEquals("and the same width", plot.width, r.width);
        }
        assertTrue("the same height: " + areas, Math.abs(areas.get(0).height - areas.get(1).height) <= 1);
        assertEquals(plot.y, areas.get(0).y);
        assertEquals(plot.y + plot.height, areas.get(1).y + areas.get(1).height);
        int gap = areas.get(1).y - (areas.get(0).y + areas.get(0).height);
        assertTrue("the gap between the subplots: " + gap, gap >= 4 && gap <= 6);
        double[] tops = ui(canvas::subplotYTops);
        for (int k = 0; k < 2; k++) {
            assertEquals("each subplot has its own range axis", Math.max(1.3, highestStack(subplots.get(k)) * 1.1),
                    tops[k], 1e-9);
        }
        List<Bar> bars = ui(canvas::bars);
        for (Bar bar : bars) {
            Rectangle r = areas.get(SUBPLOT_A.equals(bar.bookmark()) ? 0 : 1);
            assertTrue("a bar inside its subplot: " + bar, bar.bounds().y >= r.y - 1
                    && bar.bounds().y + bar.bounds().height <= r.y + r.height + 1);
        }

        // the event items of a bar of subplot B are the items of B in the bar
        long period = subplots.get(1).periodStart(busiestIndex(subplots.get(1)));
        showRange(period - 3 * DAY, period + 4 * DAY);
        Bar barOfB = ui(() -> {
            canvas.render();
            Bar tallest = null;
            for (Bar candidate : canvas.bars()) {
                if (SUBPLOT_B.equals(candidate.bookmark()) && candidate.periodStart() == period
                        && (tallest == null || candidate.bounds().height > tallest.bounds().height)) {
                    tallest = candidate;
                }
            }
            return tallest;
        });
        assertNotNull("a bar of subplot B", barOfB);
        Set<ItemId> inBar = listedItems(TimelineActions.bar(barOfB.periodStart(), barOfB.event()));
        Set<ItemId> expected = new HashSet<>(inBar);
        expected.retainAll(b);
        assertEquals("the bar counts the items of B in it", barOfB.count(), expected.size());
        opened.clear();
        clickAt(barOfB.bounds().x + barOfB.bounds().width / 2, barOfB.bounds().y + barOfB.bounds().height - 1, 1, 0);
        click(lastMenu(), "TimeLineGraph.highlightEventItensOnPeriod");
        waitFor("the shared selection is the highlight of the bar of B", () -> {
            Object selection = ui(() -> application().getContext().get(UiEventTopics.SELECTION_KEY));
            return selection instanceof SelectionContext context
                    && "iped.rcp.specialized.timeline".equals(context.originPartId())
                    && new HashSet<>(context.selectedItems()).equals(expected);
        });
        waitFor("the table highlights the bar", () -> Job.getJobManager()
                .find(ResultsTablePart.SPECIALIZED_SELECTION_FAMILY).length == 0);
        unhighlight();

        // the root with a bookmark: the filter goes (a listing), the chart still splits by the bookmark
        installs = ui(canvas::installs);
        selectInBookmarkTree(tree, List.of(ROOT, SUBPLOT_A));
        ResultSet whole = waitListing(both);
        waitSubplots(List.of(SUBPLOT_A), installs);
        assertTrue("the root filters nothing", whole.size() > union.size());
        Counts overWhole = ui(canvas::counts);
        assertEquals(countOfListed(a, overWhole.request()).byEvent(), overWhole.byEvent());

        // no bookmark selected: the single series "Items", without a listing
        installs = ui(canvas::installs);
        selectInBookmarkTree(tree, List.of(ROOT));
        String items = Messages.getString("TimeLineGraph.itemsSeries");
        waitSubplots(List.of(items), installs);
        assertSame("no listing: the tree filtered nothing", whole, search.getCurrent());
        Counts single = ui(canvas::counts);
        assertNull(single.bookmark());
        assertEquals("the single series counts the listing", countOfListed(null, single.request()).byEvent(),
                single.byEvent());

        // the root with a bookmark again: no listing, the subplot comes all the same
        installs = ui(canvas::installs);
        selectInBookmarkTree(tree, List.of(ROOT, SUBPLOT_A));
        waitSubplots(List.of(SUBPLOT_A), installs);
        assertSame("no listing: the filter did not change", whole, search.getCurrent());
        LOGGER.info("T100 subplots: {} ({} items) and {} ({} items) of the union of {} listed; the root with a"
                + " bookmark split the whole listing without a listing", SUBPLOT_A, a.size(), SUBPLOT_B, b.size(),
                union.size());
    }

    /**
     * Makes the two bookmarks of the split legs on items of the copy with
     * time stamps (task T100): the items of a quiet day of the listing, the
     * first two thirds in {@link #SUBPLOT_A}, the last two thirds in
     * {@link #SUBPLOT_B} (the middle third in both); the bookmark files are
     * snapshot first and put back by {@link #putBack}.
     */
    private List<Set<ItemId>> makeSubplotBookmarks() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        BookmarkService bookmarks = service(BookmarkService.class);
        for (String name : List.of(SUBPLOT_A, SUBPLOT_B)) {
            assumeTrue("the copy has no bookmark " + name, !bookmarks.getBookmarkNames().contains(name));
        }
        long day = quietDay();
        List<ItemId> items = new ArrayList<>(listedItems((p, e) -> p == day));
        assertTrue("a day of at least three items: " + items.size(), items.size() >= 3);
        int third = items.size() / 3;
        List<ItemId> a = items.subList(0, items.size() - third);
        List<ItemId> b = items.subList(third, items.size());
        createdBookmarks.add(SUBPLOT_A);
        bookmarks.addToBookmark(SUBPLOT_A, a);
        createdBookmarks.add(SUBPLOT_B);
        bookmarks.addToBookmark(SUBPLOT_B, b);
        return List.of(new LinkedHashSet<>(a), new LinkedHashSet<>(b));
    }

    /** The bookmark tree, shown in its stack (the chart stays shown in its own). */
    private Tree bookmarkTree() {
        ui(() -> {
            partService().showPart(BOOKMARK_PART_ID, PartState.VISIBLE);
            return null;
        });
        bookmarkTreeTouched = true;
        return (Tree) bot.treeWithId(BookmarkTreePart.TREE_WIDGET_ID).widget;
    }

    /**
     * Selects the nodes of the bookmark tree named {@code names} ({@link #ROOT}
     * for the root), as a click with Ctrl does: the items selected, then one
     * selection event; waits for the nodes first.
     */
    private void selectInBookmarkTree(Tree tree, List<String> names) {
        waitFor("the bookmark tree shows " + names, () -> ui(() -> nodes(tree, names) != null));
        ui(() -> {
            TreeItem[] items = nodes(tree, names);
            tree.setSelection(items);
            Event event = new Event();
            event.item = items[items.length - 1];
            tree.notifyListeners(SWT.Selection, event);
            return null;
        });
    }

    /** UI thread: the items of the nodes {@code names}, the root expanded, or {@code null} while one is missing. */
    private static TreeItem[] nodes(Tree tree, List<String> names) {
        if (tree.isDisposed() || tree.getItemCount() == 0) {
            return null;
        }
        TreeItem root = tree.getItem(0);
        if (!root.getExpanded()) {
            Event event = new Event();
            event.item = root;
            tree.notifyListeners(SWT.Expand, event);
            root.setExpanded(true);
        }
        List<TreeItem> found = new ArrayList<>();
        for (String name : names) {
            TreeItem match = null;
            if (ROOT.equals(name)) {
                match = root;
            } else {
                for (TreeItem child : root.getItems()) {
                    if (name.equals(child.getData())) {
                        match = child;
                    }
                }
            }
            if (match == null) {
                return null;
            }
            found.add(match);
        }
        return found.toArray(TreeItem[]::new);
    }

    /**
     * Waits until the chart counted again after {@code installs} and shows the
     * subplots named {@code labels}, top to bottom (task T100).
     */
    private void waitSubplots(List<String> labels, long installs) {
        waitFor("the chart shows the subplots " + labels, () -> ui(() -> canvas.installs() > installs
                && !canvas.isLoading() && !part.isDirty() && labels.equals(canvas.rangeAxisLabels())));
    }

    /**
     * The counts of the core of the items of the listing in {@code within}
     * ({@code null}: every item), over a base the test makes, independent of
     * the split (task T100).
     */
    private Counts countOfListed(Set<ItemId> within, Request request) {
        CaseSession session = sessions.getSession();
        IPEDMultiSource source = session.getSource();
        ResultSet listing = search.getCurrent();
        List<IItemId> kept = new ArrayList<>();
        for (int i = 0; i < listing.size(); i++) {
            IItemId item = listing.result().getItem(i);
            if (within == null || within.contains(new ItemId(item.getSourceId(), item.getId()))) {
                kept.add(item);
            }
        }
        MultiSearchResult result = new MultiSearchResult(kept.toArray(new IItemId[0]), new float[kept.size()]);
        result.setIPEDSource(source);
        return part.chart().aggregator().count(new Base(new iped.rcp.core.session.SourceSnapshot(session, source),
                result), request, null);
    }

    /** The highest stack of {@code counts}: the most items of a period, every event. */
    private static int highestStack(Counts counts) {
        int highest = 0;
        for (int p = 0; p < counts.periodCount(); p++) {
            int total = 0;
            for (int e = 0; e < counts.events().size(); e++) {
                total += counts.count(p, e);
            }
            highest = Math.max(highest, total);
        }
        return highest;
    }

    /** The period of {@code counts} with the most items after the epoch, or the first. */
    private static int busiestIndex(Counts counts) {
        int best = 0;
        int most = -1;
        for (int p = 0; p < counts.periodCount(); p++) {
            int total = 0;
            for (int e = 0; e < counts.events().size(); e++) {
                total += counts.count(p, e);
            }
            if (total > most && counts.periodStart(p) > 30 * DAY) {
                most = total;
                best = p;
            }
        }
        return best;
    }

    /**
     * Puts the bookmark tree back after a split leg (task T100): the root
     * selected (no bookmark filter, no subplot for the legs and classes after)
     * and the listing it asks ended.
     */
    private void putTheBookmarkTreeBack() {
        if (bookmarkTreeTouched) {
            bookmarkTreeTouched = false;
            Tree tree = (Tree) MainWindow.control(BookmarkTreePart.TREE_WIDGET_ID);
            if (tree != null) {
                selectInBookmarkTree(tree, List.of(ROOT));
            }
            waitFor("the listing of the root of the bookmark tree ends", () -> !hasJob(
                    Messages.getString("SearchBar.Searching")));
        }
    }

    /** Deletes the bookmarks of the split legs (task T100). */
    private void deleteTheCreatedBookmarks() {
        if (!createdBookmarks.isEmpty()) {
            BookmarkService bookmarks = service(BookmarkService.class);
            for (String name : createdBookmarks) {
                if (bookmarks.getBookmarkNames().contains(name)) {
                    bookmarks.deleteBookmark(name);
                }
            }
            createdBookmarks.clear();
        }
    }

    /**
     * Takes every highlight of the results table away with one selection
     * event, which shares the empty selection of the table (the way of
     * {@code ResultsSelectionTest}: SWTBot's unselect costs a message per row).
     */
    private static void unhighlight() {
        Table table = (Table) MainWindow.control(TriageFlowTest.RESULTS_TABLE_ID);
        if (table == null) {
            return;
        }
        ui(() -> {
            if (!table.isDisposed()) {
                table.deselectAll();
                table.notifyListeners(SWT.Selection, new Event());
            }
            return null;
        });
    }

    // ------------------------------------------------------------------
    // helpers: the chart

    private TimelineState state() {
        return part.chart().state();
    }

    /** An item of the listing and the range of its time stamps. */
    private record StampedItem(ItemId item, long[] range) {
    }

    /**
     * An item of the listing with time stamps only long before {@code before}
     * (more than 60 days), with its range; {@code null} when there is none.
     */
    private StampedItem itemBefore(long before) {
        IPEDMultiSource source = sessions.getSession().getSource();
        for (ItemId candidate : listedItems((p, e) -> p < before - 60 * DAY)) {
            int doc = source.getLuceneId(new iped.engine.data.ItemId(candidate.sourceId(), candidate.id()));
            long[] range = TimelineAggregator.timeStampRange(source.getLeafReader(), new int[] { doc });
            if (range != null && range[1] < before) {
                return new StampedItem(candidate, range);
            }
        }
        return null;
    }

    /**
     * An item of the listing with every time stamp in {@code [from, to]}, with
     * its range; {@code null} when there is none.
     */
    private StampedItem itemWithin(long from, long to) {
        IPEDMultiSource source = sessions.getSession().getSource();
        for (ItemId candidate : listedItems((p, e) -> p >= from && p <= to)) {
            int doc = source.getLuceneId(new iped.engine.data.ItemId(candidate.sourceId(), candidate.id()));
            long[] range = TimelineAggregator.timeStampRange(source.getLeafReader(), new int[] { doc });
            if (range != null && range[0] >= from && range[1] <= to) {
                return new StampedItem(candidate, range);
            }
        }
        return null;
    }

    /** Whether a Job named {@code name} is waiting, sleeping or running. */
    private static boolean hasJob(String name) {
        for (Job job : Job.getJobManager().find(null)) {
            if (name.equals(job.getName())) {
                return true;
            }
        }
        return false;
    }

    /** The start of the period of the most items in the visible counts. */
    private long busiestDay() {
        return ui(() -> {
            Counts counts = canvas.counts();
            long best = counts.periodStart(0);
            int most = -1;
            for (int p = 0; p < counts.periodCount(); p++) {
                int total = 0;
                for (int e = 0; e < counts.events().size(); e++) {
                    total += counts.count(p, e);
                }
                // the epoch holds the items without a real date: a busy day after it
                if (total > most && counts.periodStart(p) > 30 * DAY) {
                    most = total;
                    best = counts.periodStart(p);
                }
            }
            return best;
        });
    }

    /** The start of the last period with {@code min} to {@code max} items, else the busiest one. */
    private long dayOf(int min, int max) {
        Long found = ui(() -> {
            Counts counts = canvas.counts();
            for (int p = counts.periodCount() - 1; p >= 0; p--) {
                int total = 0;
                for (int e = 0; e < counts.events().size(); e++) {
                    total += counts.count(p, e);
                }
                if (total >= min && total <= max && counts.periodStart(p) > 30 * DAY) {
                    return counts.periodStart(p);
                }
            }
            return null;
        });
        return found != null ? found : busiestDay();
    }

    /** The start of a period of a few items (for the checks). */
    private long quietDay() {
        return ui(() -> {
            Counts counts = canvas.counts();
            for (int p = counts.periodCount() - 1; p >= 0; p--) {
                int total = 0;
                for (int e = 0; e < counts.events().size(); e++) {
                    total += counts.count(p, e);
                }
                if (total >= 3 && total <= 200 && counts.periodStart(p) > 30 * DAY) {
                    return counts.periodStart(p);
                }
            }
            return counts.periodStart(counts.periodCount() - 1);
        });
    }

    private Bar tallestBar() {
        return ui(() -> {
            canvas.render();
            Bar tallest = null;
            for (Bar bar : canvas.bars()) {
                if (tallest == null || bar.bounds().height > tallest.bounds().height) {
                    tallest = bar;
                }
            }
            return tallest;
        });
    }

    /** Shows {@code [from, to]} (the scale Day) and lays the chart out. */
    private void showRange(long from, long to) {
        ui(() -> {
            state().setVisibleRange(from, to);
            canvas.invalidate();
            canvas.render();
            return null;
        });
    }

    private long[] visible() {
        return ui(() -> state().getVisibleRange());
    }

    /** Waits until no count runs and the chart shows counts of the session. */
    private void settle() {
        waitFor("the chart did not count", () -> ui(() -> {
            if (canvas.isDisposed()) {
                return false;
            }
            if (!canvas.isVisible()) {
                return false;
            }
            Counts counts = canvas.counts();
            return counts != null && !canvas.isLoading() && !part.isDirty()
                    && counts.basis().session() == sessions.getSession();
        }));
    }

    private void waitInstall(long installs) {
        waitFor("the chart did not count again", () -> ui(() -> canvas.installs() > installs && !canvas.isLoading()));
    }

    /** The chart shows the counts of no item: no bar and no text (task T257). */
    private void assertNoItemCounted(String what) {
        ui(() -> {
            Counts counts = canvas.counts();
            assertNotNull(what + ": the chart shows its counts", counts);
            assertEquals(what + ": the items counted", 0, counts.items());
            canvas.render();
            assertTrue(what + ": no bar", canvas.bars().isEmpty());
            assertNull(what + ": no text in place of the chart", canvas.message());
            return null;
        });
    }

    /**
     * The listing after {@code before}, once the results table — hidden behind
     * the tab of the chart, so looked up among the hidden controls — lists it
     * and the chart counted it.
     */
    private ResultSet waitListing(ResultSet before) {
        Table table = (Table) MainWindow.control(TriageFlowTest.RESULTS_TABLE_ID);
        assertNotNull("the results table has its widget id", table);
        waitFor("the listing did not change", () -> {
            ResultSet current = search.getCurrent();
            return current != null && current != before && ui(() -> table.getItemCount() == current.size()
                    && table.getData(SearchBarDriver.COLUMNS_GENERATION_KEY) instanceof Long settled
                    && settled >= current.generation());
        });
        settle();
        return search.getCurrent();
    }

    private List<String> definedTexts() {
        List<String> texts = new ArrayList<>();
        for (DefinedFilter filter : filters.getDefinedFilters(TimelineState.SLOT)) {
            texts.add(filter.label());
        }
        return texts;
    }

    private long engineCount(String queryText) throws Exception {
        CaseSession session = sessions.getSession();
        IPEDMultiSource source = session.getSource();
        return new IPEDSearcher(source, queryText).multiSearch().getLength();
    }

    private long engineCount(Query query) throws Exception {
        CaseSession session = sessions.getSession();
        return new IPEDSearcher(session.getSource(), query).multiSearch().getLength();
    }

    /** The items the table lists with a stamp in a bar {@code bars} takes, independent of the chart. */
    private Set<ItemId> listedItems(TimelineAggregator.Bars bars) {
        CaseSession session = sessions.getSession();
        ResultSet listing = search.getCurrent();
        IPEDMultiSource source = session.getSource();
        Request request = ui(() -> Request.of(state()));
        BitSet docs = part.chart().aggregator().items(
                new Base(new iped.rcp.core.session.SourceSnapshot(session, source), listing.result()), request, bars,
                null);
        Set<ItemId> items = new LinkedHashSet<>();
        for (int i = 0; i < listing.size(); i++) {
            IItemId item = listing.result().getItem(i);
            if (docs.get(source.getLuceneId(item))) {
                items.add(new ItemId(item.getSourceId(), item.getId()));
            }
        }
        return items;
    }

    // ------------------------------------------------------------------
    // helpers: events and menus

    private void clickAt(int x, int y, int button, int stateMask) {
        ui(() -> {
            canvas.notifyListeners(SWT.MouseDown, mouse(button, x, y, stateMask));
            canvas.notifyListeners(SWT.MouseUp, mouse(button, x, y, stateMask));
            return null;
        });
    }

    private void drag(int x0, int y0, int x1, int y1, int stateMask) {
        ui(() -> {
            canvas.notifyListeners(SWT.MouseDown, mouse(1, x0, y0, stateMask));
            for (int step = 1; step <= 4; step++) {
                canvas.notifyListeners(SWT.MouseMove,
                        mouse(0, x0 + (x1 - x0) * step / 4, y0 + (y1 - y0) * step / 4, stateMask | SWT.BUTTON1));
            }
            canvas.notifyListeners(SWT.MouseUp, mouse(1, x1, y1, stateMask | SWT.BUTTON1));
            return null;
        });
    }

    private void wheel(int x, int y, int count, int stateMask) {
        wheelTime += 5_000;
        long time = wheelTime;
        ui(() -> {
            Event event = mouse(0, x, y, stateMask);
            event.count = count;
            event.time = (int) time;
            canvas.notifyListeners(SWT.MouseVerticalWheel, event);
            return null;
        });
    }

    private static Event mouse(int button, int x, int y, int stateMask) {
        Event event = new Event();
        event.button = button;
        event.x = x;
        event.y = y;
        event.stateMask = stateMask;
        return event;
    }

    private static void legendMouse(LegendStrip legend, int type, int button, Rectangle cell, int stateMask) {
        ui(() -> {
            legend.notifyListeners(type, mouse(button, cell.x + cell.width / 2, cell.y + cell.height / 2, stateMask));
            return null;
        });
    }

    private void clickButton() {
        bot.buttonWithId(TimelineCanvas.MENU_BUTTON_ID).click();
    }

    private void shiftClickDivider() {
        Sash sash = (Sash) MainWindow.control(TimelinePart.DIVIDER_ID);
        assertNotNull("the divider of the legend has its widget id", sash);
        ui(() -> {
            sash.notifyListeners(SWT.MouseDown, mouse(1, 2, 2, SWT.SHIFT));
            sash.notifyListeners(SWT.MouseUp, mouse(1, 2, 2, SWT.SHIFT | SWT.BUTTON1));
            return null;
        });
    }

    private static void traverse(Control control, int detail) {
        Event event = new Event();
        event.detail = detail;
        event.doit = true;
        control.notifyListeners(SWT.Traverse, event);
    }

    private Menu lastMenu() {
        waitFor("no menu opened", () -> !opened.isEmpty());
        return opened.get(opened.size() - 1);
    }

    private static List<String> keys(Menu menu) {
        return ui(() -> {
            List<String> keys = new ArrayList<>();
            for (MenuItem item : menu.getItems()) {
                keys.add((String) item.getData(TimelineMenus.KEY));
            }
            return keys;
        });
    }

    private static List<String> texts(Menu menu) {
        List<String> texts = new ArrayList<>();
        for (MenuItem item : menu.getItems()) {
            texts.add(item.getText());
        }
        return texts;
    }

    private static MenuItem item(Menu menu, String key) {
        return ui(() -> {
            for (MenuItem item : menu.getItems()) {
                if (key.equals(item.getData(TimelineMenus.KEY))) {
                    return item;
                }
            }
            throw new AssertionError("no item " + key + " in the menu " + texts(menu));
        });
    }

    private static String chosen(Menu menu) {
        for (MenuItem item : menu.getItems()) {
            if (item.getSelection()) {
                return item.getText();
            }
        }
        return null;
    }

    /** Clicks the item of {@code key} through SWTBot (its action runs before the click returns). */
    private static void click(Menu menu, String key) {
        new SWTBotMenu(item(menu, key)).click();
    }

    private SWTBot dialog(String title) {
        bot.waitUntil(Conditions.waitForShell(
                org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory.withText(title)), TIMEOUT_MS);
        return new SWTBotShell(ui(() -> findShell(title))).bot();
    }

    private static Shell findShell(String title) {
        for (Shell shell : Display.getDefault().getShells()) {
            if (!shell.isDisposed() && title.equals(shell.getText())) {
                return shell;
            }
        }
        return null;
    }

    /** UI thread: the live control with the SWTBot id {@code id} under {@code parent}, or {@code null}. */
    private static Control findById(Composite parent, String id) {
        if (parent.isDisposed()) {
            return null;
        }
        for (Control child : parent.getChildren()) {
            if (!child.isDisposed() && id.equals(child.getData("org.eclipse.swtbot.widget.key"))) {
                return child;
            }
            if (child instanceof Composite composite) {
                Control found = findById(composite, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void closeDialogs() {
        ui(() -> {
            Shell shell = findShell(Messages.getString("IntervalDefinitionDialog.Title"));
            if (shell != null) {
                shell.close();
            }
            return null;
        });
    }

    private static boolean hasEmbedded(Composite parent) {
        for (Control child : parent.getChildren()) {
            // SWT.EMBEDDED shares its bit with SWT.CENTER, the alignment of a button
            if (child instanceof Composite && (child.getStyle() & SWT.EMBEDDED) != 0) {
                return true;
            }
            if (child instanceof Composite composite && hasEmbedded(composite)) {
                return true;
            }
        }
        return false;
    }

    private static boolean dark(RGB rgb) {
        return (rgb.red * 299 + rgb.green * 587 + rgb.blue * 114) / 1000 < 128;
    }

    // ------------------------------------------------------------------
    // helpers: workbench

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private MApplication application() {
        return window.getContext().get(MApplication.class);
    }

    /** Every file and folder under {@code root}, by path, with size and modification time. */
    private static Map<String, String> listing(Path root) throws IOException {
        Map<String, String> entries = new TreeMap<>();
        if (!Files.exists(root)) {
            entries.put(root.toString(), "absent");
            return entries;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                entries.put(path.toString(), attributes.isDirectory() ? "dir"
                        : attributes.size() + " " + attributes.lastModifiedTime().toMillis());
            }
        }
        return entries;
    }

    private void waitFor(String failure, BooleanSupplier condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failure;
            }
        }, TIMEOUT_MS);
    }

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(TimelinePartTest.class).getBundleContext();
        ServiceReference<T> reference = context.getServiceReference(type);
        return reference == null ? null : context.getService(reference);
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
