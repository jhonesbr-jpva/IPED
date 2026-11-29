package iped.rcp.casecreation.handlers;

import java.nio.file.Path;

import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.casecreation.profiles.ProfileManagerDialog;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.profiles.ProfileService;

/**
 * Handler of the File ▸ Manage Profiles command (feature 005, US3, T026,
 * contracts/profile-editor.contract.md). Opens the {@link ProfileManagerDialog};
 * the injected {@link ProcessingLaunchService} (OSGi DS) provides the
 * {@code profiles/} location (same source the New Case wizard uses). Without
 * an IPED installation (UI started from a case folder) it explains why instead
 * of opening an empty manager (T032).
 */
public class ManageProfilesHandler {

    @Execute
    public void execute(ProcessingLaunchService launchService) {
        Shell shell = Display.getDefault().getActiveShell();
        Path profilesDir = launchService.profilesDir();
        if (MissingInstallation.report(shell, profilesDir)) {
            return;
        }
        new ProfileManagerDialog(shell, new ProfileService(), profilesDir).open();
    }
}
