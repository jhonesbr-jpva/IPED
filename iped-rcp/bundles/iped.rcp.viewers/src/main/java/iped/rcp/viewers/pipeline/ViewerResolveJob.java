package iped.rcp.viewers.pipeline;

import java.util.HashSet;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.core.items.EvidenceOpening;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.items.ItemAccessService.ViewerItems;
import iped.rcp.core.search.ResultHighlight;
import iped.rcp.core.search.SearchService;
import iped.rcp.viewers.image.FaceOverlay;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * Resolves one selection into a {@link ViewerInput} off the UI thread (task
 * T126): the engine item (a stored-document read), its media type, the
 * highlight terms and the highlight query of the active result set
 * ({@link SearchService#getHighlight()}: the query and, since task T096, the
 * values of a facet of literal values) — what the
 * legacy {@code FileProcessor} gathered before calling the viewers
 * ({@code FileProcessor.java:145-185}). A selection whose item cannot be
 * resolved (session closed, unknown id) resolves to an empty input, so the
 * parts show nothing instead of the previous item.
 *
 * <p>
 * Since task T127, on the first access to a Sleuthkit, ZIP or AD1 evidence,
 * it opens the evidence behind the "Opening evidence" indicator before the
 * viewers read the item ({@link EvidenceOpening}, legacy
 * {@code FileProcessor.java:202-246}), reporting both ends to a
 * {@link StatusListener}. The path of the item in the status line is not
 * resolved here: the status line reads it from the shared selection, so it
 * shows even while no viewer part is open.
 *
 * <p>
 * Task T094 completes the legacy gathering: the preview renders the view or
 * preview file the processing made for the item, typed by what Tika detects
 * in it ({@link ItemAccessService#resolveForViewers},
 * {@link ItemAccessService#viewType}), while Text, Hex and Metadata keep the
 * item itself; and, while a similar faces filter is active, the faces of the
 * item that match its reference join the highlight terms
 * ({@link FaceOverlay#similarFaceTerms}).
 *
 * <p>
 * Since task T134 the input carries the scroll target the view that made the
 * selection asked for ({@link iped.rcp.core.items.ViewerScroll}: the entry of
 * the item in the preview of a {@code known.met} chosen in the "referenced by"
 * table, the message of "go to chat"), which the chat and preview viewer
 * scrolls to.
 */
public final class ViewerResolveJob extends Job {

    /** Receiver of a resolution. */
    @FunctionalInterface
    public interface Done {

        /** {@code input} was resolved. Job thread. */
        void resolved(ViewerInput input);
    }

    /** Receiver of the status-line notifications of a resolution (task T127). Job thread. */
    @FunctionalInterface
    public interface StatusListener {

        /**
         * The first access to the evidence of the item started
         * ({@code true}) or ended ({@code false}); both come before
         * {@link Done#resolved}.
         */
        void evidenceOpening(boolean opening);
    }

    /** Listener that ignores everything. */
    private static final StatusListener NO_STATUS = opening -> {
        // nothing
    };

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerResolveJob.class);

    private final long stamp;
    private final SelectionContext selection;
    private final ItemAccessService itemAccess;
    private final SearchService searchService;
    private final IItem facesReference;
    private final String scrollTarget;
    private final Done done;
    private final StatusListener status;

    /**
     * @param stamp          stamp of the coordinator for this selection
     * @param selection      the selection to resolve; its active item is not
     *                       {@code null}
     * @param itemAccess     resolves the item over the open session
     * @param searchService  source of the highlight terms and query, or
     *                       {@code null}
     * @param facesReference reference item of the active similar faces filter
     *                       (legacy {@code App.similarFacesRefItem}), or
     *                       {@code null}
     * @param scrollTarget   where the viewers scroll to once they show the
     *                       item ({@link iped.rcp.core.items.ViewerScroll}), or
     *                       {@code null}
     * @param done           receives the resolved input (in the job thread)
     *                       unless the job was canceled
     * @param status         receives the status-line notifications (in the
     *                       job thread), or {@code null}
     */
    public ViewerResolveJob(long stamp, SelectionContext selection, ItemAccessService itemAccess,
            SearchService searchService, IItem facesReference, String scrollTarget, Done done,
            StatusListener status) {
        super("Resolve the selected item for the viewers"); //$NON-NLS-1$
        this.stamp = stamp;
        this.selection = selection;
        this.itemAccess = itemAccess;
        this.searchService = searchService;
        this.facesReference = facesReference;
        this.scrollTarget = scrollTarget;
        this.done = done;
        this.status = status == null ? NO_STATUS : status;
        setSystem(true);
        setPriority(INTERACTIVE);
    }

    @Override
    protected IStatus run(IProgressMonitor monitor) {
        ViewerInput input = resolve(monitor);
        if (input == null || monitor.isCanceled()) {
            if (input != null) {
                release(input.item(), input.viewItem());
            }
            return Status.CANCEL_STATUS;
        }
        done.resolved(input);
        return Status.OK_STATUS;
    }

    private ViewerInput resolve(IProgressMonitor monitor) {
        ItemId itemId = selection.activeItem();
        String origin = selection.originPartId();
        ViewerItems items = null;
        try {
            items = itemAccess == null ? null : itemAccess.resolveForViewers(itemId);
            if (monitor.isCanceled()) {
                release(items);
                return null;
            }
            if (items == null) {
                return ViewerInput.empty(stamp, origin);
            }
            IItem item = items.item();
            // the legacy FileProcessor opened the evidence of the item itself,
            // after reading the view item and before typing the view
            if (!EvidenceOpening.awaitOpening(item, status::evidenceOpening, monitor::isCanceled)
                    || monitor.isCanceled()) {
                release(items);
                return null;
            }
            String mediaType = item.getMediaType() == null ? null : item.getMediaType().toString();
            // reads the head of the view content (legacy ViewerController.updateViewType)
            String viewType = ItemAccessService.viewType(items);
            if (monitor.isCanceled()) {
                release(items);
                return null;
            }
            // the highlight of the whole result set (legacy App.getHighlightTerms()
            // and App.getQuery()): the query and the values of a facet of
            // literal values (task T096); parsing the query reads the index.
            // The faces of the item that match the reference of the similar
            // faces filter join the terms (task T094)
            ResultHighlight highlight = searchService == null ? ResultHighlight.NONE : searchService.getHighlight();
            Set<String> terms = new HashSet<>(highlight.terms());
            terms.addAll(FaceOverlay.similarFaceTerms(facesReference, item));
            return new ViewerInput(stamp, itemId, item, items.viewItem(), items.viewItem(), mediaType, viewType, terms,
                    highlight.query(), scrollTarget, origin, item.getName());
        } catch (RuntimeException e) {
            // the session closed or was swapped while resolving: show nothing
            LOGGER.debug("Could not resolve item {} for the viewers: {}", itemId, e.toString());
            release(items);
            return ViewerInput.empty(stamp, origin);
        }
    }

    /** Releases the items of a resolution that no part will show (their temporary copies). */
    private static void release(ViewerItems items) {
        if (items != null) {
            release(items.item(), items.viewItem());
        }
    }

    private static void release(IItem item, IItem viewItem) {
        for (IItem resolved : viewItem == item ? new IItem[] { item } : new IItem[] { item, viewItem }) {
            if (resolved == null) {
                continue;
            }
            try {
                resolved.dispose();
            } catch (RuntimeException e) {
                LOGGER.debug("Could not release viewer item {}: {}", resolved.getId(), e.toString());
            }
        }
    }
}
