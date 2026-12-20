package iped.rcp.views.bfac;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.eclipse.swt.widgets.Text;

import iped.rcp.views.SearchBarPart;

/**
 * The progress page of the BFAC dialog (task T114, inventory EX-05): the port
 * of the legacy {@code iped.bfac.ui.UploadProgressPanel} to SWT. The percent
 * bar (with the percent beside it: an SWT bar has no text), the time elapsed,
 * updated every second while the submission runs, the bytes uploaded of the
 * bytes to upload, the log with a timestamp before each line (an empty
 * message is a blank line) and "Cancel" and "Close". UI thread.
 */
final class BfacProgressPage {

    /** SWTBot ids of the widgets of the page. */
    static final String PROGRESS_WIDGET_ID = "iped.rcp.views.bfac.progress";
    static final String PERCENT_WIDGET_ID = "iped.rcp.views.bfac.percent";
    static final String ELAPSED_WIDGET_ID = "iped.rcp.views.bfac.elapsed";
    static final String BYTES_WIDGET_ID = "iped.rcp.views.bfac.bytes";
    static final String LOG_WIDGET_ID = "iped.rcp.views.bfac.log";
    static final String CANCEL_WIDGET_ID = "iped.rcp.views.bfac.cancel";
    static final String CLOSE_WIDGET_ID = "iped.rcp.views.bfac.close";

    /** The timestamp of a log line (legacy {@code LOG_TIMESTAMP}). */
    private static final DateTimeFormatter LOG_TIMESTAMP = DateTimeFormatter.ISO_OFFSET_DATE_TIME
            .withZone(ZoneId.systemDefault());

    private static final int TICK_MILLIS = 1000;

    /** What the page tells the dialog (UI thread). */
    interface Listener {
        void onCancel();

        void onClose();
    }

    private final Composite control;
    private final ProgressBar progressBar;
    private final Label percentLabel;
    private final Label elapsedLabel;
    private final Label bytesLabel;
    private final Text logArea;
    private final Button cancelButton;
    private final Button closeButton;
    private final Runnable tick = this::onTick;
    private boolean tracking;
    private Instant operationStart;

    BfacProgressPage(Composite parent, Listener listener) {
        control = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 20;
        layout.marginHeight = 20;
        layout.verticalSpacing = 8;
        control.setLayout(layout);

        Label title = new Label(control, SWT.CENTER);
        title.setText(BfacDialog.text("BfacDialog.UploadProgress"));
        BfacDialog.useDerivedFont(title, 4, SWT.BOLD);
        title.setLayoutData(new GridData(SWT.CENTER, SWT.CENTER, true, false));

        Composite bar = new Composite(control, SWT.NONE);
        bar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout barLayout = new GridLayout(2, false);
        barLayout.marginWidth = 0;
        barLayout.marginHeight = 0;
        bar.setLayout(barLayout);
        progressBar = new ProgressBar(bar, SWT.HORIZONTAL | SWT.SMOOTH);
        progressBar.setMinimum(0);
        progressBar.setMaximum(100);
        progressBar.setData(SearchBarPart.SWTBOT_KEY, PROGRESS_WIDGET_ID);
        progressBar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        percentLabel = new Label(bar, SWT.RIGHT);
        percentLabel.setData(SearchBarPart.SWTBOT_KEY, PERCENT_WIDGET_ID);
        GridData percentData = new GridData(SWT.END, SWT.CENTER, false, false);
        percentData.widthHint = BfacDialog.columnsWidth(percentLabel, 5);
        percentLabel.setLayoutData(percentData);

        Composite status = new Composite(control, SWT.NONE);
        status.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout statusLayout = new GridLayout(2, true);
        statusLayout.marginWidth = 0;
        statusLayout.marginHeight = 0;
        status.setLayout(statusLayout);
        elapsedLabel = new Label(status, SWT.LEFT);
        elapsedLabel.setData(SearchBarPart.SWTBOT_KEY, ELAPSED_WIDGET_ID);
        elapsedLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        bytesLabel = new Label(status, SWT.RIGHT);
        bytesLabel.setData(SearchBarPart.SWTBOT_KEY, BYTES_WIDGET_ID);
        bytesLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        Group logGroup = new Group(control, SWT.NONE);
        logGroup.setText(BfacDialog.text("BfacDialog.Log"));
        logGroup.setLayout(new GridLayout(1, false));
        logGroup.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        logArea = new Text(logGroup, SWT.MULTI | SWT.READ_ONLY | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
        logArea.setFont(JFaceResources.getTextFont());
        logArea.setData(SearchBarPart.SWTBOT_KEY, LOG_WIDGET_ID);
        GridData logData = new GridData(SWT.FILL, SWT.FILL, true, true);
        logData.heightHint = 12 * logArea.getLineHeight();
        logArea.setLayoutData(logData);

        Composite buttons = new Composite(control, SWT.NONE);
        buttons.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
        GridLayout buttonsLayout = new GridLayout(2, true);
        buttonsLayout.marginWidth = 0;
        buttonsLayout.marginHeight = 0;
        buttons.setLayout(buttonsLayout);
        cancelButton = new Button(buttons, SWT.PUSH);
        cancelButton.setText(BfacDialog.text("BfacDialog.Cancel"));
        cancelButton.setData(SearchBarPart.SWTBOT_KEY, CANCEL_WIDGET_ID);
        cancelButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        cancelButton.addListener(SWT.Selection, event -> listener.onCancel());
        closeButton = new Button(buttons, SWT.PUSH);
        closeButton.setText(BfacDialog.text("BfacDialog.Close"));
        closeButton.setData(SearchBarPart.SWTBOT_KEY, CLOSE_WIDGET_ID);
        closeButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        closeButton.addListener(SWT.Selection, event -> listener.onClose());

        control.addListener(SWT.Dispose, event -> stopTimer());
        reset();
    }

    Control control() {
        return control;
    }

    /** The legacy {@code reset}: no log, 0%, the elapsed time and the bytes cleared, "Cancel" only. */
    void reset() {
        stopTracking();
        operationStart = null;
        logArea.setText(""); //$NON-NLS-1$
        setProgress(0);
        elapsedLabel.setText(BfacDialog.text("BfacDialog.ElapsedTime", "00:00:00")); //$NON-NLS-1$
        bytesLabel.setText(BfacDialog.text("BfacDialog.UploadBytesUnknown"));
        setCancelEnabled(true);
        setCloseEnabled(false);
    }

    /** Starts counting the time elapsed, shown every second. */
    void startTracking() {
        stopTracking();
        operationStart = Instant.now();
        updateElapsedLabel();
        tracking = true;
        control.getDisplay().timerExec(TICK_MILLIS, tick);
    }

    /** Stops counting; the label keeps the time of the end. */
    void stopTracking() {
        stopTimer();
        if (operationStart != null) {
            updateElapsedLabel();
        }
    }

    /** Appends the lines to the log, each after its timestamp (legacy {@code appendLog}). */
    void appendLog(List<String> messages) {
        if (messages.isEmpty() || logArea.isDisposed()) {
            return;
        }
        StringBuilder text = new StringBuilder();
        for (String message : messages) {
            if (message == null || message.isEmpty()) {
                text.append('\n');
            } else {
                text.append(LOG_TIMESTAMP.format(Instant.now())).append(' ').append(message).append('\n');
            }
        }
        logArea.append(text.toString());
    }

    void appendLog(String message) {
        appendLog(List.of(message == null ? "" : message)); //$NON-NLS-1$
    }

    /** The log as shown (for the tests). */
    String logText() {
        return logArea.getText();
    }

    void setProgress(int percent) {
        int value = Math.max(0, Math.min(percent, 100));
        progressBar.setSelection(value);
        percentLabel.setText(value + "%"); //$NON-NLS-1$
    }

    void setUploadBytes(long uploaded, long total) {
        bytesLabel.setText(BfacDialog.text("BfacDialog.UploadBytes", formatBytes(uploaded), formatBytes(total)));
    }

    void setCancelEnabled(boolean enabled) {
        cancelButton.setEnabled(enabled);
    }

    void setCloseEnabled(boolean enabled) {
        closeButton.setEnabled(enabled);
    }

    private void onTick() {
        if (!tracking || control.isDisposed()) {
            return;
        }
        updateElapsedLabel();
        control.getDisplay().timerExec(TICK_MILLIS, tick);
    }

    private void stopTimer() {
        if (tracking && !control.isDisposed()) {
            control.getDisplay().timerExec(-1, tick);
        }
        tracking = false;
    }

    private void updateElapsedLabel() {
        if (operationStart == null) {
            elapsedLabel.setText(BfacDialog.text("BfacDialog.ElapsedTime", "00:00:00")); //$NON-NLS-1$
            return;
        }
        long seconds = Duration.between(operationStart, Instant.now()).getSeconds();
        elapsedLabel.setText(BfacDialog.text("BfacDialog.ElapsedTime",
                String.format("%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60))); //$NON-NLS-1$
    }

    /** The legacy {@code formatBytes} of the panel. */
    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B"; //$NON-NLS-1$
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0); //$NON-NLS-1$
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format("%.1f MB", bytes / (1024.0 * 1024)); //$NON-NLS-1$
        }
        return String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024)); //$NON-NLS-1$
    }
}
