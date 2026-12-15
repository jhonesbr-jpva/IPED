package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSeparator;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.TableModel;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedNumericDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import bibliothek.gui.dock.common.CControl;
import bibliothek.gui.dock.common.action.CCheckBox;
import iped.app.ui.App;
import iped.app.ui.AppListener;
import iped.app.ui.CaseSearcherFilter;
import iped.app.ui.FilterManager;
import iped.app.ui.ResultTableModel;
import iped.app.ui.TableHeaderFilterManager;
import iped.app.ui.TimelineListener;
import iped.app.ui.columns.ColumnsManager;
import iped.app.ui.controls.IPEDSearchList;
import iped.app.ui.controls.table.MetadataValueSearchList;
import iped.app.ui.popups.FieldValuePopupMenu;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.localization.CategoryLocalization;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.TimelineResults;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.engine.task.index.IndexItem;
import iped.localization.LocaleResolver;
import iped.localization.LocalizedProperties;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.ColumnChoices;
import iped.rcp.core.filters.ColumnFilter;
import iped.rcp.core.filters.ColumnFilters;
import iped.rcp.core.filters.ColumnValueList;
import iped.rcp.core.filters.FieldValueMenu;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.items.CellText;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.FakeSessionManager;
import iped.viewers.api.IFilter;
import iped.viewers.api.IQueryFilterer;
import iped.viewers.api.IResultSetFilter;
import iped.viewers.api.IResultSetFilterer;

/**
 * T187, first step (inventory TB-17): the value menu of a cell of the results
 * table, which Ctrl and the right button open ({@link FieldValueMenu}), and the
 * column filters its entries make ({@link ColumnFilters}, in the
 * {@link FilterStateService#COLUMNS} slot), against the legacy
 * {@code FieldValuePopupMenu} and {@code TableHeaderFilterManager}, the
 * oracles, over the case copy, in English and in Portuguese:
 * <ol>
 * <li>cells of the name, the type, the hash and the deleted flag (texts of one
 * value), of the size (a number), of the creation date, of the categories and
 * of another field of several values (with one value and with several), of a
 * field of several numbers, of a real number, of the time stamp of a row of the
 * timeline view and an empty cell: the menu of the RCP shows the components of
 * the legacy menu made over the same cell — the value with its copy button,
 * the entries in their order, with the legacy texts, and the submenus of a
 * field of several values with their values — and the value of the legacy
 * menu, the text of the legacy model ({@code ResultTableModel.getValueAt}), is
 * the text of the cell of the RCP (task T186);</li>
 * <li>each entry, and each value of a submenu, chosen in both: the legacy
 * action on the item of the legacy menu fills the legacy manager and the RCP
 * filter of the entry fills the slot; the legacy listing (the legacy
 * {@code CaseSearcherFilter} with the manager registered as a query and a
 * result-set filterer, as {@code App} registers it) and the RCP listing
 * ({@code SearchService} over the filters) list the same items in the same
 * order, the query of the slot prints as the one of the manager, and the label
 * of the slot is the text of the legacy filter; an entry whose legacy action
 * makes no filter (a text that is no number) makes none in the RCP;</li>
 * <li>combinations: two columns filtered; a second filter of a column in the
 * place of the first; a column filter with a filter of a category (a query
 * filterer registered before the header, the categories slot of the RCP); and
 * the value filter of the name of an item that is not the first of its hash
 * with the duplicates filter (a result-set filterer registered before the
 * header, the duplicates slot), which drops the item before the column filter
 * in both: the column slot comes after the duplicates slot, as the legacy
 * header filterer after the duplicates filterer (DV-04);</li>
 * <li>the lists of the headers (T187, second step; inventory TB-18), opened
 * in both over the same listing — the whole case, a search
 * ({@code length:[1000 TO *]}), a filter of a category, the duplicates
 * filter, the filter of another column from the menu of a cell, and the
 * values chosen in the list of another column with the search: the rows of
 * the legacy {@code MetadataValueSearchList} (the values with their counts,
 * in their order, of a text, a number in ranges, a date, the categories and
 * the fields of several values) are the rows of the RCP list
 * ({@link ColumnValueList}); its search box keeps the same rows; its "Empty"
 * and "Non empty" filter as the legacy check items, show checked in the next
 * list and take the filter out unchecked; and values chosen and "Filter" list
 * the same items in the same order, with the same query and the same text of
 * the filter, and the next list of the column checks the same values
 * ({@link ColumnChoices});</li>
 * <li>the timeline view (task T224, inventories TB-08 and TB-18): with the
 * legacy {@code TimelineListener} on, a result-set filterer registered
 * between the duplicates filterer and the header, as {@code App} registers it
 * ({@code App.java:849-853}), and the timeline view of the
 * {@link SearchService} on, over the folders and over the search of the
 * lists: the list of the header of the time events counts the rows of the
 * view as the legacy list; an event chosen and "Filter" list the same rows of
 * the view as the legacy listing (the item, the time stamp and the event),
 * every one with the event, as many as the list counted; the first and the
 * last events chosen list the same rows, every one with one of them; and the
 * next list checks the same values. The listings are compared in the engine
 * order: the RCP sorts the rows of the view by the time stamp, the legacy
 * table sorts them in its sorter.</li>
 * </ol>
 * The legacy menu and manager read the case through the {@code App}
 * singleton, a {@code JFrame} created here and never shown (with a
 * {@code FilterManager}, a docking control without dockables, and a listener
 * whose listing does nothing: the harness lists itself), so the comparison
 * needs a display (skipped without one) and runs in a child JVM per language,
 * whose only case is the copy, opened on the plain engine
 * ({@link PlainEngineCase}, task T201). Test code is outside FR-031 (research
 * R17). Needs {@code -Dcase.dir} (a disposable copy of the reference case);
 * skipped without it.
 */
class ColumnFilterParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ColumnFilterParityTest.class);

    static final String RESULT_LINE = "T187-COLUMN-FILTERS ";
    static final String SKIP_LINE = "T187-COLUMN-SKIP ";
    static final String FAILED_LINE = "T187-COLUMN-FAILED ";

    private static final long CHILD_TIMEOUT_MINUTES = 25;

    @Test
    void theValueMenuFiltersAsTheLegacyMenuInEnglish() throws Exception {
        compare("en");
    }

    @Test
    void theValueMenuFiltersAsTheLegacyMenuInPortuguese() throws Exception {
        compare("pt-BR");
    }

    private static void compare(String language) throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the column filter parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, language);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RESULT_LINE).map(line -> line.substring(RESULT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T187 column filters (" + language + "): " + result);
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: {@code <case> <language tag>}. Prints the
     * result line of the comparison, or the reason to skip; on a failure it
     * prints the failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            if (GraphicsEnvironment.isHeadless()) {
                out.println(SKIP_LINE + "no display: the legacy menu reads the case through the App frame");
                System.exit(0);
            }
            int status = 0;
            IPEDMultiSource source = null;
            try {
                // the engine temporary folder of this JVM is deleted once it ended (task T201)
                source = PlainEngineCase.open(List.of(args[0]));
                Comparison comparison = new Comparison(Path.of(args[0]), source, args[1]);
                // a thread of its own, started once the language is set: the
                // number format of LocalizedFormat is made once per thread
                AtomicReference<Object> outcome = new AtomicReference<>();
                Thread thread = new Thread(() -> {
                    try {
                        outcome.set(comparison.run());
                    } catch (Throwable e) {
                        outcome.set(e);
                    }
                }, "T187 comparison");
                comparison.useLanguage();
                thread.start();
                thread.join();
                if (outcome.get() instanceof Throwable failure) {
                    throw failure;
                }
                out.println(RESULT_LINE + outcome.get());
            } catch (Throwable e) {
                LOGGER.error("Column filter comparison failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                if (source != null) {
                    source.close();
                }
            }
            // the legacy App created the AWT toolkit
            System.exit(status);
        }
    }

    /** A cell of the comparison: an item of the case and a field of the table. */
    private record Target(String label, IItemId item, String field) {
    }

    /**
     * What a choice of an entry made: no filter; a filter whose listing fails
     * (the legacy manager with a filter without a query, {@code failure});
     * or the listing, the query of the column filters and the texts of the
     * filters, sorted (the legacy manager keeps them in a hash map).
     */
    private record Outcome(boolean made, String failure, List<IItemId> items, Query query, List<String> labels) {

        static Outcome none() {
            return new Outcome(false, null, List.of(), null, List.of());
        }

        static Outcome failed(String failure) {
            return new Outcome(true, failure, List.of(), null, List.of());
        }

        static Outcome listed(List<IItemId> items, Query query, List<String> labels) {
            return new Outcome(true, null, items, query, labels);
        }
    }

    /** The legacy menu and manager and the RCP menu and filters over the same case. */
    private static final class Comparison {

        /** Items read to find the cells of the comparison. */
        static final int SCANNED_ITEMS = 60_000;

        /** Values of a submenu chosen for the entries other than "equals". */
        static final int SUBMENU_VALUES = 2;

        static final int MAX_REPORTED = 25;

        private final Path caseDir;
        private final IPEDMultiSource source;
        private final String language;

        private App app;
        private ResultTableModel model;
        private SwitchableQueryFilterer categories;
        private SwitchableResultSetFilterer duplicates;
        /** The legacy timeline view, off until the timeline legs (task T224). */
        private TimelineListener timeline;

        private FilterStateService state;
        private SearchService search;
        private CellText text;

        private final List<String> mismatches = new ArrayList<>();
        private int mismatchCount;
        private final Map<String, String> counts = new LinkedHashMap<>();
        private int menus;
        private int choices;
        private int notMade;
        /** Choices whose legacy listing fails and the RCP lists (DV-80). */
        private int divergent;

        Comparison(Path caseDir, IPEDMultiSource source, String language) {
            this.caseDir = caseDir;
            this.source = source;
            this.language = language;
        }

        // --------------------------------------------------------------
        // setup

        /**
         * The language of the leg: the catalogs and the process-wide
         * translations follow {@code iped-locale}, which the configuration of
         * the case set when it opened (its {@code LocalConfig}); the JVM
         * default locale stays the one the configuration set, as in the legacy
         * UI and in the RCP once a case is open.
         */
        void useLanguage() throws ReflectiveOperationException {
            System.setProperty(LocaleResolver.LOCALE_SYS_PROP, language);
            iped.rcp.core.i18n.Messages.reset();
            iped.app.ui.Messages.resetLocale();
            // made in the language of the case while it opened, if used then
            for (String name : List.of("map", "invertedMap")) {
                ((Map<?, ?>) staticField(LocalizedProperties.class, name).get(null)).clear();
            }
            staticField(CategoryLocalization.class, "instance").set(null, null);
        }

        String run() throws Exception {
            openLegacy();
            FakeSessionManager sessions = new FakeSessionManager();
            sessions.openSession(caseDir, source);
            state = new FilterStateService(sessions);
            search = new SearchService(sessions, state);
            text = CellText.create();

            MultiSearchResult listing = new IPEDSearcher(source, "").multiSearch();
            listing.setIPEDSource(source);
            List<Target> targets = targets(listing);
            for (Target target : targets) {
                compareMenu(target);
            }
            compareCombinations(listing, targets);
            compareHeaderLists(targets);
            compareTimeline();

            if (mismatchCount > 0) {
                throw new AssertionError(mismatchCount + " differences from the legacy menu and lists (" + language
                        + "):\n" + String.join("\n", mismatches));
            }
            return "language " + language + ": " + menus + " menus equal to the legacy FieldValuePopupMenu, "
                    + choices + " entries chosen with the same outcome as the legacy TableHeaderFilterManager ("
                    + notMade + " made no filter in both, " + divergent
                    + " listed in the RCP where the legacy listing fails, DV-80); " + lists
                    + " lists of a header equal to the legacy MetadataValueSearchList (" + listRows + " rows), "
                    + listChoices + " choices of values of a list, " + presences + " empty and non empty of a list, "
                    + remembered + " lists checking the values chosen before and " + searchTexts
                    + " texts of the search box with the same outcome; with the timeline view on (T224), "
                    + timelineLists + " lists of the time events over the rows of the view equal to the legacy ones and "
                    + timelineChoices + " choices of events listing the same rows; listings " + counts;
        }

        /**
         * The legacy menu and manager over the case: {@code App.appCase} is
         * the source (set after the {@code ColumnsManager} is made, so it
         * reads no saved column layout), the query of the listing
         * ({@code MatchAllDocsQuery}, no hit in a name), a filter manager
         * with the filterers in the order {@code App} registers them (the
         * categories filterer before the header as a query filterer, the
         * duplicates filterer and the timeline view, off until the timeline
         * legs, before the header as result-set filterers), a docking control
         * without dockables (the colors of the tabs) and a listener whose
         * listing does nothing.
         */
        private void openLegacy() throws Exception {
            ColumnsManager.getInstance();
            app = App.get();
            app.appCase = source;
            app.setQuery(new MatchAllDocsQuery());
            SwingUtilities.invokeAndWait(() -> {
                app.dockingControl = new CControl();
                app.appletListener = new AppListener() {
                    @Override
                    public void updateFileListing() {
                        // the harness lists the case itself
                    }
                };
            });
            FilterManager filterManager = new FilterManager(new JComboBox<>());
            Field managerField = App.class.getDeclaredField("filterManager");
            managerField.setAccessible(true);
            managerField.set(app, filterManager);
            categories = new SwitchableQueryFilterer();
            Field duplicateFilter = App.class.getDeclaredField("duplicateFilter");
            duplicateFilter.setAccessible(true);
            duplicates = new SwitchableResultSetFilterer((IResultSetFilter) duplicateFilter.get(app));
            filterManager.addQueryFilterer(categories);
            filterManager.addQueryFilterer(TableHeaderFilterManager.get());
            filterManager.addResultSetFilterer(duplicates);
            // the legacy timeline view between the duplicates and the header, as App registers it (task T224)
            AtomicReference<TimelineListener> view = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> view.set(new TimelineListener(new CCheckBox("timeline", null) {
                @Override
                protected void changed() {
                    // the harness switches the view itself (setLegacyTimeline)
                }
            }, null)));
            timeline = view.get();
            filterManager.addResultSetFilterer(timeline);
            filterManager.addResultSetFilterer(TableHeaderFilterManager.get());
            model = new ResultTableModel();
        }

        // --------------------------------------------------------------
        // the cells

        /** The cells of the comparison, found among the first items of the listing. */
        private List<Target> targets(MultiSearchResult listing) throws IOException {
            Map<String, Target> found = new LinkedHashMap<>();
            List<String> plain = List.of(BasicProps.NAME, BasicProps.TYPE, BasicProps.HASH, BasicProps.DELETED,
                    BasicProps.LENGTH, BasicProps.CREATED);
            Set<String> load = new LinkedHashSet<>(plain);
            load.add(BasicProps.CATEGORY);
            int scanned = Math.min(listing.getLength(), SCANNED_ITEMS);
            for (int row = 0; row < scanned; row++) {
                IItemId item = listing.getItem(row);
                Document doc = source.getReader().document(source.getLuceneId(item), load);
                for (String field : plain) {
                    String value = doc.get(field);
                    if (value != null && !value.isBlank() && !found.containsKey(field)
                            && (!BasicProps.LENGTH.equals(field) || Long.parseLong(value) >= 1000)) {
                        found.put(field, new Target(field, item, field));
                    }
                }
                int categories = doc.getValues(BasicProps.CATEGORY).length;
                if (categories == 1 && !found.containsKey("category, one value")) {
                    found.put("category, one value", new Target("category, one value", item, BasicProps.CATEGORY));
                } else if (categories > 1 && !found.containsKey("category, several values")) {
                    found.put("category, several values",
                            new Target("category, several values", item, BasicProps.CATEGORY));
                }
                if (doc.get(BasicProps.HASH) == null && !found.containsKey("empty cell")) {
                    found.put("empty cell", new Target("empty cell", item, BasicProps.HASH));
                }
            }
            severalValues(found, DocValuesType.SORTED_SET, "text field of several values");
            severalValues(found, DocValuesType.SORTED_NUMERIC, "numeric field of several values");
            realNumber(found);
            timeline(found, listing);
            return new ArrayList<>(found.values());
        }

        /**
         * An item with 2 to 10 values of a field of several values of
         * {@code type} (not the categories nor the time stamps), and another
         * item with one value of the same field.
         */
        private void severalValues(Map<String, Target> found, DocValuesType type, String label) throws IOException {
            IndexReader reader = source.getReader();
            for (FieldInfo info : FieldInfos.getMergedFieldInfos(reader)) {
                if (info.getDocValuesType() != type || BasicProps.CATEGORY.equals(info.name)
                        || BasicProps.TIMESTAMP.equals(info.name) || BasicProps.TIME_EVENT.equals(info.name)
                        || info.name.startsWith(IndexItem.GEO_SSDV_PREFIX)
                        || (type == DocValuesType.SORTED_SET && IndexItem.isNumeric(info.name))) {
                    continue;
                }
                IItemId several = null;
                IItemId one = null;
                for (LeafReaderContext leaf : reader.leaves()) {
                    DocIdSetIterator values = type == DocValuesType.SORTED_SET
                            ? leaf.reader().getSortedSetDocValues(info.name)
                            : leaf.reader().getSortedNumericDocValues(info.name);
                    if (values == null) {
                        continue;
                    }
                    for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
                        int count = count(values);
                        IItemId item = itemOf(leaf.docBase + doc);
                        if (item == null) {
                            continue;
                        }
                        if (count > 1 && count <= CellText.MAX_VALUES && several == null) {
                            several = item;
                        } else if (count == 1 && one == null) {
                            one = item;
                        }
                        if (several != null && one != null) {
                            break;
                        }
                    }
                    if (several != null && one != null) {
                        break;
                    }
                }
                if (several != null) {
                    found.put(label + " " + info.name, new Target(label + " " + info.name, several, info.name));
                    if (one != null) {
                        found.put(label + " " + info.name + ", one value",
                                new Target(label + " " + info.name + ", one value", one, info.name));
                    }
                    return;
                }
            }
        }

        /** An item with a value of a field of real numbers of one value per item. */
        private void realNumber(Map<String, Target> found) throws IOException {
            IndexReader reader = source.getReader();
            for (FieldInfo info : FieldInfos.getMergedFieldInfos(reader)) {
                if (!IndexItem.isRealNumber(info.name) || info.getDocValuesType() != DocValuesType.NUMERIC) {
                    continue;
                }
                for (LeafReaderContext leaf : reader.leaves()) {
                    DocIdSetIterator values = leaf.reader().getNumericDocValues(info.name);
                    if (values == null) {
                        continue;
                    }
                    for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
                        IItemId item = itemOf(leaf.docBase + doc);
                        if (item != null) {
                            found.put("real number " + info.name, new Target("real number " + info.name, item,
                                    info.name));
                            return;
                        }
                    }
                }
            }
        }

        /** The time stamp of the first row of the timeline view of the first items. */
        private void timeline(Map<String, Target> found, MultiSearchResult listing) throws IOException {
            List<IItemId> first = new ArrayList<>();
            for (int i = 0; i < Math.min(200, listing.getLength()); i++) {
                first.add(listing.getItem(i));
            }
            MultiSearchResult expanded = new TimelineResults(source).expandTimestamps(result(first));
            for (int row = 0; row < expanded.getLength(); row++) {
                if (expanded.getItem(row) instanceof TimeItemId time) {
                    found.put("timeline row", new Target("timeline row", time, BasicProps.TIMESTAMP));
                    return;
                }
            }
        }

        private static int count(DocIdSetIterator values) throws IOException {
            if (values instanceof SortedNumericDocValues numbers) {
                return numbers.docValueCount();
            }
            SortedSetDocValues ords = (SortedSetDocValues) values;
            int count = 0;
            while (ords.nextOrd() != SortedSetDocValues.NO_MORE_ORDS) {
                count++;
            }
            return count;
        }

        /** The item of a Lucene document, or {@code null} for a document of no item. */
        private IItemId itemOf(int luceneId) {
            IItemId item = source.getItemId(luceneId);
            return item.getId() >= 0 && source.getLuceneId(item) == luceneId ? item : null;
        }

        private MultiSearchResult result(List<IItemId> items) {
            float[] scores = new float[items.size()];
            java.util.Arrays.fill(scores, 1f);
            MultiSearchResult result = new MultiSearchResult(items.toArray(new IItemId[0]), scores);
            result.setIPEDSource(source);
            return result;
        }

        // --------------------------------------------------------------
        // a menu and its entries

        /** The text of the cell in the legacy model and in the RCP; they must be equal (task T186). */
        private String cellText(Target target) throws Exception {
            setLegacyResult(result(List.of(target.item())));
            List<String> loaded = ColumnsManager.getInstance().getLoadedFields();
            loaded.clear();
            loaded.add(target.field());
            model.updateCols();
            String legacy = (String) model.getValueAt(0, ResultTableModel.fixedCols.length);
            Document doc = source.getReader().document(source.getLuceneId(target.item()),
                    CellText.storedFields(List.of(target.field())));
            String rcp = text.of(target.item(), doc, target.field());
            check(legacy.equals(rcp), target.label() + ": the RCP cell shows '" + rcp + "', the legacy model '"
                    + legacy + "'");
            return legacy;
        }

        private void compareMenu(Target target) throws Exception {
            String value = cellText(target);
            FieldValueMenu rcp = FieldValueMenu.of(source.getLeafReader().getFieldInfos(), target.field(), value);
            AtomicReference<FieldValuePopupMenu> legacyMenu = new AtomicReference<>();
            SwingUtilities.invokeAndWait(
                    () -> legacyMenu.set(new FieldValuePopupMenu(target.item(), target.field(), value)));
            FieldValuePopupMenu legacy = legacyMenu.get();
            List<String> expected = structure(legacy);
            List<String> actual = structure(rcp);
            menus++;
            if (!check(expected.equals(actual), target.label() + " (" + target.field() + " = '" + value
                    + "'): the RCP menu " + actual + ", the legacy menu " + expected)) {
                return;
            }
            Map<String, JMenuItem> legacyItems = items(legacy);
            for (FieldValueMenu.Entry entry : rcp.entries()) {
                List<String> values = entry.values().isEmpty() ? List.of(value) : entry.values();
                int chosen = 0;
                for (String chosenValue : values) {
                    if (entry.isSubmenu() && entry.kind() != FieldValueMenu.Kind.EQUALS
                            && chosen >= SUBMENU_VALUES) {
                        break;
                    }
                    chosen++;
                    String key = entry.kind().text() + (entry.isSubmenu() ? " > " + chosenValue : "");
                    JMenuItem item = legacyItems.get(key);
                    if (!check(item != null, target.label() + ": no legacy item " + key)) {
                        continue;
                    }
                    clearFilters();
                    Outcome legacyOutcome = chooseLegacy(legacy, item);
                    Outcome rcpOutcome = chooseRcp(rcp, entry.kind(), chosenValue);
                    compareOutcomes(target.label() + " " + key, legacyOutcome, rcpOutcome, target.field(),
                            entry.kind());
                }
            }
        }

        /** The components of the legacy menu, as text: the value, the separator, the items and submenus. */
        private static List<String> structure(FieldValuePopupMenu menu) {
            List<String> parts = new ArrayList<>();
            for (Component component : menu.getComponents()) {
                if (component instanceof JPanel panel) {
                    parts.add("value " + ((JLabel) panel.getComponent(0)).getText() + " with "
                            + panel.getComponentCount() + " components");
                } else if (component instanceof JSeparator) {
                    parts.add("---");
                } else if (component instanceof JMenu submenu) {
                    List<String> values = new ArrayList<>();
                    for (int i = 0; i < submenu.getItemCount(); i++) {
                        values.add(submenu.getItem(i).getText());
                    }
                    parts.add(submenu.getText() + " " + values);
                } else if (component instanceof JMenuItem item) {
                    parts.add(item.getText());
                }
            }
            return parts;
        }

        /** The entries of the RCP menu, in the form of {@link #structure(FieldValuePopupMenu)}. */
        private static List<String> structure(FieldValueMenu menu) {
            List<String> parts = new ArrayList<>();
            if (menu.showsValue()) {
                // the label and the copy button of the legacy panel
                parts.add("value " + menu.value() + " with 2 components");
            }
            parts.add("---");
            for (FieldValueMenu.Entry entry : menu.entries()) {
                parts.add(entry.isSubmenu() ? entry.kind().text() + " " + entry.values() : entry.kind().text());
            }
            return parts;
        }

        /** The items of the legacy menu by text, a value of a submenu as "entry > value". */
        private static Map<String, JMenuItem> items(FieldValuePopupMenu menu) {
            Map<String, JMenuItem> items = new HashMap<>();
            for (Component component : menu.getComponents()) {
                if (component instanceof JMenu submenu) {
                    for (int i = 0; i < submenu.getItemCount(); i++) {
                        items.put(submenu.getText() + " > " + submenu.getItem(i).getText(), submenu.getItem(i));
                    }
                } else if (component instanceof JMenuItem item) {
                    items.put(item.getText(), item);
                }
            }
            return items;
        }

        // --------------------------------------------------------------
        // the choices

        private void clearFilters() throws Exception {
            // the legacy clearFilter forgets the values checked in the lists too
            SwingUtilities.invokeAndWait(() -> TableHeaderFilterManager.get().clearFilter());
            categories.query = null;
            duplicates.enabled = false;
            state.clearAll();
            listChoicesMemory.clear();
        }

        /**
         * The legacy action on {@code item} of {@code menu}, then the legacy
         * listing; an action that throws makes no filter (it ends before the
         * manager changes, as the exception of a number).
         */
        private Outcome chooseLegacy(FieldValuePopupMenu menu, JMenuItem item) throws Exception {
            AtomicReference<RuntimeException> thrown = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                try {
                    menu.actionPerformed(new ActionEvent(item, ActionEvent.ACTION_PERFORMED, item.getText()));
                } catch (RuntimeException e) {
                    thrown.set(e);
                }
            });
            if (thrown.get() != null && !TableHeaderFilterManager.get().hasFiltersApplied()) {
                LOGGER.info("The legacy action {} made no filter: {}", item.getText(), thrown.get().toString());
                return Outcome.none();
            }
            if (thrown.get() != null) {
                throw new AssertionError("the legacy action " + item.getText() + " failed after making a filter",
                        thrown.get());
            }
            return legacyListing();
        }

        /**
         * The legacy listing with the filters of the manager; a filter
         * without a query (its expression did not parse) fails every legacy
         * listing, as {@code getQuery} fails ({@code TableHeaderFilterManager.java:177}).
         */
        private Outcome legacyListing() {
            return legacyListing("");
        }

        /** The legacy listing of {@code queryText} with the filters of the manager. */
        private Outcome legacyListing(String queryText) {
            TableHeaderFilterManager manager = TableHeaderFilterManager.get();
            Query query;
            try {
                query = manager.getQuery();
            } catch (RuntimeException e) {
                LOGGER.info("The legacy listing fails: {}", e.toString());
                return Outcome.failed(e.toString());
            }
            List<String> labels = new ArrayList<>();
            for (IFilter filter : manager.getDefinedFilters()) {
                labels.add(filter.toString());
            }
            MultiSearchResult result = legacyResult(queryText);
            labels.sort(null);
            return Outcome.listed(items(result), query, labels);
        }

        /** The legacy search of {@code queryText} with the filters of the legacy filter manager. */
        private static MultiSearchResult legacyResult(String queryText) {
            CaseSearcherFilter searcher = new CaseSearcherFilter(queryText);
            searcher.applyUIQueryFilters();
            return searcher.doInBackground();
        }

        /** The RCP filter of {@code kind} for {@code value} in the slot, then the RCP listing. */
        private Outcome chooseRcp(FieldValueMenu menu, FieldValueMenu.Kind kind, String value) throws Exception {
            ColumnFilter filter;
            try {
                filter = menu.filterOf(kind, value, source);
            } catch (NumberFormatException | UnsupportedOperationException | iped.exception.ParseException
                    | iped.exception.QueryNodeException e) {
                // as the value menu, which then changes nothing
                return Outcome.none();
            }
            ColumnFilters.set(state, filter);
            return rcpListing();
        }

        private Outcome rcpListing() {
            return rcpListing("");
        }

        /** The RCP listing of {@code queryText} with the filters of the state. */
        private Outcome rcpListing(String queryText) {
            ColumnFilters filters = ColumnFilters.of(state);
            List<String> labels = new ArrayList<>();
            for (ColumnFilter filter : filters.filters()) {
                labels.add(filter.label());
            }
            if (filters.isEmpty()) {
                check(!state.getActiveFilters().containsKey(FilterStateService.COLUMNS),
                        "no column filter, no slot: " + state.getActiveFilters());
            } else {
                check(filters.label().equals(state.getActiveFilters().get(FilterStateService.COLUMNS)),
                        "the label of the slot is the text of its filters: " + state.getActiveFilters());
            }
            check(String.join(", ", labels).equals(filters.label()), "the text of the filters " + labels);
            ResultSet listed = search.runSearch(queryText);
            labels.sort(null);
            // the engine order: the RCP sorts the rows of the timeline view by the time stamp (T224)
            return Outcome.listed(items(listed.engineOrder()), filters.query(), labels);
        }

        /**
         * Compares the outcomes of the choice of {@code kind} in the column
         * of {@code field}: the same listing, query and filters; no filter in
         * both. Where the legacy listing fails, only by the divergence DV-80:
         * "empty" and "not empty" of a numeric field whose name the query
         * escapes, which the RCP lists as the query of the numeric form
         * ({@link #numericPresence}); any other legacy failure makes no filter
         * in the RCP either (its expression does not parse there).
         */
        private void compareOutcomes(String what, Outcome legacy, Outcome rcp, String field,
                FieldValueMenu.Kind kind) throws Exception {
            choices++;
            sameOutcomes(what, legacy, rcp, field, kind);
        }

        /**
         * {@link #compareOutcomes} without counting a choice of the menu: the
         * choices of the lists of the headers are counted apart.
         */
        private void sameOutcomes(String what, Outcome legacy, Outcome rcp, String field,
                FieldValueMenu.Kind kind) throws Exception {
            if (legacy.failure() != null) {
                // kind is null for the values chosen in a list
                boolean presence = kind == FieldValueMenu.Kind.EMPTY || kind == FieldValueMenu.Kind.NON_EMPTY;
                boolean numericPresence = presence && IndexItem.isNumeric(field)
                        && !QueryBuilder.escape(field).equals(field);
                if (!numericPresence) {
                    check(!rcp.made(), what + ": the legacy listing fails (" + legacy.failure()
                            + "), the RCP made a filter");
                    counts.put(what, "legacy listing fails, no RCP filter");
                    return;
                }
                if (check(rcp.made() && rcp.failure() == null, what + ": no RCP listing")) {
                    List<IItemId> expected = numericPresence(field, kind == FieldValueMenu.Kind.EMPTY);
                    check(expected.equals(rcp.items()), what + ": " + rcp.items().size()
                            + " items in the RCP listing, " + expected.size() + " in the listing of the numeric form");
                    divergent++;
                    counts.put(what, rcp.items().size() + " (DV-80: the legacy listing fails)");
                }
                return;
            }
            if (!check(legacy.made() == rcp.made(), what + ": the legacy " + (legacy.made() ? "made" : "made no")
                    + " filter, the RCP " + (rcp.made() ? "made" : "made no") + " filter")) {
                return;
            }
            if (!legacy.made()) {
                notMade++;
                counts.put(what, "no filter");
                return;
            }
            check(legacy.items().size() == rcp.items().size(), what + ": " + rcp.items().size()
                    + " items in the RCP listing, " + legacy.items().size() + " in the legacy one");
            check(legacy.items().equals(rcp.items()), what + ": the listings differ in their items or order");
            // the same clauses, in any order (the legacy manager keeps its filters in a hash map)
            check(java.util.Objects.equals(legacy.query(), rcp.query()), what + ": the RCP query " + rcp.query()
                    + ", the legacy one " + legacy.query());
            check(legacy.labels().equals(rcp.labels()), what + ": the RCP filters " + rcp.labels()
                    + ", the legacy ones " + legacy.labels());
            counts.put(what, String.valueOf(rcp.items().size()));
        }

        /**
         * The items with (or, {@code empty}, without) the numeric
         * {@code field}: the listing of the expression of the numeric form,
         * {@code field:[* TO *]}, through the legacy query parser and
         * searcher, as the legacy listing composes it.
         */
        private List<IItemId> numericPresence(String field, boolean empty) throws Exception {
            String expression = (empty ? "-" : "") + QueryBuilder.escape(field) + ":[* TO *]";
            BooleanQuery.Builder and = new BooleanQuery.Builder();
            and.add(new QueryBuilder(source).getQuery(expression), Occur.MUST);
            and.add(new QueryBuilder(source).getQuery(""), Occur.MUST);
            MultiSearchResult result = new IPEDSearcher(source, and.build()).multiSearch();
            return items(result);
        }

        // --------------------------------------------------------------
        // combinations

        private void compareCombinations(MultiSearchResult listing, List<Target> targets) throws Exception {
            Target name = targets.stream().filter(t -> t.field().equals(BasicProps.NAME)).findFirst().orElseThrow();
            Target size = targets.stream().filter(t -> t.field().equals(BasicProps.LENGTH)).findFirst()
                    .orElseThrow();
            Target type = targets.stream().filter(t -> t.field().equals(BasicProps.TYPE)).findFirst().orElseThrow();

            // two columns filtered
            clearFilters();
            chooseBoth(type, FieldValueMenu.Kind.EQUALS);
            Outcome[] two = chooseBoth(size, FieldValueMenu.Kind.GREATER_THAN);
            compareOutcomes("type equals and size greater than", two[0], two[1],
                    size.field(), FieldValueMenu.Kind.GREATER_THAN);

            // a second filter of a column in the place of the first
            clearFilters();
            chooseBoth(name, FieldValueMenu.Kind.EQUALS);
            Outcome[] replaced = chooseBoth(name, FieldValueMenu.Kind.CONTAINS);
            check(TableHeaderFilterManager.get().getDefinedFilters().size() == 1
                    && ColumnFilters.of(state).filters().size() == 1, "a second filter of the name replaces the first");
            compareOutcomes("name contains in the place of name equals", replaced[0], replaced[1],
                    name.field(), FieldValueMenu.Kind.CONTAINS);

            // with a filter of a category
            String category = categoryOf(size);
            if (category != null) {
                clearFilters();
                Query categoryQuery = new TermQuery(new Term(BasicProps.CATEGORY, IndexItem.normalize(category, true)));
                categories.query = categoryQuery;
                state.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery, category);
                Outcome[] withCategory = chooseBoth(size, FieldValueMenu.Kind.LESS_THAN);
                compareOutcomes("size less than with the category " + category, withCategory[0], withCategory[1],
                        size.field(), FieldValueMenu.Kind.LESS_THAN);
            }

            // the value filter of a name with the duplicates filter: the column
            // slot after the duplicates slot, as the legacy header filterer
            Target duplicate = notFirstOfItsHash(listing);
            if (duplicate != null) {
                clearFilters();
                duplicates.enabled = true;
                state.setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(source),
                        "duplicates");
                Outcome[] withDuplicates = chooseBoth(duplicate, FieldValueMenu.Kind.EQUALS);
                compareOutcomes("name equals with the duplicates filter", withDuplicates[0], withDuplicates[1],
                        duplicate.field(), FieldValueMenu.Kind.EQUALS);
                clearFilters();
                Outcome[] alone = chooseBoth(duplicate, FieldValueMenu.Kind.EQUALS);
                compareOutcomes("the same name equals without the duplicates filter", alone[0], alone[1],
                        duplicate.field(), FieldValueMenu.Kind.EQUALS);
                check(alone[1].items().size() > withDuplicates[1].items().size(),
                        "the duplicates filter drops the item of " + duplicate.label() + " before the column filter");
            } else {
                counts.put("name equals with the duplicates filter", "no item that is not the first of its hash");
            }
        }

        /**
         * Chooses the entry {@code kind} of the menu of the cell of
         * {@code target} (its value) in both, without clearing the filters;
         * returns the legacy and the RCP outcomes.
         */
        private Outcome[] chooseBoth(Target target, FieldValueMenu.Kind kind) throws Exception {
            String value = cellText(target);
            FieldValueMenu rcp = FieldValueMenu.of(source.getLeafReader().getFieldInfos(), target.field(), value);
            AtomicReference<FieldValuePopupMenu> legacyMenu = new AtomicReference<>();
            SwingUtilities.invokeAndWait(
                    () -> legacyMenu.set(new FieldValuePopupMenu(target.item(), target.field(), value)));
            JMenuItem item = items(legacyMenu.get()).get(kind.text());
            if (item == null) {
                throw new AssertionError("no legacy item " + kind.text() + " in the menu of " + target.label());
            }
            return new Outcome[] { chooseLegacy(legacyMenu.get(), item), chooseRcp(rcp, kind, value) };
        }

        /** The first category of the item of {@code target}, not localized, or {@code null}. */
        private String categoryOf(Target target) throws IOException {
            Document doc = source.getReader().document(source.getLuceneId(target.item()),
                    Set.of(BasicProps.CATEGORY));
            return doc.get(BasicProps.CATEGORY);
        }

        /**
         * The name cell of an item of the listing whose hash an earlier item
         * of the listing has, with another name, so the duplicates filter
         * drops it and the column filter of its name lists other items without
         * it; {@code null} without one among the scanned items.
         */
        private Target notFirstOfItsHash(MultiSearchResult listing) throws IOException {
            Map<String, String> firstNameOfHash = new HashMap<>();
            Set<String> load = Set.of(BasicProps.HASH, BasicProps.NAME);
            int scanned = Math.min(listing.getLength(), SCANNED_ITEMS);
            for (int row = 0; row < scanned; row++) {
                IItemId item = listing.getItem(row);
                Document doc = source.getReader().document(source.getLuceneId(item), load);
                String hash = doc.get(BasicProps.HASH);
                String name = doc.get(BasicProps.NAME);
                if (hash == null || hash.isEmpty() || name == null || name.isBlank()) {
                    continue;
                }
                String first = firstNameOfHash.putIfAbsent(hash, name);
                if (first != null && !first.equalsIgnoreCase(name)) {
                    return new Target("an item that is not the first of its hash", item, BasicProps.NAME);
                }
            }
            return null;
        }

        // --------------------------------------------------------------
        // the lists of the headers (T187, second step; inventory TB-18)

        /** The search of the lists: the items of a size from 1000 on. */
        private static final String LIST_SEARCH = BasicProps.LENGTH + ":[1000 TO *]";

        /** The values checked in the lists of the RCP, kept from one list of a column to the next. */
        private final ColumnChoices listChoicesMemory = new ColumnChoices();

        private int lists;
        private int listRows;
        private int listChoices;
        private int presences;
        private int remembered;
        private int searchTexts;

        /** The legacy list and the RCP list of a column over the same listing. */
        private record Lists(MetadataValueSearchList legacy, List<?> legacyValues, List<String> legacyRows,
                ColumnValueList rcp) {
        }

        private void compareHeaderLists(List<Target> targets) throws Exception {
            List<String> full = new ArrayList<>(List.of(BasicProps.TYPE, BasicProps.LENGTH));
            for (Target target : targets) {
                if ((target.label().startsWith("text field of several values")
                        || target.label().startsWith("numeric field of several values"))
                        && !target.label().endsWith("one value") && !full.contains(target.field())) {
                    full.add(target.field());
                }
            }
            // the whole case: the lists, their search box, their empty and non
            // empty, and values chosen
            for (String field : full) {
                clearFilters();
                compareList("the whole case", "", field, true);
            }
            for (String field : List.of(BasicProps.CATEGORY, BasicProps.CREATED, BasicProps.DELETED)) {
                clearFilters();
                compareList("the whole case", "", field, false);
            }
            // with a search
            for (String field : List.of(BasicProps.TYPE, BasicProps.CATEGORY, BasicProps.LENGTH)) {
                clearFilters();
                compareList("the search " + LIST_SEARCH, LIST_SEARCH, field, false);
            }
            // with a filter of a category, a query filterer before the header
            Target size = targets.stream().filter(t -> t.field().equals(BasicProps.LENGTH)).findFirst().orElseThrow();
            String sizeCategory = categoryOf(size);
            if (sizeCategory != null) {
                for (String field : List.of(BasicProps.LENGTH, BasicProps.TYPE)) {
                    clearFilters();
                    Query categoryQuery = new TermQuery(
                            new Term(BasicProps.CATEGORY, IndexItem.normalize(sizeCategory, true)));
                    categories.query = categoryQuery;
                    state.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery, sizeCategory);
                    compareList("the category " + sizeCategory, "", field, false);
                }
            }
            // with the duplicates filter, a result-set filterer before the header
            clearFilters();
            duplicates.enabled = true;
            state.setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(source),
                    "duplicates");
            compareList("the duplicates filter", "", BasicProps.TYPE, false);
            // with the filter of another column, from the menu of a cell
            Target type = targets.stream().filter(t -> t.field().equals(BasicProps.TYPE)).findFirst().orElseThrow();
            Optional<Target> category = targets.stream().filter(t -> t.label().equals("category, one value"))
                    .findFirst();
            if (category.isPresent()) {
                // two value filters of the menu: the second reads the source of the result of the first
                clearFilters();
                chooseBoth(type, FieldValueMenu.Kind.EQUALS);
                Outcome[] two = chooseBoth(category.get(), FieldValueMenu.Kind.EQUALS);
                sameOutcomes("type equals and category equals", two[0], two[1], category.get().field(),
                        FieldValueMenu.Kind.EQUALS);
            }
            clearFilters();
            Outcome[] equal = chooseBoth(type, FieldValueMenu.Kind.EQUALS);
            sameOutcomes("type equals, before the list of the category", equal[0], equal[1], type.field(),
                    FieldValueMenu.Kind.EQUALS);
            compareList("the menu filter of the type", "", BasicProps.CATEGORY, false);
            // the values of the list of another column, with the search
            clearFilters();
            chooseInLists("the search and the first type of its list", LIST_SEARCH, BasicProps.TYPE, new int[] { 0 },
                    true);
            compareList("the search and the first type of its list", LIST_SEARCH, BasicProps.LENGTH, false);
            clearFilters();
        }

        /**
         * The lists of {@code field} over the listing of {@code query} with
         * the filters of the moment; with {@code full}, also their search box
         * and their empty and non empty; then values chosen: the first one, the
         * first and the last, and, with {@code full}, the middle one.
         */
        private void compareList(String scenario, String query, String field, boolean full) throws Exception {
            String what = scenario + ", list of " + field;
            Lists both = openLists(what, query, field);
            if (both == null) {
                return;
            }
            lists++;
            listRows += both.rcp().size();
            List<String> rcpRows = rowsAt(both.rcp(), both.rcp().matching(""));
            if (!check(both.legacyRows().equals(rcpRows), what + ": the RCP list " + summary(rcpRows)
                    + ", the legacy list " + summary(both.legacyRows()))) {
                return;
            }
            counts.put(what, both.rcp().size() + " values");
            if (full) {
                compareSearchBox(what, both);
                presenceInLists(what + ", empty", query, field, false);
                presenceInLists(what + ", non empty", query, field, true);
            }
            int values = both.rcp().size();
            if (values == 0) {
                return;
            }
            List<int[]> picks = new ArrayList<>();
            picks.add(new int[] { 0 });
            if (values > 1) {
                picks.add(new int[] { 0, values - 1 });
            }
            if (values > 2 && full) {
                picks.add(new int[] { values / 2 });
            }
            for (int[] pick : picks) {
                chooseInLists(what + " " + Arrays.toString(pick), query, field, pick, false);
            }
        }

        /**
         * The legacy list (made on the EDT over the legacy listing, as the
         * header opens it) and the RCP list (counted over the RCP listing) of
         * {@code field}, once both listings list the same items; {@code null},
         * with a difference, when they do not.
         */
        private Lists openLists(String what, String query, String field) throws Exception {
            MultiSearchResult legacyListed = legacyResult(query);
            ResultSet listed = search.runSearch(query);
            if (!check(items(legacyListed).equals(items(listed.engineOrder())), what + ": the listings differ before the list ("
                    + legacyListed.getLength() + " legacy items, " + listed.size() + " RCP items)")) {
                return null;
            }
            setLegacyResult(legacyListed);
            AtomicReference<MetadataValueSearchList> made = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> made.set(new MetadataValueSearchList(field)));
            List<?> values = (List<?>) declared(IPEDSearchList.class, "availableItems", made.get());
            List<String> rows = new ArrayList<>(values.size());
            for (Object value : values) {
                rows.add(value.toString());
            }
            ColumnValueList rcp = ColumnValueList.count(source, listed.engineOrder(), field);
            return new Lists(made.get(), values, rows, rcp);
        }

        /**
         * Values chosen in both lists, then "Filter": the legacy values
         * checked in the {@code selected} set of the list and its button
         * clicked; the RCP values put in the kept set of the column and its
         * filter in the slot. The listings, then the next lists of the column,
         * which check the values chosen. Unless {@code keep}, the filters of
         * the column are taken out again.
         */
        private void chooseInLists(String what, String query, String field, int[] pick, boolean keep)
                throws Exception {
            Lists both = openLists(what, query, field);
            if (both == null) {
                return;
            }
            Set<Object> selected = legacySelected(both.legacy());
            JButton filter = (JButton) declared(MetadataValueSearchList.class, "btFilter", both.legacy());
            SwingUtilities.invokeAndWait(() -> {
                selected.clear();
                for (int index : pick) {
                    selected.add(both.legacyValues().get(index));
                }
                filter.doClick();
            });
            Outcome legacy = legacyListing(query);
            Set<iped.rcp.core.metadata.ValueCount> chosen = listChoicesMemory.of(field);
            chosen.clear();
            for (int index : pick) {
                chosen.add(both.rcp().values().get(index));
            }
            ColumnFilters.set(state, both.rcp().filterOf(new ArrayList<>(chosen)));
            Outcome rcp = rcpListing(query);
            listChoices++;
            sameOutcomes(what, legacy, rcp, field, null);
            compareRemembered(what, query, field);
            if (!keep) {
                SwingUtilities.invokeAndWait(() -> TableHeaderFilterManager.get().removeFilter(field));
                ColumnFilters.remove(state, field);
            }
        }

        /**
         * The next lists of {@code field}, over the filtered listings, check
         * the same rows: the legacy rows whose value is in the legacy set of
         * the column, the RCP rows whose value is in its kept set; at least
         * one for a text, whose values keep their ords (the ranges of a number
         * are those of the new count, which the chosen range rarely is).
         */
        private void compareRemembered(String what, String query, String field) throws Exception {
            Lists both = openLists(what + ", the next list", query, field);
            if (both == null) {
                return;
            }
            Set<Object> selected = legacySelected(both.legacy());
            List<String> legacyChecked = new ArrayList<>();
            for (int i = 0; i < both.legacyValues().size(); i++) {
                if (selected.contains(both.legacyValues().get(i))) {
                    legacyChecked.add(both.legacyRows().get(i));
                }
            }
            Set<iped.rcp.core.metadata.ValueCount> chosen = listChoicesMemory.of(field);
            List<String> rcpChecked = new ArrayList<>();
            for (int i = 0; i < both.rcp().size(); i++) {
                if (chosen.contains(both.rcp().values().get(i))) {
                    rcpChecked.add(both.rcp().rowText(i));
                }
            }
            remembered++;
            check(legacyChecked.equals(rcpChecked), what + ": the next RCP list checks " + rcpChecked
                    + ", the next legacy list " + legacyChecked);
            if (!IndexItem.isNumeric(field)) {
                check(!rcpChecked.isEmpty(), what + ": the next list checks the values chosen");
            }
        }

        /**
         * "Empty" ({@code nonEmpty} false) or "Non empty" checked in both
         * lists: the legacy check item of the list clicked, the RCP filter of
         * the list in the slot; the listings; the next lists show it checked;
         * unchecked there, the filter goes and both list the same again.
         */
        private void presenceInLists(String what, String query, String field, boolean nonEmpty) throws Exception {
            Lists both = openLists(what, query, field);
            if (both == null) {
                return;
            }
            JCheckBoxMenuItem item = presenceItem(both.legacy(), nonEmpty);
            SwingUtilities.invokeAndWait(item::doClick);
            Outcome legacy = legacyListing(query);
            ColumnFilters.set(state, nonEmpty ? ColumnFilters.nonEmpty(source, field)
                    : ColumnFilters.empty(source, field));
            Outcome rcp = rcpListing(query);
            presences++;
            FieldValueMenu.Kind kind = nonEmpty ? FieldValueMenu.Kind.NON_EMPTY : FieldValueMenu.Kind.EMPTY;
            sameOutcomes(what, legacy, rcp, field, kind);
            if (legacy.failure() != null) {
                // DV-80: the legacy filter breaks every listing until it goes
                SwingUtilities.invokeAndWait(() -> TableHeaderFilterManager.get().removeFilter(field));
                ColumnFilters.remove(state, field);
                return;
            }
            Lists again = openLists(what + ", the next list", query, field);
            if (again == null) {
                return;
            }
            JCheckBoxMenuItem next = presenceItem(again.legacy(), nonEmpty);
            ColumnFilters filters = ColumnFilters.of(state);
            boolean rcpChecked = nonEmpty ? filters.isNonEmptyFilter(field) : filters.isEmptyFilter(field);
            check(next.isSelected() && rcpChecked, what + ": the next list shows it checked (legacy "
                    + next.isSelected() + ", RCP " + rcpChecked + ")");
            SwingUtilities.invokeAndWait(next::doClick);
            ColumnFilters.remove(state, field);
            Outcome legacyAfter = legacyListing(query);
            Outcome rcpAfter = rcpListing(query);
            sameOutcomes(what + ", unchecked", legacyAfter, rcpAfter, field, null);
            check(!TableHeaderFilterManager.get().isFieldFiltered(field) && !ColumnFilters.of(state).isFiltered(field),
                    what + ": unchecked, the column has no filter");
        }

        /**
         * The search box: the rows the legacy list keeps for a text typed
         * (its {@code FilteredList}, run by the key released in its field)
         * and the rows the RCP list keeps for it: a prefix of the first row,
         * the first letter in upper case (the search is case sensitive), the
         * start of a count and the empty text.
         */
        private void compareSearchBox(String what, Lists both) throws Exception {
            List<String> texts = new ArrayList<>();
            if (!both.legacyRows().isEmpty()) {
                String first = both.legacyRows().get(0);
                texts.add(first.substring(0, Math.min(2, first.length())));
                texts.add(first.substring(0, 1).toUpperCase(Locale.ROOT));
            }
            texts.add("(1");
            texts.add("");
            for (String text : texts) {
                List<String> legacy = legacySearch(both.legacy(), text);
                List<String> rcp = rowsAt(both.rcp(), both.rcp().matching(text));
                searchTexts++;
                check(legacy.equals(rcp), what + ": the search '" + text + "' keeps " + summary(rcp)
                        + " in the RCP list, " + summary(legacy) + " in the legacy one");
            }
        }

        /** The rows the legacy list shows once {@code text} is typed in its search field. */
        private static List<String> legacySearch(MetadataValueSearchList list, String text) throws Exception {
            JTextField field = (JTextField) declared(IPEDSearchList.class, "txFilter", list);
            JTable table = (JTable) declared(IPEDSearchList.class, "table", list);
            AtomicReference<TableModel> before = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                before.set(table.getModel());
                field.setText(text);
                KeyEvent released = new KeyEvent(field, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), 0,
                        KeyEvent.VK_A, 'a');
                for (KeyListener listener : field.getKeyListeners()) {
                    listener.keyReleased(released);
                }
            });
            if (!text.isEmpty()) {
                // the legacy search runs in a thread of its own and sets a new model on the EDT
                long deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();
                AtomicBoolean changed = new AtomicBoolean();
                while (!changed.get()) {
                    if (System.nanoTime() > deadline) {
                        throw new AssertionError("the legacy search of '" + text + "' set no model");
                    }
                    Thread.sleep(20);
                    SwingUtilities.invokeAndWait(() -> changed.set(table.getModel() != before.get()));
                }
            }
            List<Object> values = new ArrayList<>();
            SwingUtilities.invokeAndWait(() -> {
                TableModel model = table.getModel();
                for (int row = 0; row < model.getRowCount(); row++) {
                    values.add(model.getValueAt(row, 1));
                }
            });
            List<String> rows = new ArrayList<>(values.size());
            for (Object value : values) {
                rows.add(value.toString());
            }
            return rows;
        }

        private static List<String> rowsAt(ColumnValueList list, int[] indices) {
            List<String> rows = new ArrayList<>(indices.length);
            for (int index : indices) {
                rows.add(list.rowText(index));
            }
            return rows;
        }

        /** The {@code selected} set of a legacy list: the values checked, kept for the column. */
        @SuppressWarnings("unchecked")
        private static Set<Object> legacySelected(MetadataValueSearchList list) throws ReflectiveOperationException {
            return (Set<Object>) declared(IPEDSearchList.class, "selected", list);
        }

        /** The legacy check item "Empty" or "Non empty" at the top of a list ({@code MetadataValueSearchList.java:59-94}). */
        private static JCheckBoxMenuItem presenceItem(MetadataValueSearchList list, boolean nonEmpty)
                throws ReflectiveOperationException {
            JPopupMenu menu = (JPopupMenu) declared(MetadataValueSearchList.class, "menu", list);
            return (JCheckBoxMenuItem) menu.getComponent(nonEmpty ? 1 : 0);
        }

        private static Object declared(Class<?> type, String name, Object owner) throws ReflectiveOperationException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        }

        /** The size and the first rows of a list of rows, for a message. */
        private static String summary(List<String> rows) {
            return rows.size() + " rows " + rows.subList(0, Math.min(5, rows.size()));
        }

        // --------------------------------------------------------------
        // the timeline view (T224; inventories TB-08 and TB-18)

        /** The folders, which have time stamps: a search of the timeline legs. */
        private static final String FOLDERS = BasicProps.ISDIR + ":true";

        private int timelineLists;
        private int timelineChoices;

        /**
         * T224 (inventories TB-08 and TB-18, divergence DV-04): the timeline
         * view on in both, over the folders and over the search of the lists.
         * The list of the header of the time events counts the rows of the
         * view as the legacy list (each event of each row); the first event
         * chosen and "Filter", then the middle one, list the same rows of the
         * view as the legacy listing, every one with the event, as many as the
         * list counted; the first and the last events chosen list the same
         * rows, every one with one of them; the next list checks the same
         * values ({@link #chooseInLists}). Then the view goes off in both.
         */
        private void compareTimeline() throws Exception {
            clearFilters();
            setLegacyTimeline(true);
            search.setTimelineView(true);
            try {
                for (String query : List.of(FOLDERS, LIST_SEARCH)) {
                    clearFilters();
                    String what = "the timeline view over the search " + query;
                    Lists both = openLists(what + ", list of " + BasicProps.TIME_EVENT, query, BasicProps.TIME_EVENT);
                    if (both == null) {
                        continue;
                    }
                    ResultSet rows = search.getCurrent();
                    if (!check(rows.size() > 0 && rows.engineOrder().getItem(0) instanceof TimeItemId,
                            what + ": the RCP lists no row of the view")) {
                        continue;
                    }
                    timelineLists++;
                    List<String> rcpRows = rowsAt(both.rcp(), both.rcp().matching(""));
                    if (!check(both.legacyRows().equals(rcpRows), what + ": the RCP list of the time events "
                            + summary(rcpRows) + ", the legacy list " + summary(both.legacyRows()))) {
                        continue;
                    }
                    int values = both.rcp().size();
                    counts.put(what + ", list of the time events", values + " values over " + rows.size() + " rows");
                    List<int[]> picks = new ArrayList<>();
                    if (values > 0) {
                        picks.add(new int[] { 0 });
                    }
                    if (values > 2) {
                        picks.add(new int[] { values / 2 });
                    }
                    if (values > 1) {
                        picks.add(new int[] { 0, values - 1 });
                    }
                    for (int[] pick : picks) {
                        List<ValueCount> chosen = new ArrayList<>();
                        for (int index : pick) {
                            chosen.add(both.rcp().values().get(index));
                        }
                        String choice = what + ", the events " + Arrays.toString(pick);
                        chooseInLists(choice, query, BasicProps.TIME_EVENT, pick, true);
                        checkRowsOfEvents(choice, chosen);
                        SwingUtilities
                                .invokeAndWait(() -> TableHeaderFilterManager.get().removeFilter(BasicProps.TIME_EVENT));
                        ColumnFilters.remove(state, BasicProps.TIME_EVENT);
                        timelineChoices++;
                    }
                }
            } finally {
                setLegacyTimeline(false);
                search.setTimelineView(false);
                clearFilters();
            }
        }

        /**
         * The rows the RCP lists once the events {@code chosen} of the list of
         * the time events were filtered: rows of the view, every one with one
         * of the events, and, for one event, as many as the list counted.
         */
        private void checkRowsOfEvents(String what, List<ValueCount> chosen) throws IOException {
            MultiSearchResult rows = search.getCurrent().engineOrder();
            Set<String> events = new LinkedHashSet<>();
            for (ValueCount value : chosen) {
                events.add(value.getVal());
            }
            SortedSetDocValues groups = source.getLeafReader().getSortedSetDocValues(ExtraProperties.TIME_EVENT_GROUPS);
            int others = 0;
            for (int i = 0; i < rows.getLength(); i++) {
                if (!(rows.getItem(i) instanceof TimeItemId row) || Collections.disjoint(events,
                        Arrays.asList(row.getTimeEventValue(groups).split(MetadataAggregator.EVENT_SEPARATOR)))) {
                    others++;
                }
            }
            check(others == 0, what + ": " + others + " of the " + rows.getLength()
                    + " rows listed are not rows of the view with one of the events " + events);
            if (chosen.size() == 1) {
                check(rows.getLength() == chosen.get(0).getCount(), what + ": " + rows.getLength()
                        + " rows listed, the list counted " + chosen.get(0).getCount());
            }
            counts.put(what, rows.getLength() + " rows of the view with the events " + events);
        }

        /**
         * Switches the legacy timeline view as its toggle switches its state
         * ({@code TimelineListener.setTimelineTableView}), without the work of
         * the toggle on the legacy table (the columns moved, the sort keys,
         * the listing of {@code App}): the harness lists itself.
         */
        private void setLegacyTimeline(boolean on) throws ReflectiveOperationException {
            Field enabled = TimelineListener.class.getDeclaredField("timelineViewEnabled");
            enabled.setAccessible(true);
            enabled.setBoolean(timeline, on);
        }

        // --------------------------------------------------------------
        // helpers

        private void setLegacyResult(MultiSearchResult result) throws ReflectiveOperationException {
            Field field = App.class.getDeclaredField("ipedResult");
            field.setAccessible(true);
            field.set(app, result);
        }

        private static List<IItemId> items(MultiSearchResult result) {
            List<IItemId> items = new ArrayList<>(result.getLength());
            for (int i = 0; i < result.getLength(); i++) {
                items.add(result.getItem(i));
            }
            return items;
        }

        private boolean check(boolean condition, String message) {
            if (!condition) {
                mismatchCount++;
                if (mismatches.size() < MAX_REPORTED) {
                    mismatches.add(message);
                }
            }
            return condition;
        }

        private static Field staticField(Class<?> type, String name) throws NoSuchFieldException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }

    /** A legacy query filterer of the categories, set by the harness (registered before the header, as in App). */
    private static final class SwitchableQueryFilterer implements IQueryFilterer {

        volatile Query query;

        @Override
        public Query getQuery() {
            return query;
        }

        @Override
        public List<IFilter> getDefinedFilters() {
            return List.of();
        }

        @Override
        public boolean hasFilters() {
            return query != null;
        }

        @Override
        public boolean hasFiltersApplied() {
            return query != null;
        }

        @Override
        public void clearFilter() {
            query = null;
        }
    }

    /**
     * The legacy duplicates filterer ({@code App.DuplicatesFilterer}), switched
     * by the harness instead of the check box.
     */
    private static final class SwitchableResultSetFilterer implements IResultSetFilterer {

        private final IResultSetFilter filter;
        volatile boolean enabled;

        SwitchableResultSetFilterer(IResultSetFilter filter) {
            this.filter = filter;
        }

        @Override
        public IFilter getFilter() {
            return enabled ? filter : null;
        }

        @Override
        public List<IFilter> getDefinedFilters() {
            return enabled ? List.of(filter) : List.of();
        }

        @Override
        public boolean hasFilters() {
            return enabled;
        }

        @Override
        public boolean hasFiltersApplied() {
            return enabled;
        }

        @Override
        public void clearFilter() {
            enabled = false;
        }
    }
}
