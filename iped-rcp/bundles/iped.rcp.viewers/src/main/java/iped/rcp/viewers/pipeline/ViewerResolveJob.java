package iped.rcp.viewers.pipeline;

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
 * Since task T127 it also gathers the status-line text of the item (its
 * path, legacy {@code FileProcessor.java:78-93}) and, on the first access to
 * a Sleuthkit, ZIP or AD1 evidence, opens the evidence behind the "Opening
 * evidence" indicator before the viewers read the item
 * ({@link EvidenceOpening}, legacy {@code FileProcessor.java:202-246}).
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

        /**
         * {@code input} was resolved; {@code statusText} is the status-line
         * text of its item (empty for an empty input). Job thread.
         */
        void resolved(ViewerInput input, String statusText);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerResolveJob.class);

    private final long stamp;
    private final SelectionContext selection;
    private final ItemAccessService itemAccess;
    private final SearchService searchService;
    private final Done done;
    private final Consumer<Boolean> openingIndicator;
    private String statusText = ""; //$NON-NLS-1$

    /**
     * @param stamp         stamp of the coordinator for this selection
     * @param selection     the selection to resolve; its active item is not
     *                      {@code null}
     * @param itemAccess    resolves the item over the open session
     * @param searchService source of the highlight terms and query, or
     *                      {@code null}
     * @param done          receives the resolved input (in the job thread)
     *                      unless the job was canceled
     * @param openingIndicator receives {@code true} and then {@code false}
     *                      around the first access to an evidence (job
     *                      thread), or {@code null}
     */
    public ViewerResolveJob(long stamp, SelectionContext selection, ItemAccessService itemAccess,
            SearchService searchService, Done done, Consumer<Boolean> openingIndicator) {
        super("Resolve the selected item for the viewers"); //$NON-NLS-1$
        this.stamp = stamp;
        this.selection = selection;
        this.itemAccess = itemAccess;
        this.searchService = searchService;
        this.done = done;
        this.openingIndicator = openingIndicator == null ? opening -> {
        } : openingIndicator;
        setSystem(true);
        setPriority(INTERACTIVE);
    }

    @Override
    protected IStatus run(IProgressMonitor monitor) {
        ViewerInput input = resolve(monitor);
        if (input == null || monitor.isCanceled()) {
            return Status.CANCEL_STATUS;
        }
        done.resolved(input, input.item() == null ? "" : statusText); //$NON-NLS-1$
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
            statusText = itemAccess.statusText(itemId, item);
            if (!EvidenceOpening.awaitOpening(item, openingIndicator, monitor::isCanceled)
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
