package iped.rcp.core.items;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.Field.Store;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.ItemId;
import iped.engine.localization.CategoryLocalization;
import iped.engine.util.Util;
import iped.localization.LocalizedProperties;
import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;
import iped.rcp.tests.parity.UiLocale;
import iped.utils.LocalizedFormat;

/**
 * Task T186 (inventory TB-16): the rules of the cell texts of the results
 * table ({@link CellText}), the legacy {@code ResultTableModel.getValueAt},
 * over synthetic documents in English and in Portuguese. The legacy model
 * itself is the oracle of {@code CellTextParityTest}, over the case copy and
 * over synthetic documents, in a child JVM (it reads the case through the
 * {@code App} frame); here the rules are restated with the values the legacy
 * code gives.
 */
class CellTextTest {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    private static final String TEXT = "t186:text";
    private static final String LONG = "t186:long";
    private static final String DOUBLE = "t186:double";
    private static final String BINARY = "t186:binary";

    private static final IItemId ITEM = new ItemId(0, 1);

    @BeforeAll
    static void fieldTypes() {
        MetadataUtil.setMetadataType(TEXT, String.class);
        MetadataUtil.setMetadataType(LONG, Long.class);
        MetadataUtil.setMetadataType(DOUBLE, Double.class);
        // the localized field and category names are process-wide singletons,
        // made in the language of their first use: made here, before the
        // language changes below, as any other test of this JVM would make them
        LocalizedProperties.getLocalizedField(BasicProps.CATEGORY);
        CategoryLocalization.getInstance();
    }

    private static Document doc(String field, String... values) {
        Document doc = new Document();
        for (String value : values) {
            doc.add(new StringField(field, value, Store.YES));
        }
        return doc;
    }

    /** Several values sorted by the collator at primary strength, kept in order when equal, cut after the tenth. */
    @Test
    void severalValuesAreSortedByTheCollatorAndCutAfterTheTenth() throws Throwable {
        UiLocale.run(Locale.ENGLISH, () -> {
            CellText text = CellText.create();
            assertEquals("A | á | a | b | c", text.of(ITEM, doc(TEXT, "b", "A", "c", "á", "a"), TEXT));
            List<String> twelve = IntStream.rangeClosed(1, 12).mapToObj(i -> String.format("v%02d", i))
                    .collect(Collectors.toList());
            List<String> shuffled = new ArrayList<>(twelve.subList(6, 12));
            shuffled.addAll(twelve.subList(0, 6));
            assertEquals(String.join(" | ", twelve.subList(0, 10)) + " ...",
                    text.of(ITEM, doc(TEXT, shuffled.toArray(String[]::new)), TEXT));
            assertEquals(String.join(" | ", twelve.subList(0, 10)),
                    text.of(ITEM, doc(TEXT, twelve.subList(0, 10).toArray(String[]::new)), TEXT));
            assertEquals(String.join(" | ", twelve.subList(0, 10)) + " ...",
                    text.of(ITEM, doc(TEXT, twelve.subList(0, 11).toArray(String[]::new)), TEXT));
            // trimmed as a whole, empty without values
            assertEquals("padded", text.of(ITEM, doc(TEXT, "  padded  "), TEXT));
            assertEquals("", text.of(ITEM, doc(TEXT), TEXT));
            // no highlight tags and no escaping in a name (DV-76)
            assertEquals("a&b <c>", text.of(ITEM, doc(BasicProps.NAME, "a&b <c>"), BasicProps.NAME));
        });
    }

    /** Numbers sorted numerically and formatted in the localized pattern; a value that is no number is an error. */
    @Test
    void numbersAreSortedNumericallyInTheLocalizedFormat() throws Throwable {
        UiLocale.run(Locale.ENGLISH, () -> {
            CellText text = CellText.create();
            assertEquals("-5 | 20 | 1,234,567", text.of(ITEM, doc(LONG, "1234567", "-5", "20"), LONG));
            assertEquals("0.5 | 1,000 | 1,234.25", text.of(ITEM, doc(DOUBLE, "1234.25", "1E3", "0.5"), DOUBLE));
            assertEquals("ERROR", text.of(ITEM, doc(LONG, "12", "abc"), LONG));
        });
        UiLocale.run(PT_BR, () -> {
            CellText text = CellText.create();
            assertEquals("-5 | 20 | 1.234.567", text.of(ITEM, doc(LONG, "1234567", "-5", "20"), LONG));
            assertEquals("0,5 | 1.000 | 1.234,25", text.of(ITEM, doc(DOUBLE, "1234.25", "1E3", "0.5"), DOUBLE));
            assertEquals("ERRO", text.of(ITEM, doc(LONG, "abc"), LONG));
        });
    }

    /**
     * The four dates of a file in the pattern of the catalog in UTC, the
     * access date of a FAT item without the time, the first of several dates,
     * and a text that is no date as it is.
     */
    @Test
    void theDatesOfAFileShowInThePatternOfTheCatalog() throws Throwable {
        String iso = "2019-03-10T14:05:09Z";
        UiLocale.run(Locale.ENGLISH, () -> {
            CellText text = CellText.create();
            assertEquals("03/10/2019 14:05:09 UTC", text.of(ITEM, doc(BasicProps.MODIFIED, iso), BasicProps.MODIFIED));
            assertEquals("03/10/2019 14:05:09 UTC", text.of(ITEM, doc(BasicProps.ACCESSED, iso), BasicProps.ACCESSED));
            Document fat = doc(BasicProps.ACCESSED, iso);
            fat.add(new StringField(CellText.IN_FAT_FS, "true", Store.YES));
            assertEquals("03/10/2019", text.of(ITEM, fat, BasicProps.ACCESSED));
            // the FAT mark changes the access date only
            fat.add(new StringField(BasicProps.CREATED, iso, Store.YES));
            assertEquals("03/10/2019 14:05:09 UTC", text.of(ITEM, fat, BasicProps.CREATED));
            assertEquals("03/10/2019 14:05:09 UTC",
                    text.of(ITEM, doc(BasicProps.CHANGED, "2020-01-01T00:00:00Z", iso), BasicProps.CHANGED));
            assertEquals("unknown", text.of(ITEM, doc(BasicProps.CREATED, "unknown"), BasicProps.CREATED));
            // other dates show the text of the index
            assertEquals(iso, text.of(ITEM, doc(TEXT, iso), TEXT));
        });
        UiLocale.run(PT_BR, () -> {
            CellText text = CellText.create();
            assertEquals("10/03/2019 14:05:09 UTC", text.of(ITEM, doc(BasicProps.CREATED, iso), BasicProps.CREATED));
            Document fat = doc(BasicProps.ACCESSED, iso);
            fat.add(new StringField(CellText.IN_FAT_FS, "true", Store.YES));
            assertEquals("10/03/2019", text.of(ITEM, fat, BasicProps.ACCESSED));
        });
    }

    /** A field without text values shows its binary values, as {@link BytesRef#toString()}. */
    @Test
    void binaryValuesShowAsTheirBytes() throws Throwable {
        UiLocale.run(Locale.ENGLISH, () -> {
            Document doc = new Document();
            doc.add(new StoredField(BINARY, new BytesRef(new byte[] { 0x0a, (byte) 0xff })));
            doc.add(new StoredField(BINARY, new BytesRef(new byte[] { 0x01 })));
            assertEquals("[a ff] | [1]", CellText.create().of(ITEM, doc, BINARY));
        });
    }

    /**
     * The categories sorted by their names in the index, then localized (in
     * the language the process-wide translation was made in; the parity
     * harness checks both languages).
     */
    @Test
    void theCategoriesAreLocalized() {
        CategoryLocalization categories = CategoryLocalization.getInstance();
        assertEquals(
                categories.getLocalizedCategory("Documents") + " | " + categories.getLocalizedCategory("Spreadsheets"),
                CellText.create().of(ITEM, doc(BasicProps.CATEGORY, "Spreadsheets", "Documents"),
                        BasicProps.CATEGORY));
    }

    /** The other columns: the row number, the score and the bookmarks (each "|" doubled, as the legacy text). */
    @Test
    void theRowNumberTheScoreAndTheBookmarks() {
        assertEquals(LocalizedFormat.format(1), CellText.rowNumber(0));
        assertEquals(LocalizedFormat.format(1234), CellText.rowNumber(1233));
        assertEquals("0.5", CellText.score(0.5f));
        assertEquals(String.valueOf(Float.valueOf(1.25E-4f)), CellText.score(1.25E-4f));
        for (List<String> names : List.of(List.<String> of(), List.of("x|y"), List.of("a|b", "c", "d"))) {
            assertEquals(Util.concatStrings(new ArrayList<>(names), true), CellText.bookmarks(names));
        }
        assertEquals("a||b | c", CellText.bookmarks(List.of("a|b", "c")));
    }

    /** The access date brings the FAT mark with it. */
    @Test
    void theStoredFieldsOfTheAccessDateCarryTheFatMark() {
        assertEquals(Set.of(BasicProps.NAME), CellText.storedFields(List.of(BasicProps.NAME)));
        assertEquals(Set.of(BasicProps.NAME, BasicProps.ACCESSED, CellText.IN_FAT_FS),
                CellText.storedFields(List.of(BasicProps.NAME, BasicProps.ACCESSED)));
    }
}
