package iped.rcp.casecreation.handlers;

import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.jface.window.Window;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.casecreation.NearLiveOpenOffer;
import iped.rcp.casecreation.wizard.NewCaseWizard;
import iped.rcp.core.processing.ProcessingJobHandle;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.profiles.ProfileService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Handler of the File ▸ New Case command (feature 005, T014/T015,
 * contracts/case-menu-commands.contract.md). Looks the IPED installation up
 * once, off the UI thread ({@link InstallationLookup}), then opens the
 * {@link NewCaseWizard} on it: the wizard lists that installation's profiles
 * and launches processing from it through the injected
 * {@link ProcessingLaunchService} (OSGi DS). Once the wizard has started
 * processing and closed, {@link NearLiveOpenOffer} offers to open the case
 * being processed in near-live mode (FR-011) through the same
 * {@link ICaseSessionManager} the Open Case command uses. Without a usable
 * IPED installation (UI started from a case folder) it explains why instead of
 * opening a wizard that could never launch anything (T032).
 */
public class NewCaseHandler {

    @Execute
    public void execute(ProcessingLaunchService launchService, ICaseSessionManager sessionManager) {
        Shell shell = Display.getDefault().getActiveShell();
        ProfileService profileService = new ProfileService();
        InstallationLookup.Result install = InstallationLookup.run(shell, launchService, profileService, true);
        if (install == null) {
            return; // no usable installation (explained), or the lookup was canceled
        }
        NewCaseWizard wizard = new NewCaseWizard(launchService, profileService, install.install(),
                install.profiles());
        WizardDialog dialog = new WizardDialog(shell, wizard);
        if (dialog.open() != Window.OK) {
            return; // cancelled or closed: nothing was launched (FR-012)
        }
        ProcessingJobHandle job = wizard.getLaunchedJob();
        if (job != null) {
            new NearLiveOpenOffer(shell, launchService, sessionManager, job).run();
        }
    }
}
