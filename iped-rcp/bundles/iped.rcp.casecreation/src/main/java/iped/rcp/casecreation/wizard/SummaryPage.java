package iped.rcp.casecreation.wizard;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.jface.dialogs.IMessageProvider;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.BootstrapCommandBuilder;
import iped.rcp.core.processing.NewCaseRequest;
import iped.rcp.core.processing.ProcessingLaunchService;

/**
 * Wizard page 5 — read-only review of the resulting command (FR-007 summary
 * step). Shows the validation errors instead, if any remain when the page is
 * displayed, so the investigator sees why Finish would fail.
 *
 * <p>
 * The validation reads the file system (the evidence sources, the output
 * folder and its parents, the keyword list), possibly a network share that
 * does not answer for the length of a network timeout. It runs each time the
 * page is shown, in a runnable forked by the wizard container
 * ({@link NewCaseWizard#validate}), never on the UI thread; the command line
 * appears once it ends.
 *
 * <p>
 * Also names the IPED installation that will process the case (T032): the
 * analysis UI copied into a case finds it through {@code ~/.iped/ipedRoot.txt},
 * so it may be another installation than the one this window came from. It is
 * the installation the New Case command resolved once, off the UI thread, and
 * the one Finish launches; naming it reads nothing from the disk. A warning is
 * shown when its engine version differs from the one this window runs (only
 * possible with the {@code -Diped.install.dir} override: a recorded
 * installation of another version is never used).
 */
class SummaryPage extends WizardPage {

    private final NewCaseWizard wizard;
    private Label installation;
    private Text preview;

    SummaryPage(NewCaseWizard wizard) {
        super("summary");
        this.wizard = wizard;
        setTitle(Messages.getString("NewCaseWizard.summary.title"));
        setDescription(Messages.getString("NewCaseWizard.summary.description"));
    }

    @Override
    public void createControl(Composite parent) {
        Composite c = new Composite(parent, SWT.NONE);
        c.setLayout(new GridLayout(1, false));
        installation = new Label(c, SWT.WRAP);
        installation.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        preview = new Text(c, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.WRAP | SWT.V_SCROLL);
        preview.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        preview.setData(NewCaseWizard.SWTBOT_KEY, NewCaseWizard.SUMMARY_WIDGET_ID);
        setControl(c);
        setPageComplete(true);
    }

    @Override
    public void setVisible(boolean visible) {
        super.setVisible(visible);
        if (visible) {
            showInstallation();
            // the text of an earlier visit would describe the request before the latest edits
            preview.setText("");
            NewCaseRequest request = wizard.buildRequest();
            List<String> errors = wizard.validate(request);
            if (errors.isEmpty()) {
                preview.setText(String.join(" ", BootstrapCommandBuilder.buildArgs(request)));
            } else {
                preview.setText(String.join(System.lineSeparator(), errors));
            }
        }
    }

    /** Names the installation processing runs from; warns when its engine version differs from this UI's. */
    private void showInstallation() {
        Path root = wizard.installRoot();
        // (Object) forces the varargs formatting overload, not getString(bundle, key)
        installation.setText(Messages.getString("NewCaseWizard.summary.install",
                (Object) (root != null ? root.toString() : "?")));
        installation.getParent().layout(true, true);
        String installed = wizard.installEngineVersion();
        String running = ProcessingLaunchService.runningEngineVersion();
        if (installed != null && running != null && !installed.equalsIgnoreCase(running)) {
            setMessage(Messages.getString("NewCaseWizard.summary.versionMismatch", installed, running),
                    IMessageProvider.WARNING);
        } else {
            setMessage(null);
        }
    }
}
