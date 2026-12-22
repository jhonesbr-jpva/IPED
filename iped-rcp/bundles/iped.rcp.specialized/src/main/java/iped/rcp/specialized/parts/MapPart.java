package iped.rcp.specialized.parts;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.geo.GeoIndex;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoLeadInfo;
import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.GeoSelectionRules;
import iped.rcp.core.geo.GeoSelectionRules.TableSelection;
import iped.rcp.core.geo.MapTileSettings;
import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.specialized.map.KmlExportAction;
import iped.rcp.specialized.map.MapBridge;
import iped.rcp.specialized.map.MapPage;
import iped.rcp.specialized.map.MapTileServer;
import iped.rcp.specialized.map.TileSourceDialog;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.ViewerTheme;
import iped.rcp.viewers.web.WebSurface;
import iped.rcp.views.ResultMenu;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * The map part (task T034, FR-012; since task T137 in SWT, FR-031; inventory
 * MP-01 and MP-03..MP-13; user decision DS-06 of 2026-12-08): the Leaflet page
 * of {@code iped-geo} in the SWT {@code Browser} ({@link MapPage}, delivered by
 * {@code setText}), driven by the toolkit-free core of the map
 * ({@code iped.rcp.core.geo}) through the bridge of the page
 * ({@link MapBridge}). Same class and part id as the bridged map it replaces
 * ({@code iped.rcp.specialized.part.map}), and the same widget id of the host
 * ({@value #HOST_WIDGET_ID}); no JavaFX starts.
 *
 * <ul>
 * <li><b>Loading</b> (inventory MP-06, MP-07): nothing loads until the part
 * shows, and a change of results while it is hidden is plotted when it shows,
 * as the legacy map. The first show takes the source of the tiles
 * ({@link MapTileSettings#initialUrl}: the saved one, else the default of the
 * case, else the dialog opens by itself, and no page is mounted behind it, task
 * T270), mounts the page and builds the geo index of the session
 * ({@link GeoIndex}) in a Job; the band on top says
 * "Loading GPS data..." meanwhile, and "No item with GPS data found!" when the
 * active result has none; a click on the band plots the map again.</li>
 * <li><b>Markers</b> (MP-05..MP-07; defects D-1, D-3 and D-5 corrected): once
 * the page loaded, a marker per location of each geo-referenced item of the
 * session ({@link GeoMarkerBatches#createCommands}, only the items the page
 * lacks after a near-live reload), then the geo-referenced items of the active
 * result in the order of the table ({@link GeoSelectionRules#plotted}), with
 * the order label, at each change of results.</li>
 * <li><b>Selection</b> (MP-01, MP-08; defect D-2 corrected): a selection of the
 * table highlights the markers of its geo-referenced items and recenters the
 * map on them, then the lead item gets its trail and feature
 * ({@link GeoLeadInfo}; defect D-9 corrected); a click on a marker, with Shift
 * or Ctrl, and a selection by area or radius select in the table as the Swing
 * map does, published with the origin {@value #ORIGIN} through the selection
 * service and the {@code SELECTION_KEY} of the application, which the results
 * table follows.</li>
 * <li><b>Marking</b> (MP-09; D-1): the popup and Ctrl+click check the item
 * (every marker of it), and a change of the bookmarks updates the icons of the
 * plotted markers whose marking changed.</li>
 * <li><b>Toolbar</b> (MP-10..MP-12): the toolbar of the page (content, not
 * chrome: INT-8 (a)); "Export KML" ({@link KmlExportAction}) and "Change tile
 * server" ({@link TileSourceDialog}) open dialogs of the system. Entering or
 * leaving a source of Google, or a new key, mounts the page again with the
 * markers, the highlight and the lead item (D-4 corrected); between other
 * sources the page changes its layer ({@code setTileServerUrl}), as in the
 * legacy.</li>
 * <li><b>Theme</b> (DS-06(c)): in the dark theme the page gets the
 * {@code applyDarkTheme()} of {@code main.html} once loaded, and a change of
 * theme at runtime the dark or light one; a source of satellite imagery keeps
 * its colors.</li>
 * <li><b>Network</b> (the exception of the map under the dead proxy of task
 * T128 (c), option (c) of the row "T128 (rede do WebView2)" decided by the user
 * on 2026-12-14): the tiles of a template source come through the local tile
 * delivery of the map ({@link MapTileServer}), which fetches in Java only the
 * URLs of the chosen template; the Google mode, whose Maps JavaScript API makes
 * its own requests, reaches the hosts of that API and of its tiles directly,
 * which the bypass list of the dead proxy names
 * ({@code BrowserDataFolder.GOOGLE_MAPS_HOSTS}; task T137 (b), option (b) of
 * the row "T137 (rede do modo Google)" decided by the user on 2026-12-16), and
 * a page whose API does not load logs a WARN.</li>
 * <li><b>Cases</b> (MP-13): a switch of case mounts a new page for the new
 * session; a near-live reload builds the index again, reading only the new
 * items, and creates only their markers; a closed case leaves an empty
 * page.</li>
 * </ul>
 *
 * <p>
 * The events of the workbench come through the broker
 * ({@link UiEventSubscriptions}, task T195); the shared selection through the
 * context. Long work runs in cancelable Jobs; the page gets its commands only
 * by {@code execute}. UI thread.
 */
public class MapPart {

    public static final String HOST_WIDGET_ID = "iped.rcp.specialized.map.host"; //$NON-NLS-1$

    /** The part id ({@code Application.e4xmi}). */
    public static final String PART_ID = "iped.rcp.specialized.part.map"; //$NON-NLS-1$

    /** The origin of the selections of the map, which the results table follows. */
    public static final String ORIGIN = "iped.rcp.specialized.map"; //$NON-NLS-1$

    /** SWTBot ids of the status band and of its text. */
    public static final String BAND_ID = "iped.rcp.specialized.map.band"; //$NON-NLS-1$
    public static final String BAND_TEXT_ID = "iped.rcp.specialized.map.band.text"; //$NON-NLS-1$

    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$

    /** Display data key marking that the tile delivery stops with the display. */
    private static final String TILES_HOOK_KEY = "iped.rcp.specialized.map.tilesStopWithDisplay"; //$NON-NLS-1$

    /** The frames of the Google mode, which the navigation veto lets pass (task T128). */
    private static final Pattern GOOGLE_FRAMES = Pattern.compile("https://([a-z0-9-]+\\.)*google\\.com/.*"); //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(MapPart.class);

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
    private MPart part;

    @Inject
    private IEventBroker eventBroker;

    private final MapPage.GeoResources geo = MapPage.GeoResources.anchored();
    private final MapTileServer tiles = MapTileServer.get();

    private UiEventSubscriptions subscriptions;
    private Composite host;
    private Composite band;
    private Label bandText;
    private ProgressBar bandProgress;
    private WebSurface surface;
    private MapBridge bridge;

    /** The geo index of the session, or {@code null}. */
    private GeoIndex index;
    /** The index whose markers the page created, or {@code null} (none). */
    private GeoIndex pageIndex;
    /** The items plotted now, in the order of the table. */
    private List<GeoItem> plotted = List.of();
    /** The marking each plotted item has on the page, by item. */
    private final Map<ItemId, Boolean> sentChecked = new HashMap<>();
    private TileSource source;
    private boolean sourceResolved;
    /** Whether the source of the first display is being resolved: its dialog may be open, in its own event loop. */
    private boolean resolvingSource;
    private boolean mounted;
    private boolean dirty = true;
    private boolean restoreSelection;
    private long stamp = -1;
    /** The source the last geo index Job read. */
    private SourceSnapshot indexSnapshot;
    private SelectionContext lastSelection;
    private boolean dialogOpen;
    private Job indexJob;
    private Job plotJob;
    private Job leadJob;
    private Job checkJob;
    private long indexRequests;
    private long plotRequests;
    private long leadRequests;
    private long checkRequests;
    private long plots;
    private int mapsApiFailures;
    private int kmlExports;
    private Path lastKml;

    @PostConstruct
    public void createComposite(Composite parent) {
        parent.setLayout(new FillLayout());
        host = new Composite(parent, SWT.NONE);
        host.setData(SWTBOT_KEY, HOST_WIDGET_ID);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        host.setLayout(layout);

        // the status band of the legacy map (AppMapPanel.gpsProgressBar): a click plots again
        band = new Composite(host, SWT.BORDER);
        band.setData(SWTBOT_KEY, BAND_ID);
        GridLayout bandLayout = new GridLayout(2, false);
        bandLayout.marginHeight = 2;
        band.setLayout(bandLayout);
        GridData bandData = new GridData(SWT.FILL, SWT.TOP, true, false);
        bandData.exclude = true;
        band.setLayoutData(bandData);
        band.setVisible(false);
        bandText = new Label(band, SWT.NONE);
        bandText.setData(SWTBOT_KEY, BAND_TEXT_ID);
        bandText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        bandProgress = new ProgressBar(band, SWT.HORIZONTAL | SWT.INDETERMINATE);
        bandProgress.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
        band.addListener(SWT.MouseUp, event -> reloadFromBand());
        bandText.addListener(SWT.MouseUp, event -> reloadFromBand());

        Composite web = new Composite(host, SWT.NONE);
        web.setLayout(new FillLayout());
        web.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        surface = BrowserFactory.create(web, part.getContext());
        if (surface.isDegraded()) {
            surface.setOpenExternally(null);
        } else {
            bridge = new MapBridge(surface.browser(), new PageListener());
        }
        stopTilesWithDisplay(parent.getDisplay());

        // T195: the topics through the broker first, then the session of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.RESULTS_CHANGED, Long.class, generation -> resultsChanged())
                .on(UiEventTopics.CASE_OPENED, Object.class, payload -> caseOpened())
                .on(UiEventTopics.CASE_CLOSED, Object.class, payload -> caseClosed())
                .on(UiEventTopics.CASE_RELOADED, Object.class, payload -> caseReloaded())
                .on(UiEventTopics.BOOKMARKS_CHANGED, Object.class, payload -> bookmarksChanged())
                .onEvent(ViewerLoadCoordinator.THEME_CHANGED_TOPIC, event -> themeChanged());
        Display display = parent.getDisplay();
        // nothing loads until the part shows (legacy MapViewer.redraw)
        parent.addListener(SWT.Show, event -> display.asyncExec(this::showIfVisible));
        display.asyncExec(this::showIfVisible);
    }

    /** The part goes: no event reaches it any more (task T195); its jobs stop and its tiles are no longer served. */
    @PreDestroy
    public void dispose() {
        if (subscriptions != null) {
            subscriptions.close();
        }
        cancelJobs();
        if (stamp >= 0) {
            tiles.retire(stamp);
            stamp = -1;
        }
    }

    /** The shared selection: highlights its geo-referenced items and the lead item, unless the map made it. */
    @Inject
    @Optional
    public void onSelection(@Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext selection) {
        if (host == null || host.isDisposed()) {
            lastSelection = selection;
            return;
        }
        Display display = host.getDisplay();
        if (display.getThread() != Thread.currentThread()) {
            display.asyncExec(() -> selectionChanged(selection));
        } else {
            selectionChanged(selection);
        }
    }

    private void selectionChanged(SelectionContext selection) {
        lastSelection = selection;
        if (host.isDisposed() || selection == null || ORIGIN.equals(selection.originPartId())) {
            return;
        }
        showSelection(selection);
    }

    // ------------------------------------------------------------------
    // showing

    private boolean isShowing() {
        return host != null && !host.isDisposed() && host.isVisible();
    }

    private void showIfVisible() {
        if (!isShowing() || bridge == null || resolvingSource) {
            return;
        }
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        if (!sourceResolved) {
            resolveInitialSource();
            // its dialog ran the events of the workbench: the part, its page and the case are read again
            showIfVisible();
            return;
        }
        if (index != null && index.session() != session) {
            // another case: a new page for it, mounted below
            forgetSession(false);
        }
        if (!mounted) {
            mountPage();
        }
        ensureIndex();
        if (dirty && bridge.isReady()) {
            plot();
        }
    }

    /**
     * The source of the first display (legacy {@code AppMapPanel.updateMap},
     * {@code :232-247}): the saved one, else the default of the case, else the
     * dialog opens by itself; canceled, the map has no tiles. The dialog runs
     * the events of the workbench, and with them other calls of
     * {@link #showIfVisible}, which show nothing meanwhile (task T270: they
     * mounted a page without tiles behind the dialog).
     */
    private void resolveInitialSource() {
        sourceResolved = true;
        resolvingSource = true;
        try {
            String url = MapTileSettings.initialUrl(MapTileSettings.geoConfig());
            if (url == null) {
                url = askSource(null);
            }
            source = url == null || url.isBlank() ? null : new TileSource(url);
        } finally {
            resolvingSource = false;
        }
    }

    /** Mounts a new map page with the source of the moment ({@code setText}). */
    private void mountPage() {
        if (bridge == null || surface.isDegraded()) {
            return;
        }
        TileSource current = source;
        boolean google = current != null && current.isGoogle();
        long previous = stamp;
        stamp = -1;
        URI tileBase = null;
        if (!google) {
            try {
                stamp = tiles.openStamp(current);
                tileBase = tiles.tileBase(stamp);
            } catch (IOException e) {
                LOGGER.warn("The tile delivery of the map could not start: the map shows no tiles", e); //$NON-NLS-1$
            }
        }
        if (previous >= 0) {
            tiles.retire(previous);
        }
        long generation = bridge.newPage();
        String html;
        try {
            html = MapPage.assemble(new MapPage.Options(current, generation, tileBase, MapPart::geoText, geo));
        } catch (RuntimeException e) {
            LOGGER.error("Could not assemble the map page", e); //$NON-NLS-1$
            surface.degrade(e);
            bridge = null;
            return;
        }
        surface.allowNavigation(google ? url -> GOOGLE_FRAMES.matcher(url).matches() : null);
        pageIndex = null;
        plotted = List.of();
        sentChecked.clear();
        restoreSelection = true;
        dirty = true;
        bridge.send(MapPage.stylesCommand(geo));
        mounted = surface.setText(html);
        LOGGER.debug("Map page {} mounted ({} characters, tiles of {})", generation, html.length(), //$NON-NLS-1$
                current == null ? "no source" : current.host()); //$NON-NLS-1$
    }

    /** The page loaded: its theme, then the markers. */
    private void pageReady() {
        if (isDarkTheme()) {
            bridge.send(themeCommand(true));
        }
        dirty = true;
        if (isShowing()) {
            plot();
        }
    }

    // ------------------------------------------------------------------
    // the case session

    private void caseOpened() {
        CaseSession session = sessionManager.getSession();
        if (session != null && index != null && index.session() != session) {
            forgetSession(false);
        }
        dirty = true;
        showIfVisible();
    }

    private void caseClosed() {
        forgetSession(true);
        lastSelection = null;
        hideBand();
    }

    /**
     * Drops what the map holds of a session: the jobs, the index, and the page
     * with its markers. With {@code blank}, an empty page replaces the map
     * page (a closed case: nothing of it stays on the page); without, a new
     * map page follows at once. Never two pages in a row: the navigation veto
     * of the {@code Browser} lets only the first navigation after a
     * {@code setText} pass, so a second {@code setText} before the first
     * navigated would be refused (task T128).
     */
    private void forgetSession(boolean blank) {
        cancelJobs();
        index = null;
        pageIndex = null;
        plotted = List.of();
        sentChecked.clear();
        dirty = true;
        if (blank && mounted && bridge != null && !surface.isDegraded()) {
            bridge.dropPage();
            surface.setText(ViewerTheme.of(host).emptyPage());
        }
        mounted = false;
        if (stamp >= 0) {
            tiles.retire(stamp);
            stamp = -1;
        }
    }

    private void caseReloaded() {
        if (index != null) {
            // a near-live reload: the new source, the items already read kept
            ensureIndex();
        }
    }

    private void resultsChanged() {
        dirty = true;
        if (isShowing() && bridge != null && bridge.isReady()) {
            plot();
        }
    }

    // ------------------------------------------------------------------
    // the geo index and the plotted items

    /** Builds the geo index of the source of the session when there is none or it is no longer current. */
    private void ensureIndex() {
        SourceSnapshot snapshot = SourceSnapshot.current(sessionManager);
        if (snapshot == null || (index != null && index.isCurrent(sessionManager))) {
            return;
        }
        if (indexJob != null && indexJob.getState() != Job.NONE && snapshot.equals(indexSnapshot)) {
            // the index of this source is being built
            return;
        }
        GeoIndex previous = index != null && index.session() == snapshot.session() ? index : null;
        long request = ++indexRequests;
        if (indexJob != null) {
            indexJob.cancel();
        }
        indexSnapshot = snapshot;
        showBand(loadingText(), true);
        Display display = host.getDisplay();
        Job job = new Job("Map geo index") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    GeoIndex built = GeoIndex.build(snapshot, previous, monitor::isCanceled);
                    display.asyncExec(() -> installIndex(request, built));
                    return Status.OK_STATUS;
                } catch (CancellationException | SessionClosedException e) {
                    LOGGER.debug("Geo index of the map canceled: {}", e.getMessage()); //$NON-NLS-1$
                    return Status.CANCEL_STATUS;
                } catch (IOException | RuntimeException e) {
                    LOGGER.error("Could not read the geo-referenced items of the case", e); //$NON-NLS-1$
                    display.asyncExec(() -> {
                        if (request == indexRequests && !host.isDisposed()) {
                            hideBand();
                        }
                    });
                    return Status.CANCEL_STATUS;
                }
            }
        };
        job.setSystem(true);
        indexJob = job;
        job.schedule();
    }

    private void installIndex(long request, GeoIndex built) {
        if (host.isDisposed() || request != indexRequests || !built.isCurrent(sessionManager)) {
            return;
        }
        index = built;
        dirty = true;
        if (isShowing() && bridge != null && bridge.isReady()) {
            plot();
        }
    }

    /**
     * Plots the geo-referenced items of the active result in a Job, the
     * previous plot canceled: the markers the page lacks, then the display in
     * the order of the table (legacy {@code GetResultsJSWorker}).
     */
    private void plot() {
        if (bridge == null || !bridge.isReady()) {
            return;
        }
        if (index == null) {
            ensureIndex();
            return;
        }
        dirty = false;
        GeoIndex idx = index;
        GeoIndex onPage = pageIndex;
        ResultSet result = searchService.getCurrent();
        long generation = bridge.generation();
        long request = ++plotRequests;
        if (plotJob != null) {
            plotJob.cancel();
        }
        showBand(loadingText(), true);
        String description = GeoMarkerBatches.markerDescription();
        Display display = host.getDisplay();
        Job job = new Job("Map markers") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    List<GeoItem> missing = idx.itemsNotIn(onPage);
                    Map<ItemId, Boolean> checked = new HashMap<>();
                    Predicate<GeoItem> isChecked = item -> checked.computeIfAbsent(item.itemId(),
                            id -> bookmarkService.isChecked(id));
                    List<String> commands = new ArrayList<>(GeoMarkerBatches.createCommands(missing, isChecked,
                            description));
                    List<GeoItem> shown = GeoSelectionRules.plotted(result == null ? null : result.result(), idx,
                            monitor::isCanceled);
                    commands.addAll(GeoMarkerBatches.showCommands(shown, isChecked,
                            result == null ? GeoMarkerBatches.tourOrderLabel(null, true)
                                    : GeoMarkerBatches.tourOrderLabel(result.sortField(), result.sortAscending())));
                    Map<ItemId, Boolean> shownChecked = new HashMap<>();
                    for (GeoItem item : shown) {
                        shownChecked.put(item.itemId(), isChecked.test(item));
                    }
                    boolean emptyResult = result == null || result.size() == 0;
                    display.asyncExec(
                            () -> installPlot(request, generation, idx, shown, commands, shownChecked, emptyResult));
                    return Status.OK_STATUS;
                } catch (CancellationException | SessionClosedException e) {
                    LOGGER.debug("Markers of the map canceled: {}", e.getMessage()); //$NON-NLS-1$
                    return Status.CANCEL_STATUS;
                } catch (RuntimeException e) {
                    if (idx.isCurrent(sessionManager)) {
                        LOGGER.error("Could not plot the geo-referenced items of the result", e); //$NON-NLS-1$
                    } else {
                        // the case closed or its source was replaced meanwhile: a cancellation
                        LOGGER.debug("Markers of the map canceled: {}", e.toString()); //$NON-NLS-1$
                    }
                    display.asyncExec(() -> {
                        if (request == plotRequests && !host.isDisposed()) {
                            hideBand();
                        }
                    });
                    return Status.CANCEL_STATUS;
                }
            }
        };
        job.setSystem(true);
        plotJob = job;
        job.schedule();
    }

    private void installPlot(long request, long generation, GeoIndex idx, List<GeoItem> shown, List<String> commands,
            Map<ItemId, Boolean> shownChecked, boolean emptyResult) {
        if (host.isDisposed() || bridge == null || request != plotRequests || generation != bridge.generation()
                || idx != index) {
            return;
        }
        bridge.sendAll(commands);
        pageIndex = idx;
        plotted = List.copyOf(shown);
        sentChecked.clear();
        sentChecked.putAll(shownChecked);
        plots++;
        if (shown.isEmpty()) {
            // legacy KMLResult.NoGPSItem: the active result has no geo-referenced item
            showBand(geoText("KMLResult.NoGPSItem"), false); //$NON-NLS-1$
        } else {
            hideBand();
        }
        if (emptyResult) {
            // an empty result clears the highlight (legacy MapViewer.java:210-212)
            bridge.send(GeoSelectionRules.clearHighlightCommand());
        } else if (restoreSelection && lastSelection != null) {
            // a new page: the highlight and the lead item of the table again
            showSelection(lastSelection);
        }
        restoreSelection = false;
    }

    // ------------------------------------------------------------------
    // selection and lead item

    /** Highlights the geo-referenced items of {@code selection} (none: the highlight stays) and its lead item. */
    private void showSelection(SelectionContext selection) {
        if (bridge == null || !bridge.isReady() || index == null || pageIndex != index) {
            restoreSelection = true;
            return;
        }
        bridge.send(GeoSelectionRules.highlightCommand(GeoSelectionRules.highlighted(selection.selectedItems(), index)));
        lead(selection.activeItem(), true);
    }

    /**
     * Sends the lead item's command ({@link GeoLeadInfo}), read in a Job: with
     * {@code moveLead}, the lead marker too; else only its trail and feature
     * (after a click, the page made the clicked marker its lead).
     */
    private void lead(ItemId item, boolean moveLead) {
        if (item == null || index == null || bridge == null) {
            return;
        }
        GeoIndex idx = index;
        long generation = bridge.generation();
        long request = ++leadRequests;
        if (leadJob != null) {
            leadJob.cancel();
        }
        Display display = host.getDisplay();
        Job job = new Job("Map lead item") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    GeoLeadInfo info = GeoLeadInfo.of(idx.source(), idx, item);
                    String command = moveLead ? info.command() : info.trailAndFeatureCommand();
                    display.asyncExec(() -> {
                        if (!host.isDisposed() && bridge != null && request == leadRequests
                                && generation == bridge.generation() && idx == index) {
                            bridge.send(command);
                        }
                    });
                    return Status.OK_STATUS;
                } catch (SessionClosedException e) {
                    return Status.CANCEL_STATUS;
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Could not read the lead item of the map", e); //$NON-NLS-1$
                    return Status.CANCEL_STATUS;
                }
            }
        };
        job.setSystem(true);
        leadJob = job;
        job.schedule();
    }

    /** Publishes a selection of the map, which the results table follows. */
    private void publish(TableSelection next) {
        SelectionContext context = new SelectionContext(next.active(), next.items(), ORIGIN);
        lastSelection = context;
        selectionService.setSelection(context);
        application.getContext().set(UiEventTopics.SELECTION_KEY, context);
    }

    private boolean isPlotted(ItemId item) {
        for (GeoItem geo : plotted) {
            if (geo.itemId().equals(item)) {
                return true;
            }
        }
        return false;
    }

    private List<ItemId> currentItems() {
        return lastSelection == null ? List.of() : lastSelection.selectedItems();
    }

    // ------------------------------------------------------------------
    // marking

    /** The bookmarks changed: the icons of the plotted markers whose marking changed (MP-09). */
    private void bookmarksChanged() {
        if (bridge == null || !bridge.isReady() || plotted.isEmpty()) {
            return;
        }
        List<GeoItem> shown = plotted;
        Map<ItemId, Boolean> sent = new HashMap<>(sentChecked);
        long generation = bridge.generation();
        long plotsSeen = plots;
        long request = ++checkRequests;
        if (checkJob != null) {
            checkJob.cancel();
        }
        Display display = host.getDisplay();
        Job job = new Job("Map marking") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    List<GeoItem> checked = new ArrayList<>();
                    List<GeoItem> unchecked = new ArrayList<>();
                    for (GeoItem item : shown) {
                        if (monitor.isCanceled()) {
                            return Status.CANCEL_STATUS;
                        }
                        boolean now = bookmarkService.isChecked(item.itemId());
                        if (!Objects.equals(sent.get(item.itemId()), now)) {
                            (now ? checked : unchecked).add(item);
                        }
                    }
                    String command = GeoSelectionRules.checkCommand(checked, unchecked);
                    display.asyncExec(() -> {
                        if (host.isDisposed() || bridge == null || request != checkRequests
                                || generation != bridge.generation() || plotsSeen != plots) {
                            return;
                        }
                        bridge.send(command);
                        checked.forEach(item -> sentChecked.put(item.itemId(), true));
                        unchecked.forEach(item -> sentChecked.put(item.itemId(), false));
                    });
                    return Status.OK_STATUS;
                } catch (RuntimeException e) {
                    if (sessionManager.getSession() != null) {
                        LOGGER.warn("Could not read the marking of the map items", e); //$NON-NLS-1$
                    } else {
                        LOGGER.debug("Marking of the map canceled: {}", e.toString()); //$NON-NLS-1$
                    }
                    return Status.CANCEL_STATUS;
                }
            }
        };
        job.setSystem(true);
        checkJob = job;
        job.schedule();
    }

    // ------------------------------------------------------------------
    // theme

    /** The theme of the web container of the map, which the theme engine styles as the viewers' ones. */
    private boolean isDarkTheme() {
        return ViewerTheme.of(surface.control()).isDark();
    }

    /** {@code window.__ipedMapTheme(dark, satellite)} of the page ({@code ipedmappage.js}). */
    private String themeCommand(boolean dark) {
        boolean satellite = source != null && source.isSatelliteImagery();
        return "if(window.__ipedMapTheme){window.__ipedMapTheme(" + dark + "," + satellite + ");}"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private void themeChanged() {
        if (host == null || host.isDisposed() || bridge == null || !bridge.isReady()) {
            return;
        }
        // the theme engine restyles the part: read it after the event
        host.getDisplay().asyncExec(() -> {
            if (!host.isDisposed() && bridge != null && bridge.isReady()) {
                bridge.send(themeCommand(isDarkTheme()));
            }
        });
    }

    // ------------------------------------------------------------------
    // source of the tiles

    /** Opens the dialog of the sources on {@code current}; the URL chosen, or {@code null}. */
    private String askSource(String current) {
        TileSourceDialog dialog = new TileSourceDialog(host.getShell(), MapTileSettings.geoConfig(), current);
        if (dialog.open() != Window.OK) {
            return null;
        }
        String url = dialog.url();
        return url == null || url.isBlank() ? null : url;
    }

    /** "Change tile server" of the toolbar (legacy {@code AppMapPanel.changeTileServer}). */
    private void changeTileServer() {
        if (dialogOpen) {
            return;
        }
        dialogOpen = true;
        try {
            String url = askSource(source == null ? null : source.url());
            if (url != null) {
                applySource(new TileSource(url));
            }
        } finally {
            dialogOpen = false;
        }
    }

    /**
     * Shows the tiles of {@code next}: entering or leaving a source of Google,
     * or another key, mounts the page again with the markers, the highlight
     * and the lead item (defect D-4 corrected); between other sources the page
     * changes its layer, and the tile delivery serves the new source only.
     * Public for the SWTBot harness.
     */
    public void applySource(TileSource next) {
        TileSource previous = source;
        source = next;
        sourceResolved = true;
        if (!mounted || bridge == null) {
            showIfVisible();
            return;
        }
        boolean wasGoogle = previous != null && previous.isGoogle();
        boolean remount = wasGoogle != next.isGoogle()
                || (next.isGoogle() && !Objects.equals(previous == null ? null : previous.googleKey(), next.googleKey()));
        if (remount) {
            mountPage();
            return;
        }
        if (stamp >= 0) {
            tiles.allow(stamp, next);
        }
        bridge.send("setTileServerUrl(" + GeoMarkerBatches.json(next.url()) + ");"); //$NON-NLS-1$ //$NON-NLS-2$
        if (isDarkTheme()) {
            bridge.send(themeCommand(true));
        }
    }

    // ------------------------------------------------------------------
    // KML

    private void exportKml() {
        ResultSet result = searchService.getCurrent();
        Set<ItemId> selected = new HashSet<>(currentItems());
        KmlExportAction.Input input = new KmlExportAction.Input(result, index, ResultMenu.visibleFields(sessionManager),
                selected);
        KmlExportAction.run(host.getShell(), input, bookmarkService, file -> {
            kmlExports++;
            lastKml = file;
        });
    }

    // ------------------------------------------------------------------
    // the status band

    private void showBand(String text, boolean loading) {
        if (band.isDisposed()) {
            return;
        }
        bandText.setText(text);
        bandProgress.setVisible(loading);
        ((GridData) bandProgress.getLayoutData()).exclude = !loading;
        ((GridData) band.getLayoutData()).exclude = false;
        band.setVisible(true);
        host.layout(true, true);
    }

    private void hideBand() {
        if (band.isDisposed() || !band.getVisible()) {
            return;
        }
        ((GridData) band.getLayoutData()).exclude = true;
        band.setVisible(false);
        host.layout(true, true);
    }

    /** A click on the band plots the map again (legacy {@code AppMapPanel} mouse listener). */
    private void reloadFromBand() {
        dirty = true;
        showIfVisible();
        if (bridge != null && bridge.isReady()) {
            plot();
        }
    }

    private static String loadingText() {
        return geoText("KMLResult.LoadingGPSData") + "..."; //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static String geoText(String key) {
        return Messages.getString(GeoMarkerBatches.GEO_BUNDLE, key);
    }

    // ------------------------------------------------------------------
    // misc

    private void cancelJobs() {
        indexRequests++;
        plotRequests++;
        leadRequests++;
        checkRequests++;
        for (Job job : new Job[] { indexJob, plotJob, leadJob, checkJob }) {
            if (job != null) {
                job.cancel();
            }
        }
    }

    /** Stops the tile delivery when {@code display} is disposed (the end of the workbench). */
    private static void stopTilesWithDisplay(Display display) {
        if (display.getData(TILES_HOOK_KEY) != null) {
            return;
        }
        display.setData(TILES_HOOK_KEY, Boolean.TRUE);
        display.disposeExec(() -> MapTileServer.get().stop());
    }

    /** What the page asks (UI thread, outside the call of the page). */
    private final class PageListener implements MapBridge.Listener {

        @Override
        public void ready() {
            pageReady();
        }

        @Override
        public void markerClicked(String markerId, int button, boolean shift, boolean ctrl) {
            ItemId clicked = GeoMarkerBatches.itemOf(markerId);
            if (clicked == null || index == null || !isPlotted(clicked)) {
                return;
            }
            // legacy AppMapMarkerEventListener.onClicked: the table selection, then the
            // trail and the feature of its lead item; the page made the marker its lead
            TableSelection next = GeoSelectionRules.afterMarkerClick(currentItems(), clicked, shift, ctrl);
            ItemId lead = lastSelection == null ? null : lastSelection.activeItem();
            if (next != null) {
                publish(next);
                lead = next.active();
            }
            lead(lead, false);
        }

        @Override
        public void markerChecked(String markerId, boolean checked) {
            ItemId item = GeoMarkerBatches.itemOf(markerId);
            if (item == null || index == null || !isPlotted(item)) {
                return;
            }
            bookmarkService.setChecked(item, checked);
            GeoItem geoItem = index.get(item);
            if (geoItem != null) {
                // every marker of the item (D-1)
                bridge.send(checked ? GeoSelectionRules.checkCommand(List.of(geoItem), null)
                        : GeoSelectionRules.checkCommand(null, List.of(geoItem)));
                sentChecked.put(item, checked);
            }
        }

        @Override
        public void markersPicked(List<String> markerIds) {
            if (index == null) {
                return;
            }
            Set<ItemId> picked = new LinkedHashSet<>();
            for (String markerId : markerIds) {
                ItemId item = GeoMarkerBatches.itemOf(markerId);
                if (item != null) {
                    picked.add(item);
                }
            }
            TableSelection next = GeoSelectionRules.afterAreaPick(currentItems(),
                    lastSelection == null ? null : lastSelection.activeItem(), picked, plotted);
            publish(next);
            // legacy: the table selection changed, so the map highlights it and its lead item
            SelectionContext context = lastSelection;
            showSelection(context);
        }

        @Override
        public void exportKml() {
            MapPart.this.exportKml();
        }

        @Override
        public void changeTileServer() {
            MapPart.this.changeTileServer();
        }

        @Override
        public void mapsApiFailed(long page) {
            mapsApiFailures++;
            // the hosts of Google Maps go direct, outside any proxy (the bypass list of the dead proxy, task
            // T137 (b); DV-136): a network reached only through a proxy is a cause as well
            LOGGER.warn("The Maps JavaScript API did not load in the map page {} (a source of Google Maps), so the map " //$NON-NLS-1$
                    + "shows no tiles of Google: the web engine reaches maps.googleapis.com directly, never through a " //$NON-NLS-1$
                    + "proxy, and no network, a firewall or a network reached only through a proxy keeps it from loading", //$NON-NLS-1$
                    page);
        }
    }

    // ------------------------------------------------------------------
    // probes of the SWTBot harness

    /** The web control of the map. */
    public WebSurface surface() {
        return surface;
    }

    /** The bridge of the page, or {@code null} when the map is degraded. */
    public MapBridge bridge() {
        return bridge;
    }

    /** The geo index of the session, or {@code null}. */
    public GeoIndex index() {
        return index;
    }

    /** The items plotted now, in the order of the table. */
    public List<GeoItem> plotted() {
        return plotted;
    }

    /** Plots installed so far. */
    public long plots() {
        return plots;
    }

    /** The source of the tiles, or {@code null}. */
    public TileSource source() {
        return source;
    }

    /** The tile stamp of the page, or -1. */
    public long tileStamp() {
        return stamp;
    }

    /** Whether a Job of the map runs. */
    public boolean isBusy() {
        for (Job job : new Job[] { indexJob, plotJob, leadJob, checkJob }) {
            if (job != null && job.getState() != Job.NONE) {
                return true;
            }
        }
        return false;
    }

    /** KML files written so far, and the last one. */
    public int kmlExports() {
        return kmlExports;
    }

    /** Map pages whose Maps JavaScript API did not load so far (task T137 (b); probe of the SWTBot harness). */
    public int mapsApiFailures() {
        return mapsApiFailures;
    }

    public Path lastKml() {
        return lastKml;
    }

    /** The last shared selection the map took (its own ones included). */
    public SelectionContext lastSelection() {
        return lastSelection;
    }

    /**
     * Drops the page, the index and the markers of the session and shows the
     * map again from the source of the case (SWTBot harness: puts back the map
     * a test changed).
     */
    public void reloadForTest() {
        forgetSession(false);
        showIfVisible();
    }

    /**
     * {@link #reloadForTest()} with {@code tiles} as the source of the tiles
     * (SWTBot harness: puts back the source a test changed, with one new page).
     */
    public void restoreForTest(TileSource tiles) {
        source = tiles;
        sourceResolved = true;
        reloadForTest();
    }

    /**
     * Installs {@code synthetic} as the geo index of the session and plots it
     * (SWTBot harness: the case copy has no geo-referenced item, so the test
     * gives items of it locations of its own). The page is mounted again, so
     * it holds only these markers.
     */
    public void installIndexForTest(GeoIndex synthetic) {
        cancelJobs();
        index = synthetic;
        indexSnapshot = synthetic.snapshot();
        if (bridge != null) {
            mountPage();
        }
    }
}
