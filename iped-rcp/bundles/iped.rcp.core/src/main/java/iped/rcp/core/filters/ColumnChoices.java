package iped.rcp.core.filters;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.metadata.RangeCount;
import iped.rcp.core.metadata.ValueCount;

/**
 * The values checked in the lists of the headers of the results table, by
 * field, kept from one opening of the list of a column to the next (task
 * T187, inventory TB-18): the legacy {@code lastFilteredValuesPerField} of
 * {@code MetadataValueSearchList} ({@code MetadataValueSearchList.java:34,42-54}).
 * The list of a column checks again the counted values equal to the ones
 * checked last time ({@link ValueCount#equals}: the same ord of a text, the
 * same bounds of a range), applied by "Filter" or not, since the legacy list
 * checks its values in that very set; "Clear" of the list empties it, and the
 * clearing of every column filter and every clear of all the filters forget
 * them all (legacy {@code TableHeaderFilterManager.clearFilter},
 * {@code :275-283}, which the "clear all filters" button calls whatever the
 * header filters hold).
 *
 * <p>
 * The ord of a text is its ord in the doc values of the source it was counted
 * on, which a near-live reload replaces (task T156): on the new source the same
 * ord may be another text, and the closed source can no longer give the text
 * of the value. So the texts checked in a list counted on another source are
 * forgotten when the list of the column is counted on a new one
 * ({@link #of(String, Object)}); the ranges, equal by their bounds, stay. The
 * column filter itself follows the reload (it is rebuilt over the new source,
 * {@link ColumnFilters#on}). The legacy UI has no near-live reload.
 *
 * <p>
 * Not thread safe: the UI thread checks the values and clears them.
 */
public final class ColumnChoices {

    private static final Logger LOGGER = LoggerFactory.getLogger(ColumnChoices.class);

    private final Map<String, Set<ValueCount>> byField = new HashMap<>();

    /** The source the list of each field was last counted on, compared by identity. */
    private final Map<String, Object> sources = new HashMap<>();

    /**
     * The values checked in the list of {@code field}: the set itself, which
     * the list changes as values are checked and unchecked (a hash set, as the
     * legacy one, whose order gives the order of the text of the filter).
     */
    public Set<ValueCount> of(String field) {
        return byField.computeIfAbsent(field, key -> new HashSet<>());
    }

    /**
     * {@link #of(String)} for a list of {@code field} counted on
     * {@code source} (the case source of the listed rows, compared by
     * identity): when the values were checked in a list counted on another
     * source, the texts among them are forgotten first, and the ranges stay.
     */
    public Set<ValueCount> of(String field, Object source) {
        Set<ValueCount> chosen = of(field);
        Object before = sources.put(field, source);
        if (before != null && before != source
                && chosen.removeIf(value -> !(value instanceof RangeCount))) {
            LOGGER.debug("Values of column {} checked on a replaced case source forgotten", field);
        }
        return chosen;
    }

    /** Forgets the values checked in every list. */
    public void clear() {
        byField.clear();
        sources.clear();
    }
}
