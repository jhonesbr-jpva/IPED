package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.Widget;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.items.ItemIcons;
import iped.rcp.core.items.LegacyIcons;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.common.IconSizes;
import iped.rcp.views.trees.CategoryTreePart;

/**
 * Task T207 (user decision PRJ-2 (a) of 2026-12-08; inventory TB-05, AR-03 and
 * WS-07): the RCP shows the legacy art of iped-app from its byte-for-byte
 * copies in {@code icons/legacy/} of {@code iped.rcp.core}, read through that
 * bundle by {@link LegacyIcons}, no longer from the iped-app classes jar of
 * the {@code iped.rcp.libs} wrapper. In the workbench under test:
 * <ul>
 * <li>{@link LegacyIcons} resolves each copy as a resource of the
 * {@code iped.rcp.core} bundle, with the bytes of its entry, and the wiring of
 * the bundle lists the six folders of the copies;</li>
 * <li>the main window shows the six sizes of the legacy {@code search}
 * icon;</li>
 * <li>the timeline toggle of the results table and the chrome of the Preview
 * part (search, copy, previous and next hit, pin, toolbar) show the legacy art
 * at the 16 pt of the toolbars of the RCP;</li>
 * <li>the category tree shows the legacy category icon at the category size
 * of "Icon size".</li>
 * </ul>
 * The bytes of the copies against the classes jar are
 * {@code LegacyIconCopiesTest} of the parity harness; the item icons of the
 * tables and of the gallery and the icon of the root of the bookmark tree are
 * {@link TableIconsTest}. The class only reads the workbench: it creates the
 * results, Preview and category parts when no earlier class did, without
 * bringing them to the front.
 */
public class LegacyArtTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyArtTest.class);

    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    private static final String RESULTS_PART_ID = "iped.rcp.views.part.results"; //$NON-NLS-1$
    private static final String PREVIEW_PART_ID = "iped.rcp.viewers.part.preview"; //$NON-NLS-1$
    private static final String CATEGORY_PART_ID = "iped.rcp.views.part.categorytree"; //$NON-NLS-1$

    /** Widget ids of the chrome of the Preview part ({@code AbstractViewerPart.widgetId}). */
    private static final List<String> PREVIEW_CHROME = List.of("iped.rcp.viewers.preview.search",
            "iped.rcp.viewers.preview.copy", "iped.rcp.viewers.preview.prevhit", "iped.rcp.viewers.preview.nexthit",
            "iped.rcp.viewers.preview.pin", "iped.rcp.viewers.preview.toolbar");

    /** Size of the icons of the toolbars of the RCP at 100% ({@code ViewerIcons}, {@code ResultsTablePart}). */
    private static final int TOOLBAR_ICON_SIZE = 16;

    private static final long TIMEOUT_MS = 60_000;

    private final SWTBot bot = MainWindow.bot();

    @Test
    public void theCopiesAreResourcesOfTheCoreBundle() throws IOException {
        Bundle core = FrameworkUtil.getBundle(LegacyIcons.class);
        assertNotNull("LegacyIcons comes from a bundle", core);
        assertEquals("iped.rcp.core", core.getSymbolicName());
        List<String> sample = List.of("icon/search16.png", "icon/search64.png", "ui/time.png", "ui/timeon.png",
                "ui/pin.png", "ui/prev.png", "ui/next.png", "ui/search.png", "ui/copy.png", "ui/up.png", "ui/down.png",
                "ui/cat/Categories.png", "ui/cat/blank.png", "ui/file/pdf.png", "ui/file/wbmP.png", "ui/mime/ares.png",
                "ui/tree/bookmarks-root.png", "ui/tree/drive.png", "ui/tree/folder-closed.png",
                ItemIcons.folder().resource(), ItemIcons.file().resource());
        for (String path : sample) {
            URL url = LegacyIcons.find(path);
            assertNotNull("the copy " + path, url);
            assertTrue("the copy " + path + " is a resource of iped.rcp.core: " + url,
                    url.getHost().startsWith(core.getBundleId() + "."));
            URL entry = core.getEntry(LegacyIcons.ROOT + path);
            assertNotNull("the entry of " + path, entry);
            try (InputStream copy = LegacyIcons.open(path); InputStream inBundle = entry.openStream()) {
                assertArrayEquals("the bytes of " + path, inBundle.readAllBytes(), copy.readAllBytes());
            }
        }
        assertEquals(List.of("search16.png", "search20.png", "search24.png", "search32.png", "search48.png",
                "search64.png"), LegacyIcons.list(LegacyIcons.ICON));
        assertEquals("the toolbar art, without the folders", List.of("copy.png", "down.png", "next.png", "pin.png",
                "prev.png", "search.png", "time.png", "timeon.png", "up.png"), LegacyIcons.list(LegacyIcons.UI));
        StringBuilder counts = new StringBuilder();
        for (String folder : List.of(LegacyIcons.CATEGORIES, "ui/file", "ui/mime", "ui/tree")) {
            List<String> names = LegacyIcons.list(folder);
            assertTrue("the copies of " + folder + " are listed", !names.isEmpty());
            for (String name : names) {
                assertNotNull("the listed copy " + folder + "/" + name, LegacyIcons.find(folder + "/" + name));
            }
            counts.append(' ').append(folder).append('=').append(names.size());
        }
        LOGGER.info("T207: the copies are resources of iped.rcp.core (bundle {}), listed:{}", core.getBundleId(),
                counts);
    }

    @Test
    public void theMainWindowShowsTheSixSizesOfTheLegacySearchIcon() {
        Shell main = MainWindow.shell();
        waitFor("the main window shows its icons", () -> UIThreadRunnable
                .syncExec((Result<Boolean>) () -> !main.isDisposed() && main.getImages().length > 0));
        List<Rectangle> sizes = UIThreadRunnable.syncExec((Result<List<Rectangle>>) () -> {
            List<Rectangle> bounds = new ArrayList<>();
            for (Image image : main.getImages()) {
                bounds.add(image.getBounds());
            }
            bounds.sort(Comparator.comparingInt((Rectangle bound) -> bound.width));
            return bounds;
        });
        List<Rectangle> expected = new ArrayList<>();
        for (int size : new int[] { 16, 20, 24, 32, 48, 64 }) {
            expected.add(new Rectangle(0, 0, size, size));
        }
        assertEquals("the icons of the main window: search16.png to search64.png", expected, sizes);
    }

    @Test
    public void theTimelineToggleAndTheViewerChromeShowTheLegacyArt() {
        createParts(RESULTS_PART_ID, PREVIEW_PART_ID);
        Rectangle toolbarIcon = new Rectangle(0, 0, TOOLBAR_ICON_SIZE, TOOLBAR_ICON_SIZE);
        assertEquals("the timeline toggle of the results table (time.png)", toolbarIcon,
                imageBounds(ToolItem.class, ResultsTablePart.TIMELINE_TOGGLE_WIDGET_ID));
        for (String id : PREVIEW_CHROME) {
            assertEquals("the chrome of the Preview part: " + id, toolbarIcon, imageBounds(ToolItem.class, id));
        }
    }

    @Test
    public void theCategoryTreeShowsTheLegacyCategoryIcon() {
        assumeTrue("the UI harness has no case open (-Dcase.dir)",
                service(ICaseSessionManager.class).getSession() != null);
        createParts(CATEGORY_PART_ID);
        int size = UIThreadRunnable.syncExec((Result<Integer>) () -> IconSizes.get(IconSizes.CATEGORIES));
        assertEquals("the icon of the root of the category tree (Categories.png)", new Rectangle(0, 0, size, size),
                imageBounds(Tree.class, CategoryTreePart.TREE_WIDGET_ID));
    }

    /** Creates the parts that no earlier class created, without bringing them to the front. */
    private static void createParts(String... partIds) {
        Shell main = MainWindow.shell();
        UIThreadRunnable.syncExec((VoidResult) () -> {
            MWindow window = (MWindow) main.getData("modelElement"); //$NON-NLS-1$
            EPartService parts = window.getContext().get(EPartService.class);
            for (String partId : partIds) {
                parts.showPart(partId, PartState.CREATE);
            }
        });
    }

    /**
     * The bounds of the image of the tool item, or of the first item of the
     * tree, with the SWTBot id {@code id} under the main window, once it shows
     * one (at most {@link #TIMEOUT_MS}).
     */
    private Rectangle imageBounds(Class<? extends Widget> type, String id) {
        Shell main = MainWindow.shell();
        Rectangle[] bounds = new Rectangle[1];
        waitFor("an image on " + id, () -> UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            Image image = imageOf(find(main, type, id));
            bounds[0] = image == null ? null : image.getBounds();
            return bounds[0] != null;
        }));
        return bounds[0];
    }

    /** UI thread: the image of a tool item, or of the first item of a tree; {@code null} without one. */
    private static Image imageOf(Widget widget) {
        if (widget instanceof ToolItem item && !item.isDisposed()) {
            return item.getImage();
        }
        if (widget instanceof Tree tree && !tree.isDisposed() && tree.getItemCount() > 0) {
            return tree.getItem(0).getImage();
        }
        return null;
    }

    /** UI thread: the widget of {@code type} with the SWTBot id {@code id} under {@code parent}, shown or not. */
    private static Widget find(Composite parent, Class<? extends Widget> type, String id) {
        if (parent == null || parent.isDisposed()) {
            return null;
        }
        if (type.isInstance(parent) && id.equals(parent.getData(SWTBOT_KEY))) {
            return parent;
        }
        if (parent instanceof ToolBar bar) {
            for (ToolItem item : bar.getItems()) {
                if (type.isInstance(item) && id.equals(item.getData(SWTBOT_KEY))) {
                    return item;
                }
            }
        }
        for (Control child : parent.getChildren()) {
            if (child instanceof Composite composite) {
                Widget found = find(composite, type, id);
                if (found != null) {
                    return found;
                }
            } else if (type.isInstance(child) && id.equals(child.getData(SWTBOT_KEY))) {
                return child;
            }
        }
        return null;
    }

    private void waitFor(String what, BooleanSupplier condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return what + " (" + TIMEOUT_MS + " ms)";
            }
        }, TIMEOUT_MS);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(LegacyArtTest.class).getBundleContext();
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
