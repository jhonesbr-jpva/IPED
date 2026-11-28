package iped.rcp.casecreation.wizard;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingMode;

/**
 * Wizard page 2 — output folder and processing mode (FR-005/FR-009). The
 * folder can be picked with the native dialog or typed/pasted; it must be an
 * absolute path (processing runs in another working directory, so a relative
 * path would not denote the folder the user sees). Deeper checks (writable,
 * not inside a source, mode/case consistency) run at finish via
 * {@code BootstrapCommandBuilder.validate}.
 */
class OutputPage extends WizardPage {

    private Text outputText;
    private Combo modeCombo;

    OutputPage() {
        super("output");
        setTitle(Messages.getString("NewCaseWizard.output.title"));
        setDescription(Messages.getString("NewCaseWizard.output.description"));
    }

    @Override
    public void createControl(Composite parent) {
        Composite c = new Composite(parent, SWT.NONE);
        c.setLayout(new GridLayout(3, false));

        new Label(c, SWT.NONE).setText(Messages.getString("NewCaseWizard.output.label"));
        outputText = new Text(c, SWT.BORDER | SWT.SINGLE);
        outputText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        outputText.setData(NewCaseWizard.SWTBOT_KEY, NewCaseWizard.OUTPUT_PATH_WIDGET_ID);
        outputText.addModifyListener(e -> validate());

        Button browse = new Button(c, SWT.PUSH);
        browse.setText(Messages.getString("NewCaseWizard.output.browse"));
        browse.addListener(SWT.Selection, e -> {
            DirectoryDialog dialog = new DirectoryDialog(getShell(), SWT.OPEN);
            String dir = dialog.open();
            if (dir != null) {
                outputText.setText(dir);
            }
        });

        new Label(c, SWT.NONE).setText(Messages.getString("NewCaseWizard.output.mode"));
        modeCombo = new Combo(c, SWT.READ_ONLY);
        modeCombo.setItems(Messages.getString("NewCaseWizard.output.mode.new"),
                Messages.getString("NewCaseWizard.output.mode.append"),
                Messages.getString("NewCaseWizard.output.mode.continue"),
                Messages.getString("NewCaseWizard.output.mode.restart"));
        modeCombo.select(0);
        modeCombo.setData(NewCaseWizard.SWTBOT_KEY, NewCaseWizard.OUTPUT_MODE_WIDGET_ID);
        GridData modeData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        modeData.horizontalSpan = 2;
        modeCombo.setLayoutData(modeData);

        setControl(c);
        validate();
    }

    private void validate() {
        String text = outputText.getText().trim();
        String error = null;
        if (!text.isEmpty()) {
            try {
                if (!Path.of(text).isAbsolute()) {
                    error = Messages.getString("NewCaseWizard.output.notAbsolute", (Object) text);
                }
            } catch (InvalidPathException e) {
                error = Messages.getString("NewCaseWizard.sources.invalid", (Object) text);
            }
        }
        setErrorMessage(error);
        setPageComplete(!text.isEmpty() && error == null);
    }

    Path getOutputDir() {
        String text = outputText.getText().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Path.of(text);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    ProcessingMode getMode() {
        return switch (modeCombo.getSelectionIndex()) {
            case 1 -> ProcessingMode.APPEND;
            case 2 -> ProcessingMode.CONTINUE;
            case 3 -> ProcessingMode.RESTART;
            default -> ProcessingMode.NEW;
        };
    }
}
