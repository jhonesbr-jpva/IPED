package iped.rcp.core.metadata;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedNumericDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.NumericUtils;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.engine.task.index.IndexItem;
import iped.engine.task.regex.RegexTask;
import iped.localization.LocalizedProperties;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.search.IMultiSearchResult;

/**
 * Facet aggregation over docvalues (task T030, FR-010/MD-01..03): faithful
 * port of the legacy {@code iped.app.metadata.MetadataSearch}/
 * {@code MetadataSearchable} (which live in the Swing UI module and depend
 * on the {@code App} singleton), decoupled to take the case source and the
 * result as inputs. The binning/counting logic is intentionally identical —
 * any change here is a parity break (SC-001).
 *
 * <p>
 * Stateful like the original: {@link #countValues} keeps the linear-scale
 * bin bounds used later by {@link #getIdsWithOrd} to resolve range ords, so
 * the same instance must be used for counting and filtering.
 *
 * <p>
 * The ords hold only for the index they were counted on. A facet filter
 * rebuilt over the source of a near-live reload (task T156,
 * {@link ValueCountFilter#on}) reads its selection in a form that outlives the
 * index ({@link #selection}), resolves it again on the new source
 * ({@link #ordsOf}, {@link #positionsOf}) and filters through a copy with the
 * bin state of the count ({@link #on}). These additions read doc values of
 * their own and leave the ported methods as they are.
 *
 * <p>
 * A count also keeps, read while it counts, what a filter of its values needs
 * on another version of the index (task T196 (c), inventory FI-11): the kind
 * of the values of the field counted (ranges, numbers or terms) and, when the
 * aggregator keeps the terms ({@link #setKeepTerms}, which the facet panel sets
 * in a near-live session), the term of every value counted
 * ({@link CountedTerms}). So a "Filter" of the values of a count made before
 * two near-live reloads, whose source is closed by then, still builds its
 * filter ({@link #selection}), and the values keep their texts. Ranges and
 * numbers need nothing more: a range is its bin, fixed by the bin state the
 * aggregator keeps in memory, and a number is the value of its
 * {@link SingleValueCount}. The count itself is the port, unchanged
 * ({@link #countValues} runs it, then reads what it keeps).
 */
public class MetadataAggregator {

    public static final String EVENT_SEPARATOR = Pattern.quote(IndexItem.EVENT_SEPARATOR);
    public static final String MONEY_FIELD = RegexTask.REGEX_PREFIX + "MONEY";

    /*
     * LOG SCALE: Up to 40 bins: 0 -> negative infinite, 1 to 19 -> count negative
     * numbers, 20 to 37 -> count positive numbers, 38 -> positive infinite, 39 ->
     * NaN.
     */
    private static final int logScaleBins = 40;
    private static final int logScaleHalf = 20;

    // LINEAR SCALE: Up to 10 bins
    private static final int linearScaleBins = 10;

    private final IPEDMultiSource source;

    private volatile NumericDocValues numValues;
    private volatile SortedNumericDocValues numValuesSet;
    private volatile SortedDocValues docValues;
    private volatile SortedSetDocValues docValuesSet;
    private volatile SortedSetDocValues eventDocValuesSet;
    private final HashMap<String, long[]> eventSetToOrdsCache = new HashMap<>();

    private volatile boolean logScale = false;
    private volatile boolean noRanges = false;
    private volatile boolean isCategory = false;

    private volatile double min, max, interval;
    private volatile long[] actualMin, actualMax;

    /** Whether a count reads the terms of the values it counts (task T196). */
    private volatile boolean keepTerms;

    /**
     * What the last count kept for a filter of its values on another version
     * of the index (task T196), or {@code null} before the first count.
     *
     * @param field the field counted, without localization
     * @param kind  the kind of its values, as {@link #selection} reads them
     * @param terms the terms of the values counted, or {@code null} when the
     *              values are not terms or their terms were not kept
     */
    private record CountKeys(String field, FacetSelection.Kind kind, CountedTerms terms) {
    }

    private volatile CountKeys countKeys;

    public MetadataAggregator(IPEDMultiSource source) {
        this.source = source;
    }

    /**
     * Whether the next counts read the term of every value they count (task
     * T196 (c)): a filter of their values is then built from the terms kept,
     * also once a near-live reload has closed the source of the count, and the
     * values keep their texts. The facet panel keeps them in a near-live
     * session, whose source a reload replaces: elsewhere the source never
     * changes under a count, and the terms would only cost memory (the bytes
     * of the terms plus eight bytes a value). Off by default.
     */
    public void setKeepTerms(boolean keepTerms) {
        this.keepTerms = keepTerms;
    }

    /** Localized range separator label (legacy {@code MetadataPanel.RangeSeparator}). */
    static String rangeSeparator() {
        return Messages.getString("MetadataPanel.RangeSeparator");
    }

    public void setLogScale(boolean logScale) {
        this.logScale = logScale;
    }

    public void setNoRanges(boolean noRanges) {
        this.noRanges = noRanges;
    }

    public boolean isCategory() {
        return isCategory;
    }

    /**
     * The sorted set doc values of the field loaded last, or {@code null}
     * (legacy {@code MetadataSearch.getDocValuesSet}): the alphanumeric sort of
     * the categories reads the category names from it ({@link FacetValues},
     * task T109). Lucene doc values are not thread-safe: read it in the thread
     * that counted, before the aggregator is shared with a filter.
     */
    public SortedSetDocValues getDocValuesSet() {
        return docValuesSet;
    }

    /** Single-valued field probe, after the last load (legacy surface). */
    public boolean isSingleValuedField() {
        return numValues != null || docValues != null;
    }

    /** The case source this aggregator reads (task T156). */
    IPEDMultiSource source() {
        return source;
    }

    /**
     * An aggregator over {@code target} with the scale and the bin state of
     * the last count of this one (task T156): the range ords resolve to the
     * same value intervals on it, so a facet filter rebuilt after a near-live
     * reload keeps the ranges that were chosen.
     */
    MetadataAggregator on(IPEDMultiSource target) {
        MetadataAggregator copy = new MetadataAggregator(target);
        copy.logScale = logScale;
        copy.noRanges = noRanges;
        copy.min = min;
        copy.max = max;
        copy.interval = interval;
        long[] mins = actualMin;
        long[] maxs = actualMax;
        copy.actualMin = mins != null ? mins.clone() : null;
        copy.actualMax = maxs != null ? maxs.clone() : null;
        return copy;
    }

    /**
     * What the ords {@code ords} of {@code field} select on the source of this
     * aggregator, in the form that selects it again on another version of the
     * index (task T156, {@link FacetSelection}). The kind follows the branch
     * of {@link #getIdsWithOrd} that reads the ords. It reads doc values of its
     * own: the ones of the aggregator are left as they are.
     *
     * <p>
     * For {@code field}, the field of the last count, it reads what the count
     * kept (task T196): the kind of the values, and the terms when they were
     * kept, so it reads nothing from the source, which a near-live reload may
     * have closed since. Without the terms of a facet of terms it reads them
     * from the source.
     *
     * @param chosen the counted values of the ords, or {@code null}: without
     *               them the values of a numeric facet without ranges are not
     *               known, and its ords stay positions
     */
    FacetSelection selection(String field, Set<Integer> ords, Collection<? extends ValueCount> chosen)
            throws IOException {
        field = LocalizedProperties.getNonLocalizedField(field.trim());
        CountKeys keys = countKeys;
        if (keys != null && keys.field().equals(field)) {
            FacetSelection kept = keptSelection(keys, ords, chosen);
            if (kept != null) {
                return kept;
            }
        }
        LeafReader reader = source.getLeafReader();
        if (IndexItem.isNumeric(field)
                && (reader.getNumericDocValues(field) != null || reader.getSortedNumericDocValues(field) != null)) {
            if (!noRanges) {
                return FacetSelection.bins(ords);
            }
            List<Double> values = singleValues(chosen);
            return values != null ? FacetSelection.values(values) : FacetSelection.positions(ords);
        }
        SortedDocValues sdv = reader.getSortedDocValues(field);
        if (sdv != null) {
            return FacetSelection.sortedTerms(sdv, ords);
        }
        SortedSetDocValues ssdv = reader.getSortedSetDocValues(sortedSetField(field));
        if (ssdv != null) {
            return FacetSelection.sortedSetTerms(ssdv, ords);
        }
        return FacetSelection.none();
    }

    /**
     * The ords that select {@code selection} on the source of this aggregator
     * (task T156): bins and positions as they are, terms looked up again in
     * the doc values of {@code field}. None for the values of a numeric facet
     * without ranges, whose ords depend on the result ({@link #positionsOf}),
     * and none for a term this source does not hold.
     */
    Set<Integer> ordsOf(String field, FacetSelection selection) throws IOException {
        field = LocalizedProperties.getNonLocalizedField(field.trim());
        switch (selection.kind()) {
            case BINS:
            case POSITIONS:
                return selection.ords();
            case SORTED_TERMS:
                return FacetSelection.ordsOf(source.getLeafReader().getSortedDocValues(field), selection.terms());
            case SORTED_SET_TERMS:
                return FacetSelection.ordsOf(source.getLeafReader().getSortedSetDocValues(sortedSetField(field)),
                        selection.terms());
            default:
                return Set.of();
        }
    }

    /**
     * The ords of {@code values} in {@code result} for a numeric facet without
     * ranges (task T156): their positions among the sorted distinct values of
     * the result, as {@link #getIdsWithOrd} reads the ords of that facet. A
     * value the result does not hold has none. It reads doc values of its own.
     */
    Set<Integer> positionsOf(MultiSearchResult result, String field, Set<Double> values) throws IOException {
        field = LocalizedProperties.getNonLocalizedField(field.trim());
        boolean isFloat = IndexItem.isFloat(field);
        boolean isDouble = IndexItem.isDouble(field);
        LeafReader reader = source.getLeafReader();
        NumericDocValues single = reader.getNumericDocValues(field);
        SortedNumericDocValues multiple = reader.getSortedNumericDocValues(field);
        Set<Double> distinct = new HashSet<>();
        // the branch order of getIdsWithOrd without ranges: sorted numeric first
        if (multiple != null) {
            for (IItemId item : result.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = multiple.advanceExact(doc);
                for (int i = 0; adv && i < multiple.docValueCount(); i++) {
                    distinct.add(toDouble(multiple.nextValue(), isFloat, isDouble));
                }
            }
        } else if (single != null) {
            for (IItemId item : result.getIterator()) {
                int doc = source.getLuceneId(item);
                if (single.advanceExact(doc)) {
                    distinct.add(toDouble(single.longValue(), isFloat, isDouble));
                }
            }
        }
        ArrayList<Double> sorted = new ArrayList<>(distinct);
        Collections.sort(sorted);
        Set<Integer> ords = new LinkedHashSet<>();
        for (Double value : values) {
            int position = Collections.binarySearch(sorted, value);
            if (position >= 0) {
                ords.add(position);
            }
        }
        return ords;
    }

    /**
     * {@link #selection} from what a count kept (task T196): the bins and the
     * values as {@link #selection} reads them from the source, the terms of
     * the ords from the terms the count kept; {@code null} for a facet of
     * terms whose terms were not kept (or lack one of {@code ords}).
     */
    private static FacetSelection keptSelection(CountKeys keys, Set<Integer> ords,
            Collection<? extends ValueCount> chosen) {
        switch (keys.kind()) {
            case BINS:
                return FacetSelection.bins(ords);
            case VALUES:
                List<Double> values = singleValues(chosen);
                return values != null ? FacetSelection.values(values) : FacetSelection.positions(ords);
            case SORTED_TERMS:
            case SORTED_SET_TERMS:
                CountedTerms terms = keys.terms();
                return terms != null && terms.holds(ords) ? FacetSelection.terms(keys.kind(), terms.terms(ords))
                        : null;
            default:
                return FacetSelection.none();
        }
    }

    /** The values of {@code chosen} when all are distinct values of a facet without ranges, else {@code null}. */
    private static List<Double> singleValues(Collection<? extends ValueCount> chosen) {
        if (chosen == null) {
            return null;
        }
        List<Double> values = new ArrayList<>(chosen.size());
        for (ValueCount value : chosen) {
            if (!(value instanceof SingleValueCount single)) {
                return null;
            }
            values.add(single.getValue());
        }
        return values;
    }

    /** The doc values field of the sorted set values of {@code field} ({@link #loadDocValues}). */
    private static String sortedSetField(String field) {
        return ExtraProperties.LOCATIONS.equals(field) ? IndexItem.GEO_SSDV_PREFIX + field : field;
    }

    /**
     * A numeric doc value as the counts and the filters read it: the legacy
     * conversion, kept as it is (through a {@code double} before the sortable
     * bits are decoded).
     */
    private static double toDouble(long raw, boolean isFloat, boolean isDouble) {
        double val = raw;
        if (isFloat)
            val = NumericUtils.sortableIntToFloat((int) val);
        else if (isDouble)
            val = NumericUtils.sortableLongToDouble((long) val);
        return val;
    }

    private void loadDocValues(String field) throws IOException {
        LeafReader reader = source.getLeafReader();
        numValues = reader.getNumericDocValues(field);
        numValuesSet = reader.getSortedNumericDocValues(field);
        docValues = reader.getSortedDocValues(field);
        String prefix = ExtraProperties.LOCATIONS.equals(field) ? IndexItem.GEO_SSDV_PREFIX : "";
        docValuesSet = reader.getSortedSetDocValues(prefix + field);
        if (BasicProps.TIME_EVENT.equals(field)) {
            eventDocValuesSet = reader.getSortedSetDocValues(ExtraProperties.TIME_EVENT_GROUPS);
        }
        isCategory = BasicProps.CATEGORY.equals(field);
        eventSetToOrdsCache.clear();
    }

    /**
     * Filters the result keeping items whose field value falls in the given
     * ords (port of {@code MetadataSearch.getIdsWithOrd}; range ords resolve
     * through the bin bounds computed by the last {@link #countValues} run).
     */
    public MultiSearchResult getIdsWithOrd(MultiSearchResult result, String field, Set<Integer> ordsToGet)
            throws IOException {

        field = LocalizedProperties.getNonLocalizedField(field.trim());

        boolean isNumeric = IndexItem.isNumeric(field);
        boolean isFloat = IndexItem.isFloat(field);
        boolean isDouble = IndexItem.isDouble(field);
        boolean isTimeEvent = BasicProps.TIME_EVENT.equals(field);

        // must reset docValues to call advance again
        loadDocValues(field);

        ArrayList<IItemId> items = new ArrayList<>();
        ArrayList<Float> scores = new ArrayList<>();
        int k = 0;
        if (isNumeric && numValues != null && !noRanges) {
            for (IItemId item : result.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = numValues.advanceExact(doc);
                if (adv) {
                    double val = numValues.longValue();
                    if (isFloat)
                        val = NumericUtils.sortableIntToFloat((int) val);
                    else if (isDouble)
                        val = NumericUtils.sortableLongToDouble((long) val);
                    int ord = logScaleHalf;
                    if (logScale) {
                        if (val == Double.NEGATIVE_INFINITY) {
                            ord = 0;
                        } else if (val == Double.POSITIVE_INFINITY) {
                            ord = logScaleBins - 2;
                        } else if (Double.isNaN(val)) {
                            ord = logScaleBins - 1;
                        } else if (val < 0) {
                            ord -= 1;
                            val *= -1;
                            if (val > 1)
                                ord = ord - (int) Math.log10(val);
                            if (ord < 1)
                                ord = 1;
                        } else if (val > 1) {
                            ord = (int) Math.log10(val) + ord;
                            if (ord > logScaleBins - 3)
                                ord = logScaleBins - 3;
                        }
                    } else {
                        ord = (int) ((val - min) / interval);
                        if (val == max && min != max)
                            ord--;
                        if (!isFloat && !isDouble && actualMin != null) {
                            long lval = (long) val;
                            for (int i = Math.max(0, ord - 1); i <= ord + 1 && i < actualMin.length; i++) {
                                if (lval >= actualMin[i] && lval <= actualMax[i]) {
                                    ord = i;
                                    break;
                                }
                            }
                        }
                    }
                    if (ordsToGet.contains(ord)) {
                        items.add(item);
                        scores.add(result.getScore(k));
                    }
                }
                k++;
            }
        } else if (isNumeric && numValuesSet != null && !noRanges) {
            for (IItemId item : result.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = numValuesSet.advanceExact(doc);
                for (int i = 0; adv && i < numValuesSet.docValueCount(); i++) {
                    double val = numValuesSet.nextValue();
                    if (isFloat)
                        val = NumericUtils.sortableIntToFloat((int) val);
                    else if (isDouble)
                        val = NumericUtils.sortableLongToDouble((long) val);
                    int ord = logScaleHalf;
                    if (logScale) {
                        if (val == Double.NEGATIVE_INFINITY) {
                            ord = 0;
                        } else if (val == Double.POSITIVE_INFINITY) {
                            ord = logScaleBins - 2;
                        } else if (Double.isNaN(val)) {
                            ord = logScaleBins - 1;
                        } else if (val < 0) {
                            ord -= 1;
                            val *= -1;
                            if (val > 1)
                                ord = ord - (int) Math.log10(val);
                            if (ord < 1)
                                ord = 1;
                        } else if (val > 1) {
                            ord = (int) Math.log10(val) + ord;
                            if (ord > logScaleBins - 3)
                                ord = logScaleBins - 3;
                        }
                    } else {
                        if (val == Double.NEGATIVE_INFINITY) {
                            ord = 0;
                        } else if (val == Double.POSITIVE_INFINITY || Double.isNaN(val)) {
                            ord = linearScaleBins - 1;
                        } else {
                            ord = (int) ((val - min) / interval);
                            if (val == max && min != max)
                                ord--;
                            if (!isFloat && !isDouble && actualMin != null) {
                                long lval = (long) val;
                                for (int j = Math.max(0, ord - 1); j <= ord + 1 && j < actualMin.length; j++) {
                                    if (lval >= actualMin[j] && lval <= actualMax[j]) {
                                        ord = j;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                    if (ordsToGet.contains(ord)) {
                        items.add(item);
                        scores.add(result.getScore(k));
                        break;
                    }
                }
                k++;
            }
        } else if (isNumeric && numValuesSet != null && noRanges) {
            Set<Double> set = new HashSet<>();
            for (IItemId item : result.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = numValuesSet.advanceExact(doc);
                for (int i = 0; adv && i < numValuesSet.docValueCount(); i++) {
                    double val = numValuesSet.nextValue();
                    if (isFloat)
                        val = NumericUtils.sortableIntToFloat((int) val);
                    else if (isDouble)
                        val = NumericUtils.sortableLongToDouble((long) val);
                    set.add(val);
                }
            }
            ArrayList<Double> l = new ArrayList<>(set);
            Collections.sort(l);
            set.clear();
            for (int ord : ordsToGet) {
                if (ord >= 0 && ord < l.size())
                    set.add(l.get(ord));
            }
            if (!set.isEmpty()) {
                // must reset docValues to call advance again
                loadDocValues(field);
                for (IItemId item : result.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValuesSet.advanceExact(doc);
                    for (int i = 0; adv && i < numValuesSet.docValueCount(); i++) {
                        double val = numValuesSet.nextValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        if (set.contains(val)) {
                            items.add(item);
                            scores.add(result.getScore(k));
                            break;
                        }
                    }
                    k++;
                }
            }
        } else if (isNumeric && numValues != null && noRanges) {
            Set<Double> set = new HashSet<>();
            for (IItemId item : result.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = numValues.advanceExact(doc);
                if (adv) {
                    double val = numValues.longValue();
                    if (isFloat)
                        val = NumericUtils.sortableIntToFloat((int) val);
                    else if (isDouble)
                        val = NumericUtils.sortableLongToDouble((long) val);
                    set.add(val);
                }
            }
            ArrayList<Double> l = new ArrayList<>(set);
            Collections.sort(l);
            set.clear();
            for (int ord : ordsToGet) {
                if (ord >= 0 && ord < l.size())
                    set.add(l.get(ord));
            }
            if (!set.isEmpty()) {
                // must reset docValues to call advance again
                loadDocValues(field);
                for (IItemId item : result.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValues.advanceExact(doc);
                    if (adv) {
                        double val = numValues.longValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        if (set.contains(val)) {
                            items.add(item);
                            scores.add(result.getScore(k));
                        }
                        k++;
                    }
                }
            }
        } else if (docValues != null) {
            for (IItemId item : result.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = docValues.advanceExact(doc);
                if (adv && ordsToGet.contains(docValues.ordValue())) {
                    items.add(item);
                    scores.add(result.getScore(k));
                }
                k++;
            }
        } else if (docValuesSet != null) {
            for (IItemId item : result.getIterator()) {
                if (isTimeEvent && item instanceof TimeItemId) {
                    TimeItemId timeId = (TimeItemId) item;
                    String eventSet = timeId.getTimeEventValue(eventDocValuesSet);
                    long[] ords = getEventOrdsFromEventSet(docValuesSet, eventSet);
                    for (long ord : ords) {
                        if (ordsToGet.contains((int) ord)) {
                            items.add(item);
                            scores.add(result.getScore(k));
                            break;
                        }
                    }
                } else {
                    int doc = source.getLuceneId(item);
                    boolean adv = docValuesSet.advanceExact(doc);
                    long ord;
                    while (adv && (ord = docValuesSet.nextOrd()) != SortedSetDocValues.NO_MORE_ORDS) {
                        if (ordsToGet.contains((int) ord)) {
                            items.add(item);
                            scores.add(result.getScore(k));
                            break;
                        }
                    }
                }
                k++;
            }
        }

        float[] primitiveScores = new float[scores.size()];
        for (int i = 0; i < primitiveScores.length; i++) {
            primitiveScores[i] = scores.get(i);
        }
        return new MultiSearchResult(items.toArray(new IItemId[0]), primitiveScores);
    }

    private long[] getEventOrdsFromEventSet(SortedSetDocValues eventDocValues, String eventSet) throws IOException {
        long[] ords = eventSetToOrdsCache.get(eventSet);
        if (ords != null) {
            return ords;
        }
        String[] events = eventSet.split(EVENT_SEPARATOR);
        ords = new long[events.length];
        for (int i = 0; i < ords.length; i++) {
            ords[i] = eventDocValues.lookupTerm(new BytesRef(events[i]));
        }
        eventSetToOrdsCache.put(eventSet, ords);
        return ords;
    }

    /**
     * Counts the values of a field over the given result (port of
     * {@code MetadataSearch.countValues}), then keeps what a filter of the
     * values needs on another version of the index, read now from the source
     * of the count (task T196 (c)): the kind of the values and, when the
     * aggregator keeps the terms ({@link #setKeepTerms}), the term of every
     * value of a facet of terms. Reads the doc values of the field: call it
     * off the UI thread, before the aggregator is shared with a filter.
     */
    public ArrayList<ValueCount> countValues(String field, IMultiSearchResult ipedResult) throws IOException {
        ArrayList<ValueCount> counted = count(field, ipedResult);
        keep(LocalizedProperties.getNonLocalizedField(field.trim()), counted);
        return counted;
    }

    /**
     * What a filter of the values {@code counted} of {@code field} needs on
     * another version of the index (task T196 (c)), read right after the
     * count, whose doc values tell the kind of the values: the branch of
     * {@link #selection} the source would choose. The terms are read with doc
     * values of their own, forward in the terms dictionary, and also give the
     * texts of the values ({@link LookupOrd#countedText}).
     */
    private void keep(String field, List<ValueCount> counted) throws IOException {
        FacetSelection.Kind kind;
        if (IndexItem.isNumeric(field) && (numValues != null || numValuesSet != null)) {
            kind = noRanges ? FacetSelection.Kind.VALUES : FacetSelection.Kind.BINS;
        } else if (docValues != null) {
            kind = FacetSelection.Kind.SORTED_TERMS;
        } else if (docValuesSet != null) {
            kind = FacetSelection.Kind.SORTED_SET_TERMS;
        } else {
            kind = FacetSelection.Kind.NONE;
        }
        CountedTerms terms = null;
        if (keepTerms && (kind == FacetSelection.Kind.SORTED_TERMS || kind == FacetSelection.Kind.SORTED_SET_TERMS)) {
            List<Integer> ords = new ArrayList<>(counted.size());
            LookupOrd lookup = null;
            for (ValueCount value : counted) {
                ords.add(value.getOrd());
                if (lookup == null) {
                    lookup = value.lo;
                }
            }
            LeafReader reader = source.getLeafReader();
            terms = kind == FacetSelection.Kind.SORTED_TERMS
                    ? CountedTerms.read(reader.getSortedDocValues(field), ords)
                    : CountedTerms.read(reader.getSortedSetDocValues(sortedSetField(field)), ords);
            if (lookup != null) {
                lookup.counted = terms;
            }
        }
        countKeys = new CountKeys(field, kind, terms);
    }

    /** The count itself: the port of {@code MetadataSearch.countValues}, as it is. */
    private ArrayList<ValueCount> count(String field, IMultiSearchResult ipedResult) throws IOException {
        field = LocalizedProperties.getNonLocalizedField(field.trim());

        loadDocValues(field);

        boolean isNumeric = IndexItem.isNumeric(field);
        boolean isFloat = IndexItem.isFloat(field);
        boolean isDouble = IndexItem.isDouble(field);
        boolean isTimeEvent = BasicProps.TIME_EVENT.equals(field);

        int[] valueCount = null;
        min = Double.MAX_VALUE;
        max = Double.MIN_VALUE;
        interval = 0;

        actualMin = null;
        actualMax = null;
        ArrayList<ValueCount> list = new ArrayList<>();

        // Used for linearScale
        boolean hasNegativeInfinite = false;
        boolean hasPositiveInfinite = false;
        boolean hasNaN = false;

        if (isNumeric && numValues != null && !noRanges) {
            if (logScale) {
                valueCount = new int[logScaleBins];
                for (IItemId item : ipedResult.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValues.advanceExact(doc);
                    if (adv) {
                        double val = numValues.longValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        int ord = logScaleHalf;
                        if (val == Double.NEGATIVE_INFINITY) {
                            ord = 0;
                        } else if (val == Double.POSITIVE_INFINITY) {
                            ord = logScaleBins - 2;
                        } else if (Double.isNaN(val)) {
                            ord = logScaleBins - 1;
                        } else if (val < 0) {
                            ord -= 1;
                            val *= -1;
                            if (val > 1)
                                ord = ord - (int) Math.log10(val);
                            if (ord < 1)
                                ord = 1;
                        } else if (val > 1) {
                            ord = (int) Math.log10(val) + ord;
                            if (ord > logScaleBins - 3)
                                ord = logScaleBins - 3;
                        }
                        valueCount[ord]++;
                    }
                }
            } else {
                for (IItemId item : ipedResult.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValues.advanceExact(doc);
                    if (adv) {
                        double val = numValues.longValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        if (Double.isFinite(val)) {
                            if (val < min)
                                min = val;
                            if (val > max)
                                max = val;
                        }
                    }
                }
                valueCount = new int[linearScaleBins];
                interval = min >= max ? 1 : (max - min) / linearScaleBins;
                long[] rangeMin = null;
                long[] rangeMax = null;
                if (!isFloat && !isDouble) {
                    rangeMin = new long[valueCount.length];
                    rangeMax = new long[valueCount.length];
                    for (int i = 0; i < valueCount.length; i++) {
                        rangeMin[i] = i == 0 ? (long) Math.floor(i * interval + min) : rangeMax[i - 1] + 1;
                        rangeMax[i] = (long) Math.ceil((i + 1) * interval + min);
                    }
                    actualMin = new long[valueCount.length];
                    actualMax = new long[valueCount.length];
                    Arrays.fill(actualMin, Long.MAX_VALUE);
                    Arrays.fill(actualMax, Long.MIN_VALUE);
                }
                // must reset docValues to call advance again
                loadDocValues(field);
                for (IItemId item : ipedResult.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValues.advanceExact(doc);
                    if (adv) {
                        double val = numValues.longValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        int ord = (int) ((val - min) / interval);
                        if (val == Double.NEGATIVE_INFINITY) {
                            hasNegativeInfinite = true;
                            ord = 0;
                        } else if (val == Double.POSITIVE_INFINITY) {
                            hasPositiveInfinite = true;
                            ord = linearScaleBins - 1;
                        } else if (Double.isNaN(val)) {
                            hasNaN = true;
                            ord = linearScaleBins - 1;
                        } else if (ord >= linearScaleBins)
                            ord = linearScaleBins - 1;
                        if (!isFloat && !isDouble) {
                            long lval = (long) val;
                            for (int i = Math.max(0, ord - 1); i <= ord + 1 && i < valueCount.length; i++) {
                                if (lval >= rangeMin[i] && lval <= rangeMax[i]) {
                                    ord = i;
                                    break;
                                }
                            }
                            if (lval < actualMin[ord])
                                actualMin[ord] = lval;
                            if (lval > actualMax[ord])
                                actualMax[ord] = lval;
                        }
                        if (ord < 0)
                            ord = 0;
                        else if (ord >= linearScaleBins)
                            ord = linearScaleBins - 1;
                        valueCount[ord]++;
                    }
                }
            }
        } else if (isNumeric && numValuesSet != null && !noRanges) {
            if (logScale) {
                valueCount = new int[logScaleBins];
                for (IItemId item : ipedResult.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValuesSet.advanceExact(doc);
                    int prevOrd = -1;
                    for (int i = 0; adv && i < numValuesSet.docValueCount(); i++) {
                        double val = numValuesSet.nextValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        int ord = logScaleHalf;
                        if (val == Double.NEGATIVE_INFINITY) {
                            ord = 0;
                        } else if (val == Double.POSITIVE_INFINITY) {
                            ord = logScaleBins - 2;
                        } else if (Double.isNaN(val)) {
                            ord = logScaleBins - 1;
                        } else if (val < 0) {
                            ord -= 1;
                            val *= -1;
                            if (val > 1)
                                ord = ord - (int) Math.log10(val);
                            if (ord < 1)
                                ord = 1;
                        } else if (val > 1) {
                            ord = (int) Math.log10(val) + ord;
                            if (ord > logScaleBins - 3)
                                ord = logScaleBins - 3;
                        }
                        if (ord != prevOrd)
                            valueCount[ord]++;
                        prevOrd = ord;
                    }
                }
            } else {
                for (IItemId item : ipedResult.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValuesSet.advanceExact(doc);
                    for (int i = 0; adv && i < numValuesSet.docValueCount(); i++) {
                        double val = numValuesSet.nextValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        if (Double.isFinite(val)) {
                            if (val < min)
                                min = val;
                            if (val > max)
                                max = val;
                        }
                    }
                }
                valueCount = new int[linearScaleBins];
                interval = min >= max ? 1 : (max - min) / linearScaleBins;
                long[] rangeMin = null;
                long[] rangeMax = null;
                if (!isFloat && !isDouble) {
                    rangeMin = new long[valueCount.length];
                    rangeMax = new long[valueCount.length];
                    for (int i = 0; i < valueCount.length; i++) {
                        rangeMin[i] = i == 0 ? (long) Math.floor(i * interval + min) : rangeMax[i - 1] + 1;
                        rangeMax[i] = (long) Math.ceil((i + 1) * interval + min);
                    }
                    actualMin = new long[valueCount.length];
                    actualMax = new long[valueCount.length];
                    Arrays.fill(actualMin, Long.MAX_VALUE);
                    Arrays.fill(actualMax, Long.MIN_VALUE);
                }
                // must reset docValues to call advance again
                loadDocValues(field);
                for (IItemId item : ipedResult.getIterator()) {
                    int doc = source.getLuceneId(item);
                    boolean adv = numValuesSet.advanceExact(doc);
                    int prevOrd = -1;
                    for (int i = 0; adv && i < numValuesSet.docValueCount(); i++) {
                        double val = numValuesSet.nextValue();
                        if (isFloat)
                            val = NumericUtils.sortableIntToFloat((int) val);
                        else if (isDouble)
                            val = NumericUtils.sortableLongToDouble((long) val);
                        int ord = (int) ((val - min) / interval);
                        if (val == Double.NEGATIVE_INFINITY) {
                            hasNegativeInfinite = true;
                            ord = 0;
                        } else if (val == Double.POSITIVE_INFINITY) {
                            hasPositiveInfinite = true;
                            ord = linearScaleBins - 1;
                        } else if (Double.isNaN(val)) {
                            hasNaN = true;
                            ord = linearScaleBins - 1;
                        } else if (ord >= linearScaleBins)
                            ord = linearScaleBins - 1;
                        if (!isFloat && !isDouble) {
                            long lval = (long) val;
                            for (int j = Math.max(0, ord - 1); j <= ord + 1 && j < valueCount.length; j++) {
                                if (lval >= rangeMin[j] && lval <= rangeMax[j]) {
                                    ord = j;
                                    break;
                                }
                            }
                            if (lval < actualMin[ord])
                                actualMin[ord] = lval;
                            if (lval > actualMax[ord])
                                actualMax[ord] = lval;
                        }
                        if (ord < 0)
                            ord = 0;
                        else if (ord >= linearScaleBins)
                            ord = linearScaleBins - 1;
                        if (ord != prevOrd)
                            valueCount[ord]++;
                        prevOrd = ord;
                    }
                }
            }
        } else if (isNumeric && numValuesSet != null && noRanges) {
            HashMap<Double, SingleValueCount> map = new HashMap<>();
            for (IItemId item : ipedResult.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = numValuesSet.advanceExact(doc);
                for (int i = 0; adv && i < numValuesSet.docValueCount(); i++) {
                    double val = numValuesSet.nextValue();
                    if (isFloat)
                        val = NumericUtils.sortableIntToFloat((int) val);
                    else if (isDouble)
                        val = NumericUtils.sortableLongToDouble((long) val);
                    SingleValueCount v = map.get(val);
                    if (v == null)
                        map.put(val, v = new SingleValueCount(val));
                    v.incrementCount();
                }
            }
            ArrayList<SingleValueCount> l = new ArrayList<>(map.values());
            Collections.sort(l);
            for (int i = 0; i < l.size(); i++) {
                l.get(i).setOrd(i);
            }
            list.addAll(l);
        } else if (isNumeric && numValues != null && noRanges) {
            HashMap<Double, SingleValueCount> map = new HashMap<>();
            for (IItemId item : ipedResult.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = numValues.advanceExact(doc);
                if (adv) {
                    double val = numValues.longValue();
                    if (isFloat)
                        val = NumericUtils.sortableIntToFloat((int) val);
                    else if (isDouble)
                        val = NumericUtils.sortableLongToDouble((long) val);
                    SingleValueCount v = map.get(val);
                    if (v == null)
                        map.put(val, v = new SingleValueCount(val));
                    v.incrementCount();
                }
            }
            ArrayList<SingleValueCount> l = new ArrayList<>(map.values());
            Collections.sort(l);
            for (int i = 0; i < l.size(); i++) {
                l.get(i).setOrd(i);
            }
            list.addAll(l);
        } else if (docValues != null) {
            valueCount = new int[docValues.getValueCount()];
            for (IItemId item : ipedResult.getIterator()) {
                int doc = source.getLuceneId(item);
                boolean adv = docValues.advanceExact(doc);
                if (adv) {
                    valueCount[docValues.ordValue()]++;
                }
            }
        } else if (docValuesSet != null) {
            valueCount = new int[(int) docValuesSet.getValueCount()];
            for (IItemId item : ipedResult.getIterator()) {
                if (isTimeEvent && item instanceof TimeItemId) {
                    TimeItemId timeId = (TimeItemId) item;
                    String eventSet = timeId.getTimeEventValue(eventDocValuesSet);
                    long[] ords = getEventOrdsFromEventSet(docValuesSet, eventSet);
                    for (long ord : ords) {
                        valueCount[(int) ord]++;
                    }
                } else {
                    int doc = source.getLuceneId(item);
                    boolean adv = docValuesSet.advanceExact(doc);
                    long ord, prevOrd = -1;
                    while (adv && (ord = docValuesSet.nextOrd()) != SortedSetDocValues.NO_MORE_ORDS) {
                        if (prevOrd != ord)
                            valueCount[(int) ord]++;
                        prevOrd = ord;
                    }
                }
            }
        }
        if (isNumeric && !noRanges) {
            for (int ord = 0; ord < valueCount.length; ord++) {
                if (valueCount[ord] > 0) {
                    double start = 0;
                    double end = 0;
                    if (logScale) {
                        if (ord == 0)
                            start = end = Double.NEGATIVE_INFINITY;
                        else if (ord == logScaleBins - 2)
                            start = end = Double.POSITIVE_INFINITY;
                        else if (ord == logScaleBins - 1)
                            start = end = Double.NaN;
                        else if (ord < logScaleHalf) {
                            end = ord == logScaleHalf - 1 ? 0 : -(long) Math.pow(10, logScaleHalf - 1 - ord);
                            start = -((long) Math.pow(10, logScaleHalf - ord) - 1);
                        } else {
                            start = ord == logScaleHalf ? 0 : (long) Math.pow(10, ord - logScaleHalf);
                            end = (long) Math.pow(10, ord - logScaleHalf + 1) - 1;
                        }
                    } else {
                        if (actualMin != null) {
                            start = actualMin[ord];
                            end = actualMax[ord];
                        } else {
                            start = min + ord * interval;
                            end = min + (ord + 1) * interval;
                            if (ord == 0 && hasNegativeInfinite) {
                                start = Double.NEGATIVE_INFINITY;
                                if (min >= max)
                                    end = start;
                            } else if (ord == linearScaleBins - 1 && hasNaN) {
                                end = Double.NaN;
                                if (min >= max)
                                    start = end;
                            } else if (ord == linearScaleBins - 1 && hasPositiveInfinite) {
                                end = Double.POSITIVE_INFINITY;
                                if (min >= max)
                                    start = end;
                            }
                        }
                    }
                    list.add(new RangeCount(start, end, ord, valueCount[ord]));
                }
            }
        } else if (docValues != null && (!isNumeric || !noRanges)) {
            LookupOrd lo = new LookupOrdSDV(docValues);
            for (int ord = 0; ord < valueCount.length; ord++)
                if (valueCount[ord] > 0)
                    list.add(new ValueCount(lo, ord, valueCount[ord]));
        } else if (docValuesSet != null && (!isNumeric || !noRanges)) {
            LookupOrd lo = new LookupOrdSSDV(docValuesSet);
            lo.setCategory(BasicProps.CATEGORY.equals(field));
            boolean isMoney = field.equals(MONEY_FIELD);
            for (int ord = 0; ord < valueCount.length; ord++)
                if (valueCount[ord] > 0)
                    if (!isMoney)
                        list.add(new ValueCount(lo, ord, valueCount[ord]));
                    else
                        list.add(new MoneyCount(lo, ord, valueCount[ord]));
        }

        return list;
    }

    private static class LookupOrdSDV extends LookupOrd {

        private final SortedDocValues sdv;

        LookupOrdSDV(SortedDocValues sdv) {
            this.sdv = sdv;
        }

        @Override
        public String lookupOrd(int ord) throws IOException {
            // the term read with the count, also once its source is closed (task T196)
            String counted = countedText(ord);
            if (counted != null) {
                return counted;
            }
            BytesRef ref;
            synchronized (sdv) {
                ref = sdv.lookupOrd(ord);
            }
            return ref.utf8ToString();
        }
    }

    private static class LookupOrdSSDV extends LookupOrd {

        private final SortedSetDocValues ssdv;

        LookupOrdSSDV(SortedSetDocValues ssdv) {
            this.ssdv = ssdv;
        }

        @Override
        public String lookupOrd(int ord) throws IOException {
            // the term read with the count, also once its source is closed (task T196)
            String counted = countedText(ord);
            if (counted != null) {
                return counted;
            }
            BytesRef ref;
            synchronized (ssdv) {
                ref = ssdv.lookupOrd(ord);
            }
            return ref.utf8ToString();
        }
    }
}
