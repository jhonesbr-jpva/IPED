package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToLongFunction;
import java.util.stream.Stream;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.ImageTransfer;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotLabel;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.image.ImageContentViewer;
import iped.rcp.viewers.image.TiffContentViewer;
import iped.rcp.viewers.office.OfficeContentViewer;
import iped.rcp.viewers.office.OfficeLookupViewer;
import iped.rcp.viewers.office.OfficeMissingViewer;
import iped.rcp.viewers.part.AbstractBridgedViewerPart;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.HitsViewerPart;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pdf.PdfJsContentViewer;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.utils.FileContentSource;

/**
 * SWTBot flow of the SWT viewer pipeline (task T126, which absorbs T092;
 * inventory VW-13, VW-16, VW-25, VW-30): the {@code ViewerLoadCoordinator}
 * resolves the selection in a Job, the preview part loads it with the
 * {@code SwtMultiViewer} in a Job of its own (the SWT image and TIFF viewers of
 * task T132, the HTML, e-mail, chat and audio viewers of tasks T133 to T135 and
 * the pdf.js viewer of task T136, which replaced the transitional legacy fallback, for the other
 * types) and shows only the current input.
 *
 * <ul>
 * <li>heavy content (a large JPEG, a multipage TIFF and a PDF whose pages draw
 * a large JPEG, generated because the reference case has none, plus the
 * heaviest image and PDF of the case) loads while a heartbeat timer shows that
 * the UI thread never went more than one second without processing events
 * (VW-13, SC-004);</li>
 * <li>quick changes of selection never show a superseded item, and the loads
 * of one multi-viewer never overlap;</li>
 * <li>emptying the selection of the results table empties Preview, Text,
 * Metadata, Hex and Hits (VW-16);</li>
 * <li>with the viewer fixed, the selected tab does not change;</li>
 * <li>previous/next hit, the toolbar toggle and the in-viewer search follow
 * the legacy enabling rule, and the search shows "N/M" (VW-25);</li>
 * <li>"copy viewer image" puts an image on the clipboard (VW-25);</li>
 * <li>a theme change re-renders the shown item (VW-30);</li>
 * <li>per-stamp resources are shared and released (the T129 text document);</li>
 * <li>the items of a superseded input are released after the legacy delay;</li>
 * <li>the Preview registers its viewers in the legacy order, with the Office
 * slot last, and elects the legacy viewer for a type of each MIME family (task
 * T095, step 4/4).</li>
 * </ul>
 *
 * <p>
 * Selections are published the way the results table publishes them, into the
 * application context under {@link UiEventTopics#SELECTION_KEY}; the
 * empty-selection flow goes through the results table itself. The test leaves
 * the results and related-items tabs on top and the viewer unfixed.
 */
public class ViewerPipelineTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerPipelineTest.class);

    static final String PREVIEW_PART_ID = "iped.rcp.viewers.part.preview";
    static final String TEXT_PART_ID = "iped.rcp.viewers.part.text";
    static final String METADATA_PART_ID = "iped.rcp.viewers.part.metadata";
    static final String HEX_PART_ID = "iped.rcp.viewers.part.hex";
    static final String HITS_PART_ID = "iped.rcp.viewers.part.hits";
    static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables";

    private static final long LOAD_TIMEOUT_MS = 120_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    /** SC-004: no freeze of the interface longer than one second. */
    private static final long MAX_UI_GAP_MS = 1_000;
    private static final int HEARTBEAT_MS = 50;
    /**
     * How long the heartbeat keeps running after a load is shown: the legacy
     * PDF viewer keeps decoding in threads of its own, and the SWT image viewer
     * paints the large image it was given.
     */
    private static final long SETTLE_MS = 3_000;
    /**
     * HTML items with a content term: the preview renders them and the term
     * fills the Hits part (only content terms become highlight terms).
     */
    private static final String HITS_QUERY = "content:linux AND contentType:html";
    /** A content term no item has: highlight terms with an empty result. */
    private static final String TERM_ONLY_QUERY = "zzrcpviewerprobe";
    private static final String SEARCH_TERM = "the";
    /** Clicks of "copy viewer image" tolerated while the desktop holds the system clipboard. */
    private static final int CLIPBOARD_ATTEMPTS = 3;
    /** Inputs given to the probe multi-viewer, each while the previous one prepares. */
    private static final int PROBE_LOADS = 4;
    /** Duration of a probe prepare. */
    private static final long PROBE_PREPARE_MS = 400;
    /** Largest item the release test copies to a temporary file. */
    private static final long MAX_COPY_BYTES = 10_000_000;

    private final SWTBot bot = MainWindow.bot();
    private final List<Render> renders = new CopyOnWriteArrayList<>();
    private final ViewerLoadCoordinator.RenderListener recorder = (partId, input, viewer,
            current) -> renders.add(new Render(partId, input, viewer, current));
    private MWindow window;
    private ViewerLoadCoordinator coordinator;
    private PreviewViewerPart preview;

    /** One render notification of a viewer part. */
    record Render(String partId, ViewerInput input, ContentViewer viewer, boolean current) {
    }

    @Before
    public void openThePreview() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
        showPart(PREVIEW_PART_ID);
        preview = part(PREVIEW_PART_ID, PreviewViewerPart.class);
        coordinator = UIThreadRunnable.syncExec((Result<ViewerLoadCoordinator>) preview::coordinator);
        assertNotNull("the preview part must have a coordinator", coordinator);
        coordinator.addRenderListener(recorder);
    }

    @After
    public void restoreTheWorkbench() {
        if (coordinator != null) {
            coordinator.removeRenderListener(recorder);
            UIThreadRunnable.syncExec((VoidResult) () -> coordinator.setViewerFixed(false));
        }
        if (window != null) {
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    // ------------------------------------------------------------------
    // VW-13 / SC-004 (absorbs T092): loading never freezes the UI thread

    @Test
    public void heavyContentLoadsWithoutFreezingTheUiThread() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t126-");
        try {
            Path bigJpeg = HeavyContent.jpeg(dir, "big.jpg", 7000, 5000);
            Path pageJpeg = HeavyContent.jpeg(dir, "page.jpg", 4000, 3000);
            Path tiff = HeavyContent.multipageTiff(dir, "pages.tif", 12, 3000, 3000);
            Path pdf = HeavyContent.pdfWithImage(dir, "heavy.pdf", pageJpeg, 4000, 3000, 40);
            List<ItemId> caseItems = new ArrayList<>();
            ItemId largestImage = largest(items("jpeg", "image/jpeg", 500), ViewerPipelineTest::imageArea);
            ItemId longestPdf = largest(items("pdf", "application/pdf", 100), ViewerPipelineTest::pdfPages);
            caseItems.add(largestImage);
            caseItems.add(longestPdf);
            caseItems.removeIf(Objects::isNull);
            showPart(PREVIEW_PART_ID);

            Display display = Display.getDefault();
            UiHeartbeat heartbeat = UiHeartbeat.start(display, HEARTBEAT_MS);
            long worstGap;
            try {
                showContentAndSettle(bigJpeg, "image/jpeg", ImageContentViewer.class);
                showContentAndSettle(tiff, "image/tiff", TiffContentViewer.class);
                showContentAndSettle(pdf, "application/pdf", PdfJsContentViewer.class);
                for (ItemId item : caseItems) {
                    select(item);
                    waitPreviewShows(item);
                    Thread.sleep(SETTLE_MS);
                }
            } finally {
                worstGap = heartbeat.stopMillis();
            }
            LOGGER.info("T126 heartbeat: longest UI thread gap {} ms (timer every {} ms) over {} generated and {} case loads",
                    worstGap, HEARTBEAT_MS, 3, caseItems.size());
            assertTrue("the UI thread went " + worstGap + " ms without processing events while the viewers loaded",
                    worstGap < MAX_UI_GAP_MS);
        } finally {
            // the legacy PDF viewer keeps its file open until cleared
            select(null);
            waitPreviewEmpty();
            deleteTree(dir);
        }
    }

    private void showContentAndSettle(Path file, String mediaType, Class<? extends ContentViewer> viewer)
            throws InterruptedException {
        long stamp = UIThreadRunnable.syncExec((Result<Long>) () -> coordinator
                .showContent(file.getFileName().toString(), new FileContentSource(file.toFile()), mediaType));
        Render render = waitRendered(PREVIEW_PART_ID, stamp);
        assertEquals(file.getFileName() + " must be shown by " + viewer.getSimpleName(), viewer,
                render.viewer().getClass());
        if (render.viewer() instanceof PdfJsContentViewer pdf) {
            assertEquals("the PDF viewer must hold " + file.getFileName(), Long.valueOf(stamp),
                    UIThreadRunnable.syncExec((Result<Long>) () -> pdf.shownInput() == null ? null : pdf.shownInput().stamp()));
        }
        Thread.sleep(SETTLE_MS);
    }

    // ------------------------------------------------------------------
    // quick selection changes

    @Test
    public void quickSelectionChangesNeverShowASupersededItem() throws Exception {
        List<ItemId> items = interleave(items("png", "image/png", 8), items("html", "text/html", 6),
                items("pdf", "application/pdf", 4), items("jpeg", "image/jpeg", 6));
        assumeTrue("the case needs previewable items", items.size() >= 4);
        showPart(PREVIEW_PART_ID);
        renders.clear();

        // a burst: every selection in one UI task, as fast as they can come
        UIThreadRunnable.syncExec((VoidResult) () -> items.forEach(this::setSelection));
        waitPreviewShows(items.get(items.size() - 1));

        // spaced selections, so that some loads finish and others are
        // superseded while the legacy viewers decode
        Random random = new Random(126);
        List<ItemId> spaced = new ArrayList<>(items);
        Collections.shuffle(spaced, random);
        if (spaced.get(spaced.size() - 1).equals(items.get(items.size() - 1))) {
            Collections.swap(spaced, 0, spaced.size() - 1);
        }
        Display display = Display.getDefault();
        for (ItemId item : spaced) {
            display.asyncExec(() -> setSelection(item));
            Thread.sleep(random.nextInt(80));
        }
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // barrier: every queued selection was processed
        });
        ItemId last = spaced.get(spaced.size() - 1);
        waitPreviewShows(last);

        List<Render> previewRenders = renders.stream().filter(r -> PREVIEW_PART_ID.equals(r.partId())).toList();
        assertFalse("the preview rendered nothing", previewRenders.isEmpty());
        for (Render render : previewRenders) {
            assertTrue("the preview showed a superseded input: " + describe(render.input()), render.current());
        }
        Render lastRender = previewRenders.get(previewRenders.size() - 1);
        assertEquals("the preview must end with the last selected item", last, lastRender.input().itemId());
    }

    // ------------------------------------------------------------------
    // VW-16: an empty selection empties the five viewer parts

    @Test
    public void emptyingTheTableSelectionEmptiesTheFiveViewerParts() throws Exception {
        showPart(RESULTS_PART_ID);
        SWTBotTable table = SearchBarDriver.runSearch(bot, HITS_QUERY, SEARCH_TIMEOUT_MS);
        ResultSet result = service(SearchService.class).getCurrent();
        int row = firstRowOfType(result, 500, "text/html", "application/pdf");
        assumeTrue("no HTML or PDF item matches '" + HITS_QUERY + "' in the first rows", row >= 0);
        IItemId engineId = result.result().getItem(row);
        ItemId item = new ItemId(engineId.getSourceId(), engineId.getId());
        table.click(row, Math.min(1, table.columnCount() - 1));
        waitResolved(item);

        showPart(PREVIEW_PART_ID);
        waitPreviewShows(item);
        for (String partId : List.of(TEXT_PART_ID, METADATA_PART_ID, HEX_PART_ID)) {
            showPart(partId);
            waitShows(partId, item);
        }
        showPart(HITS_PART_ID);
        SWTBotTable hits = bot.tableWithId(HitsViewerPart.TABLE_WIDGET_ID);
        waitRows(hits, true);

        // empty the selection of the results table
        showPart(RESULTS_PART_ID);
        table.unselect();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ViewerInput input = UIThreadRunnable.syncExec((Result<ViewerInput>) coordinator::currentInput);
                return input != null && input.isEmpty();
            }

            @Override
            public String getFailureMessage() {
                return "emptying the table selection did not empty the viewer input";
            }
        }, LOAD_TIMEOUT_MS);

        showPart(PREVIEW_PART_ID);
        waitPreviewEmpty();
        for (String partId : List.of(TEXT_PART_ID, METADATA_PART_ID, HEX_PART_ID)) {
            showPart(partId);
            waitShows(partId, null);
        }
        showPart(HITS_PART_ID);
        waitRows(bot.tableWithId(HitsViewerPart.TABLE_WIDGET_ID), false);
    }

    // ------------------------------------------------------------------
    // "fix viewer"

    @Test
    public void fixedViewerKeepsTheSelectedTab() {
        List<ItemId> items = new ArrayList<>();
        items.addAll(items("jpeg", "image/jpeg", 1));
        items.addAll(items("html", "text/html", 1));
        items.addAll(items("pdf", "application/pdf", 1));
        items.addAll(items("plain", "text/plain", 1));
        assumeTrue("the case needs items of several types", items.size() >= 2);
        showPart(PREVIEW_PART_ID);
        bot.toolbarToggleButtonWithId(preview.widgetId(AbstractViewerPart.PIN)).click();
        assertTrue("the pin must fix the viewer", coordinator.isViewerFixed());

        showPart(HEX_PART_ID);
        for (ItemId item : items) {
            select(item);
            waitResolved(item);
            assertEquals("the selected tab changed with the viewer fixed", HEX_PART_ID, selectedTabOf(HEX_PART_ID));
        }

        showPart(PREVIEW_PART_ID);
        assertTrue("the pin must show the fixed state",
                bot.toolbarToggleButtonWithId(preview.widgetId(AbstractViewerPart.PIN)).isChecked());
        bot.toolbarToggleButtonWithId(preview.widgetId(AbstractViewerPart.PIN)).click();
        assertFalse("the pin must release the viewer", coordinator.isViewerFixed());
    }

    // ------------------------------------------------------------------
    // VW-25: legacy enabling rule of the chrome, in-viewer search

    @Test
    public void chromeFollowsTheLegacyRules() throws Exception {
        ItemId jpeg = first(items("jpeg", "image/jpeg", 1));
        ItemId html = first(items("html", "text/html", 1));
        ItemId pdf = first(items("pdf", "application/pdf", 1));
        ItemId plain = first(items("plain", "text/plain", 1));
        assumeTrue("the case needs JPEG, HTML, PDF and plain text items",
                jpeg != null && html != null && pdf != null && plain != null);
        try {
            // query with highlight terms (legacy hasHits)
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, TERM_ONLY_QUERY, SEARCH_TIMEOUT_MS);
            showPart(PREVIEW_PART_ID);
            // image viewer: no hits (-1), own toolbar; HTML: query hits (0), search; PDF: query hits, toolbar
            expectChrome(jpeg, false, true, false, true);
            expectChrome(html, true, false, true, true);
            searchInViewerShowsTheCount();
            expectChrome(pdf, true, true, false, true);
            // a type no preview viewer renders: nothing shown, nothing enabled
            expectChrome(plain, false, false, false, false);

            // no highlight terms: the query hits navigation stays off
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
            showPart(PREVIEW_PART_ID);
            expectChrome(html, false, false, true, true);
            expectChrome(pdf, false, true, false, true);
        } finally {
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        }
    }

    private void expectChrome(ItemId item, boolean hits, boolean toolbar, boolean search, boolean copy) {
        select(item);
        waitPreviewShows(item);
        String prev = preview.widgetId(AbstractViewerPart.PREV_HIT);
        String next = preview.widgetId(AbstractViewerPart.NEXT_HIT);
        String toggle = preview.widgetId(AbstractViewerPart.TOOLBAR);
        String find = preview.widgetId(AbstractViewerPart.SEARCH);
        String copyId = preview.widgetId(AbstractViewerPart.COPY);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return bot.toolbarButtonWithId(prev).isEnabled() == hits
                        && bot.toolbarButtonWithId(next).isEnabled() == hits
                        && bot.toolbarToggleButtonWithId(toggle).isEnabled() == toolbar
                        && bot.toolbarButtonWithId(find).isEnabled() == search
                        && bot.toolbarButtonWithId(copyId).isEnabled() == copy;
            }

            @Override
            public String getFailureMessage() {
                return "chrome of " + describe(currentPreviewInput()) + ": prev/next "
                        + bot.toolbarButtonWithId(prev).isEnabled() + " (expected " + hits + "), toolbar "
                        + bot.toolbarToggleButtonWithId(toggle).isEnabled() + " (" + toolbar + "), search "
                        + bot.toolbarButtonWithId(find).isEnabled() + " (" + search + "), copy "
                        + bot.toolbarButtonWithId(copyId).isEnabled() + " (" + copy + ")";
            }
        }, LOAD_TIMEOUT_MS);
    }

    /**
     * The in-viewer search of the shown HTML item reports "N/M". Every press of
     * the search button turns the hit navigation off until the next load or
     * until the part is shown again (legacy {@code App.java:1146-1162,1172-1173}).
     */
    private void searchInViewerShowsTheCount() throws InterruptedException {
        bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.SEARCH)).click();
        SWTBotText text = bot.textWithId(preview.widgetId(AbstractViewerPart.SEARCH_TEXT));
        SWTBotLabel hits = bot.labelWithId(preview.widgetId(AbstractViewerPart.SEARCH_HITS));
        assertFalse("opening the search turns the hit navigation off",
                bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.PREV_HIT)).isEnabled());
        long deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MS;
        // the web page may still be loading: search again until the viewer answers
        while (!hits.getText().matches("[^/]+/[^/]+")) {
            assertTrue("the in-viewer search never reported N/M", System.currentTimeMillis() < deadline);
            text.setText("");
            text.setText(SEARCH_TERM);
            Thread.sleep(3_000);
        }
        bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.SEARCH)).click();
        String prev = preview.widgetId(AbstractViewerPart.PREV_HIT);
        assertFalse("closing the search keeps the hit navigation off until the next load",
                bot.toolbarButtonWithId(prev).isEnabled());
        showPart(HEX_PART_ID);
        showPart(PREVIEW_PART_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return bot.toolbarButtonWithId(prev).isEnabled();
            }

            @Override
            public String getFailureMessage() {
                return "showing the preview again did not apply the hit navigation rule again";
            }
        }, LOAD_TIMEOUT_MS);
    }

    // ------------------------------------------------------------------
    // the loads of one multi-viewer never overlap

    @Test
    public void aMultiViewerPreparesOneInputAtATime() {
        SlowProbeViewer probe = new SlowProbeViewer();
        AtomicLong currentStamp = new AtomicLong(-1);
        List<Long> shown = new CopyOnWriteArrayList<>();
        AtomicReference<Shell> shell = new AtomicReference<>();
        AtomicReference<SwtMultiViewer> multiViewer = new AtomicReference<>();
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Display display = Display.getDefault();
            Shell probeShell = new Shell(display);
            probeShell.setLayout(new FillLayout());
            SwtMultiViewer viewers = new SwtMultiViewer(probeShell, new ProbeHost(display),
                    new SwtMultiViewer.Owner() {
                        @Override
                        public boolean isCurrent(ViewerInput input) {
                            return input.stamp() == currentStamp.get();
                        }

                        @Override
                        public void shown(ViewerInput input, ContentViewer viewer) {
                            shown.add(input.stamp());
                        }
                    }, SwtMultiViewer.ContentRole.PREVIEW);
            viewers.addViewer(probe);
            shell.set(probeShell);
            multiViewer.set(viewers);
        });
        try {
            for (long stamp = 1; stamp <= PROBE_LOADS; stamp++) {
                long loadStamp = stamp;
                UIThreadRunnable.syncExec((VoidResult) () -> {
                    currentStamp.set(loadStamp);
                    multiViewer.get().load(probeInput(loadStamp));
                });
                // the next input comes while this prepare still runs
                bot.waitUntil(new DefaultCondition() {
                    @Override
                    public boolean test() {
                        return probe.started.contains(loadStamp);
                    }

                    @Override
                    public String getFailureMessage() {
                        return "the probe viewer never started to prepare input " + loadStamp;
                    }
                }, LOAD_TIMEOUT_MS);
            }
            bot.waitUntil(new DefaultCondition() {
                @Override
                public boolean test() {
                    return shown.contains((long) PROBE_LOADS);
                }

                @Override
                public String getFailureMessage() {
                    return "the last input was never shown; shown: " + shown;
                }
            }, LOAD_TIMEOUT_MS);
            assertEquals("two prepare calls of one multi-viewer overlapped", 1, probe.maxActive.get());
            assertEquals("only the last input may be shown", List.of((long) PROBE_LOADS), shown);
            assertEquals("the shown content must be the one its own prepare decoded", PROBE_LOADS, probe.installed);
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                multiViewer.get().dispose();
                shell.get().dispose();
            });
        }
    }

    private static ViewerInput probeInput(long stamp) {
        return new ViewerInput(stamp, null, null, null, new FileContentSource(new File("t126-probe")), //$NON-NLS-1$
                SlowProbeViewer.TYPE, SlowProbeViewer.TYPE, Set.of(), null, null, null, "probe " + stamp); //$NON-NLS-1$
    }

    /**
     * A viewer whose {@code prepare} is slow and does not look at its monitor,
     * like a legacy decoder: a load superseded during it keeps running until it
     * returns.
     */
    private static final class SlowProbeViewer implements ContentViewer {
        static final String TYPE = "application/x-iped-t126-probe"; //$NON-NLS-1$
        final Set<Long> started = ConcurrentHashMap.newKeySet();
        final AtomicInteger active = new AtomicInteger();
        final AtomicInteger maxActive = new AtomicInteger();
        /** Stamp of the content the last prepare decoded. */
        volatile long decoded = -1;
        /** Stamp of the content show installed (UI thread). */
        volatile long installed = -1;

        @Override
        public String id() {
            return "t126-probe"; //$NON-NLS-1$
        }

        @Override
        public boolean supports(String mediaType) {
            return TYPE.equals(mediaType);
        }

        @Override
        public Control createControl(Composite parent, ViewerHost host) {
            return new Composite(parent, SWT.NONE);
        }

        @Override
        public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
            maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            started.add(input.stamp());
            try {
                Thread.sleep(PROBE_PREPARE_MS);
                decoded = input.stamp();
            } finally {
                active.decrementAndGet();
            }
        }

        @Override
        public void show(ViewerInput input) {
            installed = decoded;
        }

        @Override
        public void clear() {
            installed = -1;
        }

        @Override
        public void dispose() {
            // nothing to release
        }
    }

    /** Host of the probe multi-viewer. */
    private record ProbeHost(Display display) implements ViewerHost {
        @Override
        public Display getDisplay() {
            return display;
        }

        @Override
        public <T> T getService(Class<T> type) {
            return null;
        }

        @Override
        public void chromeChanged(ContentViewer viewer) {
            // no chrome
        }
    }

    // ------------------------------------------------------------------
    // the items of a superseded input are released (legacy FileProcessor.disposeItem)

    @Test
    public void supersededItemsAreReleasedAfterTheLegacyDelay() throws Exception {
        // subitems and carved items are read through temporary copies, and so
        // is every item of a disk image; files of a folder source are not
        List<ItemId> candidates = new ArrayList<>(
                filesMatching(new TermQuery(new Term(BasicProps.SUBITEM, Boolean.TRUE.toString())), 20));
        candidates.addAll(filesMatching(new TermQuery(new Term(BasicProps.CARVED, Boolean.TRUE.toString())), 20));
        candidates.addAll(interleave(items("jpeg", "image/jpeg", 10), items("pdf", "application/pdf", 10),
                items("html", "text/html", 10)));
        assumeTrue("the case needs two items", candidates.size() >= 2);
        // the preview stays hidden: no viewer reads the items, only the coordinator holds them
        showPart(RESULTS_PART_ID);
        IItem held = null;
        ItemId heldId = null;
        for (ItemId candidate : candidates) {
            select(candidate);
            waitResolved(candidate);
            IItem item = UIThreadRunnable.syncExec((Result<IItem>) () -> coordinator.currentInput().item());
            Long length = item.getLength();
            if (length == null || length > MAX_COPY_BYTES) {
                continue;
            }
            // what a viewer that needs a file does: a temporary copy owned by the item
            item.getTempFile();
            if (item.hasTmpFile()) {
                held = item;
                heldId = candidate;
                break;
            }
        }
        assumeTrue("no candidate item got a temporary copy (all are files of a folder source)", held != null);

        // a re-render (the theme change) keeps the same item objects: nothing is released
        UIThreadRunnable.syncExec((VoidResult) coordinator::reload);
        Thread.sleep(ViewerLoadCoordinator.ITEM_RELEASE_DELAY_MS + 1_000);
        assertTrue("a re-render must not release the shown item", held.hasTmpFile());

        // another selection supersedes it: its item is released after the legacy delay
        IItem superseded = held;
        ItemId supersededId = heldId;
        ItemId other = candidates.stream().filter(id -> !id.equals(supersededId)).findFirst().orElseThrow();
        select(other);
        waitResolved(other);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return !superseded.hasTmpFile();
            }

            @Override
            public String getFailureMessage() {
                return "the item of the superseded input " + supersededId + " was not released";
            }
        }, LOAD_TIMEOUT_MS);
    }

    // ------------------------------------------------------------------
    // VW-25: copy viewer image

    @Test
    public void copyViewerImagePutsAnImageOnTheClipboard() throws InterruptedException {
        ItemId image = largest(items("jpeg", "image/jpeg", 200), ViewerPipelineTest::imageArea);
        assumeTrue("the case has no JPEG item", image != null);
        showPart(PREVIEW_PART_ID);
        select(image);
        waitPreviewShows(image);
        String saved = UIThreadRunnable
                .syncExec((Result<String>) () -> clipboard(c -> (String) c.getContents(TextTransfer.getInstance())));
        // own the clipboard with a text, so that only the copy can put an image there
        if (!trySetClipboardText("T126")) { //$NON-NLS-1$
            // a session that cannot write the system clipboard (sandboxed or
            // locked desktop): check the image the copy would put there, then
            // skip the clipboard leg
            ImageData snapshot = UIThreadRunnable.syncExec(
                    (Result<ImageData>) () -> preview.multiViewer().currentViewer().snapshot());
            assertNotNull("the viewer gave no image to copy", snapshot);
            assertTrue("the image to copy is empty", snapshot.width > 0 && snapshot.height > 0);
            assumeTrue("the system clipboard is not writable in this session: the viewer image (" + snapshot.width
                    + "x" + snapshot.height + ") was taken, the clipboard leg needs a desktop with clipboard access",
                    false);
        }
        try {
            ImageData copied = null;
            // another process of the desktop may hold the system clipboard for a
            // moment (the copy then logs a warning): click again
            for (int attempt = 0; attempt < CLIPBOARD_ATTEMPTS && copied == null; attempt++) {
                bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.COPY)).click();
                long deadline = System.currentTimeMillis() + 10_000;
                while (copied == null && System.currentTimeMillis() < deadline) {
                    copied = UIThreadRunnable.syncExec((Result<ImageData>) () -> clipboard(
                            c -> (ImageData) c.getContents(ImageTransfer.getInstance())));
                    if (copied == null) {
                        Thread.sleep(250);
                    }
                }
            }
            assertNotNull("copy viewer image put no image on the clipboard", copied);
            assertTrue("the copied image is empty", copied.width > 0 && copied.height > 0);
        } finally {
            if (saved != null) {
                trySetClipboardText(saved);
            }
        }
    }

    /**
     * Puts {@code text} on the clipboard, retrying for a few seconds while
     * another process holds it; {@code false} when it never could.
     */
    private static boolean trySetClipboardText(String text) throws InterruptedException {
        for (int attempt = 0; attempt < CLIPBOARD_ATTEMPTS * 4; attempt++) {
            try {
                UIThreadRunnable.syncExec((VoidResult) () -> clipboard(c -> {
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

    // ------------------------------------------------------------------
    // VW-30: a theme change re-renders

    @Test
    public void themeChangeRerendersTheShownItem() {
        ItemId html = first(items("html", "text/html", 1));
        assumeTrue("the case has no HTML item", html != null);
        showPart(PREVIEW_PART_ID);
        select(html);
        long before = waitPreviewShows(html).stamp();

        // the theme engine broadcasts its change event; re-applying the active
        // theme without persisting it sends the same event as a switch
        boolean applied = UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            IThemeEngine engine = window.getContext().get(IThemeEngine.class);
            ITheme active = engine == null ? null : engine.getActiveTheme();
            if (active == null) {
                return false;
            }
            engine.setTheme(active, false);
            return true;
        });
        if (!applied) {
            service(EventAdmin.class).sendEvent(new Event(ViewerLoadCoordinator.THEME_CHANGED_TOPIC, Map.of()));
        }
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ViewerInput shown = currentPreviewInput();
                return shown != null && html.equals(shown.itemId()) && shown.stamp() > before
                        && coordinator.isCurrent(shown);
            }

            @Override
            public String getFailureMessage() {
                return "the theme change did not re-render " + html + "; the preview shows "
                        + describe(currentPreviewInput());
            }
        }, LOAD_TIMEOUT_MS);
    }

    // ------------------------------------------------------------------
    // per-stamp shared resources (the T129 text document)

    @Test
    public void resourcesAreSharedPerStampAndReleasedAfterIt() throws Exception {
        List<ItemId> items = items("html", "text/html", 2);
        assumeTrue("the case needs two HTML items", items.size() == 2);
        showPart(PREVIEW_PART_ID);
        select(items.get(0));
        ViewerInput input = waitPreviewShows(items.get(0));
        AtomicInteger loads = new AtomicInteger();
        ViewerLoadCoordinator.SharedLoader<Probe> loader = (in, monitor) -> {
            loads.incrementAndGet();
            return new Probe();
        };
        Probe first = coordinator.shared(input, "t126-probe", loader, new NullProgressMonitor());
        Probe second = coordinator.shared(input, "t126-probe", loader, new NullProgressMonitor());
        assertNotNull(first);
        assertSame("one resource per stamp and key", first, second);
        assertEquals(1, loads.get());

        select(items.get(1));
        waitPreviewShows(items.get(1));
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return first.closed;
            }

            @Override
            public String getFailureMessage() {
                return "the resource of a superseded stamp was not released";
            }
        }, LOAD_TIMEOUT_MS);
        assertNull("a superseded input gets no resource",
                coordinator.shared(input, "t126-probe", loader, new NullProgressMonitor()));
    }

    /** Shared resource of the test. */
    private static final class Probe implements AutoCloseable {
        volatile boolean closed;

        @Override
        public void close() {
            closed = true;
        }
    }

    // ------------------------------------------------------------------
    // the final registration of the Preview (task T095, step 4/4)

    /**
     * The Preview registers the SWT viewers in the legacy order
     * ({@code ViewerController.java:105-137}: image, CAD, HTML, e-mail, MSG,
     * chats and previews with links, PDF, TIFF, audio, referenced file and,
     * last, the Office slot, once the lookup of LibreOffice ended: the Office
     * viewer, or the notice of a missing office), and for a type of each MIME
     * family the multi-viewer elects the viewer the legacy multi-viewer elected
     * (the last registered one that supports the type or a parent type): the
     * Office viewer wins over the image viewer for the legacy image types and
     * takes CSV, the CAD viewer takes the DWG types and the referenced file
     * viewer the attachments and the P2P entries.
     */
    @Test
    public void thePreviewRegistersTheViewersInTheLegacyOrder() {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return officeSlot(viewerIds()) != null;
            }

            @Override
            public String getFailureMessage() {
                return "the Preview registered no Office slot: " + viewerIds();
            }
        }, LOAD_TIMEOUT_MS);
        List<String> ids = new ArrayList<>(viewerIds());
        String office = officeSlot(ids);
        // the notice of the extraction, registered only while a first lookup on Windows extracts the office
        ids.remove(OfficeLookupViewer.ID);
        assertEquals("the legacy order of the viewers of the Preview",
                List.of("image", "cad", "html", "email", "msg", "htmllink", "pdf", "tiff", "audio", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
                        "reference", office), //$NON-NLS-1$
                ids);
        boolean withOffice = OfficeContentViewer.ID.equals(office);
        Map<String, String> expected = new java.util.LinkedHashMap<>();
        expected.put("image/jpeg", "image"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("image/png", "image"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("image/vnd.dwg", "cad"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/acad", "cad"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("text/html", "html"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/xhtml+xml", "html"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("message/rfc822", "email"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("message/x-emlx", "email"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/vnd.ms-outlook", "msg"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/x-whatsapp-chat", "htmllink"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/x-preview-with-links", "htmllink"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/pdf", "pdf"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("image/tiff", "tiff"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("audio/mpeg", "audio"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("message/x-whatsapp-attachment", "reference"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/x-emule-known-met-entry", "reference"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/vnd.openxmlformats-officedocument.wordprocessingml.document", office); //$NON-NLS-1$
        expected.put("text/csv", office); //$NON-NLS-1$
        expected.put("image/x-pcx", withOffice ? office : "image"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("image/vnd.dxf", withOffice ? office : "image"); //$NON-NLS-1$ //$NON-NLS-2$
        expected.put("application/x-iped-t095-unknown", null); //$NON-NLS-1$
        List<ContentViewer> viewers = UIThreadRunnable
                .syncExec((Result<List<ContentViewer>>) () -> preview.multiViewer().viewers());
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            ContentViewer elected = null;
            for (ContentViewer viewer : viewers) {
                if (SwtMultiViewer.supports(viewer, entry.getKey())) {
                    elected = viewer;
                }
            }
            assertEquals("the viewer of " + entry.getKey(), entry.getValue(), elected == null ? null : elected.id());
        }
    }

    private List<String> viewerIds() {
        return UIThreadRunnable.syncExec(
                (Result<List<String>>) () -> preview.multiViewer().viewers().stream().map(ContentViewer::id).toList());
    }

    /** The id of the Office slot among {@code ids} (always the last one), or {@code null} before it. */
    private static String officeSlot(List<String> ids) {
        if (ids.isEmpty()) {
            return null;
        }
        String last = ids.get(ids.size() - 1);
        return OfficeContentViewer.ID.equals(last) || OfficeMissingViewer.ID.equals(last) ? last : null;
    }

    // ------------------------------------------------------------------
    // helpers: selection and waits

    /** Publishes a selection like the results table (null: empty selection). Any thread but the UI thread. */
    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> setSelection(item));
    }

    /** UI thread. */
    private void setSelection(ItemId item) {
        SelectionContext selection = item == null ? new SelectionContext(null, List.of(), RESULTS_PART_ID)
                : new SelectionContext(item, List.of(item), RESULTS_PART_ID);
        window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
    }

    private void waitResolved(ItemId item) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ViewerInput input = UIThreadRunnable.syncExec((Result<ViewerInput>) coordinator::currentInput);
                boolean pending = UIThreadRunnable.syncExec((Result<Boolean>) coordinator::isPending);
                return !pending && input != null && item.equals(input.itemId());
            }

            @Override
            public String getFailureMessage() {
                return "the coordinator did not resolve " + item;
            }
        }, LOAD_TIMEOUT_MS);
    }

    private ViewerInput waitPreviewShows(ItemId item) {
        AtomicReference<ViewerInput> shown = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ViewerInput input = currentPreviewInput();
                shown.set(input);
                return input != null && item.equals(input.itemId()) && coordinator.isCurrent(input);
            }

            @Override
            public String getFailureMessage() {
                return "the preview did not show " + item + "; it shows " + describe(shown.get());
            }
        }, LOAD_TIMEOUT_MS);
        return shown.get();
    }

    private void waitPreviewEmpty() {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
                    SwtMultiViewer viewers = preview.multiViewer();
                    ViewerInput shown = viewers.shownInput();
                    return viewers.isBlank() && viewers.currentViewer() == null && shown != null
                            && shown.isEmpty();
                });
            }

            @Override
            public String getFailureMessage() {
                return "the preview still shows " + describe(currentPreviewInput());
            }
        }, LOAD_TIMEOUT_MS);
    }

    private Render waitRendered(String partId, long stamp) {
        AtomicReference<Render> found = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                for (Render render : renders) {
                    if (partId.equals(render.partId()) && render.input().stamp() == stamp && render.current()) {
                        found.set(render);
                        return true;
                    }
                }
                return false;
            }

            @Override
            public String getFailureMessage() {
                return partId + " did not render the input " + stamp;
            }
        }, LOAD_TIMEOUT_MS);
        return found.get();
    }

    /**
     * Waits until viewer part {@code partId} shows {@code item} ({@code null}:
     * nothing): an SWT viewer part (T126 base) through its multi-viewer, a
     * part still bridged through its legacy viewer.
     */
    private void waitShows(String partId, ItemId item) {
        Object object = part(partId, Object.class);
        if (object instanceof AbstractViewerPart swt) {
            bot.waitUntil(new DefaultCondition() {
                @Override
                public boolean test() {
                    ViewerInput shown = UIThreadRunnable
                            .syncExec((Result<ViewerInput>) () -> swt.multiViewer().shownInput());
                    return shown != null && Objects.equals(item, shown.itemId()) && coordinator.isCurrent(shown);
                }

                @Override
                public String getFailureMessage() {
                    return partId + " does not show " + item;
                }
            }, LOAD_TIMEOUT_MS);
        } else {
            waitBridgedShows(partId, item);
        }
    }

    private void waitBridgedShows(String partId, ItemId item) {
        AbstractBridgedViewerPart bridged = part(partId, AbstractBridgedViewerPart.class);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return bridged.hasRendered() && Objects.equals(item, bridged.renderedItemId());
            }

            @Override
            public String getFailureMessage() {
                return partId + " shows " + bridged.renderedItemId() + ", not " + item;
            }
        }, LOAD_TIMEOUT_MS);
    }

    private void waitRows(SWTBotTable table, boolean some) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return some ? table.rowCount() > 0 : table.rowCount() == 0;
            }

            @Override
            public String getFailureMessage() {
                return "the hits list has " + table.rowCount() + " rows";
            }
        }, LOAD_TIMEOUT_MS);
    }

    private ViewerInput currentPreviewInput() {
        return UIThreadRunnable.syncExec((Result<ViewerInput>) () -> preview.multiViewer().shownInput());
    }

    private static String describe(ViewerInput input) {
        return input == null ? "nothing"
                : "input " + input.stamp() + " (" + input.itemId() + ", " + input.viewType() + ", " + input.name()
                        + ")";
    }

    // ------------------------------------------------------------------
    // helpers: parts

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                object.set(UIThreadRunnable.syncExec((Result<Object>) () -> {
                    MPart part = partService().findPart(partId);
                    return part == null ? null : part.getObject();
                }));
                return type.isInstance(object.get());
            }

            @Override
            public String getFailureMessage() {
                return "part " + partId + " was not created as " + type.getSimpleName();
            }
        }, LOAD_TIMEOUT_MS);
        return type.cast(object.get());
    }

    /** Element id of the selected tab of the stack holding {@code partId}. */
    private String selectedTabOf(String partId) {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            MPart part = partService().findPart(partId);
            MElementContainer<MUIElement> stack = part.getParent();
            MUIElement selected = stack == null ? null : stack.getSelectedElement();
            return selected == null ? null : selected.getElementId();
        });
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return UIThreadRunnable.syncExec((Result<MWindow>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) {
                    return w;
                }
            }
            return null;
        });
    }

    // ------------------------------------------------------------------
    // helpers: case items

    /**
     * Items whose content type field has {@code token} and whose media type is
     * {@code mediaType}, in index order, at most {@code max}.
     */
    private static List<ItemId> items(String token, String mediaType, int max) {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        try {
            MultiSearchResult result = new IPEDSearcher(session.getSource(),
                    new TermQuery(new Term(IndexItem.CONTENTTYPE, token))).multiSearch();
            for (int i = 0; i < result.getLength() && found.size() < max; i++) {
                IItemId engineId = result.getItem(i);
                ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
                IItem item = access.resolve(id);
                if (item != null && item.getMediaType() != null && mediaType.equals(item.getMediaType().toString())
                        && !item.isDir()) {
                    found.add(id);
                }
            }
        } catch (IOException e) {
            throw new AssertionError("item search failed: " + e, e);
        }
        return found;
    }

    /** Items that are not folders matching {@code query}, in index order, at most {@code max}. */
    private static List<ItemId> filesMatching(Query query, int max) {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        try {
            MultiSearchResult result = new IPEDSearcher(session.getSource(), query).multiSearch();
            for (int i = 0; i < result.getLength() && found.size() < max; i++) {
                IItemId engineId = result.getItem(i);
                ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
                IItem item = access.resolve(id);
                if (item != null && !item.isDir()) {
                    found.add(id);
                }
            }
        } catch (IOException e) {
            throw new AssertionError("item search failed: " + e, e);
        }
        return found;
    }

    private static ItemId first(List<ItemId> items) {
        return items.isEmpty() ? null : items.get(0);
    }

    private static ItemId largest(List<ItemId> items, ToLongFunction<IItem> size) {
        ItemAccessService access = service(ItemAccessService.class);
        ItemId best = null;
        long bestSize = -1;
        for (ItemId id : items) {
            IItem item = access.resolve(id);
            long value = item == null ? -1 : size.applyAsLong(item);
            if (value > bestSize) {
                bestSize = value;
                best = id;
            }
        }
        return best;
    }

    private static long imageArea(IItem item) {
        return number(item, "image:Width") * number(item, "image:Height"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static long pdfPages(IItem item) {
        return number(item, "pdf:xmpTPg:NPages"); //$NON-NLS-1$
    }

    private static long number(IItem item, String key) {
        String value = item.getMetadata() == null ? null : item.getMetadata().get(key);
        if (value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value.replaceAll("[^0-9]", "")); //$NON-NLS-1$ //$NON-NLS-2$
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** First of the first {@code max} rows of {@code result} holding one of {@code mediaTypes}; -1 for none. */
    private static int firstRowOfType(ResultSet result, int max, String... mediaTypes) {
        ItemAccessService access = service(ItemAccessService.class);
        List<String> types = List.of(mediaTypes);
        for (int row = 0; row < Math.min(max, result.size()); row++) {
            IItemId engineId = result.result().getItem(row);
            IItem item = access.resolve(new ItemId(engineId.getSourceId(), engineId.getId()));
            if (item != null && item.getMediaType() != null && types.contains(item.getMediaType().toString())) {
                return row;
            }
        }
        return -1;
    }

    /** Round-robin of the lists, so that consecutive selections change viewer type. */
    @SafeVarargs
    private static List<ItemId> interleave(List<ItemId>... lists) {
        List<ItemId> mixed = new ArrayList<>();
        int longest = Stream.of(lists).mapToInt(List::size).max().orElse(0);
        for (int i = 0; i < longest; i++) {
            for (List<ItemId> list : lists) {
                if (i < list.size() && !mixed.contains(list.get(i))) {
                    mixed.add(list.get(i));
                }
            }
        }
        return mixed;
    }

    // ------------------------------------------------------------------
    // helpers: misc

    private static <T> T clipboard(java.util.function.Function<Clipboard, T> action) {
        Clipboard clipboard = new Clipboard(Display.getDefault());
        try {
            return action.apply(clipboard);
        } finally {
            clipboard.dispose();
        }
    }

    /** Deletes the generated files, waiting for the legacy viewers to release them. */
    private void deleteTree(Path root) {
        long deadline = System.currentTimeMillis() + 30_000;
        while (Files.exists(root) && System.currentTimeMillis() < deadline) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException e) {
                        // still open: retried below
                    }
                });
            } catch (IOException | RuntimeException e) {
                // changed while walking: retried below
            }
            if (Files.exists(root)) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        if (Files.exists(root)) {
            root.toFile().deleteOnExit();
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ViewerPipelineTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
