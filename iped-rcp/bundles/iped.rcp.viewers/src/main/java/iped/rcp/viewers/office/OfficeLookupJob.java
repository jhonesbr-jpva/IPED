package iped.rcp.viewers.office;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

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
 */
public final class OfficeLookupJob extends Job {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeLookupJob.class);

    private static final Object LOCK = new Object();
    private static OfficeLookupJob shared;

    private final CompletableFuture<Optional<OfficeInstallation>> found = new CompletableFuture<>();
    private volatile Optional<OfficeInstallation> result = Optional.empty();

    public OfficeLookupJob() {
        super("Find LibreOffice for the Office viewer"); //$NON-NLS-1$
        setSystem(true);
    }

    /**
     * Hands the installation of the process to {@code callback} once the lookup
     * ended, on the thread of the lookup (or on the calling thread when it had
     * ended already); the first call starts the lookup.
     */
    public static void lookUp(Consumer<Optional<OfficeInstallation>> callback) {
        OfficeLookupJob job;
        synchronized (LOCK) {
            if (shared == null) {
                shared = new OfficeLookupJob();
                shared.schedule();
            }
            job = shared;
        }
        job.found.thenAccept(callback);
    }

    @Override
    protected IStatus run(IProgressMonitor monitor) {
        Optional<OfficeInstallation> installation = Optional.empty();
        try {
            installation = OfficeInstallation.find();
        } catch (RuntimeException | LinkageError e) {
            LOGGER.warn("The lookup of LibreOffice failed: the Office documents are not previewed", e); //$NON-NLS-1$
        } finally {
            result = installation;
            found.complete(installation);
        }
        return Status.OK_STATUS;
    }

    /** The installation found, empty before the end of the job or when there is none. */
    public Optional<OfficeInstallation> result() {
        return result;
    }
}
