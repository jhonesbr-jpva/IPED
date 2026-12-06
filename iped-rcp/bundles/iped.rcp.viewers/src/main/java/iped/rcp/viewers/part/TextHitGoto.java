package iped.rcp.viewers.part;

/**
 * "Show this hit in the text" command of the {@link HitsViewerPart}, consumed by
 * the {@link TextViewerPart} through the context of their window (key
 * {@link #KEY}; task T129, inventory VW-01). Both parts show the same
 * {@link iped.rcp.viewers.text.TextDocument} for a stamp of the viewer
 * coordinator, so a hit is its index in that document; the Text part applies a
 * command of another stamp only once it shows the document of that stamp. The
 * {@code nonce} makes every click a new value, so clicking the same row again
 * scrolls the text to the hit again.
 *
 * @param stamp stamp of the coordinator input whose document holds the hit
 * @param hit   index of the hit in that document
 * @param nonce distinct per command
 */
record TextHitGoto(long stamp, int hit, long nonce) {

    /** Window-context key carrying the latest {@link TextHitGoto}. */
    static final String KEY = "iped.rcp.viewers.texthitgoto"; //$NON-NLS-1$
}
