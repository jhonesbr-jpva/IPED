package iped.rcp.viewers.office;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the LibreOffice installation of the Office viewer off the UI thread
 * (task T095): {@link OfficeInstallation#find()}, which on Windows may extract
 * the {@code tools/libreoffice.zip} of the installation the first time. The
 * legacy UI looked it up on a thread of its own when the viewers were created
 * ({@code ViewerController.java:119-141}). The Preview asks through
 * {@link #lookUp}: one lookup per process, whose result every Preview of the
 * process reuses.
 *
 * <p>
 * Since step 4/4: before the lookup, the job tells whether it extracts the
 * office now ({@link OfficeInstallation#willExtract()}), and the listeners
 * registered while it runs hear it ({@link Listener#extracting}), so the
 * Preview shows the legacy label of the extraction for an Office document
 * selected meanwhile ({@link OfficeLookupViewer}).
 */
public final class OfficeLookupJob extends Job {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeLookupJob.class);

    private static final Object LOCK = new Object();
    private static OfficeLookupJob shared;

    /** A listener of the lookup. */
    public interface Listener {

        /**
         * The lookup extracts the office now (the first lookup on Windows), on
         * the thread of the lookup, before {@link #found}; only for the
         * listeners registered before the lookup ended.
         */
        default void extracting() {
            // nothing by default
        }

        /**
         * The lookup ended: the installation found, or empty. On the thread
         * of the lookup, or on the registering thread when it had ended
         * already.
         */
        void found(Optional<OfficeInstallation> installation);
    }

    private final CompletableFuture<Optional<OfficeInstallation>> found = new CompletableFuture<>();
    /** The listeners registered while the lookup runs; cleared once it ended. */
    private final List<Listener> listeners = new ArrayList<>();
    private volatile Optional<OfficeInstallation> result = Optional.empty();
    /** The lookup extracts the office now; guarded by {@link #listeners}. */
    private boolean extracting;

    public OfficeLookupJob() {
        super("Find LibreOffice for the Office viewer"); //$NON-NLS-1$
        setSystem(true);
    }

    /**
     * Registers {@code listener} with the lookup of the process: it hears the
     * installation once the lookup ended, on the thread of the lookup (or on
     * the calling thread when it had ended already); the first call starts the
     * lookup. A listener registered while the lookup extracts hears
     * {@link Listener#extracting} at once.
     */
    public static void lookUp(Listener listener) {
        OfficeLookupJob job;
        synchronized (LOCK) {
            if (shared == null) {
                shared = new OfficeLookupJob();
                shared.schedule();
            }
            job = shared;
        }
        job.add(listener);
    }

    private void add(Listener listener) {
        boolean extractingNow = false;
        synchronized (listeners) {
            // only the lookup that runs keeps its listeners, for extracting()
            if (!found.isDone()) {
                listeners.add(listener);
                extractingNow = extracting;
            }
        }
        if (extractingNow) {
            notifyExtracting(listener);
        }
        found.thenAccept(listener::found);
    }

    @Override
    protected IStatus run(IProgressMonitor monitor) {
        Optional<OfficeInstallation> installation = Optional.empty();
        try {
            boolean extract = false;
            try {
                extract = OfficeInstallation.willExtract();
            } catch (RuntimeException e) {
                LOGGER.debug("Could not tell whether the lookup extracts LibreOffice: {}", e.toString()); //$NON-NLS-1$
            }
            if (extract) {
                LOGGER.info("Extracting LibreOffice for the Office viewer (first run of this user)"); //$NON-NLS-1$
                List<Listener> current;
                synchronized (listeners) {
                    extracting = true;
                    current = List.copyOf(listeners);
                }
                current.forEach(OfficeLookupJob::notifyExtracting);
            }
            installation = OfficeInstallation.find();
        } catch (RuntimeException | LinkageError e) {
            LOGGER.warn("The lookup of LibreOffice failed: the Office documents are not previewed", e); //$NON-NLS-1$
        } finally {
            result = installation;
            found.complete(installation);
            synchronized (listeners) {
                // found completed: no listener hears extracting() any more
                listeners.clear();
            }
        }
        return Status.OK_STATUS;
    }

    private static void notifyExtracting(Listener listener) {
        try {
            listener.extracting();
        } catch (RuntimeException e) {
            LOGGER.warn("A listener of the lookup of LibreOffice failed", e); //$NON-NLS-1$
        }
    }

    /** The installation found, empty before the end of the job or when there is none. */
    public Optional<OfficeInstallation> result() {
        return result;
    }
}
