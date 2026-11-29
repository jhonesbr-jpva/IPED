package iped.rcp.casecreation.wizard;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jface.dialogs.IMessageProvider;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.DataSourceEntry;
import iped.rcp.core.processing.SourcePathCheck;

/**
 * Wizard page 1 — evidence sources (FR-004). Sources are added via native
 * file/folder dialogs or by typing (or pasting) a path into the path field and
 * pressing Add or Enter. Typed paths are checked when added with the rules of
 * the finish validation (absolute, existing, readable, not yet listed —
 * FR-008), so an invalid entry never reaches the list; at least one source is
 * required to advance, and a typed path that was not added yet blocks
 * advancing so it is never silently dropped.
 *
 * <p>
 * The existence and readability part of that check runs off the UI thread
 * ({@link SourcePathCheck}): on a share that does not answer, it blocks for
 * tens of seconds. Add waits at most {@value #CHECK_BUDGET_MILLIS} ms on the UI
 * thread for the answer, which is enough for local and responsive disks. A
 * slower check leaves the page responsive: it says the path is being checked,
 * keeps Add disabled and blocks advancing, and applies the answer when it
 * arrives, or reports after {@value #CHECK_TIMEOUT_MILLIS} ms that the file
 * system gave none. Editing the path abandons the pending check, and its late
 * answer is ignored.
 */
class SourcesPage extends WizardPage {

    /** Longest Add waits on the UI thread for the check of a typed path. */
    static final long CHECK_BUDGET_MILLIS = 200;

    /** A typed path whose file system has not answered by then is reported as unverifiable. */
    static final long CHECK_TIMEOUT_MILLIS = 60_000;

    private final List<Path> sources = new ArrayList<>();
    private org.eclipse.swt.widgets.List listWidget;
    private Text pathText;
    private Button addPath;

    /** The typed path whose check still waits for the file system, or {@code null}. UI thread only. */
    private PendingCheck pendingCheck;

    SourcesPage() {
        super("sources");
        setTitle(Messages.getString("NewCaseWizard.sources.title"));
        setDescription(Messages.getString("NewCaseWizard.sources.description"));
    }

    @Override
    public void createControl(Composite parent) {
        Composite c = new Composite(parent, SWT.NONE);
        c.setLayout(new GridLayout(1, false));

        listWidget = new org.eclipse.swt.widgets.List(c, SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL | SWT.MULTI);
        listWidget.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        listWidget.setData(NewCaseWizard.SWTBOT_KEY, NewCaseWizard.SOURCE_LIST_WIDGET_ID);

        createPathRow(c);

        Composite buttons = new Composite(c, SWT.NONE);
        buttons.setLayout(new GridLayout(3, true));
        buttons.setLayoutData(new GridData(SWT.FILL, SWT.BOTTOM, true, false));

        Button addFile = new Button(buttons, SWT.PUSH);
        addFile.setText(Messages.getString("NewCaseWizard.sources.addFile"));
        addFile.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        addFile.addListener(SWT.Selection, e -> {
            FileDialog dialog = new FileDialog(getShell(), SWT.OPEN | SWT.MULTI);
            if (dialog.open() != null) {
                String dir = dialog.getFilterPath();
                for (String name : dialog.getFileNames()) {
                    addSource(Path.of(dir, name));
                }
                refresh();
            }
        });

        Button addFolder = new Button(buttons, SWT.PUSH);
        addFolder.setText(Messages.getString("NewCaseWizard.sources.addFolder"));
        addFolder.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        addFolder.addListener(SWT.Selection, e -> {
            DirectoryDialog dialog = new DirectoryDialog(getShell(), SWT.OPEN);
            String dir = dialog.open();
            if (dir != null) {
                addSource(Path.of(dir));
                refresh();
            }
        });

        Button remove = new Button(buttons, SWT.PUSH);
        remove.setText(Messages.getString("NewCaseWizard.sources.remove"));
        remove.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        remove.addListener(SWT.Selection, e -> {
            int[] selected = listWidget.getSelectionIndices();
            Arrays.sort(selected);
            for (int i = selected.length - 1; i >= 0; i--) {
                sources.remove(selected[i]);
            }
            refresh();
        });

        setControl(c);
        setPageComplete(false);
    }

    /** "Path: [typed or pasted path] [Add]" row. */
    private void createPathRow(Composite parent) {
        Composite row = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(3, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        row.setLayout(layout);
        row.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        new Label(row, SWT.NONE).setText(Messages.getString("NewCaseWizard.sources.path"));

        pathText = new Text(row, SWT.BORDER | SWT.SINGLE);
        pathText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        pathText.setMessage(Messages.getString("NewCaseWizard.sources.pathHint"));
        pathText.setToolTipText(Messages.getString("NewCaseWizard.sources.pathHint"));
        pathText.setData(NewCaseWizard.SWTBOT_KEY, NewCaseWizard.SOURCE_PATH_WIDGET_ID);
        pathText.addModifyListener(e -> {
            pendingCheck = null; // editing the path abandons a check still waiting for the file system
            addPath.setEnabled(!pathText.getText().isBlank());
            setErrorMessage(null);
            updatePageState();
        });
        // Enter adds the typed path instead of triggering the dialog's default
        // button (Next/Finish), which would otherwise leave the text behind
        pathText.addListener(SWT.Traverse, e -> {
            if (e.detail == SWT.TRAVERSE_RETURN && !pathText.getText().isBlank()) {
                e.doit = false;
                addTypedPath();
            }
        });

        addPath = new Button(row, SWT.PUSH);
        addPath.setText(Messages.getString("NewCaseWizard.sources.add"));
        addPath.setEnabled(false);
        addPath.setData(NewCaseWizard.SWTBOT_KEY, NewCaseWizard.SOURCE_ADD_WIDGET_ID);
        addPath.addListener(SWT.Selection, e -> addTypedPath());
    }

    /**
     * Validates the typed path and, when valid, adds it to the list (FR-008).
     * The file-system part of the check runs off the UI thread (see the class
     * comment).
     */
    private void addTypedPath() {
        if (pendingCheck != null) {
            return; // this path is being checked already (Add is disabled meanwhile)
        }
        String text = unquote(pathText.getText().trim());
        if (text.isEmpty()) {
            return;
        }
        Path path;
        try {
            path = Path.of(text);
        } catch (InvalidPathException e) {
            setErrorMessage(Messages.getString("NewCaseWizard.sources.invalid", (Object) text));
            return;
        }
        if (!path.isAbsolute()) {
            setErrorMessage(Messages.getString("NewCaseWizard.sources.notAbsolute", (Object) text));
            return;
        }
        CompletableFuture<SourcePathCheck.Result> check = SourcePathCheck.start(path, CHECK_TIMEOUT_MILLIS);
        SourcePathCheck.Result answer = awaitBriefly(check);
        if (answer != null) {
            applyCheck(text, path, answer);
            return;
        }
        // a file system that does not answer yet (e.g. an offline share): keep the page responsive
        PendingCheck pending = new PendingCheck(text);
        pendingCheck = pending;
        addPath.setEnabled(false);
        updatePageState();
        Display display = pathText.getDisplay();
        check.whenComplete((result, failure) -> runOnPage(display, () -> {
            if (pendingCheck != pending) {
                return; // abandoned: the path was edited meanwhile
            }
            pendingCheck = null;
            addPath.setEnabled(!pathText.getText().isBlank());
            applyCheck(text, path, result != null ? result : SourcePathCheck.Result.NO_ANSWER);
        }));
    }

    /** @return the answer of {@code check} when it arrives within {@link #CHECK_BUDGET_MILLIS}, else {@code null} */
    private static SourcePathCheck.Result awaitBriefly(CompletableFuture<SourcePathCheck.Result> check) {
        try {
            return check.get(CHECK_BUDGET_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return null;
        } catch (ExecutionException e) {
            return SourcePathCheck.Result.NO_ANSWER; // not expected: the check never completes exceptionally
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Adds the checked path to the list, or shows why it cannot be added. */
    private void applyCheck(String text, Path path, SourcePathCheck.Result result) {
        String error = switch (result) {
            case AVAILABLE -> addSource(path) ? null
                    : Messages.getString("NewCaseWizard.sources.duplicate", (Object) text);
            case NOT_FOUND -> Messages.getString("NewCaseWizard.sources.notFound", (Object) text);
            case NOT_READABLE -> Messages.getString("NewCaseWizard.sources.notReadable", (Object) text);
            case NO_ANSWER -> Messages.getString("NewCaseWizard.sources.noAnswer", (Object) text);
        };
        if (error != null) {
            setErrorMessage(error);
            updatePageState();
            return;
        }
        pathText.setText("");
        refresh();
    }

    /** Runs {@code update} on the UI thread, unless the wizard was closed meanwhile. */
    private void runOnPage(Display display, Runnable update) {
        if (display.isDisposed()) {
            return;
        }
        try {
            display.asyncExec(() -> {
                if (!pathText.isDisposed()) {
                    update.run();
                }
            });
        } catch (SWTException e) {
            // the display was disposed meanwhile: there is no page left to update
        }
    }

    /** Strips the quotes of a pasted "Copy as path" value. */
    private static String unquote(String text) {
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            return text.substring(1, text.length() - 1).trim();
        }
        return text;
    }

    /** @return false (and keeps the list as is) when the source is already listed. */
    private boolean addSource(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        for (Path existing : sources) {
            if (existing.toAbsolutePath().normalize().equals(normalized)) {
                return false;
            }
        }
        sources.add(normalized);
        return true;
    }

    private void refresh() {
        listWidget.removeAll();
        for (Path p : sources) {
            listWidget.add(p.toString());
        }
        updatePageState();
    }

    private void updatePageState() {
        boolean pendingPath = pathText != null && !pathText.getText().isBlank();
        if (pendingCheck != null) {
            // (Object) forces the varargs formatting overload, not getString(bundle, key)
            setMessage(Messages.getString("NewCaseWizard.sources.checking", (Object) pendingCheck.text()),
                    IMessageProvider.INFORMATION);
        } else if (pendingPath) {
            setMessage(Messages.getString("NewCaseWizard.sources.pendingPath"), IMessageProvider.INFORMATION);
        } else {
            setMessage(null);
        }
        // a path being checked is still in the field, so it blocks advancing too
        setPageComplete(!sources.isEmpty() && !pendingPath);
    }

    /** @return the sources as model entries (path only; name/password are future UI). */
    List<DataSourceEntry> getSources() {
        List<DataSourceEntry> result = new ArrayList<>();
        for (Path p : sources) {
            result.add(DataSourceEntry.of(p));
        }
        return result;
    }

    /** A typed path whose check still waits for the file system; compared by identity. */
    private static final class PendingCheck {

        private final String text;

        PendingCheck(String text) {
            this.text = text;
        }

        String text() {
            return text;
        }
    }
}
