package iped.rcp.core.events;

/**
 * Internal event topics of the status line of the main window (task T127,
 * inventory VW-22/VW-23). The viewer pipeline ({@code iped.rcp.viewers})
 * publishes them and the status line ({@code iped.rcp.views}) shows them: by
 * rule (8) of the SWT/JFace-only UI the views bundle does not depend on the
 * viewers bundle, so the two meet on topics of this bundle. Not part of the
 * extension API ({@code iped.rcp.api}); posted through the e4 event broker.
 */
public final class StatusLineTopics {

    /**
     * Status text of the item the viewers show (its path, with the case
     * folder in a multicase, as the legacy {@code FileProcessor} wrote it);
     * payload: the text ({@link String}; empty when no item is shown).
     */
    public static final String ITEM_PATH = "iped/rcp/statusline/ITEM_PATH"; //$NON-NLS-1$

    /**
     * First access to an evidence image or container in this process (the
     * legacy "Opening evidence" indicator); payload: {@link Boolean#TRUE} when
     * the opening starts, {@link Boolean#FALSE} when it ends.
     */
    public static final String EVIDENCE_OPENING = "iped/rcp/statusline/EVIDENCE_OPENING"; //$NON-NLS-1$

    private StatusLineTopics() {
    }
}
