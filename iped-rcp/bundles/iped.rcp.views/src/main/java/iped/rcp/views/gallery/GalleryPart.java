package iped.rcp.views.gallery;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.nebula.widgets.gallery.DefaultGalleryItemRenderer;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.nebula.widgets.gallery.NoGroupRenderer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultKeyActions;
import iped.rcp.views.ResultSelectionLink;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.common.ExternalOpenUi;
import iped.rcp.views.common.SwtImageData;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Gallery part (task T026, FR-008, research R12, SC-004): Nebula Gallery in
 * virtual mode over the ACTIVE result set (same backing as the results
 * table — data-model "ResultSetModel"), with the legacy {@code GalleryModel}
 * thumbnail pipeline running on a worker pool ({@link GalleryThumbProvider})
 * and an LRU image cache. Selection is published through the e4 selection
 * service (synchronized with viewers/panels).
 *
 * <p>
 * Task T106 (GA-04, KB-06): every cell has the check box of the legacy cells
 * ({@link CheckBoxItemRenderer}), the same checked state as the check column
 * of the results table; the gallery and the table select each other's rows
 * through the {@link ResultSelectionLink}, scrolling to the lead row; and the
 * keys of the table that act on the highlighted items (Space, Ctrl/Alt+R/P/F/D,
 * {@link ResultKeyActions}) act on the selected cells, with Shift+arrows
 * extending the selection.
 */
public class GalleryPart {

    /** SWTBot widget id (contract of FiltersGalleryTest - T024). */
    public static final String GALLERY_WIDGET_ID = "iped.rcp.views.gallery";

    private static final Logger LOGGER = LoggerFactory.getLogger(GalleryPart.class);

    /** Same bound as the legacy GalleryModel image cache. */
    private static final int IMAGE_CACHE_SIZE = 1000;

    /** Extra cell height for the item label drawn under the thumbnail. */
    private static final int LABEL_EXTRA = 20;
    /** Smallest gallery cell (more columns); largest is derived from the thumb size. */
    private static final int MIN_CELL = 64;
    /** Cell-size delta per zoom step (legacy zoom changes the column count). */
    private static final int ZOOM_STEP = 32;

    /** Displayed size (px at 100%) of the zoom toolbar icons. */
    private static final int TOOLBAR_ICON_SIZE = 24;

    @Inject
    private SearchService searchService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private ESelectionService selectionService;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private MPart part;

    @Inject
    private org.eclipse.e4.ui.model.application.MApplication application;

    @Inject
    private BookmarkService bookmarkService;

    /** Data key of a cell with its row in the active result set (task T106). */
    private static final String ROW_KEY = "iped.rcp.views.gallery.row"; //$NON-NLS-1$

    /**
     * Most rows the gallery selects when the table selects more (task T106):
     * each selected cell is created and asks for its thumbnail, so a larger
     * selection of the table (Ctrl+A over the whole case) selects only its
     * lead row here.
     */
    static final int MAX_LINKED_SELECTION = 200;

    /** This gallery in the selection link with the results table (task T106). */
    private final ResultSelectionLink.Listener selectionLink = this::onLinkedSelection;

    /** Rows selected before the key being handled (Shift+arrows, task T106). */
    private int[] rowsBeforeKey = new int[0];
    private Listener keyFilter;

    private Gallery gallery;
    private NoGroupRenderer groupRenderer;
    private GalleryThumbProvider thumbProvider;
    private ExecutorService executor;

    /** Current gallery cell size (zoom state) and its upper bound. */
    private int cellSize;
    private int maxCell;
    private ToolItem zoomInItem;
    private ToolItem zoomOutItem;
    private Image zoomInIcon;
    private Image zoomOutIcon;

    private volatile long renderedGeneration = -1;
    /** Bumps on every reset so stale decode completions are dropped. */
    private volatile long galleryEpoch;
    private final Set<IItemId> pendingDecodes = ConcurrentHashMap.newKeySet();

    /** LRU thumbnail cache; eviction disposes the SWT image (UI thread only). */
    private final LinkedHashMap<IItemId, Image> imageCache = new LinkedHashMap<>(128, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<IItemId, Image> eldest) {
            if (size() > IMAGE_CACHE_SIZE) {
                disposeCachedImage(eldest.getKey(), eldest.getValue());
                return true;
            }
            return false;
        }
    };
    /** Which item currently displays each cached image (for safe disposal). */
    private final Map<IItemId, GalleryItem> imageUsers = new HashMap<>();

    @PostConstruct
    public void createComposite(Composite parent) {
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        parent.setLayout(layout);

        int thumbSize = currentThumbSize();
        cellSize = thumbSize;
        maxCell = Math.max(thumbSize * 2, MIN_CELL + ZOOM_STEP);

        createToolBar(parent);

        gallery = new Gallery(parent, SWT.VIRTUAL | SWT.V_SCROLL | SWT.MULTI | SWT.BORDER);
        gallery.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        gallery.setData(SearchBarPart.SWTBOT_KEY, GALLERY_WIDGET_ID);

        groupRenderer = new NoGroupRenderer();
        groupRenderer.setItemSize(cellSize, cellSize + LABEL_EXTRA);
        groupRenderer.setMinMargin(3);
        groupRenderer.setAutoMargin(true);
        gallery.setGroupRenderer(groupRenderer);

        DefaultGalleryItemRenderer itemRenderer = new CheckBoxItemRenderer(this::isChecked);
        itemRenderer.setShowLabels(true);
        gallery.setItemRenderer(itemRenderer);

        gallery.addListener(SWT.SetData, this::fillItem);
        gallery.addListener(SWT.Selection, this::onSelection);
        // T106: the check box of the cells, the keys shared with the results
        // table and the selection link; T127: double click opens externally,
        // as the legacy gallery passed its mouse events to the table
        gallery.addListener(SWT.MouseDown, this::onMouseDown);
        gallery.addListener(SWT.KeyDown, this::onKeyDown);
        gallery.addListener(SWT.MouseDoubleClick, this::onDoubleClick);
        keyFilter = event -> {
            if (event.widget == gallery) {
                rowsBeforeKey = selectedRows();
            }
        };
        gallery.getDisplay().addFilter(SWT.KeyDown, keyFilter);
        ResultSelectionLink.register(selectionLink);
        gallery.addListener(SWT.Dispose, event -> {
            ResultSelectionLink.unregister(selectionLink);
            event.display.removeFilter(SWT.KeyDown, keyFilter);
        });

        gallery.setItemCount(1);
        updateZoomButtons();

        ResultSet current = searchService.getCurrent();
        if (current != null) {
            onResultsChanged(current.generation());
        }
    }

    /** Gallery toolbar: zoom out / zoom in (parity with the legacy gallery). */
    private void createToolBar(Composite parent) {
        ToolBar toolBar = new ToolBar(parent, SWT.FLAT | SWT.HORIZONTAL);
        toolBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        zoomOutIcon = loadToolIcon(parent, "zoom_out");
        zoomInIcon = loadToolIcon(parent, "zoom_in");

        zoomOutItem = new ToolItem(toolBar, SWT.PUSH);
        zoomOutItem.setToolTipText(Messages.getString("RcpGallery.ZoomOut"));
        if (zoomOutIcon != null) {
            zoomOutItem.setImage(zoomOutIcon);
        } else {
            zoomOutItem.setText("-");
        }
        zoomOutItem.addListener(SWT.Selection, e -> zoom(-ZOOM_STEP));

        zoomInItem = new ToolItem(toolBar, SWT.PUSH);
        zoomInItem.setToolTipText(Messages.getString("RcpGallery.ZoomIn"));
        if (zoomInIcon != null) {
            zoomInItem.setImage(zoomInIcon);
        } else {
            zoomInItem.setText("+");
        }
        zoomInItem.addListener(SWT.Selection, e -> zoom(ZOOM_STEP));
    }

    /** Changes the cell size by {@code delta}, clamped, and re-flows the gallery. */
    private void zoom(int delta) {
        int newSize = Math.max(MIN_CELL, Math.min(maxCell, cellSize + delta));
        if (newSize != cellSize && gallery != null && !gallery.isDisposed()) {
            cellSize = newSize;
            groupRenderer.setItemSize(cellSize, cellSize + LABEL_EXTRA);
            // re-applying the group renderer forces Nebula to recompute the
            // column count and scrollbars for the new cell size
            gallery.setGroupRenderer(groupRenderer);
            gallery.redraw();
        }
        updateZoomButtons();
    }

    private void updateZoomButtons() {
        if (zoomInItem != null && !zoomInItem.isDisposed()) {
            zoomInItem.setEnabled(cellSize < maxCell);
        }
        if (zoomOutItem != null && !zoomOutItem.isDisposed()) {
            zoomOutItem.setEnabled(cellSize > MIN_CELL);
        }
    }

    /**
     * Loads a toolbar icon from this bundle's {@code icons/} folder, scaled per
     * monitor zoom from the larger source art ({@link SwtImageData#scaledTo}:
     * the transparent palette index of these icons stays with the native SWT
     * scaler).
     */
    private Image loadToolIcon(Composite owner, String name) {
        try (InputStream is = GalleryPart.class.getResourceAsStream("/icons/" + name + ".png")) {
            if (is == null) {
                return null;
            }
            ImageData source = new ImageData(is);
            ImageDataProvider provider = zoom -> {
                int size = Math.max(1, Math.round(TOOLBAR_ICON_SIZE * zoom / 100f));
                return SwtImageData.scaledTo(source, size, size);
            };
            return new Image(owner.getDisplay(), provider);
        } catch (Exception e) {
            LOGGER.debug("Could not load gallery tool icon '{}'", name, e);
            return null;
        }
    }

    private int currentThumbSize() {
        GalleryThumbProvider provider = provider();
        return provider != null ? provider.getThumbSize() : 160;
    }

    private GalleryThumbProvider provider() {
        if (thumbProvider == null) {
            CaseSession session = sessionManager.getSession();
            if (session != null) {
                thumbProvider = new GalleryThumbProvider(session.getSource());
                executor = Executors.newFixedThreadPool(Math.max(1, thumbProvider.getGalleryThreads()));
            }
        }
        return thumbProvider;
    }

    private void fillItem(Event event) {
        GalleryItem item = (GalleryItem) event.item;
        ResultSet current = searchService.getCurrent();
        int size = current != null ? current.size() : 0;
        if (item.getParentItem() == null) {
            // the single virtual group backing the flat gallery
            item.setItemCount(size);
            item.setExpanded(true);
            return;
        }
        int index = event.index;
        if (current == null || index >= size) {
            return;
        }
        IItemId itemId = current.result().getItem(index);
        item.setData(itemId);
        item.setData(ROW_KEY, index);

        Image cached = imageCache.get(itemId);
        if (cached != null && !cached.isDisposed()) {
            item.setImage(cached);
            imageUsers.put(itemId, item);
            return;
        }
        scheduleDecode(itemId, item);
    }

    private void scheduleDecode(IItemId itemId, GalleryItem item) {
        GalleryThumbProvider provider = provider();
        if (provider == null || executor == null || !pendingDecodes.add(itemId)) {
            return;
        }
        final long epoch = galleryEpoch;
        executor.execute(() -> {
            try {
                if (epoch != galleryEpoch) {
                    return;
                }
                GalleryThumbProvider.Thumb thumb = provider.decode(itemId);
                if (epoch != galleryEpoch) {
                    return;
                }
                uiSync.asyncExec(() -> applyThumb(epoch, itemId, item, thumb));
            } finally {
                pendingDecodes.remove(itemId);
            }
        });
    }

    /** UI thread: create/cache the SWT image and update the tile. */
    private void applyThumb(long epoch, IItemId itemId, GalleryItem item, GalleryThumbProvider.Thumb thumb) {
        if (epoch != galleryEpoch || gallery.isDisposed() || item.isDisposed()) {
            return;
        }
        item.setText(thumb.name());
        if (thumb.image() != null && !imageCache.containsKey(itemId)) {
            Image image = new Image(gallery.getDisplay(), thumb.image());
            imageCache.put(itemId, image);
            imageUsers.put(itemId, item);
            item.setImage(image);
        }
        gallery.redraw();
    }

    private void disposeCachedImage(IItemId itemId, Image image) {
        try {
            GalleryItem user = imageUsers.remove(itemId);
            if (gallery != null && !gallery.isDisposed() && user != null && !user.isDisposed()
                    && user.getImage() == image) {
                user.setImage(null);
            }
        } catch (org.eclipse.swt.SWTException e) {
            // item disposed concurrently with the eviction: ignore
        }
        if (!image.isDisposed()) {
            image.dispose();
        }
    }

    private void onSelection(Event event) {
        GalleryItem[] selection = gallery.getSelection();
        List<ItemId> selected = new ArrayList<>(selection.length);
        for (GalleryItem item : selection) {
            if (item.getData() instanceof IItemId itemId) {
                selected.add(new ItemId(itemId.getSourceId(), itemId.getId()));
            }
        }
        ItemId active = selected.isEmpty() ? null : selected.get(0);
        SelectionContext context = new SelectionContext(active, selected, part.getElementId());
        selectionService.setSelection(context);
        // Mirror into the application context, like ResultsTablePart: the
        // UiEventsAddon active-part aggregator is focus-dependent, so the
        // content viewers (which consume the SELECTION_KEY context value) miss
        // gallery selections unless the shared key is set directly.
        application.getContext().set(UiEventTopics.SELECTION_KEY, context);
        // the results table follows the gallery (T106, legacy GalleryListener)
        int lead = event != null && event.item != null && event.item.getData(ROW_KEY) instanceof Integer row ? row
                : -1;
        ResultSelectionLink.selected(selectionLink, renderedGeneration, selectedRows(), lead);
    }

    /** Rows of the selected cells, ascending. */
    private int[] selectedRows() {
        if (gallery == null || gallery.isDisposed()) {
            return new int[0];
        }
        GalleryItem[] selection = gallery.getSelection();
        int[] rows = new int[selection.length];
        int count = 0;
        for (GalleryItem item : selection) {
            if (item.getData(ROW_KEY) instanceof Integer row) {
                rows[count++] = row;
            }
        }
        rows = Arrays.copyOf(rows, count);
        Arrays.sort(rows);
        return rows;
    }

    private boolean isChecked(GalleryItem item) {
        return item.getData() instanceof IItemId itemId && sessionManager.getSession() != null
                && bookmarkService.isChecked(new ItemId(itemId.getSourceId(), itemId.getId()));
    }

    /** A click in the check box of a cell toggles the checked state of its item (task T106). */
    private void onMouseDown(Event event) {
        if (event.button != 1 || sessionManager.getSession() == null) {
            return;
        }
        GalleryItem item = gallery.getItem(new Point(event.x, event.y));
        if (item == null || item.getParentItem() == null || !(item.getData() instanceof IItemId itemId)
                || !CheckBoxItemRenderer.checkBoxBounds(item.getBounds()).contains(event.x, event.y)) {
            return;
        }
        ItemId apiId = new ItemId(itemId.getSourceId(), itemId.getId());
        bookmarkService.setChecked(apiId, !bookmarkService.isChecked(apiId));
        gallery.redraw();
    }

    /**
     * Keys of the gallery (task T106): the keys shared with the results table
     * ({@link ResultKeyActions}) and Shift with an arrow, which adds the cell
     * the arrow moved to instead of replacing the selection (legacy
     * {@code GalleryTable} arrow actions). The plain arrows, Page Up/Down,
     * Home/End and Enter are handled by the gallery widget itself.
     */
    private void onKeyDown(Event event) {
        if (sessionManager.getSession() == null) {
            return;
        }
        if (ResultKeyActions.handle(event,
                new ResultKeyActions.Target(selectedRows(), searchService.getCurrent(), gallery::redraw),
                bookmarkService, sessionManager, uiSync)) {
            return;
        }
        boolean arrow = event.keyCode == SWT.ARROW_LEFT || event.keyCode == SWT.ARROW_RIGHT
                || event.keyCode == SWT.ARROW_UP || event.keyCode == SWT.ARROW_DOWN;
        if (arrow && (event.stateMask & SWT.SHIFT) != 0 && (event.stateMask & (SWT.MOD1 | SWT.ALT)) == 0) {
            // the widget already moved the selection to the next cell
            int[] moved = selectedRows();
            if (moved.length == 1 && rowsBeforeKey.length > 0) {
                int[] union = IntStream.concat(Arrays.stream(rowsBeforeKey), Arrays.stream(moved)).distinct()
                        .sorted().toArray();
                selectRows(union, moved[0]);
                onSelection(null);
            }
        }
    }

    /** Double click: opens the item of the cell externally (task T127). */
    private void onDoubleClick(Event event) {
        GalleryItem item = event.button == 1 ? gallery.getItem(new Point(event.x, event.y)) : null;
        if (item != null && item.getParentItem() != null && item.getData() instanceof IItemId itemId) {
            ExternalOpenUi.openItem(gallery.getShell(), new ItemId(itemId.getSourceId(), itemId.getId()),
                    sessionManager);
        }
    }

    /**
     * The results table selected rows of the result set the gallery shows
     * (task T106): select the same cells, without a selection event, and
     * scroll to the lead row; a selection of more than
     * {@link #MAX_LINKED_SELECTION} rows selects only the lead row.
     */
    private void onLinkedSelection(long generation, int[] rows, int lead) {
        if (gallery == null || gallery.isDisposed() || generation != renderedGeneration
                || gallery.getItemCount() == 0) {
            return;
        }
        int[] shown = rows.length <= MAX_LINKED_SELECTION ? rows : lead >= 0 ? new int[] { lead } : new int[0];
        selectRows(shown, lead >= 0 ? lead : shown.length > 0 ? shown[0] : -1);
        // the part keeps its own selection in step, so activating the gallery
        // republishes what both views show
        ResultSet current = searchService.getCurrent();
        if (current != null && current.generation() == generation) {
            List<ItemId> selected = new ArrayList<>(shown.length);
            for (int row : shown) {
                if (row < current.size()) {
                    IItemId itemId = current.result().getItem(row);
                    selected.add(new ItemId(itemId.getSourceId(), itemId.getId()));
                }
            }
            selectionService.setSelection(
                    new SelectionContext(selected.isEmpty() ? null : selected.get(0), selected, part.getElementId()));
        }
    }

    /** Selects the cells of {@code rows} and scrolls to the cell of {@code lead} (UI thread). */
    private void selectRows(int[] rows, int lead) {
        GalleryItem group = gallery.getItem(0);
        if (group == null) {
            return;
        }
        int count = group.getItemCount();
        List<GalleryItem> items = new ArrayList<>(rows.length);
        for (int row : rows) {
            if (row >= 0 && row < count) {
                items.add(group.getItem(row));
            }
        }
        gallery.setSelection(items.toArray(GalleryItem[]::new));
        if (lead >= 0 && lead < count) {
            gallery.showItem(group.getItem(lead));
        }
    }

    /**
     * Bookmarks or checked states changed (here, in the table or in the
     * bookmark manager): the cells redraw their check boxes (task T106).
     */
    @Inject
    @Optional
    public void onBookmarksChanged(@UIEventTopic(UiEventTopics.BOOKMARKS_CHANGED) Object payload) {
        uiSync.asyncExec(() -> {
            if (gallery != null && !gallery.isDisposed()) {
                gallery.redraw();
            }
        });
    }

    /** New active result (search/filter/sort): rebuild the virtual gallery. */
    @Inject
    @Optional
    public void onResultsChanged(@UIEventTopic(UiEventTopics.RESULTS_CHANGED) Long generation) {
        if (gallery == null || gallery.isDisposed() || generation == null) {
            return;
        }
        ResultSet current = searchService.getCurrent();
        if (current == null || current.generation() == renderedGeneration) {
            return;
        }
        renderedGeneration = current.generation();
        uiSync.asyncExec(() -> {
            // superseded meanwhile: a newer result set has its own event, and
            // a case close empties the gallery (onCaseClosed)
            if (gallery.isDisposed() || searchService.getCurrent() != current) {
                return;
            }
            galleryEpoch++;
            disposeAllImages();
            // reset the virtual group: clearAll invalidates cached tiles and
            // the next paint re-asks the group item count
            gallery.setItemCount(0);
            gallery.setItemCount(1);
            gallery.clearAll();
            gallery.redraw();
        });
    }

    @Inject
    @Optional
    public void onCaseClosed(@UIEventTopic(UiEventTopics.CASE_CLOSED) Object payload) {
        uiSync.asyncExec(() -> {
            if (gallery != null && !gallery.isDisposed()) {
                galleryEpoch++;
                disposeAllImages();
                gallery.setItemCount(0);
                renderedGeneration = -1;
                // drop the part's own selection too: e4 replays a part's last
                // selection when the part is tracked again
                selectionService.setSelection(null);
            }
            shutdownDecoder();
        });
    }

    /**
     * Near-live reload (FR-029): the session swapped its engine source and
     * closes the replaced one at the next reload. The thumbnail provider reads
     * through the source it was built on, so it is rebuilt on the current
     * source by the next decode. Item ids are stable across reloads, so tiles
     * and cached images stay valid; decodes already queued finish on the
     * replaced source, which stays open until the next reload. The refreshed
     * result set, if any, arrives through {@code results/CHANGED}.
     */
    @Inject
    @Optional
    public void onCaseReloaded(@UIEventTopic(UiEventTopics.CASE_RELOADED) Object payload) {
        if (gallery == null || gallery.isDisposed()) {
            return;
        }
        if (executor != null) {
            executor.shutdown();
            executor = null;
        }
        thumbProvider = null;
    }

    private void disposeAllImages() {
        // when the gallery itself is gone its items must not be touched
        // (item.isDisposed() may lag the parent disposal)
        boolean galleryAlive = gallery != null && !gallery.isDisposed();
        for (Map.Entry<IItemId, Image> entry : imageCache.entrySet()) {
            if (galleryAlive) {
                try {
                    GalleryItem user = imageUsers.get(entry.getKey());
                    if (user != null && !user.isDisposed() && user.getImage() == entry.getValue()) {
                        user.setImage(null);
                    }
                } catch (org.eclipse.swt.SWTException e) {
                    // item disposed concurrently with the part: ignore
                }
            }
            if (!entry.getValue().isDisposed()) {
                entry.getValue().dispose();
            }
        }
        imageCache.clear();
        imageUsers.clear();
    }

    private void shutdownDecoder() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        thumbProvider = null;
        pendingDecodes.clear();
    }

    @PreDestroy
    public void dispose() {
        galleryEpoch++;
        shutdownDecoder();
        disposeAllImages();
        disposeIcon(zoomInIcon);
        disposeIcon(zoomOutIcon);
    }

    private static void disposeIcon(Image icon) {
        if (icon != null && !icon.isDisposed()) {
            icon.dispose();
        }
    }
}
