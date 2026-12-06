package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.document.Document;
import org.apache.lucene.queryparser.complexPhrase.ComplexPhraseQueryParser;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.highlight.DefaultEncoder;
import org.apache.lucene.search.highlight.Highlighter;
import org.apache.lucene.search.highlight.NullFragmenter;
import org.apache.lucene.search.highlight.QueryScorer;
import org.apache.lucene.search.highlight.SimpleHTMLFormatter;
import org.apache.lucene.search.highlight.TextFragment;
import org.apache.lucene.search.highlight.TokenSources;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.task.NamedEntityTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.index.IndexTask;
import iped.engine.task.regex.RegexTask;
import iped.localization.LocalizedProperties;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.CountComparator;
import iped.rcp.core.metadata.FacetHighlight;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.search.QueryHighlights;
import iped.rcp.core.search.QueryHighlights.Span;
import iped.rcp.core.search.ResultHighlight;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * T096 (inventory MD-05): the highlight of the content viewers with a facet
 * filter of the metadata panel, over the case copy (it has regex and YARA
 * matches), against the legacy UI.
 *
 * <p>
 * Each step of a fixed script runs a search with a facet filter as the panel
 * sets it ("Update" counts the values over the listed result, sorted by count;
 * "Filter" keeps the items of the selected values and carries their
 * {@link FacetHighlight}) and compares {@link SearchService#getHighlight()},
 * what the viewer pipeline gives the Text and Hits parts, with the legacy
 * {@code UICaseSearchFilterListener.saveHighlightTerms} ported here: the terms
 * are {@code QueryBuilder.getQueryStrings} of the query text plus the terms of
 * {@code MetadataPanel.getHighlightTerms}, and the query is the query of the
 * search in an OR with {@code MetadataPanel.getHighlightQuery} when the facet
 * adds terms (iped-app/.../ui/UICaseSearchFilterListener.java:75-89,
 * MetadataPanel.java:419-492). The script:
 * <ol>
 * <li>no facet filter;</li>
 * <li>the first values of a regex field;</li>
 * <li>the first values of a {@code yara:match:} field;</li>
 * <li>a search with a content term while the regex facet filter stays: the
 * query terms and the facet values together; sorted by name, and in the
 * timeline view of the table, its result set keeps that highlight (the legacy
 * sort and timeline toggle left {@code App.getQuery()} as it was);</li>
 * <li>the first values of the categories and of the YARA tags, whose facets
 * add no terms;</li>
 * <li>all the values of the literal field with the most values (the cap of
 * {@value #LEGACY_MAX_TERMS} terms when it has more);</li>
 * <li>the regex facet filter again, then "Clear" (the filter slot cleared and
 * the search refreshed).</li>
 * </ol>
 * In steps 2 and 3 the text of items of the filtered result is parsed by the
 * Text part code and by the legacy viewer under the highlight query
 * ({@link TextHitsParityTest#compare}): same text, hits and highlighted terms,
 * with hits that come only from the facet values (the query is empty); after
 * "Clear" the same items have no hit.
 *
 * <p>
 * The results table follows the same highlight (task T110 with T096): at every
 * step, also sorted and in the timeline view, its query
 * ({@link SearchService#getHighlightQuery}) is the legacy query, which holds a
 * clause the query of the search lacks whenever the facet adds terms, and the
 * names of the first {@value #MAX_NAMES} rows, and of the rows whose names hold
 * a selected value, are marked as the legacy {@code ResultTableModel} marked
 * them.
 *
 * <p>
 * Item content is read in a child JVM whose only case is the copy
 * ({@link ChildJvm}, iped-rcp/CLAUDE.md §4.3). Needs {@code -Dcase.dir} (a
 * disposable copy of the reference case); skipped without it.
 */
class FacetHighlightParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FacetHighlightParityTest.class);

    /** {@code MetadataPanel.MAX_TERMS_TO_HIGHLIGHT}. */
    static final int LEGACY_MAX_TERMS = 1024;

    /** Values selected in the steps that select the first ones. */
    static final int FEW_VALUES = 3;

    /** A content term of many text items of the case (the T129 tests search it too). */
    static final String CONTENT_QUERY = "content:linux";

    /** Items with hits a text step looks for. */
    static final int TEXT_ITEMS = 2;

    /** Items a text step compares at most. */
    static final int MAX_TEXT_ITEMS = 8;

    /** Longest text of a compared item (bounds the run). */
    static final long MAX_TEXT = 300_000;

    /** Results of a step looked at to find items with text, or names with a selected value. */
    static final int MAX_SCANNED = 5_000;

    /** Fields of a kind tried until the first values of one are hits in the text of their items. */
    static final int MAX_FIELDS_TRIED = 4;

    /** Rows of a step whose names are marked as the results table and the legacy table mark them. */
    static final int MAX_NAMES = 100;

    /** {@code ATextViewer.HIGHLIGHT_START_TAG}, the mark of the legacy name cell. */
    static final String MARK_START = "<font color=\"black\" bgcolor=\"yellow\">";

    /** {@code ATextViewer.HIGHLIGHT_END_TAG}. */
    static final String MARK_END = "</font>";

    /** The stored field a name comparison reads. */
    private static final Set<String> NAME_ONLY = Set.of(BasicProps.NAME);

    /** Regex fields tried first: their values are words of the text. */
    static final List<String> PREFERRED_REGEX_FIELDS = List.of(RegexTask.REGEX_PREFIX + "EMAIL",
            RegexTask.REGEX_PREFIX + "URL");

    private static final long CHILD_TIMEOUT_MINUTES = 15;

    static final String RESULT_LINE = "T096-FACET-HIGHLIGHT ";
    static final String SKIP_LINE = "T096-FACET-SKIP ";
    static final String FAILED_LINE = "T096-FACET-FAILED ";

    @Test
    void facetScriptHighlightsTheLegacyUnion(@TempDir Path tmp) throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the facet highlight test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir,
                tmp.toString());
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RESULT_LINE).map(line -> line.substring(RESULT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T096 facet highlight: " + result);
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: {@code <case> <tmp>}. Prints the result
     * line, or the reason to skip; on a failure it prints the failure and
     * exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            ICaseSessionManager manager = new CaseSessionService();
            try {
                CaseSession session = manager.open(List.of(Path.of(args[0])));
                out.println(new Script(session.getSource(), manager, Path.of(args[1])).run());
            } catch (Throwable e) {
                LOGGER.error("T096 facet highlight comparison failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                manager.close();
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }
    }

    /** What "Update" lists: the values sorted by count and the aggregator that counted them. */
    private record Counts(MetadataAggregator aggregator, List<ValueCount> values) {
    }

    /** One step: the search, the facet filter and the highlight the viewers get. */
    private record Step(String name, String queryText, String field, MetadataAggregator aggregator,
            List<ValueCount> selected, ResultSet resultSet, ResultHighlight highlight, Set<String> facetTerms) {
    }

    /** The text leg of a step: items compared, hits, the items with hits. */
    private record TextLeg(int compared, int hits, List<IItemId> withHits) {
    }

    /**
     * The name leg of a step: names of the first rows compared with the legacy
     * table, names marked, names marked by the facet values only; then names
     * holding a selected value compared, and those marked by the facet values
     * only.
     */
    private record NameLeg(int compared, int marked, int facetOnly, int withValue, int withValueFacetOnly) {
    }

    /** Names compared with the legacy table, marked, and marked by the facet values only. */
    private static final class NameCount {
        private int compared;
        private int marked;
        private int facetOnly;
    }

    private static final class Script {

        private final IPEDMultiSource source;
        private final FilterStateService filters;
        private final SearchService search;
        private final Path tmp;
        private final List<String> report = new ArrayList<>();

        Script(IPEDMultiSource source, ICaseSessionManager manager, Path tmp) {
            this.source = source;
            this.filters = new FilterStateService(manager);
            this.search = new SearchService(manager, filters);
            this.tmp = tmp;
        }

        String run() throws Exception {
            // the literal-value fields the facet panel lists, counted over the listing
            ResultSet listing = search.runSearch("");
            Map<String, Counts> regexCounts = counts(listedFields(RegexTask.REGEX_PREFIX), listing);
            Map<String, Counts> yaraCounts = counts(listedFields(ExtraProperties.YARA_MATCH_PREFIX), listing);
            if (regexCounts.isEmpty() || yaraCounts.isEmpty()) {
                return SKIP_LINE + "the case lists no regex or no YARA match field in the facet panel: "
                        + regexCounts.keySet() + " " + yaraCounts.keySet();
            }
            report.add(regexCounts.size() + " regex and " + yaraCounts.size() + " YARA match fields");

            // 1. no facet filter
            Step none = step("no facet", "", null, 0);
            assertTrue(none.highlight().terms().isEmpty(), "terms without a query nor a facet");
            assertEquals(new MatchAllDocsQuery(), none.highlight().query(), "query of the empty search");

            // 2. and 3. the first values of a regex and of a YARA match field
            // are hits in the text of their items
            List<String> regexFields = new ArrayList<>();
            for (String preferred : PREFERRED_REGEX_FIELDS) {
                if (regexCounts.containsKey(preferred)) {
                    regexFields.add(preferred);
                }
            }
            for (String field : byItemCount(regexCounts)) {
                // the values of the money field are amounts, not words of the text
                if (!regexFields.contains(field) && !MetadataAggregator.MONEY_FIELD.equals(field)) {
                    regexFields.add(field);
                }
            }
            TextStep regex = facetWithHits("regex values", regexFields);
            facetWithHits("YARA values", byItemCount(yaraCounts));

            // 4. a search while the regex facet filter stays: both kinds of terms
            setFacet(regex.step().aggregator(), regex.step().field(), regex.step().selected());
            Step joined = searchStep("content query and regex values", CONTENT_QUERY, regex.step().field(),
                    regex.step().aggregator(), regex.step().selected());
            assertTrue(joined.highlight().terms().containsAll(regex.step().facetTerms()), "facet values of " + joined);
            assertTrue(joined.highlight().terms().contains("linux"), "query term of " + joined);
            sortAndTimelineKeepTheHighlight(joined);

            // 5. facets of other fields add nothing
            Step category = step("category values", "", LocalizedProperties.getLocalizedField(BasicProps.CATEGORY),
                    2);
            assertFalse(category.selected().isEmpty(), "the case has no category value");
            assertTrue(category.highlight().terms().isEmpty(), "terms of " + category);
            assertEquals(new MatchAllDocsQuery(), category.highlight().query(), "query of " + category);
            if (IndexItem.getMetadataTypes().containsKey(ExtraProperties.YARA_TAGS)) {
                Step tags = step("YARA tag values", "", ExtraProperties.YARA_TAGS, 2);
                assertFalse(tags.selected().isEmpty(), "the case has no YARA tag value");
                assertTrue(tags.highlight().terms().isEmpty(), "terms of " + tags);
            } else {
                report.add("no " + ExtraProperties.YARA_TAGS + " field");
            }

            // 6. every value of the literal field with the most values
            Map<String, Counts> literal = new LinkedHashMap<>(regexCounts);
            literal.putAll(yaraCounts);
            String widest = literal.entrySet().stream()
                    .max(Comparator.comparingInt((Map.Entry<String, Counts> entry) -> entry.getValue().values().size())
                            .thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                    .orElseThrow().getKey();
            Step all = step("all values", "", widest, Integer.MAX_VALUE);
            int distinct = new HashSet<>(values(all.selected())).size();
            assertEquals(Math.min(distinct, LEGACY_MAX_TERMS), all.facetTerms().size(), "terms of " + all);
            report.add(distinct > LEGACY_MAX_TERMS ? "cap of " + LEGACY_MAX_TERMS + " terms reached"
                    : "cap not reached (" + distinct + " values)");

            // 7. "Clear" after the regex facet filter: no facet term, and the
            // items that had hits have none
            setFacet(regex.step().aggregator(), regex.step().field(), regex.step().selected());
            search.runSearch("");
            filters.clear(FilterStateService.METADATA);
            ResultSet refreshed = search.refresh();
            Step cleared = compareWithLegacy("cleared", "", null, null, List.of(), refreshed);
            assertTrue(cleared.highlight().terms().isEmpty(), "terms after the facet was cleared");
            int clearedHits = 0;
            for (IItemId id : regex.leg().withHits()) {
                clearedHits += TextHitsParityTest
                        .compare(source, id, source.getAnalyzer(), cleared.highlight().query(), tmp).hits();
            }
            assertEquals(0, clearedHits, "hits after the facet was cleared");
            report.add("cleared: the " + regex.leg().withHits().size() + " regex items with hits have none");

            return RESULT_LINE + String.join("; ", report);
        }

        // --------------------------------------------------------------
        // steps

        /**
         * The search of {@code queryText}, "Update" over its result, the first
         * {@code count} values selected, "Filter", and the comparison; without
         * a field, the search alone.
         */
        private Step step(String name, String queryText, String field, int count) throws Exception {
            filters.clear(FilterStateService.METADATA);
            if (field == null) {
                return searchStep(name, queryText, null, null, List.of());
            }
            Counts counts = update(field, search.runSearch(queryText));
            List<ValueCount> selected = counts.values().subList(0, Math.min(count, counts.values().size()));
            setFacet(counts.aggregator(), field, selected);
            return searchStep(name, queryText, field, counts.aggregator(), selected);
        }

        private Step searchStep(String name, String queryText, String field, MetadataAggregator aggregator,
                List<ValueCount> selected) throws Exception {
            ResultSet resultSet = search.runSearch(queryText);
            return compareWithLegacy(name, queryText, field, aggregator, selected, resultSet);
        }

        private Step compareWithLegacy(String name, String queryText, String field, MetadataAggregator aggregator,
                List<ValueCount> selected, ResultSet resultSet) throws Exception {
            ResultHighlight highlight = search.getHighlight();
            assertSame(highlight, search.getHighlight(), name + ": the highlight of a result set is computed once");

            // UICaseSearchFilterListener.saveHighlightTerms
            Set<String> facetTerms = legacyFacetTerms(field, selected);
            Set<String> legacyTerms = new QueryBuilder(source).getQueryStrings(queryText);
            legacyTerms.addAll(facetTerms);
            // the query of CaseSearcherFilter without query filters
            Query searcherQuery = new QueryBuilder(source).getQuery(queryText);
            Query legacyQuery = legacyFacetQuery(facetTerms);
            if (legacyQuery != null) {
                BooleanQuery.Builder boolQuery = new BooleanQuery.Builder();
                boolQuery.add(legacyQuery, Occur.SHOULD);
                boolQuery.add(searcherQuery, Occur.SHOULD);
                legacyQuery = boolQuery.build();
            } else {
                legacyQuery = searcherQuery;
            }

            assertEquals(legacyTerms, highlight.terms(), name + ": highlight terms");
            assertEquals(legacyQuery, highlight.query(), name + ": highlight query");
            assertEquals(legacyTerms, search.getHighlightTerms(), name + ": terms of the former accessor");

            // the results table marks the names with the same query (task T110
            // with T096): the legacy ResultTableModel.java:341-342 highlights
            // with TextHighlighter.java:41, which reads App.getQuery()
            Query tableQuery = search.getHighlightQuery(resultSet);
            assertEquals(legacyQuery, tableQuery, name + ": highlight query of the results table");
            IPEDSearcher searcher = resultSet.result().getIpedSearcher();
            Query searchQuery = searcher == null ? null : searcher.getQuery();
            if (!facetTerms.isEmpty()) {
                assertNotEquals(searchQuery, tableQuery,
                        name + ": the facet values must reach the query of the results table");
            }
            NameLeg names = compareNames(name, resultSet, facetTerms, tableQuery, legacyQuery, searchQuery);
            report.add(String.format(Locale.ROOT,
                    "%s (%s, query '%s', %d values, %d items): %d terms; names: %d like the legacy table, "
                            + "%d marked, %d by the facet values only; %d names with a selected value like the "
                            + "legacy table, %d marked by the facet values only",
                    name, field == null ? "no facet" : field, queryText, selected.size(), resultSet.size(),
                    legacyTerms.size(), names.compared(), names.marked(), names.facetOnly(), names.withValue(),
                    names.withValueFacetOnly()));
            return new Step(name, queryText, field, aggregator, selected, resultSet, highlight, facetTerms);
        }

        /**
         * The names of the first {@value #MAX_NAMES} rows of {@code resultSet}
         * as the results table marks them ({@link QueryHighlights#spans} under
         * {@link SearchService#getHighlightQuery}) and as the legacy table did
         * ({@code ResultTableModel.java:341-354}, {@code TextHighlighter.java:38-62}:
         * {@code getHighlightedFrags(false, name, NAME, 0)} under
         * {@code App.getQuery()}, the plain name when the fragment score is 0).
         * Counts the names with marks and those the query of the search alone
         * leaves unmarked: marked by the facet values only. The first rows
         * seldom hold a selected value in their names, so the same comparison
         * then runs on the rows, among the first {@value #MAX_SCANNED}, whose
         * names hold a selected value the legacy query looks for in the names
         * (one word once its illegal characters are gone; the other values
         * become phrases of the content), up to {@value #MAX_NAMES} of them.
         */
        private NameLeg compareNames(String step, ResultSet resultSet, Set<String> facetTerms, Query tableQuery,
                Query legacyQuery, Query searchQuery) throws Exception {
            Analyzer analyzer = source.getAnalyzer();
            MultiSearchResult result = resultSet.result();
            NameCount first = new NameCount();
            for (int i = 0; i < Math.min(result.getLength(), MAX_NAMES); i++) {
                compareName(step, nameOf(result, i), tableQuery, legacyQuery, searchQuery, analyzer, first);
            }
            List<String> words = new ArrayList<>();
            for (String term : facetTerms) {
                String word = legacyRemoveIllegalChars(term).trim().toLowerCase(Locale.ROOT);
                if (!word.isEmpty() && !word.contains(" ")) {
                    words.add(word);
                }
            }
            NameCount withValue = new NameCount();
            for (int i = 0; !words.isEmpty() && i < Math.min(result.getLength(), MAX_SCANNED)
                    && withValue.compared < MAX_NAMES; i++) {
                String itemName = nameOf(result, i);
                String lowerCase = itemName == null ? "" : itemName.toLowerCase(Locale.ROOT);
                if (words.stream().anyMatch(lowerCase::contains)) {
                    compareName(step, itemName, tableQuery, legacyQuery, searchQuery, analyzer, withValue);
                }
            }
            return new NameLeg(first.compared, first.marked, first.facetOnly, withValue.compared,
                    withValue.facetOnly);
        }

        /** Compares the marks of one name with the legacy table and counts it. */
        private static void compareName(String step, String itemName, Query tableQuery, Query legacyQuery,
                Query searchQuery, Analyzer analyzer, NameCount count) throws Exception {
            if (itemName == null || itemName.isEmpty()) {
                return;
            }
            List<Span> spans = QueryHighlights.spans(tableQuery, analyzer, BasicProps.NAME, itemName);
            assertEquals(legacyMarkedName(legacyQuery, analyzer, itemName), marked(spans, itemName),
                    step + ": marks of the name " + itemName);
            count.compared++;
            if (!spans.isEmpty()) {
                count.marked++;
                if (QueryHighlights.spans(searchQuery, analyzer, BasicProps.NAME, itemName).isEmpty()) {
                    count.facetOnly++;
                }
            }
        }

        /** The stored name of a row, read alone. */
        private String nameOf(MultiSearchResult result, int row) throws IOException {
            return source.getReader().document(source.getLuceneId(result.getItem(row)), NAME_ONLY)
                    .get(BasicProps.NAME);
        }

        /**
         * What the legacy table wrote in the name cell, without its HTML
         * wrapper and with the legacy encoder left out (it only escapes HTML):
         * {@code TextHighlighter.getHighlightedFrags(false, name, NAME, 0)}
         * with the deprecated {@code TokenSources.getTokenStream} it calls.
         */
        @SuppressWarnings("deprecation")
        private static String legacyMarkedName(Query query, Analyzer analyzer, String text) throws Exception {
            TokenStream stream = TokenSources.getTokenStream(BasicProps.NAME, text, analyzer);
            Highlighter highlighter = new Highlighter(new SimpleHTMLFormatter(MARK_START, MARK_END),
                    new DefaultEncoder(), new QueryScorer(query, BasicProps.NAME));
            highlighter.setTextFragmenter(new NullFragmenter());
            highlighter.setMaxDocCharsToAnalyze(Integer.MAX_VALUE);
            TextFragment[] fragments = highlighter.getBestTextFragments(stream, text, false, 1);
            return fragments[0].getScore() > 0 ? fragments[0].toString() : text;
        }

        /** The name with the spans marked as the legacy marks them. */
        private static String marked(List<Span> spans, String text) {
            StringBuilder out = new StringBuilder();
            int position = 0;
            for (Span span : spans) {
                out.append(text, position, span.start()).append(MARK_START).append(text, span.start(), span.end())
                        .append(MARK_END);
                position = span.end();
            }
            return out.append(text.substring(position)).toString();
        }

        /**
         * The result set of {@code step} sorted by name, then in the timeline
         * view of the table, keeps the highlight of the step: the legacy table
         * sorted its rows without touching {@code App.getQuery()} or the
         * highlight terms, and the timeline toggle ran the same search again
         * ({@code saveHighlightTerms} saved the same terms and query at its
         * end). Leaves the timeline view off.
         */
        private void sortAndTimelineKeepTheHighlight(Step step) {
            ResultSet sorted = search.sortBy(BasicProps.NAME, true);
            assertEquals(step.resultSet().size(), sorted.size(), "rows of the sorted " + step.name());
            assertHighlightKept("sorted by name", step);
            ResultSet timeline;
            try {
                timeline = search.setTimelineView(true);
                assertHighlightKept("timeline view", step);
            } finally {
                search.setTimelineView(false);
            }
            report.add(String.format(Locale.ROOT,
                    "%s sorted (%d rows) and in the timeline view (%d rows): same highlight", step.name(),
                    sorted.size(), timeline.size()));
        }

        private void assertHighlightKept(String view, Step step) {
            ResultHighlight highlight = search.getHighlight();
            assertEquals(step.highlight().terms(), highlight.terms(), view + ": highlight terms of " + step.name());
            assertEquals(step.highlight().query(), highlight.query(), view + ": highlight query of " + step.name());
            assertEquals(step.highlight().query(), search.getHighlightQuery(search.getCurrent()),
                    view + ": highlight query of the results table of " + step.name());
        }

        /** A step and the comparison of the text of its items. */
        private record TextStep(Step step, TextLeg leg) {
        }

        /** The first of {@code fields} whose first values are hits in the text of their items. */
        private TextStep facetWithHits(String name, List<String> fields) throws Exception {
            List<String> tried = new ArrayList<>();
            for (String field : fields.subList(0, Math.min(MAX_FIELDS_TRIED, fields.size()))) {
                Step step = step(name, "", field, FEW_VALUES);
                assertFalse(step.facetTerms().isEmpty(), "no term for the values of " + field);
                TextLeg leg = compareTexts(step);
                tried.add(field + ": " + leg.compared() + " items, " + leg.hits() + " hits");
                if (leg.hits() > 0) {
                    report.add(String.format(Locale.ROOT,
                            "%s text: %d items like the legacy viewer, %d hits of the values %s", field,
                            leg.compared(), leg.hits(), step.facetTerms()));
                    return new TextStep(step, leg);
                }
            }
            throw new AssertionError(name + ": the first values of no field are hits in the text of their items, "
                    + "tried " + tried);
        }

        /**
         * Items of the result of {@code step} with a moderate text, parsed by
         * the Text part code and by the legacy viewer under the highlight
         * query of the step, until {@value #TEXT_ITEMS} have hits.
         */
        private TextLeg compareTexts(Step step) throws Exception {
            Analyzer analyzer = source.getAnalyzer();
            MultiSearchResult result = step.resultSet().result();
            List<IItemId> withHits = new ArrayList<>();
            int compared = 0;
            int hits = 0;
            for (int i = 0; i < Math.min(result.getLength(), MAX_SCANNED) && compared < MAX_TEXT_ITEMS
                    && withHits.size() < TEXT_ITEMS; i++) {
                IItemId id = result.getItem(i);
                if (!hasModerateText(id)) {
                    continue;
                }
                int itemHits = TextHitsParityTest.compare(source, id, analyzer, step.highlight().query(), tmp).hits();
                compared++;
                hits += itemHits;
                if (itemHits > 0) {
                    withHits.add(id);
                }
            }
            return new TextLeg(compared, hits, withHits);
        }

        private boolean hasModerateText(IItemId id) throws Exception {
            Document doc = source.getReader().document(source.getLuceneId(id));
            String size = doc.get(IndexTask.TEXT_SIZE);
            String type = doc.get(IndexItem.CONTENTTYPE);
            if (size == null || type == null || type.startsWith("image/") || type.startsWith("audio/")
                    || type.startsWith("video/")) {
                return false;
            }
            long textSize = Long.parseLong(size);
            return textSize > 0 && textSize <= MAX_TEXT;
        }

        // --------------------------------------------------------------
        // the panel

        /**
         * "Update": the values of {@code field} over {@code listed}, as the
         * panel lists them: over its rows in the engine order, which a sort
         * does not change (after step 4 the session keeps the sort by name).
         */
        private Counts update(String field, ResultSet listed) throws Exception {
            MetadataAggregator aggregator = new MetadataAggregator(source);
            List<ValueCount> counts = aggregator.countValues(field, listed.engineOrder());
            counts.sort(new CountComparator());
            return new Counts(aggregator, counts);
        }

        /** "Filter" with {@code selected}, as {@code MetadataPanelPart.applyFilter} sets it. */
        private void setFacet(MetadataAggregator aggregator, String field, List<ValueCount> selected) {
            Set<Integer> ords = new LinkedHashSet<>();
            for (ValueCount value : selected) {
                ords.add(value.getOrd());
            }
            FacetHighlight highlight = FacetHighlight.of(field, values(selected));
            filters.setResultSetFilter(FilterStateService.METADATA,
                    new ValueCountFilter(aggregator, field, ords, highlight), field);
        }

        /** The values of each of {@code fields} over {@code listed}, for the fields that have values. */
        private Map<String, Counts> counts(List<String> fields, ResultSet listed) throws Exception {
            Map<String, Counts> counts = new LinkedHashMap<>();
            for (String field : fields) {
                Counts values = update(field, listed);
                if (!values.values().isEmpty()) {
                    counts.put(field, values);
                }
            }
            return counts;
        }

        /**
         * Typed fields of the case ({@code IndexItem.getMetadataTypes}) that start
         * with {@code prefix}; the facet panel lists them in its group "All"
         * ({@code FieldGroups}, task T109).
         */
        private static List<String> listedFields(String prefix) {
            List<String> fields = new ArrayList<>();
            for (String field : IndexItem.getMetadataTypes().keySet()) {
                String listed = LocalizedProperties.getLocalizedField(field);
                if (listed.startsWith(prefix)) {
                    fields.add(listed);
                }
            }
            Collections.sort(fields);
            return fields;
        }

        /** The fields of {@code counts} by the items with a value, most first. */
        private static List<String> byItemCount(Map<String, Counts> counts) {
            List<String> sorted = new ArrayList<>(counts.keySet());
            sorted.sort(Comparator
                    .comparingLong((String field) -> -counts.get(field).values().stream()
                            .mapToLong(ValueCount::getCount).sum())
                    .thenComparing(Comparator.naturalOrder()));
            return sorted;
        }

        // --------------------------------------------------------------
        // the legacy metadata panel

        /** {@code MetadataPanel.getHighlightTerms} over the selected values ({@code MetadataPanel.java:419-446}). */
        private static Set<String> legacyFacetTerms(String field, List<ValueCount> selected) {
            if (field == null || selected.isEmpty()) {
                return Collections.emptySet();
            }
            boolean isLiteralValueFacet = field.startsWith(RegexTask.REGEX_PREFIX)
                    || field.startsWith(NamedEntityTask.NER_PREFIX)
                    || field.startsWith(ExtraProperties.YARA_MATCH_PREFIX);
            if (!isLiteralValueFacet) {
                return Collections.emptySet();
            }
            Set<String> highlightTerms = new HashSet<>();
            for (ValueCount item : selected) {
                highlightTerms.add(item.getVal());
                if (highlightTerms.size() >= LEGACY_MAX_TERMS) {
                    break;
                }
            }
            return highlightTerms;
        }

        /** {@code MetadataPanel.getHighlightQuery} ({@code MetadataPanel.java:448-479}). */
        private Query legacyFacetQuery(Set<String> terms) throws Exception {
            if (terms.isEmpty()) {
                return null;
            }
            QueryBuilder stdParser = new QueryBuilder(source);
            ComplexPhraseQueryParser complexPhraseParser = new ComplexPhraseQueryParser(IndexItem.CONTENT,
                    source.getAnalyzer());
            stdParser.setAllowLeadingWildcard(true);
            complexPhraseParser.setAllowLeadingWildcard(true);

            BooleanQuery.Builder builder = new BooleanQuery.Builder();
            for (String term : terms) {
                try {
                    String queryStr = "*" + legacyRemoveIllegalChars(term).trim() + "*";
                    Query query;
                    if (queryStr.contains(" ")) {
                        query = complexPhraseParser.parse("\"" + queryStr + "\"");
                    } else {
                        query = stdParser.getQuery(queryStr);
                    }
                    builder.add(query, Occur.SHOULD);
                } catch (Exception e) {
                    // the legacy panel printed the stack trace and went on
                    LOGGER.info("The legacy facet query leaves '{}' out: {}", term, e.toString());
                }
            }
            return builder.build();
        }

        /** {@code MetadataPanel.removeIllegalChars} ({@code MetadataPanel.java:481-492}). */
        private static String legacyRemoveIllegalChars(String s) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                int c = s.codePointAt(i);
                if (!Character.isLetterOrDigit(c)) {
                    sb.append(' ');
                } else {
                    sb.appendCodePoint(c);
                }
            }
            return sb.toString();
        }

        private static List<String> values(List<ValueCount> selected) {
            List<String> values = new ArrayList<>(selected.size());
            for (ValueCount value : selected) {
                values.add(value.getVal());
            }
            return values;
        }
    }
}
