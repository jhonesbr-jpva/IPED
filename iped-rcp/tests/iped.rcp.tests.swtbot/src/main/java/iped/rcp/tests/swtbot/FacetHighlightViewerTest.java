package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.search.Query;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.localization.LocalizedProperties;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.metadata.FacetHighlight;
import iped.rcp.core.search.QueryHighlights;
import iped.rcp.core.search.QueryHighlights.Span;
import iped.rcp.core.search.ResultHighlight;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.viewers.part.HitsViewerPart;
import iped.rcp.viewers.part.TextViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.text.TextDocument;
import iped.utils.LocalizedFormat;

/**
 * T096 (inventory MD-05): filtering by the values of a facet highlights them
 * in the Text and Hits parts, in the running workbench over the case copy.
 *
 * <ul>
 * <li>with an empty query, filtering by the first value of a regex field
 * (e-mail addresses, else URLs) in the metadata panel makes it the highlight
 * term of the result set; selecting an item of the filtered result lists in
 * the Hits part fragments where parts of the value are highlighted, and the
 * Text part shows the same document with highlighted terms;</li>
 * <li>"Clear" removes the facet filter and the highlight (and empties the
 * panel, task T109): the same item has no hit any more and the Hits part reads
 * "No hits";</li>
 * <li>filtering by values of a field that does not store literal values (the
 * categories) adds no highlight term and leaves the highlight query of the
 * search unchanged;</li>
 * <li>the values of a facet of literal values also mark the names of the
 * results table (task T110, the legacy {@code App.getQuery()} of
 * {@code ResultTableModel}): every name the filtered table lists carries the
 * marks of the highlight query of its result set, some name is marked by the
 * facet alone, and after "Clear" the same item has no mark.</li>
 * </ul>
 * The parity of the terms and of the query with the legacy UI over a fixed
 * script of facets (regex, YARA, categories, the cap of 1024 terms) is
 * {@code FacetHighlightParityTest} of the parity harness.
 */
public class FacetHighlightViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FacetHighlightViewerTest.class);

    static final String RESULTS_PART_ID = TextHitsViewerTest.RESULTS_PART_ID;
    static final String RELATED_PART_ID = TextHitsViewerTest.RELATED_PART_ID;
    static final String TEXT_PART_ID = TextHitsViewerTest.TEXT_PART_ID;
    static final String HITS_PART_ID = TextHitsViewerTest.HITS_PART_ID;

    /** The metadata panel and its widgets ({@code MetadataPanelPart}; contract of the tests with the views bundle). */
    static final String FACETS_PART_ID = "iped.rcp.views.part.metadata";
    static final String GROUP_ID = "iped.rcp.views.metadata.group";
    static final String FIELD_ID = "iped.rcp.views.metadata.field";
    static final String UPDATE_ID = "iped.rcp.views.metadata.update";
    static final String VALUES_ID = "iped.rcp.views.metadata.values";
    static final String FILTER_ID = "iped.rcp.views.metadata.filter";
    static final String CLEAR_ID = "iped.rcp.views.metadata.clear";

    /** Regex fields whose values are words of the text, in the order they are tried. */
    private static final List<String> LITERAL_FIELDS = List.of("Regex:EMAIL", "Regex:URL"); //$NON-NLS-1$ //$NON-NLS-2$

    private static final long TIMEOUT_MS = 120_000;
    /** Largest item the test selects (keeps the parse short). */
    private static final long MAX_ITEM_BYTES = 200_000;
    /** Items of the filtered result looked at for one with hits. */
    private static final int HIT_CANDIDATES = 8;
    /** Fields of literal values tried for a value that marks a name, at most. */
    private static final int NAME_FIELDS = 12;
    /** Values of a field looked at for single words. */
    private static final int NAME_VALUES = 200;
    /** Rows of the filtered results table whose names are checked. */
    private static final int NAME_ROWS = 5_000;

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;

    @Before
    public void findTheWindow() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
    }

    @After
    public void restoreTheWorkbench() {
        if (window != null) {
            // a facet filter left behind would filter the searches of the next tests
            service(FilterStateService.class).clear(FilterStateService.METADATA);
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
            showPart(FACETS_PART_ID);
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    @Test
    public void literalFacetValuesAreHighlightedUntilCleared() {
        SearchService search = service(SearchService.class);
        showPart(TEXT_PART_ID);
        TextViewerPart textPart = part(TEXT_PART_ID, TextViewerPart.class);
        HitsViewerPart hits = part(HITS_PART_ID, HitsViewerPart.class);
        showPart(RESULTS_PART_ID);
        // an empty query: every highlighted term comes from the facet
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        showPart(FACETS_PART_ID);
        List<String> fields = listedFields(LITERAL_FIELDS);
        assumeTrue("the metadata panel lists none of " + LITERAL_FIELDS, !fields.isEmpty());

        List<String> tried = new ArrayList<>();
        for (String field : fields) {
            String value = filterByFirstValue(field);
            ResultHighlight highlight = search.getHighlight();
            assertEquals("highlight terms of the facet value of " + field, Set.of(value), highlight.terms());

            for (ItemId item : candidates(search.getCurrent())) {
                select(item);
                TextDocument listed = waitHitsListed(hits, item);
                if (listed.hitCount() == 0) {
                    continue;
                }
                // the Hits part lists the fragments, with parts of the value highlighted
                String expected = LocalizedFormat.format(listed.hitCount()) + " " //$NON-NLS-1$
                        + label("TextParserListener.hits"); //$NON-NLS-1$
                assertEquals("label of the Hits part", expected, sync(() -> partLabel(HITS_PART_ID)));
                assertEquals("rows of the hits list", listed.hitCount(),
                        (int) sync(() -> hits.table().getItemCount()));
                HitsViewerPart.Row row = sync(() -> HitsViewerPart.row(listed, 0));
                assertTrue("the first hit highlights no term: " + row.text(), !row.highlights().isEmpty());
                List<String> highlighted = new ArrayList<>();
                for (int[] range : row.highlights()) {
                    highlighted.add(row.text().substring(range[0], range[0] + range[1]));
                }
                assertTrue("highlighted " + highlighted + " instead of parts of '" + value + "'",
                        highlighted.stream().anyMatch(term -> sharesAWord(term, value)));

                // the Text part shows the same document, with the highlighted terms
                showPart(TEXT_PART_ID);
                waitUntil("the Text part did not show the document of the hits",
                        () -> sync(() -> textPart.textViewer().shownDocument() == listed));
                assertTrue("the Text part highlights no term", sync(listed::matchCount) > 0);

                // "Clear": the facet filter and its highlight are gone
                showPart(FACETS_PART_ID);
                long before = generation(search);
                bot.buttonWithId(CLEAR_ID).click();
                waitNewResult(search, before);
                assertTrue("highlight terms after Clear: " + search.getHighlight().terms(),
                        search.getHighlight().terms().isEmpty());
                showPart(TEXT_PART_ID);
                select(item);
                TextDocument shown = waitTextShows(textPart, item);
                assertEquals("hits of the item after Clear", 0, (int) sync(shown::hitCount));
                assertEquals("highlighted terms of the item after Clear", 0, (int) sync(shown::matchCount));
                assertEquals("label of the Hits part after Clear", label("AppListener.NoHits"), //$NON-NLS-1$
                        sync(() -> partLabel(HITS_PART_ID)));
                LOGGER.info("T096: the value '{}' of {} had {} hits in {}, none after Clear", value, field,
                        listed.hitCount(), item);
                return;
            }
            tried.add(field + " '" + value + "'");
            clearFacet(search);
        }
        throw new AssertionError("no small item filtered by the first value of " + tried
                + " has the value in its text");
    }

    @Test
    public void otherFacetsAddNoHighlight() {
        SearchService search = service(SearchService.class);
        HitsViewerPart hits = part(HITS_PART_ID, HitsViewerPart.class);
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        showPart(FACETS_PART_ID);
        String category = LocalizedProperties.getLocalizedField(BasicProps.CATEGORY);
        assumeTrue("the metadata panel does not list " + category, !listedFields(List.of(category)).isEmpty());

        String value = filterByFirstValue(category);
        ResultSet current = search.getCurrent();
        assertTrue("the category filter left no item", current.size() > 0);
        ResultHighlight highlight = search.getHighlight();
        assertTrue("a category value became a highlight term: " + highlight.terms(), highlight.terms().isEmpty());
        IPEDSearcher searcher = current.result().getIpedSearcher();
        assertEquals("the highlight query of a category filter", searcher.getQuery(), highlight.query());

        IItemId first = current.result().getItem(0);
        ItemId item = new ItemId(first.getSourceId(), first.getId());
        select(item);
        waitResolved(item);
        assertEquals("label of the Hits part", label("AppListener.NoHits"), //$NON-NLS-1$
                sync(() -> partLabel(HITS_PART_ID)));
        assertEquals("the Hits part lists rows", 0, (int) sync(() -> hits.table().getItemCount()));
        LOGGER.info("T096: the category '{}' adds no highlight term", value);
    }

    /**
     * The names of the results table carry the marks of the highlight query of
     * the result set they list, facet values included
     * ({@code SearchService.getHighlightQuery}). Only a value made of letters
     * and digits can mark a name: the case parser reads it on the name too,
     * while any other value becomes a phrase on the content. With an empty
     * query, the single-word values of the YARA facets (then of the other
     * facets of literal values) are filtered by until a listed name is marked
     * where the query of the search marks nothing.
     */
    @Test
    public void literalFacetValuesMarkTheNamesOfTheResultsTable() {
        SearchService search = service(SearchService.class);
        CaseSession session = service(ICaseSessionManager.class).getSession();
        Analyzer analyzer = session.getSource().getAnalyzer();
        showPart(RESULTS_PART_ID);
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the name column is not visible", TableIconsTest.columnOf(table, BasicProps.NAME) > 0);
        showPart(FACETS_PART_ID);
        List<String> fields = literalFields();
        assumeTrue("the metadata panel lists no field of literal values", !fields.isEmpty());

        List<String> tried = new ArrayList<>();
        for (String field : fields.subList(0, Math.min(fields.size(), NAME_FIELDS))) {
            List<String> words = filterBySingleWords(field);
            if (words.isEmpty()) {
                tried.add(field + " (no single-word value)");
                continue;
            }
            showPart(RESULTS_PART_ID);
            ResultSet filtered = waitTableShows(table, search);
            // the automatic columns (task T162) may have moved it
            int nameColumn = TableIconsTest.columnOf(table, BasicProps.NAME);
            assertTrue("the name column must stay visible", nameColumn > 0);
            Query query = search.getHighlightQuery(filtered);
            IPEDSearcher searcher = filtered.result().getIpedSearcher();
            Query searched = searcher == null ? null : searcher.getQuery();
            NameCell marked = null;
            for (NameCell cell : nameCells(table, nameColumn, Math.min(filtered.size(), NAME_ROWS))) {
                List<Span> expected = QueryHighlights.spans(query, analyzer, BasicProps.NAME, cell.name());
                assertEquals("marks of the name '" + cell.name() + "' (row " + cell.row() + ", " + field + ")",
                        expected.isEmpty() ? null : expected, cell.marks());
                if (marked == null && !expected.isEmpty()
                        && QueryHighlights.spans(searched, analyzer, BasicProps.NAME, cell.name()).isEmpty()) {
                    marked = cell;
                }
            }
            if (marked == null) {
                tried.add(field + " " + words);
                clearFacet(search);
                continue;
            }

            // "Clear": the item keeps no mark of the facet
            IItemId item = filtered.result().getItem(marked.row());
            clearFacet(search);
            showPart(RESULTS_PART_ID);
            ResultSet all = waitTableShows(table, search);
            int row = rowOf(all, item);
            assertTrue("the item of '" + marked.name() + "' is not listed after Clear", row >= 0);
            int allNameColumn = TableIconsTest.columnOf(table, BasicProps.NAME);
            assertTrue("the name column must stay visible", allNameColumn > 0);
            assertNull("marks of the name '" + marked.name() + "' after Clear",
                    TableIconsTest.nameHits(table, row, allNameColumn));
            LOGGER.info("T096/T110: the values {} of {} mark {} in the name '{}', no mark after Clear", words, field,
                    marked.marks(), marked.name());
            return;
        }
        assumeTrue("no listed name is marked by the single-word values of " + tried, false);
    }

    // ------------------------------------------------------------------
    // helpers: the metadata panel

    /**
     * The fields of {@code wanted} the field combo lists in the group "All"
     * (task T109), in the order of {@code wanted}.
     */
    private List<String> listedFields(List<String> wanted) {
        chooseAllGroup();
        List<String> items = Arrays.asList(bot.comboBoxWithId(FIELD_ID).items());
        return wanted.stream().filter(items::contains).toList();
    }

    /** Chooses the group "All", which lists every property (task T109; "Clear" empties the panel). */
    private void chooseAllGroup() {
        bot.comboBoxWithId(GROUP_ID).setSelection(Messages.getString("ColumnsManager.All")); //$NON-NLS-1$
    }

    /**
     * Chooses the group "All" and {@code field} (which counts its values),
     * "Update", selects the first value (the most frequent), "Filter", and
     * waits for the filtered result.
     *
     * @return the selected value
     */
    private String filterByFirstValue(String field) {
        SearchService search = service(SearchService.class);
        showPart(FACETS_PART_ID);
        chooseAllGroup();
        SWTBotCombo combo = bot.comboBoxWithId(FIELD_ID);
        combo.setSelection(field);
        SWTBotButton update = bot.buttonWithId(UPDATE_ID);
        QuietButton.click(update);
        bot.waitUntil(Conditions.widgetIsEnabled(update), TIMEOUT_MS);
        SWTBotTable values = bot.tableWithId(VALUES_ID);
        waitUntil("no value of " + field + " was listed", () -> values.rowCount() > 0);
        values.select(0);
        // the row reads "<value> (<count>)"
        String row = values.getTableItem(0).getText();
        String value = row.substring(0, row.lastIndexOf(" (")); //$NON-NLS-1$

        long before = generation(search);
        bot.buttonWithId(FILTER_ID).click();
        waitNewResult(search, before);
        return value;
    }

    private void clearFacet(SearchService search) {
        showPart(FACETS_PART_ID);
        long before = generation(search);
        bot.buttonWithId(CLEAR_ID).click();
        waitNewResult(search, before);
    }

    /**
     * The fields of literal values the field combo lists in the group "All":
     * the YARA facets first, then the regex and named entity facets.
     */
    private List<String> literalFields() {
        chooseAllGroup();
        List<String> yara = new ArrayList<>();
        List<String> others = new ArrayList<>();
        for (String item : bot.comboBoxWithId(FIELD_ID).items()) {
            if (FacetHighlight.isLiteralValueField(item)) {
                (item.startsWith(ExtraProperties.YARA_MATCH_PREFIX) ? yara : others).add(item);
            }
        }
        yara.addAll(others);
        return yara;
    }

    /**
     * Chooses the group "All" and {@code field}, "Update", and selects the
     * values among the first {@value #NAME_VALUES} that are single words
     * (letters and digits only); with any, "Filter", and waits for the
     * filtered result.
     *
     * @return the selected values, empty when none was a single word (nothing
     *         was filtered)
     */
    private List<String> filterBySingleWords(String field) {
        SearchService search = service(SearchService.class);
        showPart(FACETS_PART_ID);
        chooseAllGroup();
        bot.comboBoxWithId(FIELD_ID).setSelection(field);
        SWTBotButton update = bot.buttonWithId(UPDATE_ID);
        QuietButton.click(update);
        bot.waitUntil(Conditions.widgetIsEnabled(update), TIMEOUT_MS);
        SWTBotTable values = bot.tableWithId(VALUES_ID);
        waitUntil("no value of " + field + " was listed", () -> values.rowCount() > 0);
        List<String> rows = sync(() -> {
            Table widget = values.widget;
            List<String> texts = new ArrayList<>();
            for (int row = 0; row < Math.min(widget.getItemCount(), NAME_VALUES); row++) {
                texts.add(widget.getItem(row).getText());
            }
            return texts;
        });
        List<Integer> indices = new ArrayList<>();
        List<String> words = new ArrayList<>();
        for (int row = 0; row < rows.size(); row++) {
            // the row reads "<value> (<count>)"
            String text = rows.get(row);
            String value = text.substring(0, Math.max(0, text.lastIndexOf(" ("))); //$NON-NLS-1$
            if (value.length() >= 3 && value.codePoints().allMatch(Character::isLetterOrDigit)) {
                indices.add(row);
                words.add(value);
            }
        }
        if (indices.isEmpty()) {
            return List.of();
        }
        values.select(indices.stream().mapToInt(Integer::intValue).toArray());
        long before = generation(search);
        bot.buttonWithId(FILTER_ID).click();
        waitNewResult(search, before);
        return words;
    }

    private static long generation(SearchService search) {
        ResultSet current = search.getCurrent();
        return current == null ? Long.MIN_VALUE : current.generation();
    }

    private void waitNewResult(SearchService search, long before) {
        waitUntil("the filter did not refresh the result", () -> generation(search) > before);
    }

    /** Whether {@code term} and {@code value} share a word (the highlight takes the words of the value). */
    private static boolean sharesAWord(String term, String value) {
        String highlighted = term.toLowerCase(Locale.ROOT);
        for (String word : value.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) { //$NON-NLS-1$
            if (word.length() >= 2 && (highlighted.contains(word) || word.contains(highlighted))) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // helpers: the results table

    /** A name cell of the results table and the hits it marks ({@code null}: none). */
    private record NameCell(int row, String name, List<Span> marks) {
    }

    /** Waits until the results table shows the active result set, with its columns settled. */
    private ResultSet waitTableShows(SWTBotTable table, SearchService search) {
        AtomicReference<ResultSet> shown = new AtomicReference<>();
        waitUntil("the results table did not show the result", () -> {
            ResultSet current = search.getCurrent();
            shown.set(current);
            return current != null && table.rowCount() == current.size()
                    && SearchBarDriver.columnsSettled(table) >= current.generation();
        });
        return shown.get();
    }

    /** The name cells of the first {@code rows} rows, filled as the table fills them. */
    @SuppressWarnings("unchecked")
    private static List<NameCell> nameCells(SWTBotTable table, int column, int rows) {
        return sync(() -> {
            List<NameCell> cells = new ArrayList<>(rows);
            for (int row = 0; row < rows; row++) {
                TableItem item = table.widget.getItem(row);
                String name = item.getText(column); // fills a row the table cleared
                cells.add(new NameCell(row, name, (List<Span>) item.getData(ResultsTablePart.NAME_HITS_KEY)));
            }
            return cells;
        });
    }

    /** The row of {@code item} in {@code result}, or -1. */
    private static int rowOf(ResultSet result, IItemId item) {
        for (int row = 0; row < result.size(); row++) {
            IItemId listed = result.result().getItem(row);
            if (listed.getSourceId() == item.getSourceId() && listed.getId() == item.getId()) {
                return row;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // helpers: items and the viewer parts

    /** The first items of the result that are neither media nor folders, of at most {@value #MAX_ITEM_BYTES} bytes. */
    private static List<ItemId> candidates(ResultSet result) {
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        for (int row = 0; row < Math.min(500, result.size()) && found.size() < HIT_CANDIDATES; row++) {
            IItemId engineId = result.result().getItem(row);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item != null && !item.isDir() && item.getMediaType() != null && item.getLength() != null
                    && item.getLength() > 0 && item.getLength() <= MAX_ITEM_BYTES) {
                String type = item.getMediaType().toString();
                if (!type.startsWith("image/") && !type.startsWith("audio/") && !type.startsWith("video/")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    found.add(id);
                }
            }
        }
        return found;
    }

    /** Publishes a selection like the results table. Any thread but the UI thread. */
    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = new SelectionContext(item, List.of(item), RESULTS_PART_ID);
            window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    private TextDocument waitHitsListed(HitsViewerPart hits, ItemId item) {
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        AtomicReference<TextDocument> listed = new AtomicReference<>();
        waitUntil("the Hits part did not list the hits of " + item, () -> sync(() -> {
            ViewerInput current = coordinator.currentInput();
            TextDocument document = hits.shownDocument();
            listed.set(document);
            // the rows of the whole parse: the hits come block by block (T129)
            return document != null && current != null && !coordinator.isPending()
                    && item.equals(current.itemId()) && hits.shownStamp() == current.stamp()
                    && hits.isListingComplete();
        }));
        return listed.get();
    }

    /** Waits until the Text part shows {@code item} under the latest stamp. */
    private TextDocument waitTextShows(TextViewerPart textPart, ItemId item) {
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        AtomicReference<TextDocument> shown = new AtomicReference<>();
        waitUntil("the Text part did not show " + item, () -> sync(() -> {
            ViewerInput current = coordinator.currentInput();
            ViewerInput input = textPart.multiViewer().shownInput();
            shown.set(textPart.textViewer().shownDocument());
            // the text of the whole parse: it comes block by block (T129)
            return current != null && input != null && !coordinator.isPending() && current.stamp() == input.stamp()
                    && item.equals(input.itemId()) && shown.get() != null
                    && textPart.textViewer().shownStamp() == input.stamp()
                    && textPart.textViewer().isShowingComplete();
        }));
        return shown.get();
    }

    private void waitResolved(ItemId item) {
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        waitUntil("the coordinator did not resolve " + item, () -> sync(() -> {
            ViewerInput input = coordinator.currentInput();
            return !coordinator.isPending() && input != null && item.equals(input.itemId());
        }));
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
        }, TIMEOUT_MS);
    }

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    /** UI thread. */
    private String partLabel(String partId) {
        return partService().findPart(partId).getLabel();
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitUntil("part " + partId + " was not created as " + type.getSimpleName(), () -> {
            object.set(sync(() -> {
                MPart part = partService().findPart(partId);
                return part == null ? null : part.getObject();
            }));
            return type.isInstance(object.get());
        });
        return type.cast(object.get());
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return sync(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) { //$NON-NLS-1$
                    return w;
                }
            }
            return null;
        });
    }

    /** A legacy desktop text as the viewer parts format it ({@code AbstractViewerPart.label}). */
    private static String label(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private static <T> T sync(Result<T> result) {
        return UIThreadRunnable.syncExec(result);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(FacetHighlightViewerTest.class).getBundleContext();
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
