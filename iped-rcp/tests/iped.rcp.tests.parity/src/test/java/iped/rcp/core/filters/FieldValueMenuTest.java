package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.SortedNumericDocValuesField;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;
import iped.rcp.core.filters.FieldValueMenu.Entry;
import iped.rcp.core.filters.FieldValueMenu.Kind;
import iped.rcp.tests.parity.UiLocale;

/**
 * Task T187, first step (inventory TB-17): the entries of the value menu of a
 * cell ({@link FieldValueMenu}, the legacy {@code FieldValuePopupMenu}), the
 * expressions of its query filters (the legacy {@code TableHeaderFilterManager}),
 * the column filters set ({@link ColumnFilters}) and the slot that holds it
 * ({@link FilterStateService#updateSlot}), without a case: the field types
 * come from a small index in memory. {@code ColumnFilterParityTest} compares
 * the menus and the listings with the legacy ones over the case copy.
 */
class FieldValueMenuTest {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    private static final String TEXT = "t187:text";
    private static final String TEXTS = "t187:texts";
    private static final String LONG = "t187:long";
    private static final String LONGS = "t187:longs";
    private static final String DOUBLE = "t187:double";
    /** A numeric field whose name the query does not escape. */
    private static final String PLAIN_LONG = "t187long";

    private static FieldInfos fieldInfos;

    @BeforeAll
    static void index() throws IOException {
        MetadataUtil.setMetadataType(TEXT, String.class);
        MetadataUtil.setMetadataType(TEXTS, String.class);
        MetadataUtil.setMetadataType(LONG, Long.class);
        MetadataUtil.setMetadataType(LONGS, Long.class);
        MetadataUtil.setMetadataType(DOUBLE, Double.class);
        MetadataUtil.setMetadataType(PLAIN_LONG, Long.class);
        try (ByteBuffersDirectory directory = new ByteBuffersDirectory()) {
            try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
                Document doc = new Document();
                doc.add(new SortedDocValuesField(TEXT, new BytesRef("abc")));
                doc.add(new SortedSetDocValuesField(TEXTS, new BytesRef("a")));
                doc.add(new SortedSetDocValuesField(TEXTS, new BytesRef("b")));
                doc.add(new NumericDocValuesField(LONG, 1234));
                doc.add(new SortedNumericDocValuesField(LONGS, 1));
                doc.add(new SortedNumericDocValuesField(LONGS, 2));
                doc.add(new NumericDocValuesField(PLAIN_LONG, 7));
                writer.addDocument(doc);
            }
            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                fieldInfos = FieldInfos.getMergedFieldInfos(reader);
            }
        }
    }

    private static List<Kind> kinds(FieldValueMenu menu) {
        List<Kind> kinds = new ArrayList<>();
        for (Entry entry : menu.entries()) {
            kinds.add(entry.kind());
        }
        return kinds;
    }

    /**
     * A text of one value: the value, "equals", "starts with", "contains",
     * "does not contain", "empty" and "not empty".
     */
    @Test
    void aTextOfOneValueHasTheEntriesOfAText() throws Throwable {
        UiLocale.run(Locale.ENGLISH, () -> {
            FieldValueMenu menu = FieldValueMenu.of(fieldInfos, TEXT, "a | b");
            assertTrue(menu.showsValue());
            assertFalse(menu.isDate());
            assertEquals(List.of(Kind.EQUALS, Kind.STARTS_WITH, Kind.CONTAINS, Kind.NOT_CONTAINS, Kind.EMPTY,
                    Kind.NON_EMPTY), kinds(menu));
            // a field of one value is never split, whatever the text
            assertEquals(List.of("a | b"), menu.entries().get(0).values());
            assertFalse(menu.entries().get(0).isSubmenu());
            assertEquals(List.of(), menu.entries().get(4).values());
            assertEquals("t187\\:text:\"a \\| b\"", menu.expressionOf(Kind.CONTAINS, " a | b "));
            assertEquals("-t187\\:text:\"a \\| b\"", menu.expressionOf(Kind.NOT_CONTAINS, "a | b"));
            assertEquals("-t187\\:text:?*", menu.expressionOf(Kind.EMPTY, "ignored"));
            assertEquals("t187\\:text:?*", menu.expressionOf(Kind.NON_EMPTY, "ignored"));
            assertNull(menu.expressionOf(Kind.EQUALS, "a | b"));
            assertNull(menu.expressionOf(Kind.STARTS_WITH, "a | b"));
        });
    }

    /**
     * A field of several values: a valued entry whose cell shows several
     * values is a submenu with an item per value; with one value, an item.
     * A field the index has no doc values of counts as one of several, as the
     * legacy {@code isSingleValuedField}.
     */
    @Test
    void aFieldOfSeveralValuesHasASubmenuPerValue() throws Throwable {
        UiLocale.run(Locale.ENGLISH, () -> {
            FieldValueMenu menu = FieldValueMenu.of(fieldInfos, TEXTS, "a | b | c ...");
            assertEquals(List.of(Kind.EQUALS, Kind.STARTS_WITH, Kind.CONTAINS, Kind.NOT_CONTAINS, Kind.EMPTY,
                    Kind.NON_EMPTY), kinds(menu));
            for (Entry entry : menu.entries().subList(0, 4)) {
                assertTrue(entry.isSubmenu(), entry.kind().name());
                // the legacy split keeps the cut mark with the last value
                assertEquals(List.of("a", "b", "c ..."), entry.values());
            }
            FieldValueMenu one = FieldValueMenu.of(fieldInfos, TEXTS, "a");
            assertFalse(one.entries().get(0).isSubmenu());
            assertEquals(List.of("a"), one.entries().get(0).values());
            assertTrue(FieldValueMenu.of(fieldInfos, "t187:absent", "x | y").entries().get(0).isSubmenu());
            assertTrue(FieldValueMenu.of(null, TEXT, "x | y").entries().get(0).isSubmenu());

            FieldValueMenu numbers = FieldValueMenu.of(fieldInfos, LONGS, "1 | 2");
            assertEquals(List.of(Kind.EQUALS, Kind.LESS_THAN, Kind.GREATER_THAN, Kind.EMPTY, Kind.NON_EMPTY),
                    kinds(numbers));
            assertEquals(List.of("1", "2"), numbers.entries().get(1).values());
        });
    }

    /**
     * A number: "equals", "less than" and "greater than", with the ranges of
     * the text of the cell; "empty" and "not empty" read the type of the
     * field, also for a number with a colon in its name, which the legacy
     * manager took for a text by the type of the escaped name (DV-80).
     */
    @Test
    void aNumberHasTheRanges() throws Throwable {
        UiLocale.run(PT_BR, () -> {
            FieldValueMenu menu = FieldValueMenu.of(fieldInfos, LONG, "1.234");
            assertEquals(List.of(Kind.EQUALS, Kind.LESS_THAN, Kind.GREATER_THAN, Kind.EMPTY, Kind.NON_EMPTY),
                    kinds(menu));
            assertEquals("t187\\:long:[* TO 1.234]", menu.expressionOf(Kind.LESS_THAN, "1.234"));
            assertEquals("t187\\:long:[1.234 TO *]", menu.expressionOf(Kind.GREATER_THAN, " 1.234 "));
            assertEquals("-t187\\:long:[* TO *]", menu.expressionOf(Kind.EMPTY, null));
            assertEquals("t187\\:long:[* TO *]", menu.expressionOf(Kind.NON_EMPTY, null));
            FieldValueMenu plain = FieldValueMenu.of(fieldInfos, PLAIN_LONG, "7");
            assertEquals("-t187long:[* TO *]", plain.expressionOf(Kind.EMPTY, null));
            assertEquals("t187long:[* TO *]", plain.expressionOf(Kind.NON_EMPTY, null));
        });
    }

    /**
     * A date in the pattern of the cell dates: "before" and "after", whose
     * ranges use the date of the index; a date of the index (a row of the
     * timeline view) stays as it is; the date of a FAT item without the time
     * is a text.
     */
    @Test
    void aDateHasBeforeAndAfterOverTheDateOfTheIndex() throws Throwable {
        UiLocale.run(PT_BR, () -> {
            // the symbols of the dates: English, as the configuration of a case
            // sets the default locale when it opens (LocaleConfig), in the
            // legacy UI and in the RCP; the pattern is the one of the catalog
            Locale.setDefault(Locale.ENGLISH);
            FieldValueMenu menu = FieldValueMenu.of(fieldInfos, BasicProps.CREATED, "28/10/2025 23:25:29 UTC");
            assertTrue(menu.isDate());
            assertEquals(List.of(Kind.EQUALS, Kind.BEFORE, Kind.AFTER, Kind.EMPTY, Kind.NON_EMPTY), kinds(menu));
            assertEquals("created:[* TO 2025\\-10\\-28T23\\:25\\:29Z]",
                    menu.expressionOf(Kind.BEFORE, "28/10/2025 23:25:29 UTC"));
            assertEquals("created:[2025\\-10\\-28T23\\:25\\:29Z TO *]",
                    menu.expressionOf(Kind.AFTER, "28/10/2025 23:25:29 UTC"));
            FieldValueMenu timeline = FieldValueMenu.of(fieldInfos, BasicProps.TIMESTAMP, "2025-10-28T23:25:29Z");
            assertTrue(timeline.isDate());
            assertEquals("timeStamp:[* TO 2025\\-10\\-28T23\\:25\\:29Z]",
                    timeline.expressionOf(Kind.BEFORE, "2025-10-28T23:25:29Z"));
            FieldValueMenu fat = FieldValueMenu.of(fieldInfos, BasicProps.ACCESSED, "28/10/2025");
            assertFalse(fat.isDate());
            assertEquals(Kind.STARTS_WITH, fat.entries().get(1).kind());
        });
        UiLocale.run(Locale.ENGLISH, () -> {
            FieldValueMenu menu = FieldValueMenu.of(fieldInfos, BasicProps.MODIFIED, "10/28/2025 23:25:29 UTC");
            assertTrue(menu.isDate());
            assertEquals("modified:[* TO 2025\\-10\\-28T23\\:25\\:29Z]",
                    menu.expressionOf(Kind.BEFORE, "10/28/2025 23:25:29 UTC"));
        });
    }

    /** An empty cell: no value, only "empty" and "not empty". */
    @Test
    void anEmptyCellHasOnlyEmptyAndNotEmpty() throws Throwable {
        UiLocale.run(Locale.ENGLISH, () -> {
            for (String empty : new String[] { "", null }) {
                FieldValueMenu menu = FieldValueMenu.of(fieldInfos, TEXT, empty);
                assertFalse(menu.showsValue());
                assertFalse(menu.isDate());
                assertEquals(List.of(Kind.EMPTY, Kind.NON_EMPTY), kinds(menu));
            }
        });
    }

    /** The texts of the entries are the legacy keys of the catalog, unformatted, in each language. */
    @Test
    void theEntriesShowTheTextsOfTheLegacyMenu() throws Throwable {
        for (Locale locale : new Locale[] { Locale.ENGLISH, PT_BR }) {
            UiLocale.run(locale, () -> {
                Properties catalog = UiLocale.catalog("iped-desktop-messages", locale);
                for (Kind kind : Kind.values()) {
                    assertEquals(catalog.getProperty(kind.key()), kind.text(), kind.key());
                }
            });
        }
    }

    /**
     * The value filters as the legacy ones are made: a number read from the
     * text of the cell without its separators, a real number that does not
     * read fails as the legacy constructor fails, "starts with" refuses a
     * number; the labels are the {@code toString} of the legacy filters.
     */
    @Test
    void theValueFiltersAreMadeAsTheLegacyOnes() throws Throwable {
        UiLocale.run(PT_BR, () -> {
            ColumnFilter.Equals number = (ColumnFilter.Equals) ColumnFilters.equalTo(LONG, "1.234");
            assertEquals(1234, number.refVal);
            assertEquals("t187:long=\"1.234\"", number.label());
            assertThrows(NumberFormatException.class, () -> ColumnFilters.equalTo(DOUBLE, "0,5"));
            assertThrows(NumberFormatException.class, () -> ColumnFilters.equalTo(LONG, "1.234 ..."));
            assertThrows(UnsupportedOperationException.class, () -> ColumnFilters.startsWith(LONG, "1"));
            assertEquals("t187:text=ab*", ColumnFilters.startsWith(TEXT, "ab").label());
            assertNull(number.query());
            FieldValueMenu menu = FieldValueMenu.of(fieldInfos, DOUBLE, "0,5");
            assertThrows(NumberFormatException.class, () -> menu.filterOf(Kind.EQUALS, "0,5", null));
        });
    }

    /**
     * The set of the column filters: one filter per field, a new filter of a
     * field in the place of the one it had, the AND of the queries of the
     * query filters (none with value filters only), the labels in order.
     */
    @Test
    void theColumnFiltersKeepOneFilterPerField() {
        ColumnFilter contains = new ColumnFilter.Expression(TEXT, "t187\\:text:\"a\"",
                new TermQuery(new Term(TEXT, "a")));
        ColumnFilter equals = ColumnFilters.equalTo(TEXTS, "b");
        ColumnFilter other = new ColumnFilter.Expression(TEXT, "t187\\:text:?*", new TermQuery(new Term(TEXT, "z")));

        assertTrue(ColumnFilters.NONE.isEmpty());
        assertNull(ColumnFilters.NONE.query());
        ColumnFilters set = ColumnFilters.NONE.with(equals);
        assertNull(set.query());
        set = set.with(contains);
        assertEquals("t187:texts=\"b\", t187\\:text:\"a\"", set.label());
        BooleanQuery query = (BooleanQuery) set.query();
        assertEquals(1, query.clauses().size());
        assertEquals(BooleanClause.Occur.MUST, query.clauses().get(0).getOccur());
        ColumnFilters replaced = set.with(other);
        assertEquals(List.of(equals, other), replaced.filters());
        assertSame(other, replaced.filterOf(TEXT));
        assertTrue(replaced.isFiltered(TEXTS));
        assertFalse(replaced.without(TEXTS).isFiltered(TEXTS));
        assertSame(replaced, replaced.without("t187:absent"));
        assertEquals(List.of(equals, contains), set.filters(), "a set never changes");
    }

    /**
     * The slot of the column filters: both legs and the label set as one
     * change, the set read back from it, the slot announced as cleared with
     * its last filter, and cleared by "clear all".
     */
    @Test
    void theColumnFiltersFillBothLegsOfTheirSlotAsOneChange() {
        FilterStateService state = new FilterStateService();
        List<String> events = new ArrayList<>();
        state.addChangeListener(() -> events.add("changed"));
        state.addSlotClearedListener(slot -> events.add("cleared " + slot));
        ColumnFilter contains = new ColumnFilter.Expression(TEXT, "t187\\:text:\"a\"",
                new TermQuery(new Term(TEXT, "a")));
        ColumnFilter equals = ColumnFilters.equalTo(TEXTS, "b");

        ColumnFilters.set(state, contains);
        assertEquals(List.of("changed"), events);
        assertTrue(state.hasQueryFilters());
        assertTrue(state.hasResultSetFilters());
        assertEquals("t187\\:text:\"a\"", state.getActiveFilters().get(FilterStateService.COLUMNS));
        ColumnFilters.set(state, equals);
        assertEquals(List.of(contains, equals), ColumnFilters.of(state).filters());
        assertEquals("t187\\:text:\"a\", t187:texts=\"b\"", state.getActiveFilters().get(FilterStateService.COLUMNS));

        events.clear();
        ColumnFilters.remove(state, TEXT);
        assertFalse(state.hasQueryFilters(), "no query filter left");
        assertEquals(List.of(equals), ColumnFilters.of(state).filters());
        assertEquals(List.of("changed"), events);
        ColumnFilters.remove(state, TEXTS);
        assertEquals(List.of("changed", "cleared " + FilterStateService.COLUMNS, "changed"), events);
        assertFalse(state.hasFilters());
        assertSame(ColumnFilters.NONE, ColumnFilters.of(state));

        ColumnFilters.set(state, contains);
        state.clearAll();
        assertSame(ColumnFilters.NONE, ColumnFilters.of(state));
        assertFalse(state.getActiveFilters().containsKey(FilterStateService.COLUMNS));
    }
}
