package iped.rcp.core.filters;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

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
 * clearing of every column filter forgets them all (legacy
 * {@code TableHeaderFilterManager.clearFilter}, {@code :275-283}).
 *
 * <p>
 * Not thread safe: the UI thread checks the values and clears them.
 */
public final class ColumnChoices {

    private final Map<String, Set<ValueCount>> byField = new HashMap<>();

    /**
     * The values checked in the list of {@code field}: the set itself, which
     * the list changes as values are checked and unchecked (a hash set, as the
     * legacy one, whose order gives the order of the text of the filter).
     */
    public Set<ValueCount> of(String field) {
        return byField.computeIfAbsent(field, key -> new HashSet<>());
    }

    /** Forgets the values checked in every list. */
    public void clear() {
        byField.clear();
    }
}
