package iped.rcp.viewers.spi;

import java.util.Set;

import org.apache.lucene.search.Query;

import iped.data.IItem;
import iped.io.IStreamSource;
import iped.rcp.api.ItemId;

/**
 * Immutable input of the viewer parts (task T126): what the
 * {@link iped.rcp.viewers.pipeline.ViewerLoadCoordinator} resolved for one
 * selection, stamped so that every stage drops work done for an input that is
 * no longer the current one. An input with neither an item nor a stream is
 * <em>empty</em>: the parts show nothing (selection emptied or case closed —
 * inventory VW-16).
 *
 * @param stamp          monotonic stamp of the coordinator; a newer stamp
 *                       supersedes every older one
 * @param itemId         the selected case item, or {@code null} for content
 *                       that is not a case item (e.g. the case help page) and
 *                       for an empty input
 * @param item           the resolved item (rendered by Text, Hex and
 *                       Metadata), or {@code null}
 * @param viewItem       the item the preview renders: the view or preview
 *                       file of the processing when there is one (legacy
 *                       {@code FileProcessor.java:167-171}, task T094), else
 *                       {@code item}
 * @param stream         the content the preview renders: {@code viewItem}, or
 *                       the content shown without a case item
 * @param mediaType      media type of {@code item} (Text, Hex, Metadata)
 * @param viewType       media type of {@code stream} (preview; legacy
 *                       {@code ViewerController.updateViewType}: detected by
 *                       Tika when {@code stream} is a view or preview file)
 * @param highlightTerms terms to highlight, never {@code null}: the query
 *                       terms and, while a similar faces filter is active, the
 *                       matching faces of the item (locations prefixed with
 *                       {@code FaceOverlay.HIGHLIGHT_LOCATION}, task T094)
 * @param highlightQuery query whose hits are highlighted (legacy
 *                       {@code App.getQuery()}), or {@code null}
 * @param scrollTarget   position the viewer scrolls to once shown (an anchor
 *                       of the HTML family, a character offset of the text
 *                       viewer...), or {@code null} for the start
 * @param originPartId   e4 id of the part that produced the selection (echo
 *                       guard), or {@code null}
 * @param name           display name of the content, or {@code null}
 */
public record ViewerInput(long stamp, ItemId itemId, IItem item, IItem viewItem, IStreamSource stream,
        String mediaType, String viewType, Set<String> highlightTerms, Query highlightQuery, String scrollTarget,
        String originPartId, String name) {

    public ViewerInput {
        highlightTerms = highlightTerms == null ? Set.of() : Set.copyOf(highlightTerms);
    }

    /** An input that shows nothing (selection emptied, case closed). */
    public static ViewerInput empty(long stamp, String originPartId) {
        return new ViewerInput(stamp, null, null, null, null, null, null, Set.of(), null, null, originPartId, null);
    }

    /** Whether this input shows nothing in any part. */
    public boolean isEmpty() {
        return item == null && stream == null;
    }

    /**
     * Whether the input carries highlight terms (legacy
     * {@code ViewerController.hasHits()}, {@code ViewerController.java:298-300}):
     * the query hits navigation of viewers with
     * {@link HitNavigator#SUPPORT_QUERY_HITS} is only enabled then.
     */
    public boolean hasHits() {
        return !highlightTerms.isEmpty();
    }

    /** The same content under a new stamp (re-render on theme change, legacy {@code ViewerController.reload()}). */
    public ViewerInput withStamp(long newStamp) {
        return new ViewerInput(newStamp, itemId, item, viewItem, stream, mediaType, viewType, highlightTerms,
                highlightQuery, scrollTarget, originPartId, name);
    }
}
