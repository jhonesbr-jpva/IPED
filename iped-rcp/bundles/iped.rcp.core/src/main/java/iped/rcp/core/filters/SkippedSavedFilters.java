package iped.rcp.core.filters;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.LeafReader;

import iped.engine.config.AgeEstimationConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.EnableTaskProperty;
import iped.engine.config.FaceRecognitionConfig;
import iped.engine.data.IPEDMultiSource;
import iped.properties.ExtraProperties;

/**
 * The saved filters the list of the filters panel leaves out (task T192,
 * parity inventory FI-10): the legacy filter combo skips the default filters
 * of the face features when the case can hold no item they list
 * ({@code FilterManager.registerSkipComboFilterCondition} and
 * {@code updateFilter}, {@code FilterManager.java:142-144,151-159,175-178};
 * upstream #377).
 * <ul>
 * <li>"Files with Faces" is left out when the face recognition is disabled in
 * the configuration ({@link FaceRecognitionConfig#enableParam}) and the index
 * has no {@link ExtraProperties#FACE_COUNT} field;</li>
 * <li>"Files with Child Faces" is left out when the age estimation is disabled
 * ({@link AgeEstimationConfig#enableParam}) and the index has no
 * {@link ExtraProperties#FACE_AGE_LABELS} field.</li>
 * </ul>
 * An enable property the configuration does not have counts as disabled, as
 * in the legacy code. Every other saved filter is listed. The legacy combo
 * computes the condition when the case loads ({@code loadFilters}), and the
 * panel when a case opens.
 *
 * <p>
 * The legacy filter dialog lists every saved filter ({@code populateList});
 * the list of the panel plays both roles, so the two filters can be neither
 * seen nor edited there while the condition holds (inventory divergence
 * DV-111).
 */
public final class SkippedSavedFilters {

    /** Raw name of the default filter of the items with faces ({@code conf/DefaultFilters.txt}). */
    public static final String FILES_WITH_FACES = "Files with Faces"; //$NON-NLS-1$

    /** Raw name of the default filter of the items with child faces ({@code conf/DefaultFilters.txt}). */
    public static final String FILES_WITH_CHILD_FACES = "Files with Child Faces"; //$NON-NLS-1$

    /**
     * One legacy condition: the saved filter, the enable property of its
     * feature and the field the feature indexes.
     */
    private record Condition(String filterName, String enableProperty, String indexedField) {
    }

    /** The conditions, in the order the legacy combo registers them. */
    private static final List<Condition> CONDITIONS = List.of(
            new Condition(FILES_WITH_FACES, FaceRecognitionConfig.enableParam, ExtraProperties.FACE_COUNT),
            new Condition(FILES_WITH_CHILD_FACES, AgeEstimationConfig.enableParam, ExtraProperties.FACE_AGE_LABELS));

    private SkippedSavedFilters() {
    }

    /**
     * The raw names of the saved filters to leave out of the list for the case
     * of {@code source}: the configuration of the engine of the process
     * ({@link ConfigurationManager#get()}: the one of the first case it
     * opened) and the fields of the index of {@code source} (in a multicase,
     * those of every case, as the legacy combo reads them from the
     * {@code App.appCase}). Reads only what the index keeps in memory.
     */
    public static Set<String> of(IPEDMultiSource source) {
        ConfigurationManager configuration = ConfigurationManager.get();
        LeafReader reader = source.getLeafReader();
        return of(configuration == null ? property -> null : configuration::getEnableTaskConfigurable,
                reader == null ? FieldInfos.EMPTY : reader.getFieldInfos());
    }

    /**
     * The raw names of the saved filters to leave out, in the order the legacy
     * combo registers them, for the enable properties of a configuration and
     * the fields of an index.
     *
     * @param enableProperties the enable property of the configuration for a
     *                         property name, or {@code null} when the
     *                         configuration has none (disabled)
     * @param fields           the fields of the index of the case
     */
    public static Set<String> of(Function<String, EnableTaskProperty> enableProperties, FieldInfos fields) {
        Set<String> skipped = new LinkedHashSet<>();
        for (Condition condition : CONDITIONS) {
            EnableTaskProperty property = enableProperties.apply(condition.enableProperty());
            boolean enabled = property != null && property.isEnabled();
            boolean indexed = fields.fieldInfo(condition.indexedField()) != null;
            if (!enabled && !indexed) {
                skipped.add(condition.filterName());
            }
        }
        return Collections.unmodifiableSet(skipped);
    }
}
