package iped.rcp.viewers.pipeline;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.search.IPEDSearcher;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.items.ItemAccessService.ViewerItems;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.viewers.image.FaceOverlay;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * Resolves one selection into a {@link ViewerInput} off the UI thread (task
 * T126): the engine item (a stored-document read), its media type, the
 * highlight terms and the highlight query of the active search — what the
 * legacy {@code FileProcessor} gathered before calling the viewers
 * ({@code FileProcessor.java:145-185}). A selection whose item cannot be
 * resolved (session closed, unknown id) resolves to an empty input, so the
 * parts show nothing instead of the previous item.
 *
 * <p>
 * Task T094 completes the legacy gathering: the preview renders the view or
 * preview file the processing made for the item, typed by what Tika detects
 * in it ({@link ItemAccessService#resolveForViewers},
 * {@link ItemAccessService#viewType}), while Text, Hex and Metadata keep the
 * item itself; and, while a similar faces filter is active, the faces of the
 * item that match its reference join the highlight terms
 * ({@link FaceOverlay#similarFaceTerms}).
 */
public final class ViewerResolveJob extends Job {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerResolveJob.class);

    private final long stamp;
    private final SelectionContext selection;
    private final ItemAccessService itemAccess;
    private final SearchService searchService;
    private final IItem facesReference;
    private final Consumer<ViewerInput> done;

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
     * @param done           receives the resolved input (in the job thread)
     *                       unless the job was canceled
     */
    public ViewerResolveJob(long stamp, SelectionContext selection, ItemAccessService itemAccess,
            SearchService searchService, IItem facesReference, Consumer<ViewerInput> done) {
        super("Resolve the selected item for the viewers"); //$NON-NLS-1$
        this.stamp = stamp;
        this.selection = selection;
        this.itemAccess = itemAccess;
        this.searchService = searchService;
        this.facesReference = facesReference;
        this.done = done;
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
        done.accept(input);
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
            String mediaType = item.getMediaType() == null ? null : item.getMediaType().toString();
            // reads the head of the view content (legacy ViewerController.updateViewType)
            String viewType = ItemAccessService.viewType(items);
            if (monitor.isCanceled()) {
                release(items);
                return null;
            }
            // the query terms are those of the whole result set (legacy
            // App.getHighlightTerms()); parsing the query reads the index
            Set<String> terms = new HashSet<>(searchService == null ? Set.of() : searchService.getHighlightTerms());
            terms.addAll(FaceOverlay.similarFaceTerms(facesReference, item));
            return new ViewerInput(stamp, itemId, item, items.viewItem(), items.viewItem(), mediaType, viewType, terms,
                    highlightQuery(), null, origin, item.getName());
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

    /**
     * Query of the searcher that produced the active result set (legacy
     * {@code UICaseSearchFilterListener.saveHighlightTerms}, without the facet
     * terms that task T096 adds), or {@code null}.
     */
    private Query highlightQuery() {
        ResultSet resultSet = searchService == null ? null : searchService.getCurrent();
        IPEDSearcher searcher = resultSet == null ? null : resultSet.result().getIpedSearcher();
        return searcher == null ? null : searcher.getQuery();
    }
}
