package iped.rcp.views.gallery;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.nebula.widgets.gallery.NoGroupRenderer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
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
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.layout.LayoutReset;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultKeyActions;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.ResultSelectionLink;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SelectionCarry;
import iped.rcp.views.bookmarks.BookmarkIcons;
import iped.rcp.views.common.ExternalOpenUi;
import iped.rcp.views.common.IconSizes;
import iped.rcp.views.common.ItemIconImages;
import iped.rcp.views.common.SelectAllKey;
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
 *
 * <p>
 * Task T168: the cells and the keys resolve the selected rows by position
 * against the result set the gallery lists ({@link SelectionCarry}), never
 * against the active result set of the service, which may be a newer one the
 * gallery has not listed yet. When a new result set is listed, the results
 * table decides what stays highlighted and the gallery follows it; without
 * the table, the gallery decides by the same rules. A gallery created after
 * the table selected rows (e4 creates it the first time its tab shows) selects
 * them when it lists their result set (task T233,
 * {@link ResultSelectionLink#lastSelected}).
 *
 * <p>
 * Task T170 (GA-06): the right click opens the context menu of the results
 * table ({@link ResultMenu}), with the same items and enablement, over the
 * selected cells (legacy {@code GalleryListener.java:87-92}: the gallery
 * passes its mouse releases to the table, which shows its menu at the point of
 * the click).
 *
 * <p>
 * Task T171 (GA-07, legacy {@code GalleryCellRenderer.java:104-109} and
 * {@code GalleryCellEditor.java:101-106}): the name of a cell has the bookmark
 * icon of its item before it, the colors of its bookmarks ({@link BookmarkIcons}
 * of task T110, renewed and redrawn on every {@code bookmarks/CHANGED}, so a
 * new color shows at once), and the label row lists the bookmarks as its
 * tooltip, the names joined by " | " with "|" doubled.
 *
 * <p>
 * Task T183 (GA-09, DV-25): Ctrl+A highlights and publishes every row of the
 * result set the gallery lists, and the results table follows, as the legacy
 * {@code GalleryTable.selectAll} ({@code GalleryTable.java:128-132}) and
 * {@code GalleryListener.java:38-58}. A selection of more than
 * {@link #MAX_SELECTED_CELLS} rows — that Ctrl+A, or a selection of the table
 * the gallery follows — keeps at most one cell selected in the widget, the
 * lead cell, which stands for the whole selection ({@link GalleryRows}): the
 * menu and the keys of the gallery act on every row of it, a right click on a
 * cell of it keeps it, a Ctrl+click takes a row out of it or adds one, and a
 * click, an arrow or a Shift range start a selection of their own, as in the
 * legacy gallery, whose selection has no limit.
 *
 * <p>
 * Task T189 (GA-08, legacy {@code GalleryModel.java:250-259,287-289,305-306}
 * and {@code GalleryCellRenderer.java:135-136,158-211}): a cell without a
 * thumbnail shows, in place of it, "..." while the thumbnail loads (also as
 * the name, as the legacy value of a cell being loaded); the folder icon or
 * the icon of the type of an item that has no thumbnail by its kind
 * ({@link GalleryCellState}), at the gallery icon size of "Icon size"
 * ({@link IconSizes#GALLERY}, the images made again when it changes), with the
 * legacy notice {@code UnsupportedIcon.Unavailable} in the warning color of the
 * theme; and the legacy error icon when nothing came out of the decode or it
 * failed. A cell with a thumbnail shows it, a folder with an image too, as
 * the legacy label paints the image alone when it has one. What a cell drew
 * is kept on it ({@link #FACE_KEY}).
 *
 * <p>
 * Task T267 (AN-06, legacy {@code DarkTheme.java:24-29} and
 * {@code GalleryCellRenderer.java:69-90}): the dark theme gives the gallery
 * the legacy {@code Gallery.background} and text colors by the class name of
 * its widget ({@code css/dark.css}, whose {@code Canvas} rule does not reach a
 * subclass), at the start and on a live switch; the renderer then draws each
 * cell as the legacy dark cell panel ({@link CellColors}), and the warning
 * color of T189 follows the background.
 */
public class GalleryPart {

    /** SWTBot widget id (contract of FiltersGalleryTest - T024). */
    public static final String GALLERY_WIDGET_ID = "iped.rcp.views.gallery";

    /**
     * Data key of a cell with the bookmark names of its item as its tooltip
     * lists them (task T171), set when the cell is drawn; none without
     * bookmarks.
     */
    public static final String BOOKMARK_NAMES_KEY = "iped.rcp.views.gallery.bookmarks";

    /**
     * Data key of a cell with the bookmark icon drawn before its name (task
     * T171), set when the cell is drawn; none without bookmarks.
     */
    public static final String BOOKMARK_ICON_KEY = "iped.rcp.views.gallery.bookmarkIcon";

    /**
     * Data key of a cell with what it drew in place of a thumbnail (task
     * T189), a {@link CellFace}, set when the cell is drawn; none while it
     * shows its thumbnail.
     */
    public static final String FACE_KEY = "iped.rcp.views.gallery.face";

    /** The icon of a {@link CellFace} that is the legacy error icon ({@code ErrorIcon}). */
    public static final String ERROR_ICON = "ErrorIcon"; //$NON-NLS-1$

    /**
     * Test hook (review of task T189): a bound of the thumbnail cache below
     * the legacy {@value #IMAGE_CACHE_SIZE} images, so a test shows more cells
     * than the bound on the screen of the tests ({@link #imageCacheBound}); 0
     * for none. Only the tests set it, through
     * {@link #setImageCacheSizeForTests} (audit of the wave 4 integration,
     * 2026-12-12).
     */
    private static volatile int imageCacheSizeForTests;

    /**
     * What a cell drew in place of a thumbnail (task T189, inventory GA-08),
     * kept on the cell under {@link #FACE_KEY} each time it is drawn. Bounds
     * are in points, relative to the top-left corner of the cell.
     *
     * @param text
     *            "..." while the thumbnail loads, the legacy notice
     *            {@code UnsupportedIcon.Unavailable} with the icon of an item
     *            that has no thumbnail by its kind, or {@code null} beside the
     *            error icon alone
     * @param textColor
     *            the color of the text: the warning color of the theme for the
     *            notice, the color of the labels for "..."; {@code null}
     *            without text
     * @param textBounds
     *            where the text was drawn, {@code null} without text
     * @param icon
     *            the resource of the folder or type icon
     *            ({@code ItemIcons.Icon.resource()}), {@link #ERROR_ICON}, or
     *            {@code null} without icon
     * @param iconImage
     *            the image of the folder or type icon, at the gallery icon
     *            size; {@code null} for the error icon, which is drawn, and
     *            without icon
     * @param iconBounds
     *            where the icon was drawn, {@code null} without icon
     */
    public record CellFace(String text, RGB textColor, Rectangle textBounds, String icon, Image iconImage,
            Rectangle iconBounds) {
    }

    /**
     * The colors the cells of the gallery were drawn with in the last paint
     * (task T267, inventory AN-06): under the dark theme, the {@code Gallery.*}
     * colors of the legacy {@code DarkTheme}; under a light one, the system
     * colors of a list, as before.
     *
     * @param background
     *            the background of the gallery (the dark theme gives the
     *            legacy {@code Gallery.background}, {@code css/dark.css})
     * @param cell
     *            the fill of a cell that is not highlighted, {@code null}
     *            when the cells have no panel of their own (light theme)
     * @param cellBorder
     *            its outline, {@code null} without a panel
     * @param selection
     *            the fill of a highlighted cell
     * @param selectionBorder
     *            its outline, {@code null} without a panel
     * @param text
     *            the color of the names
     * @param selectionText
     *            the color of a highlighted name
     */
    public record CellColors(RGB background, RGB cell, RGB cellBorder, RGB selection, RGB selectionBorder, RGB text,
            RGB selectionText) {
    }

    /**
     * The colors the cells of {@code gallery} were drawn with in its last
     * paint (task T267), or {@code null} for a gallery of another part. UI
     * thread.
     */
    public static CellColors cellColors(Gallery gallery) {
        return gallery.getItemRenderer() instanceof CheckBoxItemRenderer renderer ? renderer.cellColors() : null;
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(GalleryPart.class);

    /**
     * Text of a cell whose thumbnail loads, as its name and in place of the
     * thumbnail (legacy {@code GalleryModel.getValueAt} and
     * {@code GalleryThumbLabel.setValue}; task T189).
     */
    static final String LOADING_TEXT = "..."; //$NON-NLS-1$

    /**
     * Color of the notice under a dark theme: the {@code Gallery.warning} of
     * the legacy {@code DarkTheme}; the light themes of the legacy have no such
     * key and paint it red (task T189).
     */
    private static final RGB DARK_WARNING = new RGB(200, 100, 100);

    /** Data key of a cell with the state its decode left ({@link GalleryCellState}, task T189). */
    private static final String STATE_KEY = "iped.rcp.views.gallery.state"; //$NON-NLS-1$

    /** Same bound as the legacy GalleryModel image cache. */
    private static final int IMAGE_CACHE_SIZE = 1000;

    /**
     * Extra cell height for the label row under the thumbnail: the name with
     * the bookmark icon before it (T171), 18 points high plus a 2 point gap.
     */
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

    @Inject
    private FilterStateService filterState;

    @Inject
    private IEventBroker eventBroker;

    /** The topics of the gallery (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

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
    /**
     * Row of the cell a Ctrl+click is on, from the mouse-up filter until the
     * selection event the widget sends for it in the same dispatch; -1
     * otherwise. The widget reports a cell a Ctrl+click unselects as the last
     * cell still selected (the item of its event), and the clicked cell is
     * the lead and the anchor, as in the legacy {@code GalleryTable} and the
     * results table (task T151; review of the wave 3 integration).
     */
    private int ctrlClickRow = -1;
    private Listener navigationFilter;
    private Listener mouseUpFilter;
    private Listener mouseDownFilter;

    /**
     * The selection of more than {@link #MAX_SELECTED_CELLS} rows of the
     * result set the gallery lists that its lead cell stands for (task T183:
     * Ctrl+A, or a selection of the results table the gallery follows), or
     * {@code null} when the selected cells are the whole selection. UI thread.
     */
    private GalleryRows.Shared shared;

    private ResultGallery gallery;
    private NoGroupRenderer groupRenderer;
    private GalleryThumbProvider thumbProvider;
    private ExecutorService executor;

    /** Current gallery cell size (zoom state) and its upper bound. */
    private int cellSize;
    /**
     * The cell size the gallery starts with, which "Restore layout" brings
     * back (task T153).
     */
    private int defaultCellSize;
    private int maxCell;
    private ToolItem zoomInItem;
    private ToolItem zoomOutItem;
    private Image zoomInIcon;
    private Image zoomOutIcon;

    /** Icons of the bookmark colors the cells show (task T171), renewed on every bookmark change. UI thread. */
    private BookmarkIcons bookmarkIcons;

    /**
     * The folder and type icons of the cells without a thumbnail (task T189),
     * at the gallery icon size, made again when it changes. UI thread.
     */
    private ItemIconImages galleryIcons;

    /** The notice color of a dark theme ({@link #DARK_WARNING}), made on first use. UI thread. */
    private Color darkWarning;

    /**
     * The result set the cells show (task T168), or null before the first one
     * and after a case close: the cells, their check boxes and the keys
     * resolve against it, by position. Set on the UI thread.
     */
    private volatile ResultSet rendered;

    /** The item selection this part holds in the e4 selection service (task T168). UI thread. */
    private SelectionContext partSelection;

    /** Rows the table selected in a result set the gallery has not listed yet (task T168). UI thread. */
    private ResultSelectionLink.LinkedRows pendingLink;

    /** Bumps on every reset so stale decode completions are dropped. */
    private volatile long galleryEpoch;

    /**
     * Items whose decode is queued or running, for the cells of the current
     * listing: a new listing starts a new set (task T189), so a decode of the
     * previous one still queued never keeps a cell of the new one from asking
     * for its thumbnail, which it then never got.
     */
    private volatile Set<IItemId> pendingDecodes = ConcurrentHashMap.newKeySet();

    /**
     * LRU thumbnail cache, at most {@link #imageCacheBound} images; eviction
     * disposes the SWT image (UI thread only).
     */
    private final LinkedHashMap<IItemId, Image> imageCache = new LinkedHashMap<>(128, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<IItemId, Image> eldest) {
            if (size() > imageCacheBound(visibleCells())) {
                disposeCachedImage(eldest.getKey(), eldest.getValue());
                return true;
            }
            return false;
        }
    };

    /**
     * The cells that show each cached image, for a safe disposal: one cell, or
     * several in the timeline view, whose rows repeat an item (each row of the
     * view is an item of the cache, compared by its item). UI thread.
     */
    private final Map<IItemId, List<GalleryItem>> imageUsers = new HashMap<>();

    @PostConstruct
    public void createComposite(Composite parent) {
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        parent.setLayout(layout);

        int thumbSize = currentThumbSize();
        cellSize = thumbSize;
        defaultCellSize = thumbSize;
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

        bookmarkIcons = new BookmarkIcons(gallery.getDisplay());
        // T189: the folder and type icons at the gallery icon size of "Icon
        // size", made again at once when it changes
        galleryIcons = new ItemIconImages(gallery.getDisplay(), IconSizes.get(IconSizes.GALLERY));
        Runnable stopIconSize = IconSizes.addListener(IconSizes.GALLERY, this::applyIconSize);
        gallery.addListener(SWT.Dispose, event -> stopIconSize.run());
        gallery.setItemRenderer(
                new CheckBoxItemRenderer(this::isChecked, this::onCellDrawn, this::bookmarkIconOf, this::faceOf));

        gallery.addListener(SWT.SetData, this::fillItem);
        gallery.addListener(SWT.Selection, this::onSelection);
        // T106: the check box of the cells, the keys shared with the results
        // table and the selection link; T127: double click opens externally,
        // as the legacy gallery passed its mouse events to the table
        gallery.addListener(SWT.MouseDown, this::onMouseDown);
        gallery.addListener(SWT.KeyDown, this::onKeyDown);
        gallery.addListener(SWT.MouseDoubleClick, this::onDoubleClick);
        // T171: the bookmarks of the item as the tooltip of the label row
        gallery.addListener(SWT.MouseMove, this::onMouseMove);
        gallery.addListener(SWT.MouseExit, event -> gallery.setToolTipText(null));
        // display filters run before the listeners the widget added in its
        // constructor: the navigation keys and the selections made on mouse
        // up are handled here instead of by the widget
        navigationFilter = this::onNavigationKey;
        mouseUpFilter = this::beforeMouseUp;
        mouseDownFilter = this::beforeMouseDown;
        Display display = gallery.getDisplay();
        display.addFilter(SWT.KeyDown, navigationFilter);
        display.addFilter(SWT.MouseUp, mouseUpFilter);
        display.addFilter(SWT.MouseDown, mouseDownFilter);
        ResultSelectionLink.register(selectionLink);
        // T233: the rows the table selected before e4 created the gallery (the
        // first time its tab shows), selected once the gallery lists their
        // result set, as the rows of a result set it has not listed yet (T168)
        pendingLink = ResultSelectionLink.lastSelected(selectionLink);
        gallery.addListener(SWT.Dispose, event -> {
            ResultSelectionLink.unregister(selectionLink);
            event.display.removeFilter(SWT.KeyDown, navigationFilter);
            event.display.removeFilter(SWT.MouseUp, mouseUpFilter);
            event.display.removeFilter(SWT.MouseDown, mouseDownFilter);
        });
        // T170: the right click opens the menu of the results table, at the
        // point of the click, over the selected cells; the widget selects the
        // cell under the pointer on the right mouse down when it is not
        // selected, and keeps the selection when it is. T183: over every row
        // of a selection larger than the cells the gallery holds
        ResultMenu.create(gallery, new ResultMenu.Source() {
            @Override
            public ResultSet shown() {
                return rendered;
            }

            @Override
            public int[] highlightedRows() {
                return actedRows();
            }

            @Override
            public void repaint() {
                redrawGallery();
            }
        }, new ResultMenu.Services(searchService, bookmarkService, filterState, sessionManager, application, uiSync));

        // "Restore layout" of the results context menu brings the cells back
        // to their first size, as the legacy reset brings the gallery back to
        // its default column count (T153, App.java:1524-1525)
        Runnable stopLayoutReset = LayoutReset.addListener(() -> zoom(defaultCellSize - cellSize));
        gallery.addListener(SWT.Dispose, event -> stopLayoutReset.run());

        gallery.setItemCount(1);
        updateZoomButtons();

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the result set of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.BOOKMARKS_CHANGED, Object.class, this::onBookmarksChanged)
                .on(UiEventTopics.RESULTS_CHANGED, Long.class, this::onResultsChanged)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed)
                .on(UiEventTopics.CASE_RELOADED, Object.class, this::onCaseReloaded);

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
        // the result set the gallery lists, never a newer one it has not listed yet (T168)
        ResultSet current = rendered;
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
        // T189: "..." until the decode ends, as the name and in place of the
        // thumbnail (legacy GalleryModel.getValueAt)
        item.setData(STATE_KEY, null);
        item.setData(FACE_KEY, null);
        item.setText(LOADING_TEXT);

        Image cached = imageCache.get(itemId);
        if (cached != null && !cached.isDisposed()) {
            showCachedImage(itemId, item, cached);
        }
        // the thumbnail, the name and the state are decoded when the cell is
        // drawn (onCellDrawn): cells created only to be selected (a selection
        // of the table, a Shift range) decode nothing
    }

    /**
     * A cell of an item is being drawn (renderer callback, UI thread): asks
     * once for its thumbnail, its name and its state (task T189: also a cell
     * that got its image from the cache, whose name and state the decode
     * brings).
     */
    private void onCellDrawn(GalleryItem item) {
        if (item.getData(DECODE_KEY) != null || !(item.getData() instanceof IItemId itemId)) {
            return;
        }
        item.setData(DECODE_KEY, Boolean.TRUE);
        scheduleDecode(itemId, item);
    }

    private void scheduleDecode(IItemId itemId, GalleryItem item) {
        GalleryThumbProvider provider = provider();
        Set<IItemId> pending = pendingDecodes;
        if (provider == null || executor == null || !pending.add(itemId)) {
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
                pending.remove(itemId);
            }
        });
    }

    /**
     * UI thread: create/cache the SWT image and update the tile, with the
     * name and the state the decode found (task T189).
     */
    private void applyThumb(long epoch, IItemId itemId, GalleryItem item, GalleryThumbProvider.Thumb thumb) {
        if (epoch != galleryEpoch || gallery.isDisposed() || item.isDisposed()) {
            return;
        }
        item.setText(thumb.name());
        item.setData(STATE_KEY, thumb.state());
        if (thumb.image() != null) {
            Image image = imageCache.get(itemId);
            if (image == null || image.isDisposed()) {
                image = new Image(gallery.getDisplay(), thumb.image());
                imageCache.put(itemId, image);
            }
            showCachedImage(itemId, item, image);
        }
        gallery.redraw();
    }

    /**
     * Shows the cached {@code image} of {@code itemId} on {@code cell}, which
     * is from then on one of the cells that drop it when it is disposed: the
     * timeline view lists an item once per time stamp, and its cells share the
     * one image of the item (review of task T189: only the last cell dropped
     * it, and the others painted a disposed image). UI thread.
     */
    private void showCachedImage(IItemId itemId, GalleryItem cell, Image image) {
        List<GalleryItem> users = imageUsers.computeIfAbsent(itemId, key -> new ArrayList<>(1));
        if (!users.contains(cell)) {
            users.add(cell);
        }
        cell.setImage(image);
    }

    /**
     * Most images the thumbnail cache keeps (review of task T189): the bound
     * of the legacy cache, {@value #IMAGE_CACHE_SIZE}, or twice the cells the
     * gallery shows at once when that is more. A cell whose image the cache
     * lets go asks for it again when it is drawn (task T189), and the widget
     * draws a cell again as soon as its image goes: with fewer images than
     * cells on the screen (the smallest cells, a large screen), each decode
     * would let go the image of another cell on the screen, which would ask
     * for it again, without end. The test hook
     * {@link #setImageCacheSizeForTests} gives a smaller bound in place of the
     * legacy one.
     *
     * @param visibleCells the most cells the gallery shows at once
     */
    static int imageCacheBound(int visibleCells) {
        int hooked = imageCacheSizeForTests;
        int legacy = hooked > 0 ? hooked : IMAGE_CACHE_SIZE;
        return Math.max(legacy, 2 * Math.max(0, visibleCells));
    }

    /**
     * Test hook (task T189): the read of {@code item},
     * {@code <source id>:<item id>}, fails in the decode of its thumbnail, as
     * a read error of its content does, so a test shows the error icon on a
     * case whose items all read; {@code null} takes the hook out. Never called
     * by the product: no system property or configuration of the product
     * reaches it (audit of the wave 4 integration, 2026-12-12; until then it
     * was a system property, which an {@code iped-ui.ini} could set). The item
     * is kept by {@link GalleryThumbProvider}, which decodes without this
     * class.
     */
    public static void setFailReadForTests(String item) {
        GalleryThumbProvider.setFailReadForTests(item);
    }

    /**
     * Test hook (review of task T189): {@code size} images bound the
     * thumbnail cache in place of the legacy {@value #IMAGE_CACHE_SIZE}, still
     * at least twice the cells the gallery shows ({@link #imageCacheBound});
     * 0 takes the hook out. Never called by the product.
     */
    public static void setImageCacheSizeForTests(int size) {
        imageCacheSizeForTests = Math.max(0, size);
    }

    /**
     * The most cells the gallery shows at once: the cells of its client area
     * at the cell size of the moment, the cells cut at its sides included. UI
     * thread.
     */
    private int visibleCells() {
        if (gallery == null || gallery.isDisposed() || groupRenderer == null) {
            return 0;
        }
        Rectangle area = gallery.getClientArea();
        int width = Math.max(1, groupRenderer.getItemWidth() + groupRenderer.getMinMargin());
        int height = Math.max(1, groupRenderer.getItemHeight() + groupRenderer.getMinMargin());
        return (area.width / width + 1) * (area.height / height + 2);
    }

    private void disposeCachedImage(IItemId itemId, Image image) {
        List<GalleryItem> users = imageUsers.remove(itemId);
        if (users != null && gallery != null && !gallery.isDisposed()) {
            for (GalleryItem user : users) {
                try {
                    if (!user.isDisposed() && user.getImage() == image) {
                        user.setImage(null);
                        // T189: the cell asks for its thumbnail again when it is
                        // drawn next, showing "..." meanwhile, as the legacy cache
                        // asks again for a value it let go (before, the cell
                        // stayed empty)
                        user.setData(DECODE_KEY, null);
                        user.setData(STATE_KEY, null);
                        user.setText(LOADING_TEXT);
                    }
                } catch (org.eclipse.swt.SWTException e) {
                    // item disposed concurrently with the eviction: ignore
                }
            }
        }
        if (!image.isDisposed()) {
            image.dispose();
        }
    }

    /**
     * What the thumbnail area of a cell shows without its thumbnail (task
     * T189, renderer callback, UI thread), by the look of the state its decode
     * left ({@link GalleryCellState#lookOf}); {@code null} for a cell that
     * shows its thumbnail.
     */
    private CheckBoxItemRenderer.Face faceOf(GalleryItem cell) {
        GalleryCellState state = cell.getData(STATE_KEY) instanceof GalleryCellState found ? found : null;
        return switch (GalleryCellState.lookOf(state, cell.getImage() != null)) {
            case LOADING -> new CheckBoxItemRenderer.Face(LOADING_TEXT, null, null, null);
            case ICON_NOTICE -> new CheckBoxItemRenderer.Face(notice(), warningColor(), state.icon().resource(),
                    galleryIcons.get(state.icon()));
            case ERROR_NOTICE -> new CheckBoxItemRenderer.Face(notice(), warningColor(), ERROR_ICON, null);
            case ERROR -> new CheckBoxItemRenderer.Face(null, null, ERROR_ICON, null);
            case THUMBNAIL -> null;
        };
    }

    /** The legacy notice of a cell without a thumbnail ({@code GalleryCellRenderer.java:135-136}). */
    private static String notice() {
        return Messages.getString("UnsupportedIcon.Unavailable"); //$NON-NLS-1$
    }

    /**
     * The warning color of the theme (legacy {@code Gallery.warning}): red
     * under a light theme, as the legacy light themes have no such color
     * ({@code GalleryCellRenderer.java:151-156}), and the color of the legacy
     * {@code DarkTheme} under a dark one, told by the background of the
     * gallery (task T189). UI thread.
     */
    private Color warningColor() {
        if (!isDark(gallery.getBackground().getRGB())) {
            return gallery.getDisplay().getSystemColor(SWT.COLOR_RED);
        }
        if (darkWarning == null) {
            darkWarning = new Color(gallery.getDisplay(), DARK_WARNING);
        }
        return darkWarning;
    }

    /** Whether {@code rgb} is a dark background (perceived luminance below the middle). */
    static boolean isDark(RGB rgb) {
        return rgb != null && (0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue) < 128;
    }

    /**
     * "Icon size" changed the gallery icon size (task T189, legacy
     * {@code MenuListener.java:522-524}: {@code IconManager.setGalleryIconSize}
     * and the gallery repainted): the folder and type icons are made again at
     * the new size and the cells drawn again; the images of the old size are
     * disposed. UI thread.
     */
    private void applyIconSize() {
        if (gallery == null || gallery.isDisposed()) {
            return;
        }
        ItemIconImages previous = galleryIcons;
        galleryIcons = new ItemIconImages(gallery.getDisplay(), IconSizes.get(IconSizes.GALLERY));
        gallery.redraw();
        if (previous != null) {
            previous.dispose();
        }
    }

    /**
     * A selection made by the widget (a click on a cell not selected, a
     * Ctrl+click, a click outside the cells): the cell clicked becomes the
     * anchor and the lead, also the cell a Ctrl+click unselects, which the
     * widget does not report.
     */
    private void onSelection(Event event) {
        int clicked = ctrlClickRow;
        ctrlClickRow = -1;
        // the selected cells are the selection now (T183)
        shared = null;
        leadRow = anchorRow = clicked >= 0 ? clicked : rowOf(event.item instanceof GalleryItem item ? item : null);
        publishSelection(selectedRows(), leadRow);
    }

    /**
     * Publishes {@code rows} (ascending), with the item of the lead cell as
     * the active item, and has the results table follow them (task T106,
     * legacy {@code GalleryListener}): the selected cells, or every row of a
     * selection larger than the cells the gallery holds (task T183). As in the
     * results table (task T151), the lead cell a Ctrl+click just took out of
     * the selection is still the active item while other cells remain: the
     * legacy gallery added its lead back to the rows of the table, whose
     * viewers showed the lead row ({@code GalleryListener.java:54-57});
     * without cells, the empty selection.
     */
    private void publishSelection(int[] rows, int lead) {
        // the items of the selected rows of the result set the gallery lists (T168)
        SelectionContext context = SelectionCarry.contextOf(rendered, rows, lead, part.getElementId(), null);
        setPartSelection(context);
        // the shared key too, like ResultsTablePart: the UiEventsAddon takes
        // the selections of the active part of the window only (T253), and the
        // content viewers must not miss a selection the gallery publishes
        // while another part is the active one
        application.getContext().set(UiEventTopics.SELECTION_KEY, context);
        ResultSelectionLink.selected(selectionLink, renderedGeneration(), rows, lead, context);
    }

    /** Generation of the result set the gallery lists, or -1. */
    private long renderedGeneration() {
        ResultSet shown = rendered;
        return shown == null ? -1 : shown.generation();
    }

    /** Makes {@code selection} the selection of this part (e4 replays it when the part is activated). */
    private void setPartSelection(SelectionContext selection) {
        partSelection = selection;
        selectionService.setSelection(selection);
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

    /**
     * Rows of the selected cells, ascending, as positions in the result set
     * the gallery lists (task T168).
     */
    private int[] selectedRows() {
        if (gallery == null || gallery.isDisposed()) {
            return new int[0];
        }
        int[] rows = Arrays.stream(gallery.getSelection()).mapToInt(GalleryPart::rowOf).distinct().toArray();
        return SelectionCarry.inRange(rows, rendered);
    }

    /**
     * The rows the menu, the keys and a new listing act on, ascending, as
     * positions in the result set the gallery lists (task T183): every row of
     * the selection the lead cell stands for above
     * {@link #MAX_SELECTED_CELLS} ({@link GalleryRows#actedOn}; its rows are
     * positions in that result set, which a new listing forgets), otherwise
     * the rows of the selected cells. Not a copy: the caller does not change
     * it.
     */
    private int[] actedRows() {
        return GalleryRows.actedOn(selectedRows(), shared, renderedGeneration());
    }

    /** The item a cell shows (its row in the result set the gallery lists), or {@code null}. */
    private ItemId itemOf(GalleryItem cell) {
        int row = rowOf(cell);
        ResultSet shown = rendered;
        if (shown == null || row < 0 || row >= shown.size()) {
            return null;
        }
        IItemId itemId = shown.result().getItem(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    /**
     * The bookmark icon a cell draws before the name (task T171, legacy
     * {@code GalleryCellRenderer.java:104-109}): the color of the bookmark of
     * its item, or a slice per bookmark, the default color for a bookmark
     * without one; {@code null} without bookmarks. Keeps on the cell the names
     * its tooltip lists ({@link #BOOKMARK_NAMES_KEY}, legacy
     * {@code Util.concatStrings(names, true)}) and the icon
     * ({@link #BOOKMARK_ICON_KEY}). Renderer callback, UI thread.
     */
    private Image bookmarkIconOf(GalleryItem cell) {
        Image icon = null;
        String names = null;
        if (cell.getData() instanceof IItemId itemId && sessionManager.getSession() != null) {
            List<String> bookmarks = bookmarkService
                    .getBookmarksOf(new ItemId(itemId.getSourceId(), itemId.getId()));
            if (!bookmarks.isEmpty()) {
                List<Integer> colors = new ArrayList<>(bookmarks.size());
                List<String> escaped = new ArrayList<>(bookmarks.size());
                for (String name : bookmarks) {
                    colors.add(BookmarkColors.orDefault(bookmarkService.getColor(name)));
                    escaped.add(name.replace("|", "||"));
                }
                icon = bookmarkIcons.get(colors, gallery.getForeground().getRGB());
                names = String.join(" | ", escaped);
            }
        }
        cell.setData(BOOKMARK_NAMES_KEY, names);
        cell.setData(BOOKMARK_ICON_KEY, icon);
        return icon;
    }

    /**
     * Label row of a cell, in the coordinates of the gallery: the name with
     * the bookmark icon before it, where the tooltip lists the bookmarks
     * (task T171). Empty for a cell of another gallery. UI thread.
     */
    public static Rectangle labelBounds(GalleryItem cell) {
        if (cell.getParent().getItemRenderer() instanceof CheckBoxItemRenderer renderer) {
            return renderer.labelBounds(cell.getBounds());
        }
        return new Rectangle(0, 0, 0, 0);
    }

    /**
     * The tooltip of the gallery (task T171, legacy
     * {@code GalleryCellRenderer.java:107-108}, where the name label has it):
     * the bookmarks of the item of the cell whose label row is under the
     * pointer, none elsewhere or without bookmarks.
     */
    private void onMouseMove(Event event) {
        GalleryItem cell = gallery.getItem(new Point(event.x, event.y));
        String tip = null;
        if (cell != null && cell.getParentItem() != null && labelBounds(cell).contains(event.x, event.y)
                && cell.getData(BOOKMARK_NAMES_KEY) instanceof String names) {
            tip = names;
        }
        if (!Objects.equals(tip, gallery.getToolTipText())) {
            gallery.setToolTipText(tip);
        }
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
        ItemId apiId = item == null || item.getParentItem() == null ? null : itemOf(item);
        if (apiId == null || !CheckBoxItemRenderer.checkBoxBounds(item.getBounds()).contains(event.x, event.y)) {
            return;
        }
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
     * the listeners of the table, {@code GalleryListener.java:95-99}), over
     * every row of the selection (task T183, {@link #actedRows}), and Ctrl+A
     * (task T183, {@link #selectEveryCell}). The navigation keys are handled
     * before the widget by {@link #onNavigationKey}; Enter stays with the
     * widget.
     */
    private void onKeyDown(Event event) {
        if (sessionManager.getSession() == null) {
            return;
        }
        // the selected rows of the result set the gallery lists (T168)
        if (ResultKeyActions.handle(event, new ResultKeyActions.Target(actedRows(), rendered, this::redrawGallery),
                bookmarkService, sessionManager, uiSync)) {
            return;
        }
        if (SelectAllKey.matches(event)) {
            // the Nebula Gallery has no such key (T183)
            event.doit = false;
            selectEveryCell();
        }
    }

    /**
     * Ctrl+A of the gallery (task T183, inventory GA-09; legacy
     * {@code GalleryTable.selectAll}, {@code GalleryTable.java:128-132}):
     * highlights every row of the result set the gallery lists, painted or
     * not, and publishes them as a selection by the user does, so the results
     * table follows them ({@code GalleryListener.java:38-58}; the table
     * highlights every row at once). Up to {@link #MAX_SELECTED_CELLS} rows
     * every cell is selected; above that the lead cell stands for them
     * ({@link GalleryRows.Shared}, DV-25). The lead and the anchor stay, as the
     * legacy {@code selectAll} keeps them; without a lead, the first cell is
     * the lead, where the lead of the legacy gallery starts. The gallery does
     * not scroll. With every row highlighted already nothing changes, as the
     * legacy {@code selectAll} of a table whose rows are all selected sends no
     * selection event. UI thread.
     */
    private void selectEveryCell() {
        ResultSet shown = rendered;
        GalleryItem group = group();
        if (shown == null || shown.size() == 0 || group == null || searchService.getCurrent() == null
                || actedRows().length == shown.size()) {
            return;
        }
        int size = shown.size();
        int[] rows = SelectionCarry.allRows(size);
        int lead = leadRow >= 0 && leadRow < size ? leadRow : 0;
        int anchor = anchorRow >= 0 && anchorRow < size ? anchorRow : lead;
        shared = GalleryRows.sharedOf(shown.generation(), rows, MAX_SELECTED_CELLS);
        selectRows(group, GalleryRows.cellsOf(rows, lead, shared), anchor, -1);
        leadRow = lead;
        anchorRow = anchor;
        publishSelection(rows, lead);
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
     * stays with the widget, which toggles the cell; the cell is kept for the
     * selection event that follows ({@link #ctrlClickRow}).
     */
    private void beforeMouseUp(Event event) {
        if (event.widget != gallery || gallery.isDisposed() || event.button != 1) {
            return;
        }
        if ((event.stateMask & SWT.MOD1) != 0) {
            int clicked = rowOf(gallery.getItem(new Point(event.x, event.y)));
            GalleryItem group = group();
            if (shared != null && shared.generation() == renderedGeneration() && clicked >= 0 && group != null) {
                // T183: the cell goes out of (or into) the selection its lead cell stands
                // for, as the legacy toggles it in the whole selection; the widget, which
                // holds only the lead cell, would toggle it in that cell alone
                event.type = SWT.None;
                toggleInShared(group, clicked);
                return;
            }
            ctrlClickRow = clicked;
            // only for the selection event of this mouse up
            gallery.getDisplay().asyncExec(() -> ctrlClickRow = -1);
            return;
        }
        GalleryItem group = group();
        GalleryItem cell = gallery.getItem(new Point(event.x, event.y));
        int row = rowOf(cell);
        if (group == null || row < 0) {
            return;
        }
        boolean extend = (event.stateMask & SWT.SHIFT) != 0;
        // T183: a click on the lead cell that stands for a larger selection
        // selects that cell alone, which the widget, holding only that cell,
        // leaves as it is, without a selection event
        if (extend || ((gallery.getSelectionCount() > 1 || shared != null) && gallery.isCellSelected(cell))) {
            event.type = SWT.None;
            moveLead(group, row, extend);
        }
    }

    /**
     * Mouse-down of the gallery (display filter, task T183), before the
     * widget, which selects on the right mouse down the cell under the pointer
     * alone when it is not selected: a right click on a cell of the selection
     * the lead cell stands for keeps that selection, as a right click on a
     * selected cell does (the legacy gallery shows every cell of it selected),
     * so the menu acts on every row of it. The cell stands for the selection
     * from then on; the lead, the anchor and the published selection stay.
     */
    private void beforeMouseDown(Event event) {
        GalleryRows.Shared selection = shared;
        if (event.widget != gallery || gallery.isDisposed() || event.button != 3 || selection == null
                || selection.generation() != renderedGeneration()) {
            return;
        }
        GalleryItem cell = gallery.getItem(new Point(event.x, event.y));
        int row = rowOf(cell);
        GalleryItem group = group();
        if (group != null && row >= 0 && selection.contains(row) && !gallery.isCellSelected(cell)) {
            int count = group.getItemCount();
            gallery.select(new GalleryItem[] { cell },
                    anchorRow >= 0 && anchorRow < count ? group.getItem(anchorRow) : null);
        }
    }

    /**
     * A Ctrl+click on the cell of {@code row} while the lead cell stands for a
     * larger selection (task T183; legacy {@code GalleryTable.changeSelection}
     * with toggle, {@code GalleryTable.java:43-58}): the row goes out of the
     * selection when it is in it, and into it otherwise; it becomes the lead
     * and the anchor, and the selection is published. Above
     * {@link #MAX_SELECTED_CELLS} rows the cell of the row stands for the
     * selection when it is in it, and no cell when the click took it out (its
     * item is still the active item, as after a Ctrl+click in the table, task
     * T151). UI thread.
     */
    private void toggleInShared(GalleryItem group, int row) {
        int[] before = shared.rows();
        int at = Arrays.binarySearch(before, row);
        int[] rows;
        if (at >= 0) {
            rows = new int[before.length - 1];
            System.arraycopy(before, 0, rows, 0, at);
            System.arraycopy(before, at + 1, rows, at, before.length - at - 1);
        } else {
            int insert = -at - 1;
            rows = new int[before.length + 1];
            System.arraycopy(before, 0, rows, 0, insert);
            rows[insert] = row;
            System.arraycopy(before, insert, rows, insert + 1, before.length - insert);
        }
        anchorRow = leadRow = row;
        shared = GalleryRows.sharedOf(renderedGeneration(), rows, MAX_SELECTED_CELLS);
        // the row taken out keeps no cell; the row put in stands for the selection
        int[] cells = GalleryRows.cellsOf(rows, row, shared);
        selectRows(group, cells, row, -1);
        publishSelection(rows, row);
    }

    /**
     * Moves the lead to {@code row} and publishes the selection: with
     * {@code extend} (and an anchor) the cells from the anchor to it are
     * selected, otherwise that cell alone, which becomes the anchor (legacy
     * {@code GalleryTable.changeSelection}). A range of more than
     * {@link #MAX_SELECTED_CELLS} cells selects only the lead cell.
     */
    private void moveLead(GalleryItem group, int row, boolean extend) {
        // the selected cells are the selection now (T183)
        shared = null;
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
        publishSelection(selectedRows(), row);
    }

    /** Double click: opens the item of the cell externally (task T127). */
    private void onDoubleClick(Event event) {
        GalleryItem item = event.button == 1 ? gallery.getItem(new Point(event.x, event.y)) : null;
        ItemId itemId = item == null || item.getParentItem() == null ? null : itemOf(item);
        if (itemId != null) {
            ExternalOpenUi.openItem(gallery.getShell(), itemId, sessionManager);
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
        if (gallery == null || gallery.isDisposed()) {
            return;
        }
        if (generation != renderedGeneration()) {
            // rows of the result set the gallery lists next: selected once it
            // is listed (T168)
            ResultSet current = searchService.getCurrent();
            if (current != null && current.generation() == generation) {
                pendingLink = new ResultSelectionLink.LinkedRows(generation, rows, lead, selection);
            }
            return;
        }
        follow(rows, lead, selection);
    }

    /**
     * Selects the rows the table selected in the result set the gallery lists
     * (at most {@link #MAX_SELECTED_CELLS}, otherwise the lead row alone, which
     * stands for them all, task T183, or no cell when the lead row is not one
     * of them, as after a Ctrl+click in the table that took it out:
     * {@link GalleryRows#cellsOf}), scrolled to the lead row, which becomes
     * the anchor, and keeps the item selection the table published as the
     * selection of this part (task T106).
     */
    private void follow(int[] rows, int lead, SelectionContext selection) {
        GalleryItem group = group();
        if (group == null) {
            return;
        }
        int count = group.getItemCount();
        shared = GalleryRows.sharedOf(renderedGeneration(), rows, MAX_SELECTED_CELLS);
        int[] shown = GalleryRows.cellsOf(rows, lead, shared);
        int newLead = lead >= 0 && lead < count ? lead : shown.length > 0 ? shown[0] : -1;
        selectRows(group, shown, newLead, newLead);
        anchorRow = leadRow = newLead;
        setPartSelection(selection);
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
     * bookmark manager): the cells redraw their check boxes (task T106) and
     * their bookmark icons, with new images for the colors (task T171).
     */
    private void onBookmarksChanged(Object payload) {
        uiSync.asyncExec(() -> {
            renewBookmarkIcons();
            redrawGallery();
        });
    }

    /**
     * Replaces the bookmark icons of the cells, disposing the ones drawn so
     * far: the cells take new ones when they are drawn next. UI thread.
     */
    private void renewBookmarkIcons() {
        if (gallery == null || gallery.isDisposed()) {
            return;
        }
        BookmarkIcons previous = bookmarkIcons;
        bookmarkIcons = new BookmarkIcons(gallery.getDisplay());
        if (previous != null) {
            previous.dispose();
        }
    }

    /** New active result (search/filter/sort): the gallery lists it on the UI thread ({@link #list}). */
    private void onResultsChanged(Long generation) {
        if (gallery == null || gallery.isDisposed() || generation == null) {
            return;
        }
        uiSync.asyncExec(() -> {
            // the active result set when the gallery gets to it: a newer one
            // makes the older events no-ops, and a case close empties the
            // gallery (onCaseClosed)
            ResultSet current = searchService.getCurrent();
            if (!gallery.isDisposed() && current != null && current != rendered) {
                list(current);
            }
        });
    }

    /**
     * Rebuilds the virtual gallery over {@code next}, which clears its
     * selection (task T168): the results table decides what stays highlighted
     * and the gallery selects the rows it gets from it, already here when the
     * table listed {@code next} first. Without the table, the gallery keeps
     * highlighted what the table would ({@link SelectionCarry#carry}). UI
     * thread.
     */
    private void list(ResultSet next) {
        ResultSet previous = rendered;
        ResultSelectionLink.LinkedRows linked = pendingLink;
        pendingLink = null;
        if (linked != null && linked.generation() != next.generation()) {
            linked = null;
        }
        // every row of the selection, also above the cells the gallery holds (T183)
        int[] highlighted = linked != null || ResultSelectionLink.followsLeader(selectionLink) ? new int[0]
                : actedRows();
        int lead = Arrays.binarySearch(highlighted, leadRow) >= 0 ? leadRow : -1;
        SelectionCarry.Carried carried = highlighted.length == 0 ? null
                : SelectionCarry.carry(previous, highlighted, lead, next);

        galleryEpoch++;
        // the cells of the new listing ask for their decodes in a set of their own (T189)
        pendingDecodes = ConcurrentHashMap.newKeySet();
        disposeAllImages();
        anchorRow = leadRow = -1;
        shared = null;
        rendered = next;
        // reset the virtual group: clearAll invalidates cached tiles, clears
        // the selection, and the next paint re-asks the group item count
        gallery.setItemCount(0);
        gallery.setItemCount(1);
        gallery.clearAll();
        gallery.redraw();

        if (linked != null) {
            follow(linked.rows(), linked.lead(), linked.selection());
        } else if (carried != null) {
            keepHighlighted(next, carried);
        }
    }

    /**
     * The gallery without the results table: highlights the rows
     * {@link #list} carried to {@code next} (at most
     * {@link #MAX_SELECTED_CELLS}, otherwise the lead row alone, which stands
     * for them all, task T183) and publishes their items when they changed
     * (task T168). UI thread.
     */
    private void keepHighlighted(ResultSet next, SelectionCarry.Carried carried) {
        shared = GalleryRows.sharedOf(next.generation(), carried.rows(), MAX_SELECTED_CELLS);
        int[] rows = GalleryRows.cellsOf(carried.rows(), carried.lead(), shared);
        GalleryItem group = group();
        if (group != null && rows.length > 0) {
            selectRows(group, rows, carried.lead(), carried.lead());
            anchorRow = leadRow = carried.lead();
        }
        // every carried row, also above the cells the gallery holds (T183)
        SelectionContext context = SelectionCarry.contextOf(next, carried.rows(), carried.lead(), part.getElementId(),
                partSelection);
        if (context != partSelection) {
            setPartSelection(context);
            application.getContext().set(UiEventTopics.SELECTION_KEY, context);
        }
    }

    private void onCaseClosed(Object payload) {
        uiSync.asyncExec(() -> {
            if (gallery != null && !gallery.isDisposed()) {
                galleryEpoch++;
                disposeAllImages();
                gallery.setItemCount(0);
                rendered = null;
                pendingLink = null;
                // a view or part made in the next case takes no selection of this one (T256)
                ResultSelectionLink.caseClosed();
                shared = null;
                anchorRow = leadRow = -1;
                // drop the part's own selection too: e4 replays a part's last
                // selection when the part is tracked again
                setPartSelection(null);
                renewBookmarkIcons();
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
    private void onCaseReloaded(Object payload) {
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
                for (GalleryItem user : imageUsers.getOrDefault(entry.getKey(), List.of())) {
                    try {
                        if (!user.isDisposed() && user.getImage() == entry.getValue()) {
                            user.setImage(null);
                        }
                    } catch (org.eclipse.swt.SWTException e) {
                        // item disposed concurrently with the part: ignore
                    }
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
        pendingDecodes = ConcurrentHashMap.newKeySet();
    }

    @PreDestroy
    public void dispose() {
        // T195: no event reaches the part any more
        if (subscriptions != null) {
            subscriptions.close();
        }
        galleryEpoch++;
        shutdownDecoder();
        disposeAllImages();
        disposeIcon(zoomInIcon);
        disposeIcon(zoomOutIcon);
        if (bookmarkIcons != null) {
            bookmarkIcons.dispose();
        }
        // T189: the folder and type icons and the notice color of a dark theme
        if (galleryIcons != null) {
            galleryIcons.dispose();
        }
        if (darkWarning != null) {
            darkWarning.dispose();
        }
    }

    private static void disposeIcon(Image icon) {
        if (icon != null && !icon.isDisposed()) {
            icon.dispose();
        }
    }
}
