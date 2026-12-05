package iped.rcp.core.metadata;

import iped.rcp.core.i18n.Messages;

/**
 * Order of the values in the metadata facet panel (task T109, parity
 * inventory MD-06): the two positions of the legacy {@code MetadataPanel}
 * sort slider, in its order ({@code 0} and {@code 1}). {@link #COUNT} is the
 * legacy default. {@link FacetValues#sortedBy} sorts.
 */
public enum FacetSort {

    /** Most items first. */
    COUNT("MetadataPanel.Hits"),

    /**
     * The order of the values themselves: ascending ranges and numbers, the
     * order of the index for text, the localized names for the categories and
     * the largest amount first for money.
     */
    ALPHANUMERIC("MetadataPanel.AlphaNumeric");

    private final String labelKey;

    FacetSort(String labelKey) {
        this.labelKey = labelKey;
    }

    /** Localized name of the order, from the legacy catalog key. */
    public String label() {
        return Messages.getString(labelKey);
    }
}
