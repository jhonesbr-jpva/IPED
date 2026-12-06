package iped.rcp.core.events;

/**
 * Internal event topics of the status line of the main window (task T127,
 * inventory VW-23). The viewer pipeline ({@code iped.rcp.viewers}) publishes
 * them and the status line ({@code iped.rcp.views}) shows them: by rule (8) of
 * the SWT/JFace-only UI the views bundle does not depend on the viewers
 * bundle, so the two meet on topics of this bundle. The path of the selected
 * item (VW-22) needs no topic: the status line reads it from the shared
 * selection through {@link iped.rcp.core.items.ItemAccessService#statusText}.
 * Not part of the extension API ({@code iped.rcp.api}); posted through the e4
 * event broker.
 */
public final class StatusLineTopics {

    /**
     * First access to an evidence image or container in this process (the
     * legacy "Opening evidence" indicator); payload: {@link Boolean#TRUE} when
     * the opening starts, {@link Boolean#FALSE} when it ends.
     */
    public static final String EVIDENCE_OPENING = "iped/rcp/statusline/EVIDENCE_OPENING"; //$NON-NLS-1$

    private StatusLineTopics() {
    }
}
