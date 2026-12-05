package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;
import java.text.Collator;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexableField;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.LoadIndexFields;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.core.metadata.AutoManagedColumns;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Sample of the columns managed automatically (task T162, parity inventory
 * TB-13) over the reference case: after a search for the folders of the case
 * (a result that is neither the whole case nor empty), the fields the RCP
 * finds in use ({@link AutoManagedColumns#usedFields}) are the index fields
 * with a stored value in the items the legacy {@code getUsedCols} samples
 * (every {@code max(1, size / 50)}-th item of the result), read here
 * directly from the Lucene documents; the listing of the whole case does not
 * change the columns. Needs {@code -Dcase.dir}.
 */
class AutoManagedColumnsCaseTest {

    private static ICaseSessionManager manager;
    private static CaseSession session;
    private static SearchService searchService;

    @BeforeAll
    static void openCase() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the automatic columns test");
        manager = new CaseSessionService();
        session = manager.open(List.of(Path.of(caseDir)));
        searchService = new SearchService(manager);
    }

    @AfterAll
    static void closeCase() {
        if (manager != null) {
            manager.close();
        }
    }

    @Test
    void theListingOfTheWholeCaseKeepsTheColumns() {
        // a service of its own: nothing is listed in it yet
        ResultSet listing = new SearchService(manager).runInitialListing();
        assertNotNull(listing);
        assertEquals(session.getSource().getTotalItems(), listing.size(), "the listing holds every item");
        assertFalse(AutoManagedColumns.appliesTo(listing.size(), session.getSource().getTotalItems()));
    }

    @Test
    void theSampleHoldsTheStoredFieldsOfTheLegacySample() throws Exception {
        ResultSet folders = searchService.runSearch(BasicProps.ISDIR + ":true");
        IPEDMultiSource source = session.getSource();
        int total = source.getTotalItems();
        assumeTrue(AutoManagedColumns.appliesTo(folders.size(), total), "the case has no folders to sample");

        MultiSearchResult result = folders.result();
        NavigableSet<String> used = AutoManagedColumns.usedFields(source, result, () -> false);
        assertNotNull(used);

        // the legacy sample, read directly from the index, in a set that
        // ignores case and accents like the legacy one
        Set<String> indexFields = new HashSet<>(Arrays.asList(LoadIndexFields.getFields(source.getAtomicSources())));
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        Set<String> expected = new TreeSet<>(collator);
        int interval = Math.max(1, result.getLength() / AutoManagedColumns.MAX_ITEMS_TO_CHECK);
        int sampled = 0;
        for (int i = 0; i < result.getLength(); i += interval) {
            Document doc = source.getReader().document(source.getLuceneId(result.getItem(i)));
            for (IndexableField field : doc.getFields()) {
                if (indexFields.contains(field.name())) {
                    expected.add(field.name());
                }
            }
            sampled++;
        }
        assertEquals(List.copyOf(expected), List.copyOf(used), "fields in use in the " + sampled + " sampled folders");
        assertTrue(used.contains(BasicProps.ISDIR), "every folder stores isDir");
        assertNull(AutoManagedColumns.usedFields(source, result, () -> true), "a canceled sample gives nothing");
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T162 automatic columns: " + folders.size() + " folders of " + total + " items, "
                + sampled + " sampled, " + used.size() + " fields in use");
    }
}
