package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.mime.MediaType;
import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.data.IItemReader;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.Item;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.localization.LocaleResolver;
import iped.localization.LocalizedProperties;
import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;
import iped.properties.MediaTypes;
import iped.rcp.viewers.meta.MetadataCells;
import iped.rcp.viewers.meta.MetadataCells.Cell;
import iped.rcp.viewers.meta.MetadataCells.Column;
import iped.rcp.viewers.meta.MetadataCells.Emoji;
import iped.rcp.viewers.meta.MetadataCells.Hit;
import iped.rcp.viewers.meta.MetadataCells.Palette;
import iped.rcp.viewers.meta.MetadataCells.TabCells;
import iped.rcp.viewers.meta.MetadataRows;
import iped.rcp.viewers.meta.MetadataRows.Page;
import iped.rcp.viewers.meta.MetadataRows.Row;
import iped.rcp.viewers.meta.MetadataRows.Tab;
import iped.utils.EmojiUtil;
import iped.utils.LocalizedFormat;
import iped.utils.UiUtil;
import iped.viewers.MetadataViewer;

/**
 * T131 (inventory VW-32 and MD-04; decision DS-10 (b) of the user, 2026-12-08)
 * — the rows of the item metadata viewer in SWT/JFace against the live legacy
 * oracle: the {@code generatePreview} of the legacy {@code MetadataViewer}
 * itself, called by reflection on an instance made without its constructor
 * (which builds a {@code JFXPanel} and starts JavaFX), with the fields the
 * constructor would have set — {@code df}, {@code dateFormat} and
 * {@code comparator} — set by hand, and {@code isNumeric} as the legacy UI
 * answered it ({@code IndexItem.isNumeric}, {@code ViewerController.java:97-100}).
 *
 * <p>
 * For each tab of each item, the HTML the legacy viewer wrote is read back into
 * rows — the title of its table (or no table), and per row the name, the value
 * and whether it was collapsed, with the {@code [N chars]} and the summary of a
 * collapsed value — and compared with the {@link MetadataRows} of the same
 * item, cell by cell. In both, an emoji sequence the legacy page replaced by an
 * image is a token with the key of its image: on the legacy side the
 * {@code <img class="e…">} of {@code EmojiUtil}, on the RCP side the runs the
 * painter draws as images ({@link Emoji#runs}). The legacy page went through a
 * UTF-8 encoding (a lone surrogate became {@code ?}; the RCP rows do it too)
 * and, when it had an emoji, through the line reader of {@code EmojiUtil},
 * which wrote the line breaks of the platform: the line breaks are compared
 * normalized (the page showed them as spaces anyway). A tab the legacy
 * generation failed (a numeric metadata value that is no number, an element
 * {@code null} in a collection) fails the RCP rows with the same exception.
 *
 * <p>
 * The items: at least 50 of the case copy ({@code -Dcase.dir}), from queries
 * over several types (images, PDF, HTML, text, archives, folders, carved,
 * deleted, subitems...) and spread over the whole listing, and synthetic items
 * for what the case lacks — emoji (a family with zero-width joiners, a flag, a
 * heart with a variation selector, a keycap, an emoji cut by the summary of a
 * collapsed value), {@code byte[]} attributes, multi-valued numbers and dates,
 * an empty value, a lone surrogate, line breaks, markup, a metadata entry, an
 * item without metadata, one with only the metadata the preview ignores, and
 * the two failures. Each language leg (English, Portuguese) runs in a child JVM
 * ({@link ChildJvm}) whose only case is the copy, opened on the plain engine
 * ({@link PlainEngineCase}): the legacy viewer catalog is loaded once per JVM,
 * in the language of that moment, and the numeric fields are those of the
 * first case a JVM opens. The child reads no item content (only the index).
 *
 * <p>
 * The other legs need no case: the hits of the highlight terms against the
 * rules of the legacy {@code HtmlViewer.highlightNode}, the cell colors against
 * the legacy {@code UiUtil.mix} formula, the emoji runs and the cells of a tab.
 * Test code is outside FR-031 (research R17).
 */
class MetadataRowsParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataRowsParityTest.class);

    static final String RESULT_LINE = "T131-METADATA-ROWS "; //$NON-NLS-1$
    static final String SKIP_LINE = "T131-METADATA-SKIP "; //$NON-NLS-1$
    static final String FAILED_LINE = "T131-METADATA-FAILED "; //$NON-NLS-1$

    private static final long CHILD_TIMEOUT_MINUTES = 15;

    /** The emoji of the synthetic items. */
    static final String GRINNING = "😀"; // 1f600
    static final String FAMILY = "👨‍👩‍👧"; // 1f468 200d 1f469 200d 1f467
    static final String FLAG_BR = "🇧🇷"; // 1f1e7 1f1f7
    static final String HEART = "❤️"; // 2764 fe0f
    static final String KEYCAP = "#️⃣"; // 0023 fe0f 20e3: no image (the first code point is below U+2000)

    // ------------------------------------------------------------------
    // the rows against the legacy generatePreview (child JVMs, -Dcase.dir)

    @Test
    void theRowsOfEachTabAreTheLegacyRowsInEnglish() throws Exception {
        compare("en"); //$NON-NLS-1$
    }

    @Test
    void theRowsOfEachTabAreTheLegacyRowsInPortuguese() throws Exception {
        compare("pt-BR"); //$NON-NLS-1$
    }

    private static void compare(String language) throws Exception {
        String caseDir = System.getProperty("case.dir"); //$NON-NLS-1$
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the metadata rows parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, language);
        Optional<String> skip = lines.stream().filter(line -> line.startsWith(SKIP_LINE)).findFirst();
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lines.stream().filter(line -> line.startsWith(RESULT_LINE)).findFirst()
                .map(line -> line.substring(RESULT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T131 metadata rows (" + language + "): " + result); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Entry point of the child JVM: {@code <case> <language tag>}. Prints the
     * result line of the comparison; on a failure it prints the failure and
     * exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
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
                }, "T131 comparison"); //$NON-NLS-1$
                thread.start();
                thread.join();
                if (outcome.get() instanceof Throwable failure) {
                    throw failure;
                }
                out.println(RESULT_LINE + outcome.get());
            } catch (Throwable e) {
                LOGGER.error("Metadata rows comparison failed", e); //$NON-NLS-1$
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                if (source != null) {
                    source.close();
                }
            }
            System.exit(status);
        }
    }

    /** The legacy viewer with the numeric test of the legacy UI (made without its constructor). */
    static final class OracleViewer extends MetadataViewer {
        @Override
        public boolean isNumeric(String field) {
            return IndexItem.isNumeric(field);
        }
    }

    /** The legacy and RCP rows of the same items. */
    private static final class Comparison {

        /** Items of each query, and items spread over the listing. */
        static final int PER_QUERY = 5;
        static final int SPREAD = 40;
        static final int MIN_CASE_ITEMS = 50;
        static final int MAX_REPORTED = 20;

        /** Queries over the types and flags of the case. */
        static final List<String> QUERIES = List.of("contentType:jpeg", "contentType:png", "contentType:pdf", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "contentType:html", "contentType:plain", "contentType:zip", "contentType:sqlite", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                "contentType:msword", "contentType:officedocument", "contentType:octet-stream", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "contentType:x-metadata-entry", "isDir:true", "carved:true", "deleted:true", "subitem:true", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                "timeout:true", "hasChildren:true"); //$NON-NLS-1$ //$NON-NLS-2$

        private final IPEDMultiSource source;
        private final String language;

        private MetadataViewer oracle;
        private Method generatePreview;
        private final MetadataRows rows;

        private final List<String> mismatches = new ArrayList<>();
        private int mismatchCount;
        private final Map<String, Integer> features = new TreeMap<>();
        private final Map<String, Integer> syntheticFeatures = new TreeMap<>();
        private final Map<String, Integer> rowsPerTab = new LinkedHashMap<>();
        private final Set<String> types = new LinkedHashSet<>();
        private int failuresMatched;
        private int pagesAgain;

        Comparison(IPEDMultiSource source, String language) throws ReflectiveOperationException {
            this.source = source;
            this.language = language;
            useLanguage();
            this.rows = new MetadataRows();
        }

        String run() throws Exception {
            makeOracle();
            checkTheLanguage();

            MultiSearchResult listing = new IPEDSearcher(source, "").multiSearch(); //$NON-NLS-1$
            List<IItemId> sample = sample(listing);
            check(sample.size() >= MIN_CASE_ITEMS, "only " + sample.size() + " items of the case were sampled");
            for (IItemId id : sample) {
                IItem item = source.getItemByItemId(id);
                if (item == null) {
                    continue;
                }
                compareItem(item, "item " + id.getSourceId() + "/" + id.getId(), features); //$NON-NLS-1$ //$NON-NLS-2$
                if (item.getMediaType() != null) {
                    types.add(item.getMediaType().toString());
                }
            }
            for (Map.Entry<String, Item> synthetic : syntheticItems().entrySet()) {
                compareItem(synthetic.getValue(), "synthetic " + synthetic.getKey(), syntheticFeatures); //$NON-NLS-1$
            }

            if (mismatchCount > 0) {
                throw new AssertionError(mismatchCount + " cells differ from the legacy generatePreview (" + language
                        + "):\n" + String.join("\n", mismatches));
            }
            for (String feature : List.of("number", "date", "multi-valued", "byte[]", "collapsed", "emoji")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                check(features.getOrDefault(feature, 0) + syntheticFeatures.getOrDefault(feature, 0) > 0,
                        "no item has a " + feature + " row");
            }
            check(failuresMatched >= 2, "the two failing synthetic items failed " + failuresMatched + " times");
            check(pagesAgain > 0, "no item with multi-valued metadata was shown twice");
            return "language " + language + " (JVM default " + Locale.getDefault().toLanguageTag() + ", dates '" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + MetadataRows.text(MetadataRows.DATE_FORMAT_KEY) + "'): " + sample.size() //$NON-NLS-1$
                    + " items of the case and " + syntheticItems().size() + " synthetic items, rows per tab " //$NON-NLS-1$ //$NON-NLS-2$
                    + rowsPerTab + " equal to the legacy generatePreview; case rows by kind " + features //$NON-NLS-1$
                    + "; synthetic rows by kind " + syntheticFeatures + "; " + failuresMatched //$NON-NLS-1$ //$NON-NLS-2$
                    + " failures of the legacy generation matched; " + pagesAgain //$NON-NLS-1$
                    + " items with multi-valued metadata gave the same rows twice (DV-128); " + types.size() //$NON-NLS-1$
                    + " types of the case: " + types; //$NON-NLS-1$
        }

        // --------------------------------------------------------------
        // setup

        /**
         * The language of the leg: the catalogs and the process-wide
         * translations follow {@code iped-locale}, which the configuration of the
         * case set when it opened, and the JVM default locale follows, as the
         * product's {@code -nl} sets it (otherwise the English catalog would fall
         * back to the one of the default locale).
         */
        private void useLanguage() throws ReflectiveOperationException {
            System.setProperty(LocaleResolver.LOCALE_SYS_PROP, language);
            Locale.setDefault(Locale.forLanguageTag(language));
            iped.rcp.core.i18n.Messages.reset();
            for (String name : List.of("map", "invertedMap")) { //$NON-NLS-1$ //$NON-NLS-2$
                ((Map<?, ?>) staticField(LocalizedProperties.class, name).get(null)).clear();
            }
            staticField(iped.viewers.localization.Messages.class, "RESOURCE_BUNDLE").set(null, null); //$NON-NLS-1$
        }

        /**
         * The legacy viewer without its constructor, with the fields of its
         * initializers set as the constructor would set them
         * ({@code MetadataViewer.java:53-54,72,77}).
         */
        private void makeOracle() throws ReflectiveOperationException {
            oracle = allocate(OracleViewer.class);
            set(oracle, "df", LocalizedFormat.getDecimalInstance("#,###.############")); //$NON-NLS-1$ //$NON-NLS-2$
            SimpleDateFormat dateFormat = new SimpleDateFormat(
                    iped.viewers.localization.Messages.getString("MetadataViewer.DateFormat")); //$NON-NLS-1$
            dateFormat.setTimeZone(TimeZone.getTimeZone("UTC")); //$NON-NLS-1$
            set(oracle, "dateFormat", dateFormat); //$NON-NLS-1$
            set(oracle, "comparator", new MetadataViewer.FieldComparator()); //$NON-NLS-1$
            generatePreview = MetadataViewer.class.getDeclaredMethod("generatePreview", IItemReader.class, int.class); //$NON-NLS-1$
            generatePreview.setAccessible(true);
        }

        private void checkTheLanguage() throws Exception {
            Locale locale = Locale.forLanguageTag(language);
            Properties catalog = UiLocale.catalog(MetadataRows.VIEWER_BUNDLE, locale);
            List<String> keys = new ArrayList<>(MetadataRows.TITLE_KEYS);
            keys.add(MetadataRows.DATE_FORMAT_KEY);
            for (String key : keys) {
                String expected = catalog.getProperty(key);
                check(expected.equals(MetadataRows.text(key)), "the RCP catalog gives '" + MetadataRows.text(key)
                        + "' for " + key + ", not '" + expected + "'");
                check(expected.equals(iped.viewers.localization.Messages.getString(key)), "the legacy catalog gives '"
                        + iped.viewers.localization.Messages.getString(key) + "' for " + key);
            }
        }

        // --------------------------------------------------------------
        // the sample of the case

        private List<IItemId> sample(MultiSearchResult listing) throws Exception {
            Set<IItemId> sample = new LinkedHashSet<>();
            for (String query : QUERIES) {
                MultiSearchResult result;
                try {
                    result = new IPEDSearcher(source, query).multiSearch();
                } catch (Exception e) {
                    LOGGER.info("Query '{}' of the sample failed: {}", query, e.toString()); //$NON-NLS-1$
                    continue;
                }
                for (int i = 0; i < result.getLength() && i < PER_QUERY; i++) {
                    sample.add(result.getItem(i));
                }
            }
            int length = listing.getLength();
            for (int i = 0; i < SPREAD && length > 0; i++) {
                sample.add(listing.getItem((int) ((long) i * length / SPREAD)));
            }
            return new ArrayList<>(sample);
        }

        // --------------------------------------------------------------
        // one item

        private void compareItem(IItemReader item, String label, Map<String, Integer> kinds) throws Exception {
            for (int tab = 0; tab < MetadataRows.TAB_COUNT; tab++) {
                // the RCP rows first: the legacy loop overwrites the multi-valued
                // metadata of the item with their formatted values (DV-128)
                Tab mine = null;
                RuntimeException rcpFailure = null;
                try {
                    mine = rows.tab(item, tab);
                } catch (RuntimeException e) {
                    rcpFailure = e;
                }
                if (tab == MetadataRows.METADATA && rcpFailure == null) {
                    checkNoChange(item, mine, label);
                }
                String html;
                Throwable legacyFailure = null;
                try {
                    html = (String) generatePreview.invoke(oracle, item, tab);
                } catch (InvocationTargetException e) {
                    html = null;
                    legacyFailure = e.getCause();
                }
                if (rcpFailure != null) {
                    RuntimeException e = rcpFailure;
                    if (legacyFailure != null && legacyFailure.getClass() == e.getClass()) {
                        failuresMatched++;
                        checkPage(item, tab, label);
                        break; // the legacy loop stopped there too
                    }
                    mismatch(label + " tab " + tab + ": the RCP rows failed with " + e + ", the legacy page with "
                            + legacyFailure);
                    break;
                }
                if (legacyFailure != null) {
                    mismatch(label + " tab " + tab + ": the legacy page failed with " + legacyFailure
                            + ", the RCP rows did not");
                    break;
                }
                compareTab(LegacyTab.parse(html), mine, item, label + " tab " + tab, kinds);
                rowsPerTab.merge(MetadataRows.TITLE_KEYS.get(tab), mine.rows().size(), Integer::sum);
            }
        }

        /**
         * The RCP rows leave the metadata of the item as they found it: a second
         * page of the same item has the same rows (the legacy loop overwrote the
         * multi-valued values, DV-128).
         */
        private void checkNoChange(IItemReader item, Tab first, String label) {
            Tab again = rows.tab(item, MetadataRows.METADATA);
            if (!first.equals(again)) {
                mismatch(label + ": a second page of the item has other metadata rows");
            } else if (hasMultiValued(item)) {
                pagesAgain++;
            }
        }

        private static boolean hasMultiValued(IItemReader item) {
            for (String name : item.getMetadata().names()) {
                if (item.getMetadata().isMultiValued(name)) {
                    return true;
                }
            }
            return false;
        }

        /** A page whose tab {@code failed} failed: that tab and the ones after it are empty, and it is not complete. */
        private void checkPage(IItemReader item, int failed, String label) {
            Page page = rows.page(item);
            check(!page.complete(), label + ": the page is complete despite the failure of tab " + failed);
            for (int tab = failed; tab < MetadataRows.TAB_COUNT; tab++) {
                check(!page.tab(tab).hasTable() && page.tab(tab).rows().isEmpty(),
                        label + ": tab " + tab + " is not empty after the failure of tab " + failed);
            }
        }

        private void compareTab(LegacyTab legacy, Tab mine, IItemReader item, String label, Map<String, Integer> kinds) {
            if (legacy.hasTable() != mine.hasTable()) {
                mismatch(label + ": table " + mine.hasTable() + ", legacy " + legacy.hasTable());
                return;
            }
            if (legacy.hasTable() && !legacy.title().equals(mine.title())) {
                mismatch(label + ": title '" + mine.title() + "', legacy '" + legacy.title() + "'");
            }
            if (legacy.rows().size() != mine.rows().size()) {
                mismatch(label + ": " + mine.rows().size() + " rows, legacy " + legacy.rows().size() + "\n  RCP "
                        + names(mine.rows()) + "\n  legacy " + legacy.rows());
                return;
            }
            for (int i = 0; i < mine.rows().size(); i++) {
                Row row = mine.rows().get(i);
                LegacyRow expected = legacy.rows().get(i);
                String where = label + " row " + i + " (" + row.field() + ")"; //$NON-NLS-1$ //$NON-NLS-2$
                compareText(where + " name", canonical(row.name()), expected.name());
                compareText(where + " value", canonical(row.value()), expected.value());
                if (row.collapsed() != expected.collapsed()) {
                    mismatch(where + ": collapsed " + row.collapsed() + ", legacy " + expected.collapsed());
                } else if (row.collapsed()) {
                    compareText(where + " length", row.lengthLabel(), expected.lengthLabel());
                    compareText(where + " summary", canonical(row.summary()), expected.summary());
                }
                countKinds(row, mine.index(), item, kinds);
            }
        }

        private void countKinds(Row row, int tab, IItemReader item, Map<String, Integer> kinds) {
            String field = row.field();
            Object extra = tab == MetadataRows.ADVANCED ? item.getExtraAttributeMap().get(field) : null;
            Metadata metadata = item.getMetadata();
            if (BasicProps.LENGTH.equals(field) || extra instanceof Number
                    || (tab == MetadataRows.METADATA && IndexItem.isNumeric(field))) {
                kinds.merge("number", 1, Integer::sum); //$NON-NLS-1$
            }
            if (List.of(BasicProps.CREATED, BasicProps.MODIFIED, BasicProps.ACCESSED, BasicProps.CHANGED).contains(field)
                    || (tab == MetadataRows.METADATA && isDate(metadata.get(field)))) {
                kinds.merge("date", 1, Integer::sum); //$NON-NLS-1$
            }
            if ((tab == MetadataRows.METADATA && metadata.isMultiValued(field))
                    || (extra instanceof java.util.Collection<?> c && c.size() > 1)
                    || (BasicProps.CATEGORY.equals(field) && item.getCategorySet().size() > 1)) {
                kinds.merge("multi-valued", 1, Integer::sum); //$NON-NLS-1$
            }
            if (extra instanceof byte[]) {
                kinds.merge("byte[]", 1, Integer::sum); //$NON-NLS-1$
            }
            if (row.collapsed()) {
                kinds.merge("collapsed", 1, Integer::sum); //$NON-NLS-1$
            }
            List<List<Emoji.Run>> runs = Emoji.runs(List.of(row.name(), row.value()));
            if (!runs.get(0).isEmpty() || !runs.get(1).isEmpty()) {
                kinds.merge("emoji", 1, Integer::sum); //$NON-NLS-1$
            }
        }

        private static boolean isDate(String value) {
            if (value == null) {
                return false;
            }
            try {
                iped.utils.DateUtil.stringToDate(value);
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        private void compareText(String where, String rcp, String legacy) {
            if (!java.util.Objects.equals(rcp, legacy)) {
                mismatch(where + ":\n  RCP    " + visible(rcp) + "\n  legacy " + visible(legacy));
            }
        }

        private void mismatch(String message) {
            mismatchCount++;
            if (mismatches.size() < MAX_REPORTED) {
                mismatches.add(message);
            }
        }

        private static void check(boolean condition, String message) {
            if (!condition) {
                throw new AssertionError(message);
            }
        }

        private static List<String> names(List<Row> rows) {
            List<String> names = new ArrayList<>();
            for (Row row : rows) {
                names.add(row.field());
            }
            return names;
        }

        // --------------------------------------------------------------
        // synthetic items

        private Map<String, Item> syntheticItems() {
            MetadataUtil.setMetadataType("t131:long", Long.class); //$NON-NLS-1$
            MetadataUtil.setMetadataType("t131:double", Double.class); //$NON-NLS-1$
            Map<String, Item> items = new LinkedHashMap<>();

            Item emoji = base(990001, "t131 " + GRINNING + " emoji " + FAMILY + ".txt"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            emoji.setPath("/t131/" + FLAG_BR + "/folder " + HEART + "/t131.txt"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            emoji.setExtraAttribute("t131:bytes", new byte[] { 0, 0x7f, (byte) 0x80, (byte) 0xff, 0x10 }); //$NON-NLS-1$
            emoji.setExtraAttribute("t131:list", List.of(1L, 2.5d, "x" + GRINNING)); //$NON-NLS-1$ //$NON-NLS-2$
            emoji.setExtraAttribute("t131:emptyList", List.of()); //$NON-NLS-1$
            emoji.setExtraAttribute("t131:number", 1234567.125d); //$NON-NLS-1$
            emoji.setExtraAttribute("t131:emoji", "family " + FAMILY + " flag " + FLAG_BR + " heart " + HEART //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + " keycap " + KEYCAP + " plain"); //$NON-NLS-1$ //$NON-NLS-2$
            Metadata metadata = emoji.getMetadata();
            metadata.add("t131:long", "12"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.add("t131:long", "123456789"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.set("t131:double", "1.5E10"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.add("t131:dates", "2020-01-02T03:04:05Z"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.add("t131:dates", "2021-12-31T23:59:59Z"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.add("t131:mixed", "2020-01-02T03:04:05Z"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.add("t131:mixed", "not a date"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.set("t131:date", "2022-06-15T10:20:30Z"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.set("t131:empty", ""); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.set("t131:lone", "a\uD83Db"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.set("t131:lines", "line 1\r\nline 2\nline 3\rline 4\ttab"); //$NON-NLS-1$ //$NON-NLS-2$
            metadata.set("t131:markup", "<b>&amp; \"quoted\" 'single'</b> & < >"); //$NON-NLS-1$ //$NON-NLS-2$
            // a collapsed value whose 32nd character is the first half of an emoji (summary with '?')
            metadata.set("t131:cut", "x".repeat(31) + GRINNING + " tail ".repeat(30)); //$NON-NLS-1$ //$NON-NLS-2$
            // a collapsed value with emoji inside the summary
            metadata.set("t131:collapsed", "start " + FAMILY + " " + FLAG_BR + " " + "y".repeat(200)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, "ignored by the preview"); //$NON-NLS-1$
            items.put("emoji, byte[] and formats", emoji); //$NON-NLS-1$

            Item entry = base(990002, "t131 entry"); //$NON-NLS-1$
            entry.setMediaType(MediaTypes.METADATA_ENTRY);
            entry.getMetadata().set("t131:entry", "value"); //$NON-NLS-1$ //$NON-NLS-2$
            items.put("metadata entry", entry); //$NON-NLS-1$

            items.put("no metadata", base(990003, "t131 no metadata")); //$NON-NLS-1$ //$NON-NLS-2$

            Item ignored = base(990004, "t131 ignored metadata"); //$NON-NLS-1$
            ignored.getMetadata().set(TikaCoreProperties.RESOURCE_NAME_KEY, "only ignored"); //$NON-NLS-1$
            items.put("only ignored metadata", ignored); //$NON-NLS-1$

            Item notNumber = base(990005, "t131 not a number"); //$NON-NLS-1$
            notNumber.getMetadata().set("t131:double", "abc"); //$NON-NLS-1$ //$NON-NLS-2$
            items.put("numeric metadata that is no number", notNumber); //$NON-NLS-1$

            Item nullElement = base(990006, "t131 null element"); //$NON-NLS-1$
            List<Object> withNull = new ArrayList<>();
            withNull.add("a"); //$NON-NLS-1$
            withNull.add(null);
            nullElement.setExtraAttribute("t131:nulls", withNull); //$NON-NLS-1$
            items.put("collection with a null", nullElement); //$NON-NLS-1$
            return items;
        }

        private static Item base(int id, String name) {
            Item item = new Item();
            item.setId(id);
            item.setName(name);
            item.setLength(4096L);
            item.setType("txt"); //$NON-NLS-1$
            item.setMediaType(MediaType.TEXT_PLAIN);
            item.addCategory("Documents"); //$NON-NLS-1$
            item.addCategory("t131 " + GRINNING); //$NON-NLS-1$
            item.setDeleted(true);
            item.setCreationDate(new Date(1_600_000_000_000L));
            item.setModificationDate(new Date(1_650_000_000_123L));
            item.setHash("0123456789ABCDEF0123456789ABCDEF"); //$NON-NLS-1$
            item.setPath("/t131/" + name); //$NON-NLS-1$
            item.setParentId(990000);
            item.setSubItem(true);
            item.setSubitemId(7);
            return item;
        }
    }

    // ------------------------------------------------------------------
    // the legacy HTML read back

    /** A row of the legacy table, its texts canonical. */
    record LegacyRow(String name, String value, boolean collapsed, String lengthLabel, String summary) {
    }

    /** A tab of the legacy page: its table, title and rows. */
    record LegacyTab(boolean hasTable, String title, List<LegacyRow> rows) {

        private static final String TABLE = "<table class=\"t\">"; //$NON-NLS-1$
        private static final String TITLE = "<tr><th colspan=2>"; //$NON-NLS-1$
        private static final String TITLE_END = "</th></tr>"; //$NON-NLS-1$
        private static final String ROW = "<tr><td class=\"s1\">"; //$NON-NLS-1$
        private static final String CELL = "</td><td class=\"s2\">"; //$NON-NLS-1$
        private static final String ROW_END = "</td></tr>"; //$NON-NLS-1$
        private static final String DETAILS = "<details tabindex=\"-1\"><summary><b>"; //$NON-NLS-1$
        private static final String LENGTH_END = "</b> "; //$NON-NLS-1$
        private static final String SUMMARY_END = "<b>...</b></summary><span>"; //$NON-NLS-1$
        private static final String DETAILS_END = "</span></details>"; //$NON-NLS-1$

        static LegacyTab parse(String html) {
            int body = html.indexOf("<body"); //$NON-NLS-1$
            int table = html.indexOf(TABLE, body);
            if (table < 0) {
                return new LegacyTab(false, null, List.of());
            }
            int titleStart = html.indexOf(TITLE, table) + TITLE.length();
            int titleEnd = html.indexOf(TITLE_END, titleStart);
            String title = canonicalHtml(html.substring(titleStart, titleEnd));
            List<LegacyRow> rows = new ArrayList<>();
            int at = titleEnd + TITLE_END.length();
            while (html.startsWith(ROW, at)) {
                int nameStart = at + ROW.length();
                int nameEnd = html.indexOf(CELL, nameStart);
                int valueStart = nameEnd + CELL.length();
                int valueEnd = html.indexOf(ROW_END, valueStart);
                String name = canonicalHtml(html.substring(nameStart, nameEnd));
                String value = html.substring(valueStart, valueEnd);
                if (value.startsWith(DETAILS)) {
                    int lengthEnd = value.indexOf(LENGTH_END);
                    int summaryEnd = value.indexOf(SUMMARY_END, lengthEnd);
                    String length = value.substring(DETAILS.length(), lengthEnd);
                    String summary = value.substring(lengthEnd + LENGTH_END.length(), summaryEnd);
                    String full = value.substring(summaryEnd + SUMMARY_END.length(),
                            value.length() - DETAILS_END.length());
                    rows.add(new LegacyRow(name, canonicalHtml(full), true, canonicalHtml(length),
                            canonicalHtml(summary)));
                } else {
                    rows.add(new LegacyRow(name, canonicalHtml(value), false, null, null));
                }
                at = valueEnd + ROW_END.length();
            }
            if (!html.startsWith("</table>", at)) { //$NON-NLS-1$
                throw new AssertionError("legacy table not read to its end at " + at + ": "
                        + html.substring(at, Math.min(html.length(), at + 200)));
            }
            return new LegacyTab(true, title, rows);
        }
    }

    /** Marks of an emoji token in the canonical texts. */
    private static final char TOKEN = '\u0001';

    /**
     * The canonical form of a legacy HTML fragment: the {@code <img>} of an emoji
     * as a token with its key, the entities of {@code SimpleHTMLEncoder}
     * decoded, the line breaks normalized.
     */
    static String canonicalHtml(String html) {
        StringBuilder sb = new StringBuilder(html.length());
        int i = 0;
        while (i < html.length()) {
            if (html.startsWith("<img class=\"e", i)) { //$NON-NLS-1$
                int close = html.indexOf("\">", i); //$NON-NLS-1$
                sb.append(TOKEN).append(html, i + "<img class=\"e".length(), close).append(TOKEN); //$NON-NLS-1$
                i = close + 2;
                continue;
            }
            if (html.charAt(i) == '&') {
                String decoded = null;
                for (String[] entity : new String[][] { { "&quot;", "\"" }, { "&#39;", "'" }, { "&amp;", "&" }, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                        { "&lt;", "<" }, { "&gt;", ">" } }) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    if (html.startsWith(entity[0], i)) {
                        decoded = entity[1];
                        i += entity[0].length();
                        break;
                    }
                }
                if (decoded != null) {
                    sb.append(decoded);
                    continue;
                }
            }
            sb.append(html.charAt(i));
            i++;
        }
        return normalizeLineBreaks(sb.toString());
    }

    /** The canonical form of an RCP text: each emoji run the painter draws as an image as a token with its key. */
    static String canonical(String text) {
        if (text == null) {
            return null;
        }
        List<Emoji.Run> runs = Emoji.runs(List.of(text)).get(0);
        StringBuilder sb = new StringBuilder(text.length());
        int at = 0;
        for (Emoji.Run run : runs) {
            sb.append(text, at, run.start()).append(TOKEN).append(run.key()).append(TOKEN);
            at = run.end();
        }
        sb.append(text, at, text.length());
        return normalizeLineBreaks(sb.toString());
    }

    private static String normalizeLineBreaks(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n'); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static String visible(String text) {
        if (text == null) {
            return "null"; //$NON-NLS-1$
        }
        StringBuilder sb = new StringBuilder();
        text.codePoints().limit(300).forEach(cp -> {
            if (cp < 0x20 || cp > 0x7e) {
                sb.append(String.format("\\u%04x", cp)); //$NON-NLS-1$
            } else {
                sb.appendCodePoint(cp);
            }
        });
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // without a case: hits, colors, emoji and cells

    @Test
    void theHitsAreFoundAsTheLegacyHighlightFoundThem() {
        // case ignored (the text in lower case), leftmost first, one after the other
        assertHits("Report on the REPORTS", List.of("report"), new int[][] { { 0, 6 }, { 14, 20 } }); //$NON-NLS-1$ //$NON-NLS-2$
        // the first term of the legacy order wins at the same position
        assertHits("abcdef", List.of("abc", "abcd"), new int[][] { { 0, 3 } }); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertHits("abcdef", List.of("abcd", "abc"), new int[][] { { 0, 4 } }); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        // no overlap: the search goes on after a hit
        assertHits("aaaa", List.of("aa"), new int[][] { { 0, 2 }, { 2, 4 } }); //$NON-NLS-1$ //$NON-NLS-2$
        assertHits("xabcx bc", List.of("abc", "bc"), new int[][] { { 1, 4 }, { 6, 8 } }); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        // the terms are used as they come: an upper-case term never matches
        assertHits("Report", List.of("Report"), new int[0][]); //$NON-NLS-1$ //$NON-NLS-2$
        // an empty term is ignored (the legacy loop would never end)
        assertHits("abc", List.of("", "b"), new int[][] { { 1, 2 } }); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        // a text whose lower case is longer (the legacy loop itself)
        String turkish = "İstanbul istanbul"; //$NON-NLS-1$
        List<int[]> hits = MetadataCells.findHits(turkish, List.of("istanbul")); //$NON-NLS-1$
        assertEquals(legacyHits(turkish, List.of("istanbul")).size(), hits.size()); //$NON-NLS-1$
        // the legacy loop over a long text with many hits gives the same hits
        String big = ("lorem ipsum dolor " + "x".repeat(50)).repeat(2_000); //$NON-NLS-1$ //$NON-NLS-2$
        List<String> terms = List.of("ipsum", "dolor", "zzz"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        List<int[]> fast = MetadataCells.findHits(big, terms);
        List<int[]> legacy = legacyHits(big, terms);
        assertEquals(legacy.size(), fast.size());
        for (int i = 0; i < legacy.size(); i++) {
            assertArrayEquals(legacy.get(i), fast.get(i), "hit " + i);
        }
    }

    private static void assertHits(String text, List<String> terms, int[][] expected) {
        List<int[]> hits = MetadataCells.findHits(text, terms);
        assertEquals(expected.length, hits.size(), "hits of " + terms + " in '" + text + "'");
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals(expected[i], hits.get(i), "hit " + i + " of " + terms + " in '" + text + "'");
        }
        List<int[]> legacy = legacyHits(text, terms);
        assertEquals(legacy.size(), hits.size(), "the legacy loop: " + terms + " in '" + text + "'");
    }

    /** The legacy loop of {@code HtmlViewer.highlightNode} over one text node, as written there. */
    private static List<int[]> legacyHits(String value, List<String> terms) {
        List<int[]> hits = new ArrayList<>();
        int offset = 0;
        String term;
        do {
            String fValue = value.toLowerCase();
            int idx = Integer.MAX_VALUE;
            term = null;
            for (String t : terms) {
                if (t.isEmpty()) {
                    continue;
                }
                int i = fValue.indexOf(t);
                if (i != -1 && i < idx) {
                    idx = i;
                    term = t;
                }
            }
            if (term != null) {
                int end = Math.min(value.length(), idx + term.length());
                hits.add(new int[] { offset + idx, offset + end });
                value = value.substring(end);
                offset += end;
            }
        } while (term != null);
        return hits;
    }

    @Test
    void theCellColorsAreTheLegacyMixes() {
        // the light page: fixed grays and black borders, whatever the light colors
        Palette light = MetadataCells.palette(new RGB(255, 255, 255), new RGB(0, 0, 0));
        assertEquals(new Palette(new RGB(0xD7, 0xD7, 0xD7), new RGB(0xF2, 0xF2, 0xF2), new RGB(0xF2, 0xF2, 0xF2),
                new RGB(0, 0, 0)), light);
        // the dark page: the legacy UiUtil.mix of the background with gray and with the foreground
        for (RGB[] colors : new RGB[][] { { new RGB(0x2F, 0x2F, 0x2F), new RGB(0xDD, 0xDD, 0xDD) },
                { new RGB(0, 0, 0), new RGB(255, 255, 255) }, { new RGB(30, 40, 90), new RGB(200, 210, 220) } }) {
            Palette dark = MetadataCells.palette(colors[0], colors[1]);
            java.awt.Color background = awt(colors[0]);
            java.awt.Color foreground = awt(colors[1]);
            assertEquals(rgb(UiUtil.mix(background, java.awt.Color.gray, 0.5)), dark.header());
            assertEquals(rgb(UiUtil.mix(background, java.awt.Color.gray, 0.7)), dark.name());
            assertEquals(rgb(UiUtil.mix(background, java.awt.Color.gray, 0.9)), dark.value());
            assertEquals(rgb(UiUtil.mix(background, foreground, 0.5)), dark.border());
        }
    }

    private static java.awt.Color awt(RGB rgb) {
        return new java.awt.Color(rgb.red, rgb.green, rgb.blue);
    }

    private static RGB rgb(java.awt.Color color) {
        return new RGB(color.getRed(), color.getGreen(), color.getBlue());
    }

    @Test
    void theEmojiRunsAreTheSequencesTheLegacyPageReplaced() {
        String text = "a" + GRINNING + "b " + FAMILY + " " + FLAG_BR + " " + HEART + "c " + KEYCAP + " <&>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
        List<Emoji.Run> runs = Emoji.runs(List.of(text, "plain", "line\r\nbreak " + GRINNING)).get(0); //$NON-NLS-1$ //$NON-NLS-2$
        // the legacy page of the same text: its <img> in the same order
        String legacy = EmojiUtil.replaceByImages("<style>\n<body>\n" + text.replace("&", "&amp;").replace("<", "&lt;") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                .replace(">", "&gt;") + "\n"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        List<String> legacyKeys = new ArrayList<>();
        for (int i = legacy.indexOf("<img class=\"e"); i >= 0; i = legacy.indexOf("<img class=\"e", i + 1)) { //$NON-NLS-1$ //$NON-NLS-2$
            legacyKeys.add(legacy.substring(i + "<img class=\"e".length(), legacy.indexOf("\">", i))); //$NON-NLS-1$ //$NON-NLS-2$
        }
        List<String> keys = new ArrayList<>();
        for (Emoji.Run run : runs) {
            keys.add(run.key());
            assertNotNull(Emoji.image(run.key()), "the image of " + run.key() + " was read from the legacy page");
        }
        assertEquals(legacyKeys, keys);
        assertTrue(keys.contains("1f600"), "the grinning face: " + keys); //$NON-NLS-1$
        // positions: the sequence with its variation selectors
        assertEquals(new Emoji.Run(1, 3, "1f600"), runs.get(0)); //$NON-NLS-1$
        int heart = text.indexOf(HEART);
        assertTrue(runs.stream().anyMatch(r -> r.start() == heart && r.end() == heart + HEART.length()),
                "the heart takes its variation selector: " + runs);
        // the keycap starts below U+2000: the legacy page left '#' and its selector as text
        // and replaced only the enclosing keycap mark, which has an image of its own
        int keycap = text.indexOf(KEYCAP);
        assertEquals(List.of(new Emoji.Run(keycap + 2, keycap + 3, "20e3")), //$NON-NLS-1$
                runs.stream().filter(r -> r.start() >= keycap && r.start() < keycap + KEYCAP.length()).toList());
        // a text without emoji has no run, a line break does not break the runs of a text
        List<List<Emoji.Run>> more = Emoji.runs(List.of("plain", "line\r\nbreak " + GRINNING)); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue(more.get(0).isEmpty());
        assertEquals(List.of(new Emoji.Run(12, 14, "1f600")), more.get(1)); //$NON-NLS-1$
        // the characters a sequence takes: the surrogate pair, not the next character
        assertEquals(2, Emoji.consumed(GRINNING + "x", 0, "1f600")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(-1, Emoji.consumed("x", 0, "1f600")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Test
    void theCellsOfATabShowTheSummaryAndTheHitsOfEachRow() {
        String longValue = "first32 report characters..." + "z".repeat(150) + " report"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Row shortRow = new Row("f1", "Report name", "a report", null, null); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Row longRow = new Row("f2", "Other", longValue, longValue.substring(0, MetadataRows.COLLAPSED_SUBSTRING_LEN), //$NON-NLS-1$ //$NON-NLS-2$
                "[" + longValue.length() + " chars]"); //$NON-NLS-1$ //$NON-NLS-2$
        Row noHit = new Row("f3", "Nothing", "here", null, null); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Tab tab = new Tab(MetadataRows.BASIC, "Title", true, List.of(shortRow, noHit, longRow)); //$NON-NLS-1$
        TabCells cells = TabCells.of(tab, List.of("report")); //$NON-NLS-1$

        // rows in order, the name before the value, each occurrence once (DV-107)
        List<Hit> hits = cells.hits();
        assertEquals(List.of(new Hit(0, Column.NAME, 0, 6), new Hit(0, Column.VALUE, 2, 8),
                new Hit(2, Column.VALUE, 8, 14), new Hit(2, Column.VALUE, longValue.length() - 6, longValue.length())),
                hits);
        assertEquals(0, cells.current(), "the first hit is the current one after a load");
        assertArrayEquals(new int[] { 2, 2 }, cells.hitsOfRow(1));

        Cell name = cells.cell(0, Column.NAME);
        assertEquals("Report name", name.itemText()); //$NON-NLS-1$
        assertNull(name.prefix());
        assertEquals(1, name.marks().size());
        assertArrayEquals(new int[] { 0, 6, 1 }, name.marks().get(0), "the current hit");

        // a collapsed value: the summary between the bold [N chars] and ellipsis, the whole value in the item
        Cell collapsed = cells.cell(2, Column.VALUE);
        assertEquals(longValue, collapsed.itemText());
        assertEquals(longValue.substring(0, MetadataRows.COLLAPSED_SUBSTRING_LEN), collapsed.text());
        assertEquals("[" + longValue.length() + " chars]", collapsed.prefix()); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(MetadataCells.ELLIPSIS, collapsed.suffix());
        assertEquals(2, collapsed.marks().size(), "the marks of the whole value (the painter clips them)");

        cells.setCurrent(2);
        assertArrayEquals(new int[] { 8, 14, 1 }, cells.cell(2, Column.VALUE).marks().get(0));
        assertArrayEquals(new int[] { 0, 6, 0 }, cells.cell(0, Column.NAME).marks().get(0));
        assertNull(cells.cell(3, Column.NAME), "past the rows");
        assertFalse(TabCells.of(tab, List.of()).current() >= 0, "no current hit without terms");
    }

    // ------------------------------------------------------------------
    // reflection

    @SuppressWarnings("unchecked")
    static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader()); //$NON-NLS-1$
        Field field = unsafeClass.getDeclaredField("theUnsafe"); //$NON-NLS-1$
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return (T) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type); //$NON-NLS-1$
    }

    private static void set(MetadataViewer target, String name, Object value) throws ReflectiveOperationException {
        Field field = MetadataViewer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Field staticField(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
