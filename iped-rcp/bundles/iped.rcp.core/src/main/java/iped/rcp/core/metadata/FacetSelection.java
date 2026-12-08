package iped.rcp.core.metadata;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.util.BytesRef;

/**
 * What a facet filter selects, in the form that selects it again on another
 * version of the index (task T156, inventory FI-09): the ords of
 * {@link MetadataAggregator#getIdsWithOrd} are positions that only hold for
 * the index and the result they were counted on.
 *
 * <ul>
 * <li>{@link Kind#BINS}: the bins of a numeric facet with ranges. A bin is a
 * value interval fixed by the bin state of the count (scale, bounds), which a
 * rebuilt filter copies ({@link MetadataAggregator#on}): the same ords select
 * the same intervals on any index.</li>
 * <li>{@link Kind#VALUES}: the values of a numeric facet without ranges. Their
 * ords are positions among the sorted distinct values of the result being
 * filtered, which new items change: a rebuilt filter finds the positions of
 * these values in each result it filters.</li>
 * <li>{@link Kind#POSITIONS}: ords of a numeric facet without ranges whose
 * values are not known (a filter built from ords only): kept as they
 * are.</li>
 * <li>{@link Kind#SORTED_TERMS} and {@link Kind#SORTED_SET_TERMS}: the terms of
 * a facet of sorted (set) doc values. Their ords are positions in the sorted
 * terms of the whole index, which new terms shift: a rebuilt filter looks the
 * terms up again ({@link #ordsOf}).</li>
 * <li>{@link Kind#NONE}: the field has no doc values the filter reads; it keeps
 * nothing.</li>
 * </ul>
 * Immutable.
 */
final class FacetSelection {

    enum Kind {
        BINS, VALUES, POSITIONS, SORTED_TERMS, SORTED_SET_TERMS, NONE
    }

    private final Kind kind;
    private final Set<Integer> ords;
    private final Set<Double> values;
    private final List<BytesRef> terms;

    private FacetSelection(Kind kind, Set<Integer> ords, Set<Double> values, List<BytesRef> terms) {
        this.kind = kind;
        this.ords = ords;
        this.values = values;
        this.terms = terms;
    }

    static FacetSelection bins(Set<Integer> ords) {
        return new FacetSelection(Kind.BINS, copy(ords), Set.of(), List.of());
    }

    static FacetSelection positions(Set<Integer> ords) {
        return new FacetSelection(Kind.POSITIONS, copy(ords), Set.of(), List.of());
    }

    static FacetSelection values(Collection<Double> values) {
        return new FacetSelection(Kind.VALUES, Set.of(), Collections.unmodifiableSet(new LinkedHashSet<>(values)),
                List.of());
    }

    static FacetSelection none() {
        return new FacetSelection(Kind.NONE, Set.of(), Set.of(), List.of());
    }

    /**
     * The terms {@code terms} of a facet of terms of kind {@code kind}
     * ({@link Kind#SORTED_TERMS} or {@link Kind#SORTED_SET_TERMS}), read when
     * their values were counted ({@link CountedTerms}, task T196).
     */
    static FacetSelection terms(Kind kind, List<BytesRef> terms) {
        if (kind != Kind.SORTED_TERMS && kind != Kind.SORTED_SET_TERMS) {
            throw new IllegalArgumentException("Not a facet of terms: " + kind); //$NON-NLS-1$
        }
        return new FacetSelection(kind, Set.of(), Set.of(), Collections.unmodifiableList(new ArrayList<>(terms)));
    }

    /** The terms of the {@code ords} of sorted doc values {@code sdv}. */
    static FacetSelection sortedTerms(SortedDocValues sdv, Set<Integer> ords) throws IOException {
        List<BytesRef> terms = new ArrayList<>(ords.size());
        synchronized (sdv) {
            for (int ord : ords) {
                if (ord >= 0 && ord < sdv.getValueCount()) {
                    terms.add(BytesRef.deepCopyOf(sdv.lookupOrd(ord)));
                }
            }
        }
        return new FacetSelection(Kind.SORTED_TERMS, Set.of(), Set.of(), Collections.unmodifiableList(terms));
    }

    /** The terms of the {@code ords} of sorted set doc values {@code ssdv}. */
    static FacetSelection sortedSetTerms(SortedSetDocValues ssdv, Set<Integer> ords) throws IOException {
        List<BytesRef> terms = new ArrayList<>(ords.size());
        synchronized (ssdv) {
            for (int ord : ords) {
                if (ord >= 0 && ord < ssdv.getValueCount()) {
                    terms.add(BytesRef.deepCopyOf(ssdv.lookupOrd(ord)));
                }
            }
        }
        return new FacetSelection(Kind.SORTED_SET_TERMS, Set.of(), Set.of(), Collections.unmodifiableList(terms));
    }

    /** The ords of the terms that {@code sdv} holds, in the order of the terms. */
    static Set<Integer> ordsOf(SortedDocValues sdv, List<BytesRef> terms) throws IOException {
        Set<Integer> ords = new LinkedHashSet<>();
        if (sdv != null) {
            synchronized (sdv) {
                for (BytesRef term : terms) {
                    int ord = sdv.lookupTerm(term);
                    if (ord >= 0) {
                        ords.add(ord);
                    }
                }
            }
        }
        return ords;
    }

    /** The ords of the terms that {@code ssdv} holds, in the order of the terms. */
    static Set<Integer> ordsOf(SortedSetDocValues ssdv, List<BytesRef> terms) throws IOException {
        Set<Integer> ords = new LinkedHashSet<>();
        if (ssdv != null) {
            synchronized (ssdv) {
                for (BytesRef term : terms) {
                    long ord = ssdv.lookupTerm(term);
                    if (ord >= 0) {
                        ords.add((int) ord);
                    }
                }
            }
        }
        return ords;
    }

    Kind kind() {
        return kind;
    }

    /** The ords of {@link Kind#BINS} and {@link Kind#POSITIONS}; empty otherwise. */
    Set<Integer> ords() {
        return ords;
    }

    /** The values of {@link Kind#VALUES}; empty otherwise. */
    Set<Double> values() {
        return values;
    }

    /** The terms of {@link Kind#SORTED_TERMS} and {@link Kind#SORTED_SET_TERMS}; empty otherwise. */
    List<BytesRef> terms() {
        return terms;
    }

    private static Set<Integer> copy(Set<Integer> ords) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(ords));
    }

    @Override
    public String toString() {
        return "FacetSelection[" + kind + ", " + (ords.size() + values.size() + terms.size()) + "]"; //$NON-NLS-1$ //$NON-NLS-2$
    }
}
