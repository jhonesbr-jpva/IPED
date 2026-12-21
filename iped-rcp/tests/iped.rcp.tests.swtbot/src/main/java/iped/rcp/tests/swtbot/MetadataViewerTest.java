package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MediaType;
import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.Item;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.properties.MediaTypes;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.app.theme.ThemeManager;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.meta.MetadataCells;
import iped.rcp.viewers.meta.MetadataCells.Column;
import iped.rcp.viewers.meta.MetadataCells.Hit;
import iped.rcp.viewers.meta.MetadataCells.Palette;
import iped.rcp.viewers.meta.MetadataContentViewer;
import iped.rcp.viewers.meta.MetadataRows;
import iped.rcp.viewers.meta.MetadataRows.Page;
import iped.rcp.viewers.meta.MetadataRows.Row;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.MetadataViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * SWTBot flow of the item metadata viewer in SWT/JFace (task T131, inventory
 * VW-32, MD-04 and VW-25; decision DS-10 (b) of the user, 2026-12-08), in the
 * application with the case of {@code -Dcase.dir}:
 * <ul>
 * <li>{@code a_}: a file of the case in the Metadata part — the tabs are the
 * radio items of a vertical tool bar on the right of the tables, labeled by the
 * legacy catalog; each tab shows the rows of {@link MetadataRows} (the item
 * text of each cell is the whole name or value) under its title; the part has
 * no {@link Browser}, so it works without WebView2/WebKitGTK; the UI thread is
 * never held a second while the item loads (VW-13); the toolbar chrome button
 * stays disabled and "fix viewer" sets the coordinator state;</li>
 * <li>{@code b_}: a metadata entry selects the metadata tab, unless the viewer
 * is fixed ({@code MetadataViewer.java:185-187});</li>
 * <li>{@code c_}: the detail panel shows the whole value of the selected row
 * with its hits; Ctrl+C copies the selected rows (name, tab, value; CRLF between
 * rows) and, in the panel, the selected text (DV-108);</li>
 * <li>{@code d_}: the dark theme mixes the cell colors from the colors the
 * table takes under the theme, as the legacy dark page did, and the light theme
 * gives back the legacy grays (AN-06; the pixels of the printed table);</li>
 * <li>{@code e_}: an emoji of a name is drawn as its legacy image;</li>
 * <li>{@code f_}: an item with 5,000 metadata values, one of them of 2 million
 * characters, loads, switches tab, shows the long value in the detail panel
 * (up to {@link MetadataContentViewer#DETAIL_LIMIT} characters) and scrolls
 * without holding the UI thread a second, and Ctrl+C copies the whole
 * value;</li>
 * <li>{@code g_}: after a search, the hits of the terms are highlighted per tab;
 * the chrome previous/next move among the hits of the visible tab, select and
 * reveal the row of the hit, show it in the detail panel, and do not wrap
 * around.</li>
 * </ul>
 * The rows themselves are compared with the legacy {@code generatePreview} by
 * the parity harness ({@code MetadataRowsParityTest}). Items that are not of
 * the case go through a probe multi-viewer in a shell of the test, with stamps
 * from {@value #PROBE_STAMP_BASE}.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class MetadataViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataViewerTest.class);

    static final String METADATA_PART_ID = "iped.rcp.viewers.part.metadata";
    static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables";

    private static final long LOAD_TIMEOUT_MS = 120_000;
    private static final long SEARCH_TIMEOUT_MS = 180_000;
    private static final long MAX_HOLD_MS = 1_000;
    private static final long PROBE_STAMP_BASE = 950_000_000_000_000_000L;
    private static final AtomicLong PROBE_STAMPS = new AtomicLong(PROBE_STAMP_BASE);

    private static final String GRINNING = "😀"; // 1f600

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;
    private ViewerLoadCoordinator coordinator;

    @After
    public void restoreTheWorkbench() {
        if (window == null) {
            return;
        }
        UIThreadRunnable.syncExec((VoidResult) () -> {
            if (coordinator != null && coordinator.isViewerFixed()) {
                coordinator.setViewerFixed(false);
            }
        });
        showPart(RELATED_PART_ID);
        showPart(RESULTS_PART_ID);
    }

    // ------------------------------------------------------------------
    // a_: the tabs, the rows of a case item, no web content

    @Test
    public void a_theTabsOnTheRightShowTheRowsOfACaseItemWithoutWebContent() throws Exception {
        Shown shown = showACaseItem();
        MetadataContentViewer viewer = shown.viewer();
        Page expected = new MetadataRows().page(shown.item());
        assertTrue("the page of the case item is complete", expected.complete());

        // the tabs: radio items of a vertical tool bar on the right of the tables
        ToolBar tabs = ui(viewer::tabBar);
        assertTrue("a vertical tool bar", ui(() -> (tabs.getStyle() & SWT.VERTICAL) != 0));
        for (int tab = 0; tab < MetadataRows.TAB_COUNT; tab++) {
            int index = tab;
            assertEquals(MetadataRows.text(MetadataRows.TITLE_KEYS.get(tab)),
                    bot.toolbarRadioButtonWithId(MetadataContentViewer.tabId(tab)).getText());
            bot.toolbarRadioButtonWithId(MetadataContentViewer.tabId(tab)).click();
            Rectangle tabsBounds = ui(() -> tabs.getDisplay().map(tabs.getParent(), null, tabs.getBounds()));
            Rectangle tableBounds = ui(() -> {
                Table table = viewer.table(index);
                return table.getDisplay().map(table.getParent(), null, table.getBounds());
            });
            assertEquals("the tab chosen", tab, (int) ui(viewer::activeTab));
            assertTrue("the table of the tab chosen is visible", ui(() -> viewer.table(index).isVisible()));
            assertTrue("the tabs are on the right of the table: " + tabsBounds + " / " + tableBounds,
                    tabsBounds.x >= tableBounds.x + tableBounds.width);

            // the rows: the item text of each cell is the whole name and value
            List<Row> rows = expected.tab(tab).rows();
            assertEquals(rows, ui(() -> viewer.rows(index)));
            SWTBotTable table = bot.tableWithId(MetadataContentViewer.tableId(tab));
            assertEquals("rows of tab " + tab, rows.size(), table.rowCount());
            for (int row = 0; row < rows.size() && row < 60; row++) {
                assertEquals(rows.get(row).name(), table.cell(row, 0));
                assertEquals(rows.get(row).value(), table.cell(row, 1));
            }
            assertEquals("the title above the table", expected.tab(tab).hasTable() ? expected.tab(tab).title() : null,
                    ui(() -> viewer.title(index)));
            assertEquals("the title is shown only with a table", expected.tab(tab).hasTable(),
                    (boolean) ui(() -> viewer.titleCanvas(index).isVisible()));
        }

        // no web content: no Browser anywhere in the part
        assertTrue("the Metadata part has no Browser", ui(() -> browsers(shown.part().multiViewer().getControl()) == 0));
        assertTrue("the UI thread was held " + shown.longestHoldMs() + " ms while the item loaded",
                shown.longestHoldMs() < MAX_HOLD_MS);

        // chrome: the legacy metadata viewer had no toolbar, and "fix viewer" is the coordinator state
        assertFalse("no toolbar of the viewer",
                bot.toolbarToggleButtonWithId(shown.part().widgetId(AbstractViewerPart.TOOLBAR)).isEnabled());
        bot.toolbarToggleButtonWithId(shown.part().widgetId(AbstractViewerPart.PIN)).click();
        assertTrue("fixed", ui(coordinator::isViewerFixed));
        bot.toolbarToggleButtonWithId(shown.part().widgetId(AbstractViewerPart.PIN)).click();
        assertFalse("not fixed", ui(coordinator::isViewerFixed));
        LOGGER.info("T131 metadata of {} ({}): rows per tab {}, {} ms of UI thread at most", shown.id(), //$NON-NLS-1$
                shown.item().getMediaType(), List.of(expected.tab(0).rows().size(), expected.tab(1).rows().size(),
                        expected.tab(2).rows().size()),
                shown.longestHoldMs());
    }

    // ------------------------------------------------------------------
    // b_: a metadata entry selects the metadata tab, unless fixed

    @Test
    public void b_aMetadataEntrySelectsTheMetadataTabUnlessTheViewerIsFixed() {
        requireCase();
        try (Probe probe = new Probe("T131 metadata entry")) { //$NON-NLS-1$
            probe.show(item(950001, "t131 plain", MediaType.TEXT_PLAIN), Set.of()); //$NON-NLS-1$
            ui(() -> {
                probe.viewer.selectTab(MetadataRows.ADVANCED);
                return null;
            });
            probe.show(item(950002, "t131 entry", MediaTypes.METADATA_ENTRY), Set.of()); //$NON-NLS-1$
            assertEquals("a metadata entry shows the metadata tab", MetadataRows.METADATA,
                    (int) ui(probe.viewer::activeTab));

            ui(() -> {
                probe.viewer.selectTab(MetadataRows.BASIC);
                coordinator.setViewerFixed(true);
                return null;
            });
            probe.show(item(950003, "t131 entry fixed", MediaTypes.METADATA_ENTRY), Set.of()); //$NON-NLS-1$
            assertEquals("fixed: the tab chosen stays", MetadataRows.BASIC, (int) ui(probe.viewer::activeTab));
            ui(() -> {
                coordinator.setViewerFixed(false);
                return null;
            });
            probe.show(item(950004, "t131 plain again", MediaType.TEXT_PLAIN), Set.of()); //$NON-NLS-1$
            assertEquals("another item keeps the tab", MetadataRows.BASIC, (int) ui(probe.viewer::activeTab));
        }
    }

    // ------------------------------------------------------------------
    // c_: detail panel and Ctrl+C

    @Test
    public void c_theDetailPanelShowsTheWholeValueAndCtrlCCopiesTheRowsOrTheText() throws Exception {
        requireCase();
        String longValue = "first part of the value, " + "z".repeat(150) + " the report is here"; //$NON-NLS-1$ //$NON-NLS-2$
        Item item = item(950010, "t131 detail", MediaType.TEXT_PLAIN); //$NON-NLS-1$
        Metadata metadata = item.getMetadata();
        metadata.set("t131:a", "short value"); //$NON-NLS-1$ //$NON-NLS-2$
        metadata.set("t131:b", longValue); //$NON-NLS-1$
        metadata.set("t131:c", "line one\nline two"); //$NON-NLS-1$ //$NON-NLS-2$
        try (Probe probe = new Probe("T131 detail")) { //$NON-NLS-1$
            probe.show(item, Set.of("report")); //$NON-NLS-1$
            MetadataContentViewer viewer = probe.viewer;
            ui(() -> {
                viewer.selectTab(MetadataRows.METADATA);
                return null;
            });
            List<Row> rows = ui(() -> viewer.rows(MetadataRows.METADATA));
            int longRow = indexOf(rows, "t131:b"); //$NON-NLS-1$
            assertTrue("the long value is collapsed", rows.get(longRow).collapsed());
            // the first hit of the metadata tab is the current one: its row is selected and in the panel
            List<Hit> hits = ui(() -> viewer.hitsOf(MetadataRows.METADATA));
            assertFalse("the term is in the long value", hits.isEmpty());
            assertEquals(longRow, hits.get(0).row());
            assertEquals(longRow, (int) ui(() -> viewer.table(MetadataRows.METADATA).getSelectionIndex()));
            StyledText detail = ui(viewer::detail);
            assertEquals("the whole value in the detail panel", longValue, ui(detail::getText));
            List<int[]> marks = ui(viewer::detailMarks);
            assertEquals(1, marks.size());
            int at = longValue.indexOf("report"); //$NON-NLS-1$
            assertEquals("the hit, current", List.of(at, at + 6, 1), List.of(marks.get(0)[0], marks.get(0)[1], marks.get(0)[2]));
            // the panel styles the hit in the legacy colors of the current hit
            StyleRange[] styles = ui(() -> viewer.detailStyles(0, detail.getText()));
            assertEquals(1, styles.length);
            assertEquals(at, styles[0].start);
            assertEquals(MetadataCells.CURRENT_HIT_BACKGROUND, ui(() -> styles[0].background.getRGB()));

            // another row: its value
            int lines = indexOf(rows, "t131:c"); //$NON-NLS-1$
            select(viewer.table(MetadataRows.METADATA), lines);
            assertEquals("line one\nline two", ui(detail::getText)); //$NON-NLS-1$

            // Ctrl+C on the table: the selected rows, name and value, CRLF between rows
            ui(() -> {
                Table table = viewer.table(MetadataRows.METADATA);
                table.setSelection(new int[] { indexOf(rows, "t131:a"), lines }); //$NON-NLS-1$
                ctrl(table, 'c');
                return null;
            });
            Row a = rows.get(indexOf(rows, "t131:a")); //$NON-NLS-1$
            Row c = rows.get(lines);
            assertEquals(a.name() + "\t" + a.value() + "\r\n" + c.name() + "\t" + c.value(), clipboardText()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

            // Ctrl+C in the detail panel: the selected text
            select(viewer.table(MetadataRows.METADATA), longRow);
            ui(() -> {
                detail.setSelection(6, 10);
                ctrl(detail, 'c');
                return null;
            });
            assertEquals(longValue.substring(6, 10), clipboardText());
        }
    }

    // ------------------------------------------------------------------
    // d_: the theme

    @Test
    public void d_theDarkThemeMixesTheCellColorsAndTheLightThemeKeepsTheLegacyGrays() throws Exception {
        Shown shown = showACaseItem();
        MetadataContentViewer viewer = shown.viewer();
        IThemeEngine engine = ui(() -> window.getContext().get(IThemeEngine.class));
        assumeTrue("no theme engine in the workbench under test", engine != null);
        ITheme before = ui(engine::getActiveTheme);
        assumeTrue("no active theme to put back", before != null);
        boolean restored = false;
        try {
            ui(() -> {
                engine.setTheme(ThemeManager.DARK_THEME_ID, false);
                return null;
            });
            ViewerInput dark = waitShownAgain(shown.part(), shown.stamp());
            RGB background = ui(() -> viewer.table(MetadataRows.BASIC).getBackground().getRGB());
            RGB foreground = ui(() -> viewer.table(MetadataRows.BASIC).getForeground().getRGB());
            assertTrue("the table is dark under the dark theme: " + background, MetadataCells.isDark(background));
            Palette palette = MetadataCells.palette(background, foreground);
            assertEquals(MetadataCells.mix(background, MetadataCells.GRAY, 0.7), palette.name());
            assertEquals(MetadataCells.mix(background, MetadataCells.GRAY, 0.9), palette.value());
            assertEquals(MetadataCells.mix(background, MetadataCells.GRAY, 0.5), palette.header());
            assertEquals(MetadataCells.mix(background, foreground, 0.5), palette.border());
            assertCellColors(viewer, palette);

            ui(() -> {
                engine.setTheme(before, false);
                return null;
            });
            restored = true;
            waitShownAgain(shown.part(), dark.stamp());
            RGB lightBackground = ui(() -> viewer.table(MetadataRows.BASIC).getBackground().getRGB());
            if (!MetadataCells.isDark(lightBackground)) {
                Palette light = MetadataCells.palette(lightBackground,
                        ui(() -> viewer.table(MetadataRows.BASIC).getForeground().getRGB()));
                assertEquals(MetadataCells.LIGHT_CELL, light.name());
                assertEquals(MetadataCells.LIGHT_HEADER, light.header());
                assertCellColors(viewer, light);
            }
            LOGGER.info("T131 theme: dark cells {} / {} on {}", palette.name(), palette.value(), background); //$NON-NLS-1$
        } finally {
            if (!restored) {
                ui(() -> {
                    engine.setTheme(before, false);
                    return null;
                });
            }
        }
    }

    /** The printed basic table has the name and value colors of the palette in its first row. */
    private static void assertCellColors(MetadataContentViewer viewer, Palette palette) {
        ImageData printed = ui(() -> {
            viewer.selectTab(MetadataRows.BASIC);
            Table table = viewer.table(MetadataRows.BASIC);
            table.deselectAll();
            return print(table);
        });
        assumeTrue("Control.print is not supported here", printed != null);
        Rectangle first = ui(() -> viewer.table(MetadataRows.BASIC).getItem(0).getBounds(0));
        Rectangle value = ui(() -> viewer.table(MetadataRows.BASIC).getItem(0).getBounds(1));
        // a pixel of the padding at the end of each cell, clear of text and borders
        int y = first.y + first.height / 2;
        assertEquals("name cell", palette.name(), pixel(printed, first.x + first.width - 3, y));
        assertEquals("value cell", palette.value(), pixel(printed, value.x + value.width - 3, y));
    }

    private static RGB pixel(ImageData data, int x, int y) {
        return data.palette.getRGB(data.getPixel(x, y));
    }

    /**
     * The table as it draws itself, through {@code Control.print} (the owner
     * draw of the cells runs for it; it works with the desktop locked, where a
     * window gets no paint), or {@code null} when the platform cannot print it.
     * UI thread.
     */
    private static ImageData print(Table table) {
        Rectangle size = table.getBounds();
        Image image = new Image(table.getDisplay(), Math.max(1, size.width), Math.max(1, size.height));
        try {
            GC gc = new GC(image);
            try {
                if (!table.print(gc)) {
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

    // ------------------------------------------------------------------
    // e_: emoji as images

    @Test
    public void e_anEmojiOfANameIsDrawnAsItsLegacyImage() {
        requireCase();
        Item item = item(950020, "t131 " + GRINNING + " emoji", MediaType.TEXT_PLAIN); //$NON-NLS-1$ //$NON-NLS-2$
        try (Probe probe = new Probe("T131 emoji")) { //$NON-NLS-1$
            probe.show(item, Set.of());
            MetadataContentViewer viewer = probe.viewer;
            int drawnBefore = ui(() -> viewer.resources().emojiDrawn());
            MetadataCells.Cell name = ui(() -> {
                viewer.selectTab(MetadataRows.BASIC);
                return viewer.cell(MetadataRows.BASIC, 0, Column.VALUE);
            });
            assertEquals("the name row", item.getName(), name.itemText());
            assertEquals(1, name.emoji().size());
            assertEquals("1f600", name.emoji().get(0).key()); //$NON-NLS-1$
            ImageData printed = ui(() -> print(viewer.table(MetadataRows.BASIC)));
            assumeTrue("Control.print is not supported here", printed != null);
            assertTrue("the emoji of the name was drawn as an image",
                    ui(() -> viewer.resources().emojiDrawn() > drawnBefore && viewer.resources().emojiImages() > 0));
        }
    }

    // ------------------------------------------------------------------
    // f_: a big item without holding the UI thread

    @Test
    public void f_anItemWithThousandsOfValuesAndAHugeOneLoadsWithoutHoldingTheUiThread() throws Exception {
        requireCase();
        Item item = item(950030, "t131 big", MediaType.TEXT_PLAIN); //$NON-NLS-1$
        Metadata metadata = item.getMetadata();
        for (int i = 0; i < 5_000; i++) {
            metadata.set(String.format("t131:%05d", i), "value " + i + " report " + GRINNING); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        String huge = ("huge value " + "w".repeat(89)).repeat(20_000); //$NON-NLS-1$ //$NON-NLS-2$
        metadata.set("t131:huge", huge); //$NON-NLS-1$
        try (Probe probe = new Probe("T131 big"); //$NON-NLS-1$
                UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
            probe.show(item, Set.of("report")); //$NON-NLS-1$
            MetadataContentViewer viewer = probe.viewer;
            List<Row> rows = ui(() -> viewer.rows(MetadataRows.METADATA));
            assertEquals(5_001, rows.size());
            int hugeRow = indexOf(rows, "t131:huge"); //$NON-NLS-1$
            ui(() -> {
                viewer.selectTab(MetadataRows.METADATA);
                return null;
            });
            long start = System.nanoTime();
            select(viewer.table(MetadataRows.METADATA), hugeRow);
            long detailMs = (System.nanoTime() - start) / 1_000_000;
            String shownText = ui(() -> viewer.detail().getText());
            assertEquals("the detail panel shows the start of the value", MetadataContentViewer.DETAIL_LIMIT + 1,
                    shownText.length());
            assertTrue(shownText.endsWith("…")); //$NON-NLS-1$
            ui(() -> {
                Table table = viewer.table(MetadataRows.METADATA);
                table.setTopIndex(table.getItemCount() - 1);
                table.update();
                table.setTopIndex(0);
                table.update();
                ctrl(table, 'c');
                return null;
            });
            assertEquals("Ctrl+C copies the whole value", rows.get(hugeRow).name() + "\t" + huge, clipboardText()); //$NON-NLS-1$
            hold.close();
            LOGGER.info("T131 big item: {} rows, a value of {} characters, {} ms of UI thread at most, {} ms to show " //$NON-NLS-1$
                    + "the long value in the detail panel", rows.size(), huge.length(), hold.longestMs(), detailMs);
            assertTrue("the UI thread was held " + hold.longestMs() + " ms (detail panel " + detailMs + " ms)",
                    hold.longestMs() < MAX_HOLD_MS);
        }
    }

    // ------------------------------------------------------------------
    // g_: highlight and previous/next on the visible tab, after a search

    @Test
    public void g_afterASearchPreviousAndNextMoveAmongTheHitsOfTheVisibleTabWithoutWrapping() throws Exception {
        requireCase();
        ItemId jpeg = jpegFile();
        assumeTrue("the case has no file of extension jpg", jpeg != null);
        showPart(RESULTS_PART_ID);
        // the highlight terms are the terms of the content field of the query
        // (QueryBuilder.getQueryStrings, as the legacy UI): "jpg"
        SWTBotTable results = SearchBarDriver.runSearch(bot, "content:jpg OR ext:jpg", SEARCH_TIMEOUT_MS); //$NON-NLS-1$
        assumeTrue("the search found nothing", results.rowCount() > 0);
        try {
            showPart(METADATA_PART_ID);
            MetadataViewerPart part = part(METADATA_PART_ID, MetadataViewerPart.class);
            select(jpeg);
            MetadataContentViewer viewer = waitViewer(part, jpeg);
            Set<String> terms = ui(() -> part.multiViewer().shownInput().highlightTerms());
            assertTrue("the term of the search is a highlight term: " + terms, terms.contains("jpg")); //$NON-NLS-1$
            ui(() -> {
                viewer.selectTab(MetadataRows.BASIC);
                return null;
            });
            List<Hit> hits = ui(() -> viewer.hitsOf(MetadataRows.BASIC));
            assertTrue("the extension is a hit of the basic tab at least twice (name, extension): " + hits,
                    hits.size() >= 2);
            assertEquals("the first hit is the current one", 0, (int) ui(() -> viewer.currentHit(MetadataRows.BASIC)));
            String next = part.widgetId(AbstractViewerPart.NEXT_HIT);
            String prev = part.widgetId(AbstractViewerPart.PREV_HIT);
            assertTrue("previous/next with the terms of the search", bot.toolbarButtonWithId(next).isEnabled());
            for (int i = 1; i < hits.size(); i++) {
                bot.toolbarButtonWithId(next).click();
                int index = i;
                assertEquals(i, (int) ui(() -> viewer.currentHit(MetadataRows.BASIC)));
                assertEquals("the row of the hit is selected", hits.get(i).row(),
                        (int) ui(() -> viewer.table(MetadataRows.BASIC).getSelectionIndex()));
                String value = ui(() -> viewer.rows(MetadataRows.BASIC).get(hits.get(index).row()).value());
                String detail = ui(() -> viewer.detail().getText());
                assertTrue("the detail panel shows the value of the row", value.startsWith(
                        detail.endsWith("…") ? detail.substring(0, detail.length() - 1) : detail)); //$NON-NLS-1$
            }
            // no wrap at the end, nor at the start
            bot.toolbarButtonWithId(next).click();
            assertEquals(hits.size() - 1, (int) ui(() -> viewer.currentHit(MetadataRows.BASIC)));
            for (int i = hits.size() - 2; i >= 0; i--) {
                bot.toolbarButtonWithId(prev).click();
            }
            assertEquals(0, (int) ui(() -> viewer.currentHit(MetadataRows.BASIC)));
            bot.toolbarButtonWithId(prev).click();
            assertEquals(0, (int) ui(() -> viewer.currentHit(MetadataRows.BASIC)));

            // the other tabs keep their own current hit
            int advanced = ui(() -> viewer.currentHit(MetadataRows.ADVANCED));
            bot.toolbarRadioButtonWithId(MetadataContentViewer.tabId(MetadataRows.ADVANCED)).click();
            bot.toolbarButtonWithId(next).click();
            List<Hit> advancedHits = ui(() -> viewer.hitsOf(MetadataRows.ADVANCED));
            assertEquals(advancedHits.size() > 1 ? 1 : advanced, (int) ui(() -> viewer.currentHit(MetadataRows.ADVANCED)));
            assertEquals("the basic tab keeps its hit", 0, (int) ui(() -> viewer.currentHit(MetadataRows.BASIC)));
            LOGGER.info("T131 hits of 'jpg': {} in the basic tab, {} in the advanced tab", hits.size(), //$NON-NLS-1$
                    advancedHits.size());
        } finally {
            // the listing of the whole case again, for the classes that come next
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS); //$NON-NLS-1$
        }
    }

    // ------------------------------------------------------------------
    // helpers: the case

    /** A file of the case shown in the Metadata part, as the result of a selection. */
    private record Shown(MetadataViewerPart part, MetadataContentViewer viewer, ItemId id, IItem item, long stamp,
            long longestHoldMs) {
    }

    private Shown showACaseItem() throws Exception {
        requireCase();
        ItemId id = itemWithMetadata();
        assumeTrue("the case has no file with metadata", id != null);
        showPart(METADATA_PART_ID);
        MetadataViewerPart part = part(METADATA_PART_ID, MetadataViewerPart.class);
        MetadataContentViewer viewer;
        long longest;
        try (UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
            select(id);
            viewer = waitViewer(part, id);
            hold.close();
            longest = hold.longestMs();
        }
        IItem item = service(ItemAccessService.class).resolve(id);
        long stamp = ui(() -> part.multiViewer().shownInput().stamp());
        return new Shown(part, viewer, id, item, stamp, longest);
    }

    /** A JPEG of the case with at least 5 metadata values, else any file with metadata. */
    private static ItemId itemWithMetadata() throws IOException {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        for (String type : List.of("jpeg", "pdf", "plain")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            MultiSearchResult result = new IPEDSearcher(session.getSource(),
                    new TermQuery(new Term(IndexItem.CONTENTTYPE, type))).multiSearch();
            for (int i = 0; i < result.getLength() && i < 200; i++) {
                IItemId engineId = result.getItem(i);
                ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
                IItem item = access.resolve(id);
                if (item != null && !item.isDir() && item.getMetadata().names().length >= 5) {
                    return id;
                }
            }
        }
        return null;
    }

    /** A file of the case whose extension is {@code jpg}. */
    private static ItemId jpegFile() throws IOException {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        MultiSearchResult result = new IPEDSearcher(session.getSource(),
                new TermQuery(new Term(IndexItem.CONTENTTYPE, "jpeg"))).multiSearch(); //$NON-NLS-1$
        for (int i = 0; i < result.getLength() && i < 500; i++) {
            IItemId engineId = result.getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item != null && "jpg".equalsIgnoreCase(item.getExt()) //$NON-NLS-1$
                    && item.getName().toLowerCase().endsWith(".jpg")) { //$NON-NLS-1$
                return id;
            }
        }
        return null;
    }

    /** Waits until the Metadata part shows the metadata viewer with {@code id} ({@code null}: any item). */
    private MetadataContentViewer waitViewer(MetadataViewerPart part, ItemId id) {
        AtomicReference<MetadataContentViewer> found = new AtomicReference<>();
        waitFor("the Metadata part did not show " + id, () -> ui(() -> {
            ViewerInput shown = part.multiViewer().shownInput();
            ContentViewer current = part.multiViewer().currentViewer();
            if (shown != null && shown.item() != null && (id == null || id.equals(shown.itemId()))
                    && coordinator.isCurrent(shown) && current instanceof MetadataContentViewer metadata
                    && !metadata.rows(MetadataRows.BASIC).isEmpty()) {
                found.set(metadata);
                return true;
            }
            return false;
        }));
        return found.get();
    }

    /** Waits until the part shows its item again under a stamp newer than {@code stamp} (theme change, VW-30). */
    private ViewerInput waitShownAgain(MetadataViewerPart part, long stamp) {
        AtomicReference<ViewerInput> found = new AtomicReference<>();
        waitFor("the Metadata part did not show its item again after the theme change", () -> ui(() -> {
            ViewerInput shown = part.multiViewer().shownInput();
            if (shown != null && shown.stamp() > stamp && coordinator.isCurrent(shown)
                    && part.multiViewer().currentViewer() instanceof MetadataContentViewer) {
                found.set(shown);
                return true;
            }
            return false;
        }));
        return found.get();
    }

    private void requireCase() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        if (window == null) {
            window = findMainWindow();
            assertNotNull("main window model not found", window);
            coordinator = ui(() -> ViewerLoadCoordinator.forWindow(window));
        }
    }

    private static int indexOf(List<Row> rows, String field) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).field().equals(field)) {
                return i;
            }
        }
        throw new AssertionError("no row " + field + " in " + rows.size() + " rows");
    }

    /** A synthetic item of the probes. */
    private static Item item(int id, String name, MediaType type) {
        Item item = new Item();
        item.setId(id);
        item.setName(name);
        item.setLength(1024L);
        item.setMediaType(type);
        item.setModificationDate(new Date(1_650_000_000_000L));
        item.setPath("/t131/" + name); //$NON-NLS-1$
        return item;
    }

    // ------------------------------------------------------------------
    // the probe multi-viewer

    /**
     * The metadata viewer in a multi-viewer of its own, in a shell of the test,
     * for items that are not of the case. Its host gives the services of the
     * main window (the window coordinator among them, whose "fix viewer" it
     * reads).
     */
    private final class Probe implements AutoCloseable {

        final MetadataContentViewer viewer = new MetadataContentViewer();
        final Shell shell;
        private final SwtMultiViewer viewers;
        private final AtomicLong current = new AtomicLong(-1);
        private final List<Long> shown = new CopyOnWriteArrayList<>();

        Probe(String title) {
            Shell[] made = new Shell[1];
            SwtMultiViewer[] multi = new SwtMultiViewer[1];
            ui(() -> {
                Display display = Display.getDefault();
                made[0] = new Shell(display, SWT.SHELL_TRIM);
                made[0].setText(title);
                made[0].setLayout(new FillLayout());
                made[0].setSize(900, 600);
                made[0].setLocation(60, 60);
                multi[0] = new SwtMultiViewer(made[0], new WindowHost(display), new SwtMultiViewer.Owner() {
                    @Override
                    public boolean isCurrent(ViewerInput input) {
                        return input.stamp() == current.get();
                    }

                    @Override
                    public void shown(ViewerInput input, ContentViewer contentViewer) {
                        if (contentViewer == viewer) {
                            shown.add(input.stamp());
                        }
                    }
                }, SwtMultiViewer.ContentRole.ITEM);
                multi[0].addViewer(viewer);
                made[0].open();
                return null;
            });
            shell = made[0];
            viewers = multi[0];
        }

        /** Loads {@code item} with {@code terms} and waits until the viewer shows it. */
        void show(IItem item, Set<String> terms) {
            long stamp = PROBE_STAMPS.incrementAndGet();
            ViewerInput input = new ViewerInput(stamp, null, item, item, null, item.getMediaType().toString(),
                    item.getMediaType().toString(), terms, null, null, null, item.getName());
            ui(() -> {
                current.set(stamp);
                viewers.load(input);
                return null;
            });
            waitFor("the probe viewer shows " + item.getName(), () -> shown.contains(stamp));
        }

        @Override
        public void close() {
            ui(() -> {
                viewers.dispose();
                if (!shell.isDisposed()) {
                    shell.dispose();
                }
                return null;
            });
        }
    }

    /** Host of the probe multi-viewer: the display and the services of the main window. */
    private final class WindowHost implements ViewerHost {

        private final Display display;

        WindowHost(Display display) {
            this.display = display;
        }

        @Override
        public Display getDisplay() {
            return display;
        }

        @Override
        public <T> T getService(Class<T> type) {
            return window.getContext().get(type);
        }

        @Override
        public void chromeChanged(ContentViewer contentViewer) {
            // no chrome
        }
    }

    // ------------------------------------------------------------------
    // helpers: workbench and widgets

    /** Selects {@code row} of {@code table} as a click would (the selection event). */
    private static void select(Table table, int row) {
        ui(() -> {
            table.setSelection(row);
            table.notifyListeners(SWT.Selection, new Event());
            return null;
        });
    }

    /** Ctrl+{@code letter} on {@code control}. UI thread. */
    private static void ctrl(Control control, char letter) {
        Event event = new Event();
        event.keyCode = letter;
        event.character = (char) (letter & 0x1f);
        event.stateMask = SWT.MOD1;
        control.notifyListeners(SWT.KeyDown, event);
    }

    private static String clipboardText() {
        return ui(() -> {
            Clipboard clipboard = new Clipboard(Display.getDefault());
            try {
                return (String) clipboard.getContents(TextTransfer.getInstance());
            } finally {
                clipboard.dispose();
            }
        });
    }

    /** The {@link Browser} widgets under {@code control}. UI thread. */
    private static int browsers(Control control) {
        int count = control instanceof Browser ? 1 : 0;
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                count += browsers(child);
            }
        }
        return count;
    }

    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = new SelectionContext(item, List.of(item), RESULTS_PART_ID);
            window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("part " + partId + " was not created as " + type.getSimpleName(), () -> {
            object.set(ui(() -> {
                MPart found = partService().findPart(partId);
                return found == null ? null : found.getObject();
            }));
            return type.isInstance(object.get());
        });
        return type.cast(object.get());
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return UIThreadRunnable.syncExec((Result<MWindow>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) { //$NON-NLS-1$
                    return w;
                }
            }
            return null;
        });
    }

    private void waitFor(String failure, Supplier<Boolean> condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.get();
            }

            @Override
            public String getFailureMessage() {
                return failure;
            }
        }, LOAD_TIMEOUT_MS);
    }

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(MetadataViewerTest.class).getBundleContext();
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
