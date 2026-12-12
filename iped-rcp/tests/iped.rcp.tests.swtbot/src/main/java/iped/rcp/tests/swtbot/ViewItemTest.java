package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.data.Item;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.task.index.IndexItem;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.items.ItemAccessService.ViewerItems;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.image.FaceOverlay;
import iped.rcp.viewers.part.LegacyPreviewFallbackViewer;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * SWTBot flow of what the preview renders (task T094, inventory VW-11 and
 * VW-12; FR-011), through the real {@code ViewerLoadCoordinator} and preview
 * part.
 *
 * <ul>
 * <li>an item with a preview of the processing ({@code hasPreview}): the
 * preview renders a second item over that preview — the content of the legacy
 * {@code IndexItem.getItem(doc, case, true)} (SHA-256) — typed by the
 * detection of the core ({@code ItemAccessService.viewType}, compared with the
 * legacy {@code new Tika().detect} by {@code ViewItemParityTest}), while the
 * input keeps the item itself and its media type for Text, Hex and Metadata;
 * up to {@value #MAX_PREVIEW_TYPES} media types, HTML previews first, with
 * screenshots of the preview and of the window in
 * {@code target/screenshots-t094};</li>
 * <li>an item without a preview renders itself, typed by its media type;</li>
 * <li>setting a similar faces filter resolves the shown item again with the
 * reference of the filter (its matching faces join the highlight terms),
 * clearing it resolves it again without, and a change of another filter does
 * not reload the viewers. The reference copy of the case has no face data, so
 * the reference is a synthetic item and no face is highlighted; the terms and
 * the rectangles of matching faces are covered without a case by
 * {@code SimilarFaceTermsTest}.</li>
 * </ul>
 * The test leaves no filter set, the preview empty and the results and
 * related-items tabs on top.
 */
public class ViewItemTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewItemTest.class);

    static final String PREVIEW_PART_ID = "iped.rcp.viewers.part.preview";
    static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables";

    private static final long LOAD_TIMEOUT_MS = 120_000;
    /** Media types of items with a preview shown by the preview flow. */
    private static final int MAX_PREVIEW_TYPES = 3;
    /** Items with a preview read to choose the media types. */
    private static final int MAX_PREVIEW_CANDIDATES = 400;
    /** Time the embedded legacy viewers get to paint before a screenshot. */
    private static final long PAINT_MS = 3_000;
    /** Time without a new input that shows a filter change did not reload the viewers. */
    private static final long QUIET_MS = 2_000;
    private static final String PROBE_SLOT = "t094.probe";

    private final SWTBot bot = MainWindow.bot();
    private final List<Long> renderedStamps = new CopyOnWriteArrayList<>();
    private final ViewerLoadCoordinator.RenderListener recorder = (partId, input, viewer, current) -> {
        if (PREVIEW_PART_ID.equals(partId) && current) {
            renderedStamps.add(input.stamp());
        }
    };
    private MWindow window;
    private ViewerLoadCoordinator coordinator;
    private PreviewViewerPart preview;
    private FilterStateService filterState;
    private Set<String> attributeNames;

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
        filterState = service(FilterStateService.class);
        synchronized (Item.getAllExtraAttributes()) {
            attributeNames = new HashSet<>(Item.getAllExtraAttributes());
        }
        LegacyPreviewFallbackViewer fallback = fallback();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return fallback.isReady();
            }

            @Override
            public String getFailureMessage() {
                return "the legacy preview viewers were not initialized";
            }
        }, LOAD_TIMEOUT_MS);
    }

    @After
    public void restoreTheWorkbench() {
        if (filterState != null) {
            filterState.clear(FilterStateService.SIMILAR_FACES);
            filterState.clear(PROBE_SLOT);
        }
        if (attributeNames != null) {
            // the synthetic reference recorded the face attribute names in the engine set
            for (String name : List.of(SimilarFacesSearch.FACE_FEATURES, SimilarFacesSearch.FACE_LOCATIONS)) {
                if (!attributeNames.contains(name)) {
                    Item.getAllExtraAttributes().remove(name);
                }
            }
        }
        if (coordinator != null) {
            coordinator.removeRenderListener(recorder);
        }
        if (window != null) {
            select(null);
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    // ------------------------------------------------------------------
    // VW-11: the preview of the processing

    @Test
    public void thePreviewRendersTheProcessingPreviewOfTheItem() throws Exception {
        List<ItemId> items = previewItems();
        assumeTrue("the case has no item with a preview of the processing", !items.isEmpty());
        ItemAccessService access = service(ItemAccessService.class);
        int shot = 0;
        for (ItemId id : items) {
            ViewerItems expected = access.resolveForViewers(id);
            String expectedType;
            String expectedHash;
            try {
                assertTrue(id + " must render a view", expected.hasView());
                expectedType = ItemAccessService.viewType(expected);
                expectedHash = legacyViewHash(id);
            } finally {
                expected.item().dispose();
                expected.viewItem().dispose();
            }

            select(id);
            ViewerInput input = waitPreviewShows(id);
            IItem item = input.item();
            assertNotSame("the preview must render the preview of " + id + ", not the item", item, input.viewItem());
            assertSame("the preview renders the view item", input.viewItem(), input.stream());
            assertTrue(id + " has a preview", item.hasPreview() || item.getViewFile() != null);
            assertEquals("media type for Text, Hex and Metadata", String.valueOf(item.getMediaType()),
                    String.valueOf(input.mediaType()));
            assertEquals("type of the preview of " + id, expectedType, input.viewType());
            assertEquals("content of the preview of " + id, expectedHash, sha256(input.stream()));
            ContentViewer viewer = UIThreadRunnable
                    .syncExec((Result<ContentViewer>) () -> preview.multiViewer().currentViewer());
            if (input.viewType() != null && input.viewType().contains("html")) {
                assertNotNull("no viewer shows the HTML preview of " + id, viewer);
            }
            LOGGER.info("T094 preview of {} ({}): {} shown by {}", id, input.mediaType(), input.viewType(),
                    viewer == null ? "nothing" : viewer.getClass().getSimpleName());
            Thread.sleep(PAINT_MS);
            screenshot("preview-" + (++shot) + "-" + fileName(input.mediaType()));
        }
    }

    @Test
    public void anItemWithoutPreviewRendersItself() {
        ItemId id = itemWithoutPreview();
        assumeTrue("the case has no item without a preview", id != null);
        select(id);
        ViewerInput input = waitPreviewShows(id);
        assertSame("an item without a preview renders itself", input.item(), input.viewItem());
        assertSame(input.item(), input.stream());
        assertEquals("the preview type is the media type", input.mediaType(), input.viewType());
    }

    // ------------------------------------------------------------------
    // VW-12: the faces of a similar faces search

    @Test
    public void theSimilarFacesFilterResolvesTheShownItemAgain() throws Exception {
        ItemId id = itemWithoutPreview();
        assumeTrue("the case has no item to show", id != null);
        select(id);
        ViewerInput before = waitPreviewShows(id);
        assertNull("no similar faces filter yet", coordinator.facesReference());
        IPEDMultiSource source = service(ICaseSessionManager.class).getSession().getSource();
        Set<String> queryTerms = service(SearchService.class).getHighlightTerms();

        // a similar faces search (SimilarityActions.searchSimilarFaces without the refresh)
        Item reference = syntheticFace();
        filterState.setResultSetFilter(FilterStateService.SIMILAR_FACES,
                SimilarityFilters.similarFaces(source, reference), "T094 probe");
        ViewerInput withFaces = waitPreviewShowsNewerThan(id, before.stamp());
        assertSame("the resolution uses the reference of the filter", reference, coordinator.facesReference());
        Set<String> expected = new HashSet<>(queryTerms);
        expected.addAll(FaceOverlay.similarFaceTerms(reference, withFaces.item()));
        assertEquals("highlight terms with the faces of the filter", expected, withFaces.highlightTerms());

        // another filter does not reload the viewers
        long stamp = coordinator.currentStamp();
        filterState.setResultSetFilter(PROBE_SLOT, SimilarityFilters.duplicates(source), "T094 probe");
        filterState.clear(PROBE_SLOT);
        Thread.sleep(QUIET_MS);
        assertEquals("a filter other than the similar faces reloaded the viewers", stamp, coordinator.currentStamp());

        // clearing the filter resolves the item again, without faces
        filterState.clear(FilterStateService.SIMILAR_FACES);
        ViewerInput cleared = waitPreviewShowsNewerThan(id, withFaces.stamp());
        assertNull("a cleared filter leaves no reference", coordinator.facesReference());
        assertEquals("highlight terms without a similar faces filter", queryTerms, cleared.highlightTerms());
        LOGGER.info("T094 faces: {} resolved again with the reference (input {}) and after clearing it (input {})",
                id, withFaces.stamp(), cleared.stamp());
    }

    /** An item with one face encoding (as the face recognition stores it), not in the case. */
    private static Item syntheticFace() {
        ByteBuffer encoding = ByteBuffer.allocate(128 * Float.BYTES);
        for (int i = 0; i < 128; i++) {
            encoding.putFloat((float) Math.sin(i) * 0.5f);
        }
        Item reference = new Item();
        reference.setName("t094-reference.jpg");
        reference.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, List.of(encoding.array()));
        return reference;
    }

    // ------------------------------------------------------------------
    // helpers: case items

    /**
     * Items with a preview of the processing, one per media type, at most
     * {@value #MAX_PREVIEW_TYPES}, those whose preview is HTML first.
     */
    private static List<ItemId> previewItems() throws IOException {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        MultiSearchResult result = new IPEDSearcher(session.getSource(),
                new TermQuery(new Term(IndexItem.HAS_PREVIEW, Boolean.TRUE.toString()))).multiSearch();
        Map<String, ItemId> html = new LinkedHashMap<>();
        Map<String, ItemId> others = new LinkedHashMap<>();
        for (int i = 0; i < result.getLength() && i < MAX_PREVIEW_CANDIDATES; i++) {
            IItemId engineId = result.getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item == null || item.isDir()) {
                continue;
            }
            String mediaType = String.valueOf(item.getMediaType());
            item.dispose();
            if (html.containsKey(mediaType) || others.containsKey(mediaType)) {
                continue;
            }
            ViewerItems items = access.resolveForViewers(id);
            try {
                String viewType = ItemAccessService.viewType(items);
                (viewType != null && viewType.contains("html") ? html : others).put(mediaType, id);
            } finally {
                items.item().dispose();
                items.viewItem().dispose();
            }
        }
        List<ItemId> chosen = new ArrayList<>(html.values());
        chosen.addAll(others.values());
        return chosen.subList(0, Math.min(MAX_PREVIEW_TYPES, chosen.size()));
    }

    /** The first JPEG or PNG of the case without a preview nor a view file, or null. */
    private static ItemId itemWithoutPreview() {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        for (String token : List.of("jpeg", "png")) {
            try {
                MultiSearchResult result = new IPEDSearcher(session.getSource(),
                        new TermQuery(new Term(IndexItem.CONTENTTYPE, token))).multiSearch();
                for (int i = 0; i < result.getLength() && i < 50; i++) {
                    IItemId engineId = result.getItem(i);
                    ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
                    IItem item = access.resolve(id);
                    if (item == null) {
                        continue;
                    }
                    boolean plain = !item.isDir() && !item.hasPreview() && item.getViewFile() == null;
                    item.dispose();
                    if (plain) {
                        return id;
                    }
                }
            } catch (IOException e) {
                throw new AssertionError("item search failed: " + e, e);
            }
        }
        return null;
    }

    /** SHA-256 of the content of {@code IndexItem.getItem(doc, case, true)}, the legacy view item. */
    private static String legacyViewHash(ItemId id) throws IOException {
        IPEDSource atomic = service(ICaseSessionManager.class).getSession().getSource()
                .getAtomicSourceBySourceId(id.sourceId());
        Document doc = atomic.getSearcher().doc(atomic.getLuceneId(id.id()));
        IItem view = IndexItem.getItem(doc, atomic, true);
        try {
            return sha256(view);
        } finally {
            view.dispose();
        }
    }

    private static String sha256(iped.io.IStreamSource content) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = content.getSeekableInputStream()) {
            for (int read; (read = in.read(buffer)) >= 0;) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    // ------------------------------------------------------------------
    // helpers: selection and waits

    /** Publishes a selection like the results table (null: empty selection). Not on the UI thread. */
    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = item == null ? new SelectionContext(null, List.of(), RESULTS_PART_ID)
                    : new SelectionContext(item, List.of(item), RESULTS_PART_ID);
            window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    private ViewerInput waitPreviewShows(ItemId item) {
        return waitPreviewShowsNewerThan(item, Long.MIN_VALUE);
    }

    /** Waits until the preview shows {@code item} under a current stamp newer than {@code stamp}. */
    private ViewerInput waitPreviewShowsNewerThan(ItemId item, long stamp) {
        AtomicReference<ViewerInput> shown = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ViewerInput input = UIThreadRunnable
                        .syncExec((Result<ViewerInput>) () -> preview.multiViewer().shownInput());
                shown.set(input);
                return input != null && item.equals(input.itemId()) && input.stamp() > stamp
                        && coordinator.isCurrent(input) && renderedStamps.contains(input.stamp());
            }

            @Override
            public String getFailureMessage() {
                ViewerInput input = shown.get();
                return "the preview did not show " + item + " after input " + stamp + "; it shows "
                        + (input == null ? "nothing" : "input " + input.stamp() + " (" + input.itemId() + ")");
            }
        }, LOAD_TIMEOUT_MS);
        return shown.get();
    }

    private LegacyPreviewFallbackViewer fallback() {
        return UIThreadRunnable.syncExec((Result<LegacyPreviewFallbackViewer>) () -> {
            for (ContentViewer viewer : preview.multiViewer().viewers()) {
                if (viewer instanceof LegacyPreviewFallbackViewer fallback) {
                    return fallback;
                }
            }
            throw new AssertionError("the preview has no legacy fallback viewer");
        });
    }

    // ------------------------------------------------------------------
    // helpers: screenshots

    /**
     * Saves PNG screenshots of the preview and of the client area of the
     * window, drawn by the platform ({@code Control.print}, the window child by
     * child because a shell prints blank on Windows, like the T132 flow), in
     * {@code target/screenshots-t094} of the test module. Nothing is copied
     * from the screen, where other windows may cover the workbench (a copy
     * taken that way came out blank); what the platform cannot print, such as
     * the legacy viewers embedded through the AWT bridge, stays blank.
     */
    private void screenshot(String name) {
        Path folder = Path.of(System.getProperty("user.dir"), "target", "screenshots-t094");
        UIThreadRunnable.syncExec((VoidResult) () -> {
            try {
                Files.createDirectories(folder);
                Control control = preview.multiViewer().getControl();
                save(control, folder.resolve(name + ".png"));
                saveWindow(control.getShell(), folder.resolve(name + "-window.png"));
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("T094 screenshot {} failed: {}", name, e.toString());
            }
        });
        LOGGER.info("T094 screenshot {} in {}", name, folder);
    }

    /** UI thread. */
    private static void save(Control control, Path file) {
        Point size = control.getSize();
        if (size.x <= 0 || size.y <= 0) {
            return;
        }
        Image image = print(control, size.x, size.y);
        try {
            write(image, file);
        } finally {
            image.dispose();
        }
    }

    /** The client area of the window, its children printed in place. UI thread. */
    private static void saveWindow(Shell shell, Path file) {
        Rectangle area = shell.getClientArea();
        if (area.width <= 0 || area.height <= 0) {
            return;
        }
        Image image = new Image(shell.getDisplay(), area.width, area.height);
        try {
            GC gc = new GC(image);
            try {
                gc.setBackground(shell.getBackground());
                gc.fillRectangle(0, 0, area.width, area.height);
                for (Control child : shell.getChildren()) {
                    Rectangle bounds = child.getBounds();
                    if (!child.isVisible() || bounds.width <= 0 || bounds.height <= 0) {
                        continue;
                    }
                    Image part = print(child, bounds.width, bounds.height);
                    try {
                        gc.drawImage(part, bounds.x - area.x, bounds.y - area.y);
                    } finally {
                        part.dispose();
                    }
                }
            } finally {
                gc.dispose();
            }
            write(image, file);
        } finally {
            image.dispose();
        }
    }

    /** A new image of {@code control} printed by the platform, blank where it cannot print. UI thread. */
    private static Image print(Control control, int width, int height) {
        Image image = new Image(control.getDisplay(), width, height);
        GC gc = new GC(image);
        try {
            if (!control.print(gc)) {
                LOGGER.info("T094 screenshot: the platform cannot print {}", control);
            }
        } finally {
            gc.dispose();
        }
        return image;
    }

    private static void write(Image image, Path file) {
        ImageLoader loader = new ImageLoader();
        loader.data = new ImageData[] { image.getImageData() };
        loader.save(file.toString(), SWT.IMAGE_PNG);
    }

    private static String fileName(String mediaType) {
        return String.valueOf(mediaType).replaceAll("[^A-Za-z0-9.-]", "_");
    }

    // ------------------------------------------------------------------
    // helpers: workbench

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

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ViewItemTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
