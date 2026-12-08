package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JTable;
import javax.swing.SwingUtilities;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field.Store;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedNumericDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.app.ui.App;
import iped.app.ui.ResultTableModel;
import iped.app.ui.columns.ColumnsManager;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.localization.CategoryLocalization;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.engine.task.ThumbTask;
import iped.localization.LocaleResolver;
import iped.localization.LocalizedProperties;
import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;
import iped.rcp.core.items.CellText;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.search.ResultSorter;

/**
 * T186 (inventory TB-16): the text of every cell of the results table
 * ({@link CellText}, as {@code ResultsTablePart} fills its rows) against the
 * legacy {@code ResultTableModel.getValueAt}, the oracle, in English and in
 * Portuguese, over the case copy:
 * <ol>
 * <li>the default columns over a sample of the listing (the first rows and
 * rows spread over the whole case): the row number, the score, the bookmarks,
 * the name, the size, the category, the four dates of a file, the time
 * stamps and events and the others of the default layout, each row read as
 * the table reads it ({@link CellText#storedFields} of the columns);</li>
 * <li>every stored field of the documents of the sample, of items with
 * several values in each multi-valued field of the index (more than 10
 * included), of items with a thumbnail (binary values only) and of
 * bookmarked items;</li>
 * <li>the rows of the timeline view of part of the sample, with their own time
 * stamps and events;</li>
 * <li>synthetic documents shown by the legacy model in place of the document of
 * a row (its private {@code doc} of the last row read): an item of a FAT file
 * system, which the case copy does not have, numbers sorted and formatted, a
 * number that is no number, binary values, categories, padded and multiple
 * dates, a text that is no date, ten and twelve values;</li>
 * <li>the names of the result of a name query, with hits, whose legacy cell
 * is the highlighted HTML fragment: its text without the tags, with the
 * entities decoded once, as the label shows it (DV-76: the legacy compares the
 * escaped text in the type-to-find);</li>
 * <li>in the English leg, over the whole listing, the items of one stored value
 * of the name, extension, type, path, hash and deleted columns whose cell text
 * differs from that value, the text of the cell before T186: the type-to-find
 * compares the cell text, and finds the same rows as before where none
 * differs.</li>
 * </ol>
 * The legacy model reads the case through the {@code App} singleton, a
 * {@code JFrame} created here and never shown, so the comparison needs a
 * display (skipped without one) and runs in a child JVM per language, whose
 * only case is the copy, opened on the plain engine ({@link PlainEngineCase},
 * task T201). Test code is outside FR-031 (research R17). Needs
 * {@code -Dcase.dir} (a disposable copy of the reference case); skipped
 * without it.
 */
class CellTextParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CellTextParityTest.class);

    static final String RESULT_LINE = "T186-CELL-TEXT ";
    static final String SKIP_LINE = "T186-CELL-SKIP ";
    static final String FAILED_LINE = "T186-CELL-FAILED ";

    private static final long CHILD_TIMEOUT_MINUTES = 20;

    @Test
    void theCellsShowTheTextOfTheLegacyModelInEnglish() throws Exception {
        compare("en");
    }

    @Test
    void theCellsShowTheTextOfTheLegacyModelInPortuguese() throws Exception {
        compare("pt-BR");
    }

    private static void compare(String language) throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the cell text parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, language);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RESULT_LINE).map(line -> line.substring(RESULT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T186 cell text (" + language + "): " + result);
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
                out.println(SKIP_LINE + "no display: the legacy ResultTableModel reads the case through the App frame");
                System.exit(0);
            }
            int status = 0;
            IPEDMultiSource source = null;
            try {
                // the engine temporary folder of this JVM is deleted once it ended (task T201)
                source = PlainEngineCase.open(List.of(args[0]));
                Comparison comparison = new Comparison(source, args[1]);
                // a thread of its own, started once the language is set: the
                // number format of LocalizedFormat is made once per thread
                AtomicReference<Object> outcome = new AtomicReference<>();
                Thread thread = new Thread(() -> {
                    try {
                        outcome.set(comparison.run());
                    } catch (Throwable e) {
                        outcome.set(e);
                    }
                }, "T186 comparison");
                thread.start();
                thread.join();
                if (outcome.get() instanceof Throwable failure) {
                    throw failure;
                }
                out.println(RESULT_LINE + outcome.get());
            } catch (Throwable e) {
                LOGGER.error("Cell text comparison failed", e);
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

    /** The legacy model and the RCP cell texts over the same case, rows and columns. */
    private static final class Comparison {

        /** Rows of the sample from the start of the listing, and rows spread over the rest. */
        static final int FIRST_ROWS = 150;
        static final int SPREAD_ROWS = 350;

        /** Items per multi-valued field with 2 to 10 values, and with more than 10. */
        static final int FEW_VALUES_ITEMS = 2;
        static final int MANY_VALUES_ITEMS = 3;

        /** Items with a thumbnail, bookmarked items, rows of the timeline view, names of the name query. */
        static final int THUMB_ITEMS = 3;
        static final int BOOKMARKED_ITEMS = 20;
        static final int TIMELINE_ITEMS = 60;
        static final int NAME_ROWS = 300;

        static final int MAX_REPORTED = 25;

        /** Synthetic fields of each kind (registered in this JVM only). */
        static final String TEXT = "t186:text";
        static final String LONG = "t186:long";
        static final String DOUBLE = "t186:double";
        static final String BINARY = "t186:binary";

        private static final Pattern TAG = Pattern.compile("<[^>]*>");
        private static final Pattern ENTITY = Pattern.compile("&(quot|amp|lt|gt);");

        private final IPEDMultiSource source;
        private final String language;

        private App app;
        private ResultTableModel model;
        private CellText text;

        private final List<String> mismatches = new ArrayList<>();
        private int mismatchCount;
        private final Map<String, Integer> cells = new LinkedHashMap<>();
        private final Map<String, Integer> kinds = new TreeMap<>();
        private final Map<String, String> examples = new TreeMap<>();

        Comparison(IPEDMultiSource source, String language) {
            this.source = source;
            this.language = language;
        }

        String run() throws Exception {
            useLanguage();
            openLegacyModel();
            text = CellText.create();
            checkTheLanguage();

            MultiSearchResult listing = new IPEDSearcher(source, "").multiSearch();
            List<IItemId> sample = sample(listing);
            compareRows("default columns", sample, defaultColumns());

            List<IItemId> wide = new ArrayList<>(sample);
            Map<String, Integer> multi = multiValuedItems(wide);
            int thumbs = addHits(wide, new TermQuery(new Term(ThumbTask.HAS_THUMB, Boolean.TRUE.toString())),
                    THUMB_ITEMS);
            int bookmarked = addBookmarked(wide, listing);
            compareEveryStoredField("every stored field", wide);

            compareTimeline(sample.subList(0, Math.min(TIMELINE_ITEMS, sample.size())));
            compareSynthetic(listing.getItem(0));
            int withHits = compareNamesWithHits(sample);
            // the same for every language: counted once
            String unchanged = "en".equals(language) ? "; over the " + listing.getLength()
                    + " items of the listing, cells of one stored value whose text changed with T186 "
                    + changedSingleValueTexts(listing) : "";

            if (mismatchCount > 0) {
                throw new AssertionError(mismatchCount + " cells differ from the legacy model (" + language + "):\n"
                        + String.join("\n", mismatches));
            }
            return "language " + language + " (JVM default " + Locale.getDefault().toLanguageTag() + ", dates '"
                    + iped.rcp.core.i18n.Messages.getString(CellText.DATE_FORMAT_KEY, new Object[0]) + "', FAT '"
                    + iped.rcp.core.i18n.Messages.getString(CellText.FAT_DATE_FORMAT_KEY, new Object[0])
                    + "'): cells equal to "
                    + "ResultTableModel.getValueAt " + cells + "; " + multi.size() + " multi-valued fields with items ("
                    + multi.values().stream().mapToInt(Integer::intValue).sum() + " items), " + thumbs
                    + " items with thumbnails, " + bookmarked + " bookmarked items, " + withHits
                    + " names with hits; kinds " + kinds + "; examples " + examples + unchanged;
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
        private void useLanguage() throws ReflectiveOperationException {
            System.setProperty(LocaleResolver.LOCALE_SYS_PROP, language);
            iped.rcp.core.i18n.Messages.reset();
            iped.app.ui.Messages.resetLocale();
            // made in the language of the case while it opened, if used then
            for (String name : List.of("map", "invertedMap")) {
                ((Map<?, ?>) staticField(LocalizedProperties.class, name).get(null)).clear();
            }
            staticField(CategoryLocalization.class, "instance").set(null, null);
        }

        private void checkTheLanguage() throws IOException {
            Locale locale = Locale.forLanguageTag(language);
            Properties catalog = UiLocale.catalog("iped-desktop-messages", locale);
            for (String key : List.of(CellText.DATE_FORMAT_KEY, CellText.FAT_DATE_FORMAT_KEY, CellText.ERROR_KEY)) {
                // as the legacy Messages.getString formats a text without arguments
                String expected = UiLocale.format(catalog, key);
                String rcp = iped.rcp.core.i18n.Messages.getString(key, new Object[0]);
                check(expected.equals(rcp), "the RCP catalog gives '" + rcp + "' for " + key);
                check(expected.equals(iped.app.ui.Messages.getString(key)),
                        "the legacy catalog gives '" + iped.app.ui.Messages.getString(key) + "' for " + key);
            }
            examples.put("category Documents", CategoryLocalization.getInstance().getLocalizedCategory("Documents"));
        }

        /**
         * The legacy model over the case: {@code App.appCase} is the source
         * (set after the {@code ColumnsManager} is made, so it reads no saved
         * column layout), the query of the listing ({@code MatchAllDocsQuery},
         * no hit in a name) and a table without sorter for the row numbers.
         */
        private void openLegacyModel() throws Exception {
            ColumnsManager.getInstance();
            app = App.get();
            app.appCase = source;
            app.setQuery(new MatchAllDocsQuery());
            AtomicReference<JTable> table = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> table.set(new JTable()));
            Field resultsTable = App.class.getDeclaredField("resultsTable");
            resultsTable.setAccessible(true);
            resultsTable.set(app, table.get());
            model = new ResultTableModel();
            MetadataUtil.setMetadataType(TEXT, String.class);
            MetadataUtil.setMetadataType(LONG, Long.class);
            MetadataUtil.setMetadataType(DOUBLE, Double.class);
        }

        private void setLegacyResult(MultiSearchResult result) throws ReflectiveOperationException {
            Field field = App.class.getDeclaredField("ipedResult");
            field.setAccessible(true);
            field.set(app, result);
        }

        /** The columns of the legacy model: its own {@code updateCols} over {@code fields}. */
        private void setLegacyColumns(List<String> legacyFields) {
            List<String> loaded = ColumnsManager.getInstance().getLoadedFields();
            loaded.clear();
            loaded.addAll(legacyFields);
            model.updateCols();
        }

        /** The default columns of the legacy table ({@code ColumnsManager.defaultFields}). */
        private static List<String> defaultColumns() {
            return FieldGroups.DEFAULT_FIELDS;
        }

        // --------------------------------------------------------------
        // the items

        private static List<IItemId> sample(MultiSearchResult listing) {
            Set<IItemId> rows = new LinkedHashSet<>();
            int length = listing.getLength();
            for (int i = 0; i < Math.min(FIRST_ROWS, length); i++) {
                rows.add(listing.getItem(i));
            }
            for (int i = 0; i < SPREAD_ROWS && length > 0; i++) {
                rows.add(listing.getItem((int) ((long) i * length / SPREAD_ROWS)));
            }
            return new ArrayList<>(rows);
        }

        /**
         * Adds items with 2 to 10 values and with more than 10 values of each
         * multi-valued field of the index (sorted-set and sorted-numeric doc
         * values).
         *
         * @return the items added per field
         */
        private Map<String, Integer> multiValuedItems(List<IItemId> items) throws IOException {
            Map<String, Integer> added = new TreeMap<>();
            Set<IItemId> present = new LinkedHashSet<>(items);
            IndexReader reader = source.getReader();
            for (FieldInfo info : FieldInfos.getMergedFieldInfos(reader)) {
                DocValuesType type = info.getDocValuesType();
                if (type != DocValuesType.SORTED_SET && type != DocValuesType.SORTED_NUMERIC) {
                    continue;
                }
                int few = 0;
                int many = 0;
                scan: for (LeafReaderContext leaf : reader.leaves()) {
                    DocIdSetIterator values;
                    if (type == DocValuesType.SORTED_SET) {
                        values = leaf.reader().getSortedSetDocValues(info.name);
                    } else {
                        values = leaf.reader().getSortedNumericDocValues(info.name);
                    }
                    if (values == null) {
                        continue;
                    }
                    for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
                        int count = count(values);
                        boolean wanted = count > CellText.MAX_VALUES ? many < MANY_VALUES_ITEMS
                                : count > 1 && few < FEW_VALUES_ITEMS;
                        if (!wanted) {
                            continue;
                        }
                        IItemId item = itemOf(leaf.docBase + doc);
                        if (item != null && present.add(item)) {
                            items.add(item);
                            added.merge(info.name, 1, Integer::sum);
                            if (count > CellText.MAX_VALUES) {
                                many++;
                            } else {
                                few++;
                            }
                        }
                        if (many >= MANY_VALUES_ITEMS && few >= FEW_VALUES_ITEMS) {
                            break scan;
                        }
                    }
                }
            }
            return added;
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

        /** Adds up to {@code max} items of the documents {@code query} hits. */
        private int addHits(List<IItemId> items, Query query, int max) throws IOException {
            int added = 0;
            for (ScoreDoc hit : source.getSearcher().search(query, max * 4).scoreDocs) {
                IItemId item = itemOf(hit.doc);
                if (item != null && !items.contains(item) && added < max) {
                    items.add(item);
                    added++;
                }
            }
            return added;
        }

        private int addBookmarked(List<IItemId> items, MultiSearchResult listing) {
            Set<String> names = source.getMultiBookmarks().getBookmarkSet();
            if (names.isEmpty()) {
                return 0;
            }
            int added = 0;
            for (IItemId item : source.getMultiBookmarks().filterBookmarks(listing, names).getIterator()) {
                if (added >= BOOKMARKED_ITEMS) {
                    break;
                }
                if (!items.contains(item)) {
                    items.add(item);
                    added++;
                }
            }
            return added;
        }

        // --------------------------------------------------------------
        // the comparisons

        /** {@code columns} in the rows of {@code items}, read as the table reads them. */
        private void compareRows(String pass, List<IItemId> items, List<String> columns) throws Exception {
            MultiSearchResult rows = result(items);
            setLegacyResult(rows);
            setLegacyColumns(legacyFields(columns));
            Set<String> load = CellText.storedFields(columns);
            for (int row = 0; row < rows.getLength(); row++) {
                IItemId item = rows.getItem(row);
                Document doc = source.getReader().document(source.getLuceneId(item), load);
                compareRow(pass, rows, row, doc, columns);
            }
        }

        /** Every stored field of each item, as columns, each row read with them. */
        private void compareEveryStoredField(String pass, List<IItemId> items) throws Exception {
            MultiSearchResult rows = result(items);
            setLegacyResult(rows);
            for (int row = 0; row < rows.getLength(); row++) {
                IItemId item = rows.getItem(row);
                int luceneId = source.getLuceneId(item);
                Set<String> stored = new LinkedHashSet<>();
                for (IndexableField field : source.getReader().document(luceneId).getFields()) {
                    stored.add(field.name());
                }
                List<String> columns = new ArrayList<>(List.of(ResultSorter.FIELD_SCORE, ResultSorter.FIELD_BOOKMARK));
                columns.addAll(stored);
                setLegacyColumns(legacyFields(columns));
                Document doc = source.getReader().document(luceneId, CellText.storedFields(columns));
                compareRow(pass, rows, row, doc, columns);
            }
        }

        /** The rows of the timeline view of {@code items}, in the default columns. */
        private void compareTimeline(List<IItemId> items) throws Exception {
            MultiSearchResult expanded = new TimelineResults(source).expandTimestamps(result(items));
            int timeRows = 0;
            for (int row = 0; row < expanded.getLength(); row++) {
                if (expanded.getItem(row) instanceof TimeItemId) {
                    timeRows++;
                }
            }
            check(timeRows > 0, "the timeline view of " + items.size() + " items has no row");
            List<String> columns = defaultColumns();
            setLegacyResult(expanded);
            setLegacyColumns(legacyFields(columns));
            Set<String> load = CellText.storedFields(columns);
            for (int row = 0; row < expanded.getLength(); row++) {
                IItemId item = expanded.getItem(row);
                Document doc = source.getReader().document(source.getLuceneId(item), load);
                compareRow("timeline view", expanded, row, doc, columns);
            }
        }

        /**
         * One row in both: the row number, then each column; the RCP side as
         * {@code ResultsTablePart.fillRow}: the score of the row, the
         * bookmarks of the item, the text of an index field.
         */
        private void compareRow(String pass, MultiSearchResult rows, int row, Document doc, List<String> columns) {
            IItemId item = rows.getItem(row);
            compareCell(pass, row, "#", String.valueOf(model.getValueAt(row, 0)), CellText.rowNumber(row), null);
            for (int col = 0; col < columns.size(); col++) {
                String field = columns.get(col);
                String legacy = String.valueOf(model.getValueAt(row, col + ResultTableModel.fixedCols.length));
                String rcp;
                if (ResultSorter.FIELD_SCORE.equals(field)) {
                    rcp = CellText.score(rows.getScore(row));
                } else if (ResultSorter.FIELD_BOOKMARK.equals(field)) {
                    rcp = CellText.bookmarks(source.getMultiBookmarks().getBookmarkList(item));
                } else {
                    rcp = text.of(item, doc, field);
                }
                compareCell(pass, row, field, legacy, rcp, doc);
            }
        }

        private void compareCell(String pass, int row, String field, String legacy, String rcp, Document doc) {
            cells.merge(pass, 1, Integer::sum);
            if (!legacy.equals(rcp)) {
                mismatchCount++;
                if (mismatches.size() < MAX_REPORTED) {
                    mismatches.add(pass + ", row " + row + ", " + field + ": legacy '" + cut(legacy) + "', RCP '"
                            + cut(rcp) + "'");
                }
                return;
            }
            classify(field, legacy, doc);
        }

        /** Counts the kinds of cells compared, with an example of each. */
        private void classify(String field, String cell, Document doc) {
            if (cell.isEmpty() || doc == null) {
                return;
            }
            String kind = null;
            if (cell.equals(CellText.error())) {
                kind = "error";
            } else if (CellText.FILE_DATES.contains(field)) {
                kind = BasicProps.ACCESSED.equals(field) && doc.get(CellText.IN_FAT_FS) != null ? "FAT access date"
                        : "file date";
            } else if (BasicProps.CATEGORY.equals(field)) {
                kind = "category";
            } else if (cell.endsWith(CellText.CUT_MARK) && doc.getValues(field).length > CellText.MAX_VALUES) {
                kind = "cut after 10 values";
            } else if (doc.getValues(field).length == 0 && doc.getBinaryValues(field).length > 0) {
                kind = "binary";
            } else if (iped.engine.task.index.IndexItem.isNumeric(field)) {
                kind = doc.getValues(field).length > 1 ? "several numbers" : "number";
            } else if (doc.getValues(field).length > 1) {
                kind = "several values";
            }
            if (kind != null) {
                kinds.merge(kind, 1, Integer::sum);
                examples.putIfAbsent(kind, field + "=" + cut(cell));
            }
        }

        /**
         * Synthetic documents in place of the document of a row: the legacy
         * model reads the document of a row only when the row changes, so its
         * private {@code doc} of the last row read is the one it shows. The RCP
         * side reads them as the table reads a row: only the stored fields of
         * the columns ({@link CellText#storedFields}), the FAT mark coming with
         * the access date.
         */
        private void compareSynthetic(IItemId item) throws Exception {
            MultiSearchResult rows = result(List.of(item));
            setLegacyResult(rows);
            int luceneId = source.getLuceneId(item);
            Field docField = ResultTableModel.class.getDeclaredField("doc");
            docField.setAccessible(true);
            Field lastDocRead = ResultTableModel.class.getDeclaredField("lastDocRead");
            lastDocRead.setAccessible(true);
            int row = 0;
            for (Document synthetic : syntheticDocuments()) {
                List<String> columns = new ArrayList<>();
                for (IndexableField field : synthetic.getFields()) {
                    if (!columns.contains(field.name()) && !CellText.IN_FAT_FS.equals(field.name())) {
                        columns.add(field.name());
                    }
                }
                setLegacyColumns(legacyFields(columns));
                docField.set(model, synthetic);
                lastDocRead.setInt(model, luceneId);
                Set<String> load = CellText.storedFields(columns);
                Document read = new Document();
                for (IndexableField field : synthetic.getFields()) {
                    if (load.contains(field.name())) {
                        read.add(field);
                    }
                }
                for (int col = 0; col < columns.size(); col++) {
                    String field = columns.get(col);
                    String legacy = String.valueOf(model.getValueAt(0, col + ResultTableModel.fixedCols.length));
                    compareCell("synthetic documents", row, field, legacy, text.of(item, read, field), read);
                }
                row++;
            }
            // the next row read is read from the index again
            lastDocRead.setInt(model, -1);
        }

        private List<Document> syntheticDocuments() {
            String iso = "2019-03-10T14:05:09Z";
            List<Document> docs = new ArrayList<>();

            Document fat = new Document();
            for (String date : CellText.FILE_DATES) {
                fat.add(new StringField(date, iso, Store.YES));
            }
            fat.add(new StringField(CellText.IN_FAT_FS, Boolean.TRUE.toString(), Store.YES));
            docs.add(fat);

            Document dates = new Document();
            dates.add(new StringField(BasicProps.CREATED, "  " + iso + "  ", Store.YES));
            dates.add(new StringField(BasicProps.MODIFIED, "unknown", Store.YES));
            dates.add(new StringField(BasicProps.CHANGED, "2020-01-01T00:00:00Z", Store.YES));
            dates.add(new StringField(BasicProps.CHANGED, iso, Store.YES));
            dates.add(new StringField(BasicProps.ACCESSED, "", Store.YES));
            docs.add(dates);

            Document values = new Document();
            for (String value : List.of("b", "A", "c", "á", "a", "Ç", "ç", "z", "Z", "é", "E", "e")) {
                values.add(new StringField(TEXT, value, Store.YES));
            }
            for (String value : List.of("1234567", "-5", "20", "3.5", "1E3", "0", "-0.25", "999", "1000", "12",
                    "123456789012")) {
                values.add(new StringField(LONG, value, Store.YES));
            }
            for (String value : List.of("1234.25", "0.5", "1E-7", "-3")) {
                values.add(new StringField(DOUBLE, value, Store.YES));
            }
            values.add(new StringField(BasicProps.NAME, "  a&b <c> \"d\"  ", Store.YES));
            docs.add(values);

            Document ten = new Document();
            for (int i = 10; i >= 1; i--) {
                ten.add(new StringField(TEXT, "v" + i, Store.YES));
            }
            ten.add(new StringField(DOUBLE, "abc", Store.YES));
            ten.add(new StoredField(BINARY, new BytesRef(new byte[] { 0x0a, (byte) 0xff, 0x00 })));
            ten.add(new StoredField(BINARY, new BytesRef(new byte[] { 0x7f })));
            for (String category : List.of("Spreadsheets", "Documents", "T186 Unknown", "Emails")) {
                ten.add(new StringField(BasicProps.CATEGORY, category, Store.YES));
            }
            ten.add(new StringField(BasicProps.LENGTH, "1234567", Store.YES));
            docs.add(ten);
            return docs;
        }

        /**
         * The names of the result of a name query: the legacy cell of a name
         * with hits is the highlighted HTML fragment of the name; its text
         * without the tags, with the entities decoded once, as the label
         * shows it, is the text of the RCP cell (the table paints the hits
         * over it).
         *
         * @return the names with hits compared
         */
        private int compareNamesWithHits(List<IItemId> sample) throws Exception {
            String word = nameWord(sample);
            if (word == null) {
                return 0;
            }
            IPEDSearcher searcher = new IPEDSearcher(source, BasicProps.NAME + ":" + word);
            MultiSearchResult hits = searcher.multiSearch();
            List<IItemId> items = new ArrayList<>();
            for (int i = 0; i < Math.min(NAME_ROWS, hits.getLength()); i++) {
                items.add(hits.getItem(i));
            }
            MultiSearchResult rows = result(items);
            app.setQuery(searcher.getQuery());
            int withHits = 0;
            try {
                setLegacyResult(rows);
                List<String> columns = List.of(BasicProps.NAME);
                setLegacyColumns(columns);
                Set<String> load = CellText.storedFields(columns);
                for (int row = 0; row < rows.getLength(); row++) {
                    IItemId item = rows.getItem(row);
                    Document doc = source.getReader().document(source.getLuceneId(item), load);
                    String legacy = String.valueOf(model.getValueAt(row, ResultTableModel.fixedCols.length));
                    if (legacy.startsWith("<html>")) {
                        withHits++;
                        legacy = shownText(legacy);
                    }
                    compareCell("names with hits of name:" + word, row, BasicProps.NAME, legacy,
                            text.of(item, doc, BasicProps.NAME), doc);
                }
            } finally {
                app.setQuery(new MatchAllDocsQuery());
            }
            check(withHits > 0, "no name of the result of name:" + word + " has a hit in the legacy model");
            return withHits;
        }

        /** A word of 4 letters or more from a name of the sample. */
        private String nameWord(List<IItemId> sample) throws IOException {
            Pattern letters = Pattern.compile("[A-Za-z]{4,}");
            for (IItemId item : sample) {
                String name = source.getReader().document(source.getLuceneId(item), Set.of(BasicProps.NAME))
                        .get(BasicProps.NAME);
                Matcher matcher = name == null ? null : letters.matcher(name);
                if (matcher != null && matcher.find()) {
                    return matcher.group().toLowerCase(Locale.ROOT);
                }
            }
            return null;
        }

        /** The text an HTML label shows: the tags removed, the entities decoded once. */
        private static String shownText(String html) {
            String plain = TAG.matcher(html).replaceAll("");
            Matcher entity = ENTITY.matcher(plain);
            StringBuilder shown = new StringBuilder();
            while (entity.find()) {
                String decoded = switch (entity.group(1)) {
                    case "quot" -> "\"";
                    case "amp" -> "&";
                    case "lt" -> "<";
                    default -> ">";
                };
                entity.appendReplacement(shown, Matcher.quoteReplacement(decoded));
            }
            entity.appendTail(shown);
            return shown.toString();
        }

        /**
         * The text columns the type-to-find searches most, over the whole
         * listing: per field, the items of one stored value whose cell text
         * differs from that value, the text of the cell before T186 (the RCP
         * joined the values as they were). With none, the type-to-find finds
         * the same rows as before T186 in these columns (the Aceite of T186);
         * the cell texts themselves are compared with the legacy model above.
         */
        private Map<String, Integer> changedSingleValueTexts(MultiSearchResult listing) throws IOException {
            List<String> fields = List.of(BasicProps.NAME, BasicProps.EXT, BasicProps.TYPE, BasicProps.PATH,
                    BasicProps.HASH, BasicProps.DELETED);
            Set<String> load = CellText.storedFields(fields);
            Map<String, Integer> changed = new TreeMap<>();
            for (int row = 0; row < listing.getLength(); row++) {
                IItemId item = listing.getItem(row);
                Document doc = source.getReader().document(source.getLuceneId(item), load);
                for (String field : fields) {
                    String[] values = doc.getValues(field);
                    if (values.length == 1) {
                        changed.merge(field, values[0].equals(text.of(item, doc, field)) ? 0 : 1, Integer::sum);
                    }
                }
            }
            return changed;
        }

        // --------------------------------------------------------------
        // helpers

        private static MultiSearchResult result(List<IItemId> items) {
            IItemId[] ids = items.toArray(new IItemId[0]);
            float[] scores = new float[ids.length];
            for (int i = 0; i < ids.length; i++) {
                scores[i] = 1f / (i + 1);
            }
            return new MultiSearchResult(ids, scores);
        }

        /** The fields of the legacy columns: its own names of the score and bookmark columns. */
        private static List<String> legacyFields(List<String> columns) {
            List<String> legacy = new ArrayList<>(columns.size());
            for (String column : columns) {
                if (ResultSorter.FIELD_SCORE.equals(column)) {
                    legacy.add(ResultTableModel.SCORE_COL);
                } else if (ResultSorter.FIELD_BOOKMARK.equals(column)) {
                    legacy.add(ResultTableModel.BOOKMARK_COL);
                } else {
                    legacy.add(column);
                }
            }
            return Collections.unmodifiableList(legacy);
        }

        private static String cut(String value) {
            return value.length() > 160 ? value.substring(0, 160) + "...(" + value.length() + " chars)" : value;
        }

        private static Field staticField(Class<?> type, String name) throws NoSuchFieldException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        private static void check(boolean condition, String message) {
            if (!condition) {
                throw new AssertionError(message);
            }
        }
    }
}
