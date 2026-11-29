package iped.rcp.casecreation.handlers;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.casecreation.wizard.ProfileListing;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.InstallLookup;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.profiles.ProfileService;

/**
 * Looks up the IPED installation for one New Case or Manage Profiles command
 * (feature 005, T032), off the UI thread: the installation recorded in
 * {@code ~/.iped/ipedRoot.txt} may be on a network share, and checking an
 * unreachable share blocks for the network timeout. The command then works on
 * this one result (profiles listed, installation shown on the wizard's
 * Summary page, processing launched), so nothing of the installation is read
 * again on the UI thread, and what the user reviewed is what gets launched.
 *
 * <p>
 * The lookup runs in a daemon worker thread. The UI thread waits in the event
 * loop of a cancelable {@link ProgressMonitorDialog}, which only becomes
 * visible when the lookup takes longer than {@link #OPEN_DELAY_MS} (a local
 * lookup takes milliseconds and shows nothing). Cancel returns at once: a
 * worker stuck on an unreachable share is abandoned. When no usable
 * installation is found, {@link MissingInstallation} explains why.
 */
final class InstallationLookup {

    private static final Logger LOGGER = LoggerFactory.getLogger(InstallationLookup.class);

    /** Delay before the progress dialog shows (a local lookup never shows it). */
    static final int OPEN_DELAY_MS = 500;

    /** Polling period of the wait, so Cancel is honored at once. */
    private static final long POLL_MS = 100;

    /**
     * One lookup at a time: until its dialog shows, the workbench still takes
     * input, and a second File-menu command must not start a second lookup
     * (and a second wizard) on top of the first.
     */
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    /**
     * A usable installation.
     *
     * @param install  the installation found ({@link InstallLookup#isFound()})
     * @param profiles its profiles when they were asked for, else {@code null}
     */
    record Result(InstallLookup install, ProfileListing profiles) {
    }

    private InstallationLookup() {
    }

    /**
     * Looks the installation up, behind a delayed, cancelable progress
     * dialog. Must be called on the UI thread; it only waits in modal dialogs.
     *
     * @param listProfiles also list the installation's profiles (New Case)
     * @return the installation found, or {@code null} when there is none (the
     *         reason was shown), the user canceled, or another lookup is
     *         running
     */
    static Result run(Shell shell, ProcessingLaunchService launchService, ProfileService profileService,
            boolean listProfiles) {
        if (!RUNNING.compareAndSet(false, true)) {
            return null;
        }
        try {
            Result result = await(shell, start(launchService, profileService, listProfiles));
            if (result == null || MissingInstallation.report(shell, result.install())) {
                return null;
            }
            return result;
        } finally {
            RUNNING.set(false);
        }
    }

    /** Starts the lookup (and the profile listing) in a daemon worker thread. */
    private static CompletableFuture<Result> start(ProcessingLaunchService launchService,
            ProfileService profileService, boolean listProfiles) {
        CompletableFuture<Result> lookup = new CompletableFuture<>();
        Thread worker = new Thread(() -> {
            try {
                InstallLookup install = launchService.lookUpInstall();
                ProfileListing profiles = listProfiles && install.isFound()
                        ? ProfileListing.of(profileService, install.profilesDir())
                        : null;
                lookup.complete(new Result(install, profiles));
            } catch (Throwable t) {
                lookup.completeExceptionally(t);
            }
        }, "IPED installation lookup");
        // a lookup abandoned on cancel (stuck on an unreachable share) never keeps the application alive
        worker.setDaemon(true);
        worker.start();
        return lookup;
    }

    /**
     * Waits for {@code lookup} in the event loop of a progress dialog that is
     * opened only after {@link #OPEN_DELAY_MS}.
     *
     * @return the lookup result, or {@code null} when the user canceled
     */
    private static Result await(Shell shell, CompletableFuture<Result> lookup) {
        AtomicReference<Result> result = new AtomicReference<>();
        ProgressMonitorDialog dialog = new ProgressMonitorDialog(shell);
        // shown by the timer below; ProgressMonitorDialog.open() does nothing once the run is over
        dialog.setOpenOnRun(false);
        Runnable opener = dialog::open;
        Display display = Display.getCurrent();
        display.timerExec(OPEN_DELAY_MS, opener);
        try {
            dialog.run(true, true, monitor -> {
                monitor.beginTask(Messages.getString("CaseCreation.lookup.task"), IProgressMonitor.UNKNOWN);
                try {
                    result.set(poll(lookup, monitor));
                } finally {
                    monitor.done();
                }
            });
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            LOGGER.error("Looking for the IPED installation failed", cause);
            // reported like a missing installation: nothing can be launched or edited
            return new Result(new InstallLookup(null, null, null), null);
        } catch (InterruptedException e) {
            return null; // JFace convention: the operation was canceled
        } finally {
            display.timerExec(-1, opener);
        }
        return result.get();
    }

    /**
     * Polls {@code lookup} on the dialog's forked thread until it completes or
     * the user cancels.
     *
     * @return the result, or {@code null} when canceled
     */
    private static Result poll(CompletableFuture<Result> lookup, IProgressMonitor monitor)
            throws InvocationTargetException {
        while (!monitor.isCanceled()) {
            try {
                return lookup.get(POLL_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // still looking
            } catch (ExecutionException e) {
                throw new InvocationTargetException(e.getCause() != null ? e.getCause() : e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }
}
