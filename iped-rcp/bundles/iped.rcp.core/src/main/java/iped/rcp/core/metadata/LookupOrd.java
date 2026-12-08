package iped.rcp.core.metadata;

import java.io.IOException;

/**
 * Ord-to-string resolver of a docvalues field (port of
 * {@code iped.app.metadata.LookupOrd} — the legacy class lives in the Swing
 * UI module and cannot be reused).
 */
public abstract class LookupOrd {

    boolean isCategory = false;

    /**
     * The terms of the values counted with this lookup, read when they were
     * counted, or {@code null} (task T196): they give the text of a value once
     * a near-live reload has closed the doc values of the count.
     */
    volatile CountedTerms counted;

    public abstract String lookupOrd(int ord) throws IOException;

    /** The text of {@code ord} among the terms read with the count, or {@code null} (task T196). */
    String countedText(int ord) {
        CountedTerms terms = counted;
        return terms == null ? null : terms.text(ord);
    }

    public boolean isCategory() {
        return isCategory;
    }

    public void setCategory(boolean isCategory) {
        this.isCategory = isCategory;
    }
}
