package iped.rcp.views;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.index.PrefixCodedTerms;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermInSetQuery;
import org.junit.jupiter.api.Test;

import iped.app.ui.ReferencingTableModel;
import iped.engine.task.HashTask;
import iped.parsers.ares.AresParser;
import iped.parsers.emule.KnownMetParser;
import iped.parsers.shareaza.ShareazaLibraryDatParser;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;

/**
 * T134 (inventory TA-05) — the references of the P2P lists and the scroll of
 * their previews, against the legacy table models:
 * <ul>
 * <li>{@link RelatedItemsQueries#referencing} builds the query of the legacy
 * {@code ReferencingTableModel.createQuery} for a {@code known.met} of the
 * type of upstream #2424/#3076 ({@code application/x-emule-known-met}) and of
 * the legacy one ({@code application/x-emule}, cases processed before): the
 * items with the eDonkey hashes it shares; and for an Ares library (SHA-1), a
 * Shareaza library (MD5) and any other list (the hash);</li>
 * <li>{@link RelatedItemsQueries#referencedByScrollName} gives the name the
 * preview of an item chosen in the "referenced by" table scrolls to, the rule
 * of {@code ReferencedByTableModel.valueChanged} ({@code :61-75}): the eDonkey
 * hash of the listed item in a {@code known.met} of either type, its SHA-1 in
 * an Ares library, its MD5 in a Shareaza library and its hash elsewhere. The
 * legacy method needs the legacy {@code App} and loads the item at once, so
 * the rule is checked against its code here, and the scroll itself in the web
 * engine by the SWTBot {@code ChatViewerTest}.</li>
 * </ul>
 */
class ReferencedByScrollTest {

    private static final String MD5 = "0123456789ABCDEF0123456789ABCDEF";
    private static final String SHA1 = "0123456789ABCDEF0123456789ABCDEF01234567";
    private static final String EDONKEY = "FEDCBA9876543210FEDCBA9876543210";
    private static final String HASH = "AABBCCDDEEFF00112233445566778899";

    @Test
    void theKnownMetOfBothTypesReferencesTheItemsOfItsEdonkeyHashes() {
        assertTrue(KnownMetParser.isKnownMetMimeType(KnownMetParser.EMULE_KNOWN_MET_MIME_TYPE));
        assertTrue(KnownMetParser.isKnownMetMimeType(KnownMetParser.EMULE_KNOWN_MET_LEGACY_MIME_TYPE));
        for (String type : List.of(KnownMetParser.EMULE_KNOWN_MET_MIME_TYPE,
                KnownMetParser.EMULE_KNOWN_MET_LEGACY_MIME_TYPE)) {
            Query query = compare(list("41", type, EDONKEY, "00112233445566778899AABBCCDDEEFF"));
            assertEquals(HashTask.HASH.EDONKEY.toString(), sharedHashesField(query), type);
        }
    }

    @Test
    void theOtherListsReferenceTheItemsOfTheHashOfTheirKind() {
        assertEquals(HashTask.HASH.SHA1.toString(), sharedHashesField(compare(list("42", AresParser.ARES_MIME_TYPE, SHA1))));
        assertEquals(HashTask.HASH.MD5.toString(),
                sharedHashesField(compare(list("43", ShareazaLibraryDatParser.LIBRARY_DAT_MIME_TYPE, MD5))));
        assertEquals(BasicProps.HASH, sharedHashesField(compare(list("44", "application/x-whatsapp-chat", HASH))));
        assertEquals(BasicProps.HASH, sharedHashesField(compare(list("45", null, HASH, "   "))),
                "a list without a type: the hash; blank hashes are left out");
    }

    @Test
    void theReferencedByScrollIsTheLegacyHashOfTheChosenList() {
        Document listed = new Document();
        listed.add(new StoredField(BasicProps.ID, "7"));
        listed.add(new StoredField(HashTask.HASH.MD5.toString(), MD5));
        listed.add(new StoredField(HashTask.HASH.SHA1.toString(), SHA1));
        listed.add(new StoredField(HashTask.HASH.EDONKEY.toString(), EDONKEY));
        listed.add(new StoredField(BasicProps.HASH, HASH));
        assertEquals(EDONKEY, RelatedItemsQueries.referencedByScrollName(listed, KnownMetParser.EMULE_KNOWN_MET_MIME_TYPE),
                "the new known.met type");
        assertEquals(EDONKEY,
                RelatedItemsQueries.referencedByScrollName(listed, KnownMetParser.EMULE_KNOWN_MET_LEGACY_MIME_TYPE),
                "the legacy known.met type");
        assertEquals(SHA1, RelatedItemsQueries.referencedByScrollName(listed, AresParser.ARES_MIME_TYPE));
        assertEquals(MD5, RelatedItemsQueries.referencedByScrollName(listed, ShareazaLibraryDatParser.LIBRARY_DAT_MIME_TYPE));
        assertEquals(HASH, RelatedItemsQueries.referencedByScrollName(listed, "application/x-whatsapp-chat"),
                "a chat: the check box of the attachment, named by its hash");
        assertEquals(HASH, RelatedItemsQueries.referencedByScrollName(listed, null));
        assertNull(RelatedItemsQueries.referencedByScrollName(null, KnownMetParser.EMULE_KNOWN_MET_MIME_TYPE),
                "no listed document, no scroll");
        Document withoutEdonkey = new Document();
        withoutEdonkey.add(new StoredField(BasicProps.HASH, HASH));
        assertNull(RelatedItemsQueries.referencedByScrollName(withoutEdonkey, KnownMetParser.EMULE_KNOWN_MET_MIME_TYPE),
                "an item without an eDonkey hash has no entry in a known.met");
    }

    // ------------------------------------------------------------------

    /**
     * The query of {@link RelatedItemsQueries#referencing} equals the one of
     * the legacy {@code ReferencingTableModel.createQuery} (text and Lucene
     * equality) for {@code doc}.
     */
    private static Query compare(Document doc) {
        Query expected = new ReferencingTableModel().createQuery(doc);
        Query actual = RelatedItemsQueries.referencing(null, doc);
        assertNotNull(actual, "the RCP builds a query where the legacy references items: " + expected);
        assertEquals(expected.toString(), actual.toString());
        assertEquals(expected, actual);
        return actual;
    }

    /** A list of type {@code type} that shares {@code hashes}. */
    private static Document list(String id, String type, String... hashes) {
        Document doc = new Document();
        doc.add(new StoredField(BasicProps.ID, id));
        if (type != null) {
            doc.add(new StoredField(BasicProps.CONTENTTYPE, type));
        }
        for (String hash : hashes) {
            doc.add(new StoredField(ExtraProperties.SHARED_HASHES, hash));
        }
        return doc;
    }

    /** The field of the shared hashes clause of a references query. */
    private static String sharedHashesField(Query query) {
        List<String> fields = new ArrayList<>();
        for (BooleanClause clause : ((BooleanQuery) query).clauses()) {
            if (clause.getQuery() instanceof TermInSetQuery terms) {
                PrefixCodedTerms.TermIterator iterator = terms.getTermData().iterator();
                assertNotNull(iterator.next(), "the shared hashes clause has terms: " + query);
                fields.add(iterator.field());
            }
        }
        assertEquals(1, fields.size(), "one clause of shared hashes: " + query);
        assertTrue(Set.of(HashTask.HASH.EDONKEY.toString(), HashTask.HASH.SHA1.toString(), HashTask.HASH.MD5.toString(),
                BasicProps.HASH).contains(fields.get(0)), fields.get(0));
        return fields.get(0);
    }
}
