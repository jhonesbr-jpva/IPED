package iped.rcp.casecreation.wizard;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;

import iped.rcp.casecreation.profiles.ProfileManagerDialog;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.profiles.ProfileDescriptor;
import iped.rcp.core.profiles.ProfileService;

/**
 * Wizard page 3 — processing profile (FR-006). Lists built-in and user
 * profiles discovered under {@code profiles/}; {@code forensic} is preselected
 * (the current default). A "Manage Profiles…" shortcut opens the
 * {@link ProfileManagerDialog} and re-scans the list on close, so a profile
 * just created/edited is immediately selectable (FR-017, T028). When no
 * profile can be listed, the page says so instead of showing a silent empty
 * combo (T032).
 *
 * <p>
 * The page never reads the installation on the UI thread (T032): it shows the
 * listing made while the New Case command looked the installation up, and
 * re-scans in a runnable forked by the wizard container.
 */
class ProfilePage extends WizardPage {

    private static final String DEFAULT_PROFILE = "forensic";

    private final ProfileService service;
    private final Path profilesDir;
    private final ProfileListing initialListing;
    private Combo combo;

    /**
     * @param profilesDir    the installation's {@code profiles/} folder
     * @param initialListing its profiles, listed off the UI thread
     */
    ProfilePage(ProfileService service, Path profilesDir, ProfileListing initialListing) {
        super("profile");
        this.service = service;
        this.profilesDir = profilesDir;
        this.initialListing = initialListing != null ? initialListing : new ProfileListing(List.of(), null);
        setTitle(Messages.getString("NewCaseWizard.profile.title"));
        setDescription(Messages.getString("NewCaseWizard.profile.description"));
    }

    @Override
    public void createControl(Composite parent) {
        Composite c = new Composite(parent, SWT.NONE);
        c.setLayout(new GridLayout(3, false));

        new Label(c, SWT.NONE).setText(Messages.getString("NewCaseWizard.profile.label"));
        combo = new Combo(c, SWT.READ_ONLY);
        combo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        combo.setData(NewCaseWizard.SWTBOT_KEY, NewCaseWizard.PROFILE_WIDGET_ID);
        combo.addListener(SWT.Selection, e -> validate());

        Button manage = new Button(c, SWT.PUSH);
        manage.setText(Messages.getString("NewCaseWizard.profile.manage"));
        manage.addListener(SWT.Selection, e -> openManager());

        show(initialListing, DEFAULT_PROFILE);

        setControl(c);
        validate();
    }

    /** Opens the profile manager, then refreshes the list keeping the current selection (FR-017). */
    private void openManager() {
        String previous = getProfileName();
        new ProfileManagerDialog(combo.getShell(), service, profilesDir).open();
        show(rescan(), previous != null ? previous : DEFAULT_PROFILE);
        validate();
    }

    /** Lists the profiles again in a runnable forked by the wizard container (never on the UI thread). */
    private ProfileListing rescan() {
        AtomicReference<ProfileListing> listing = new AtomicReference<>();
        try {
            getContainer().run(true, false, monitor -> listing.set(ProfileListing.of(service, profilesDir)));
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            return ProfileListing.failed(String.valueOf(cause.getMessage() != null ? cause.getMessage() : cause));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return listing.get() != null ? listing.get() : initialListing;
    }

    /**
     * Loads {@code listing} into the combo, selecting {@code preferred} if
     * present; shows an error message when no profile can be listed.
     */
    private void show(ProfileListing listing, String preferred) {
        List<ProfileDescriptor> profiles = listing.profiles();
        String error = listing.error();
        if (error == null && profiles.isEmpty()) {
            // (Object) forces the varargs formatting overload, not getString(bundle, key)
            error = profilesDir == null ? Messages.getString("CaseCreation.noInstall.title")
                    : Messages.getString("NewCaseWizard.profile.none", (Object) profilesDir.toString());
        }
        setErrorMessage(error);
        combo.removeAll();
        int preferredIndex = -1;
        for (int i = 0; i < profiles.size(); i++) {
            combo.add(profiles.get(i).name());
            if (profiles.get(i).name().equals(preferred)) {
                preferredIndex = i;
            }
        }
        if (!profiles.isEmpty()) {
            combo.select(preferredIndex >= 0 ? preferredIndex : 0);
        }
    }

    private void validate() {
        setPageComplete(combo.getSelectionIndex() >= 0);
    }

    String getProfileName() {
        int index = combo.getSelectionIndex();
        return index >= 0 ? combo.getItem(index) : null;
    }
}
