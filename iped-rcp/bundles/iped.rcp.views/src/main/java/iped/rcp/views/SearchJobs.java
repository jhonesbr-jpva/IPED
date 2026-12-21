package iped.rcp.views;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.QuerySyntaxException;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.SessionClosedException;

/**
 * Shared refresh discipline of the filter parts (US2): every filter mutation
 * re-runs the active query through the engine in a background Job (legacy
 * {@code updateFileListing()}, Principle V — never on the UI thread). Of two
 * listings running at once, the newer one stays in the table: a refresh that
 * ends after a newer listing was installed ends as superseded (task T194).
 *
 * <p>
 * A query of the listings that does not parse lists nothing (task T257,
 * inventory BU-08): the search service installs its empty result set and logs
 * one WARN with the message of the parser, and these Jobs end without a
 * dialog nor an error, as the legacy listings show none
 * ({@code AppListener.java:88-102}).
 */
public final class SearchJobs {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchJobs.class);

    private SearchJobs() {
    }

    public static void refresh(SearchService searchService) {
        Job job = Job.create(Messages.getString("SearchBar.Searching"), (IProgressMonitor monitor) -> {
            try {
                if (searchService.refresh() == null) {
                    // a newer listing was installed first and stays (task T194)
                    LOGGER.debug("Filtered search superseded by a newer listing");
                    return Status.CANCEL_STATUS;
                }
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                // no case session open, or it was closed meanwhile: nothing to refresh
                LOGGER.debug("Filtered search cancelled: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Filtered search failed", e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(false);
        job.schedule();
    }

    /**
     * Searches {@code queryText} in a background Job, without the progress
     * window of the searches of the bar, as the listings of the filters: the
     * filters panel takes the search out of the listing so (task T235, the
     * empty query; legacy {@code App.SearchFilterer.clearFilter} and the
     * listing of the panel, {@code CheckBoxTreeCellRenderer.java:84-90}). The
     * query is the query of the listings from then on (task T222). A query
     * that does not parse lists nothing, without a dialog (task T257).
     */
    public static void search(SearchService searchService, String queryText) {
        Job job = Job.create(Messages.getString("SearchBar.Searching"), (IProgressMonitor monitor) -> {
            try {
                if (searchService.runSearch(queryText) == null) {
                    // a newer listing was installed first and stays (task T194)
                    LOGGER.debug("Search superseded by a newer listing");
                    return Status.CANCEL_STATUS;
                }
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                // no case session open, or it was closed meanwhile: nothing to search
                LOGGER.debug("Search cancelled: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (QuerySyntaxException e) {
                // T257: the empty result set is listed and the service logged the WARN;
                // no dialog, as the legacy listings show none
                LOGGER.debug("Search of a query that does not parse listed nothing: {}", e.getMessage());
                return Status.OK_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Search failed", e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(false);
        job.schedule();
    }

    /**
     * Turns the timeline view of the results table on or off and lists the
     * results again in a background Job (task T081; legacy
     * {@code TimelineListener.setTimelineTableView}): the toggle of the table
     * toolbar and, since task T153, the "Toggle Table Timeline View" item of
     * the context menu of the results views ({@code MenuClass.java:215-217}),
     * which toggles exactly like the toggle. The sort keys follow the view
     * ({@link SearchService#setTimelineView}).
     */
    public static void setTimelineView(SearchService searchService, boolean enabled) {
        Job job = Job.create(Messages.getString("App.ToggleTimelineView"), (IProgressMonitor monitor) -> {
            try {
                searchService.setTimelineView(enabled);
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                // no case open, or the case was closed meanwhile: nothing to list
                LOGGER.debug("Timeline table view not applied: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Toggling the timeline table view failed", e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(true);
        job.schedule();
    }
}
