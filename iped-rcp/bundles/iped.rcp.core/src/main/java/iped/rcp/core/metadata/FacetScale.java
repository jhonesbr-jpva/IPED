package iped.rcp.core.metadata;

import iped.engine.task.index.IndexItem;
import iped.localization.LocalizedProperties;
import iped.rcp.core.i18n.Messages;

/**
 * Scale of the values of a numeric field in the metadata facet panel (task
 * T109, parity inventory MD-06): the three positions of the legacy
 * {@code MetadataPanel} scale slider, in its order ({@code -1}, {@code 0} and
 * {@code 1}). {@link #LINEAR} is the legacy default.
 */
public enum FacetScale {

    /** One value per distinct number ({@code SingleValueCount}). */
    NO_RANGES("MetadataPanel.NoRanges"),

    /** Up to 10 ranges of the same width ({@code RangeCount}). */
    LINEAR("MetadataPanel.Linear"),

    /** Up to 40 ranges by powers of ten ({@code RangeCount}). */
    LOG("MetadataPanel.Log");

    private final String labelKey;

    FacetScale(String labelKey) {
        this.labelKey = labelKey;
    }

    /** Localized name of the scale, from the legacy catalog key. */
    public String label() {
        return Messages.getString(labelKey);
    }

    /**
     * Sets the scale of the next count of {@code aggregator}, as the legacy
     * {@code MetadataPanel.populateList} sets it before counting.
     */
    public void applyTo(MetadataAggregator aggregator) {
        aggregator.setLogScale(this == LOG);
        aggregator.setNoRanges(this == NO_RANGES);
    }

    /**
     * Whether the scale applies to the property shown as {@code label}: the
     * panel enables the scale only for numeric fields, as the legacy
     * {@code MetadataPanel.countValues} does.
     */
    public static boolean appliesTo(String label) {
        return label != null && !label.isBlank()
                && IndexItem.isNumeric(LocalizedProperties.getNonLocalizedField(label.trim()));
    }
}
