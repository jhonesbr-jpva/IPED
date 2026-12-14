package iped.rcp.viewers.meta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.tika.mime.MediaType;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.viewers.ILazyContentProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.custom.StackLayout;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.properties.MediaTypes;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.meta.MetadataCellPainter.Cell;
import iped.rcp.viewers.meta.MetadataCellPainter.Column;
import iped.rcp.viewers.meta.MetadataCellPainter.Emoji;
import iped.rcp.viewers.meta.MetadataCellPainter.Palette;
import iped.rcp.viewers.meta.MetadataRows.Page;
import iped.rcp.viewers.meta.MetadataRows.Row;
import iped.rcp.viewers.meta.MetadataRows.Tab;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * The item metadata viewer in SWT/JFace (task T131, inventory VW-32, MD-04 and
 * VW-25; FR-011/FR-031; decision DS-10 (b) of the user, 2026-12-08): the
 * legacy {@code MetadataViewer} — a JavaFX {@code TabPane} of three
 * {@code HtmlViewer}s with an HTML table each — as one JFace
 * {@link TableViewer} per tab ({@code SWT.VIRTUAL}, columns name of 170 pixels,
 * as the legacy {@code td.s1}, and value), in a {@link StackLayout}:
 * <ul>
 * <li>the tabs are the radio items of a vertical {@link ToolBar} on the
 * <b>right</b>, as the {@code Side.RIGHT} of the legacy tab pane
 * ({@code MetadataViewer.java:88}), with the texts across (divergence DV-107);
 * the title of the tab is drawn above its table (the legacy
 * {@code <th colspan=2>}; the header of an SWT table does not join
 * columns);</li>
 * <li>the rows are those of the legacy {@code generatePreview}
 * ({@link MetadataRows}), drawn by the {@link MetadataCellPainter} — the
 * summary of a collapsed value, the hits of the highlight terms, the emoji as
 * images, the legacy colors under the theme; the text of each table item is the
 * whole name or value;</li>
 * <li>a detail panel (a read-only {@link StyledText} that wraps) under the
 * table shows the whole value of the selected row with its hits (the cells
 * keep one line, and a collapsed value no longer opens in place: DV-107), up to
 * {@value #DETAIL_LIMIT} characters;</li>
 * <li>a metadata entry selects the metadata tab, unless the viewer is fixed
 * ({@code MetadataViewer.java:185-187}; the "fix viewer" of the window
 * coordinator, shared by every viewer part);</li>
 * <li>previous/next act on the hits of the visible tab, without wrapping
 * around ({@code MetadataViewer.java:402-406}), and reveal and select the row of
 * the hit, which the detail panel then shows; after a load the first hit of each
 * tab is the current one, its row selected and revealed, as the legacy page
 * scrolled to its first hit;</li>
 * <li>Ctrl+C on a table copies the selected rows (name and value separated by a
 * tab, CRLF between rows); in the detail panel, the selected part of the value
 * (divergence DV-108).</li>
 * </ul>
 * No web content: the viewer works without WebView2/WebKitGTK. The rows, the
 * hits and the emoji runs are made in {@link #prepare} (a Job); {@link #show}
 * only installs them.
 */
public final class MetadataContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataContentViewer.class);

    /** SWTBot widget id key. */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    /** Prefix of the SWTBot ids of the widgets of this viewer. */
    public static final String ID_PREFIX = "iped.rcp.viewers.metadata."; //$NON-NLS-1$
    /** SWTBot id of the tool bar of the tabs. */
    public static final String TABS_ID = ID_PREFIX + "tabs"; //$NON-NLS-1$
    /** SWTBot id of the detail panel. */
    public static final String DETAIL_ID = ID_PREFIX + "detail"; //$NON-NLS-1$

    private static final List<String> TAB_NAMES = List.of("basic", "advanced", "metadata"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    /** Width of the name column (legacy {@code td.s1 {width:170px}}). */
    public static final int NAME_WIDTH = 170;

    /** Characters of a value the detail panel shows (a longer value ends with an ellipsis there; the copy has it whole). */
    public static final int DETAIL_LIMIT = 100_000;

    /** Padding of the title, as the legacy {@code th {padding: 3px}}. */
    private static final int TITLE_PADDING = 3;

    private ViewerHost host;
    private Composite root;
    private Composite stack;
    private final StackLayout stackLayout = new StackLayout();
    private final Composite[] pages = new Composite[MetadataRows.TAB_COUNT];
    private final Canvas[] titles = new Canvas[MetadataRows.TAB_COUNT];
    private final TableViewer[] tables = new TableViewer[MetadataRows.TAB_COUNT];
    private final ToolItem[] tabItems = new ToolItem[MetadataRows.TAB_COUNT];
    private ToolBar tabBar;
    private StyledText detail;
    private MetadataCellPainter.Resources resources;

    /** The visible tab; the legacy tab pane started on the first one and kept its choice from item to item. */
    private int activeTab = MetadataRows.BASIC;

    /** What the last {@link #prepare} made, for the {@link #show} of the same input. */
    private volatile Model prepared;
    /** What is shown. UI thread. */
    private Model shown;
    private final Navigator navigator = new Navigator();

    /** SWTBot id of the radio item of tab {@code tab}. */
    public static String tabId(int tab) {
        return ID_PREFIX + "tab." + TAB_NAMES.get(tab); //$NON-NLS-1$
    }

    /** SWTBot id of the table of tab {@code tab}. */
    public static String tableId(int tab) {
        return ID_PREFIX + "table." + TAB_NAMES.get(tab); //$NON-NLS-1$
    }

    /** SWTBot id of the title of tab {@code tab}. */
    public static String titleId(int tab) {
        return ID_PREFIX + "title." + TAB_NAMES.get(tab); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // model

    /**
     * One hit of a tab.
     *
     * @param row    the row
     * @param column the cell of the row
     * @param start  first character of the hit in the name or in the whole value
     * @param end    character after it
     */
    public record Hit(int row, Column column, int start, int end) {
    }

    /** The content of one tab: the rows, the emoji of the texts drawn and the hits. */
    static final class TabModel {
        final Tab tab;
        final List<List<Emoji.Run>> nameRuns;
        final List<List<Emoji.Run>> shownRuns;
        final List<Hit> hits;
        /** Index of the first hit of each row, and the number of hits at the end. */
        final int[] firstHit;
        /** The current hit, -1 when there is none. UI thread. */
        int current;

        TabModel(Tab tab, List<List<Emoji.Run>> nameRuns, List<List<Emoji.Run>> shownRuns, List<Hit> hits) {
            this.tab = tab;
            this.nameRuns = nameRuns;
            this.shownRuns = shownRuns;
            this.hits = hits;
            firstHit = new int[tab.rows().size() + 1];
            int hit = 0;
            for (int row = 0; row <= tab.rows().size(); row++) {
                while (hit < hits.size() && hits.get(hit).row() < row) {
                    hit++;
                }
                firstHit[row] = hit;
            }
            current = hits.isEmpty() ? -1 : 0;
        }
    }

    /** The content of one input. */
    static final class Model {
        final long stamp;
        final Page page;
        final TabModel[] tabs;
        final boolean metadataEntry;

        Model(long stamp, Page page, TabModel[] tabs, boolean metadataEntry) {
            this.stamp = stamp;
            this.page = page;
            this.tabs = tabs;
            this.metadataEntry = metadataEntry;
        }
    }

    // ------------------------------------------------------------------
    // ContentViewer

    @Override
    public String id() {
        return "metadata"; //$NON-NLS-1$
    }

    /** Every type (legacy {@code MetadataViewer.isSupportedType}). */
    @Override
    public boolean supports(String mediaType) {
        return true;
    }

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        this.host = viewerHost;
        resources = new MetadataCellPainter.Resources(parent.getDisplay());
        root = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(2, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.horizontalSpacing = 2;
        root.setLayout(layout);

        SashForm sash = new SashForm(root, SWT.VERTICAL);
        sash.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        stack = new Composite(sash, SWT.NONE);
        stack.setLayout(stackLayout);
        for (int tab = 0; tab < MetadataRows.TAB_COUNT; tab++) {
            createPage(tab);
        }
        detail = new StyledText(sash, SWT.READ_ONLY | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL | SWT.BORDER);
        detail.setData(SWTBOT_KEY, DETAIL_ID);
        sash.setWeights(3, 1);

        // the tabs on the right, as the legacy Side.RIGHT
        tabBar = new ToolBar(root, SWT.VERTICAL | SWT.FLAT | SWT.RIGHT);
        tabBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));
        tabBar.setData(SWTBOT_KEY, TABS_ID);
        for (int tab = 0; tab < MetadataRows.TAB_COUNT; tab++) {
            int index = tab;
            ToolItem item = new ToolItem(tabBar, SWT.RADIO);
            item.setText(MetadataRows.text(MetadataRows.TITLE_KEYS.get(tab)));
            item.setData(SWTBOT_KEY, tabId(tab));
            item.addListener(SWT.Selection, event -> {
                if (item.getSelection()) {
                    showTab(index);
                }
            });
            tabItems[tab] = item;
        }
        showTab(activeTab);
        return root;
    }

    private void createPage(int tab) {
        Composite page = new Composite(stack, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        page.setLayout(layout);
        pages[tab] = page;

        Canvas title = new Canvas(page, SWT.NONE);
        title.setData(SWTBOT_KEY, titleId(tab));
        GridData titleData = new GridData(SWT.FILL, SWT.TOP, true, false);
        title.setLayoutData(titleData);
        titles[tab] = title;

        TableViewer viewer = new TableViewer(page,
                SWT.MULTI | SWT.FULL_SELECTION | SWT.VIRTUAL | SWT.V_SCROLL | SWT.H_SCROLL);
        Table table = viewer.getTable();
        table.setData(SWTBOT_KEY, tableId(tab));
        table.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        // the legacy table had no column header: its one title row is drawn above
        table.setHeaderVisible(false);
        table.setLinesVisible(false);
        viewer.setUseHashlookup(false);
        viewer.setContentProvider(new LazyRows(viewer));
        TableViewerColumn name = new TableViewerColumn(viewer, SWT.LEFT);
        name.getColumn().setWidth(NAME_WIDTH);
        name.setLabelProvider(new MetadataCellPainter(Column.NAME, row -> cellOf(tab, row, Column.NAME), resources));
        TableViewerColumn value = new TableViewerColumn(viewer, SWT.LEFT);
        value.getColumn().setWidth(400);
        value.setLabelProvider(new MetadataCellPainter(Column.VALUE, row -> cellOf(tab, row, Column.VALUE), resources));
        viewer.setItemCount(0);
        tables[tab] = viewer;

        table.addListener(SWT.Resize, event -> fitValueColumn(table));
        table.addListener(SWT.Selection, event -> {
            if (tab == activeTab) {
                updateDetail();
            }
        });
        table.addListener(SWT.KeyDown, event -> {
            if ((event.keyCode == 'c' || event.keyCode == 'C') && (event.stateMask & SWT.MODIFIER_MASK) == SWT.MOD1) {
                event.doit = false;
                copyRows(tab);
            }
        });

        titleData.heightHint = titleHeight(table);
        title.addListener(SWT.Paint, event -> paintTitle(tab, event));
    }

    /** The value column takes the rest of the width (the legacy {@code td.s2}). */
    private static void fitValueColumn(Table table) {
        Rectangle area = table.getClientArea();
        int width = Math.max(50, area.width - table.getColumn(0).getWidth());
        if (table.getColumn(1).getWidth() != width) {
            table.getColumn(1).setWidth(width);
        }
    }

    private static int titleHeight(Table table) {
        GC gc = new GC(table);
        try {
            gc.setFont(table.getFont());
            return gc.getFontMetrics().getHeight() + 2 * TITLE_PADDING + 2;
        } finally {
            gc.dispose();
        }
    }

    /** The title row of the legacy table: its color, its borders and the title. */
    private void paintTitle(int tab, Event event) {
        Model model = shown;
        Canvas title = titles[tab];
        Table table = tables[tab].getTable();
        Rectangle area = title.getClientArea();
        Palette palette = MetadataCellPainter.palette(table.getBackground().getRGB(), table.getForeground().getRGB());
        GC gc = event.gc;
        gc.setBackground(new Color(palette.header()));
        gc.fillRectangle(area);
        gc.setForeground(new Color(palette.border()));
        gc.drawRectangle(area.x, area.y, area.width - 1, area.height - 1);
        String text = model == null ? "" : model.page.tab(tab).title(); //$NON-NLS-1$
        Font font = table.getFont();
        gc.setFont(font);
        gc.setForeground(table.getForeground());
        int textHeight = gc.getFontMetrics().getHeight();
        gc.drawText(text, area.x + TITLE_PADDING + 1, area.y + Math.max(0, (area.height - textHeight) / 2), true);
    }

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        prepared = null;
        IItem item = input.item();
        if (item == null) {
            return;
        }
        Page page = new MetadataRows().page(item);
        if (!page.complete()) {
            // the legacy page threw out of its JavaFX task, leaving the tab empty
            LOGGER.warn("The metadata of '{}' could not be shown: {}", input.name(), page.failure().toString());
        }
        List<String> terms = HtmlContentViewer.legacyTermOrder(input.highlightTerms());
        TabModel[] tabs = new TabModel[MetadataRows.TAB_COUNT];
        for (int tab = 0; tab < MetadataRows.TAB_COUNT; tab++) {
            if (monitor.isCanceled()) {
                return;
            }
            tabs[tab] = tabModel(page.tab(tab), terms);
        }
        prepared = new Model(input.stamp(), page, tabs, isMetadataEntry(input.mediaType()));
    }

    /** The emoji runs of the texts drawn and the hits of {@code terms}, rows in order, the name before the value. */
    static TabModel tabModel(Tab tab, List<String> terms) {
        List<Row> rows = tab.rows();
        List<String> texts = new ArrayList<>(rows.size() * 2);
        for (Row row : rows) {
            texts.add(row.name());
            texts.add(row.collapsed() ? row.summary() : row.value());
        }
        List<List<Emoji.Run>> runs = Emoji.runs(texts);
        List<List<Emoji.Run>> nameRuns = new ArrayList<>(rows.size());
        List<List<Emoji.Run>> shownRuns = new ArrayList<>(rows.size());
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            nameRuns.add(runs.get(2 * i));
            shownRuns.add(runs.get(2 * i + 1));
            Row row = rows.get(i);
            for (int[] hit : MetadataCellPainter.findHits(row.name(), terms)) {
                hits.add(new Hit(i, Column.NAME, hit[0], hit[1]));
            }
            for (int[] hit : MetadataCellPainter.findHits(row.value(), terms)) {
                hits.add(new Hit(i, Column.VALUE, hit[0], hit[1]));
            }
        }
        return new TabModel(tab, nameRuns, shownRuns, hits);
    }

    /** Legacy {@code MetadataViewer.isMetadataEntry}: the type or one of its parent types is a metadata entry. */
    private static boolean isMetadataEntry(String type) {
        try {
            return MediaTypes.isMetadataEntryType(MediaType.parse(type));
        } catch (RuntimeException e) {
            return false; // no type registry
        }
    }

    @Override
    public void show(ViewerInput input) {
        Model model = prepared;
        prepared = null;
        if (model == null || model.stamp != input.stamp()) {
            clear();
            return;
        }
        shown = model;
        for (int tab = 0; tab < MetadataRows.TAB_COUNT; tab++) {
            install(tab, model.tabs[tab]);
        }
        // legacy: a metadata entry shows the metadata tab, unless the viewer is fixed
        if (model.page.complete() && model.metadataEntry && !isFixed()) {
            selectTab(MetadataRows.METADATA);
        }
        updateDetail();
    }

    private void install(int tab, TabModel model) {
        TableViewer viewer = tables[tab];
        Table table = viewer.getTable();
        table.deselectAll();
        viewer.setInput(model);
        viewer.setItemCount(model.tab.rows().size());
        table.clearAll();
        Canvas title = titles[tab];
        boolean hasTable = model.tab.hasTable();
        ((GridData) title.getLayoutData()).exclude = !hasTable;
        title.setVisible(hasTable);
        title.redraw();
        pages[tab].layout(true, true);
        fitValueColumn(table);
        if (model.current >= 0) {
            // the legacy page scrolled to its first hit, which was the current one
            table.setSelection(model.hits.get(model.current).row());
        } else if (table.getItemCount() > 0) {
            table.setTopIndex(0);
        }
    }

    @Override
    public void clear() {
        prepared = null;
        shown = null;
        for (int tab = 0; tab < MetadataRows.TAB_COUNT; tab++) {
            TableViewer viewer = tables[tab];
            if (viewer == null || viewer.getTable().isDisposed()) {
                continue;
            }
            viewer.getTable().deselectAll();
            viewer.setInput(null);
            viewer.setItemCount(0);
            Canvas title = titles[tab];
            ((GridData) title.getLayoutData()).exclude = true;
            title.setVisible(false);
            pages[tab].layout(true, true);
        }
        if (detail != null && !detail.isDisposed()) {
            detail.setText(""); //$NON-NLS-1$
        }
    }

    @Override
    public void dispose() {
        prepared = null;
        shown = null;
        if (resources != null) {
            resources.dispose();
        }
    }

    @Override
    public HitNavigator hits() {
        return navigator;
    }

    // ------------------------------------------------------------------
    // tabs

    /** Shows tab {@code tab}, as a click on its item does. UI thread. */
    public void selectTab(int tab) {
        for (int i = 0; i < tabItems.length; i++) {
            tabItems[i].setSelection(i == tab);
        }
        showTab(tab);
    }

    private void showTab(int tab) {
        activeTab = tab;
        if (stackLayout.topControl != pages[tab]) {
            stackLayout.topControl = pages[tab];
            stack.layout(true, true);
        }
        if (!tabItems[tab].getSelection()) {
            for (int i = 0; i < tabItems.length; i++) {
                tabItems[i].setSelection(i == tab);
            }
        }
        updateDetail();
    }

    private boolean isFixed() {
        ViewerLoadCoordinator coordinator = host == null ? null : host.getService(ViewerLoadCoordinator.class);
        return coordinator != null && coordinator.isViewerFixed();
    }

    // ------------------------------------------------------------------
    // cells, detail, copy

    /** The cell of {@code row} of tab {@code tab}, for the painter. UI thread. */
    Cell cellOf(int tab, int row, Column column) {
        Model model = shown;
        if (model == null) {
            return null;
        }
        TabModel tabModel = model.tabs[tab];
        List<Row> rows = tabModel.tab.rows();
        if (row < 0 || row >= rows.size()) {
            return null;
        }
        Row r = rows.get(row);
        List<int[]> marks = new ArrayList<>();
        for (int i = tabModel.firstHit[row]; i < tabModel.firstHit[row + 1]; i++) {
            Hit hit = tabModel.hits.get(i);
            if (hit.column() == column) {
                marks.add(new int[] { hit.start(), hit.end(), i == tabModel.current ? 1 : 0 });
            }
        }
        if (column == Column.NAME) {
            return new Cell(r.name(), r.name(), null, null, tabModel.nameRuns.get(row), marks);
        }
        if (r.collapsed()) {
            return new Cell(r.value(), r.summary(), r.lengthLabel(), "...", tabModel.shownRuns.get(row), marks); //$NON-NLS-1$
        }
        return new Cell(r.value(), r.value(), null, null, tabModel.shownRuns.get(row), marks);
    }

    /** The whole value of the selected row of the visible tab, with its hits. */
    private void updateDetail() {
        if (detail == null || detail.isDisposed()) {
            return;
        }
        Model model = shown;
        Table table = tables[activeTab].getTable();
        int row = table.getSelectionIndex();
        if (model == null || row < 0 || row >= model.tabs[activeTab].tab.rows().size()) {
            detail.setText(""); //$NON-NLS-1$
            return;
        }
        TabModel tabModel = model.tabs[activeTab];
        String value = tabModel.tab.rows().get(row).value();
        boolean cut = value.length() > DETAIL_LIMIT;
        String text = cut ? value.substring(0, DETAIL_LIMIT) + "…" : value; //$NON-NLS-1$
        detail.setText(text);
        List<StyleRange> ranges = new ArrayList<>();
        for (int i = tabModel.firstHit[row]; i < tabModel.firstHit[row + 1]; i++) {
            Hit hit = tabModel.hits.get(i);
            if (hit.column() != Column.VALUE || hit.start() >= Math.min(value.length(), DETAIL_LIMIT)) {
                continue;
            }
            int end = Math.min(hit.end(), Math.min(value.length(), DETAIL_LIMIT));
            boolean current = i == tabModel.current;
            ranges.add(new StyleRange(hit.start(), end - hit.start(),
                    new Color(current ? MetadataCellPainter.CURRENT_HIT_FOREGROUND : MetadataCellPainter.HIT_FOREGROUND),
                    new Color(current ? MetadataCellPainter.CURRENT_HIT_BACKGROUND
                            : MetadataCellPainter.HIT_BACKGROUND)));
        }
        detail.setStyleRanges(ranges.toArray(new StyleRange[0]));
        Hit current = tabModel.current >= 0 ? tabModel.hits.get(tabModel.current) : null;
        if (current != null && current.row() == row && current.column() == Column.VALUE
                && current.start() < text.length()) {
            detail.setSelection(current.start());
            detail.showSelection();
        } else {
            detail.setTopIndex(0);
        }
    }

    /** Ctrl+C on a table: the selected rows, name and value separated by a tab, CRLF between rows. */
    private void copyRows(int tab) {
        Model model = shown;
        if (model == null) {
            return;
        }
        int[] selected = tables[tab].getTable().getSelectionIndices();
        if (selected.length == 0) {
            return;
        }
        Arrays.sort(selected);
        List<Row> rows = model.tabs[tab].tab.rows();
        StringBuilder text = new StringBuilder();
        for (int index : selected) {
            if (index < 0 || index >= rows.size()) {
                continue;
            }
            if (text.length() > 0) {
                text.append("\r\n"); //$NON-NLS-1$
            }
            Row row = rows.get(index);
            text.append(row.name()).append('\t').append(row.value());
        }
        if (text.length() == 0) {
            return;
        }
        Clipboard clipboard = new Clipboard(root.getDisplay());
        try {
            clipboard.setContents(new Object[] { text.toString() }, new Transfer[] { TextTransfer.getInstance() });
        } catch (SWTError e) {
            // another process holds the system clipboard (SWT already retried)
            LOGGER.warn("Could not put the metadata rows on the clipboard", e);
        } finally {
            clipboard.dispose();
        }
    }

    /** Makes hit {@code index} of tab {@code tab} the current one: its row selected and revealed. UI thread. */
    private void setCurrent(int tab, int index) {
        Model model = shown;
        if (model == null) {
            return;
        }
        TabModel tabModel = model.tabs[tab];
        tabModel.current = index;
        Table table = tables[tab].getTable();
        table.setSelection(tabModel.hits.get(index).row());
        table.redraw();
        if (tab == activeTab) {
            updateDetail();
        }
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) and the part — UI thread

    /** The visible tab. */
    public int activeTab() {
        return activeTab;
    }

    /** The rows shown in tab {@code tab} (none while nothing is shown). */
    public List<Row> rows(int tab) {
        Model model = shown;
        return model == null ? List.of() : model.tabs[tab].tab.rows();
    }

    /** The title drawn above the table of tab {@code tab}, or {@code null} when that tab has no table. */
    public String title(int tab) {
        Model model = shown;
        return model == null || !model.page.tab(tab).hasTable() ? null : model.page.tab(tab).title();
    }

    /** The hits of tab {@code tab}. */
    public List<Hit> hitsOf(int tab) {
        Model model = shown;
        return model == null ? List.of() : List.copyOf(model.tabs[tab].hits);
    }

    /** The current hit of tab {@code tab}, -1 for none. */
    public int currentHit(int tab) {
        Model model = shown;
        return model == null ? -1 : model.tabs[tab].current;
    }

    /** What the painter draws in a cell. */
    public Cell cell(int tab, int row, Column column) {
        return cellOf(tab, row, column);
    }

    /** The table of tab {@code tab}. */
    public Table table(int tab) {
        return tables[tab].getTable();
    }

    /** The title canvas of tab {@code tab}. */
    public Canvas titleCanvas(int tab) {
        return titles[tab];
    }

    /** The radio item of tab {@code tab}. */
    public ToolItem tabItem(int tab) {
        return tabItems[tab];
    }

    /** The tool bar of the tabs. */
    public ToolBar tabBar() {
        return tabBar;
    }

    /** The detail panel. */
    public StyledText detail() {
        return detail;
    }

    /** The fonts and images of the cells. */
    public MetadataCellPainter.Resources resources() {
        return resources;
    }

    // ------------------------------------------------------------------

    /** Previous/next on the hits of the visible tab, without wrapping (legacy {@code getHitsSupported() == 0}). */
    private final class Navigator implements HitNavigator {
        @Override
        public int support() {
            return SUPPORT_QUERY_HITS;
        }

        @Override
        public void next(boolean forward) {
            Model model = shown;
            if (model == null) {
                return;
            }
            TabModel tabModel = model.tabs[activeTab];
            int total = tabModel.hits.size();
            if (total <= 0) {
                return;
            }
            int current = tabModel.current;
            if (forward && current < total - 1) {
                setCurrent(activeTab, current + 1);
            } else if (!forward && current > 0) {
                setCurrent(activeTab, current - 1);
            }
        }
    }

    /** The rows of a table: the elements are the row indices. */
    private static final class LazyRows implements ILazyContentProvider {

        private final TableViewer viewer;

        LazyRows(TableViewer viewer) {
            this.viewer = viewer;
        }

        @Override
        public void updateElement(int index) {
            viewer.replace(Integer.valueOf(index), index);
        }

        @Override
        public void inputChanged(Viewer changed, Object oldInput, Object newInput) {
            // the rows are counted by install
        }
    }
}
