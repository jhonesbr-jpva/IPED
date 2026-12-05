package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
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
import java.util.Set;
import java.util.function.BooleanSupplier;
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
import org.eclipse.swt.widgets.Scrollable;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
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
import iped.properties.BasicProps;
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
import iped.rcp.views.common.ItemIconImages;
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
 * and a new color repaints the three.</li>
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

    private static final String RESULTS_TAB = Messages.getString("App.Table");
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

    private static final long TIMEOUT_MS = 120_000;
    private static final long PAINT_TIMEOUT_MS = 30_000;

    private final SWTBot bot = new SWTBot();
    private CaseBookmarkFiles files;
    private BookmarkService bookmarks;
    private boolean created;

    /** The parts the stacks of the bookmark tree and of the related items showed before the test. */
    private final List<MPart> shownBefore = new ArrayList<>();
    private CTabFolder auxFolder;
    private int auxTabBefore = -1;

    @Before
    public void snapshotTheCase() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the icon tests", caseDir != null && !caseDir.isBlank());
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
                    ResultSet current = service(SearchService.class).getCurrent();
                    if (current != null && !current.queryText().isEmpty()) {
                        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
                    }
                    bot.cTabItem(RESULTS_TAB).activate();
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

    // ------------------------------------------------------------------
    // Results table

    /** The column of a visible field of the results table, or -1. */
    private static int columnOf(SWTBotTable table, String field) {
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
    private static List<Span> nameHits(SWTBotTable table, int row, int column) {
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
    // Pictures

    /**
     * The image of an item icon shows the PNG of the legacy icon scaled to the
     * table icon size: the same visibility and, where visible, nearly the same
     * color for nearly all pixels (a wrong icon differs in most of them).
     */
    private static void assertLegacyPicture(String resource, Image image) throws IOException {
        ImageData expected;
        try (InputStream in = Version.class.getResourceAsStream(resource)) {
            assertNotNull("missing resource " + resource, in);
            expected = SwtImageData.scaledTo(new ImageData(in), ItemIconImages.ICON_SIZE, ItemIconImages.ICON_SIZE);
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
