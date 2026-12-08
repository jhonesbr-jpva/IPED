package iped.rcp.core.metadata;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.util.BytesRef;

/**
 * The terms of the values of one count of a facet of terms, read from the
 * doc values of the count when the values are counted (task T196 (c),
 * inventory FI-11, FR-029). The ord of a counted value is its position among
 * the sorted terms of the index it was counted on: once a near-live reload has
 * closed that index, the ord gives neither the text of the value nor the term
 * a filter of it looks up again on the new index ({@link FacetSelection}).
 * Kept here, the terms give both for as long as the values are listed, so a
 * "Filter" of the values of an old count still builds its filter.
 *
 * <p>
 * The terms of all the counted values share one byte array, with the ords in
 * ascending order and the start of each term, which costs the bytes of the
 * terms plus eight bytes a value. Immutable once read, so any thread reads it.
 */
final class CountedTerms {

    /** Reads the term of an ord from doc values of the count. */
    private interface Lookup {
        BytesRef term(int ord) throws IOException;
    }

    private final int[] ords;
    private final int[] starts;
    private final byte[] bytes;

    private CountedTerms(int[] ords, int[] starts, byte[] bytes) {
        this.ords = ords;
        this.starts = starts;
        this.bytes = bytes;
    }

    /** The terms of {@code ords} of the sorted doc values {@code values}. */
    static CountedTerms read(SortedDocValues values, Collection<Integer> ords) throws IOException {
        return read(values::lookupOrd, ords, values.getValueCount());
    }

    /** The terms of {@code ords} of the sorted set doc values {@code values}. */
    static CountedTerms read(SortedSetDocValues values, Collection<Integer> ords) throws IOException {
        return read(values::lookupOrd, ords, values.getValueCount());
    }

    /**
     * The terms of {@code ords} (of a count: distinct ords, ascending as the
     * count lists them, so the terms dictionary is read forward), each looked
     * up once; ords out of the doc values are left out.
     */
    private static CountedTerms read(Lookup lookup, Collection<Integer> ords, long valueCount) throws IOException {
        int[] sorted = ords.stream().mapToInt(Integer::intValue).filter(ord -> ord >= 0 && ord < valueCount)
                .sorted().distinct().toArray();
        int[] starts = new int[sorted.length + 1];
        byte[] bytes = new byte[Math.max(16, sorted.length * 16)];
        int length = 0;
        for (int i = 0; i < sorted.length; i++) {
            BytesRef term = lookup.term(sorted[i]);
            if (length + term.length > bytes.length) {
                long grown = Math.max((long) bytes.length * 2, (long) length + term.length);
                if (grown > Integer.MAX_VALUE - 8) {
                    throw new IOException("Too many bytes in the terms of a count: " + grown);
                }
                bytes = Arrays.copyOf(bytes, (int) grown);
            }
            System.arraycopy(term.bytes, term.offset, bytes, length, term.length);
            starts[i] = length;
            length += term.length;
        }
        starts[sorted.length] = length;
        return new CountedTerms(sorted, starts, length == bytes.length ? bytes : Arrays.copyOf(bytes, length));
    }

    /** The term of {@code ord}, sharing the bytes of this table, or {@code null} when the count has no such value. */
    BytesRef term(int ord) {
        int i = Arrays.binarySearch(ords, ord);
        return i < 0 ? null : new BytesRef(bytes, starts[i], starts[i + 1] - starts[i]);
    }

    /** The text of the term of {@code ord}, or {@code null} when the count has no such value. */
    String text(int ord) {
        int i = Arrays.binarySearch(ords, ord);
        return i < 0 ? null : new String(bytes, starts[i], starts[i + 1] - starts[i], StandardCharsets.UTF_8);
    }

    /** Whether every one of {@code ords} has its term here. */
    boolean holds(Collection<Integer> ords) {
        for (int ord : ords) {
            if (Arrays.binarySearch(this.ords, ord) < 0) {
                return false;
            }
        }
        return true;
    }

    /** The terms of {@code ords}, in their order; an ord without term is left out. */
    List<BytesRef> terms(Collection<Integer> ords) {
        List<BytesRef> terms = new ArrayList<>(ords.size());
        for (int ord : ords) {
            BytesRef term = term(ord);
            if (term != null) {
                terms.add(term);
            }
        }
        return Collections.unmodifiableList(terms);
    }

    /** Number of terms. */
    int size() {
        return ords.length;
    }
}
