package iped.rcp.views.filters;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.filters.AppliedFilters;
import iped.rcp.core.filters.AppliedFilters.Filter;
import iped.rcp.core.filters.AppliedFilters.Filterer;
import iped.rcp.core.filters.SimilarityReference;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.common.SwtImageData;

/**
 * The list of the applied filters of the filters panel (task T235, inventory
 * FI-14): the legacy tree of the "Filters" panel ({@code FiltersPanel.java:
 * 80-127}, {@code FiltersTreeModel.java:19-71},
 * {@code CheckBoxTreeCellRenderer.java:58-100}) on an SWT {@link Tree}, from
 * the model of the core ({@link AppliedFilters}).
 *
 * <ul>
 * <li>A node for each filterer, by its name. A filterer with filters shows the
 * checked box as the image of its node, on the alert color of the legacy
 * ({@value #ALERT_RED}, {@value #ALERT_GREEN}, {@value #ALERT_BLUE}), and its
 * filters as children; the node of a filter of a similarity search shows the
 * thumbnail of its reference, scaled to {@value #ICON_SIZE} x
 * {@value #ICON_SIZE} by area averaging as the legacy scales it
 * ({@code getScaledInstance(16, 16, SCALE_SMOOTH)}), decoded in a Job through
 * the headless boundary ({@link AwtImages}, task T122).</li>
 * <li>A click on the box, or the space bar on a filterer with filters, takes
 * its filters out ({@link Actions#clear}), as the legacy check box does.</li>
 * <li>The right button, or the menu key, asks the menu of the node
 * ({@link Actions#openMenu}).</li>
 * <li>A filterer with filters shows them at once, unless the user collapsed
 * it; the legacy tree shows them once the user expands the node (inventory
 * divergence DV-130).</li>
 * </ul>
 * Each node keeps its filterer or its filter in its data
 * ({@link #FILTERER_KEY}, {@link #FILTER_KEY}), for the SWTBot tests. UI
 * thread only.
 */
public final class AppliedFiltersTree {

    /** Data key of the node of a filterer: its {@link Filterer}. */
    public static final String FILTERER_KEY = "iped.rcp.views.filters.applied.filterer";

    /** Data key of the node of a filter: its {@link Filter}. */
    public static final String FILTER_KEY = "iped.rcp.views.filters.applied.filter";

    /** The alert color of a filterer with filters (legacy {@code CheckBoxTreeCellRenderer.ENABLED_BK_COLOR}). */
    public static final int ALERT_RED = 255;
    public static final int ALERT_GREEN = 150;
    public static final int ALERT_BLUE = 150;

    /** The size of the images of the nodes (the legacy thumbnails of the references). */
    public static final int ICON_SIZE = 16;

    /** What the list does for the panel. */
    public interface Actions {

        /** Takes the filters of {@code filterer} out and lists again. */
        void clear(Filterer filterer);

        /**
         * Opens the menu of {@code node}, a {@link Filterer} or a
         * {@link Filter}, at {@code location} (display coordinates).
         */
        void openMenu(Object node, Point location);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(AppliedFiltersTree.class);

    /** Name of the system Job that decodes a thumbnail (not shown to the user). */
    private static final String THUMBNAIL_JOB = "applied-filter-thumbnail";

    private final Tree tree;
    private final UISynchronize uiSync;
    private final Actions actions;
    private final Color alert;
    /** The checked box of a filterer with filters. */
    private final Image box;

    /** The filterers shown, to show them again once a thumbnail is decoded. */
    private List<Filterer> shown = List.of();

    /** The ids of the filterers with filters the user collapsed. */
    private final Set<String> collapsed = new HashSet<>();

    /** The thumbnail of the reference shown for each slot of a similarity search. */
    private final Map<String, Thumbnail> thumbnails = new HashMap<>();

    /** The reference whose thumbnail is being decoded, for each slot. */
    private final Map<String, SimilarityReference> decoding = new HashMap<>();

    /** A decoded thumbnail: its reference and its image, {@code null} when it does not decode. */
    private record Thumbnail(SimilarityReference reference, Image image) {

        void dispose() {
            if (image != null) {
                image.dispose();
            }
        }
    }

    /**
     * Creates the tree, empty, in {@code parent}, whose layout is a
     * {@code GridLayout}.
     */
    AppliedFiltersTree(Composite parent, String widgetId, UISynchronize uiSync, Actions actions) {
        this.uiSync = uiSync;
        this.actions = actions;
        tree = new Tree(parent, SWT.SINGLE | SWT.FULL_SELECTION | SWT.H_SCROLL | SWT.V_SCROLL | SWT.BORDER);
        tree.setData(SearchBarPart.SWTBOT_KEY, widgetId);
        alert = new Color(tree.getDisplay(), ALERT_RED, ALERT_GREEN, ALERT_BLUE);
        box = new Image(tree.getDisplay(), checkedBox());
        tree.addListener(SWT.MouseDown, this::onMouseDown);
        tree.addListener(SWT.KeyDown, this::onKeyDown);
        tree.addListener(SWT.MenuDetect, this::onMenuDetect);
        tree.addListener(SWT.Collapse, event -> {
            if (event.item != null && event.item.getData(FILTERER_KEY) instanceof Filterer filterer) {
                collapsed.add(filterer.id());
            }
        });
        tree.addListener(SWT.Expand, event -> {
            if (event.item != null && event.item.getData(FILTERER_KEY) instanceof Filterer filterer) {
                collapsed.remove(filterer.id());
            }
        });
        tree.addListener(SWT.Dispose, event -> {
            thumbnails.values().forEach(Thumbnail::dispose);
            thumbnails.clear();
            decoding.clear();
            box.dispose();
            alert.dispose();
        });
    }

    /** The tree. */
    public Tree getTree() {
        return tree;
    }

    /**
     * Shows {@code filterers}, keeping the nodes, the selection and the
     * scroll of the list where they stay the same.
     */
    void show(List<Filterer> filterers) {
        if (tree.isDisposed()) {
            return;
        }
        shown = List.copyOf(filterers);
        tree.setRedraw(false);
        try {
            TreeItem[] items = tree.getItems();
            for (int i = 0; i < shown.size(); i++) {
                fill(i < items.length ? items[i] : new TreeItem(tree, SWT.NONE), shown.get(i));
            }
            for (int i = shown.size(); i < items.length; i++) {
                items[i].dispose();
            }
        } finally {
            tree.setRedraw(true);
        }
        forgetThumbnails();
    }

    /** The node of {@code filterer}: its name, its box and its filters. */
    private void fill(TreeItem item, Filterer filterer) {
        boolean active = filterer.hasFilters();
        item.setText(filterer.name());
        item.setData(FILTERER_KEY, filterer);
        item.setImage(active ? box : null);
        item.setBackground(active ? alert : null);
        // the text of the legacy cell stays black on the alert color, also in a dark theme
        item.setForeground(active ? tree.getDisplay().getSystemColor(SWT.COLOR_BLACK) : null);
        List<Filter> filters = filterer.filters();
        TreeItem[] children = item.getItems();
        if (children.length != filters.size()) {
            item.removeAll();
            children = new TreeItem[0];
        }
        for (int i = 0; i < filters.size(); i++) {
            Filter filter = filters.get(i);
            TreeItem child = i < children.length ? children[i] : new TreeItem(item, SWT.NONE);
            child.setText(filter.label());
            child.setData(FILTER_KEY, filter);
            child.setImage(thumbnailOf(filter));
        }
        if (!active) {
            // the filters it gets later show at once again
            collapsed.remove(filterer.id());
        } else if (!collapsed.contains(filterer.id()) && !item.getExpanded()) {
            item.setExpanded(true);
        }
    }

    /** The thumbnail of the reference of {@code filter}, once decoded; {@code null} meanwhile and without one. */
    private Image thumbnailOf(Filter filter) {
        SimilarityReference reference = filter.reference();
        if (reference == null) {
            return null;
        }
        Thumbnail thumbnail = thumbnails.get(reference.slot());
        if (thumbnail != null && thumbnail.reference().sameAs(reference)) {
            return thumbnail.image();
        }
        decode(reference);
        return null;
    }

    /** Decodes the thumbnail of {@code reference} in a Job, unless it is being decoded. */
    private void decode(SimilarityReference reference) {
        SimilarityReference pending = decoding.get(reference.slot());
        if (pending != null && pending.sameAs(reference)) {
            return;
        }
        decoding.put(reference.slot(), reference);
        Job job = Job.create(THUMBNAIL_JOB, (IProgressMonitor monitor) -> {
            ImageData data = thumbnailData(reference);
            uiSync.asyncExec(() -> decoded(reference, data));
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /**
     * The thumbnail of {@code reference} scaled to the size of the images of
     * the nodes, or {@code null} without one or when it does not decode.
     * Worker thread.
     */
    private static ImageData thumbnailData(SimilarityReference reference) {
        byte[] thumbnail = reference.thumbnail();
        if (thumbnail == null || thumbnail.length == 0) {
            return null;
        }
        try {
            ArgbImage decoded = AwtImages.decode(thumbnail);
            return decoded == null ? null
                    : SwtImageData.scaledTo(SwtImageData.toImageData(decoded), ICON_SIZE, ICON_SIZE);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not decode the thumbnail of the similarity reference {}: {}", reference.name(),
                    e.toString());
            return null;
        }
    }

    /** The thumbnail of {@code reference} was decoded: shown, unless another reference was asked meanwhile. */
    private void decoded(SimilarityReference reference, ImageData data) {
        if (tree.isDisposed()) {
            return;
        }
        SimilarityReference pending = decoding.get(reference.slot());
        if (pending == null || !pending.sameAs(reference)) {
            return;
        }
        decoding.remove(reference.slot());
        Thumbnail old = thumbnails.put(reference.slot(),
                new Thumbnail(reference, data == null ? null : new Image(tree.getDisplay(), data)));
        if (old != null) {
            old.dispose();
        }
        show(shown);
    }

    /** Disposes the thumbnails of the references no longer shown. */
    private void forgetThumbnails() {
        Map<String, SimilarityReference> wanted = new HashMap<>();
        for (Filterer filterer : shown) {
            for (Filter filter : filterer.filters()) {
                if (filter.reference() != null) {
                    wanted.put(filter.reference().slot(), filter.reference());
                }
            }
        }
        thumbnails.entrySet().removeIf(entry -> {
            SimilarityReference reference = wanted.get(entry.getKey());
            if (reference == null || !entry.getValue().reference().sameAs(reference)) {
                entry.getValue().dispose();
                return true;
            }
            return false;
        });
        decoding.keySet().removeIf(slot -> !wanted.containsKey(slot));
    }

    /** A click on the box of a filterer with filters takes its filters out. */
    private void onMouseDown(Event event) {
        if (event.button != 1) {
            return;
        }
        TreeItem item = tree.getItem(new Point(event.x, event.y));
        if (item != null && item.getData(FILTERER_KEY) instanceof Filterer filterer && filterer.hasFilters()
                && item.getImage() != null && item.getImageBounds(0).contains(event.x, event.y)) {
            actions.clear(filterer);
        }
    }

    /** The space bar on a filterer with filters takes its filters out, as a click on its box. */
    private void onKeyDown(Event event) {
        if (event.character != ' ') {
            return;
        }
        TreeItem[] selection = tree.getSelection();
        if (selection.length == 1 && selection[0].getData(FILTERER_KEY) instanceof Filterer filterer
                && filterer.hasFilters()) {
            event.doit = false;
            actions.clear(filterer);
        }
    }

    /** The menu of the node under the mouse, or of the selected node for the menu key. */
    private void onMenuDetect(Event event) {
        event.doit = false;
        TreeItem item;
        Point location;
        if (event.detail == SWT.MENU_KEYBOARD) {
            TreeItem[] selection = tree.getSelection();
            item = selection.length == 1 ? selection[0] : null;
            if (item == null) {
                return;
            }
            Rectangle bounds = item.getBounds();
            location = tree.toDisplay(bounds.x, bounds.y + bounds.height);
        } else {
            item = tree.getItem(tree.toControl(event.x, event.y));
            location = new Point(event.x, event.y);
        }
        if (item == null) {
            return;
        }
        tree.setSelection(item);
        Object node = item.getData(FILTERER_KEY) != null ? item.getData(FILTERER_KEY) : item.getData(FILTER_KEY);
        if (node != null) {
            actions.openMenu(node, location);
        }
    }

    /**
     * The checked box: a white square with a dark border and a black check
     * mark, on a transparent background, {@value #ICON_SIZE} x
     * {@value #ICON_SIZE}.
     */
    static ImageData checkedBox() {
        RGB transparent = new RGB(255, 0, 255);
        PaletteData palette = new PaletteData(new RGB[] { transparent, new RGB(255, 255, 255), new RGB(96, 96, 96),
                new RGB(0, 0, 0) });
        ImageData data = new ImageData(ICON_SIZE, ICON_SIZE, 8, palette);
        data.transparentPixel = 0;
        for (int y = 2; y <= 14; y++) {
            for (int x = 2; x <= 14; x++) {
                data.setPixel(x, y, x == 2 || x == 14 || y == 2 || y == 14 ? 2 : 1);
            }
        }
        // the check mark, two pixels thick: down to (7, 11), then up to (12, 6)
        for (int x = 4; x <= 12; x++) {
            int y = x <= 7 ? x + 4 : 18 - x;
            data.setPixel(x, y, 3);
            data.setPixel(x, y - 1, 3);
        }
        return data;
    }
}
