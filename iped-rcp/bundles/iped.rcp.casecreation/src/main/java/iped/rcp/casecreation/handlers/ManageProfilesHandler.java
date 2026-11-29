package iped.rcp.casecreation.handlers;

import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.casecreation.profiles.ProfileManagerDialog;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.profiles.ProfileService;

/**
 * Handler of the File ▸ Manage Profiles command (feature 005, US3, T026,
 * contracts/profile-editor.contract.md). Looks the IPED installation up off
 * the UI thread ({@link InstallationLookup}, the same lookup the New Case
 * wizard uses) and opens the {@link ProfileManagerDialog} on its
 * {@code profiles/} folder. Without a usable IPED installation (UI started
 * from a case folder) it explains why instead of opening an empty manager
 * (T032).
 */
public class ManageProfilesHandler {

    @Execute
    public void execute(ProcessingLaunchService launchService) {
        Shell shell = Display.getDefault().getActiveShell();
        ProfileService profileService = new ProfileService();
        InstallationLookup.Result install = InstallationLookup.run(shell, launchService, profileService, false);
        if (install == null) {
            return; // no usable installation (explained), or the lookup was canceled
        }
        new ProfileManagerDialog(shell, profileService, install.install().profilesDir()).open();
    }
}
