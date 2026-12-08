package iped.rcp.core.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.Test;

import iped.engine.lucene.SlowCompositeReaderWrapper;

/**
 * T156 (inventory FI-09): the terms a facet filter selects are looked up
 * again on a later version of the index, whose doc-values ords moved. The
 * case is reopened over each commit of a near-live processing, and new terms
 * shift the ords of the terms after them: the ord of a term on the old index
 * selects another term on the new one. The index of the case is read through
 * the {@link SlowCompositeReaderWrapper} of the engine ({@code IPEDSource}),
 * whose ords span the segments; the second commit adds a segment, as a
 * commit of the processing does.
 *
 * <p>
 * Task T196 (c) (inventory FI-11): the terms a count keeps for its values
 * ({@link CountedTerms}, read while the count reads its index) select the same
 * values on the later index once the index of the count is closed, and keep
 * the texts of the values.
 */
class FacetSelectionTest {

    private static final String SORTED = "sorted";
    private static final String SORTED_SET = "sortedSet";

    @Test
    void theTermsOfASortedFieldSelectTheSameValuesOnALaterIndex() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, "beta", "delta");
            FacetSelection selection;
            try (DirectoryReader first = DirectoryReader.open(writer)) {
                SortedDocValues values = SlowCompositeReaderWrapper.wrap(first).getSortedDocValues(SORTED);
                assertEquals(List.of("beta", "delta"), terms(values));
                selection = FacetSelection.sortedTerms(values, Set.of(1));
            }
            assertEquals(FacetSelection.Kind.SORTED_TERMS, selection.kind());

            add(writer, "alpha", "gamma");
            try (DirectoryReader second = DirectoryReader.open(writer)) {
                LeafReader reader = SlowCompositeReaderWrapper.wrap(second);
                assertTrue(second.leaves().size() > 1, "the commit added a segment");
                SortedDocValues values = reader.getSortedDocValues(SORTED);
                assertEquals(List.of("alpha", "beta", "delta", "gamma"), terms(values));
                assertEquals("beta", values.lookupOrd(1).utf8ToString(), "the old ord now selects another term");
                Set<Integer> ords = FacetSelection.ordsOf(values, selection.terms());
                assertEquals(Set.of(2), ords, "the term is looked up again");
                assertEquals("delta", values.lookupOrd(2).utf8ToString());
            }
        }
    }

    @Test
    void theTermsOfASortedSetFieldSelectTheSameValuesOnALaterIndex() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, "m", "x");
            FacetSelection selection;
            try (DirectoryReader first = DirectoryReader.open(writer)) {
                SortedSetDocValues values = SlowCompositeReaderWrapper.wrap(first).getSortedSetDocValues(SORTED_SET);
                selection = FacetSelection.sortedSetTerms(values, new LinkedHashSet<>(List.of(0, 1)));
            }
            assertEquals(FacetSelection.Kind.SORTED_SET_TERMS, selection.kind());
            assertEquals(List.of("m", "x"), strings(selection.terms()));

            add(writer, "a", "n");
            try (DirectoryReader second = DirectoryReader.open(writer)) {
                SortedSetDocValues values = SlowCompositeReaderWrapper.wrap(second).getSortedSetDocValues(SORTED_SET);
                // a < m < n < x: the ords of m and x moved from 0 and 1 to 1 and 3
                assertEquals(Set.of(1, 3), FacetSelection.ordsOf(values, selection.terms()));
            }
        }
    }

    @Test
    void aTermTheIndexDoesNotHoldSelectsNothing() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, "only", "other");
            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                LeafReader leaf = SlowCompositeReaderWrapper.wrap(reader);
                List<BytesRef> missing = List.of(new BytesRef("absent"));
                assertEquals(Set.of(), FacetSelection.ordsOf(leaf.getSortedDocValues(SORTED), missing));
                assertEquals(Set.of(), FacetSelection.ordsOf(leaf.getSortedSetDocValues(SORTED_SET), missing));
                SortedDocValues none = null;
                assertEquals(Set.of(), FacetSelection.ordsOf(none, missing), "a field without doc values");
            }
        }
    }

    @Test
    void theTermsKeptByACountSelectTheSameValuesOnceItsIndexIsClosed() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, "beta", "delta", "omega");
            CountedTerms sorted;
            CountedTerms sortedSet;
            DirectoryReader first = DirectoryReader.open(writer);
            LeafReader reader = SlowCompositeReaderWrapper.wrap(first);
            // the ords of a count: ascending, every value with items
            sorted = CountedTerms.read(reader.getSortedDocValues(SORTED), List.of(0, 1, 2));
            sortedSet = CountedTerms.read(reader.getSortedSetDocValues(SORTED_SET), List.of(1, 2));
            first.close();

            assertEquals(3, sorted.size());
            assertEquals("delta", sorted.text(1), "the text of a value once the index of the count is closed");
            assertEquals(null, sorted.text(7), "no value of the count");
            assertTrue(sorted.holds(Set.of(0, 2)));
            assertTrue(!sortedSet.holds(Set.of(0, 2)), "ord 0 was not counted");
            FacetSelection chosen = FacetSelection.terms(FacetSelection.Kind.SORTED_TERMS,
                    sorted.terms(new LinkedHashSet<>(List.of(2, 1))));
            FacetSelection chosenSet = FacetSelection.terms(FacetSelection.Kind.SORTED_SET_TERMS,
                    sortedSet.terms(Set.of(2)));
            assertEquals(List.of("omega", "delta"), strings(chosen.terms()), "in the order of the chosen ords");

            add(writer, "alpha", "gamma");
            try (DirectoryReader second = DirectoryReader.open(writer)) {
                LeafReader later = SlowCompositeReaderWrapper.wrap(second);
                // alpha < beta < delta < gamma < omega: delta and omega moved from 1 and 2 to 2 and 4
                assertEquals(new LinkedHashSet<>(List.of(4, 2)),
                        FacetSelection.ordsOf(later.getSortedDocValues(SORTED), chosen.terms()));
                assertEquals(Set.of(4), FacetSelection.ordsOf(later.getSortedSetDocValues(SORTED_SET),
                        chosenSet.terms()));
            }
        }
    }

    @Test
    void binsAndPositionsKeepTheirOrdsAndValuesKeepTheirNumbers() {
        assertEquals(Set.of(3, 1), FacetSelection.bins(Set.of(3, 1)).ords());
        assertEquals(FacetSelection.Kind.POSITIONS, FacetSelection.positions(Set.of(0)).kind());
        FacetSelection values = FacetSelection.values(List.of(2.5, -1.0));
        assertEquals(FacetSelection.Kind.VALUES, values.kind());
        assertEquals(Set.of(2.5, -1.0), values.values());
        assertEquals(Set.of(), values.ords());
    }

    /** One document per value, each with the value in both fields, committed as one segment. */
    private static void add(IndexWriter writer, String... values) throws IOException {
        for (String value : values) {
            Document document = new Document();
            document.add(new SortedDocValuesField(SORTED, new BytesRef(value)));
            document.add(new SortedSetDocValuesField(SORTED_SET, new BytesRef(value)));
            writer.addDocument(document);
        }
        writer.commit();
    }

    private static List<String> terms(SortedDocValues values) throws IOException {
        List<String> terms = new ArrayList<>();
        for (int ord = 0; ord < values.getValueCount(); ord++) {
            terms.add(values.lookupOrd(ord).utf8ToString());
        }
        return terms;
    }

    private static List<String> strings(List<BytesRef> terms) {
        List<String> strings = new ArrayList<>();
        for (BytesRef term : terms) {
            strings.add(term.utf8ToString());
        }
        return strings;
    }
}
