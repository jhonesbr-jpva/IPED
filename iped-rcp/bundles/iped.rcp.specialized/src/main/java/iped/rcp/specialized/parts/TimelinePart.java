package iped.rcp.specialized.parts;

import java.util.List;
import java.util.concurrent.CancellationException;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Sash;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineAggregator.Counts;
import iped.rcp.core.timeline.TimelineAggregator.Request;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.core.trees.BookmarkTreeSelectionState;
import iped.rcp.specialized.timeline.LegendStrip;
import iped.rcp.specialized.timeline.TimelineActions;
import iped.rcp.specialized.timeline.TimelineActions.FailurePoint;
import iped.rcp.specialized.timeline.TimelineCanvas;
import iped.rcp.specialized.timeline.TimelineMenus;
import iped.rcp.specialized.timeline.TimelineSession;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * The timeline part (task T036; since task T141 in SWT, FR-031): the time
 * chart ({@link TimelineCanvas}) over the legend ({@link LegendStrip}) in a
 * divided panel of weights 85/15 whose divider, Shift+clicked, puts the
 * legend beside the chart and back (legacy {@code IpedSplitPane},
 * {@code IpedSplitPane.java:16-44}; user decision DS-07(j)). The counts come
 * from the core of task T140 ({@link TimelineAggregator}) in a cancelable
 * Job, only while the part shows — a listing that changes while it is hidden
 * is counted when it shows again, as the legacy chart loads only with its tab
 * visible ({@code IpedChartsPanel.java:579-606,764-787}) — and nothing is
 * written to the case nor to the user's folder (DS-07(g), DV-103). A count
 * that fails leaves the chart without bars and without text, with the error
 * in the log, as the legacy only prints it (task T261); insufficient memory
 * keeps the warning of the catalogs (DV-16).
 *
 * <p>
 * Split by bookmark (task T100; inventory TL-03; the default, as the legacy
 * {@code IpedChartPanel.splitByBookmark}), the chart has one subplot per
 * bookmark selected in the bookmark tree ({@link BookmarkTreeSelectionState}),
 * each counted over the items of the base in that bookmark, as the legacy
 * {@code IpedChartsPanel.createDataSets} ({@code IpedChartsPanel.java:394-418});
 * with no bookmark selected, or not split, the single series "Items". The
 * names are read at each count, as the legacy reads them; a change of the
 * selection that lists the results again is counted with that listing, and
 * one that does not (the root selected with bookmarks, which filters nothing)
 * counts at once.
 *
 * <p>
 * Same class and part id as the bridged chart it replaces
 * ({@code iped.rcp.specialized.part.timeline}), and the same widget id of the
 * host ({@value #HOST_WIDGET_ID}). What the chart keeps for the session lives
 * in the application ({@link TimelineSession}), so a part made again keeps it.
 * The events of the workbench come through the broker
 * ({@link UiEventSubscriptions}, task T195); the shared selection through the
 * context, for the highlights of the table (inventory TL-08).
 */
public class TimelinePart {

    public static final String HOST_WIDGET_ID = "iped.rcp.specialized.timeline.host";

    /** The slot of the filter of the chart (the core's {@link TimelineState#SLOT}). */
    public static final String TIMELINE_FILTER_SLOT = TimelineState.SLOT;

    /** The SWTBot id of the divider between the chart and the legend. */
    public static final String DIVIDER_ID = "iped.rcp.specialized.timeline.divider";

    /** The name of the Job of the counts (the SWTBot harness waits for it). */
    public static final String COUNT_JOB_NAME = "Time chart";

    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** The legend below the chart: 60 points tall when the legacy divider turns (IpedSplitPane). */
    private static final int LEGEND_HEIGHT = 60;

    /** The legend beside the chart: 160 points wide when the legacy divider turns. */
    private static final int LEGEND_WIDTH = 160;

    private static final Logger LOGGER = LoggerFactory.getLogger(TimelinePart.class);

    @Inject
    private SearchService searchService;

    @Inject
    private BookmarkService bookmarkService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private ESelectionService selectionService;

    @Inject
    private MApplication application;

    @Inject
    @Optional
    private FilterStateService filterState;

    @Inject
    private IEventBroker eventBroker;

    /** The bookmarks selected in the bookmark tree (task T100), or {@code null} without the service. */
    @Inject
    @Optional
    private BookmarkTreeSelectionState treeSelection;

    private UiEventSubscriptions subscriptions;
    private Runnable stateUnsubscriber;
    private Runnable treeUnsubscriber;
    private TimelineSession chart;
    private TimelineCanvas canvas;
    private LegendStrip legend;
    private SashForm divided;
    private TimelineActions actions;
    private Job countJob;
    private long requests;
    private boolean dirty = true;
    private SelectionContext lastSelection;
    private Point sashDown;

    @PostConstruct
    public void createComposite(Composite parent) {
        parent.setLayout(new FillLayout());
        Composite host = new Composite(parent, SWT.NONE);
        host.setLayout(new FillLayout());
        host.setData(SWTBOT_KEY, HOST_WIDGET_ID);

        chart = TimelineSession.of(application.getContext(), sessionManager, filterState);
        divided = new SashForm(host, SWT.VERTICAL);
        canvas = new TimelineCanvas(divided, chart);
        legend = new LegendStrip(divided, chart);
        divided.setWeights(new int[] { 85, 15 });
        actions = new TimelineActions(chart, sessionManager, searchService, filterState, bookmarkService,
                selectionService, application.getContext(), parent::getShell);
        TimelineMenus menus = new TimelineMenus(canvas, actions, chart.state());
        canvas.wire(actions, menus, this::refreshChart, this::showTableHighlights);
        legend.setMenus(menus);
        // the dividers appear with the first layout of the panel, after its resize
        divided.addListener(SWT.Resize, event -> divided.getDisplay().asyncExec(this::watchDividers));
        divided.getDisplay().asyncExec(this::watchDividers);

        Display display = parent.getDisplay();
        stateUnsubscriber = chart.state().addListener(() -> display.asyncExec(() -> {
            if (!canvas.isDisposed()) {
                canvas.invalidate();
                legend.redraw();
            }
        }));
        // the chart loads only while it shows (legacy): when it shows again, the counts it missed
        parent.addListener(SWT.Show, event -> display.asyncExec(this::refreshIfDirty));
        canvas.addListener(SWT.Paint, event -> {
            if (dirty) {
                display.asyncExec(this::refreshIfDirty);
            }
        });
        if (treeSelection != null) {
            // T100: the subplots follow the bookmarks selected in the tree; a change that
            // lists again is counted with that listing (RESULTS_CHANGED), as the legacy chart
            // follows the listing the tree asks
            treeUnsubscriber = treeSelection.addListener((names, listing) -> {
                if (!listing && !display.isDisposed()) {
                    display.asyncExec(this::treeSelectionChanged);
                }
            });
        }

        // T195: the topics through the broker first, then the session of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.RESULTS_CHANGED, Long.class, generation -> refreshChart())
                .on(UiEventTopics.CASE_OPENED, Object.class, payload -> caseOpened())
                .on(UiEventTopics.CASE_CLOSED, Object.class, payload -> caseClosed())
                // the theme engine styles the containers, which the chart and the legend paint with
                .onEvent(ViewerLoadCoordinator.THEME_CHANGED_TOPIC, event -> {
                    if (!canvas.isDisposed()) {
                        canvas.invalidate();
                        legend.redraw();
                    }
                });
        if (sessionManager.getSession() != null) {
            caseOpened();
        }
    }

    /** The part goes: no event reaches it any more (task T195); the chart stays in the application. */
    @PreDestroy
    public void dispose() {
        if (subscriptions != null) {
            subscriptions.close();
        }
        if (stateUnsubscriber != null) {
            stateUnsubscriber.run();
        }
        if (treeUnsubscriber != null) {
            treeUnsubscriber.run();
        }
        if (countJob != null) {
            countJob.cancel();
        }
    }

    /**
     * The bookmarks selected in the tree changed without a new listing (task
     * T100): a chart split by bookmark counts its subplots again. UI thread.
     */
    private void treeSelectionChanged() {
        if (canvas != null && !canvas.isDisposed() && chart.state().isSplitByBookmark()) {
            refreshChart();
        }
    }

    /**
     * The bookmarks the chart splits by (task T100): the names selected in the
     * bookmark tree while the chart is split by bookmark, else none (the single
     * series "Items").
     */
    private List<String> splitBookmarks() {
        if (treeSelection == null || !chart.state().isSplitByBookmark()) {
            return List.of();
        }
        return treeSelection.getSelectedNames();
    }

    /**
     * The shared selection: kept for the highlights of the table, which widen
     * the visible range while the chart shows them (inventory TL-08); the
     * chart's own highlights do not move it.
     */
    @Inject
    @Optional
    public void onSelection(@Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext selection) {
        lastSelection = selection;
        if (canvas == null || canvas.isDisposed()) {
            return;
        }
        Display display = canvas.getDisplay();
        if (display.getThread() != Thread.currentThread()) {
            display.asyncExec(this::showTableHighlights);
        } else {
            showTableHighlights();
        }
    }

    private void showTableHighlights() {
        SelectionContext selection = lastSelection;
        if (canvas == null || canvas.isDisposed()) {
            return;
        }
        if (selection == null || !chart.isShowTableHighlights()
                || TimelineActions.ORIGIN.equals(selection.originPartId()) || selection.selectedItems().isEmpty()) {
            // a newer selection that widens nothing: the range of an older one, still being read, is dropped
            actions.cancelRange();
            return;
        }
        actions.rangeOf(selection, canvas.getDisplay(), range -> {
            if (!canvas.isDisposed()) {
                canvas.guaranteeShowRange(range[0], range[1]);
            }
        });
    }

    // ------------------------------------------------------------------
    // the case session

    private void caseOpened() {
        CaseSession session = sessionManager.getSession();
        if (session == null || canvas == null || canvas.isDisposed()) {
            return;
        }
        if (chart.follow(session)) {
            canvas.clearCounts();
            legend.setItems(List.of());
        }
        refreshChart();
    }

    private void caseClosed() {
        if (canvas == null || canvas.isDisposed()) {
            return;
        }
        requests++;
        if (countJob != null) {
            countJob.cancel();
        }
        canvas.clearCounts();
        legend.setItems(List.of());
        dirty = true;
    }

    // ------------------------------------------------------------------
    // the counts

    private void refreshIfDirty() {
        if (dirty && canvas != null && !canvas.isDisposed() && canvas.isVisible()) {
            refreshChart();
        }
    }

    /**
     * Counts the chart again in a Job, the previous count canceled (legacy
     * {@code refreshChart}): while the part shows; else at its next show.
     * UI thread.
     */
    public void refreshChart() {
        if (canvas == null || canvas.isDisposed()) {
            return;
        }
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            caseClosed();
            return;
        }
        if (chart.follow(session)) {
            canvas.clearCounts();
            legend.setItems(List.of());
        }
        if (!canvas.isVisible()) {
            dirty = true;
            return;
        }
        dirty = false;
        long request = ++requests;
        if (countJob != null) {
            countJob.cancel();
        }
        TimelineState state = chart.state();
        Request counted;
        try {
            counted = Request.of(state);
        } catch (IllegalStateException e) {
            // a windowed scale without a visible range: the default scale
            state.setUnit(TimePeriodUnit.DEFAULT);
            counted = Request.of(state);
        }
        Request asked = counted;
        // T100: the names read now, as the legacy reads the selected bookmarks at each refresh
        List<String> split = splitBookmarks();
        canvas.setLoading(true);
        Display display = canvas.getDisplay();
        Job job = new Job(COUNT_JOB_NAME) {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    TimelineActions.failurePoint(FailurePoint.COUNT);
                    Base base = TimelineAggregator.base(sessionManager, searchService, filterState);
                    List<Counts> counts = split.isEmpty()
                            ? List.of(chart.aggregator().count(base, asked, monitor::isCanceled))
                            : chart.aggregator().count(base, asked, split, monitor::isCanceled);
                    display.asyncExec(() -> install(request, counts));
                    return Status.OK_STATUS;
                } catch (CancellationException | SessionClosedException e) {
                    LOGGER.debug("Time chart count canceled: {}", e.getMessage());
                    display.asyncExec(() -> {
                        if (request == requests && !canvas.isDisposed()) {
                            canvas.setLoading(false);
                        }
                    });
                    return Status.CANCEL_STATUS;
                } catch (OutOfMemoryError e) {
                    LOGGER.error("Insufficient memory to count the time chart", e);
                    display.asyncExec(() -> outOfMemory(request));
                    return Status.CANCEL_STATUS;
                } catch (RuntimeException e) {
                    // T261: as the legacy, which only prints it, no text of the exception on screen
                    LOGGER.error("Error counting the time chart", e);
                    display.asyncExec(() -> countFailed(request));
                    return Status.CANCEL_STATUS;
                }
            }
        };
        job.setSystem(true);
        countJob = job;
        job.schedule();
    }

    /** Shows the counts of a count, one per subplot (task T100), unless a newer count was asked. */
    private void install(long request, List<Counts> counts) {
        if (canvas.isDisposed() || request != requests) {
            return;
        }
        if (!counts.get(0).basis().isCurrent(sessionManager)) {
            // a near-live reload replaced the source meanwhile: its listing counts again
            dirty = true;
            refreshIfDirty();
            return;
        }
        canvas.showCounts(counts);
        legend.setItems(TimelineAggregator.legendEvents(counts));
    }

    /**
     * A count that failed (task T261; inventory TL-04): the chart without bars
     * and without text — the legacy prints the failure of its count and draws
     * no chart ({@code IpedChartsPanel.createDataSets}) —, the legend empty;
     * the error is in the log. The next listing counts again.
     */
    private void countFailed(long request) {
        if (canvas.isDisposed() || request != requests) {
            return;
        }
        canvas.clearCounts();
        legend.setItems(List.of());
    }

    /**
     * A count that ran out of memory: the warning of the catalogs in place of
     * the chart and in a dialog, as the legacy warns in a dialog (DV-16).
     */
    private void outOfMemory(long request) {
        if (canvas.isDisposed() || request != requests) {
            return;
        }
        String message = Messages.getString("TimeLineGraph.insufficientMemory");
        canvas.setMessage(message);
        MessageDialog.openError(canvas.getShell(), Messages.getString("TimeLineGraph.errorTitle"), message);
    }

    // ------------------------------------------------------------------
    // the divider of the legend

    /** The dividers of the panel (made again by each layout of a new orientation) toggle with Shift+click. */
    private void watchDividers() {
        if (divided.isDisposed()) {
            return;
        }
        for (Control child : divided.getChildren()) {
            if (child instanceof Sash sash && sash.getData(SWTBOT_KEY) == null) {
                sash.setData(SWTBOT_KEY, DIVIDER_ID);
                sash.addListener(SWT.MouseDown, event -> sashDown = new Point(event.x, event.y));
                sash.addListener(SWT.MouseUp, event -> {
                    Point down = sashDown;
                    sashDown = null;
                    if ((event.stateMask & SWT.SHIFT) != 0 && down != null && Math.abs(event.x - down.x) <= 2
                            && Math.abs(event.y - down.y) <= 2) {
                        toggleLegend();
                    }
                });
            }
        }
    }

    /**
     * Puts the legend beside the chart, or back below it (legacy
     * {@code IpedSplitPane}: 160 points wide beside, 60 points tall below).
     */
    public void toggleLegend() {
        Rectangle size = divided.getClientArea();
        if (divided.getOrientation() == SWT.VERTICAL) {
            divided.setOrientation(SWT.HORIZONTAL);
            divided.setWeights(new int[] { Math.max(1, size.width - LEGEND_WIDTH), LEGEND_WIDTH });
        } else {
            divided.setOrientation(SWT.VERTICAL);
            divided.setWeights(new int[] { Math.max(1, size.height - LEGEND_HEIGHT), LEGEND_HEIGHT });
        }
        divided.layout(true);
        divided.getDisplay().asyncExec(this::watchDividers);
    }

    // ------------------------------------------------------------------
    // probes of the SWTBot harness

    public TimelineCanvas canvas() {
        return canvas;
    }

    public LegendStrip legend() {
        return legend;
    }

    public TimelineSession chart() {
        return chart;
    }

    public TimelineActions actions() {
        return actions;
    }

    /** {@link SWT#VERTICAL} with the legend below the chart, {@link SWT#HORIZONTAL} beside it. */
    public int legendOrientation() {
        return divided.getOrientation();
    }

    /** Whether a change waits for the part to show to be counted. */
    public boolean isDirty() {
        return dirty;
    }
}
