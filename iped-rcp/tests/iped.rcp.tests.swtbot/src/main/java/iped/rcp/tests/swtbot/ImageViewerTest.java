package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.RescaleOp;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.swt.widgets.Widget;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.AgeEstimationConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.EnableTaskProperty;
import iped.engine.config.FaceRecognitionConfig;
import iped.properties.ExtraProperties;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ViewFilterState;
import iped.rcp.core.items.ViewFilterState.Filter;
import iped.rcp.core.items.ViewFilterState.Scope;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.image.ImageCanvas;
import iped.rcp.viewers.image.ImageContentViewer;
import iped.rcp.viewers.image.TiffContentViewer;
import iped.rcp.viewers.image.TiffPages;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.utils.FileContentSource;
import iped.utils.ImageUtil;

/**
 * SWTBot flow of the SWT image and TIFF viewers of the preview (task T132,
 * inventory VW-03, VW-12, VW-19, VW-26, VW-27 and WS-07; FR-011): generated
 * fixtures shown through the {@code ViewerLoadCoordinator} and driven through
 * the toolbars and the mouse of the viewers, against the legacy behavior.
 *
 * <ul>
 * <li>the tools and their limits: the rotations (the shown pixels are the
 * legacy rotation of the decoded image), zoom by 1.2 within 0.1 and 10, fit to
 * window and to width, the fit of a new image at most 2x, the mouse (click
 * 1.25, right click, wheel, drag; a drag with the right button is no click),
 * gray and blur (the shared filters of the preview; the blur shrinks into 512
 * pixels), the brightness (zoom kept), and a new image back without rotation
 * nor brightness but with the filters;</li>
 * <li>an image nothing decodes clears the panel and hides the toolbar row
 * (VW-19);</li>
 * <li>a video frame mosaic is rearranged when the panel is resized, debounced,
 * as the legacy {@code getBestFramesFit} does for the new panel size
 * (VW-26);</li>
 * <li>the TIFF page navigation: first, previous, next, last, the page field and
 * the legacy message of a page that is not a number; one page hides it; the
 * rotation stays from page to page (VW-27);</li>
 * <li>the face buttons follow the face recognition and age estimation of the
 * configuration and of the case ({@code ViewerController.notifyAppLoaded});</li>
 * <li>screenshots of the viewers and of the window (FR-011) in
 * {@code target/screenshots-t132}.</li>
 * </ul>
 * The pixels of the renders themselves are compared with the legacy viewer
 * by the parity harness ({@code ImageViewerParityTest}); here the expected
 * pixels come from the legacy image functions ({@code ImageUtil}).
 *
 * <p>
 * Test code: the AWT image classes that generate the fixtures and compute the
 * legacy expectations are outside the FR-031 rules (research R17). The
 * fixtures live in a {@code %TEMP%/iped-rcp-t132-*} folder, deleted at the
 * end; the test leaves the preview filters off and the preview empty.
 */
public class ImageViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImageViewerTest.class);

    static final String PREVIEW_PART_ID = "iped.rcp.viewers.part.preview";
    static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables";

    private static final long LOAD_TIMEOUT_MS = 60_000;
    private static final String VIEWER_BUNDLE = "iped-viewer-messages";

    /** Size of the picture fixture: larger than the 512 pixels of the blur. */
    private static final int WIDTH = 600;
    private static final int HEIGHT = 400;
    /** Margin of the legacy fit ({@code ImageViewPanel.updateZoomFactor}). */
    private static final int FIT_MARGIN = 10;
    private static final double EPSILON = 1e-9;

    /** The mosaic fixture: rows, columns, frame size. */
    private static final int MOSAIC_ROWS = 3;
    private static final int MOSAIC_COLS = 4;
    private static final int FRAME_WIDTH = 160;
    private static final int FRAME_HEIGHT = 90;

    /** Colors of the pages of the TIFF fixture. */
    private static final int[] PAGE_COLORS = { 0xC81E1E, 0x1EA01E, 0x1E1EC8, 0xD2C81E };

    /** One render of a current input by the preview. */
    private record Render(long stamp, ContentViewer viewer) {
    }

    private final SWTBot bot = MainWindow.bot();
    private final List<Render> renders = new CopyOnWriteArrayList<>();
    private final ViewerLoadCoordinator.RenderListener recorder = (partId, input, viewer, current) -> {
        if (PREVIEW_PART_ID.equals(partId) && current) {
            renders.add(new Render(input.stamp(), viewer));
        }
    };
    /** Quarter turns (clockwise) of the TIFF viewer that the page checks expect. */
    private int tiffRotation;
    private MWindow window;
    private ViewerLoadCoordinator coordinator;
    private PreviewViewerPart preview;
    private ViewFilterState filters;
    private Path dir;

    @Before
    public void openThePreview() throws IOException {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
        showPart(PREVIEW_PART_ID);
        preview = part(PREVIEW_PART_ID, PreviewViewerPart.class);
        coordinator = UIThreadRunnable.syncExec((Result<ViewerLoadCoordinator>) preview::coordinator);
        assertNotNull("the preview part must have a coordinator", coordinator);
        coordinator.addRenderListener(recorder);
        filters = service(ViewFilterState.class);
        filtersOff();
        dir = Files.createTempDirectory("iped-rcp-t132-");
    }

    @After
    public void restoreTheWorkbench() {
        if (coordinator != null) {
            coordinator.removeRenderListener(recorder);
        }
        if (filters != null) {
            filtersOff();
        }
        if (window != null) {
            // an empty selection empties the preview
            UIThreadRunnable.syncExec((VoidResult) () -> window.getContext()
                    .get(org.eclipse.e4.ui.model.application.MApplication.class).getContext()
                    .set(UiEventTopics.SELECTION_KEY, new SelectionContext(null, List.of(), RESULTS_PART_ID)));
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
        if (dir != null) {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------
    // VW-03: the tools and their limits

    @Test
    public void toolsFollowTheLegacyLimits() throws Exception {
        BufferedImage picture = pattern(WIDTH, HEIGHT);
        Path file = write("picture.png", picture, "png");
        BufferedImage decoded = legacyDecode(file);

        ImageContentViewer viewer = show(file, "image/png", ImageContentViewer.class);
        assertTrue("the toolbar row shows with an image", ui(viewer::isToolbarRowVisible));
        assertLegacyArt(viewer, ImageContentViewer.ROTATE_LEFT, ImageContentViewer.ROTATE_RIGHT,
                ImageContentViewer.ZOOM_IN, ImageContentViewer.ZOOM_OUT, ImageContentViewer.FIT_WINDOW,
                ImageContentViewer.FIT_WIDTH, ImageContentViewer.GRAY, ImageContentViewer.BLUR,
                ImageContentViewer.HIGHLIGHT_FACES);
        assertPixels("load", painted(decoded), viewer);
        screenshot("image-viewer", viewer);

        // a new image is fitted to the panel, at most 2x
        ImageCanvas canvas = ui(viewer::canvas);
        assertEquals("fit of a new image", Math.min(2, fitWindow(canvas, WIDTH, HEIGHT)), zoom(canvas), EPSILON);

        // zoom buttons: x1.2, within 0.1 and 10
        double before = zoom(canvas);
        click(viewer, ImageContentViewer.ZOOM_IN);
        assertEquals("zoom in", Math.min(10, before * 1.2), zoom(canvas), EPSILON);
        for (int i = 0; i < 40; i++) {
            click(viewer, ImageContentViewer.ZOOM_IN);
        }
        assertEquals("zoom limit", 10, zoom(canvas), EPSILON);
        for (int i = 0; i < 60; i++) {
            click(viewer, ImageContentViewer.ZOOM_OUT);
        }
        assertEquals("zoom out limit", 0.1, zoom(canvas), EPSILON);
        click(viewer, ImageContentViewer.FIT_WINDOW);
        assertEquals("fit to window, without limit", fitWindow(canvas, WIDTH, HEIGHT), zoom(canvas), EPSILON);
        click(viewer, ImageContentViewer.FIT_WIDTH);
        double fitWidth = zoom(canvas);
        int canvasWidth = ui(() -> canvas.getSize().x);
        int verticalBar = ui(() -> canvas.getVerticalBar().getSize().x);
        assertTrue("fit to width: " + fitWidth, Math.abs(fitWidth * WIDTH - (canvasWidth - FIT_MARGIN)) <= verticalBar + 1);

        // the mouse: a click zooms in by 1.25, the right button out, the wheel by 1.2 a notch
        click(viewer, ImageContentViewer.FIT_WINDOW);
        before = zoom(canvas);
        mouseClick(canvas, 1);
        assertEquals("click", before * 1.25, zoom(canvas), EPSILON);
        mouseClick(canvas, 3);
        assertEquals("right click", before, zoom(canvas), EPSILON);
        wheel(canvas, 3);
        assertEquals("wheel up", before * 1.2, zoom(canvas), EPSILON);
        wheel(canvas, -3);
        assertEquals("wheel down", before * 1.2 * 0.8, zoom(canvas), EPSILON);
        // a drag moves the image without zooming
        for (int i = 0; i < 4; i++) {
            click(viewer, ImageContentViewer.ZOOM_IN);
        }
        double zoomed = zoom(canvas);
        int[] scrolled = drag(canvas, -40, -30);
        assertEquals("a drag does not zoom", zoomed, zoom(canvas), EPSILON);
        assertTrue("a drag scrolls the zoomed image", scrolled[0] > 0 || scrolled[1] > 0);
        // a drag with the right button neither zooms out nor moves the image:
        // AWT reports no mouseClicked after a drag
        int[] rightDragged = drag(canvas, 3, 40, 30);
        assertEquals("a right drag does not zoom", zoomed, zoom(canvas), EPSILON);
        assertTrue("a right drag does not scroll", rightDragged[0] == 0 && rightDragged[1] == 0);

        // rotations: the legacy rotation of the decoded image
        click(viewer, ImageContentViewer.ROTATE_RIGHT);
        settle(viewer);
        assertPixels("rotate right", painted(ImageUtil.rotate(decoded, 1)), viewer);
        click(viewer, ImageContentViewer.ROTATE_LEFT);
        click(viewer, ImageContentViewer.ROTATE_LEFT);
        settle(viewer);
        assertPixels("rotate left", painted(ImageUtil.rotate(decoded, 3)), viewer);
        screenshot("image-viewer-rotated", viewer);
        click(viewer, ImageContentViewer.ROTATE_RIGHT);
        settle(viewer);
        assertPixels("back to no rotation", painted(decoded), viewer);

        // gray and blur: the shared filters of the preview, in the legacy order (blur, then gray)
        toggle(viewer, ImageContentViewer.GRAY);
        assertTrue("gray in the shared state", filters.isEnabled(Scope.PREVIEW, Filter.GRAY));
        assertTrue("gray button checked", bot.toolbarToggleButtonWithId(viewer.widgetId(ImageContentViewer.GRAY))
                .isChecked());
        settle(viewer);
        assertPixels("gray", painted(ImageUtil.grayscale(decoded)), viewer);
        toggle(viewer, ImageContentViewer.BLUR);
        assertTrue("blur in the shared state", filters.isEnabled(Scope.PREVIEW, Filter.BLUR));
        settle(viewer);
        BufferedImage blurred = ImageUtil.blur(decoded, 512, 0.02f);
        assertEquals("the blur shrinks into 512 pixels", 512, ui(viewer::shownImageSize)[0]);
        assertPixels("gray and blur", painted(ImageUtil.grayscale(blurred)), viewer);
        screenshot("image-viewer-gray-blur", viewer);
        toggle(viewer, ImageContentViewer.GRAY);
        settle(viewer);
        assertPixels("blur", painted(blurred), viewer);

        // a new image keeps the filters, without rotation nor brightness
        click(viewer, ImageContentViewer.ROTATE_RIGHT);
        settle(viewer);
        bot.scaleWithId(viewer.widgetId(ImageContentViewer.BRIGHTNESS)).setValue(30);
        settle(viewer);
        viewer = show(file, "image/png", ImageContentViewer.class);
        assertEquals("the brightness goes back to 0", 0,
                bot.scaleWithId(viewer.widgetId(ImageContentViewer.BRIGHTNESS)).getValue());
        assertPixels("new image, blurred and not rotated", painted(blurred), viewer);
        toggle(viewer, ImageContentViewer.BLUR);
        settle(viewer);
        assertPixels("filters off", painted(decoded), viewer);

        // the brightness keeps zoom and position
        click(viewer, ImageContentViewer.ZOOM_IN);
        double kept = zoom(canvas);
        bot.scaleWithId(viewer.widgetId(ImageContentViewer.BRIGHTNESS)).setValue(50);
        settle(viewer);
        assertEquals("the brightness keeps the zoom", kept, zoom(canvas), EPSILON);
        assertPixels("brightness 50", painted(legacyBrightness(decoded, 50)), viewer);
        screenshot("image-viewer-brightness", viewer);
        bot.scaleWithId(viewer.widgetId(ImageContentViewer.BRIGHTNESS)).setValue(0);
        settle(viewer);
        assertEquals("the brightness keeps the zoom", kept, zoom(canvas), EPSILON);
        assertPixels("brightness 0", painted(decoded), viewer);
    }

    // ------------------------------------------------------------------
    // VW-19: an invalid image clears the panel

    @Test
    public void anInvalidImageClearsThePanel() throws Exception {
        Path valid = write("valid.png", pattern(WIDTH, HEIGHT), "png");
        Path invalid = Files.write(dir.resolve("invalid.jpg"), "not an image".getBytes(StandardCharsets.UTF_8));
        ImageContentViewer viewer = show(valid, "image/png", ImageContentViewer.class);
        assertTrue(ui(viewer::hasShownImage));
        ImageContentViewer cleared = show(invalid, "image/jpeg", ImageContentViewer.class);
        assertFalse("no image after an invalid one", ui(cleared::hasShownImage));
        assertNull("the canvas is empty", ui(() -> cleared.canvas().getImage()));
        assertFalse("no toolbar without an image", ui(cleared::isToolbarRowVisible));
        screenshot("image-viewer-invalid", cleared);
    }

    // ------------------------------------------------------------------
    // VW-26: the video frame mosaic follows the panel

    @Test
    public void aVideoMosaicIsRearrangedWhenThePanelIsResized() throws Exception {
        Path file = mosaic();
        BufferedImage decoded = legacyDecode(file);
        String comment = "Frames=" + MOSAIC_ROWS + "x" + MOSAIC_COLS;
        ImageContentViewer viewer = show(file, "image/jpeg", ImageContentViewer.class);
        ImageCanvas canvas = ui(viewer::canvas);
        Shell shell = ui(canvas::getShell);
        Rectangle bounds = ui(shell::getBounds);
        boolean maximized = ui(shell::getMaximized);
        Rectangle screen = ui(() -> shell.getMonitor().getClientArea());
        Set<String> arrangements = new HashSet<>();
        try {
            arrangements.add(waitLegacyFit(viewer, decoded, comment));
            screenshot("video-mosaic", viewer);
            UIThreadRunnable.syncExec((VoidResult) () -> shell.setMaximized(false));
            int[][] sizes = { { Math.min(screen.width, 1800), Math.min(screen.height, 520) },
                    { Math.min(screen.width, 760), Math.min(screen.height, 1100) },
                    { Math.min(screen.width, 1400), Math.min(screen.height, 900) } };
            for (int[] size : sizes) {
                UIThreadRunnable.syncExec((VoidResult) () -> shell.setBounds(screen.x, screen.y, size[0], size[1]));
                arrangements.add(waitLegacyFit(viewer, decoded, comment));
                screenshot("video-mosaic-" + size[0] + "x" + size[1], viewer);
            }
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                shell.setBounds(bounds);
                shell.setMaximized(maximized);
            });
        }
        assertTrue("the resizes must show other arrangements of the frames: " + arrangements,
                arrangements.size() > 1);
        assertTrue("the mosaic must be rearranged at some size", arrangements.stream().anyMatch(a -> a.startsWith("r")));
    }

    /**
     * Waits until the viewer shows the mosaic as the legacy viewer arranges it
     * for the current panel; returns the arrangement ({@code r<w>x<h>} when
     * rearranged, {@code k<w>x<h>} when kept).
     */
    private String waitLegacyFit(ImageContentViewer viewer, BufferedImage decoded, String comment) {
        AtomicReference<String> last = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
                    if (viewer.isRendering()) {
                        return false;
                    }
                    Point size = viewer.canvas().getSize();
                    BufferedImage fit = ImageUtil.getBestFramesFit(decoded, comment, size.x, size.y);
                    int[] shown = viewer.shownImageSize();
                    boolean rearranged = fit != decoded;
                    last.set("panel " + size + ": legacy " + fit.getWidth() + "x" + fit.getHeight() + " ("
                            + (rearranged ? "rearranged" : "kept") + "), shown "
                            + (shown == null ? "nothing" : shown[0] + "x" + shown[1]) + ", rearranged "
                            + viewer.isMosaicRearranged());
                    return shown != null && shown[0] == fit.getWidth() && shown[1] == fit.getHeight()
                            && viewer.isMosaicRearranged() == rearranged;
                });
            }

            @Override
            public String getFailureMessage() {
                return "the mosaic is not arranged as the legacy viewer would: " + last.get();
            }
        }, LOAD_TIMEOUT_MS);
        int[] shown = ui(viewer::shownImageSize);
        String arrangement = (ui(viewer::isMosaicRearranged) ? "r" : "k") + shown[0] + "x" + shown[1];
        LOGGER.info("T132 mosaic: {}", last.get());
        return arrangement;
    }

    // ------------------------------------------------------------------
    // VW-27: TIFF pages

    @Test
    public void tiffPagesNavigateAsTheLegacyViewer() throws Exception {
        Path file = tiff("pages.tif", PAGE_COLORS.length);
        TiffContentViewer viewer = show(file, "image/tiff", TiffContentViewer.class);
        settlePages(viewer);
        assertEquals(PAGE_COLORS.length, (int) ui(viewer::pageCount));
        assertPage(viewer, 1);
        for (String id : new String[] { TiffContentViewer.FIRST_PAGE, TiffContentViewer.PREVIOUS_PAGE,
                TiffContentViewer.PAGE, TiffContentViewer.PAGES, TiffContentViewer.NEXT_PAGE,
                TiffContentViewer.LAST_PAGE }) {
            assertTrue(id + " shows for several pages", isShown(viewer.widgetId(id)));
        }
        assertEquals("1", bot.textWithId(viewer.widgetId(TiffContentViewer.PAGE)).getText());
        assertLegacyArt(viewer, TiffContentViewer.FIRST_PAGE, TiffContentViewer.PREVIOUS_PAGE,
                TiffContentViewer.NEXT_PAGE, TiffContentViewer.LAST_PAGE);
        assertEquals(" / " + PAGE_COLORS.length, bot.labelWithId(viewer.widgetId(TiffContentViewer.PAGES)).getText());
        // a new TIFF is fitted to the width of the panel, at most 2x
        assertTrue("fit of a new page", zoom(ui(viewer::canvas)) <= 2 + EPSILON);
        screenshot("tiff-viewer", viewer);

        page(viewer, TiffContentViewer.NEXT_PAGE, 2);
        page(viewer, TiffContentViewer.PREVIOUS_PAGE, 1);
        page(viewer, TiffContentViewer.LAST_PAGE, PAGE_COLORS.length);
        page(viewer, TiffContentViewer.NEXT_PAGE, PAGE_COLORS.length);
        page(viewer, TiffContentViewer.FIRST_PAGE, 1);
        page(viewer, TiffContentViewer.PREVIOUS_PAGE, 1);

        // the page field: a page in range, a page out of range, then text
        enterPage(viewer, "3");
        settlePages(viewer);
        assertPage(viewer, 3);
        enterPage(viewer, "9");
        settlePages(viewer);
        assertPage(viewer, 3, "9");
        enterPage(viewer, "abc");
        String title = Messages.getString(VIEWER_BUNDLE, "TiffViewer.Page").trim();
        SWTBotShell dialog = bot.shell(title);
        try {
            String message = TiffPages.invalidPageMessage("abc", PAGE_COLORS.length);
            assertNotNull("the legacy message", dialog.bot().label(message));
            assertTrue(message, message.startsWith("<abc> ") && message.endsWith(String.valueOf(PAGE_COLORS.length)));
        } finally {
            dialog.bot().button(IDialogConstants.OK_LABEL).click();
        }
        settlePages(viewer);
        assertPage(viewer, 3, "abc");

        // the rotation stays from page to page
        click(viewer, ImageContentViewer.ROTATE_RIGHT);
        settle(viewer);
        tiffRotation = 1;
        int[] rotated = ui(viewer::shownImageSize);
        assertTrue("the page is rotated: " + rotated[0] + "x" + rotated[1], rotated[1] > rotated[0]);
        assertPage(viewer, 3, "abc");
        page(viewer, TiffContentViewer.NEXT_PAGE, 4);
        int[] next = ui(viewer::shownImageSize);
        assertArrayEquals("the next page keeps the rotation", rotated, next);
        screenshot("tiff-viewer-page-4-rotated", viewer);

        // one page: no navigation; a new document starts without rotation
        Path single = tiff("single.tif", 1);
        TiffContentViewer one = show(single, "image/tiff", TiffContentViewer.class);
        settlePages(one);
        tiffRotation = 0;
        assertEquals(1, (int) ui(one::pageCount));
        assertPage(one, 1);
        for (String id : new String[] { TiffContentViewer.FIRST_PAGE, TiffContentViewer.PAGE,
                TiffContentViewer.LAST_PAGE }) {
            assertFalse(id + " hidden for one page", isShown(one.widgetId(id)));
        }
        assertTrue("the image tools stay", isShown(one.widgetId(ImageContentViewer.ROTATE_RIGHT)));
    }

    private void page(TiffContentViewer viewer, String button, int expected) {
        click(viewer, button);
        settlePages(viewer);
        assertPage(viewer, expected);
    }

    private void assertPage(TiffContentViewer viewer, int page) {
        assertPage(viewer, page, String.valueOf(page));
    }

    /**
     * The viewer shows {@code page}, every pixel of it in the current rotation,
     * and its field holds {@code field} (the legacy keeps a rejected entry).
     */
    private void assertPage(TiffContentViewer viewer, int page, String field) {
        assertEquals("current page", page, (int) ui(viewer::currentPage));
        assertEquals("page field", field, ui(() -> textOf(viewer.widgetId(TiffContentViewer.PAGE))));
        BufferedImage expected = tiffPage(page - 1);
        if (tiffRotation != 0) {
            expected = ImageUtil.rotate(expected, tiffRotation);
        }
        assertPixels("page " + page + ", rotation " + tiffRotation, painted(expected), viewer);
    }

    private void enterPage(TiffContentViewer viewer, String value) {
        String id = viewer.widgetId(TiffContentViewer.PAGE);
        Display.getDefault().asyncExec(() -> {
            Text text = (Text) findWidget(id);
            text.setText(value);
            // the Enter of the field; asynchronous: a text that is not a number opens a dialog
            text.notifyListeners(SWT.DefaultSelection, new Event());
        });
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // barrier for the numbers; the dialog of a text keeps this queue running
        });
    }

    private void settlePages(TiffContentViewer viewer) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return UIThreadRunnable.syncExec((Result<Boolean>) () -> !viewer.isReadingPage() && !viewer.isRendering());
            }

            @Override
            public String getFailureMessage() {
                return "the TIFF page did not load";
            }
        }, LOAD_TIMEOUT_MS);
        barrier();
    }

    // ------------------------------------------------------------------
    // face buttons (ViewerController.java:392-419)

    @Test
    public void faceButtonsFollowTheCaseAndTheConfiguration() throws Exception {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        boolean faces = enabled(FaceRecognitionConfig.enableParam)
                || session.getSource().getLeafReader().getFieldInfos().fieldInfo(ExtraProperties.FACE_COUNT) != null;
        boolean ages = enabled(AgeEstimationConfig.enableParam) || session.getSource().getLeafReader()
                .getFieldInfos().fieldInfo(ExtraProperties.FACE_AGE_LABELS) != null;
        Path file = write("faces.png", pattern(WIDTH, HEIGHT), "png");
        ImageContentViewer viewer = show(file, "image/png", ImageContentViewer.class);
        assertEquals("highlight faces button", faces, ui(viewer::isFacesButtonVisible));
        assertFalse("the age filter waits for the highlight", ui(viewer::isAgeButtonVisible));
        if (faces) {
            toggle(viewer, ImageContentViewer.HIGHLIGHT_FACES);
            assertEquals("age filter button", ages, ui(viewer::isAgeButtonVisible));
            toggle(viewer, ImageContentViewer.HIGHLIGHT_FACES);
            assertFalse(ui(viewer::isAgeButtonVisible));
        }
        LOGGER.info("T132 face buttons: highlight faces {}, age filter {}", faces, ages);
    }

    private static boolean enabled(String param) {
        ConfigurationManager configuration = ConfigurationManager.get();
        EnableTaskProperty property = configuration == null ? null
                : configuration.getEnableTaskConfigurable(param);
        return Optional.ofNullable(property).map(EnableTaskProperty::isEnabled).orElse(false);
    }

    // ------------------------------------------------------------------
    // helpers: showing and settling

    /** Shows {@code file} in the preview and waits for the viewer of the expected class to render it. */
    private <T extends ImageContentViewer> T show(Path file, String mediaType, Class<T> type) {
        showPart(PREVIEW_PART_ID);
        long stamp = UIThreadRunnable.syncExec((Result<Long>) () -> coordinator
                .showContent(file.getFileName().toString(), new FileContentSource(file.toFile()), mediaType));
        AtomicReference<ContentViewer> rendered = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                for (Render render : renders) {
                    if (render.stamp() == stamp) {
                        rendered.set(render.viewer());
                        return true;
                    }
                }
                return false;
            }

            @Override
            public String getFailureMessage() {
                return "the preview did not render " + file.getFileName();
            }
        }, LOAD_TIMEOUT_MS);
        assertEquals(file.getFileName() + " must be shown by " + type.getSimpleName(), type,
                rendered.get().getClass());
        T viewer = type.cast(rendered.get());
        settle(viewer);
        return viewer;
    }

    /** Waits for the render Jobs of the viewer and for their installation on the UI thread. */
    private void settle(ImageContentViewer viewer) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return !UIThreadRunnable.syncExec((Result<Boolean>) viewer::isRendering);
            }

            @Override
            public String getFailureMessage() {
                return "the image did not render";
            }
        }, LOAD_TIMEOUT_MS);
        barrier();
    }

    /** Lets the UI thread run what the Jobs posted before. */
    private static void barrier() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // the installs posted by the finished Jobs run before this
        });
    }

    private void click(ImageContentViewer viewer, String action) {
        bot.toolbarButtonWithId(viewer.widgetId(action)).click();
    }

    private void toggle(ImageContentViewer viewer, String action) {
        bot.toolbarToggleButtonWithId(viewer.widgetId(action)).click();
    }

    private void filtersOff() {
        for (Filter filter : Filter.values()) {
            if (filters.isEnabled(Scope.PREVIEW, filter)) {
                UIThreadRunnable.syncExec((VoidResult) () -> filters.setEnabled(Scope.PREVIEW, filter, false));
            }
        }
    }

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    // ------------------------------------------------------------------
    // helpers: zoom and mouse

    private static double zoom(ImageCanvas canvas) {
        return ui(canvas::getZoom);
    }

    /** The legacy fit of the whole image, without limit. */
    private static double fitWindow(ImageCanvas canvas, int width, int height) {
        Point size = ui(canvas::getSize);
        return Math.min((size.x - FIT_MARGIN) / (double) width, (size.y - FIT_MARGIN) / (double) height);
    }

    private static void mouseClick(ImageCanvas canvas, int button) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Point size = canvas.getSize();
            canvas.notifyListeners(SWT.MouseDown, mouse(button, size.x / 2, size.y / 2, 0));
            canvas.notifyListeners(SWT.MouseUp, mouse(button, size.x / 2, size.y / 2, 0));
        });
    }

    private static void wheel(ImageCanvas canvas, int count) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Point size = canvas.getSize();
            Event event = mouse(0, size.x / 2, size.y / 2, 0);
            event.count = count;
            canvas.notifyListeners(SWT.MouseVerticalWheel, event);
        });
    }

    /** Drags by ({@code dx}, {@code dy}); returns how far the scroll bars moved. */
    private static int[] drag(ImageCanvas canvas, int dx, int dy) {
        return drag(canvas, 1, dx, dy);
    }

    /**
     * Drags by ({@code dx}, {@code dy}) with {@code button} (1 or 3); returns
     * how far the scroll bars moved.
     */
    private static int[] drag(ImageCanvas canvas, int button, int dx, int dy) {
        int held = button == 1 ? SWT.BUTTON1 : SWT.BUTTON3;
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            int h0 = canvas.getHorizontalBar().getSelection();
            int v0 = canvas.getVerticalBar().getSelection();
            Point size = canvas.getSize();
            int x = size.x / 2;
            int y = size.y / 2;
            canvas.notifyListeners(SWT.MouseDown, mouse(button, x, y, 0));
            for (int step = 1; step <= 4; step++) {
                canvas.notifyListeners(SWT.MouseMove, mouse(0, x + dx * step / 4, y + dy * step / 4, held));
            }
            canvas.notifyListeners(SWT.MouseUp, mouse(button, x + dx, y + dy, held));
            return new int[] { canvas.getHorizontalBar().getSelection() - h0,
                    canvas.getVerticalBar().getSelection() - v0 };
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

    // ------------------------------------------------------------------
    // helpers: pixels

    /** The pixels the viewer shows equal {@code expected} (ARGB). */
    private static void assertPixels(String label, int[] expected, ImageContentViewer viewer) {
        ImageData data = ui(viewer::shownImageData);
        assertNotNull(label + ": nothing shown", data);
        int[] row = new int[data.width];
        int[] actual = new int[data.width * data.height];
        for (int y = 0; y < data.height; y++) {
            data.getPixels(0, y, data.width, row, 0);
            for (int x = 0; x < data.width; x++) {
                int alpha = data.alphaData == null ? 0xFF : data.alphaData[y * data.width + x] & 0xFF;
                actual[y * data.width + x] = alpha << 24 | (row[x] & 0xFFFFFF);
            }
        }
        assertEquals(label + ": pixel count", expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            if (expected[i] != actual[i]) {
                throw new AssertionError(label + ": pixel " + i % data.width + "," + i / data.width + " expected "
                        + Integer.toHexString(expected[i]) + ", shown " + Integer.toHexString(actual[i]));
            }
        }
    }

    /** The pixels the legacy panel paints for {@code image} (the Java2D loops into ARGB). */
    private static int[] painted(BufferedImage image) {
        BufferedImage argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = argb.createGraphics();
        graphics.setComposite(AlphaComposite.Src);
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();
        return argb.getRGB(0, 0, argb.getWidth(), argb.getHeight(), null, 0, argb.getWidth());
    }

    /** The image the legacy viewer decodes ({@code ImageViewer.loadFile}: subsampled into 2400 pixels). */
    private static BufferedImage legacyDecode(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            BufferedImage image = ImageUtil.getSubSampledImage(in, 2400, null);
            assertNotNull("the legacy decodes " + file.getFileName(), image);
            return image;
        }
    }

    /** {@code ImageViewPanel.adjustBrightness} of an opaque image. */
    private static BufferedImage legacyBrightness(BufferedImage image, float factor) {
        float scale = 1 + factor * factor / 2000f;
        float offset = factor / 1.5f;
        return new RescaleOp(scale, offset, null).filter(image, null);
    }

    // ------------------------------------------------------------------
    // helpers: fixtures

    /** A deterministic picture: gradients and asymmetric marks, so that turns show. */
    private static BufferedImage pattern(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = x * 255 / (width - 1);
                int g = y * 255 / (height - 1);
                int b = ((x / 16) ^ (y / 16)) * 37 & 0xFF;
                image.setRGB(x, y, r << 16 | g << 8 | b);
            }
        }
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(width / 10, height / 10, width / 5, height / 12);
        graphics.setColor(Color.BLACK);
        graphics.fillOval(width / 10, height / 2, width / 8, height / 6);
        graphics.dispose();
        return image;
    }

    private Path write(String name, BufferedImage image, String format) throws IOException {
        Path file = dir.resolve(name);
        assertTrue("no ImageIO writer for " + format, ImageIO.write(image, format, file.toFile()));
        return file;
    }

    /** A video frame mosaic with its {@code Frames=} comment, as the video thumbnail task writes it. */
    private Path mosaic() throws IOException {
        int border = 2;
        int width = MOSAIC_COLS * (FRAME_WIDTH + border) + 2 * border;
        int height = MOSAIC_ROWS * (FRAME_HEIGHT + border) + 2 * border;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.BLACK);
        graphics.fillRect(0, 0, width, height);
        for (int row = 0; row < MOSAIC_ROWS; row++) {
            for (int col = 0; col < MOSAIC_COLS; col++) {
                int x = border + col * (FRAME_WIDTH + border);
                int y = border + row * (FRAME_HEIGHT + border);
                float hue = (row * MOSAIC_COLS + col) / (float) (MOSAIC_ROWS * MOSAIC_COLS);
                graphics.setColor(Color.getHSBColor(hue, 0.7f, 0.9f));
                graphics.fillRect(x, y, FRAME_WIDTH, FRAME_HEIGHT);
                graphics.setColor(Color.WHITE);
                graphics.fillRect(x + 8, y + 8, 12 + 4 * col, 6 + 4 * row);
            }
        }
        graphics.dispose();
        Path file = dir.resolve("mosaic.jpg");
        ImageUtil.saveJpegWithMetadata(image, file.toFile(), "Frames=" + MOSAIC_ROWS + "x" + MOSAIC_COLS, 90);
        return file;
    }

    /** A TIFF of {@code pages} pages of 300 x 200 in the colors of {@link #PAGE_COLORS}. */
    private Path tiff(String name, int pages) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("tiff"); //$NON-NLS-1$
        assertTrue("no TIFF writer", writers.hasNext());
        ImageWriter writer = writers.next();
        Path file = dir.resolve(name);
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            writer.prepareWriteSequence(null);
            for (int page = 0; page < pages; page++) {
                writer.writeToSequence(new IIOImage(tiffPage(page), null, null), param);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return file;
    }

    /**
     * Page {@code page} (from 0) of the TIFF fixture: its color with a white
     * mark whose width tells the page. Written without compression: the
     * strips cross the read buffer of the page reads.
     */
    private static BufferedImage tiffPage(int page) {
        BufferedImage image = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(new Color(PAGE_COLORS[page]));
        graphics.fillRect(0, 0, 300, 200);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(10, 10, 40 + 20 * page, 20);
        graphics.dispose();
        return image;
    }

    // ------------------------------------------------------------------
    // helpers: widgets, parts and screenshots

    /**
     * The buttons of {@code actions} show the legacy art of
     * {@code /iped/viewers/res/} (WS-07): an image, not the text fallback of a
     * missing resource.
     */
    private static void assertLegacyArt(ImageContentViewer viewer, String... actions) {
        for (String action : actions) {
            String id = viewer.widgetId(action);
            ui(() -> {
                Widget widget = findWidget(id);
                assertTrue("no button " + id, widget instanceof ToolItem);
                ToolItem item = (ToolItem) widget;
                assertNotNull(id + ": legacy art", item.getImage());
                assertEquals(id + ": no text fallback", "", item.getText());
                return null;
            });
        }
    }

    /** Whether the widget with the SWTBot id {@code id} is shown (a tool item: its tool bar). */
    private boolean isShown(String id) {
        return ui(() -> {
            Widget widget = findWidget(id);
            assertNotNull("no widget " + id, widget);
            Control control = widget instanceof ToolItem item ? item.getParent() : (Control) widget;
            return control.isVisible();
        });
    }

    private static String textOf(String id) {
        return ((Text) findWidget(id)).getText();
    }

    /** The widget with the SWTBot id {@code id} in any shell, shown or not. UI thread. */
    private static Widget findWidget(String id) {
        for (Shell shell : Display.getDefault().getShells()) {
            Widget found = findWidget(shell, id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static Widget findWidget(Control control, String id) {
        if (id.equals(control.getData(AbstractViewerPart.SWTBOT_KEY))) {
            return control;
        }
        if (control instanceof ToolBar bar) {
            for (ToolItem item : bar.getItems()) {
                if (id.equals(item.getData(AbstractViewerPart.SWTBOT_KEY))) {
                    return item;
                }
            }
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                Widget found = findWidget(child, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Saves PNG screenshots of the viewer (toolbar and canvas) and of the
     * client area of the window (FR-011), drawn by the platform
     * ({@code Control.print}), in {@code target/screenshots-t132} of the test
     * module (the working folder of the UI harness).
     */
    private static void screenshot(String name, ImageContentViewer viewer) {
        Path folder = Path.of(System.getProperty("user.dir"), "target", "screenshots-t132");
        UIThreadRunnable.syncExec((VoidResult) () -> {
            try {
                Files.createDirectories(folder);
                Control viewerControl = viewer.canvas().getParent();
                save(viewerControl, folder.resolve(name + ".png"));
                saveWindow(viewerControl.getShell(), folder.resolve(name + "-window.png"));
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("T132 screenshot {} failed: {}", name, e.toString());
            }
        });
        LOGGER.info("T132 screenshot {} in {}", name, folder);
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

    /**
     * The client area of the window, its children printed in place: a shell
     * prints blank on Windows. UI thread.
     */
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

    /** A new image of {@code control} printed by the platform, or copied from the screen. UI thread. */
    private static Image print(Control control, int width, int height) {
        Display display = control.getDisplay();
        Image image = new Image(display, width, height);
        GC gc = new GC(image);
        boolean printed;
        try {
            printed = control.print(gc);
        } finally {
            gc.dispose();
        }
        if (!printed) {
            // the platform cannot print the control: copy it from the screen
            Point origin = control.toDisplay(0, 0);
            GC screen = new GC(display);
            try {
                screen.copyArea(image, origin.x, origin.y);
            } finally {
                screen.dispose();
            }
        }
        return image;
    }

    private static void write(Image image, Path file) {
        ImageLoader loader = new ImageLoader();
        loader.data = new ImageData[] { image.getImageData() };
        loader.save(file.toString(), SWT.IMAGE_PNG);
    }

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

    /** Deletes the fixtures, retrying while a viewer still reads one. */
    private static void deleteTree(Path root) {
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
        BundleContext context = FrameworkUtil.getBundle(ImageViewerTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
