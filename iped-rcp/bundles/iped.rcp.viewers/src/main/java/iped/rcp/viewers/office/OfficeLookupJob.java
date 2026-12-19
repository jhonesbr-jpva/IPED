package iped.rcp.viewers.office;

import java.util.Optional;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;

/**
 * Finds the LibreOffice installation of the Office viewer off the UI thread
 * (task T095): {@link OfficeInstallation#find()}, which on Windows may extract
 * the {@code tools/libreoffice.zip} of the installation the first time. The
 * legacy UI looked it up on a thread of its own when the viewers were created
 * ({@code ViewerController.java:119-141}).
 */
public final class OfficeLookupJob extends Job {

    private volatile Optional<OfficeInstallation> result = Optional.empty();

    public OfficeLookupJob() {
        super("Find LibreOffice for the Office viewer"); //$NON-NLS-1$
        setSystem(true);
    }

    @Override
    protected IStatus run(IProgressMonitor monitor) {
        result = OfficeInstallation.find();
        return Status.OK_STATUS;
    }

    /** The installation found, empty before the end of the job or when there is none. */
    public Optional<OfficeInstallation> result() {
        return result;
    }
}
