package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.document.Document;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Scrollable;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCanvas;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.Version;
import iped.engine.data.IPEDMultiSource;
import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemIcons;
import iped.rcp.core.search.QueryHighlights.Span;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.AuxTablesPart;
import iped.rcp.views.ResultColumns;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.bookmarks.BookmarkChips;
import iped.rcp.views.bookmarks.BookmarkColorGrid;
import iped.rcp.views.bookmarks.BookmarkEditDialog;
import iped.rcp.views.bookmarks.BookmarkIconRaster;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;
import iped.rcp.views.common.IconSizes;
import iped.rcp.views.common.ItemIconImages;
import iped.rcp.views.gallery.GalleryPart;
import iped.rcp.views.common.SwtImageData;
import iped.utils.LocalizedFormat;

/**
 * SWTBot test of the icons and colors of the results views (task T110,
 * inventory TB-05 and AR-03; legacy {@code TableCellRenderer},
 * {@code BookmarkCellRenderer}, {@code BookmarkIcon} and
 * {@code BookmarkTreeCellRenderer}):
 * <ul>
 * <li>every name cell of the results table shows the icon of its kind
 * ({@link ItemIcons}: folder, media type, type, drive or file), one image per
 * icon, with the pixels of the legacy PNG at the table icon size; the type
 * icons are listed from the wrapper bundle that embeds them ({@code wbmP.png}
 * included);</li>
 * <li>a query on the names marks its hits in black on yellow, and a search
 * without a query marks nothing;</li>
 * <li>a bookmark shows its color in the bookmark column of the results table
 * (a chip with its name), in the bookmark tree (the legacy icon, the item
 * count after the name) and in the bookmark icon column of the related items,
 * and a new color repaints the three;</li>
 * <li>task T171 (inventory GA-07 and BM-08): the gallery cell of a bookmarked
 * item has the bookmark icon before its name and the bookmarks as the tooltip
 * of its label row; the bookmark manager lists every bookmark with the icon of
 * its color; its "Edit" opens the legacy grid of the standard colors with the
 * color of the bookmark checked, in an extra cell when the palette does not
 * have it, and a cell chosen there colors the bookmark in the list and in the
 * gallery;</li>
 * <li>task T189 (inventory GA-08): the gallery cells without a thumbnail show
 * the folder or type icon at the gallery icon size with the legacy notice in
 * the warning color, the legacy error icon, or "..." while they load, and a
 * new gallery icon size makes their icons again at once.</li>
 * </ul>
 * The painted cells are read back from the screen ({@link GC#copyArea}), which
 * also saves screenshots under {@code target/t110-screenshots} of this module.
 * The pictures themselves are compared with the legacy Swing painting by the
 * parity harness ({@code ItemIconsTest}, {@code BookmarkIconRasterTest},
 * {@code BookmarkColorsTest}, {@code QueryHighlightsTest}). The case is left
 * as found: the test bookmark is deleted, the bookmark files are put back byte
 * for byte ({@link CaseBookmarkFiles}) and the parts the test brought up give
 * way to the ones shown before; the test is skipped when the case already has
 * the bookmark of the test.
 */
public class TableIconsTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TableIconsTest.class);

    private static final String BOOKMARK = "T110 cor àç";

    /** Two colors of the legacy palette ({@link BookmarkColors#palette()}). */
    private static final int FIRST_COLOR = 0xCF000F;
    private static final int SECOND_COLOR = 0x446CB3;

    /** {@code SWT.COLOR_YELLOW}, the background of a hit. */
    private static final int YELLOW = 0xFFFF00;

    /** A color out of the legacy palette: the edit dialog shows it in an extra cell (T171). */
    private static final int OTHER_COLOR = 0x123456;

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String GALLERY_TAB = Messages.getString("App.Gallery");
    private static final String GALLERY_PART_ID = "iped.rcp.views.part.gallery";
    private static final String BOOKMARK_TREE_PART_ID = "iped.rcp.views.part.bookmarktree";
    private static final String AUX_PART_ID = ViewerPipelineTest.RELATED_PART_ID;

    /** The parent tab of the related items, after the subitems ({@code AuxTablesPart}). */
    private static final int PARENT_TAB = 1;

    /** Rows of the results table whose icons are checked. */
    private static final int ROWS_CHECKED = 300;

    /** Fewest pixels of a color that show it was painted (a chip, an icon or a hit has many more). */
    private static final int MIN_PIXELS = 10;

    /** Share of the pixels of an icon that must look as the legacy PNG scaled to the table icon size. */
    private static final double MIN_SAME_PIXELS = 0.97;

    private static final String SCREENSHOT_DIR = "t110-screenshots";

    /** The text of a gallery cell whose thumbnail loads, as its name and in place of the thumbnail (T189). */
    private static final String LOADING = "...";

    private static final long TIMEOUT_MS = 120_000;
    private static final long PAINT_TIMEOUT_MS = 30_000;
    private static final long DIALOG_TIMEOUT_MS = 30_000;

    private final SWTBot bot = new SWTBot();
    private CaseBookmarkFiles files;
    private BookmarkService bookmarks;
    private boolean created;

    /** The parts the stacks of the bookmark tree and of the related items showed before the test. */
    private final List<MPart> shownBefore = new ArrayList<>();
    private CTabFolder auxFolder;
    private int auxTabBefore = -1;

    /** The gallery icon size before the T189 leg changed it, put back after the test; null when it did not. */
    private Integer gallerySizeBefore;

    /** The item whose read the T189 leg made fail ({@link GalleryPart#FAIL_READ_PROP}); null when none. */
    private String hookedItem;

    @Before
    public void snapshotTheCase() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the icon tests", caseDir != null && !caseDir.isBlank());
        // the Edit leg (T171) saves the color of a bookmark in the color memory
        // (T153): never the one of the user (review of the wave 3 integration)
        String memoProperty = System.getProperty(BookmarkService.COLOR_MEMO_FILE_PROP);
        assumeTrue("the color memory of the tests must be set (argLine of the module)",
                memoProperty != null && !memoProperty.isBlank());
        Path memo = BookmarkService.colorMemoFile().toAbsolutePath().normalize();
        assertFalse("never the color memory of the user: " + memo,
                memo.startsWith(Path.of(System.getProperty("user.home"), ".iped").toAbsolutePath().normalize()));
        files = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
        bookmarks = service(BookmarkService.class);
        assumeTrue("the case already has the bookmark " + BOOKMARK, !bookmarks.getBookmarkNames().contains(BOOKMARK));
        UIThreadRunnable.syncExec((VoidResult) () -> {
            for (String partId : List.of(BOOKMARK_TREE_PART_ID, AUX_PART_ID)) {
                MPart part = partService().findPart(partId);
                if (part != null && part.getParent() != null
                        && part.getParent().getSelectedElement() instanceof MPart shown) {
                    shownBefore.add(shown);
                }
            }
        });
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        // T189: no read of an item fails any more, and the gallery icon size is the one of before
        if (hookedItem != null) {
            System.clearProperty(GalleryPart.FAIL_READ_PROP);
            hookedItem = null;
        }
        if (gallerySizeBefore != null) {
            int size = gallerySizeBefore;
            gallerySizeBefore = null;
            try {
                UIThreadRunnable.syncExec((VoidResult) () -> IconSizes.set(IconSizes.GALLERY, size));
            } catch (RuntimeException e) {
                LOGGER.warn("Could not put the gallery icon size back to {}", size, e);
            }
        }
        try {
            if (created && bookmarks.getBookmarkNames().contains(BOOKMARK)) {
                bookmarks.deleteBookmark(BOOKMARK);
            }
        } finally {
            try {
                if (files != null) {
                    files.restore();
                }
            } finally {
                try {
                    UIThreadRunnable.syncExec((VoidResult) () -> {
                        if (auxFolder != null && !auxFolder.isDisposed() && auxTabBefore >= 0) {
                            auxFolder.setSelection(auxTabBefore);
                        }
                        for (MPart part : shownBefore) {
                            partService().showPart(part, PartState.VISIBLE);
                        }
                    });
                    // the results table at the front first: the search below waits for it,
                    // and a test that ends on the gallery (T171, T189) hides it
                    SWTBot main = mainBot();
                    main.cTabItem(RESULTS_TAB).activate();
                    ResultSet current = service(SearchService.class).getCurrent();
                    if (current != null && !current.queryText().isEmpty()) {
                        SearchBarDriver.runSearch(main, "", TIMEOUT_MS);
                    }
                } catch (RuntimeException e) {
                    // workbench in a bad state: the test already failed elsewhere
                    LOGGER.warn("Could not restore the workbench after the test", e);
                }
            }
        }
    }

    @Test
    public void everyNameShowsTheIconOfItsKind() throws Exception {
        // listed from the bundle that embeds the iped-app jar (BundleWiring)
        assertTrue("the type icons must be listed from the wrapper bundle",
                ItemIcons.keys(ItemIcons.FILE_FOLDER).contains("wbmp"));
        assertTrue("the tree icons must be listed from the wrapper bundle",
                ItemIcons.keys(ItemIcons.TREE_FOLDER).contains("bookmarks-root"));

        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        int nameColumn = columnOf(table, BasicProps.NAME);
        assertTrue("the name column must be visible", nameColumn > 0);
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ResultSet current = service(SearchService.class).getCurrent();

        Map<String, Image> imageOfIcon = new HashMap<>();
        Set<Image> images = Collections.newSetFromMap(new IdentityHashMap<>());
        int rows = Math.min(current.size(), ROWS_CHECKED);
        for (int row = 0; row < rows; row++) {
            ItemIcons.Icon expected = ItemIcons.forDocument(document(session, current.result().getItem(row)));
            int index = row;
            Image shown = UIThreadRunnable
                    .syncExec((Result<Image>) () -> table.widget.getItem(index).getImage(nameColumn));
            assertNotNull("row " + row + " must show the icon " + expected.resource(), shown);
            Image first = imageOfIcon.putIfAbsent(expected.resource(), shown);
            assertSame("row " + row + " must show the image of " + expected.resource(), first == null ? shown : first,
                    shown);
            images.add(shown);
        }
        assertEquals("one image per icon", imageOfIcon.size(), images.size());
        assertTrue("a listing of the case has more than one kind of item: " + imageOfIcon.keySet(),
                imageOfIcon.size() > 1);
        for (Map.Entry<String, Image> entry : imageOfIcon.entrySet()) {
            assertLegacyPicture(entry.getKey(), entry.getValue());
        }
        LOGGER.info("{} rows show {} icons: {}", rows, imageOfIcon.size(), imageOfIcon.keySet());
        saveScreenshot(table.widget, "results-icons.png");
    }

    @Test
    public void theHitsOfAQueryOnTheNamesAreMarkedInBlackOnYellow() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        int allNameColumn = columnOf(table, BasicProps.NAME);
        assertTrue("the name column must be visible", allNameColumn > 0);
        assertNull("a search without a query marks nothing", nameHits(table, 0, allNameColumn));

        // a word of a listed name, as the case analyzer indexes it
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ResultSet all = service(SearchService.class).getCurrent();
        Analyzer analyzer = session.getSource().getAnalyzer();
        String found = null;
        for (int row = 0; row < Math.min(all.size(), ROWS_CHECKED) && found == null; row++) {
            String name = document(session, all.result().getItem(row)).get(BasicProps.NAME);
            found = name == null ? null : wordOf(analyzer, name);
        }
        assumeTrue("the case needs a name with a plain word", found != null);
        String word = found;

        SWTBotTable results = SearchBarDriver.runSearch(bot, BasicProps.NAME + ":" + word, TIMEOUT_MS);
        assertTrue("the word '" + word + "' of a listed name must find it", results.rowCount() > 0);
        int nameColumn = columnOf(results, BasicProps.NAME);
        assertTrue("the name column must stay visible", nameColumn > 0);
        List<Span> hits = nameHits(results, 0, nameColumn);
        String name = UIThreadRunnable.syncExec((Result<String>) () -> results.widget.getItem(0).getText(nameColumn));
        assertNotNull("the name '" + name + "' must have the hits of '" + word + "'", hits);
        for (Span hit : hits) {
            assertEquals("a hit of '" + word + "' in '" + name + "'", word,
                    folded(name.substring(hit.start(), hit.end())));
        }
        waitUntil("the hits of '" + word + "' in '" + name + "' must be painted on yellow",
                () -> countColor(capture(results.widget, () -> cellBounds(results.widget, 0, nameColumn)),
                        YELLOW) >= MIN_PIXELS);
        saveScreenshot(results.widget, "results-hits.png");
    }

    @Test
    public void aBookmarkShowsItsColorInTheTableTheTreeAndTheRelatedItems() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        int bookmarkColumn = columnOf(table, ResultColumns.BOOKMARK);
        assertTrue("the bookmark column must be visible", bookmarkColumn > 0);
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ResultSet current = service(SearchService.class).getCurrent();

        // an item with a parent, which the parent tab of the related items lists
        int found = -1;
        String parentId = null;
        for (int r = 0; r < Math.min(current.size(), ROWS_CHECKED) && found < 0; r++) {
            parentId = document(session, current.result().getItem(r)).get(BasicProps.PARENTID);
            if (parentId != null) {
                found = r;
            }
        }
        assumeTrue("the case needs an item with a parent", found >= 0);
        int row = found;
        ItemId child = itemId(current.result().getItem(row));
        ItemId parent = new ItemId(child.sourceId(), Integer.parseInt(parentId));

        bookmarks.createBookmark(BOOKMARK);
        created = true;
        bookmarks.setColor(BOOKMARK, FIRST_COLOR);

        showPart(AUX_PART_ID);
        Table parents = auxTable(PARENT_TAB);
        assertNotNull("the related items part must show its tables", parents);
        table.select(row);
        waitUntil("the related items of row " + row + " must list its parent " + parent,
                () -> parent.equals(firstAuxItem(parents)));
        bookmarks.addToBookmark(BOOKMARK, List.of(child, parent));

        showPart(BOOKMARK_TREE_PART_ID);
        Tree tree = bookmarkTree();
        assertNotNull("the bookmark tree part must show its tree", tree);
        String label = BOOKMARK + " (" + LocalizedFormat.format(2) + ")";
        for (int color : new int[] { FIRST_COLOR, SECOND_COLOR }) {
            if (color != FIRST_COLOR) {
                // a new color repaints the table, the tree and the related items
                bookmarks.setColor(BOOKMARK, color);
            }
            String hex = String.format("%06X", color);

            waitUntil("row " + row + " must show a chip of " + BOOKMARK + " in " + hex,
                    () -> chipColor(table, row, bookmarkColumn) == color);
            waitUntil("the chip of row " + row + " must be painted in " + hex,
                    () -> countColor(capture(table.widget, () -> cellBounds(table.widget, row, bookmarkColumn)),
                            color) >= MIN_PIXELS);

            waitUntil("the bookmark tree must show '" + label + "' with its icon in " + hex,
                    () -> countColor(nodeIcon(tree, label), color) >= MIN_PIXELS);
            waitUntil("the tree icon of '" + label + "' must be painted in " + hex,
                    () -> countColor(capture(tree, () -> nodeImageBounds(tree, label)), color) >= MIN_PIXELS);

            waitUntil("the parent in the related items must show the bookmark icon in " + hex,
                    () -> countColor(auxBookmarkIcon(parents), color) >= MIN_PIXELS
                            && auxBookmarkNames(parents).contains(BOOKMARK));
            waitUntil("the bookmark icon of the parent must be painted in " + hex,
                    () -> countColor(capture(parents, () -> auxBookmarkCell(parents)), color) >= MIN_PIXELS);

            saveScreenshot(table.widget, "bookmark-" + hex + "-results.png");
            saveScreenshot(tree, "bookmark-" + hex + "-tree.png");
            saveScreenshot(parents, "bookmark-" + hex + "-related.png");
        }

        // the other nodes: the root with its tree icon, "[No Bookmarks]" in its gray
        String noBookmarks = Messages.getString("BookmarksTreeModel.NoBookmarks");
        assertTrue("'" + noBookmarks + "' must show its gray icon",
                countColor(nodeIcon(tree, noBookmarks), BookmarkColors.NO_BOOKMARKS) >= MIN_PIXELS);
        assertTrue("the root of the bookmark tree must show its icon", UIThreadRunnable.syncExec(
                (Result<Boolean>) () -> tree.getItemCount() > 0 && tree.getItem(0).getImage() != null));
        assertTrue("the name of the parent in the related items must show its icon",
                UIThreadRunnable.syncExec((Result<Boolean>) () -> parents.getItemCount() > 0
                        && parents.getItem(0).getImage(AuxTablesPart.NAME_COLUMN) != null));
    }

    /**
     * Task T171 (inventory GA-07 and BM-08; legacy
     * {@code GalleryCellRenderer.java:104-109}, {@code BookmarkListRenderer.java:39-44},
     * {@code BookmarkEditDialog.java:100-135} and {@code BookmarksManager.java:494-525}):
     * the icon of the bookmark color before the name of a gallery cell, the
     * bookmarks as the tooltip of its label row; the icon of each bookmark in
     * the list of the manager; "Edit" with the grid of the standard colors and
     * the color of the bookmark checked, a cell clicked there and OK coloring
     * the bookmark in the list and in the gallery; a color out of the palette
     * checked in an extra cell, Cancel leaving it.
     */
    @Test
    public void theGalleryAndTheBookmarkManagerShowTheBookmarkIcons() throws Exception {
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        ResultSet current = service(SearchService.class).getCurrent();
        // an item without bookmarks: its icon is the one of the test bookmark alone
        int found = -1;
        for (int r = 0; r < Math.min(current.size(), ROWS_CHECKED) && found < 0; r++) {
            if (bookmarks.getBookmarksOf(itemId(current.result().getItem(r))).isEmpty()) {
                found = r;
            }
        }
        assumeTrue("the case needs an item without bookmarks", found >= 0);
        int row = found;
        bookmarks.createBookmark(BOOKMARK);
        created = true;
        bookmarks.setColor(BOOKMARK, FIRST_COLOR);
        bookmarks.addToBookmark(BOOKMARK, List.of(itemId(current.result().getItem(row))));

        Gallery gallery = showGallery(current.size());
        assertGalleryIcon(gallery, row, FIRST_COLOR);
        assertEquals("the label row must list the bookmarks of the item as its tooltip", BOOKMARK,
                tooltipAt(gallery, row, true));
        assertNull("the thumbnail has no tooltip", tooltipAt(gallery, row, false));
        saveScreenshot(gallery, "t171-gallery-" + hex(FIRST_COLOR) + ".png");

        try {
            // the list of the manager, every bookmark with the icon of its color
            SWTBotShell manager = openManager(gallery);
            SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
            assertTrue("every bookmark of the manager must show the icon of its color", everyRowHasAnIcon(list));
            assertListIcon(list, FIRST_COLOR);
            saveScreenshot(list.widget, "t171-manager-" + hex(FIRST_COLOR) + ".png");

            // "Edit": the standard colors, the color of the bookmark checked
            SWTBotShell edit = openEdit(manager, list);
            SWTBotCanvas grid = edit.bot().canvasWithId(BookmarkEditDialog.GRID_WIDGET_ID);
            BookmarkColorGrid cells = BookmarkColorGrid.of(FIRST_COLOR);
            assertEquals("a palette color needs no extra cell", BookmarkColors.palette().length,
                    gridColors(grid).length);
            assertArrayEquals("the cells of the legacy grid", cells.colors(), gridColors(grid));
            assertEquals("the cell of the color of the bookmark must be checked", cells.currentIndex(),
                    chosenCell(grid));
            int second = indexOf(cells, SECOND_COLOR);
            waitUntil("the cell of " + hex(FIRST_COLOR) + " must show the check mark",
                    () -> checkPixels(grid, cells, cells.currentIndex()) >= MIN_PIXELS);
            assertEquals("a cell not chosen has no check mark", 0, checkPixels(grid, cells, second));
            saveScreenshot(grid.widget, "t171-edit-" + hex(FIRST_COLOR) + ".png");

            // a click on another cell checks it, the preview takes its color, OK sets it
            clickCell(grid, cells.cells().get(second));
            assertEquals("the click must check the cell of " + hex(SECOND_COLOR), second, chosenCell(grid));
            waitUntil("the check mark must move to the cell clicked",
                    () -> checkPixels(grid, cells, second) >= MIN_PIXELS
                            && checkPixels(grid, cells, cells.currentIndex()) == 0);
            SWTBotCanvas preview = edit.bot().canvasWithId(BookmarkEditDialog.PREVIEW_WIDGET_ID);
            waitUntil("the preview must show the bookmark in " + hex(SECOND_COLOR), () -> countColor(
                    capture(preview.widget, preview.widget::getClientArea), SECOND_COLOR) >= MIN_PIXELS);
            edit.bot().button(Messages.getString("Ok")).click();
            bot.waitUntil(Conditions.shellCloses(edit), DIALOG_TIMEOUT_MS);
            waitUntil("OK must color the bookmark in " + hex(SECOND_COLOR),
                    () -> Optional.of(SECOND_COLOR).equals(bookmarks.getColor(BOOKMARK)));
            assertListIcon(list, SECOND_COLOR);
            assertEquals("the edited bookmark must stay selected", BOOKMARK, selectedName(list));
            saveScreenshot(list.widget, "t171-manager-" + hex(SECOND_COLOR) + ".png");
            manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(manager), DIALOG_TIMEOUT_MS);

            // the new color repaints the gallery
            assertGalleryIcon(gallery, row, SECOND_COLOR);
            saveScreenshot(gallery, "t171-gallery-" + hex(SECOND_COLOR) + ".png");

            // a color out of the palette: checked in the extra cell; Cancel keeps it
            bookmarks.setColor(BOOKMARK, OTHER_COLOR);
            assertGalleryIcon(gallery, row, OTHER_COLOR);
            SWTBotShell otherManager = openManager(gallery);
            SWTBotTable otherList = otherManager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
            assertListIcon(otherList, OTHER_COLOR);
            SWTBotShell otherEdit = openEdit(otherManager, otherList);
            SWTBotCanvas otherGrid = otherEdit.bot().canvasWithId(BookmarkEditDialog.GRID_WIDGET_ID);
            BookmarkColorGrid otherCells = BookmarkColorGrid.of(OTHER_COLOR);
            int[] colors = gridColors(otherGrid);
            assertEquals("a color out of the palette gets an extra cell", BookmarkColors.palette().length + 1,
                    colors.length);
            assertEquals("the extra cell has the color of the bookmark", OTHER_COLOR, colors[colors.length - 1]);
            assertEquals("the extra cell must be checked", colors.length - 1, chosenCell(otherGrid));
            waitUntil("the extra cell must show the check mark",
                    () -> checkPixels(otherGrid, otherCells, colors.length - 1) >= MIN_PIXELS);
            saveScreenshot(otherGrid.widget, "t171-edit-" + hex(OTHER_COLOR) + ".png");
            otherEdit.bot().button(Messages.getString("Cancel")).click();
            bot.waitUntil(Conditions.shellCloses(otherEdit), DIALOG_TIMEOUT_MS);
            assertEquals("Cancel must keep the color", Optional.of(OTHER_COLOR), bookmarks.getColor(BOOKMARK));
            otherManager.bot().button(IDialogConstants.CLOSE_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(otherManager), DIALOG_TIMEOUT_MS);
        } finally {
            closeDialogs();
        }
    }

    /**
     * Task T189 (inventory GA-08; legacy
     * {@code GalleryModel.java:250-259,287-289,304-306} and
     * {@code GalleryCellRenderer.java:135-136,151-178}), on the case copy:
     * <ul>
     * <li>a folder ({@code isDir:true}), a document ({@code type:pdf}: the
     * copy was processed without document thumbnails) and an item of a type
     * without thumbnail ({@code type:txt}) show, in place of a thumbnail, the
     * folder icon or the icon of their type at the gallery icon size (the
     * legacy {@code getFolderIconGallery} and {@code getFileIconGallery}, with
     * the pixels of the legacy PNG at that size) beside the legacy notice
     * {@code UnsupportedIcon.Unavailable} in the warning color of the theme,
     * read from the cell ({@link GalleryPart#FACE_KEY}) and from the screen,
     * and their name in the label row;</li>
     * <li>an image whose thumbnail the processing could not make (an empty
     * THUMB among the first rows of {@code hasThumb:false}, when the copy has
     * one) and an image whose read fails (the test hook
     * {@link GalleryPart#FAIL_READ_PROP}, after it showed its thumbnail) show
     * the legacy error icon alone;</li>
     * <li>a cell drawn before its decode ends shows "..." as its name and in
     * place of the thumbnail;</li>
     * <li>a new gallery icon size of "Icon size" makes the icons of the cells
     * again at once, at the new size.</li>
     * </ul>
     * Screenshots {@code t189-*} under {@code target/t110-screenshots}. The
     * widgets are looked up under the main window; the gallery icon size and
     * the hook are put back after the test.
     */
    @Test
    public void theGalleryCellsWithoutThumbnailShowTheIconAndTheNoticeOfTheLegacy() throws Exception {
        String sizesFile = System.getProperty(IconSizes.FILE_PROP);
        assumeTrue("the icon size file of the tests must be set (argLine of the module)",
                sizesFile != null && !sizesFile.isBlank());
        assertFalse("never the icon sizes of the user: " + sizesFile, Path.of(sizesFile).toAbsolutePath().normalize()
                .startsWith(Path.of(System.getProperty("user.home"), ".iped").toAbsolutePath().normalize()));
        SWTBot main = mainBot();
        String notice = Messages.getString("UnsupportedIcon.Unavailable");
        int size = UIThreadRunnable.syncExec((Result<Integer>) () -> IconSizes.get(IconSizes.GALLERY));

        // a folder: "..." while it loads, then the folder icon and the notice
        Listed folders = listInGallery(main, "isDir:true");
        assumeTrue("the case needs folders", folders != null);
        Gallery gallery = folders.gallery();
        RGB warning = warningColor(gallery);
        int last = folders.size() - 1;
        Object[] loading = UIThreadRunnable.syncExec((Result<Object[]>) () -> {
            // drawn for the first time: its decode cannot end inside this runnable
            GalleryItem cell = paintedCell(gallery, last);
            GalleryPart.CellFace face = cell.getData(GalleryPart.FACE_KEY) instanceof GalleryPart.CellFace drawn
                    ? drawn
                    : null;
            ImageData dots = face == null || face.textBounds() == null ? null
                    : capture(gallery, () -> absolute(gallery, last, face.textBounds()));
            saveScreenshot(gallery, "t189-loading.png");
            return new Object[] { face, cell.getText(), dots };
        });
        GalleryPart.CellFace dots = (GalleryPart.CellFace) loading[0];
        assertNotNull("a cell drawn before its decode ends must draw in place of a thumbnail", dots);
        assertEquals("'...' in place of the thumbnail while it loads", LOADING, dots.text());
        assertNull("no icon while the thumbnail loads", dots.icon());
        assertEquals("'...' as the name while the thumbnail loads", LOADING, loading[1]);
        RGB background = UIThreadRunnable.syncExec((Result<RGB>) () -> gallery.getBackground().getRGB());
        assertTrue("the dots must be painted", countText((ImageData) loading[2], dots.textColor(), background) >= 3);
        assertIconAndNotice(folders, last, ItemIcons.folder(), notice, size, warning, "the last folder");
        assertIconAndNotice(folders, 0, ItemIcons.folder(), notice, size, warning, "the first folder");
        assertEquals("the folder icon of the legacy gallery", "/iped/app/ui/tree/folder-closed.png",
                ItemIcons.folder().resource());
        saveScreenshot(gallery, "t189-folders.png");

        // a document and an item of a type without thumbnail: the icon of the type and the notice
        for (String[] kind : new String[][] { { "type:pdf", "/pdf.png", "documents" },
                { "type:txt", "/txt.png", "types" } }) {
            Listed listed = listInGallery(main, kind[0]);
            assumeTrue("the case needs items of " + kind[0], listed != null);
            int row = firstRow(listed.resultSet(), ROWS_CHECKED, doc -> !isDir(doc) && !isImageOrVideo(doc)
                    && doc.getBinaryValue(BasicProps.THUMB) == null);
            assumeTrue("the case needs an item of " + kind[0] + " without thumbnail", row >= 0);
            Document doc = storedFields(listed.resultSet(), row);
            ItemIcons.Icon icon = ItemIcons.forItem(false, false, doc.get(BasicProps.CONTENTTYPE),
                    doc.get(BasicProps.TYPE));
            assertTrue("the legacy icon of the type of " + doc.get(BasicProps.NAME) + ": " + icon.resource(),
                    icon.resource().endsWith(kind[1]));
            assertIconAndNotice(listed, row, icon, notice, size, warning,
                    doc.get(BasicProps.NAME) + " (" + kind[0] + ")");
            saveScreenshot(listed.gallery(), "t189-" + kind[2] + ".png");
        }

        // an image whose thumbnail the processing could not make: the error icon alone
        Listed failed = listInGallery(main, "hasThumb:false");
        int emptyThumb = failed == null ? -1 : firstRow(failed.resultSet(), ROWS_CHECKED, doc -> isStillImage(doc)
                && doc.getBinaryValue(BasicProps.THUMB) != null && doc.getBinaryValue(BasicProps.THUMB).length == 0);
        if (emptyThumb >= 0) {
            assertErrorIcon(failed, emptyThumb, "an image with an empty thumbnail");
            saveScreenshot(failed.gallery(), "t189-thumb-error.png");
        } else {
            LOGGER.info("No image with an empty thumbnail among the first {} rows of hasThumb:false", ROWS_CHECKED);
        }

        // an image whose read fails (test hook): its thumbnail, then the error icon alone
        Listed images = listInGallery(main, "type:png");
        assumeTrue("the case needs PNG images", images != null);
        int imageRow = firstRow(images.resultSet(), ROWS_CHECKED, doc -> isStillImage(doc)
                && doc.getBinaryValue(BasicProps.THUMB) != null && doc.getBinaryValue(BasicProps.THUMB).length > 0);
        assumeTrue("the case needs a PNG image with a thumbnail", imageRow >= 0);
        IItemId image = images.resultSet().result().getItem(imageRow);
        assertNull("an image with a thumbnail draws nothing in its place", decodedFace(images.gallery(), imageRow));
        hookedItem = image.getSourceId() + ":" + image.getId();
        System.setProperty(GalleryPart.FAIL_READ_PROP, hookedItem);
        Listed hooked = listInGallery(main, "type:png");
        int hookedRow = rowOf(hooked.resultSet(), image);
        assertTrue("the image must be listed again", hookedRow >= 0);
        assertErrorIcon(hooked, hookedRow, "an image whose read fails");
        saveScreenshot(hooked.gallery(), "t189-read-failure.png");
        System.clearProperty(GalleryPart.FAIL_READ_PROP);
        hookedItem = null;

        // a new gallery icon size makes the icons again at once
        Listed again = listInGallery(main, "isDir:true");
        assertIconAndNotice(again, 0, ItemIcons.folder(), notice, size, warning, "a folder");
        int newSize = size == IconSizes.MAX ? size - IconSizes.STEP : size + IconSizes.STEP;
        gallerySizeBefore = size;
        UIThreadRunnable.syncExec((VoidResult) () -> IconSizes.set(IconSizes.GALLERY, newSize));
        waitUntil("the folder icon must take the gallery icon size " + newSize + " at once", () -> {
            GalleryPart.CellFace face = drawnFace(again.gallery(), 0);
            return face != null && face.iconBounds() != null && face.iconBounds().width == newSize
                    && UIThreadRunnable.syncExec((Result<Integer>) () -> face.iconImage() == null
                            || face.iconImage().isDisposed() ? -1 : face.iconImage().getImageData(100).width) == newSize;
        });
        assertIconAndNotice(again, 0, ItemIcons.folder(), notice, newSize, warning, "a folder at " + newSize);
        saveScreenshot(again.gallery(), "t189-folders-" + newSize + ".png");
    }

    // ------------------------------------------------------------------
    // Results table

    /** The column of a visible field of the results table, or -1. */
    static int columnOf(SWTBotTable table, String field) {
        return UIThreadRunnable.syncExec((Result<Integer>) () -> {
            TableColumn[] columns = table.widget.getColumns();
            for (int i = 0; i < columns.length; i++) {
                if (field.equals(columns[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
    }

    /** The hits marked in a name cell, or {@code null} when it has none. */
    @SuppressWarnings("unchecked")
    static List<Span> nameHits(SWTBotTable table, int row, int column) {
        return UIThreadRunnable.syncExec((Result<List<Span>>) () -> {
            TableItem item = table.widget.getItem(row);
            item.getText(column); // fills a row the table cleared
            return (List<Span>) item.getData(ResultsTablePart.NAME_HITS_KEY);
        });
    }

    /** The color of the chip of the test bookmark in a row, or -1 when the row has no such chip. */
    private static int chipColor(SWTBotTable table, int row, int column) {
        return UIThreadRunnable.syncExec((Result<Integer>) () -> {
            TableItem item = table.widget.getItem(row);
            if (!item.getText(column).contains(BOOKMARK)) {
                return -1; // also fills a row the table cleared
            }
            if (item.getData(ResultsTablePart.BOOKMARK_CHIPS_KEY) instanceof List<?> chips) {
                for (Object chip : chips) {
                    if (chip instanceof BookmarkChips.Chip shown && BOOKMARK.equals(shown.name())) {
                        return shown.color();
                    }
                }
            }
            return -1;
        });
    }

    /** UI thread: the visible part of a cell, scrolled into view. */
    private static Rectangle cellBounds(Table table, int row, int column) {
        TableItem item = table.getItem(row);
        table.showItem(item);
        table.showColumn(table.getColumn(column));
        return item.getBounds(column).intersection(table.getClientArea());
    }

    /**
     * The first word of a name that the analyzer indexes as typed, in lower
     * case: ASCII letters only, near the start of the name so the hit shows in
     * the cell; {@code null} when there is none.
     */
    private static String wordOf(Analyzer analyzer, String name) throws IOException {
        String word = null;
        try (TokenStream stream = analyzer.tokenStream(BasicProps.NAME, name)) {
            CharTermAttribute term = stream.addAttribute(CharTermAttribute.class);
            OffsetAttribute offset = stream.addAttribute(OffsetAttribute.class);
            stream.reset();
            while (stream.incrementToken()) {
                String typed = name.substring(offset.startOffset(), offset.endOffset());
                if (word == null && offset.startOffset() <= 20 && typed.matches("[A-Za-z]{3,20}")
                        && term.toString().equals(typed.toLowerCase(Locale.ROOT))) {
                    word = term.toString();
                }
            }
            stream.end();
        }
        return word;
    }

    /** Lower case without accents, as the case analyzer folds a word. */
    private static String folded(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------
    // Bookmark tree and related items

    private static Tree bookmarkTree() {
        return UIThreadRunnable.syncExec((Result<Tree>) () -> {
            MPart part = partService().findPart(BOOKMARK_TREE_PART_ID);
            return part != null && part.getWidget() instanceof Control control ? descendant(control, Tree.class)
                    : null;
        });
    }

    /** UI thread: the node under the root of the bookmark tree with the text, or {@code null}. */
    private static TreeItem node(Tree tree, String text) {
        for (TreeItem root : tree.getItems()) {
            for (TreeItem child : root.getItems()) {
                if (text.equals(child.getText())) {
                    return child;
                }
            }
        }
        return null;
    }

    /** The pixels of the icon of a node of the bookmark tree, or {@code null}. */
    private static ImageData nodeIcon(Tree tree, String text) {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            TreeItem item = node(tree, text);
            Image image = item == null ? null : item.getImage();
            return image == null ? null : image.getImageData(100);
        });
    }

    /** UI thread: where the tree paints the icon of a node, scrolled into view. */
    private static Rectangle nodeImageBounds(Tree tree, String text) {
        TreeItem item = node(tree, text);
        if (item == null) {
            return new Rectangle(0, 0, 0, 0);
        }
        tree.showItem(item);
        return item.getImageBounds(0).intersection(tree.getClientArea());
    }

    /** The table of a tab of the related items, the tab brought to the front; {@code null} without the part. */
    private Table auxTable(int tab) {
        return UIThreadRunnable.syncExec((Result<Table>) () -> {
            MPart part = partService().findPart(AUX_PART_ID);
            CTabFolder folder = part != null && part.getWidget() instanceof Control control
                    ? descendant(control, CTabFolder.class)
                    : null;
            if (folder == null || folder.getItemCount() <= tab) {
                return null;
            }
            auxFolder = folder;
            auxTabBefore = folder.getSelectionIndex();
            folder.setSelection(tab);
            return folder.getItem(tab).getControl() instanceof Table table ? table : null;
        });
    }

    private static ItemId firstAuxItem(Table table) {
        return UIThreadRunnable.syncExec((Result<ItemId>) () -> !table.isDisposed() && table.getItemCount() > 0
                && table.getItem(0).getData() instanceof ItemId id ? id : null);
    }

    /** The pixels of the bookmark icon of the first related item, or {@code null}. */
    private static ImageData auxBookmarkIcon(Table table) {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            if (table.isDisposed() || table.getItemCount() == 0) {
                return null;
            }
            Image image = table.getItem(0).getImage(AuxTablesPart.BOOKMARK_ICON_COLUMN);
            return image == null ? null : image.getImageData(100);
        });
    }

    /** The tooltip of the bookmark icon of the first related item: its bookmark names. */
    private static String auxBookmarkNames(Table table) {
        return UIThreadRunnable.syncExec((Result<String>) () -> !table.isDisposed() && table.getItemCount() > 0
                && table.getItem(0).getData(AuxTablesPart.BOOKMARK_NAMES_KEY) instanceof String names ? names : "");
    }

    /** UI thread: the bookmark icon cell of the first related item. */
    private static Rectangle auxBookmarkCell(Table table) {
        if (table.getItemCount() == 0) {
            return new Rectangle(0, 0, 0, 0);
        }
        TableItem item = table.getItem(0);
        table.showItem(item);
        return item.getBounds(AuxTablesPart.BOOKMARK_ICON_COLUMN).intersection(table.getClientArea());
    }

    // ------------------------------------------------------------------
    // Gallery and bookmark manager (T171)

    /** Shows the gallery tab and waits until it lists {@code rows} cells. */
    private Gallery showGallery(int rows) {
        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = UIThreadRunnable.syncExec((Result<Gallery>) () -> {
            MPart part = partService().findPart(GALLERY_PART_ID);
            return part != null && part.getWidget() instanceof Control control ? descendant(control, Gallery.class)
                    : null;
        });
        assertNotNull("the gallery part must show its gallery", gallery);
        waitUntil("the gallery must list " + rows + " cells", () -> UIThreadRunnable
                .syncExec((Result<Boolean>) () -> !gallery.isDisposed() && gallery.getItemCount() > 0
                        && gallery.getItem(0).getItemCount() == rows));
        return gallery;
    }

    /** The gallery cell of a row shows the bookmark icon in a color, before its name and on the screen. */
    private void assertGalleryIcon(Gallery gallery, int row, int color) {
        String hex = hex(color);
        waitUntil("the gallery cell of row " + row + " must show the bookmark icon in " + hex,
                () -> countColor(cellIcon(gallery, row), color) >= MIN_PIXELS);
        waitUntil("the bookmark icon of the cell of row " + row + " must be painted in " + hex,
                () -> countColor(capture(gallery, () -> labelRowBounds(gallery, row)), color) >= MIN_PIXELS);
    }

    /** UI thread: the cell of a row, scrolled into view and painted. */
    private static GalleryItem paintedCell(Gallery gallery, int row) {
        GalleryItem cell = gallery.getItem(0).getItem(row);
        gallery.showItem(cell);
        gallery.redraw();
        gallery.update();
        return cell;
    }

    /** The pixels of the bookmark icon the cell of a row drew last, or {@code null}. */
    private static ImageData cellIcon(Gallery gallery, int row) {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            GalleryItem cell = paintedCell(gallery, row);
            return cell.getData(GalleryPart.BOOKMARK_ICON_KEY) instanceof Image image && !image.isDisposed()
                    ? image.getImageData(100)
                    : null;
        });
    }

    /** UI thread: the label row of the cell of a row (the name and the bookmark icon), scrolled into view. */
    private static Rectangle labelRowBounds(Gallery gallery, int row) {
        GalleryItem cell = gallery.getItem(0).getItem(row);
        gallery.showItem(cell);
        return GalleryPart.labelBounds(cell).intersection(gallery.getClientArea());
    }

    /**
     * The tooltip of the gallery with the pointer over the cell of a row: on
     * its label row, or on its thumbnail.
     */
    private static String tooltipAt(Gallery gallery, int row, boolean onLabel) {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            GalleryItem cell = paintedCell(gallery, row);
            Rectangle label = GalleryPart.labelBounds(cell);
            Rectangle bounds = cell.getBounds();
            Event move = new Event();
            move.x = label.x + label.width / 2;
            move.y = onLabel ? label.y + label.height / 2 : bounds.y + (label.y - bounds.y) / 2;
            gallery.notifyListeners(SWT.MouseMove, move);
            String tip = gallery.getToolTipText();
            gallery.notifyListeners(SWT.MouseExit, new Event());
            return tip;
        });
    }

    /** Opens the bookmark manager from the context menu of the gallery (task T170). */
    private SWTBotShell openManager(Gallery gallery) {
        new SWTBotCanvas(gallery).contextMenu().menu(Messages.getString("MenuClass.ManageBookmarks")).click();
        return waitForShell(Messages.getString("BookmarksManager.Title"));
    }

    /** Selects the test bookmark in the list of the manager and clicks "Edit". */
    private SWTBotShell openEdit(SWTBotShell manager, SWTBotTable list) {
        int listRow = UIThreadRunnable.syncExec((Result<Integer>) () -> {
            TableItem[] items = list.widget.getItems();
            for (int i = 0; i < items.length; i++) {
                if (BOOKMARK.equals(items[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
        assertTrue("the manager must list " + BOOKMARK, listRow >= 0);
        list.select(listRow);
        manager.bot().button(Messages.getString("BookmarksManager.Edit")).click();
        return waitForShell(Messages.getString("BookmarksManager.Edit.Title"));
    }

    private SWTBotShell waitForShell(String title) {
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, DIALOG_TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** Closes an edit dialog or a manager left open by a failed step, the edit dialog first. */
    private void closeDialogs() {
        for (String title : List.of(Messages.getString("BookmarksManager.Edit.Title"),
                Messages.getString("BookmarksManager.Title"))) {
            try {
                for (SWTBotShell shell : bot.shells()) {
                    if (title.equals(shell.getText()) && shell.isOpen()) {
                        shell.close();
                    }
                }
            } catch (RuntimeException e) {
                // nothing open, or the workbench is gone
            }
        }
    }

    /** UI thread: the row of the list of the manager that shows a bookmark, or {@code null}. */
    private static TableItem listItem(Table list, String name) {
        for (TableItem item : list.getItems()) {
            if (name.equals(item.getData())) {
                return item;
            }
        }
        return null;
    }

    private static boolean everyRowHasAnIcon(SWTBotTable list) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            TableItem[] items = list.widget.getItems();
            for (TableItem item : items) {
                if (item.getImage(0) == null) {
                    return false;
                }
            }
            return items.length > 0;
        });
    }

    /** The test bookmark is listed with the icon of a color, also on the screen. */
    private void assertListIcon(SWTBotTable list, int color) {
        String hex = hex(color);
        waitUntil("the manager must list " + BOOKMARK + " with the icon in " + hex,
                () -> countColor(UIThreadRunnable.syncExec((Result<ImageData>) () -> {
                    TableItem item = listItem(list.widget, BOOKMARK);
                    Image image = item == null ? null : item.getImage(0);
                    return image == null || image.isDisposed() ? null : image.getImageData(100);
                }), color) >= MIN_PIXELS);
        waitUntil("the icon of " + BOOKMARK + " in the manager must be painted in " + hex,
                () -> countColor(capture(list.widget, () -> {
                    TableItem item = listItem(list.widget, BOOKMARK);
                    if (item == null) {
                        return new Rectangle(0, 0, 0, 0);
                    }
                    list.widget.showItem(item);
                    return item.getImageBounds(0).intersection(list.widget.getClientArea());
                }), color) >= MIN_PIXELS);
    }

    /** The bookmark of the single row selected in the list of the manager, or {@code null}. */
    private static String selectedName(SWTBotTable list) {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            TableItem[] selection = list.widget.getSelection();
            return selection.length == 1 && selection[0].getData() instanceof String name ? name : null;
        });
    }

    /** The colors of the cells of the grid of the edit dialog. */
    private static int[] gridColors(SWTBotCanvas grid) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> (int[]) grid.widget
                .getData(BookmarkEditDialog.COLORS_KEY));
    }

    /** The position of the chosen cell of the grid of the edit dialog. */
    private static int chosenCell(SWTBotCanvas grid) {
        return UIThreadRunnable
                .syncExec((Result<Integer>) () -> (Integer) grid.widget.getData(BookmarkEditDialog.CHOSEN_KEY));
    }

    private static int indexOf(BookmarkColorGrid cells, int color) {
        List<BookmarkColorGrid.Cell> list = cells.cells();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).color() == color) {
                return i;
            }
        }
        throw new AssertionError(hex(color) + " is not in the grid");
    }

    /** Where the grid of the edit dialog draws a cell, in the coordinates of the grid. */
    private static Rectangle cellBounds(BookmarkColorGrid.Cell cell) {
        return new Rectangle(BookmarkEditDialog.INSET + cell.column() * BookmarkEditDialog.PITCH,
                BookmarkEditDialog.INSET + cell.row() * BookmarkEditDialog.PITCH, BookmarkIconRaster.CHOICE,
                BookmarkIconRaster.CHOICE);
    }

    /**
     * Pixels of the check mark (the text color over the cell color) painted
     * inside a cell of the grid, away from its rounded corners and outline.
     */
    private static int checkPixels(SWTBotCanvas grid, BookmarkColorGrid cells, int index) {
        BookmarkColorGrid.Cell cell = cells.cells().get(index);
        Rectangle bounds = cellBounds(cell);
        Rectangle inner = new Rectangle(bounds.x + 4, bounds.y + 4, bounds.width - 8, bounds.height - 8);
        return countColor(capture(grid.widget, () -> inner), BookmarkColors.foreground(cell.color()));
    }

    /** A click in the middle of a cell of the grid of the edit dialog. */
    private static void clickCell(SWTBotCanvas grid, BookmarkColorGrid.Cell cell) {
        Rectangle bounds = cellBounds(cell);
        grid.click(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2);
    }

    private static String hex(int color) {
        return String.format("%06X", color);
    }

    // ------------------------------------------------------------------
    // Gallery cells without a thumbnail (T189)

    /** A listing shown in the gallery: the gallery and the result set it lists. */
    private record Listed(Gallery gallery, ResultSet resultSet) {

        int size() {
            return resultSet.size();
        }
    }

    /**
     * Runs {@code query} with the results table at the front, highlights no
     * row (the gallery follows the table) and shows the gallery once it lists
     * the result; {@code null} when the query finds nothing.
     */
    private Listed listInGallery(SWTBot main, String query) {
        main.cTabItem(RESULTS_TAB).activate();
        SWTBotTable table = SearchBarDriver.runSearch(main, query, TIMEOUT_MS);
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // one deselect and one event: SWTBot's unselect is O(n^2) on a large listing
            table.widget.deselectAll();
            table.widget.notifyListeners(SWT.Selection, new Event());
        });
        ResultSet listed = service(SearchService.class).getCurrent();
        if (listed == null || listed.size() == 0) {
            return null;
        }
        main.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = UIThreadRunnable.syncExec((Result<Gallery>) () -> {
            MPart part = partService().findPart(GALLERY_PART_ID);
            return part != null && part.getWidget() instanceof Control control ? descendant(control, Gallery.class)
                    : null;
        });
        assertNotNull("the gallery part must show its gallery", gallery);
        waitUntil("the gallery must list the " + listed.size() + " cells of " + query, () -> UIThreadRunnable
                .syncExec((Result<Boolean>) () -> !gallery.isDisposed() && gallery.getItemCount() > 0
                        && gallery.getItem(0).getItemCount() == listed.size()));
        return new Listed(gallery, listed);
    }

    /**
     * The warning color of the theme the gallery shows: the {@code Gallery.warning}
     * of the legacy {@code DarkTheme} on a dark background, else the red of
     * the legacy light themes ({@code GalleryCellRenderer.java:151-156}).
     */
    private static RGB warningColor(Gallery gallery) {
        RGB background = UIThreadRunnable.syncExec((Result<RGB>) () -> gallery.getBackground().getRGB());
        boolean dark = 0.299 * background.red + 0.587 * background.green + 0.114 * background.blue < 128;
        return dark ? new RGB(200, 100, 100) : new RGB(255, 0, 0);
    }

    /** The cell of a row drawn now, and what it drew in place of a thumbnail ({@code null}: its thumbnail). */
    private static GalleryPart.CellFace drawnFace(Gallery gallery, int row) {
        return UIThreadRunnable.syncExec((Result<GalleryPart.CellFace>) () -> paintedCell(gallery, row)
                .getData(GalleryPart.FACE_KEY) instanceof GalleryPart.CellFace face ? face : null);
    }

    /**
     * What the cell of a row draws in place of a thumbnail once its decode
     * ended, also its name; {@code null} when it shows its thumbnail.
     */
    private GalleryPart.CellFace decodedFace(Gallery gallery, int row) {
        GalleryPart.CellFace[] seen = new GalleryPart.CellFace[1];
        waitUntil("the gallery cell of row " + row + " must end loading", () -> UIThreadRunnable
                .syncExec((Result<Boolean>) () -> {
                    GalleryItem cell = paintedCell(gallery, row);
                    GalleryPart.CellFace face = cell.getData(GalleryPart.FACE_KEY) instanceof GalleryPart.CellFace drawn
                            ? drawn
                            : null;
                    seen[0] = face;
                    return face == null ? cell.getImage() != null
                            : !LOADING.equals(face.text()) && !LOADING.equals(cell.getText());
                }));
        return seen[0];
    }

    /**
     * The cell of a row shows the legacy icon of its kind at {@code size}
     * points with the pixels of the legacy PNG, the notice in the warning
     * color and its name, in the cell data and on the screen.
     */
    private void assertIconAndNotice(Listed listed, int row, ItemIcons.Icon icon, String notice, int size,
            RGB warning, String what) throws IOException {
        Gallery gallery = listed.gallery();
        GalleryPart.CellFace face = decodedFace(gallery, row);
        assertNotNull(what + " must draw in place of a thumbnail", face);
        assertEquals(what + ": the legacy icon", icon.resource(), face.icon());
        assertEquals(what + ": the legacy notice", notice, face.text());
        assertEquals(what + ": the notice in the warning color of the theme", warning, face.textColor());
        assertNotNull(what + ": the image of the icon", face.iconImage());
        assertLegacyPicture(icon.resource(), face.iconImage(), size);
        assertEquals(what + ": the icon drawn at the gallery icon size", size, face.iconBounds().width);
        assertEquals(what + ": the icon drawn at the gallery icon size", size, face.iconBounds().height);
        IItemId itemId = listed.resultSet().result().getItem(row);
        String name = storedFields(listed.resultSet(), row).get(BasicProps.NAME);
        assertEquals(what + ": the name in the label row", name, UIThreadRunnable
                .syncExec((Result<String>) () -> gallery.getItem(0).getItem(row).getText()));
        RGB background = UIThreadRunnable.syncExec((Result<RGB>) () -> gallery.getBackground().getRGB());
        waitUntil(what + ": the notice must be painted in the warning color", () -> countText(
                capture(gallery, () -> absolute(gallery, row, face.textBounds())), warning, background) >= MIN_PIXELS);
        waitUntil(what + ": the icon must be painted where the cell says", () -> paintedShare(
                capture(gallery, () -> absolute(gallery, row, face.iconBounds())), face.iconImage(),
                face.iconBounds().width) >= MIN_SAME_PIXELS);
        LOGGER.info("{} ({}): {} at {} points, '{}' in {}", what, itemId, face.icon(), size, face.text(),
                face.textColor());
    }

    /** The cell of a row shows the legacy error icon alone, in the cell data and on the screen. */
    private void assertErrorIcon(Listed listed, int row, String what) {
        Gallery gallery = listed.gallery();
        GalleryPart.CellFace face = decodedFace(gallery, row);
        assertNotNull(what + " must draw in place of a thumbnail", face);
        assertEquals(what + ": the legacy error icon", GalleryPart.ERROR_ICON, face.icon());
        assertNull(what + ": no notice beside the error icon", face.text());
        assertEquals(what + ": the error icon is 32 points wide", 32, face.iconBounds().width);
        assertEquals(what + ": the error icon is 32 points high", 32, face.iconBounds().height);
        waitUntil(what + ": the error icon must be painted (a white square, a red cross)", () -> {
            ImageData shot = capture(gallery, () -> absolute(gallery, row, face.iconBounds()));
            return countColor(shot, 0xFF0000) >= 30 && countColor(shot, 0xFFFFFF) >= 100
                    && countColor(shot, 0x000000) >= 30;
        });
        LOGGER.info("{} ({}): the error icon", what, listed.resultSet().result().getItem(row));
    }

    /** UI thread: the area of a cell given relative to it, the cell scrolled into view. */
    private static Rectangle absolute(Gallery gallery, int row, Rectangle relative) {
        if (relative == null) {
            return new Rectangle(0, 0, 0, 0);
        }
        GalleryItem cell = gallery.getItem(0).getItem(row);
        gallery.showItem(cell);
        Rectangle bounds = cell.getBounds();
        return new Rectangle(bounds.x + relative.x, bounds.y + relative.y, relative.width, relative.height)
                .intersection(gallery.getClientArea());
    }

    /** The first of the first {@code max} rows of a listing whose stored fields pass {@code wanted}, or -1. */
    private static int firstRow(ResultSet listed, int max, Predicate<Document> wanted) throws IOException {
        for (int row = 0; row < Math.min(max, listed.size()); row++) {
            if (wanted.test(storedFields(listed, row))) {
                return row;
            }
        }
        return -1;
    }

    /** The stored fields of the item of a row that pick its gallery cell. */
    private static Document storedFields(ResultSet listed, int row) throws IOException {
        IPEDMultiSource source = service(ICaseSessionManager.class).getSession().getSource();
        Set<String> fields = Set.of(BasicProps.NAME, BasicProps.ISDIR, BasicProps.CONTENTTYPE, BasicProps.TYPE,
                BasicProps.THUMB, ExtraProperties.ANIMATION_FRAMES_PROP);
        return source.getReader().document(source.getLuceneId(listed.result().getItem(row)), fields);
    }

    /** The row of an item in a listing, or -1. */
    private static int rowOf(ResultSet listed, IItemId item) {
        for (int row = 0; row < listed.size(); row++) {
            IItemId shown = listed.result().getItem(row);
            if (shown.getSourceId() == item.getSourceId() && shown.getId() == item.getId()) {
                return row;
            }
        }
        return -1;
    }

    private static boolean isDir(Document doc) {
        return Boolean.parseBoolean(doc.get(BasicProps.ISDIR));
    }

    private static boolean isImageOrVideo(Document doc) {
        String mediaType = doc.get(BasicProps.CONTENTTYPE);
        return MetadataUtil.isImageType(mediaType) || MetadataUtil.isVideoType(mediaType);
    }

    /** An image that is not a sequence nor animated: the gallery decodes its THUMB field. */
    private static boolean isStillImage(Document doc) {
        String mediaType = doc.get(BasicProps.CONTENTTYPE);
        return MetadataUtil.isImageType(mediaType) && !MetadataUtil.isImageSequence(mediaType)
                && doc.get(ExtraProperties.ANIMATION_FRAMES_PROP) == null;
    }

    /**
     * Pixels of text painted in {@code color} on {@code background}: nearer to
     * the color than to the background and clearly off the background. The
     * text is drawn with the subpixel antialiasing of the system (ClearType
     * colors the edges of the glyphs), so few pixels have the color itself.
     */
    private static int countText(ImageData data, RGB color, RGB background) {
        if (data == null || color == null || background == null) {
            return 0;
        }
        int count = 0;
        for (int y = 0; y < data.height; y++) {
            for (int x = 0; x < data.width; x++) {
                RGB pixel = data.palette.getRGB(data.getPixel(x, y));
                boolean offBackground = Math.abs(pixel.red - background.red) > 64
                        || Math.abs(pixel.green - background.green) > 64 || Math.abs(pixel.blue - background.blue) > 64;
                if (offBackground && distance(pixel, color) < distance(pixel, background)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static double distance(RGB a, RGB b) {
        int red = a.red - b.red;
        int green = a.green - b.green;
        int blue = a.blue - b.blue;
        return Math.sqrt(red * red + green * green + blue * blue);
    }

    /**
     * The share of the opaque pixels of an icon that the screen shows in the
     * same place, nearly in the same color: {@code shot} is the area where the
     * icon was drawn, {@code width} points wide, at the zoom of the screen.
     */
    private static double paintedShare(ImageData shot, Image icon, int width) {
        if (shot == null || icon == null || width <= 0) {
            return 0;
        }
        int zoom = Math.round(100f * shot.width / width);
        ImageData expected = UIThreadRunnable
                .syncExec((Result<ImageData>) () -> icon.isDisposed() ? null : icon.getImageData(zoom));
        if (expected == null || expected.width != shot.width || expected.height != shot.height) {
            return 0;
        }
        int opaque = 0;
        int same = 0;
        for (int y = 0; y < expected.height; y++) {
            for (int x = 0; x < expected.width; x++) {
                if (alpha(expected, x, y) == 255) {
                    opaque++;
                    if (near(rgb(expected, x, y), rgb(shot, x, y))) {
                        same++;
                    }
                }
            }
        }
        return opaque == 0 ? 0 : same / (double) opaque;
    }

    /**
     * A bot of the main window: a bot of the active shell finds nothing while
     * another window of the desktop is in front (wave 4 lane C).
     */
    private static SWTBot mainBot() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell candidate : Display.getDefault().getShells()) {
                if (candidate.getData("modelElement") instanceof MWindow) { //$NON-NLS-1$
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("main workbench window not found", shell);
        return new SWTBot(shell);
    }

    // ------------------------------------------------------------------
    // Pictures

    /**
     * The image of an item icon shows the PNG of the legacy icon scaled to the
     * table icon size: the same visibility and, where visible, nearly the same
     * color for nearly all pixels (a wrong icon differs in most of them).
     */
    private static void assertLegacyPicture(String resource, Image image) throws IOException {
        assertLegacyPicture(resource, image, ItemIconImages.ICON_SIZE);
    }

    /** The same at {@code size} points (task T189: the gallery icon size). */
    private static void assertLegacyPicture(String resource, Image image, int size) throws IOException {
        ImageData expected;
        try (InputStream in = Version.class.getResourceAsStream(resource)) {
            assertNotNull("missing resource " + resource, in);
            expected = SwtImageData.scaledTo(new ImageData(in), size, size);
        }
        ImageData shown = UIThreadRunnable.syncExec((Result<ImageData>) () -> image.getImageData(100));
        assertEquals("width of " + resource, expected.width, shown.width);
        assertEquals("height of " + resource, expected.height, shown.height);
        int same = 0;
        for (int y = 0; y < expected.height; y++) {
            for (int x = 0; x < expected.width; x++) {
                boolean visible = alpha(expected, x, y) >= 128;
                if (visible == alpha(shown, x, y) >= 128 && (!visible || near(rgb(expected, x, y), rgb(shown, x, y)))) {
                    same++;
                }
            }
        }
        double share = same / (double) (expected.width * expected.height);
        assertTrue(resource + ": only " + same + " pixels look as the legacy icon", share >= MIN_SAME_PIXELS);
    }

    private static int alpha(ImageData data, int x, int y) {
        int transparency = data.getTransparencyType();
        if (transparency == SWT.TRANSPARENCY_PIXEL) {
            return data.getPixel(x, y) == data.transparentPixel ? 0 : 255;
        }
        if (transparency == SWT.TRANSPARENCY_MASK) {
            return data.getTransparencyMask().getPixel(x, y) == 0 ? 0 : 255;
        }
        return data.getAlpha(x, y);
    }

    private static int rgb(ImageData data, int x, int y) {
        RGB color = data.palette.getRGB(data.getPixel(x, y));
        return color.red << 16 | color.green << 8 | color.blue;
    }

    private static boolean near(int a, int b) {
        for (int shift = 0; shift < 24; shift += 8) {
            if (Math.abs(((a >> shift) & 0xFF) - ((b >> shift) & 0xFF)) > 8) {
                return false;
            }
        }
        return true;
    }

    /** Opaque pixels of exactly the color; 0 without pixels. */
    private static int countColor(ImageData data, int color) {
        if (data == null) {
            return 0;
        }
        int count = 0;
        for (int y = 0; y < data.height; y++) {
            for (int x = 0; x < data.width; x++) {
                if (rgb(data, x, y) == color && alpha(data, x, y) == 255) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * The pixels of an area of a control as painted on the screen, at 100%:
     * the area is repainted first. {@code null} for an empty area.
     */
    private static ImageData capture(Control control, Supplier<Rectangle> area) {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            if (control.isDisposed()) {
                return null;
            }
            Rectangle bounds = area.get();
            if (bounds.width <= 0 || bounds.height <= 0) {
                return null;
            }
            control.redraw(bounds.x, bounds.y, bounds.width, bounds.height, true);
            control.update();
            GC gc = new GC(control);
            Image shot = new Image(control.getDisplay(), bounds.width, bounds.height);
            try {
                gc.copyArea(shot, bounds.x, bounds.y);
                return shot.getImageData();
            } finally {
                shot.dispose();
                gc.dispose();
            }
        });
    }

    /** Saves what a control shows under {@code target/t110-screenshots}, for the evidence of the task. */
    private static void saveScreenshot(Scrollable control, String name) {
        String recentCases = System.getProperty("iped.rcp.recentcases.file");
        if (recentCases == null || recentCases.isBlank()) {
            return;
        }
        // the harness puts the Recent Cases file in target/ (pom.xml of this module)
        Path file = Path.of(recentCases).toAbsolutePath().getParent().resolve(SCREENSHOT_DIR).resolve(name);
        ImageData data = capture(control, control::getClientArea);
        if (data == null) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            ImageLoader loader = new ImageLoader();
            loader.data = new ImageData[] { data };
            loader.save(file.toString(), SWT.IMAGE_PNG);
            LOGGER.info("Screenshot {}", file);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not save the screenshot {}", file, e);
        }
    }

    // ------------------------------------------------------------------
    // Workbench and case

    private static void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.VISIBLE));
    }

    /** UI thread: the part service of the main window. */
    private static EPartService partService() {
        for (Shell shell : Display.getCurrent().getShells()) {
            if (shell.getData("modelElement") instanceof MWindow window) { //$NON-NLS-1$
                return window.getContext().get(EPartService.class);
            }
        }
        throw new IllegalStateException("the main window must be open");
    }

    private static <T extends Control> T descendant(Control control, Class<T> type) {
        if (type.isInstance(control)) {
            return type.cast(control);
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                T found = descendant(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static Document document(CaseSession session, IItemId itemId) throws IOException {
        IPEDMultiSource source = session.getSource();
        Set<String> fields = new HashSet<>(ItemIcons.FIELDS);
        fields.add(BasicProps.NAME);
        fields.add(BasicProps.PARENTID);
        return source.getReader().document(source.getLuceneId(itemId), fields);
    }

    private static ItemId itemId(IItemId itemId) {
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    private void waitUntil(String message, BooleanSupplier condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return message;
            }
        }, PAINT_TIMEOUT_MS);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(TableIconsTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
