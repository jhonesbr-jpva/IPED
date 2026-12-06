package iped.rcp.viewers.image;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.lucene.index.FieldInfos;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.jface.resource.LocalResourceManager;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowData;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Scale;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.AgeEstimationConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.FaceRecognitionConfig;
import iped.engine.data.IPEDMultiSource;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ViewFilterState;
import iped.rcp.core.items.ViewFilterState.Filter;
import iped.rcp.core.items.ViewFilterState.Scope;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.ViewerIcons;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * SWT image viewer of the preview (task T132, inventory VW-03, VW-12, VW-19,
 * VW-26, WS-07): the port of the legacy {@code iped.viewers.ImageViewer}
 * without AWT, for every {@code image/*} type.
 *
 * <ul>
 * <li>decoding in the load Job of the pipeline ({@link ImageDecoder}: the
 * legacy chain of readers, external converter and EXIF thumbnail, through
 * {@code AwtImages}); a content nothing decodes clears the panel (VW-19);</li>
 * <li>toolbar of the legacy viewer, with its art at 24 px: rotate left and
 * right, zoom in and out by 1.2, fit to window and to width, brightness, gray,
 * blur (the shared {@link ViewFilterState} of the preview), highlight the
 * detected faces and the age filter of their colors — the face buttons only
 * when the case or its configuration has face recognition or age estimation
 * ({@code ViewerController.notifyAppLoaded});</li>
 * <li>rotation, blur ({@code ImageUtil.blur} into at most 512 pixels), gray
 * and brightness rendered in a Job ({@link ImageRenderer}), then fitted to the
 * panel like a new image, except the brightness, which keeps zoom and
 * position;</li>
 * <li>face rectangles drawn by the {@code GC} over the image
 * ({@link FaceOverlay}); unlike the legacy {@code update()}, which fitted the
 * image again, turning the highlight of the faces or an age on or off only
 * redraws them, keeping zoom and position;</li>
 * <li>a video frame mosaic ({@code Frames=} JPEG comment) rearranged to the
 * size of the panel, again after every resize, debounced (VW-26);</li>
 * <li>"copy viewer image": the shown image over white, with its rectangles.</li>
 * </ul>
 * No hit navigation (legacy {@code getHitsSupported() == -1}); the toolbar row
 * is the viewer's own and follows the "show/hide toolbar" chrome.
 *
 * <p>
 * Threads: {@link #prepare} decodes and renders in the pipeline Job; tools
 * render in Jobs of their own, one at a time per viewer, and a render is only
 * installed if no newer content or render came meanwhile. Widgets and SWT
 * images live on the UI thread.
 */
public class ImageContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImageContentViewer.class);

    /** Prefix of the SWTBot ids of the image viewer widgets; the action name follows. */
    public static final String WIDGET_ID_PREFIX = "iped.rcp.viewers.image."; //$NON-NLS-1$

    public static final String ROTATE_LEFT = "rotate-left"; //$NON-NLS-1$
    public static final String ROTATE_RIGHT = "rotate-right"; //$NON-NLS-1$
    public static final String ZOOM_IN = "zoom-in"; //$NON-NLS-1$
    public static final String ZOOM_OUT = "zoom-out"; //$NON-NLS-1$
    public static final String FIT_WINDOW = "fit-window"; //$NON-NLS-1$
    public static final String FIT_WIDTH = "fit-width"; //$NON-NLS-1$
    public static final String GRAY = "gray-scale"; //$NON-NLS-1$
    public static final String BLUR = "blur-image"; //$NON-NLS-1$
    public static final String HIGHLIGHT_FACES = "highlight-faces"; //$NON-NLS-1$
    public static final String AGE = "age"; //$NON-NLS-1$
    public static final String BRIGHTNESS = "brightness"; //$NON-NLS-1$
    public static final String CANVAS = "canvas"; //$NON-NLS-1$
    public static final String TOOLBAR_ROW = "toolbar"; //$NON-NLS-1$

    /** Zoom step of the toolbar buttons. */
    static final double BUTTON_ZOOM = 1.2;
    /** Size of the toolbar art of the legacy viewer. */
    static final int ICON_SIZE = 24;
    /** Debounce of the mosaic rearrangement after a resize. */
    static final int RESIZE_DEBOUNCE_MS = 250;
    /** Debounce of the brightness slider. */
    static final int BRIGHTNESS_DEBOUNCE_MS = 40;

    /** What {@link #prepare} left for {@link #show}. */
    private record Prepared(long stamp, ImageDecoder.Decoded decoded, ImageRenderer.Rendered rendered,
            ImageRenderer.State state, boolean faceButton, boolean ageButton) {
    }

    /** Serializes the render Jobs of one viewer. */
    private final ISchedulingRule renderRule = new ISchedulingRule() {
        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    };

    private final int initialFitMode;

    private Display display;
    private ViewFilterState filters;
    private ICaseSessionManager sessions;
    private LocalResourceManager resources;
    private ViewerIcons icons;

    private Composite control;
    private Composite toolbarRow;
    private ImageCanvas canvas;
    private ToolItem grayItem;
    private ToolItem blurItem;
    private ToolBar facesBar;
    private ToolItem facesItem;
    private ToolBar ageBar;
    private ToolItem ageItem;
    private Scale brightness;

    private Runnable filterSubscription;
    private Runnable ageSubscription;

    /** Last size of the canvas, read by the load Job for the mosaic. */
    private volatile Point canvasSize = new Point(0, 0);
    /** What the last {@link #prepare} produced. */
    private volatile Prepared prepared;

    // UI thread state of the shown content
    private ImageDecoder.Decoded decoded;
    private Set<String> highlightTerms = Set.of();
    private ImageRenderer.Rendered rendered;
    private int rotation;
    private boolean highlightFaces;
    private boolean toolbarVisible = true;
    private boolean faceButtonEnabled;
    private boolean ageButtonEnabled;
    /** Bumped by every show and clear: renders of an older content are dropped. */
    private long generation;
    /** Bumped by every render request: only the newest render is installed. */
    private long renderSequence;
    private Job renderJob;
    private boolean resizePending;

    /** Capabilities of the face buttons, computed once per case source. */
    private volatile Object capabilitySource;
    private volatile boolean[] capabilities = { false, false };

    /** An image viewer that fits new images to the whole panel. */
    public ImageContentViewer() {
        this(ImageCanvas.FIT_WINDOW);
    }

    /** @param initialFitMode {@link ImageCanvas#FIT_WINDOW} or {@link ImageCanvas#FIT_WIDTH} */
    protected ImageContentViewer(int initialFitMode) {
        this.initialFitMode = initialFitMode;
    }

    @Override
    public String id() {
        return "image"; //$NON-NLS-1$
    }

    /** Every image type ({@code ImageViewer.isSupportedType}). */
    @Override
    public boolean supports(String mediaType) {
        return mediaType != null && mediaType.startsWith("image"); //$NON-NLS-1$
    }

    /** Prefix of the SWTBot ids of this viewer's widgets. */
    protected String widgetIdPrefix() {
        return WIDGET_ID_PREFIX;
    }

    /** SWTBot id of a widget of this viewer. */
    public final String widgetId(String suffix) {
        return widgetIdPrefix() + suffix;
    }

    // ------------------------------------------------------------------
    // control

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        this.display = viewerHost.getDisplay();
        this.filters = viewerHost.getService(ViewFilterState.class);
        this.sessions = viewerHost.getService(ICaseSessionManager.class);
        control = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        control.setLayout(layout);
        resources = new LocalResourceManager(JFaceResources.getResources(), control);
        icons = new ViewerIcons(ViewerIcons.VIEWER_RES_PATH, ICON_SIZE);

        toolbarRow = new Composite(control, SWT.NONE);
        RowLayout rowLayout = new RowLayout(SWT.HORIZONTAL);
        rowLayout.wrap = true;
        rowLayout.center = true;
        rowLayout.marginTop = 0;
        rowLayout.marginBottom = 0;
        rowLayout.spacing = 0;
        toolbarRow.setLayout(rowLayout);
        toolbarRow.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        toolbarRow.setData(AbstractViewerPart.SWTBOT_KEY, widgetId(TOOLBAR_ROW));
        createToolbar(toolbarRow);
        createExtraToolbar(toolbarRow);

        canvas = new ImageCanvas(control, initialFitMode);
        canvas.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        canvas.setData(AbstractViewerPart.SWTBOT_KEY, widgetId(CANVAS));
        canvas.addListener(SWT.Resize, event -> canvasResized());

        if (filters != null) {
            filterSubscription = filters.addListener((scope, filter, value) -> {
                if (scope == Scope.PREVIEW) {
                    runOnUi(this::filtersChanged);
                }
            });
        }
        ageSubscription = AgeFilterMenu.addListener(() -> runOnUi(this::updateOverlay));
        syncFilterButtons();
        setRowVisible(false);
        return control;
    }

    private void createToolbar(Composite row) {
        ToolBar bar = new ToolBar(row, SWT.FLAT | SWT.HORIZONTAL);
        separator(bar);
        button(bar, ROTATE_LEFT, SWT.PUSH, () -> rotate(-1));
        button(bar, ROTATE_RIGHT, SWT.PUSH, () -> rotate(1));
        separator(bar);
        button(bar, ZOOM_IN, SWT.PUSH, () -> canvasAction(() -> canvas.changeZoom(BUTTON_ZOOM, null)));
        button(bar, ZOOM_OUT, SWT.PUSH, () -> canvasAction(() -> canvas.changeZoom(1 / BUTTON_ZOOM, null)));
        button(bar, FIT_WINDOW, SWT.PUSH, () -> canvasAction(canvas::fitToWindow));
        button(bar, FIT_WIDTH, SWT.PUSH, () -> canvasAction(canvas::fitToWidth));
        separator(bar);

        // brightness: the slider of the legacy toolbar, with its icon
        Composite brightnessBox = new Composite(row, SWT.NONE);
        RowLayout boxLayout = new RowLayout(SWT.HORIZONTAL);
        boxLayout.center = true;
        boxLayout.marginLeft = 1;
        boxLayout.marginRight = 1;
        boxLayout.marginTop = 0;
        boxLayout.marginBottom = 0;
        boxLayout.spacing = 1;
        brightnessBox.setLayout(boxLayout);
        ImageDescriptor bright = icons.descriptor("bright", 12, 12); //$NON-NLS-1$
        if (bright != null) {
            Label icon = new Label(brightnessBox, SWT.NONE);
            icon.setImage(resources.create(bright));
        }
        brightness = new Scale(brightnessBox, SWT.HORIZONTAL);
        brightness.setMinimum(0);
        brightness.setMaximum(100);
        brightness.setIncrement(1);
        brightness.setPageIncrement(10);
        brightness.setSelection(0);
        brightness.setLayoutData(new RowData(60, SWT.DEFAULT));
        brightness.setData(AbstractViewerPart.SWTBOT_KEY, widgetId(BRIGHTNESS));
        brightness.addListener(SWT.Selection, event -> brightnessChanged());

        ToolBar filterBar = new ToolBar(row, SWT.FLAT | SWT.HORIZONTAL);
        separator(filterBar);
        grayItem = button(filterBar, GRAY, SWT.CHECK, () -> toggleFilter(Filter.GRAY));
        grayItem.setToolTipText(viewerText("ImageViewer.GrayScale")); //$NON-NLS-1$
        blurItem = button(filterBar, BLUR, SWT.CHECK, () -> toggleFilter(Filter.BLUR));
        blurItem.setToolTipText(viewerText("ImageViewer.Blur")); //$NON-NLS-1$

        facesBar = new ToolBar(row, SWT.FLAT | SWT.HORIZONTAL);
        facesItem = button(facesBar, HIGHLIGHT_FACES, SWT.CHECK, this::toggleHighlightFaces);
        facesItem.setToolTipText(viewerText("ImageViewer.HighlightFaces")); //$NON-NLS-1$
        setVisible(facesBar, false);

        ageBar = new ToolBar(row, SWT.FLAT | SWT.HORIZONTAL);
        ageItem = new ToolItem(ageBar, SWT.PUSH);
        ageItem.setText(AgeFilterMenu.buttonText());
        ageItem.setData(AbstractViewerPart.SWTBOT_KEY, widgetId(AGE));
        ageItem.addListener(SWT.Selection, event -> openAgeMenu());
        setVisible(ageBar, false);
    }

    /**
     * Adds the widgets of a subclass after the toolbar of the image viewer
     * (the page navigation of the TIFF viewer). UI thread, once.
     */
    protected void createExtraToolbar(Composite row) {
        // nothing in the image viewer
    }

    /** A legacy toolbar button with its 24 px art and SWTBot id. */
    protected final ToolItem button(ToolBar bar, String action, int style, Runnable run) {
        ToolItem item = new ToolItem(bar, style);
        ImageDescriptor descriptor = icons.descriptor(action);
        if (descriptor != null) {
            item.setImage(resources.create(descriptor));
        } else {
            item.setText(action);
        }
        item.setData(AbstractViewerPart.SWTBOT_KEY, widgetId(action));
        item.addListener(SWT.Selection, event -> run.run());
        return item;
    }

    /** A separator of the toolbar (the legacy toolbar drew its {@code separator} art there). */
    protected final void separator(ToolBar bar) {
        new ToolItem(bar, SWT.SEPARATOR);
    }

    /**
     * Shows or hides a widget of the toolbar row, and lays the viewer out again
     * (the row may wrap to another height).
     */
    protected final void setVisible(Control widget, boolean visible) {
        if (widget.getVisible() == visible) {
            return;
        }
        widget.setVisible(visible);
        Object data = widget.getLayoutData();
        if (data instanceof RowData rowData) {
            rowData.exclude = !visible;
        } else {
            RowData rowData = new RowData();
            rowData.exclude = !visible;
            widget.setLayoutData(rowData);
        }
        control.layout(true, true);
    }

    /** A text of the legacy viewer catalog. */
    protected static String viewerText(String key) {
        return Messages.getString(AgeFilterMenu.VIEWER_BUNDLE, key);
    }

    // ------------------------------------------------------------------
    // loading

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        prepared = null;
        ImageDecoder.Decoded content = decodeContent(input, monitor);
        if (monitor.isCanceled()) {
            return;
        }
        ImageRenderer.State state = initialState();
        ImageRenderer.Rendered result = content.image() == null ? null : ImageRenderer.render(content, state);
        boolean[] caps = capabilities();
        prepared = new Prepared(input.stamp(), content, result, state, caps[0], caps[1]);
    }

    /**
     * Decodes the content of {@code input} (in the load Job). The TIFF viewer
     * decodes the first page of the document instead.
     */
    protected ImageDecoder.Decoded decodeContent(ViewerInput input, IProgressMonitor monitor) {
        return ImageDecoder.decode(input.stream());
    }

    /** The state of a new content: no rotation, no brightness, the filters of the preview. */
    private ImageRenderer.State initialState() {
        Point size = canvasSize;
        return new ImageRenderer.State(0, isFilterOn(Filter.BLUR), isFilterOn(Filter.GRAY), 0, size.x, size.y);
    }

    private boolean isFilterOn(Filter filter) {
        return filters != null && filters.isEnabled(Scope.PREVIEW, filter);
    }

    @Override
    public void show(ViewerInput input) {
        Prepared ready = prepared;
        prepared = null;
        generation++;
        cancelRender();
        // legacy cleanState: the slider goes back to 0 for a new content
        brightness.setSelection(0);
        if (ready == null || ready.stamp() != input.stamp()) {
            rotation = 0;
            showContent(ImageDecoder.Decoded.NOTHING, null, Set.of());
            return;
        }
        faceButtonEnabled = ready.faceButton();
        ageButtonEnabled = ready.ageButton();
        rotation = ready.state().rotation();
        showContent(ready.decoded(), ready.rendered(), input.highlightTerms());
        ImageRenderer.State now = currentState();
        boolean mosaicMoved = ready.decoded().videoComment() != null
                && (ready.state().width() != now.width() || ready.state().height() != now.height());
        if (ready.rendered() != null
                && (now.blur() != ready.state().blur() || now.gray() != ready.state().gray() || mosaicMoved)) {
            // the filters or the panel changed while it loaded
            requestRender(true);
        }
    }

    /**
     * Shows another page of the same content (the TIFF viewer): the brightness
     * goes back to 0 and the rotation stays ({@code ImageViewer.cleanState(false)}).
     * UI thread.
     */
    protected final void showPage(ImageDecoder.Decoded content, ImageRenderer.Rendered render, Set<String> terms) {
        generation++;
        cancelRender();
        brightness.setSelection(0);
        showContent(content, render, terms);
    }

    /** The state a new page is rendered with: the rotation and the filters, no brightness. UI thread. */
    protected final ImageRenderer.State pageState() {
        Point size = canvasSize;
        return new ImageRenderer.State(rotation, isFilterOn(Filter.BLUR), isFilterOn(Filter.GRAY), 0, size.x,
                size.y);
    }

    /** Counter of the shown contents and pages: work for an older value is dropped. UI thread. */
    protected final long generation() {
        return generation;
    }

    /** Highlight terms of the shown input. UI thread. */
    protected final Set<String> highlightTerms() {
        return highlightTerms;
    }

    /** Installs decoded content and its first render. UI thread. */
    protected final void showContent(ImageDecoder.Decoded content, ImageRenderer.Rendered render, Set<String> terms) {
        decoded = content;
        highlightTerms = terms == null ? Set.of() : terms;
        rendered = null;
        // the row first, so that the image is fitted to the final size of the canvas
        setVisible(facesBar, faceButtonEnabled);
        setVisible(ageBar, highlightFaces && ageButtonEnabled);
        updateRowVisibility();
        if (render == null) {
            canvas.setOverlay(null);
            canvas.setImage(null);
        } else {
            install(render, true);
        }
    }

    @Override
    public void clear() {
        generation++;
        cancelRender();
        prepared = null;
        decoded = null;
        rendered = null;
        rotation = 0;
        highlightTerms = Set.of();
        if (brightness != null && !brightness.isDisposed()) {
            brightness.setSelection(0);
        }
        if (canvas != null && !canvas.isDisposed()) {
            canvas.setOverlay(null);
            canvas.setImage(null);
        }
        if (toolbarRow != null && !toolbarRow.isDisposed()) {
            updateRowVisibility();
        }
    }

    @Override
    public void dispose() {
        generation++;
        cancelRender();
        if (filterSubscription != null) {
            filterSubscription.run();
        }
        if (ageSubscription != null) {
            ageSubscription.run();
        }
        prepared = null;
        decoded = null;
        rendered = null;
    }

    // ------------------------------------------------------------------
    // rendering

    /** The state the tools set now. UI thread. */
    private ImageRenderer.State currentState() {
        Point size = canvasSize;
        int bright = brightness == null || brightness.isDisposed() ? 0 : brightness.getSelection();
        return new ImageRenderer.State(rotation, isFilterOn(Filter.BLUR), isFilterOn(Filter.GRAY), bright, size.x,
                size.y);
    }

    /**
     * Renders the shown content again with the current state in a Job and
     * installs it, fitted like a new image when {@code refit}. UI thread.
     */
    private void requestRender(boolean refit) {
        ImageDecoder.Decoded content = decoded;
        if (content == null || content.image() == null) {
            return;
        }
        ImageRenderer.State state = currentState();
        long gen = generation;
        long seq = ++renderSequence;
        cancelRender();
        Job job = Job.create("Render the image", (IProgressMonitor monitor) -> { //$NON-NLS-1$
            ImageRenderer.Rendered result;
            try {
                result = ImageRenderer.render(content, state);
            } catch (RuntimeException e) {
                LOGGER.warn("Could not render the image: {}", e.toString());
                return Status.OK_STATUS;
            }
            if (monitor.isCanceled()) {
                return Status.CANCEL_STATUS;
            }
            runOnUi(() -> {
                if (gen == generation && seq == renderSequence && !canvas.isDisposed()) {
                    install(result, refit);
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.setPriority(Job.INTERACTIVE);
        job.setRule(renderRule);
        renderJob = job;
        job.schedule();
    }

    /**
     * The brightness alone: applied to the last render, keeping zoom and
     * position ({@code ImageViewPanel.adjustBrightness}). UI thread.
     */
    private void requestBrightness() {
        ImageRenderer.Rendered base = rendered;
        if (base == null) {
            return;
        }
        int factor = brightness.getSelection();
        long gen = generation;
        long seq = ++renderSequence;
        cancelRender();
        Job job = Job.create("Adjust the image brightness", (IProgressMonitor monitor) -> { //$NON-NLS-1$
            ImageRenderer.Rendered result;
            try {
                result = ImageRenderer.withBrightness(base, factor);
            } catch (RuntimeException e) {
                LOGGER.warn("Could not adjust the image brightness: {}", e.toString());
                return Status.OK_STATUS;
            }
            if (monitor.isCanceled()) {
                return Status.CANCEL_STATUS;
            }
            runOnUi(() -> {
                if (gen == generation && seq == renderSequence && !canvas.isDisposed()) {
                    install(result, false);
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.setPriority(Job.INTERACTIVE);
        job.setRule(renderRule);
        renderJob = job;
        job.schedule(BRIGHTNESS_DEBOUNCE_MS);
    }

    private void cancelRender() {
        Job job = renderJob;
        renderJob = null;
        if (job != null) {
            job.cancel();
        }
    }

    /** Shows a render. UI thread. */
    private void install(ImageRenderer.Rendered render, boolean refit) {
        rendered = render;
        Image image = new Image(display, render.data());
        if (refit) {
            canvas.setImage(image);
        } else {
            canvas.replaceImage(image);
        }
        updateOverlay();
    }

    /** Recomputes the face rectangles over the shown image. UI thread. */
    private void updateOverlay() {
        if (canvas == null || canvas.isDisposed()) {
            return;
        }
        ImageDecoder.Decoded content = decoded;
        ImageRenderer.Rendered render = rendered;
        if (content == null || content.image() == null || render == null) {
            canvas.setOverlay(null);
            return;
        }
        int width = content.image().width();
        int height = content.image().height();
        int stroke = FaceOverlay.strokeWidth(width, height);
        double scale = FaceOverlay.scale(content.original(), width, height);
        List<FaceOverlay.Box> boxes = new ArrayList<>(
                FaceOverlay.boxes(highlightTerms, scale, stroke, FaceOverlay.SIMILAR_FACE, true));
        if (highlightFaces) {
            boxes.addAll(FaceOverlay.detectedBoxes(content.faceLocations(), content.faceAgeLabels(),
                    AgeFilterMenu.selectedAges(), scale, stroke));
        }
        FaceOverlay.Placement placement = render.placement();
        canvas.setOverlay(boxes.isEmpty() ? null
                : (gc, zoom, dx, dy) -> FaceOverlay.paint(gc, boxes, placement, stroke, zoom, dx, dy));
    }

    // ------------------------------------------------------------------
    // tools

    private boolean hasImage() {
        return decoded != null && decoded.image() != null && rendered != null;
    }

    private void canvasAction(Runnable action) {
        if (hasImage()) {
            action.run();
        }
    }

    private void rotate(int quarterTurns) {
        if (!hasImage()) {
            return;
        }
        rotation = Math.floorMod(rotation + quarterTurns, 4);
        requestRender(true);
    }

    /** Rotation in quarter turns clockwise. */
    protected final int rotation() {
        return rotation;
    }

    private void toggleFilter(Filter filter) {
        if (!hasImage() || filters == null) {
            // legacy: no tool acts without an image
            syncFilterButtons();
            return;
        }
        filters.toggle(Scope.PREVIEW, filter);
    }

    /** The filters of the preview changed (here or elsewhere). UI thread. */
    private void filtersChanged() {
        syncFilterButtons();
        if (hasImage()) {
            requestRender(true);
        }
    }

    private void syncFilterButtons() {
        if (grayItem != null && !grayItem.isDisposed()) {
            grayItem.setSelection(isFilterOn(Filter.GRAY));
            blurItem.setSelection(isFilterOn(Filter.BLUR));
        }
    }

    /**
     * Turns the highlight of the detected faces on or off. Only the overlay is
     * redrawn, keeping zoom and position: the legacy {@code update()} fitted
     * the image again ({@code ImageViewPanel.setImage}), because it burned the
     * rectangles into a new bitmap. UI thread.
     */
    private void toggleHighlightFaces() {
        if (!hasImage()) {
            facesItem.setSelection(highlightFaces);
            return;
        }
        highlightFaces = !highlightFaces;
        facesItem.setSelection(highlightFaces);
        setVisible(ageBar, highlightFaces && ageButtonEnabled);
        updateOverlay();
    }

    private void openAgeMenu() {
        if (!ageItem.isEnabled()) {
            return;
        }
        Rectangle bounds = ageItem.getBounds();
        Point anchor = ageBar.toDisplay(bounds.x, bounds.y + bounds.height);
        AgeFilterMenu.open(ageBar, anchor);
    }

    private void brightnessChanged() {
        if (hasImage()) {
            requestBrightness();
        }
    }

    private void canvasResized() {
        // the whole panel, scroll bars included, as the legacy panel size
        canvasSize = canvas.getSize();
        ImageDecoder.Decoded content = decoded;
        if (content == null || content.videoComment() == null || resizePending) {
            return;
        }
        resizePending = true;
        display.timerExec(RESIZE_DEBOUNCE_MS, () -> {
            resizePending = false;
            if (!canvas.isDisposed() && decoded != null && decoded.videoComment() != null) {
                requestRender(true);
            }
        });
    }

    // ------------------------------------------------------------------
    // toolbar row and chrome

    /** Whether the toolbar row has content to act on (the image viewer: a decoded image). */
    protected boolean hasToolbarContent() {
        return decoded != null && decoded.image() != null;
    }

    /** Shows the toolbar row when it is enabled and there is content. UI thread. */
    protected final void updateRowVisibility() {
        setRowVisible(toolbarVisible && hasToolbarContent());
    }

    private void setRowVisible(boolean visible) {
        if (toolbarRow == null || toolbarRow.isDisposed() || toolbarRow.getVisible() == visible) {
            return;
        }
        toolbarRow.setVisible(visible);
        ((GridData) toolbarRow.getLayoutData()).exclude = !visible;
        control.layout(true, true);
    }

    @Override
    public boolean hasToolbar() {
        return true;
    }

    @Override
    public boolean isToolbarVisible() {
        return toolbarVisible;
    }

    @Override
    public void setToolbarVisible(boolean visible) {
        toolbarVisible = visible;
        updateRowVisibility();
    }

    /**
     * The shown image over white with its face rectangles, at the size of the
     * shown image ({@code ImageViewer.copyScreen} copied the shown image made
     * opaque).
     */
    @Override
    public ImageData snapshot() {
        ImageRenderer.Rendered render = rendered;
        if (render == null || canvas == null || canvas.isDisposed() || canvas.getImage() == null) {
            return null;
        }
        ImageData opaque = ImageRenderer.overWhite(render.data());
        ImageCanvas.Overlay overlay = canvas.getOverlay();
        if (overlay == null) {
            return opaque;
        }
        Image copy = new Image(display, opaque);
        GC gc = new GC(copy);
        try {
            overlay.paint(gc, 1, 0, 0);
        } finally {
            gc.dispose();
        }
        try {
            return copy.getImageData();
        } finally {
            copy.dispose();
        }
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** The canvas. */
    public final ImageCanvas canvas() {
        return canvas;
    }

    /** Whether an image is shown. */
    public final boolean hasShownImage() {
        return hasImage() && canvas.getImage() != null;
    }

    /** Size of the shown image {width, height}, or null. */
    public final int[] shownImageSize() {
        ImageRenderer.Rendered render = rendered;
        return render == null ? null : new int[] { render.data().width, render.data().height };
    }

    /** The shown pixels (with the brightness), or null. */
    public final ImageData shownImageData() {
        ImageRenderer.Rendered render = rendered;
        return render == null ? null : render.data();
    }

    /** Whether a video mosaic is shown rearranged. */
    public final boolean isMosaicRearranged() {
        ImageRenderer.Rendered render = rendered;
        return render != null && render.placement().mosaic() != null;
    }

    /** Whether a render is pending. */
    public final boolean isRendering() {
        Job job = renderJob;
        return job != null && job.getState() != Job.NONE;
    }

    /** Whether the toolbar row is visible. */
    public final boolean isToolbarRowVisible() {
        return toolbarRow != null && toolbarRow.getVisible();
    }

    /** Whether the highlight faces button is shown. */
    public final boolean isFacesButtonVisible() {
        return facesBar.getVisible();
    }

    /** Whether the age filter button is shown. */
    public final boolean isAgeButtonVisible() {
        return ageBar.getVisible();
    }

    /** Whether face rectangles are drawn over the image. */
    public final boolean hasFaceOverlay() {
        return canvas != null && canvas.getOverlay() != null;
    }

    // ------------------------------------------------------------------
    // capabilities of the face buttons (ViewerController.notifyAppLoaded)

    /**
     * {highlight faces button, age button}: face recognition (age estimation)
     * enabled in the configuration, or its field in the index of the case.
     * Off the UI thread, cached per case source.
     */
    private boolean[] capabilities() {
        CaseSession session = sessions == null ? null : sessions.getSession();
        IPEDMultiSource source = session == null ? null : session.getSource();
        if (source == null) {
            return new boolean[] { false, false };
        }
        if (source == capabilitySource) {
            return capabilities;
        }
        boolean faces = false;
        boolean ages = false;
        try {
            FieldInfos infos = source.getLeafReader().getFieldInfos();
            faces = taskEnabled(FaceRecognitionConfig.enableParam)
                    || infos.fieldInfo(ExtraProperties.FACE_COUNT) != null;
            ages = taskEnabled(AgeEstimationConfig.enableParam)
                    || infos.fieldInfo(ExtraProperties.FACE_AGE_LABELS) != null;
        } catch (RuntimeException e) {
            LOGGER.debug("Could not read the face capabilities of the case: {}", e.toString());
        }
        boolean[] result = { faces, ages };
        capabilities = result;
        capabilitySource = source;
        return result;
    }

    private static boolean taskEnabled(String param) {
        ConfigurationManager configuration = ConfigurationManager.get();
        return configuration != null && configuration.getEnableTaskProperty(param);
    }

    /** Runs on the UI thread: now when already there, else asynchronously. */
    protected final void runOnUi(Runnable runnable) {
        if (display == null || display.isDisposed()) {
            return;
        }
        if (display.getThread() == Thread.currentThread()) {
            runnable.run();
        } else {
            display.asyncExec(() -> {
                if (control != null && !control.isDisposed()) {
                    runnable.run();
                }
            });
        }
    }

    /** The toolbar row (for the subclasses' widgets). */
    protected final Composite toolbarRow() {
        return toolbarRow;
    }

    /** The decoded content shown, or null. UI thread. */
    protected final ImageDecoder.Decoded decoded() {
        return decoded;
    }
}
