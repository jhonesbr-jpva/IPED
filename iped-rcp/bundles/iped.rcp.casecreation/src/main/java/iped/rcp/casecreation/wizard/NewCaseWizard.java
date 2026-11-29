package iped.rcp.casecreation.wizard;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.wizard.Wizard;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.AdvancedOptions;
import iped.rcp.core.processing.BootstrapCommandBuilder;
import iped.rcp.core.processing.InstallLookup;
import iped.rcp.core.processing.LaunchException;
import iped.rcp.core.processing.NewCaseRequest;
import iped.rcp.core.processing.ProcessingJobHandle;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.profiles.ProfileService;

/**
 * New Case wizard (feature 005, US1, T013/T015): collects the evidence
 * sources, output folder + mode, processing profile and common options, then
 * launches processing out-of-process via {@link ProcessingLaunchService}
 * (the progress window of the processing JVM shows the run). Validation reuses
 * {@link BootstrapCommandBuilder} so the UI rejects invalid submissions before
 * any process is spawned (FR-008/SC-003).
 *
 * <p>
 * The wizard works on one installation, the one the New Case command looked
 * up before opening it ({@link InstallLookup}, T032): the profile page lists
 * its profiles, the Summary page names it, and Finish launches it, even if
 * another processing run records a different installation in the meantime.
 * Nothing of the installation is read on the UI thread: the launch runs in a
 * runnable forked by the wizard container.
 *
 * <p>
 * Finishing only launches: the launched job is exposed through
 * {@link #getLaunchedJob()} so the caller, once the wizard is closed, offers
 * to open the case being processed in near-live mode (FR-011,
 * {@code iped.rcp.casecreation.NearLiveOpenOffer}). Cancelling or closing the
 * wizard launches nothing and creates nothing (FR-012).
 */
public class NewCaseWizard extends Wizard {

    /** SWT data key SWTBot uses to look widgets up (same key as the analysis parts). */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** SWTBot widget ids of the wizard pages (contract of the New Case SWTBot test, T017). */
    public static final String SOURCE_PATH_WIDGET_ID = "iped.rcp.casecreation.sources.path";
    public static final String SOURCE_ADD_WIDGET_ID = "iped.rcp.casecreation.sources.add";
    public static final String SOURCE_LIST_WIDGET_ID = "iped.rcp.casecreation.sources.list";
    public static final String OUTPUT_PATH_WIDGET_ID = "iped.rcp.casecreation.output.path";
    public static final String OUTPUT_MODE_WIDGET_ID = "iped.rcp.casecreation.output.mode";
    public static final String PROFILE_WIDGET_ID = "iped.rcp.casecreation.profile.combo";
    public static final String SUMMARY_WIDGET_ID = "iped.rcp.casecreation.summary.preview";

    private final ProcessingLaunchService launchService;
    private final ProfileService profileService;
    private final InstallLookup install;
    private final ProfileListing profiles;

    private SourcesPage sourcesPage;
    private OutputPage outputPage;
    private ProfilePage profilePage;
    private OptionsPage optionsPage;

    private ProcessingJobHandle launchedJob;

    /**
     * @param install  the installation the New Case command looked up (off
     *                 the UI thread); the wizard lists, shows and launches it
     * @param profiles the profiles of {@code install}, listed with it
     */
    public NewCaseWizard(ProcessingLaunchService launchService, ProfileService profileService, InstallLookup install,
            ProfileListing profiles) {
        this.launchService = launchService;
        this.profileService = profileService;
        this.install = install;
        this.profiles = profiles;
        setWindowTitle(Messages.getString("NewCaseWizard.title"));
        setNeedsProgressMonitor(false);
    }

    @Override
    public void addPages() {
        sourcesPage = new SourcesPage();
        outputPage = new OutputPage();
        profilePage = new ProfilePage(profileService, install.profilesDir(), profiles);
        optionsPage = new OptionsPage();
        addPage(sourcesPage);
        addPage(outputPage);
        addPage(profilePage);
        addPage(optionsPage);
        addPage(new SummaryPage(this));
    }

    /** @return the IPED installation processing will run from, or {@code null} when none was found */
    Path installRoot() {
        return install.root();
    }

    /** @return the engine version of {@link #installRoot()}, or {@code null} when unknown */
    String installEngineVersion() {
        return install.engineVersion();
    }

    /** Assembles the frozen request from the page values. */
    NewCaseRequest buildRequest() {
        return new NewCaseRequest(sourcesPage.getSources(), outputPage.getOutputDir(), profilePage.getProfileName(),
                outputPage.getMode(), optionsPage.getTimezone(), optionsPage.getKeywordsFile(),
                optionsPage.getCommonOptions(), AdvancedOptions.none(), Map.of());
    }

    /**
     * @return the processing job started by a successful Finish, or
     *         {@code null} when the wizard was cancelled or closed (nothing was
     *         launched)
     */
    public ProcessingJobHandle getLaunchedJob() {
        return launchedJob;
    }

    @Override
    public boolean performFinish() {
        NewCaseRequest request = buildRequest();
        List<String> errors = BootstrapCommandBuilder.validate(request);
        if (!errors.isEmpty()) {
            MessageDialog.openError(getShell(), Messages.getString("NewCaseWizard.invalid.title"),
                    String.join("\n", errors));
            return false;
        }
        // spawning reads the installation (possibly on a network share): forked, never on the UI thread
        AtomicReference<ProcessingJobHandle> job = new AtomicReference<>();
        try {
            getContainer().run(true, false, monitor -> {
                try {
                    job.set(launchService.launch(request, install.root()));
                } catch (LaunchException e) {
                    throw new InvocationTargetException(e);
                }
            });
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            MessageDialog.openError(getShell(), Messages.getString("NewCaseWizard.error.title"),
                    String.valueOf(cause.getMessage() != null ? cause.getMessage() : cause));
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        launchedJob = job.get();
        return launchedJob != null;
    }
}
