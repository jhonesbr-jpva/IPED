package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTreeItem;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.data.IItem;
import iped.data.IItemId;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;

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
 * Space and Ctrl/Alt+P act on the selected cells as in the table. The checked
 * states the tests change are put back, and so are the bookmark files of the
 * case ({@link CaseBookmarkFiles}).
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

    private final SWTBot bot = new SWTBot();

    /**
     * SWTBot only finds VISIBLE widgets: leave the Results tab selected for
     * whatever test runs next in the same workbench (TriageFlowTest looks the
     * table up fresh).
     */
    @org.junit.After
    public void restoreResultsTab() {
        try {
            bot.cTabItem(RESULTS_TAB).activate();
        } catch (RuntimeException e) {
            // workbench in a bad state: the test already failed elsewhere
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
        return UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(bot.activeShell().widget));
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
        long deadline = System.currentTimeMillis() + 30_000;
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
}
