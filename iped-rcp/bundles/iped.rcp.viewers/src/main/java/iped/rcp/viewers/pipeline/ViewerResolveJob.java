package iped.rcp.viewers.pipeline;

import java.util.Set;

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
import iped.rcp.core.items.EvidenceOpening;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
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
 * Since task T127 it also reports the status-line text of the item (its
 * path, legacy {@code FileProcessor.java:78-93}) as soon as the item is found
 * — the legacy UI wrote it before loading anything — and, on the first access
 * to a Sleuthkit, ZIP or AD1 evidence, opens the evidence behind the "Opening
 * evidence" indicator before the viewers read the item
 * ({@link EvidenceOpening}, legacy {@code FileProcessor.java:202-246}); both
 * through a {@link StatusListener}.
 *
 * <p>
 * Not resolved here yet: the view or preview file of the processing (the
 * preview gets the item itself until task T094) and the similar-faces
 * locations (T094).
 */
public final class ViewerResolveJob extends Job {

    /** Receiver of a resolution. */
    @FunctionalInterface
    public interface Done {

        /** {@code input} was resolved. Job thread. */
        void resolved(ViewerInput input);
    }

    /** Receiver of the status-line notifications of a resolution (task T127). Job thread. */
    public interface StatusListener {

        /**
         * The item was found; {@code statusText} is its status-line text.
         * Comes before the evidence opening and before {@link Done#resolved}.
         */
        void itemFound(String statusText);

        /**
         * The first access to the evidence of the item started
         * ({@code true}) or ended ({@code false}).
         */
        void evidenceOpening(boolean opening);
    }

    /** Listener that ignores everything. */
    private static final StatusListener NO_STATUS = new StatusListener() {
        @Override
        public void itemFound(String statusText) {
            // nothing
        }

        @Override
        public void evidenceOpening(boolean opening) {
            // nothing
        }
    };

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerResolveJob.class);

    private final long stamp;
    private final SelectionContext selection;
    private final ItemAccessService itemAccess;
    private final SearchService searchService;
    private final Done done;
    private final StatusListener status;

    /**
     * @param stamp         stamp of the coordinator for this selection
     * @param selection     the selection to resolve; its active item is not
     *                      {@code null}
     * @param itemAccess    resolves the item over the open session
     * @param searchService source of the highlight terms and query, or
     *                      {@code null}
     * @param done          receives the resolved input (in the job thread)
     *                      unless the job was canceled
     * @param status        receives the status-line notifications (in the
     *                      job thread), or {@code null}
     */
    public ViewerResolveJob(long stamp, SelectionContext selection, ItemAccessService itemAccess,
            SearchService searchService, Done done, StatusListener status) {
        super("Resolve the selected item for the viewers"); //$NON-NLS-1$
        this.stamp = stamp;
        this.selection = selection;
        this.itemAccess = itemAccess;
        this.searchService = searchService;
        this.done = done;
        this.status = status == null ? NO_STATUS : status;
        setSystem(true);
        setPriority(INTERACTIVE);
    }

    @Override
    protected IStatus run(IProgressMonitor monitor) {
        ViewerInput input = resolve(monitor);
        if (input == null || monitor.isCanceled()) {
            return Status.CANCEL_STATUS;
        }
        done.resolved(input);
        return Status.OK_STATUS;
    }

    private ViewerInput resolve(IProgressMonitor monitor) {
        ItemId itemId = selection.activeItem();
        String origin = selection.originPartId();
        try {
            IItem item = itemAccess == null ? null : itemAccess.resolve(itemId);
            if (monitor.isCanceled()) {
                return null;
            }
            if (item == null) {
                return ViewerInput.empty(stamp, origin);
            }
            status.itemFound(statusText(itemId, item));
            if (!EvidenceOpening.awaitOpening(item, status::evidenceOpening, monitor::isCanceled)
                    || monitor.isCanceled()) {
                return null;
            }
            String mediaType = item.getMediaType() == null ? null : item.getMediaType().toString();
            // the query terms are those of the whole result set (legacy
            // App.getHighlightTerms()); parsing the query reads the index
            Set<String> terms = searchService == null ? Set.of() : searchService.getHighlightTerms();
            return new ViewerInput(stamp, itemId, item, item, item, mediaType, mediaType, terms, highlightQuery(),
                    null, origin, item.getName());
        } catch (RuntimeException e) {
            // the session closed or was swapped while resolving: show nothing
            LOGGER.debug("Could not resolve item {} for the viewers: {}", itemId, e.toString());
            return ViewerInput.empty(stamp, origin);
        }
    }

    /**
     * Status-line text of the item; a failure leaves the line empty and the
     * viewers still load the item (the legacy UI printed the error and kept
     * going).
     */
    private String statusText(ItemId itemId, IItem item) {
        try {
            return itemAccess.statusText(itemId, item);
        } catch (RuntimeException e) {
            LOGGER.debug("No status text for item {}: {}", itemId, e.toString());
            return ""; //$NON-NLS-1$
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
