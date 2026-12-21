package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCanvas;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTreeItem;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.app.theme.ThemeManager;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;
import iped.rcp.views.gallery.GalleryPart;

/**
 * SWTBot flow for US2 (task T024, FR-008/FR-009/FR-016, SC-004): filter
 * combination plus virtual gallery scrolling without UI freeze, inside the
 * real e4 product launched by the tycho-surefire UI harness (same harness as
 * {@link TriageFlowTest}; enable with {@code -DskipUiTests=false
 * -Dcase.dir=<reference-case>}).
 *
 * <p>
 * Contract of widget ids published by the US2 parts (this test is written
 * first — TDD):
 * <ul>
 * <li>{@code iped.rcp.views.gallery} — Nebula Gallery (virtual mode);</li>
 * <li>{@code iped.rcp.views.categories.tree} — category tree (labels carry
 * the legacy {@code name (count)} format);</li>
 * <li>{@code iped.rcp.views.filters.duplicates} — duplicates filter toggle
 * of the filters panel.</li>
 * </ul>
 *
 * <p>
 * Task T106 (GA-04, KB-06): a row selected in the results table selects the
 * same cell of the gallery and scrolls to it; Shift+arrows and Shift+click
 * select the cells from the anchor cell, a click on one of several selected
 * cells selects it alone, and the table follows the gallery; the check box of
 * a cell and the check column of the table are the same state, both ways; and
 * Space and Ctrl/Alt+P act on the selected cells as in the table. Task T170
 * (GA-06): the right click opens the context menu of the table over the
 * selected cells. Task T183 (GA-09): Ctrl+A of the gallery highlights and
 * publishes every row of the case copy, the table following, without holding
 * the UI thread more than a second (the probe of T168, {@link UiThreadHold});
 * after Ctrl+A in the gallery or in the table, the menu, Space and the
 * bookmark manager of the gallery act on every row, also above the cells the
 * gallery selects; in a small result Ctrl+A selects every cell. The checked
 * states the tests change are put back, and so are the bookmark files of the
 * case ({@link CaseBookmarkFiles}). The T183 tests look the widgets up under
 * the main window shell. Task T267 (AN-06): under the dark theme the gallery
 * takes the background, the cell, highlight, outline and text colors of the
 * legacy {@code DarkTheme}, and the notice its dark warning color; the light
 * theme as before.
 */
public class FiltersGalleryTest {

    public static final String GALLERY_ID = "iped.rcp.views.gallery";
    public static final String CATEGORY_TREE_ID = "iped.rcp.views.categories.tree";
    public static final String DUPLICATES_TOGGLE_ID = "iped.rcp.views.filters.duplicates";

    /**
     * Tab labels of the parts involved. Since T047 the lifecycle localizes
     * the model labels from the central catalogs, so the lookups resolve the
     * same keys (locale-aware: the harness runs under the system locale).
     * e4 renders stack parts lazily: each tab must be activated before its
     * widgets exist.
     */
    private static final String GALLERY_TAB = iped.rcp.core.i18n.Messages.getString("App.Gallery");
    private static final String CATEGORIES_TAB = iped.rcp.core.i18n.Messages.getString("CategoryTreeModel.RootName");
    private static final String FILTERS_TAB = iped.rcp.core.i18n.Messages.getString("App.appliedFilters");
    private static final String RESULTS_TAB = iped.rcp.core.i18n.Messages.getString("App.Table");

    private static final long SEARCH_TIMEOUT_MS = 120_000;

    /** Image search of the thumbnail check (T122): JPEG files by their type. */
    private static final String IMAGES_QUERY = "type:jpg";

    /** Leading gallery tiles probed for a thumbnail. */
    private static final int THUMB_PROBE = 12;

    /** SC-004 spirit: no UI-thread freeze longer than 1s while scrolling. */
    private static final long MAX_UI_FREEZE_MS = 1_000;

    /** Legacy category label: {@code Localized Name (1.234)}. */
    private static final Pattern CATEGORY_LABEL = Pattern.compile("^(.*) \\(([\\d.,\\u00A0\\u202F]+)\\)$");

    private static final Logger LOGGER = LoggerFactory.getLogger(FiltersGalleryTest.class);

    private final SWTBot bot = MainWindow.bot();

    /**
     * SWTBot only finds VISIBLE widgets: leave the Results tab selected for
     * whatever test runs next in the same workbench (TriageFlowTest looks the
     * table up fresh), and the whole case listed, as {@code TableIconsTest}
     * leaves it: the next class may take the listing it finds for the case
     * (audit of the wave 4 integration, 2026-12-12; the order of the classes
     * is the order of the file system, alphabetical only on NTFS).
     */
    @org.junit.After
    public void restoreResultsTab() {
        try {
            SWTBot main = MainWindow.bot();
            main.cTabItem(RESULTS_TAB).activate();
            ResultSet current = service(SearchService.class).getCurrent();
            if (current != null && !current.queryText().isEmpty()) {
                SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
            }
        } catch (RuntimeException e) {
            // workbench in a bad state: the test already failed elsewhere
            LOGGER.warn("Could not restore the workbench after the test", e);
        }
    }

    @Test
    public void filterCombinationAndGalleryScrolling() throws Exception {
        // 1. baseline: search everything. Empty text = match-all, the SAME
        // query base of the category tree counts (T015 learning: "*" parses
        // to a slightly different query than the empty text). The helper
        // waits for this search itself: rows an earlier test left in the
        // table would pass a wait on the row count before it even ran
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        int allItems = table.rowCount();
        assertTrue("reference case must list items", allItems > 0);

        // 2. gallery mirrors the active result set (FR-008)
        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = findGallery();
        assertNotNull("gallery part must publish its widget id", gallery);
        waitForGalleryCount(gallery, allItems);

        // 3. scroll storm across the whole virtual range: the UI thread must
        // stay responsive (SC-004 — no freeze > 1s); thumb decoding is async
        int[] stops = { 0, allItems / 4, allItems / 2, (allItems * 3) / 4, allItems - 1 };
        for (int pass = 0; pass < 2; pass++) {
            for (int index : stops) {
                final int target = Math.max(0, index);
                long start = System.currentTimeMillis();
                UIThreadRunnable.syncExec((VoidResult) () -> {
                    GalleryItem group = gallery.getItem(0);
                    GalleryItem item = group.getItem(target);
                    if (item != null) {
                        gallery.showItem(item);
                    }
                });
                long elapsed = System.currentTimeMillis() - start;
                assertTrue("gallery scroll to index " + target + " blocked the UI thread for " + elapsed + "ms",
                        elapsed < MAX_UI_FREEZE_MS);
            }
        }
        // round-trip probe after the storm: UI thread free again within 1s
        long start = System.currentTimeMillis();
        UIThreadRunnable.syncExec((VoidResult) () -> {
        });
        assertTrue("UI thread still blocked after gallery scrolling",
                System.currentTimeMillis() - start < MAX_UI_FREEZE_MS);

        // 4. filter 1: category tree selection (FR-009) — table and gallery
        // shrink to the category count shown on the tree label
        bot.cTabItem(CATEGORIES_TAB).activate();
        SWTBotTree categories = bot.treeWithId(CATEGORY_TREE_ID);
        SWTBotTreeItem root = categories.getAllItems()[0];
        root.expand();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return root.getItems().length > 0;
            }

            @Override
            public String getFailureMessage() {
                return "category tree root has no children (root label: " + root.getText() + ")";
            }
        }, SEARCH_TIMEOUT_MS);
        SWTBotTreeItem categoryNode = findFilterableCategory(root, allItems, 2);
        assertNotNull("no category with 0 < count < " + allItems + "; root=[" + root.getText() + "] tree: "
                + treeLabels(root, 2), categoryNode);
        int categoryCount = parseCategoryCount(categoryNode.getText());
        categoryNode.select();
        assertEquals("category filter must narrow the table to the category count", categoryCount,
                waitForRowCount(table, count -> count == categoryCount,
                        "table row count did not converge to the category count"));
        waitForGalleryCount(gallery, categoryCount);

        // 5. filter 2 combined: duplicates toggle (FR-016/FI-04) on top of the
        // category — never grows the result; gallery stays in sync
        bot.cTabItem(FILTERS_TAB).activate();
        SWTBotCheckBox duplicates = bot.checkBoxWithId(DUPLICATES_TOGGLE_ID);
        duplicates.click();
        int combined = waitForStableRowCount(table);
        assertTrue("combined filters must not grow the result (" + combined + " > " + categoryCount + ")",
                combined <= categoryCount);
        waitForGalleryCount(gallery, combined);

        // 6. clear: duplicates off, category back to root — full result again
        duplicates.click();
        waitForRowCount(table, count -> count == categoryCount, "removing duplicates filter did not restore counts");
        root.select();
        waitForRowCount(table, count -> count == allItems, "clearing the category filter did not restore the result");
        waitForGalleryCount(gallery, allItems);
    }

    /**
     * T122 (FR-008/FR-031): the gallery tiles of an image search get their
     * thumbnails inside the product, decoded through the headless boundary
     * ({@code AwtImages} pixels as {@code ArgbImage}, turned into image data by
     * {@code SwtImageData}). The pixel comparison of 50 thumbnails with the
     * pre-T122 pipeline runs headless in {@code GalleryThumbParityTest}
     * ({@code -Dcase.dir}): the SWT image of a tile holds the thumbnail scaled to
     * the monitor zoom, not the decoded pixels.
     */
    @Test
    public void imageSearchShowsThumbnailsInTheGallery() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, IMAGES_QUERY, SEARCH_TIMEOUT_MS);
        int images = table.rowCount();
        assumeTrue("the reference case has no " + IMAGES_QUERY + " item", images > 0);

        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = findGallery();
        assertNotNull("gallery part must publish its widget id", gallery);
        waitForGalleryCount(gallery, images);
        int probe = Math.min(images, THUMB_PROBE);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return tilesWithThumbnail(gallery, probe) > 0;
            }

            @Override
            public String getFailureMessage() {
                return "none of the first " + probe + " gallery tiles of '" + IMAGES_QUERY + "' got a thumbnail";
            }
        }, SEARCH_TIMEOUT_MS);
    }

    /**
     * Review of task T189 (wave 4 lane D, 2026-12-12): the cells on the screen
     * keep their thumbnails when the thumbnail cache would hold fewer images
     * than the cells the gallery shows. A cell whose image the cache lets go
     * asks for it again when it is drawn (T189), and the widget draws a cell
     * again as soon as its image goes: with fewer images than cells on the
     * screen (the 1,000 images of the legacy bound against the smallest cells
     * on a large screen), each decode let go the image of another cell on the
     * screen, which decoded again, without end. The test hook
     * {@link GalleryPart#setImageCacheSizeForTests} puts the bound below the cells
     * on the screen of the tests; the cache keeps twice the cells the gallery
     * shows, so the cells settle with their thumbnails and stay so.
     */
    @Test
    public void theCellsOnTheScreenKeepTheirThumbnailsWhenTheCacheBoundIsBelowThem() throws Exception {
        assumeCase();
        SWTBot main = MainWindow.bot();
        SWTBotTable table = SearchBarDriver.runSearch(main, IMAGES_QUERY, SEARCH_TIMEOUT_MS);
        int images = table.rowCount();
        assumeTrue("the case needs more than " + HOOKED_CACHE_BOUND + " " + IMAGES_QUERY + " items",
                images > HOOKED_CACHE_BOUND);
        GalleryPart.setImageCacheSizeForTests(HOOKED_CACHE_BOUND);
        try {
            Gallery gallery = showGallery(main, images);
            int[][] settled = new int[1][];
            waitUntil("the cells on the screen must get their thumbnails", () -> {
                int[] cells = cellsOnTheScreen(gallery);
                settled[0] = cells;
                return cells[0] > 0 && cells[1] == 0;
            });
            assumeTrue("the screen of the tests must show more thumbnails than the bound of the hook: "
                    + Arrays.toString(settled[0]), settled[0][2] > HOOKED_CACHE_BOUND);
            // the cells stay so: none loads again, none holds a disposed image
            long end = System.currentTimeMillis() + SETTLED_MS;
            while (System.currentTimeMillis() < end) {
                int[] cells = cellsOnTheScreen(gallery);
                assertEquals("no cell on the screen may load its thumbnail again: " + Arrays.toString(cells), 0,
                        cells[1]);
                assertEquals("no cell on the screen may hold a disposed image: " + Arrays.toString(cells), 0,
                        cells[3]);
                Thread.sleep(100);
            }
            LOGGER.info("T189 review: {} cells on the screen ({} with a thumbnail) stayed settled with a cache bound"
                    + " of {} for the hook", settled[0][0], settled[0][2], HOOKED_CACHE_BOUND);
        } finally {
            GalleryPart.setImageCacheSizeForTests(0);
            main.cTabItem(RESULTS_TAB).activate();
        }
    }

    /** The bound the test hook gives the thumbnail cache: below the cells on the screen of the tests. */
    private static final int HOOKED_CACHE_BOUND = 2;

    /** How long the cells on the screen must stay settled. */
    private static final long SETTLED_MS = 3_000;

    /**
     * The cells of the gallery on the screen, scrolled to the top: {how many,
     * how many load ("..." as the name), how many hold a thumbnail, how many
     * hold a disposed image}. Reads only the leading cells that can be on the
     * screen, by their bounds.
     */
    private static int[] cellsOnTheScreen(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            int[] counts = new int[4];
            if (gallery.isDisposed() || gallery.getItemCount() == 0) {
                return counts;
            }
            GalleryItem group = gallery.getItem(0);
            if (group.getItemCount() == 0) {
                return counts;
            }
            gallery.showItem(group.getItem(0));
            Rectangle area = gallery.getClientArea();
            for (int row = 0; row < Math.min(group.getItemCount(), 400); row++) {
                GalleryItem cell = group.getItem(row);
                if (!cell.getBounds().intersects(area)) {
                    continue;
                }
                counts[0]++;
                if ("...".equals(cell.getText())) {
                    counts[1]++;
                }
                if (cell.getImage() != null) {
                    if (cell.getImage().isDisposed()) {
                        counts[3]++;
                    } else {
                        counts[2]++;
                    }
                }
            }
            return counts;
        });
    }

    /**
     * Leading tiles that hold a thumbnail. Asking the virtual group for an item
     * fills it, which schedules its decode.
     */
    private static int tilesWithThumbnail(Gallery gallery, int probe) {
        return UIThreadRunnable.syncExec((IntResult) () -> {
            if (gallery.isDisposed() || gallery.getItemCount() == 0) {
                return 0;
            }
            GalleryItem group = gallery.getItem(0);
            int count = 0;
            for (int i = 0; i < Math.min(probe, group.getItemCount()); i++) {
                GalleryItem item = group.getItem(i);
                if (item != null && item.getImage() != null && !item.getImage().isDisposed()) {
                    count++;
                }
            }
            return count;
        });
    }

    private interface CountCondition {
        boolean test(int count);
    }

    private int waitForRowCount(SWTBotTable table, CountCondition condition, String failureMessage) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.test(table.rowCount());
            }

            @Override
            public String getFailureMessage() {
                return failureMessage + " (rows=" + table.rowCount() + ")";
            }
        }, SEARCH_TIMEOUT_MS);
        return table.rowCount();
    }

    /** Waits until the row count stops changing (search job finished). */
    private int waitForStableRowCount(SWTBotTable table) {
        long deadline = System.currentTimeMillis() + SEARCH_TIMEOUT_MS;
        int last = -1;
        while (System.currentTimeMillis() < deadline) {
            int current = table.rowCount();
            if (current == last) {
                return current;
            }
            last = current;
            bot.sleep(1000);
        }
        return last;
    }

    private void waitForGalleryCount(Gallery gallery, int expected) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return galleryItemCount(gallery) == expected;
            }

            @Override
            public String getFailureMessage() {
                return "gallery count " + galleryItemCount(gallery) + " did not converge to " + expected;
            }
        }, SEARCH_TIMEOUT_MS);
    }

    private static int galleryItemCount(Gallery gallery) {
        return UIThreadRunnable.syncExec((IntResult) () -> {
            if (gallery.isDisposed() || gallery.getItemCount() == 0) {
                return -1;
            }
            return gallery.getItem(0).getItemCount();
        });
    }

    /**
     * Finds the gallery widget by its SWTBot id, walking the widget tree
     * (matcher-based lookup would need org.hamcrest in the test runtime).
     */
    private Gallery findGallery() {
        Shell main = MainWindow.shell();
        return UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(main));
    }

    private static Gallery findGallery(Composite parent) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery && GALLERY_ID.equals(child.getData("org.eclipse.swtbot.widget.key"))) {
                return (Gallery) child;
            }
            if (child instanceof Composite composite) {
                Gallery nested = findGallery(composite);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * First category whose count narrows the result (0 &lt; count &lt;
     * total), searched to a BOUNDED depth (JFace materializes deeper levels
     * lazily through dummy items; unbounded recursion is unsafe here).
     */
    private SWTBotTreeItem findFilterableCategory(SWTBotTreeItem node, int total, int depth) {
        for (SWTBotTreeItem item : node.getItems()) {
            int count = parseCategoryCount(item.getText());
            if (count > 0 && count < total) {
                return item;
            }
            if (depth > 1 && !item.getText().isBlank()) {
                item.expand();
                SWTBotTreeItem nested = findFilterableCategory(item, total, depth - 1);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static String treeLabels(SWTBotTreeItem node, int depth) {
        StringBuilder labels = new StringBuilder();
        for (SWTBotTreeItem item : node.getItems()) {
            labels.append('[').append(item.getText()).append("] ");
            if (depth > 1) {
                labels.append("{ ").append(treeLabels(item, depth - 1)).append("} ");
            }
        }
        return labels.toString();
    }

    private static int parseCategoryCount(String label) {
        Matcher matcher = CATEGORY_LABEL.matcher(label);
        if (!matcher.matches()) {
            return -1;
        }
        String digits = matcher.group(2).replaceAll("\\D", "");
        return digits.isEmpty() ? -1 : Integer.parseInt(digits);
    }

    // ------------------------------------------------------------------
    // T106: table -> gallery selection, check box of the cells, shared keys

    /** Data key of a gallery cell with its row ({@code ResultGallery.ROW_KEY}, contract of this test). */
    private static final String ROW_KEY = "iped.rcp.views.gallery.row";

    @Test
    public void aTableSelectionSelectsAndScrollsTheGallery() throws Exception {
        assumeCase();
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        int rows = table.rowCount();
        assumeTrue("the case needs items", rows > 1);
        Gallery gallery = showGallery(rows);
        bot.cTabItem(RESULTS_TAB).activate();
        int row = Math.min(rows - 1, 400);
        table.select(row);
        bot.cTabItem(GALLERY_TAB).activate();
        waitUntil("the gallery must select row " + row + " and scroll to it",
                () -> Arrays.equals(new int[] { row }, selectedRows(gallery)) && cellVisible(gallery, row));
    }

    @Test
    public void shiftArrowsAndShiftClickSelectFromTheAnchorAndTheTableFollows() throws Exception {
        assumeCase();
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        int rows = table.rowCount();
        assumeTrue("the case needs four items", rows >= 4);
        Gallery gallery = showGallery(rows);
        bot.cTabItem(RESULTS_TAB).activate();
        table.select(1);
        bot.cTabItem(GALLERY_TAB).activate();
        waitUntil("the gallery must follow the table", () -> Arrays.equals(new int[] { 1 }, selectedRows(gallery)));

        // the anchor is the row the table selected: Shift+Right twice selects 1..3
        pressKey(gallery, (char) 0, SWT.ARROW_RIGHT, SWT.SHIFT);
        pressKey(gallery, (char) 0, SWT.ARROW_RIGHT, SWT.SHIFT);
        waitUntil("Shift+Right must select from the anchor: " + Arrays.toString(selectedRows(gallery)),
                () -> Arrays.equals(new int[] { 1, 2, 3 }, selectedRows(gallery)));
        // Shift+Left three times crosses the anchor: 0..1
        for (int i = 0; i < 3; i++) {
            pressKey(gallery, (char) 0, SWT.ARROW_LEFT, SWT.SHIFT);
        }
        waitUntil("Shift+Left must cross the anchor: " + Arrays.toString(selectedRows(gallery)),
                () -> Arrays.equals(new int[] { 0, 1 }, selectedRows(gallery)));
        waitUntil("the table must follow the gallery", () -> Arrays.equals(new int[] { 0, 1 }, tableRows(table)));

        // Shift+click ranges from the anchor too, not from the cell selected last
        click(gallery, 3, SWT.SHIFT);
        waitUntil("Shift+click must select from the anchor: " + Arrays.toString(selectedRows(gallery)),
                () -> Arrays.equals(new int[] { 1, 2, 3 }, selectedRows(gallery)));
        // a click on one of the selected cells selects it alone, and the table follows
        click(gallery, 2, 0);
        waitUntil("a click on a selected cell must select it alone",
                () -> Arrays.equals(new int[] { 2 }, selectedRows(gallery))
                        && Arrays.equals(new int[] { 2 }, tableRows(table)));
        // an arrow without Shift selects the next cell alone
        pressKey(gallery, (char) 0, SWT.ARROW_RIGHT, 0);
        waitUntil("Right must select the next cell alone",
                () -> Arrays.equals(new int[] { 3 }, selectedRows(gallery))
                        && Arrays.equals(new int[] { 3 }, tableRows(table)));
    }

    @Test
    public void theCellCheckBoxAndTheTableCheckColumnAreTheSameState() throws Exception {
        assumeCase();
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
        BookmarkService bookmarks = service(BookmarkService.class);
        Map<ItemId, Boolean> initial = new HashMap<>();
        try {
            SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
            assumeTrue("the case needs items", table.rowCount() > 0);
            Gallery gallery = showGallery(table.rowCount());
            ItemId first = itemOfRow(0);
            initial.put(first, bookmarks.isChecked(first));
            boolean before = initial.get(first);

            clickCheckBox(gallery, 0);
            waitUntil("the check box of the cell must toggle the item", () -> bookmarks.isChecked(first) == !before);
            bot.cTabItem(RESULTS_TAB).activate();
            SWTBotTable shown = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
            waitUntil("the table must show the state set in the gallery",
                    () -> shown.getTableItem(0).isChecked() == !before);

            shown.getTableItem(0).toggleCheck();
            waitUntil("the check column must toggle the item back", () -> bookmarks.isChecked(first) == before);
        } finally {
            putBack(bookmarks, initial, files);
        }
    }

    @Test
    public void spaceAndTheCheckKeysActOnTheSelectedCells() throws Exception {
        assumeCase();
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
        BookmarkService bookmarks = service(BookmarkService.class);
        Map<ItemId, Boolean> initial = new HashMap<>();
        try {
            SWTBotTable table = SearchBarDriver.runSearch(bot, BasicProps.SUBITEM + ":true", SEARCH_TIMEOUT_MS);
            assumeTrue("the case needs two subitems", table.rowCount() >= 2);
            Gallery gallery = showGallery(table.rowCount());
            bot.cTabItem(RESULTS_TAB).activate();
            table.select(0, 1);
            bot.cTabItem(GALLERY_TAB).activate();
            waitUntil("the gallery must follow the two selected rows",
                    () -> Arrays.equals(new int[] { 0, 1 }, selectedRows(gallery)));

            ItemId a = itemOfRow(0);
            ItemId b = itemOfRow(1);
            ItemId parent = parentOf(a);
            for (ItemId id : List.of(a, b, parent)) {
                initial.put(id, bookmarks.isChecked(id));
            }
            // Space: both cells take the inverse of the first one
            boolean target = !bookmarks.isChecked(a);
            pressKey(gallery, ' ', ' ', 0);
            waitUntil("Space must set both cells", () -> bookmarks.isChecked(a) == target && bookmarks.isChecked(b) == target);
            pressKey(gallery, ' ', ' ', 0);
            waitUntil("Space again must reset both cells",
                    () -> bookmarks.isChecked(a) == !target && bookmarks.isChecked(b) == !target);

            // Ctrl+P checks the cells and their parents, Alt+P unchecks them
            pressKey(gallery, (char) 0x10, 'p', SWT.MOD1);
            waitUntil("Ctrl+P must check the cells and their parent",
                    () -> bookmarks.isChecked(a) && bookmarks.isChecked(b) && bookmarks.isChecked(parent));
            pressKey(gallery, (char) 0, 'p', SWT.ALT);
            waitUntil("Alt+P must uncheck the cells and their parent",
                    () -> !bookmarks.isChecked(a) && !bookmarks.isChecked(b) && !bookmarks.isChecked(parent));
        } finally {
            putBack(bookmarks, initial, files);
        }
    }

    // ------------------------------------------------------------------
    // T170: the context menu of the results table, opened on the gallery

    /** Bookmark of the context menu test (T170); the test is skipped when the case has it. */
    private static final String MENU_BOOKMARK = "T170 menu àç";

    /** How long the bookmark manager may take to open or close. */
    private static final long DIALOG_TIMEOUT_MS = 30_000;

    /**
     * Task T170 (GA-06, legacy {@code GalleryListener.java:87-92} and
     * {@code ResultTableListener.java:155-171,186-205}): the right click on a
     * selected cell keeps the selection and opens the menu of the results
     * table, with the same items and the same enablement as the menu of the
     * table over the same rows; "check highlighted items" and "uncheck
     * highlighted items" set the selected cells, and the bookmark manager it
     * opens adds the selected cells to a bookmark. A right click on a cell that
     * is not selected selects that cell alone, and the menu acts on it.
     */
    @Test
    public void theRightClickOpensTheMenuOfTheTableOverTheSelectedCells() throws Exception {
        assumeCase();
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
        BookmarkService bookmarks = service(BookmarkService.class);
        assumeTrue("the case already has the bookmark " + MENU_BOOKMARK,
                !bookmarks.getBookmarkNames().contains(MENU_BOOKMARK));
        Map<ItemId, Boolean> initial = new HashMap<>();
        boolean created = false;
        try {
            SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
            assumeTrue("the case needs four items", table.rowCount() >= 4);
            Gallery gallery = showGallery(table.rowCount());
            click(gallery, 1, 0);
            click(gallery, 2, SWT.SHIFT);
            waitUntil("the gallery must select rows 1 and 2",
                    () -> Arrays.equals(new int[] { 1, 2 }, selectedRows(gallery)));
            waitUntil("the table must follow the gallery", () -> Arrays.equals(new int[] { 1, 2 }, tableRows(table)));
            ItemId a = itemOfRow(1);
            ItemId b = itemOfRow(2);
            ItemId other = itemOfRow(3);
            for (ItemId id : List.of(a, b, other)) {
                initial.put(id, bookmarks.isChecked(id));
            }

            // the right mouse down on a selected cell keeps the selection, and
            // the menu is the one of the table over the same rows
            rightPress(gallery, 2);
            assertArrayEquals("the right click on a selected cell must keep the selection", new int[] { 1, 2 },
                    selectedRows(gallery));
            List<String> galleryMenu = describe(new SWTBotCanvas(gallery).contextMenu());
            bot.cTabItem(RESULTS_TAB).activate();
            List<String> tableMenu = describe(table.contextMenu());
            bot.cTabItem(GALLERY_TAB).activate();
            assertEquals("the gallery must open the menu of the table, with the same enablement", tableMenu,
                    galleryMenu);
            String check = Messages.getString("MenuClass.CheckHighlighted");
            String uncheck = Messages.getString("MenuClass.UnCheckHighlighted");
            String space = "\t" + Messages.getString("RcpKey.Space");
            assertEquals("the legacy top items, with the key that does the same: " + galleryMenu,
                    List.of(check + space, uncheck + space), galleryMenu.subList(0, 2));

            // "check" and "uncheck" set the selected cells, and the table shows it
            new SWTBotCanvas(gallery).contextMenu().menu(check).click();
            waitUntil("'check highlighted items' must check the two selected cells",
                    () -> bookmarks.isChecked(a) && bookmarks.isChecked(b));
            assertEquals("a cell not selected keeps its state", initial.get(other), bookmarks.isChecked(other));
            waitUntil("the check column of the table must show the two checked items",
                    () -> tableChecked(table, 1) && tableChecked(table, 2));
            new SWTBotCanvas(gallery).contextMenu().menu(uncheck).click();
            waitUntil("'uncheck highlighted items' must uncheck the two selected cells",
                    () -> !bookmarks.isChecked(a) && !bookmarks.isChecked(b));
            assertEquals("a cell not selected keeps its state", initial.get(other), bookmarks.isChecked(other));

            // the bookmark manager of the menu adds the selected cells
            bookmarks.createBookmark(MENU_BOOKMARK);
            created = true;
            new SWTBotCanvas(gallery).contextMenu().menu(Messages.getString("MenuClass.ManageBookmarks")).click();
            SWTBotShell manager = waitForManager();
            SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
            int bookmarkRow = rowOf(list, MENU_BOOKMARK);
            assertTrue("the manager must list the test bookmark", bookmarkRow >= 0);
            list.select(bookmarkRow);
            manager.bot().button(Messages.getString("BookmarksManager.Add")).click();
            waitUntil("the bookmark must get the two selected cells",
                    () -> bookmarks.getBookmarkCount(MENU_BOOKMARK) == 2);
            manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(manager), DIALOG_TIMEOUT_MS);
            assertTrue("the first selected cell is in the bookmark",
                    bookmarks.getBookmarksOf(a).contains(MENU_BOOKMARK));
            assertTrue("the second selected cell is in the bookmark",
                    bookmarks.getBookmarksOf(b).contains(MENU_BOOKMARK));
            assertFalse("a cell not selected stays out", bookmarks.getBookmarksOf(other).contains(MENU_BOOKMARK));

            // a right click on a cell not selected selects it alone, and the menu acts on it
            rightPress(gallery, 3);
            waitUntil("the right click must select the cell under the pointer alone",
                    () -> Arrays.equals(new int[] { 3 }, selectedRows(gallery)));
            boolean before = bookmarks.isChecked(other);
            new SWTBotCanvas(gallery).contextMenu().menu(before ? uncheck : check).click();
            waitUntil("the menu must act on the cell clicked", () -> bookmarks.isChecked(other) == !before);
            assertFalse("the cells selected before are left as they were",
                    bookmarks.isChecked(a) || bookmarks.isChecked(b));
        } finally {
            closeManagers();
            try {
                if (created && bookmarks.getBookmarkNames().contains(MENU_BOOKMARK)) {
                    bookmarks.deleteBookmark(MENU_BOOKMARK);
                }
            } finally {
                putBack(bookmarks, initial, files);
            }
        }
    }

    // ------------------------------------------------------------------
    // T183: Ctrl+A in the gallery, and the menu and the keys of the gallery
    // over every row of a selection larger than the cells it holds

    /** Bookmark of the T183 tests; the tests are skipped when the case has it. */
    private static final String CTRL_A_BOOKMARK = "T183 Ctrl+A àç";

    /** The key the T183 leg gives {@link #CTRL_A_BOOKMARK}: Ctrl+Shift+F10, which no test bookmark holds. */
    private static final int CTRL_A_KEY_MODIFIERS = SWT.CTRL | SWT.SHIFT;
    private static final int CTRL_A_KEY_CODE = SWT.F10;
    private static final int CTRL_A_KEY = CTRL_A_KEY_MODIFIERS | CTRL_A_KEY_CODE;

    /** The probe of T168: the UI thread may not be held longer than this by Ctrl+A of the gallery. */
    private static final long MAX_CTRL_A_HOLD_MS = 1_000;

    /** Most cells the gallery selects ({@code GalleryPart.MAX_SELECTED_CELLS}, contract of this test). */
    private static final int MAX_SELECTED_CELLS = 10_000;

    /** How long a bulk action over every row of the case (checks, a bookmark) may take. */
    private static final long BULK_TIMEOUT_MS = 120_000;

    /**
     * Task T183 (GA-09): Ctrl+A in the gallery over the whole case (more cells
     * than the gallery selects) highlights and publishes every row, and the
     * results table highlights them all, without holding the UI thread more
     * than a second; the lead cell alone stays selected in the gallery, and
     * stands for every row: Space and "check highlighted items" of the menu of
     * the gallery check every item of the case, and the bookmark manager the
     * menu opens adds every one of them to a bookmark. A Ctrl+click on a cell
     * then takes only its row out of the selection, as in the legacy gallery.
     */
    @Test
    public void ctrlAInTheGalleryHighlightsEveryRowAndItsMenuAndKeysActOnThemAll() throws Exception {
        assumeCase();
        BookmarkService bookmarks = service(BookmarkService.class);
        assumeTrue("the case already has the bookmark " + CTRL_A_BOOKMARK,
                !bookmarks.getBookmarkNames().contains(CTRL_A_BOOKMARK));
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
        List<IItemId> checkedBefore = bookmarks.getCheckedItems();
        SWTBot main = MainWindow.bot();
        SWTBotTable table = null;
        boolean created = false;
        try {
            table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
            ResultSet all = service(SearchService.class).getCurrent();
            int total = all.size();
            assumeTrue("the case must list more than " + MAX_SELECTED_CELLS + " items, it lists " + total,
                    total > MAX_SELECTED_CELLS);
            Gallery gallery = showGallery(main, total);

            // Ctrl+A of the gallery, with the UI thread timed until the table followed: by the
            // probe of T168, and by the time the key itself took on the UI thread (the table
            // follows within it, through the selection link)
            long longest;
            long keyMs;
            try (UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
                // the probe pings before the key
                Thread.sleep(2 * UiThreadHold.PING_MS);
                long start = System.nanoTime();
                assertTrue("the gallery must take Ctrl+A", pressSelectAll(gallery));
                keyMs = (System.nanoTime() - start) / 1_000_000;
                SWTBotTable shown = table;
                waitUntil("the table must highlight every row",
                        () -> highlightedCount(shown) == total && sharedSelectionSize() == total);
                // the tasks the selection posted run too
                Thread.sleep(500);
                hold.close();
                longest = hold.longestMs();
            }
            LOGGER.info("T183 Ctrl+A of the gallery over {} rows: the key took {} ms on the UI thread, which the "
                    + "probe saw held for {} ms at most", total, keyMs, longest);
            assertTrue("Ctrl+A of the gallery held the UI thread for " + longest + " ms (at most "
                    + MAX_CTRL_A_HOLD_MS + " ms)", longest <= MAX_CTRL_A_HOLD_MS);
            assertTrue("Ctrl+A of the gallery took " + keyMs + " ms on the UI thread (at most " + MAX_CTRL_A_HOLD_MS
                    + " ms)", keyMs <= MAX_CTRL_A_HOLD_MS);
            assertArrayEquals("the lead cell, the first one, stands for every row", new int[] { 0 },
                    selectedRows(gallery));
            assertEquals("the last item, never painted, is in the shared selection", itemOf(all, total - 1),
                    sharedSelectionItem(total - 1));

            // Space checks every item, as the first one is unchecked, and unchecks them again;
            // each action over every row holds the UI thread at most a second, as Ctrl+A
            ItemId first = itemOf(all, 0);
            bookmarks.setCheckedEngine(allItems(all), false);
            timedBulkAction("Space of the gallery", () -> pressKey(gallery, ' ', ' ', 0),
                    () -> bookmarks.getTotalChecked() == total);
            timedBulkAction("Space of the gallery again", () -> pressKey(gallery, ' ', ' ', 0),
                    () -> bookmarks.getTotalChecked() == 0);
            assertFalse(bookmarks.isChecked(first));

            // the menu of the gallery over the lead cell acts on every row
            String check = Messages.getString("MenuClass.CheckHighlighted");
            String uncheck = Messages.getString("MenuClass.UnCheckHighlighted");
            rightPress(gallery, 0);
            timedBulkAction("'check highlighted items' of the gallery",
                    () -> new SWTBotCanvas(gallery).contextMenu().menu(check).click(),
                    () -> bookmarks.getTotalChecked() == total);
            timedBulkAction("'uncheck highlighted items' of the gallery",
                    () -> new SWTBotCanvas(gallery).contextMenu().menu(uncheck).click(),
                    () -> bookmarks.getTotalChecked() == 0);

            // the bookmark manager of the menu of the gallery adds every row
            bookmarks.createBookmark(CTRL_A_BOOKMARK);
            created = true;
            addEveryRowThroughTheManagerOfTheGallery(gallery, bookmarks, total);
            assertTrue("the last item, never painted, is in the bookmark",
                    bookmarks.getBookmarksOf(itemOf(all, total - 1)).contains(CTRL_A_BOOKMARK));

            // the key of the bookmark with Alt takes every row out of it, and the key puts them back
            assumeTrue("the case already has the key of the test",
                    bookmarks.getBookmarkOfKey(CTRL_A_KEY).isEmpty());
            bookmarks.setKey(CTRL_A_BOOKMARK, CTRL_A_KEY);
            timedBulkAction("Alt and the key of the bookmark in the gallery",
                    () -> pressKey(gallery, (char) 0, CTRL_A_KEY_CODE, CTRL_A_KEY_MODIFIERS | SWT.ALT),
                    () -> bookmarks.getBookmarkCount(CTRL_A_BOOKMARK) == 0);
            timedBulkAction("the key of the bookmark in the gallery",
                    () -> pressKey(gallery, (char) 0, CTRL_A_KEY_CODE, CTRL_A_KEY_MODIFIERS),
                    () -> bookmarks.getBookmarkCount(CTRL_A_BOOKMARK) == total);

            // a Ctrl+click takes only its row out of the selection, and the table follows
            click(gallery, 1, SWT.MOD1);
            SWTBotTable shown = table;
            waitUntil("a Ctrl+click must take only its row out",
                    () -> highlightedCount(shown) == total - 1 && !rowHighlighted(shown, 1)
                            && sharedSelectionSize() == total - 1);
            pressKey(gallery, ' ', ' ', 0);
            waitUntil("Space must act on every row left", () -> bookmarks.getTotalChecked() == total - 1,
                    BULK_TIMEOUT_MS);
            assertFalse("the row taken out keeps its state", bookmarks.isChecked(itemOf(all, 1)));
        } finally {
            closeManagers();
            try {
                if (table != null) {
                    unselectEveryRow(table);
                }
                putBackChecked(bookmarks, checkedBefore);
                if (created && bookmarks.getBookmarkNames().contains(CTRL_A_BOOKMARK)) {
                    bookmarks.deleteBookmark(CTRL_A_BOOKMARK);
                }
            } finally {
                files.restore();
            }
        }
    }

    /**
     * Task T183 (GA-09): after Ctrl+A in the results table (no row highlighted
     * before: the gallery has no lead cell), a right click on any cell of the
     * gallery keeps the selection of every row, so "check highlighted items"
     * of its menu checks every item of the case; Space of the gallery does the
     * same, and the bookmark manager of its menu adds every row. Review of the
     * lane (2026-12-12): after another Ctrl+A of the table, a Ctrl+click in the
     * table takes one row out; the gallery keeps no cell for that row (it
     * selected it, and its keys acted on that row alone) and Space of the
     * gallery acts on every row left.
     */
    @Test
    public void afterCtrlAInTheTableTheMenuAndTheKeysOfTheGalleryActOnEveryRow() throws Exception {
        assumeCase();
        BookmarkService bookmarks = service(BookmarkService.class);
        assumeTrue("the case already has the bookmark " + CTRL_A_BOOKMARK,
                !bookmarks.getBookmarkNames().contains(CTRL_A_BOOKMARK));
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
        List<IItemId> checkedBefore = bookmarks.getCheckedItems();
        SWTBot main = MainWindow.bot();
        SWTBotTable table = null;
        boolean created = false;
        try {
            table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
            ResultSet all = service(SearchService.class).getCurrent();
            int total = all.size();
            assumeTrue("the case must list more than " + MAX_SELECTED_CELLS + " items, it lists " + total,
                    total > MAX_SELECTED_CELLS);
            Gallery gallery = showGallery(main, total);
            assertEquals("a new search highlights nothing", 0, highlightedCount(table));

            assertTrue("the table must take Ctrl+A", pressSelectAll(table));
            SWTBotTable shown = table;
            waitUntil("Ctrl+A of the table must highlight every row",
                    () -> highlightedCount(shown) == total && sharedSelectionSize() == total);
            assertArrayEquals("without a lead row the gallery selects no cell", new int[0], selectedRows(gallery));

            // Space of the gallery checks every item, holding the UI thread at most a second
            bookmarks.setCheckedEngine(allItems(all), false);
            timedBulkAction("Space of the gallery after Ctrl+A of the table", () -> pressKey(gallery, ' ', ' ', 0),
                    () -> bookmarks.getTotalChecked() == total);
            timedBulkAction("Space of the gallery again after Ctrl+A of the table",
                    () -> pressKey(gallery, ' ', ' ', 0), () -> bookmarks.getTotalChecked() == 0);

            // a right click on a cell of the selection keeps it, and the menu acts on every row
            rightPress(gallery, 2);
            assertArrayEquals("the right click must keep the selection, the cell standing for it", new int[] { 2 },
                    selectedRows(gallery));
            assertEquals("the table keeps every row highlighted", total, highlightedCount(table));
            timedBulkAction("'check highlighted items' of the gallery after Ctrl+A of the table",
                    () -> new SWTBotCanvas(gallery).contextMenu()
                            .menu(Messages.getString("MenuClass.CheckHighlighted")).click(),
                    () -> bookmarks.getTotalChecked() == total);
            timedBulkAction("'uncheck highlighted items' of the gallery after Ctrl+A of the table",
                    () -> new SWTBotCanvas(gallery).contextMenu()
                            .menu(Messages.getString("MenuClass.UnCheckHighlighted")).click(),
                    () -> bookmarks.getTotalChecked() == 0);

            bookmarks.createBookmark(CTRL_A_BOOKMARK);
            created = true;
            addEveryRowThroughTheManagerOfTheGallery(gallery, bookmarks, total);

            // a click on the cell that stands for the selection selects it alone, and the table follows
            click(gallery, 2, 0);
            waitUntil("a click on the cell must select its row alone",
                    () -> Arrays.equals(new int[] { 2 }, tableRows(shown)) && sharedSelectionSize() == 1);

            // review of the lane: Ctrl+A of the table again (lead row 2), then a Ctrl+click in the
            // table takes row 5 out; the gallery keeps no cell for it, and its keys act on every row left
            assertTrue("the table must take Ctrl+A", pressSelectAll(table));
            waitUntil("Ctrl+A of the table must highlight every row again",
                    () -> highlightedCount(shown) == total && sharedSelectionSize() == total);
            int out = 5;
            ctrlClickTableRow(table, out);
            waitUntil("a Ctrl+click in the table must take only its row out",
                    () -> highlightedCount(shown) == total - 1 && !rowHighlighted(shown, out)
                            && sharedSelectionSize() == total - 1);
            assertArrayEquals("the gallery keeps no cell for the row taken out", new int[0], selectedRows(gallery));
            pressKey(gallery, ' ', ' ', 0);
            waitUntil("Space of the gallery must act on every row left, not on the row taken out",
                    () -> bookmarks.getTotalChecked() == total - 1, BULK_TIMEOUT_MS);
            assertFalse("the row taken out keeps its state", bookmarks.isChecked(itemOf(all, out)));
        } finally {
            closeManagers();
            try {
                if (table != null) {
                    unselectEveryRow(table);
                }
                putBackChecked(bookmarks, checkedBefore);
                if (created && bookmarks.getBookmarkNames().contains(CTRL_A_BOOKMARK)) {
                    bookmarks.deleteBookmark(CTRL_A_BOOKMARK);
                }
            } finally {
                files.restore();
            }
        }
    }

    /**
     * Review of task T183 (wave 4 lane D, 2026-12-12): a Ctrl+click in the
     * gallery over a selection of the table larger than the cells of the
     * gallery — the largest range below half the listing, 251,140 rows of the
     * case copy, as a Shift+click highlights it — takes its row out of the
     * table without holding the UI thread more than a second: the table
     * changes only that row. It highlighted every row left one by one again,
     * a window message per row on Windows (0.7 s for 100,000 rows and 1.8 s
     * for this range on the machine of the review, with the old code), when
     * the lead row was out of the rows and they were fewer than half the
     * listing.
     */
    @Test
    public void aCtrlClickInTheGalleryOverALargeRangeOfTheTableChangesOnlyItsRow() throws Exception {
        assumeCase();
        SWTBot main = MainWindow.bot();
        SWTBotTable table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        int total = service(SearchService.class).getCurrent().size();
        int range = total / 2 - 1;
        assumeTrue("the case must list more than " + 2 * (MAX_SELECTED_CELLS + 1) + " items, it lists " + total,
                range > MAX_SELECTED_CELLS);
        try {
            Gallery gallery = showGallery(main, total);
            // the table highlights its first rows, as a Shift+click over them does; the gallery follows
            UIThreadRunnable.syncExec((VoidResult) () -> {
                table.widget.setSelection(0, range - 1);
                Event event = new Event();
                event.item = table.widget.getItem(range - 1);
                table.widget.notifyListeners(SWT.Selection, event);
            });
            waitUntil("the table must highlight the range",
                    () -> highlightedCount(table) == range && sharedSelectionSize() == range);
            int out = 3;
            long longest;
            try (UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
                // the probe pings before the click
                Thread.sleep(2 * UiThreadHold.PING_MS);
                click(gallery, out, SWT.MOD1);
                waitUntil("a Ctrl+click in the gallery must take only its row out of the table",
                        () -> highlightedCount(table) == range - 1 && !rowHighlighted(table, out)
                                && sharedSelectionSize() == range - 1);
                // the tasks the selection posted run too
                Thread.sleep(500);
                hold.close();
                longest = hold.longestMs();
            }
            LOGGER.info("T183 review: a Ctrl+click in the gallery over {} rows of the table held the UI thread for {} ms"
                    + " at most", range, longest);
            assertTrue("the Ctrl+click held the UI thread for " + longest + " ms (at most " + MAX_CTRL_A_HOLD_MS
                    + " ms)", longest <= MAX_CTRL_A_HOLD_MS);
            assertArrayEquals("the gallery keeps no cell for the row taken out", new int[0], selectedRows(gallery));
            assertTrue("the rows around it stay highlighted", rowHighlighted(table, out - 1)
                    && rowHighlighted(table, out + 1) && rowHighlighted(table, range - 1));
        } finally {
            unselectEveryRow(table);
        }
    }

    /**
     * Task T183: in a result of at most {@value #MAX_SELECTED_CELLS} rows,
     * Ctrl+A of the gallery selects every cell, and the table follows; Ctrl+A
     * again changes nothing.
     */
    @Test
    public void ctrlAInASmallResultSelectsEveryCell() throws Exception {
        assumeCase();
        SWTBot main = MainWindow.bot();
        SWTBotTable table = null;
        int rows = 0;
        for (String query : List.of(IMAGES_QUERY, BasicProps.ISDIR + ":true", "type:png")) {
            table = SearchBarDriver.runSearch(main, query, SEARCH_TIMEOUT_MS);
            rows = table.rowCount();
            if (rows >= 2 && rows <= MAX_SELECTED_CELLS) {
                break;
            }
        }
        assumeTrue("no query of the test lists between 2 and " + MAX_SELECTED_CELLS + " items", rows >= 2
                && rows <= MAX_SELECTED_CELLS);
        try {
            Gallery gallery = showGallery(main, rows);
            int count = rows;
            assertTrue("the gallery must take Ctrl+A", pressSelectAll(gallery));
            SWTBotTable shown = table;
            waitUntil("Ctrl+A must select every cell, and the table every row",
                    () -> selectedRows(gallery).length == count && highlightedCount(shown) == count
                            && sharedSelectionSize() == count);
            Object before = sharedSelection();
            pressSelectAll(gallery);
            assertSame("Ctrl+A again publishes nothing new", before, sharedSelection());
        } finally {
            unselectEveryRow(table);
        }
    }

    /**
     * Runs {@code action}, an action of the gallery over the selection of
     * every row of the case, and waits until {@code done}; the probe of T168
     * times the UI thread meanwhile, and the action may hold it at most a
     * second, as Ctrl+A ({@link #MAX_CTRL_A_HOLD_MS}; audit of the wave 4
     * integration, 2026-12-12: the criterion of T183 for the keys and the menu
     * over every row).
     */
    private static void timedBulkAction(String what, Runnable action, BooleanSupplier done)
            throws InterruptedException {
        long longest;
        long actionMs;
        try (UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
            // the probe pings before the action
            Thread.sleep(2 * UiThreadHold.PING_MS);
            long start = System.nanoTime();
            action.run();
            actionMs = (System.nanoTime() - start) / 1_000_000;
            waitUntil(what + " must act on every row", done, BULK_TIMEOUT_MS);
            // the tasks the action posted run too
            Thread.sleep(500);
            hold.close();
            longest = hold.longestMs();
        }
        LOGGER.info("T183 {}: {} ms to post and run it, the UI thread held for {} ms at most", what, actionMs,
                longest);
        assertTrue(what + " held the UI thread for " + longest + " ms (at most " + MAX_CTRL_A_HOLD_MS + " ms)",
                longest <= MAX_CTRL_A_HOLD_MS);
    }

    /**
     * Opens the bookmark manager from the menu of the gallery, adds the rows
     * it acts on to {@link #CTRL_A_BOOKMARK} and closes it; the bookmark must
     * then hold {@code total} items.
     */
    private void addEveryRowThroughTheManagerOfTheGallery(Gallery gallery, BookmarkService bookmarks, int total) {
        new SWTBotCanvas(gallery).contextMenu().menu(Messages.getString("MenuClass.ManageBookmarks")).click();
        SWTBotShell manager = waitForManager();
        SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        int bookmarkRow = rowOf(list, CTRL_A_BOOKMARK);
        assertTrue("the manager must list the test bookmark", bookmarkRow >= 0);
        list.select(bookmarkRow);
        manager.bot().button(Messages.getString("BookmarksManager.Add")).click();
        waitUntil("the bookmark must get every row (" + total + ")",
                () -> bookmarks.getBookmarkCount(CTRL_A_BOOKMARK) == total, BULK_TIMEOUT_MS);
        manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(manager), DIALOG_TIMEOUT_MS);
    }

    /**
     * Presses Ctrl+A in {@code control}: the key event goes through the
     * filters of the display (the e4 key bindings) and the listeners of the
     * control, as a key the user types.
     *
     * @return whether the control took the key
     */
    private static boolean pressSelectAll(Control control) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            Event event = new Event();
            event.character = (char) 1; // what Windows reports for Ctrl+A
            event.keyCode = 'a';
            event.stateMask = SWT.MOD1;
            event.doit = true;
            control.notifyListeners(SWT.KeyDown, event);
            return !event.doit;
        });
    }

    private static boolean pressSelectAll(SWTBotTable table) {
        return pressSelectAll(table.widget);
    }

    /**
     * Unhighlights every row of the table as a click that leaves no row
     * highlighted does (the rows deselected, then one selection event), and
     * the gallery follows: a selection of every row stays out of the next
     * tests.
     */
    private static void unselectEveryRow(SWTBotTable table) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            if (!table.widget.isDisposed()) {
                table.widget.deselectAll();
                table.widget.notifyListeners(SWT.Selection, new Event());
            }
        });
    }

    /**
     * A Ctrl+click on {@code row} of the table that takes it out of the
     * highlighted rows, as the platform reports it: the row deselected, then
     * one selection event with its item (the table publishes the rows left,
     * with that row as the lead row).
     */
    private static void ctrlClickTableRow(SWTBotTable table, int row) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            table.widget.deselect(row);
            Event event = new Event();
            event.item = table.widget.getItem(row);
            event.stateMask = SWT.MOD1;
            table.widget.notifyListeners(SWT.Selection, event);
        });
    }

    /** How many rows the table highlights (one window message, not one per row). */
    private static int highlightedCount(SWTBotTable table) {
        return UIThreadRunnable.syncExec((IntResult) () -> table.widget.getSelectionCount());
    }

    /** Whether the table highlights {@code row}. */
    private static boolean rowHighlighted(SWTBotTable table, int row) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> table.widget.isSelected(row));
    }

    /** The shared selection of the workbench (the item selection the viewers show), or {@code null}. */
    private static SelectionContext sharedSelection() {
        return UIThreadRunnable.syncExec((Result<SelectionContext>) () -> {
            Shell shell = mainShell();
            MWindow window = shell == null ? null : (MWindow) shell.getData("modelElement");
            Object shared = window == null ? null
                    : window.getContext().get(MApplication.class).getContext().get(UiEventTopics.SELECTION_KEY);
            return shared instanceof SelectionContext selection ? selection : null;
        });
    }

    private static int sharedSelectionSize() {
        SelectionContext selection = sharedSelection();
        return selection == null ? -1 : selection.selectedItems().size();
    }

    private static ItemId sharedSelectionItem(int index) {
        SelectionContext selection = sharedSelection();
        return selection == null || index >= selection.selectedItems().size() ? null
                : selection.selectedItems().get(index);
    }

    private static ItemId itemOf(ResultSet resultSet, int row) {
        IItemId itemId = resultSet.result().getItem(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    /** The engine items of every row of {@code resultSet}. */
    private static List<IItemId> allItems(ResultSet resultSet) {
        List<IItemId> items = new ArrayList<>(resultSet.size());
        for (int row = 0; row < resultSet.size(); row++) {
            items.add(resultSet.result().getItem(row));
        }
        return items;
    }

    /** Unchecks every item checked now and checks the ones checked before the test. */
    private static void putBackChecked(BookmarkService bookmarks, List<IItemId> checkedBefore) {
        List<IItemId> checkedNow = bookmarks.getCheckedItems();
        if (!checkedNow.isEmpty()) {
            bookmarks.setCheckedEngine(checkedNow, false);
        }
        if (!checkedBefore.isEmpty()) {
            bookmarks.setCheckedEngine(checkedBefore, true);
        }
    }

    // ------------------------------------------------------------------
    // T267: the dark theme

    /** {@code Gallery.background} and {@code text} of the legacy {@code DarkTheme}, given by {@code css/dark.css}. */
    private static final RGB DARK_BACKGROUND = new RGB(39, 43, 47);
    private static final RGB DARK_TEXT = new RGB(249, 249, 250);
    /** {@code Gallery.cellBackground}, {@code cellBorder}, {@code cellSelected}, {@code cellSelectBorder}, {@code warning} ({@code DarkTheme.java:24-29}). */
    private static final RGB DARK_CELL = new RGB(29, 38, 47);
    private static final RGB DARK_CELL_BORDER = new RGB(53, 60, 67);
    private static final RGB DARK_SELECTED = new RGB(100, 130, 160);
    private static final RGB DARK_SELECTED_BORDER = new RGB(130, 160, 220);
    private static final RGB DARK_WARNING = new RGB(200, 100, 100);
    /** The red of the notice under the legacy light themes ({@code GalleryCellRenderer.java:151-156}). */
    private static final RGB LIGHT_WARNING = new RGB(255, 0, 0);

    /**
     * Task T267 (inventory AN-06, GA-08): under the dark theme of the
     * application, switched through the theme engine of the workbench as the
     * theme menu switches it live (never through the preference file of the
     * user), the gallery takes the {@code Gallery.background} and the text
     * color of the legacy {@code DarkTheme}, which the {@code Canvas} rule of
     * {@code css/dark.css} does not give a subclass, and each cell the legacy
     * dark cell panel — {@code Gallery.cellBackground} with the
     * {@code Gallery.cellBorder} outline, {@code Gallery.cellSelected} with the
     * {@code Gallery.cellSelectBorder} outline when highlighted, the names in
     * the text color —, on the printed gallery too, and the notice of T189 the
     * dark warning color; in the light theme the gallery is drawn as before,
     * the cells on its background with the system colors of a list, also after
     * the dark theme.
     */
    @Test
    public void theDarkThemeGivesTheGalleryTheColorsOfTheLegacyDarkTheme() throws Exception {
        assumeCase();
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        int rows = table.rowCount();
        assumeTrue("the case needs two items", rows >= 2);
        Gallery gallery = showGallery(rows);
        MWindow window = UIThreadRunnable.syncExec((Result<MWindow>) () -> (MWindow) mainShell().getData("modelElement")); //$NON-NLS-1$
        IThemeEngine engine = UIThreadRunnable
                .syncExec((Result<IThemeEngine>) () -> window.getContext().get(IThemeEngine.class));
        assumeTrue("no theme engine in the workbench under test", engine != null);
        ITheme before = UIThreadRunnable.syncExec((Result<ITheme>) engine::getActiveTheme);
        assumeTrue("no active theme to put back", before != null);
        try {
            switchTheme(engine, ThemeManager.NATIVE_THEME_ID);
            // the second cell highlighted, the first not
            click(gallery, 1, 0);
            waitUntil("the gallery must highlight the second cell",
                    () -> Arrays.equals(new int[] { 1 }, selectedRows(gallery)));
            PaintedCells light = paintedCells(gallery);
            assumeTrue("Control.print is not supported here", light != null);
            saveEvidence(light.image(), "gallery-light.png"); //$NON-NLS-1$
            assertFalse("the light theme keeps the light background of the gallery: " + light,
                    isDark(light.colors().background()));
            assertNull("no cell panel in the light theme: " + light, light.colors().cell());
            assertEquals("the selection of a list in the light theme", systemColor(SWT.COLOR_LIST_SELECTION),
                    light.colors().selection());
            assertEquals("the text of a list in the light theme", systemColor(SWT.COLOR_LIST_FOREGROUND),
                    light.colors().text());
            assertEquals("a cell lies on the background of the gallery in the light theme: " + light,
                    light.colors().background(), light.cell());
            assertNoticeColor(light, LIGHT_WARNING, "the light theme");

            switchTheme(engine, ThemeManager.DARK_THEME_ID);
            PaintedCells dark = paintedCells(gallery);
            saveEvidence(dark.image(), "gallery-dark.png"); //$NON-NLS-1$
            assertEquals("the dark theme gives the gallery the legacy colors of its cells: " + dark,
                    new GalleryPart.CellColors(DARK_BACKGROUND, DARK_CELL, DARK_CELL_BORDER, DARK_SELECTED,
                            DARK_SELECTED_BORDER, DARK_TEXT, DARK_TEXT),
                    dark.colors());
            assertEquals("the printed cell", DARK_CELL, dark.cell());
            assertEquals("the printed outline of the cell", DARK_CELL_BORDER, dark.cellBorder());
            assertEquals("the printed highlighted cell", DARK_SELECTED, dark.selected());
            assertEquals("the printed outline of the highlighted cell", DARK_SELECTED_BORDER, dark.selectedBorder());
            if (dark.margin() != null) {
                assertEquals("the printed background between the cells", DARK_BACKGROUND, dark.margin());
            }
            assertNoticeColor(dark, DARK_WARNING, "the dark theme");

            switchTheme(engine, ThemeManager.NATIVE_THEME_ID);
            PaintedCells again = paintedCells(gallery);
            assertEquals("back in the light theme the cells are drawn as before", light.colors(), again.colors());
            assertEquals("back in the light theme a cell lies on the background", light.cell(), again.cell());
            LOGGER.info("T267: gallery cells {} in the dark theme (notice {}), {} in the light theme", dark.colors(),
                    dark.notice(), light.colors());
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> engine.setTheme(before, false));
        }
    }

    /**
     * Pixels of the printed gallery and the colors its renderer drew with:
     * the first cell (not highlighted) and its outline, the second
     * (highlighted) and its outline, at the right end of their label rows
     * (clear of the name), the background between the two when they share a
     * row ({@code null} otherwise), and the color of a notice drawn
     * ({@code null} when no cell on the screen drew one).
     */
    private record PaintedCells(GalleryPart.CellColors colors, RGB cell, RGB cellBorder, RGB selected,
            RGB selectedBorder, RGB margin, RGB notice, ImageData image) {
    }

    /**
     * Saves a printed image as a PNG under {@code target/t267-screenshots}
     * (the folder of the harness Recent Cases file,
     * {@code -Diped.rcp.recentcases.file}), for the inspection of task T058;
     * nothing without it.
     */
    private static void saveEvidence(ImageData image, String name) {
        String recentCases = System.getProperty("iped.rcp.recentcases.file"); //$NON-NLS-1$
        if (image == null || recentCases == null || recentCases.isBlank()) {
            return;
        }
        java.nio.file.Path file = java.nio.file.Path.of(recentCases).toAbsolutePath().getParent()
                .resolve("t267-screenshots").resolve(name); //$NON-NLS-1$
        try {
            java.nio.file.Files.createDirectories(file.getParent());
            ImageLoader loader = new ImageLoader();
            loader.data = new ImageData[] { image };
            loader.save(file.toString(), SWT.IMAGE_PNG);
        } catch (java.io.IOException | RuntimeException e) {
            LOGGER.warn("Could not save the evidence image {}: {}", file, e.toString());
        }
    }

    /** The gallery printed now, scrolled to its first cell; {@code null} when the platform cannot print it. */
    private static PaintedCells paintedCells(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<PaintedCells>) () -> {
            GalleryItem group = gallery.getItem(0);
            GalleryItem first = group.getItem(0);
            GalleryItem second = group.getItem(1);
            gallery.showItem(first);
            ImageData printed = print(gallery);
            if (printed == null) {
                return null;
            }
            int offset = gallery.getBorderWidth();
            Rectangle a = first.getBounds();
            Rectangle b = second.getBounds();
            Rectangle labelA = GalleryPart.labelBounds(first);
            Rectangle labelB = GalleryPart.labelBounds(second);
            int ya = labelA.y + labelA.height / 2 + offset;
            int yb = labelB.y + labelB.height / 2 + offset;
            RGB margin = b.y == a.y && b.x > a.x + a.width + 1
                    ? pixel(printed, (a.x + a.width + b.x) / 2 + offset, ya)
                    : null;
            String notice = Messages.getString("UnsupportedIcon.Unavailable"); //$NON-NLS-1$
            RGB noticeColor = null;
            Rectangle area = gallery.getClientArea();
            for (int row = 0; row < Math.min(group.getItemCount(), 200) && noticeColor == null; row++) {
                GalleryItem cell = group.getItem(row);
                if (cell.getBounds().intersects(area) && cell.getData(GalleryPart.FACE_KEY) instanceof GalleryPart.CellFace face
                        && notice.equals(face.text())) {
                    noticeColor = face.textColor();
                }
            }
            return new PaintedCells(GalleryPart.cellColors(gallery), pixel(printed, a.x + a.width - 3 + offset, ya),
                    pixel(printed, a.x + a.width - 1 + offset, ya), pixel(printed, b.x + b.width - 3 + offset, yb),
                    pixel(printed, b.x + b.width - 1 + offset, yb), margin, noticeColor, printed);
        });
    }

    /** The notice of a cell without a thumbnail, when one is on the screen, has the warning color of the theme. */
    private static void assertNoticeColor(PaintedCells painted, RGB warning, String what) {
        if (painted.notice() == null) {
            LOGGER.info("T267: no cell on the screen drew the notice in {}", what);
            return;
        }
        assertEquals(what + ": the notice in the warning color of the theme", warning, painted.notice());
    }

    /** Switches the CSS theme as the theme menu does live. */
    private static void switchTheme(IThemeEngine engine, String themeId) {
        UIThreadRunnable.syncExec((VoidResult) () -> engine.setTheme(themeId, false));
    }

    private static RGB systemColor(int id) {
        return UIThreadRunnable.syncExec((Result<RGB>) () -> Display.getDefault().getSystemColor(id).getRGB());
    }

    private static boolean isDark(RGB rgb) {
        return rgb != null && 0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue < 128;
    }

    /**
     * The control as it draws itself, through {@code Control.print} (it works
     * with the desktop locked, where a window gets no paint), or {@code null}
     * when the platform cannot print it. UI thread.
     */
    private static ImageData print(Control control) {
        Rectangle size = control.getBounds();
        Image image = new Image(control.getDisplay(), Math.max(1, size.width), Math.max(1, size.height));
        try {
            GC gc = new GC(image);
            try {
                if (!control.print(gc)) {
                    return null;
                }
            } finally {
                gc.dispose();
            }
            return image.getImageData();
        } finally {
            image.dispose();
        }
    }

    private static RGB pixel(ImageData data, int x, int y) {
        return data.palette.getRGB(data.getPixel(x, y));
    }

    /** Shows the gallery tab of the main window and waits until it lists {@code rows} cells. */
    private Gallery showGallery(SWTBot main, int rows) {
        main.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(mainShell()));
        assertNotNull("gallery part must publish its widget id", gallery);
        waitForGalleryCount(gallery, rows);
        return gallery;
    }

    /** The shell of the main window of the workbench, or {@code null}. UI thread. */
    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

    /** A right click (mouse down and up of the third button) in the middle of the cell of {@code row}. */
    private static void rightPress(Gallery gallery, int row) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            GalleryItem item = gallery.getItem(0).getItem(row);
            gallery.showItem(item);
            gallery.redraw();
            gallery.update();
            Rectangle bounds = item.getBounds();
            for (int type : new int[] { SWT.MouseDown, SWT.MouseUp }) {
                Event event = new Event();
                event.button = 3;
                event.x = bounds.x + bounds.width / 2;
                event.y = bounds.y + bounds.height / 2;
                gallery.notifyListeners(type, event);
            }
        });
    }

    /** The items of a menu as shown: the text (with the key) and the enablement, submenus indented. */
    private static List<String> describe(SWTBotRootMenu menu) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> lines = new ArrayList<>();
            describe(menu.widget, "", lines);
            return lines;
        });
    }

    private static void describe(Menu menu, String indent, List<String> lines) {
        for (MenuItem item : menu.getItems()) {
            String text = (item.getStyle() & SWT.SEPARATOR) != 0 ? "----" : item.getText();
            lines.add(indent + text + (item.isEnabled() ? "" : " (disabled)"));
            if (item.getMenu() != null) {
                describe(item.getMenu(), indent + "  ", lines);
            }
        }
    }

    /** Whether the check column of the table shows the row checked (fills a row the table cleared). */
    private static boolean tableChecked(SWTBotTable table, int row) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> table.widget.getItem(row).getChecked());
    }

    /** The row of the bookmark manager list that shows the bookmark, or -1. */
    private static int rowOf(SWTBotTable list, String name) {
        return UIThreadRunnable.syncExec((IntResult) () -> {
            TableItem[] items = list.widget.getItems();
            for (int i = 0; i < items.length; i++) {
                if (name.equals(items[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
    }

    private SWTBotShell waitForManager() {
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withText(Messages.getString("BookmarksManager.Title")));
        bot.waitUntil(opened, DIALOG_TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** Closes a bookmark manager left open by a failed step. */
    private void closeManagers() {
        try {
            for (SWTBotShell shell : bot.shells()) {
                if (Messages.getString("BookmarksManager.Title").equals(shell.getText()) && shell.isOpen()) {
                    shell.close();
                }
            }
        } catch (RuntimeException e) {
            // nothing open, or the workbench is gone
        }
    }

    private static void assumeCase() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the gallery tests", caseDir != null && !caseDir.isBlank());
    }

    /** Shows the gallery tab and waits until it lists {@code rows} cells. */
    private Gallery showGallery(int rows) {
        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = findGallery();
        assertNotNull("gallery part must publish its widget id", gallery);
        waitForGalleryCount(gallery, rows);
        return gallery;
    }

    private static int[] selectedRows(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            GalleryItem[] selection = gallery.getSelection();
            return Arrays.stream(selection).map(item -> item.getData(ROW_KEY)).filter(Integer.class::isInstance)
                    .mapToInt(Integer.class::cast).sorted().toArray();
        });
    }

    private static int[] tableRows(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            int[] rows = table.widget.getSelectionIndices();
            Arrays.sort(rows);
            return rows;
        });
    }

    private static boolean cellVisible(Gallery gallery, int row) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            GalleryItem item = gallery.getItem(0).getItem(row);
            Rectangle bounds = item.getBounds();
            return bounds.intersects(gallery.getClientArea());
        });
    }

    /** Clicks the check box of the cell of {@code row} (scrolled into view first). */
    private static void clickCheckBox(Gallery gallery, int row) {
        clickAt(gallery, row, false, 0);
    }

    /** Clicks the middle of the cell of {@code row} (scrolled into view first) with the {@code stateMask} keys. */
    private static void click(Gallery gallery, int row, int stateMask) {
        clickAt(gallery, row, true, stateMask);
    }

    /** A left click on the cell of {@code row}: its middle, or its check box (top-left corner). */
    private static void clickAt(Gallery gallery, int row, boolean middle, int stateMask) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            GalleryItem item = gallery.getItem(0).getItem(row);
            gallery.showItem(item);
            // paint (and lay out) the scrolled cells before reading their bounds
            gallery.redraw();
            gallery.update();
            Rectangle bounds = item.getBounds();
            int x = middle ? bounds.x + bounds.width / 2 : bounds.x + 3 + 6;
            int y = middle ? bounds.y + bounds.height / 2 : bounds.y + 3 + 6;
            for (int type : new int[] { SWT.MouseDown, SWT.MouseUp }) {
                Event event = new Event();
                event.button = 1;
                event.x = x;
                event.y = y;
                event.stateMask = stateMask;
                gallery.notifyListeners(type, event);
            }
        });
    }

    private static void pressKey(Gallery gallery, char character, int keyCode, int stateMask) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Event event = new Event();
            event.character = character;
            event.keyCode = keyCode;
            event.stateMask = stateMask;
            event.doit = true;
            gallery.notifyListeners(SWT.KeyDown, event);
        });
    }

    private static ItemId itemOfRow(int row) {
        ResultSet current = service(SearchService.class).getCurrent();
        IItemId itemId = current.result().getItem(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    private static ItemId parentOf(ItemId item) {
        IItem resolved = service(ItemAccessService.class).resolve(item);
        Integer parentId = resolved == null ? null : resolved.getParentId();
        assumeTrue("the subitem needs a parent", parentId != null);
        return new ItemId(item.sourceId(), parentId);
    }

    /** Puts the changed checked states back, then the bookmark files of the case. */
    private static void putBack(BookmarkService bookmarks, Map<ItemId, Boolean> initial, CaseBookmarkFiles files)
            throws Exception {
        try {
            for (Map.Entry<ItemId, Boolean> entry : initial.entrySet()) {
                if (bookmarks.isChecked(entry.getKey()) != entry.getValue()) {
                    bookmarks.setChecked(entry.getKey(), entry.getValue());
                }
            }
        } finally {
            files.restore();
        }
    }

    private static void waitUntil(String message, BooleanSupplier condition) {
        waitUntil(message, condition, 30_000);
    }

    private static void waitUntil(String message, BooleanSupplier condition, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError(message);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(message, e);
            }
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(FiltersGalleryTest.class).getBundleContext();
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
