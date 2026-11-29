package iped.rcp.casecreation.handlers;

import java.nio.file.Path;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingLaunchService;

/**
 * Explains why New Case and Manage Profiles cannot run when no IPED
 * installation was found (feature 005, T032). It happens in the analysis UI
 * copied into a case ({@code <case>/iped/ui}, started by
 * {@code IPED-SearchApp}): cases hold neither {@code iped.jar} nor
 * {@code profiles/}, and {@link ProcessingLaunchService} could not find an
 * installation through {@code ~/.iped/ipedRoot.txt} either. The menu items stay
 * enabled (contracts/case-menu-commands.contract.md); a localized message
 * replaces the empty profile manager or the wizard that could never launch
 * anything. Nothing is ever written into the case (004 FR-004).
 */
final class MissingInstallation {

    private MissingInstallation() {
    }

    /**
     * Shows the "no IPED installation found" message when {@code profilesDir}
     * is {@code null} ({@link ProcessingLaunchService#profilesDir()} found no
     * installation).
     *
     * @return true when the message was shown and the command must stop
     */
    static boolean report(Shell shell, Path profilesDir) {
        if (profilesDir != null) {
            return false;
        }
        MessageDialog.openWarning(shell, Messages.getString("CaseCreation.noInstall.title"),
                Messages.getString("CaseCreation.noInstall.message"));
        return true;
    }
}
