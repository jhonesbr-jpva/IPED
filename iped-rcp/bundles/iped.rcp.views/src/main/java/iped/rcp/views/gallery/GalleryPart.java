package iped.rcp.views.gallery;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.nebula.widgets.gallery.DefaultGalleryItemRenderer;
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
import org.eclipse.swt.widgets.Display;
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
 * through the {@link ResultSelectionLink}, scrolling to the lead row; the keys
 * of the table that act on the highlighted items (Space, Ctrl/Alt+R/P/F/D and,
 * since task T108, the bookmark keys, {@link ResultKeyActions}) act on the
 * selected cells; and the navigation keys
 * and Shift+click move the lead cell, Shift selecting the cells from the
 * anchor cell (legacy {@code GalleryTable} anchor/lead and arrow actions). The
 * gallery holds at most {@link #MAX_SELECTED_CELLS} selected cells. A
 * thumbnail is decoded when its cell is first drawn, so cells created only to
 * be selected decode nothing.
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

    /** Data key of a cell whose thumbnail was asked for (decoded when the cell is first drawn). */
    private static final String DECODE_KEY = "iped.rcp.views.gallery.decode"; //$NON-NLS-1$

    /**
     * Most cells the gallery selects (task T106): the widget adds selected
     * cells one by one, copying its list of them each time, so a larger
     * selection of the table (Ctrl+A over a big case) or a larger Shift range
     * of the gallery selects only its lead cell here.
     */
    static final int MAX_SELECTED_CELLS = 10_000;

    /** Keys the gallery navigates with (handled by {@link #onNavigationKey}). */
    private static final Set<Integer> NAVIGATION_KEYS = Set.of(SWT.ARROW_UP, SWT.ARROW_DOWN, SWT.ARROW_LEFT,
            SWT.ARROW_RIGHT, SWT.PAGE_UP, SWT.PAGE_DOWN, SWT.HOME, SWT.END);

    /** This gallery in the selection link with the results table (task T106). */
    private final ResultSelectionLink.Listener selectionLink = this::onLinkedSelection;

    /** Row Shift extends the selection from (legacy {@code GalleryTable.anchor}); -1: none. */
    private int anchorRow = -1;
    /** Row acted on last (legacy {@code GalleryTable.lead}); -1: none. */
    private int leadRow = -1;
    private Listener navigationFilter;
    private Listener mouseUpFilter;

    private ResultGallery gallery;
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

        gallery = new ResultGallery(parent, SWT.VIRTUAL | SWT.V_SCROLL | SWT.MULTI | SWT.BORDER);
        gallery.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        gallery.setData(SearchBarPart.SWTBOT_KEY, GALLERY_WIDGET_ID);

        groupRenderer = new NoGroupRenderer();
        groupRenderer.setItemSize(cellSize, cellSize + LABEL_EXTRA);
        groupRenderer.setMinMargin(3);
        groupRenderer.setAutoMargin(true);
        gallery.setGroupRenderer(groupRenderer);

        DefaultGalleryItemRenderer itemRenderer = new CheckBoxItemRenderer(this::isChecked, this::onCellDrawn);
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
        // display filters run before the listeners the widget added in its
        // constructor: the navigation keys and the selections made on mouse
        // up are handled here instead of by the widget
        navigationFilter = this::onNavigationKey;
        mouseUpFilter = this::beforeMouseUp;
        Display display = gallery.getDisplay();
        display.addFilter(SWT.KeyDown, navigationFilter);
        display.addFilter(SWT.MouseUp, mouseUpFilter);
        ResultSelectionLink.register(selectionLink);
        gallery.addListener(SWT.Dispose, event -> {
            ResultSelectionLink.unregister(selectionLink);
            event.display.removeFilter(SWT.KeyDown, navigationFilter);
            event.display.removeFilter(SWT.MouseUp, mouseUpFilter);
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
        item.setData(ResultGallery.ROW_KEY, index);
        item.setData(DECODE_KEY, null);

        Image cached = imageCache.get(itemId);
        if (cached != null && !cached.isDisposed()) {
            item.setImage(cached);
            imageUsers.put(itemId, item);
        }
        // otherwise the thumbnail is decoded when the cell is drawn
        // (onCellDrawn): cells created only to be selected (a selection of the
        // table, a Shift range) decode nothing
    }

    /**
     * A cell of an item is being drawn (renderer callback, UI thread): asks
     * for its thumbnail once, unless it already has one.
     */
    private void onCellDrawn(GalleryItem item) {
        if (item.getImage() != null || item.getData(DECODE_KEY) != null
                || !(item.getData() instanceof IItemId itemId)) {
            return;
        }
        item.setData(DECODE_KEY, Boolean.TRUE);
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

    /**
     * A selection made by the widget (a click on a cell not selected, a
     * Ctrl+click, a click outside the cells): the cell clicked becomes the
     * anchor and the lead.
     */
    private void onSelection(Event event) {
        leadRow = anchorRow = rowOf(event.item instanceof GalleryItem item ? item : null);
        publishSelection(leadRow);
    }

    /**
     * Publishes the selected cells (the lead cell, when selected, as the
     * active item: the legacy viewers showed the lead row) and has the results
     * table follow them (task T106, legacy {@code GalleryListener}).
     */
    private void publishSelection(int lead) {
        List<SelectedCell> cells = selectedCells();
        List<ItemId> selected = new ArrayList<>(cells.size());
        ItemId active = null;
        for (SelectedCell cell : cells) {
            selected.add(cell.item());
            if (cell.row() == lead) {
                active = cell.item();
            }
        }
        if (active == null && !selected.isEmpty()) {
            active = selected.get(0);
        }
        int[] rows = cells.stream().mapToInt(SelectedCell::row).filter(row -> row >= 0).toArray();
        SelectionContext context = new SelectionContext(active, selected, part.getElementId());
        selectionService.setSelection(context);
        // Mirror into the application context, like ResultsTablePart: the
        // UiEventsAddon active-part aggregator is focus-dependent, so the
        // content viewers (which consume the SELECTION_KEY context value) miss
        // gallery selections unless the shared key is set directly.
        application.getContext().set(UiEventTopics.SELECTION_KEY, context);
        ResultSelectionLink.selected(selectionLink, renderedGeneration, rows, lead, context);
    }

    /** Row of a cell of an item, or -1. */
    private static int rowOf(GalleryItem item) {
        return item != null && !item.isDisposed() && item.getData(ResultGallery.ROW_KEY) instanceof Integer row ? row
                : -1;
    }

    /** The virtual group that holds the cells, or {@code null}. */
    private GalleryItem group() {
        return gallery.getItemCount() == 0 ? null : gallery.getItem(0);
    }

    /** A selected cell: its row and its item. */
    private record SelectedCell(int row, ItemId item) {
    }

    /** The selected cells that show an item, by row. */
    private List<SelectedCell> selectedCells() {
        List<SelectedCell> cells = new ArrayList<>();
        if (gallery == null || gallery.isDisposed()) {
            return cells;
        }
        for (GalleryItem item : gallery.getSelection()) {
            if (item.getData() instanceof IItemId itemId) {
                cells.add(new SelectedCell(rowOf(item), new ItemId(itemId.getSourceId(), itemId.getId())));
            }
        }
        cells.sort(Comparator.comparingInt(SelectedCell::row));
        return cells;
    }

    /** Rows of the selected cells, ascending. */
    private int[] selectedRows() {
        return selectedCells().stream().mapToInt(SelectedCell::row).filter(row -> row >= 0).toArray();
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
        redrawGallery();
    }

    /** Redraws the cells (check boxes); nothing once the gallery is gone. UI thread. */
    private void redrawGallery() {
        if (gallery != null && !gallery.isDisposed()) {
            gallery.redraw();
        }
    }

    /**
     * Keys of the gallery (task T106): the keys shared with the results table
     * ({@link ResultKeyActions}; the legacy gallery passed its key presses to
     * the listeners of the table, {@code GalleryListener.java:95-99}). The
     * navigation keys are handled before the widget by
     * {@link #onNavigationKey}; Enter stays with the widget.
     */
    private void onKeyDown(Event event) {
        if (sessionManager.getSession() == null) {
            return;
        }
        ResultKeyActions.handle(event,
                new ResultKeyActions.Target(selectedRows(), searchService.getCurrent(), this::redrawGallery),
                bookmarkService, sessionManager, uiSync);
    }

    /**
     * Navigation keys of the gallery (display filter, task T106): the arrows,
     * Page Up/Down and Home/End move the lead from the lead cell to the cell
     * the widget would move to; with Shift the cells from the anchor to that
     * cell are selected (legacy {@code GalleryTable.changeSelection} with
     * extend and the Shift arrow actions, {@code GalleryTable.java:27-30,164+}),
     * without Shift that cell alone, which becomes the anchor. The widget's own
     * navigation is skipped: it moves from the cell it selected last and
     * ignores Shift. Ctrl and Alt change nothing, as in the widget.
     */
    private void onNavigationKey(Event event) {
        if (event.widget != gallery || gallery.isDisposed() || !NAVIGATION_KEYS.contains(event.keyCode)) {
            return;
        }
        event.doit = false;
        event.type = SWT.None;
        GalleryItem group = group();
        int count = group == null ? 0 : group.getItemCount();
        if (count == 0) {
            return;
        }
        GalleryItem next;
        try {
            next = groupRenderer.getNextItem(leadRow >= 0 && leadRow < count ? group.getItem(leadRow) : null,
                    event.keyCode);
        } catch (RuntimeException e) {
            // not laid out yet: the widget would fail the same way
            LOGGER.debug("Gallery navigation skipped: {}", e.toString());
            return;
        }
        int nextRow = rowOf(next);
        if (nextRow >= 0) { // otherwise an edge of the gallery
            moveLead(group, nextRow, (event.stateMask & SWT.SHIFT) != 0);
        }
    }

    /**
     * Mouse-up of the gallery (display filter, task T106), before the widget,
     * which selects on mouse up a cell that was already selected on mouse
     * down: a Shift+click selects the cells from the anchor to the clicked
     * cell (legacy {@code GalleryTable.changeSelection} with extend) instead of
     * the widget's range from the cell it selected last, and a click on one of
     * several selected cells selects that cell alone with a selection event,
     * which the widget leaves out when it selected that cell last. Ctrl+click
     * stays with the widget.
     */
    private void beforeMouseUp(Event event) {
        if (event.widget != gallery || gallery.isDisposed() || event.button != 1
                || (event.stateMask & SWT.MOD1) != 0) {
            return;
        }
        GalleryItem group = group();
        GalleryItem cell = gallery.getItem(new Point(event.x, event.y));
        int row = rowOf(cell);
        if (group == null || row < 0) {
            return;
        }
        boolean extend = (event.stateMask & SWT.SHIFT) != 0;
        if (extend || (gallery.getSelectionCount() > 1 && gallery.isCellSelected(cell))) {
            event.type = SWT.None;
            moveLead(group, row, extend);
        }
    }

    /**
     * Moves the lead to {@code row} and publishes the selection: with
     * {@code extend} (and an anchor) the cells from the anchor to it are
     * selected, otherwise that cell alone, which becomes the anchor (legacy
     * {@code GalleryTable.changeSelection}). A range of more than
     * {@link #MAX_SELECTED_CELLS} cells selects only the lead cell.
     */
    private void moveLead(GalleryItem group, int row, boolean extend) {
        if (!extend || anchorRow < 0 || anchorRow >= group.getItemCount()) {
            anchorRow = row;
        }
        leadRow = row;
        int from = Math.min(anchorRow, row);
        int to = Math.max(anchorRow, row);
        int[] rows;
        if (to - from + 1 > MAX_SELECTED_CELLS) {
            rows = new int[] { row };
        } else {
            rows = new int[to - from + 1];
            Arrays.setAll(rows, i -> from + i);
        }
        selectRows(group, rows, anchorRow, row);
        publishSelection(row);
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
     * (task T106, legacy {@code ResultTableListener.java:98-117}): select the
     * same cells, without a selection event, scroll to the lead row, which
     * becomes the anchor, and keep the item selection the table published as
     * the selection of this part ({@link ResultSelectionLink}). A selection of
     * more than {@link #MAX_SELECTED_CELLS} rows selects only the lead row.
     */
    private void onLinkedSelection(long generation, int[] rows, int lead, SelectionContext selection) {
        if (gallery == null || gallery.isDisposed() || generation != renderedGeneration) {
            return;
        }
        GalleryItem group = group();
        if (group == null) {
            return;
        }
        int count = group.getItemCount();
        int[] shown = rows.length <= MAX_SELECTED_CELLS ? rows : lead >= 0 ? new int[] { lead } : new int[0];
        int newLead = lead >= 0 && lead < count ? lead : shown.length > 0 ? shown[0] : -1;
        selectRows(group, shown, newLead, newLead);
        anchorRow = leadRow = newLead;
        selectionService.setSelection(selection);
    }

    /**
     * Selects the cells of {@code rows}, without a selection event, with the
     * cell of {@code anchor} as the anchor of the widget, and scrolls, only as
     * far as needed, to the cell of {@code lead}. UI thread.
     */
    private void selectRows(GalleryItem group, int[] rows, int anchor, int lead) {
        int count = group.getItemCount();
        List<GalleryItem> cells = new ArrayList<>(rows.length);
        for (int row : rows) {
            if (row >= 0 && row < count) {
                cells.add(group.getItem(row));
            }
        }
        gallery.select(cells.toArray(GalleryItem[]::new), anchor >= 0 && anchor < count ? group.getItem(anchor) : null);
        if (lead >= 0 && lead < count) {
            try {
                gallery.showItem(group.getItem(lead));
            } catch (RuntimeException e) {
                // not laid out yet: the gallery shows the first rows
                LOGGER.debug("Gallery not scrolled to row {}: {}", lead, e.toString());
            }
        }
    }

    /**
     * Bookmarks or checked states changed (here, in the table or in the
     * bookmark manager): the cells redraw their check boxes (task T106).
     */
    @Inject
    @Optional
    public void onBookmarksChanged(@UIEventTopic(UiEventTopics.BOOKMARKS_CHANGED) Object payload) {
        uiSync.asyncExec(this::redrawGallery);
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
            anchorRow = leadRow = -1;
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
                anchorRow = leadRow = -1;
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
