package iped.rcp.viewers.office;

/**
 * A document the Office viewer loaded in its frame (task T095): what the
 * probes of the tests read, never pixels.
 *
 * @param document         the copy that was loaded
 * @param state            the state of the document, read from its model
 *                         right after the load
 * @param layout           the layout of the frame after the load (bars, zoom)
 * @param slideShowRunning whether a presentation runs as a slide show
 * @param millis           how long the load took, the layout included
 * @param reload           whether it was the single reload after a restart of
 *                         the office
 * @param sequence         the number of the load in the viewer, from 1
 * @param hits             the hits of the highlight terms of the document
 *                         (step 3/4; 0 without terms)
 * @param highlightMillis  how long the highlight took, after the load (step
 *                         3/4; 0 without terms)
 */
public record OfficeLoad(OfficeDocument document, OfficeDocumentState state, OfficeLayoutState layout,
        boolean slideShowRunning, long millis, boolean reload, int sequence, int hits, long highlightMillis) {
}
