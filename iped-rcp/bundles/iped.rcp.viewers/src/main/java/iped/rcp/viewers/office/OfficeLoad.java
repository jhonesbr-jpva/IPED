package iped.rcp.viewers.office;

/**
 * A document the Office viewer loaded in its frame (task T095): what the
 * probes of the tests read, never pixels.
 *
 * @param document         the copy that was loaded
 * @param state            the state of the document, read from its model
 * @param layout           the layout of the frame after the load (bars, zoom)
 * @param slideShowRunning whether a presentation runs as a slide show
 * @param millis           how long the load took, the layout included
 * @param reload           whether it was the single reload after a restart of
 *                         the office
 * @param sequence         the number of the load in the viewer, from 1
 */
public record OfficeLoad(OfficeDocument document, OfficeDocumentState state, OfficeLayoutState layout,
        boolean slideShowRunning, long millis, boolean reload, int sequence) {
}
