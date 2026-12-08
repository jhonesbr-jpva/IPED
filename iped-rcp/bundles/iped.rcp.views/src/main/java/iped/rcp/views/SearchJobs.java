package iped.rcp.views;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.SessionClosedException;

/**
 * Shared refresh discipline of the filter parts (US2): every filter mutation
 * re-runs the active query through the engine in a background Job (legacy
 * {@code updateFileListing()}, Principle V — never on the UI thread). Of two
 * listings running at once, the newer one stays in the table: a refresh that
 * ends after a newer listing was installed ends as superseded (task T194).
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
}
