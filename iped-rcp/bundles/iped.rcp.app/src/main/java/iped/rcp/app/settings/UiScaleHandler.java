package iped.rcp.app.settings;

import java.io.IOException;
import java.nio.file.Path;

import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.jface.dialogs.IInputValidator;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;

/**
 * "UI Scale..." menu handler (task T045, FR-019): parity of the legacy
 * {@code MenuListener} dialog over the same {@code ~/.iped/UiScale.txt}
 * setting, read at the next start by {@link iped.rcp.app.startup.EarlyStartup}
 * (SWT autoscale). Since task T124 the file goes through
 * {@link UiScaleSettings}, the port of the legacy Swing {@code UiScale}
 * reader/writer: same file, key and format, so the setting stays shared with
 * the legacy UI and the processing JVM.
 */
public class UiScaleHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(UiScaleHandler.class);

    @Execute
    public void execute() {
        Display display = Display.getDefault();
        Shell shell = display.getActiveShell();
        Path file = UiScaleSettings.defaultFile();
        UiScaleSettings.Reading reading = UiScaleSettings.read(file);
        if (reading.problem() != null) {
            LOGGER.warn("UI scale setting not readable, the dialog shows {}", UiScaleSettings.AUTO,
                    reading.problem());
        }
        // same text/placeholder contract as the legacy dialog (i18n key reused)
        String message = Messages.getString("MenuListener.UiScaleDialog").replace("{}", UiScaleSettings.AUTO);

        IInputValidator validator = value -> UiScaleSettings.isValid(value) ? null : message;
        InputDialog dialog = new InputDialog(shell, Messages.getString("RcpMenu.UiScale"), message, reading.value(),
                validator);
        if (dialog.open() == Window.OK) {
            try {
                UiScaleSettings.write(file, UiScaleSettings.normalize(dialog.getValue()));
            } catch (IOException e) {
                // the legacy dialog only printed the failure: keep the dialog silent, log it
                LOGGER.error("Could not save the UI scale setting to {}", file, e);
            }
        }
    }
}
