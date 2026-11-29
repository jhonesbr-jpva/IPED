package iped.rcp.casecreation.handlers;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.InstallLookup;
import iped.rcp.core.processing.ProcessingLaunchService;

/**
 * Explains why New Case and Manage Profiles cannot run when no usable IPED
 * installation was found (feature 005, T032). It happens in the analysis UI
 * copied into a case ({@code <case>/iped/ui}, started by
 * {@code IPED-SearchApp}): cases hold neither {@code iped.jar} nor
 * {@code profiles/}, and {@link ProcessingLaunchService} could not find an
 * installation through {@code ~/.iped/ipedRoot.txt} either, or found one this
 * window cannot launch processing from (another engine version or Java
 * runtime), which the message then names. The menu items stay enabled
 * (contracts/case-menu-commands.contract.md); a localized message replaces the
 * empty profile manager or the wizard that could never launch anything.
 * Nothing is ever written into the case (004 FR-004).
 */
final class MissingInstallation {

    private MissingInstallation() {
    }

    /**
     * Shows the "no IPED installation found" message when {@code install}
     * found no usable installation, with the recorded installation that was
     * rejected and why, if any.
     *
     * @return true when the message was shown and the command must stop
     */
    static boolean report(Shell shell, InstallLookup install) {
        if (install.isFound()) {
            return false;
        }
        StringBuilder message = new StringBuilder(Messages.getString("CaseCreation.noInstall.message"));
        if (install.rejected() != null) {
            message.append("\n\n").append(describe(install.rejected()));
        }
        MessageDialog.openWarning(shell, Messages.getString("CaseCreation.noInstall.title"), message.toString());
        return true;
    }

    /** @return which recorded installation was not used and why, localized */
    static String describe(InstallLookup.Rejected rejected) {
        String found = rejected.found() != null ? rejected.found()
                : Messages.getString("CaseCreation.noInstall.versionUnknown");
        String key = rejected.reason() == InstallLookup.Reason.JAVA_VERSION ? "CaseCreation.noInstall.incompatibleJava"
                : "CaseCreation.noInstall.incompatibleEngine";
        return Messages.getString(key, rejected.root().toString(), found, rejected.required());
    }
}
