package iped.rcp.views.export;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.rcp.api.ItemId;
import iped.rcp.core.export.ExportItemSets;
import iped.rcp.core.export.ExportProgress;
import iped.rcp.core.export.FileTreeExporter;
import iped.rcp.core.export.IndexedTermsExporter;
import iped.rcp.core.export.ItemFileExporter;
import iped.rcp.core.export.ItemZipExporter;
import iped.rcp.core.export.PropertiesCsvExporter;
import iped.rcp.core.export.PropertySelection;
import iped.rcp.core.export.TriageMode;
import iped.rcp.core.i18n.ErrorSummary;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SourceLoan;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.views.common.ProgressPopup;

/**
 * The exports of the context menus of the results views and of the evidence
 * tree (tasks T022 and T152, FR-015, parity inventory EX-01, EX-02 and
 * EX-07..EX-10), ports of the legacy {@code MenuListener} actions over the
 * toolkit-free exporters of {@code iped.rcp.core.export}, which write the
 * legacy output:
 * <ul>
 * <li>"Export items ▸ Highlighted items" and "Checked items": the files, into a
 * folder ({@link ItemFileExporter}, legacy {@code CopyFiles});</li>
 * <li>"Checked items to ZIP": the files, into a ZIP, with its MD5 at the end
 * ({@link ItemZipExporter}, legacy {@code ExportFilesToZip});</li>
 * <li>"Export file tree", "Export checked file tree" and "... to ZIP": the
 * items under a base keeping the folders ({@link FileTreeExporter}, legacy
 * {@code ExportFileTree}): the whole case from the results views, the selected
 * node from the evidence tree;</li>
 * <li>the properties of the highlighted and of the checked items, to CSV, with
 * the properties chosen in the legacy dialog ({@link ExportPropertiesDialog},
 * {@link PropertiesCsvExporter}, legacy {@code CopyProperties});</li>
 * <li>"Export indexed words" ({@link IndexedTermsExporter}, legacy
 * {@code ExportIndexedTerms}).</li>
 * </ul>
 * The target is asked with the native dialogs of the system, in the folder
 * the legacy chooser opens (the case folder, or {@code ExportToZIP.DefaultPath}
 * when it exists); the export runs in a Job with the legacy progress window
 * ({@link ProgressPopup}: the note counts the items, the cancel button stops
 * the export where the legacy one stops), and ends with the legacy messages:
 * the error of {@code ExportFileTree.showErrorMessage} and the MD5 of a ZIP
 * ({@link ExportHashDialog}).
 *
 * <p>
 * In the triage mode of the legacy UI ({@link TriageMode}, task T191,
 * inventory WS-10), read when the export starts, the ZIP of the checked items
 * and the ZIP of a file tree export get the suffix {@code _MD5_<hash>} in
 * their name once written, in the Job, before the MD5 window, which shows the
 * path of before the rename, as the legacy one does (the legacy renames in the
 * {@code done} of each worker, then shows its {@code HashDialog}). A ZIP
 * export that ends without MD5 (a failure, a cancel: DV-63) keeps its name.
 *
 * <p>
 * Near-live reload (task T196, inventory EX-11, FR-029): the Job borrows the
 * source the session reads when the export starts
 * ({@link ICaseSessionManager#borrowSource}) and reads it from the start to the
 * end, the items to export included; the exports of trees and of properties go
 * by lucene ids, which hold only for that source. A source on loan stays open
 * while near-live reloads replace it, and closes when the export returns the
 * loan, so an export across two reloads ends with the output of an export
 * without reloads. The reloads are not held back. Closing or switching the case
 * still ends the export.
 *
 * <p>
 * Test hook: {@code -Diped.rcp.export.dir} bypasses the native dialogs (native
 * dialogs cannot be driven by SWTBot - T014): a folder dialog gives that
 * folder, a file dialog a file of a fixed name in it ({@link #CSV_HOOK_NAME},
 * {@link #WORDS_HOOK_NAME}, {@code ExportToZIP.DefaultName} for a ZIP).
 */
public final class ExportActions {

    /** Test hook honored instead of the native dialogs. */
    public static final String EXPORT_DIR_PROP = "iped.rcp.export.dir";

    /** Name of the CSV file of the test hook. */
    public static final String CSV_HOOK_NAME = "properties.csv";

    /** Name of the indexed words file of the test hook. */
    public static final String WORDS_HOOK_NAME = "indexed-words.txt";

    private static final String CSV = ".csv"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(ExportActions.class);

    private ExportActions() {
    }

    /** The end of an export: the error to show, or the MD5 of a ZIP with the path the legacy dialog shows. */
    private record Outcome(IOException failure, String md5, String md5Path) {

        static final Outcome NONE = new Outcome(null, null, null);
    }

    /**
     * Copies {@code items} into a folder: "Export items ▸ Highlighted items"
     * (legacy {@code MenuListener.java:241-253}), and the save offered when an
     * item cannot be opened (legacy {@code CopyFiles.saveFile}).
     */
    public static void exportSelectedItems(Shell shell, List<ItemId> items, ICaseSessionManager sessions) {
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        if (snapshot == null) {
            return;
        }
        File dir = chooseDirectory(shell, snapshot.source());
        if (dir != null) {
            List<ItemId> highlighted = List.copyOf(items);
            runFiles(shell, sessions, snapshot, source -> highlighted, dir);
        }
    }

    /**
     * "Export items ▸ Checked items" (legacy {@code MenuListener.java:299-314}).
     * The checked items are gathered in the export job, not on the UI thread
     * as the legacy does: the pass goes over every id of the case.
     */
    public static void exportChecked(Shell shell, ICaseSessionManager sessions) {
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        if (snapshot == null) {
            return;
        }
        File dir = chooseDirectory(shell, snapshot.source());
        if (dir != null) {
            runFiles(shell, sessions, snapshot, ExportItemSets::checkedByIdOrder, dir);
        }
    }

    /**
     * "Export items ▸ Checked items to ZIP" (legacy {@code MenuListener.java:316-331}),
     * with the checked items gathered in the export job.
     */
    public static void exportCheckedToZip(Shell shell, ICaseSessionManager sessions) {
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        if (snapshot == null) {
            return;
        }
        File file = chooseZipFile(shell, snapshot.source(), false);
        if (file == null) {
            return;
        }
        boolean hashSuffix = TriageMode.isOn();
        run(shell, sessions, snapshot, notes("ExportFilesToZip.Copying", "ExportFilesToZip.from"), (source, progress) -> { //$NON-NLS-1$ //$NON-NLS-2$
            List<ItemId> items = ExportItemSets.checkedByIdOrder(source);
            ItemZipExporter.Result result = ItemZipExporter.export(source, items, file, progress);
            if (hashSuffix && result.md5() != null) {
                // legacy ExportFilesToZip.done: the triage suffix, then the MD5 window (T191)
                TriageMode.appendHashSuffix(result.file(), result.md5());
            }
            // the legacy ExportFilesToZip shows the MD5 without the path
            return new Outcome(result.failure(), result.md5(), ""); //$NON-NLS-1$
        });
    }

    /**
     * "Export file tree", "Export checked file tree" and "Export checked file
     * tree to ZIP" (legacy {@code ExportFileTree.saveFile}): the items under
     * {@code base}, or the whole case for {@code null} (the menu of the
     * results views, and the button of the search bar in the triage mode,
     * task T191).
     */
    public static void exportTree(Shell shell, ICaseSessionManager sessions, IItemId base, boolean onlyChecked,
            boolean toZip) {
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        if (snapshot == null) {
            return;
        }
        File chosen = toZip ? chooseZipFile(shell, snapshot.source(), true) : chooseDirectory(shell, snapshot.source());
        if (chosen == null) {
            return;
        }
        File target = toZip ? ItemZipExporter.withZipExtension(chosen) : chosen;
        boolean hashSuffix = toZip && TriageMode.isOn();
        LOGGER.info("Exporting files to {}", target.getAbsolutePath()); //$NON-NLS-1$
        run(shell, sessions, snapshot, notes("ExportFileTree.Copied", "ExportFileTree.from"), (source, progress) -> { //$NON-NLS-1$ //$NON-NLS-2$
            int baseDocId = base == null ? FileTreeExporter.ROOT : source.getLuceneId(base);
            FileTreeExporter.Result result = FileTreeExporter.export(source, baseDocId, onlyChecked, toZip, target,
                    progress);
            if (hashSuffix && result.md5() != null) {
                // legacy ExportFileTree.done: the triage suffix, then the MD5
                // window with the path of before the rename (T191)
                TriageMode.appendHashSuffix(target, result.md5());
            }
            return new Outcome(result.failure(), result.md5(), target.getAbsolutePath());
        });
    }

    /**
     * "Export highlighted items properties" (legacy
     * {@code MenuListener.java:255-275}): the chosen properties of
     * {@code items}, in their order, to CSV.
     *
     * @param visibleFields the fields of the visible columns of the results
     *                      table, which "Select visible columns" of the dialog
     *                      checks
     */
    public static void exportHighlightedProperties(Shell shell, List<ItemId> items,
            Supplier<List<String>> visibleFields, ICaseSessionManager sessions) {
        List<ItemId> highlighted = List.copyOf(items);
        exportProperties(shell, sessions, visibleFields,
                source -> ExportItemSets.luceneIds(source, highlighted));
    }

    /** "Export checked items properties" (legacy {@code MenuListener.java:277-298}). */
    public static void exportCheckedProperties(Shell shell, Supplier<List<String>> visibleFields,
            ICaseSessionManager sessions) {
        exportProperties(shell, sessions, visibleFields, ExportItemSets::checkedLuceneIds);
    }

    /** "Export indexed words" (legacy {@code ExportIndexedTerms.export}). */
    public static void exportIndexedWords(Shell shell, ICaseSessionManager sessions) {
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        if (snapshot == null) {
            return;
        }
        File file = chooseFile(shell, snapshot.source(), WORDS_HOOK_NAME, null, null);
        if (file == null) {
            return;
        }
        String exported = legacy("ExportIndexedTerms.Exported"); //$NON-NLS-1$
        String ofWords = legacy("ExportIndexedTerms.ofWords"); //$NON-NLS-1$
        run(shell, sessions, snapshot, (done, total) -> exported + done + ofWords, (source, progress) -> {
            long words = IndexedTermsExporter.export(source.getLeafReader(), file, progress);
            LOGGER.info("Exported {} indexed words to {}", words, file); //$NON-NLS-1$
            return Outcome.NONE;
        });
    }

    // ------------------------------------------------------------------

    private static void exportProperties(Shell shell, ICaseSessionManager sessions,
            Supplier<List<String>> visibleFields, Function<IPEDMultiSource, List<Integer>> docIds) {
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        if (snapshot == null) {
            return;
        }
        IPEDMultiSource source = snapshot.source();
        File selectionFile = PropertySelection.file(source);
        Set<String> initial = PropertySelection.load(selectionFile);
        if (initial.isEmpty()) {
            initial = PropertySelection.defaults();
        }
        ExportPropertiesDialog dialog = new ExportPropertiesDialog(shell, FieldGroups.of(source), initial,
                () -> legacyNames(visibleFields.get()));
        if (dialog.open() != Dialog.OK) {
            return;
        }
        TreeSet<String> chosen = dialog.selection();
        try {
            PropertySelection.save(selectionFile, chosen);
        } catch (IOException e) {
            // the legacy dialog prints the error and goes on with the choice
            LOGGER.warn("Could not save the chosen properties to {}", selectionFile, e); //$NON-NLS-1$
        }
        File file = chooseFile(shell, source, CSV_HOOK_NAME, new String[] { "*.csv", "*.*" }, null); //$NON-NLS-1$ //$NON-NLS-2$
        if (file == null) {
            return;
        }
        if (!file.getName().endsWith(CSV)) {
            file = new File(file.getAbsolutePath() + CSV);
        }
        File csv = file;
        List<String> fields = new ArrayList<>(chosen);
        PropertiesCsvExporter.CsvFormat format = PropertiesCsvExporter.CsvFormat.ofCatalog();
        run(shell, sessions, snapshot, notes("CopyProperties.Copying", "CopyProperties.from"), (lent, progress) -> { //$NON-NLS-1$ //$NON-NLS-2$
            try {
                int rows = PropertiesCsvExporter.export(lent, docIds.apply(lent), fields, csv, format, progress);
                LOGGER.info("Exported the properties of {} items to {}", rows, csv); //$NON-NLS-1$
            } catch (IOException e) {
                // the legacy worker ended silently; the error is logged
                LOGGER.error("Error exporting properties to {}", csv, e); //$NON-NLS-1$
            }
            return Outcome.NONE;
        });
    }

    /**
     * Copies the items {@code items} gives for the source of the export,
     * asked in the export job, into {@code dir}.
     */
    private static void runFiles(Shell shell, ICaseSessionManager sessions, SourceSnapshot snapshot,
            Function<IPEDMultiSource, List<ItemId>> items, File dir) {
        run(shell, sessions, snapshot, notes("ExportFiles.Copying", "ExportFiles.of"), (source, progress) -> { //$NON-NLS-1$ //$NON-NLS-2$
            ItemFileExporter.Result result = ItemFileExporter.export(source, items.apply(source), dir, progress);
            LOGGER.info("Exported {} files to {}{}", result.exported(), dir, result.canceled() ? " (canceled)" : ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return new Outcome(result.failure(), null, null);
        });
    }

    /** The note of the legacy progress window: the text, the items done, the text, the total. */
    private interface NoteFormat {
        String note(long done, long total);
    }

    /** An export over the source the export job borrowed for its whole run (task T196). */
    private interface Export {
        Outcome run(IPEDMultiSource source, ExportProgress progress);
    }

    private static NoteFormat notes(String doneKey, String ofKey) {
        String doneText = legacy(doneKey);
        String ofText = legacy(ofKey);
        return (done, total) -> doneText + done + ofText + total;
    }

    /**
     * Runs an export in a Job, with the legacy progress window, and shows its
     * end on the UI thread. The Job borrows the source the session of
     * {@code snapshot} reads when it starts and gives it to {@code export},
     * which reads it to the end; the loan is returned when the export ends,
     * however it ends (task T196). An export whose case was closed or switched
     * before it started does nothing, and a failure after the case was closed
     * or switched is only logged.
     */
    private static void run(Shell shell, ICaseSessionManager sessions, SourceSnapshot snapshot, NoteFormat notes,
            Export export) {
        Display display = shell.getDisplay();
        ProgressPopup popup = new ProgressPopup(display, () -> shell.isDisposed() ? null : shell, ""); //$NON-NLS-1$
        ExportProgress progress = new ExportProgress() {
            @Override
            public boolean isCanceled() {
                return popup.isCanceled();
            }

            @Override
            public void progress(long done, long total) {
                if (total == UNKNOWN_TOTAL) {
                    popup.setIndeterminate();
                } else {
                    popup.setMaximum(total);
                    popup.setProgress(done);
                }
                popup.setNote(notes.note(done, total));
            }
        };
        popup.schedule();
        Job job = Job.create(Messages.getString("ExportItems.Exporting"), (IProgressMonitor monitor) -> { //$NON-NLS-1$
            Outcome outcome;
            try (SourceLoan loan = sessions.borrowSource(snapshot.session())) {
                if (loan == null) {
                    // the case was closed or switched before the export started
                    LOGGER.debug("Export not started: the case was closed or switched"); //$NON-NLS-1$
                    return Status.CANCEL_STATUS;
                }
                outcome = export.run(loan.source(), progress);
            } catch (RuntimeException e) {
                if (sessions.getSession() != snapshot.session()) {
                    // the case was closed or switched under the export
                    LOGGER.debug("Export ended with the case: {}", e.toString()); //$NON-NLS-1$
                    return Status.CANCEL_STATUS;
                }
                LOGGER.error("Export failed", e); //$NON-NLS-1$
                // the dialog shows the summary of the failure, without
                // exception class names, which only the log keeps (T147)
                outcome = new Outcome(new IOException(ErrorSummary.of(e), e), null, null);
            } finally {
                popup.close();
            }
            Outcome end = outcome;
            if (!display.isDisposed()) {
                display.asyncExec(() -> done(shell, end));
            }
            return Status.OK_STATUS;
        });
        job.setUser(false);
        job.schedule();
    }

    /** The end of an export, with the legacy messages. UI thread. */
    private static void done(Shell shell, Outcome outcome) {
        if (shell.isDisposed()) {
            return;
        }
        if (outcome.failure() != null) {
            // legacy ExportFileTree.showErrorMessage, with its fixed title
            MessageDialog.openError(shell, "Error", //$NON-NLS-1$
                    legacy("ExportFileTree.ExportError") + outcome.failure().getMessage()); //$NON-NLS-1$
        } else if (outcome.md5() != null) {
            new ExportHashDialog(shell, outcome.md5(), outcome.md5Path()).open();
        }
    }

    // ------------------------------------------------------------------
    // targets

    /**
     * The folder of the legacy chooser ({@code MenuListener.setupFileChooser}):
     * the case folder, or {@code ExportToZIP.DefaultPath} when it exists.
     */
    private static String startFolder(IPEDMultiSource source) {
        File defaultPath = new File(legacy("ExportToZIP.DefaultPath")); //$NON-NLS-1$
        if (defaultPath.exists()) {
            return defaultPath.getAbsolutePath();
        }
        File moduleDir = source.getAtomicSources().get(0).getModuleDir();
        File caseDir = moduleDir == null ? null : moduleDir.getParentFile();
        return caseDir == null ? null : caseDir.getAbsolutePath();
    }

    private static File hookFolder() {
        String preset = System.getProperty(EXPORT_DIR_PROP);
        return preset == null || preset.isBlank() ? null : new File(preset);
    }

    private static File chooseDirectory(Shell shell, IPEDMultiSource source) {
        File hook = hookFolder();
        if (hook != null) {
            return hook;
        }
        DirectoryDialog dialog = new DirectoryDialog(shell, SWT.SAVE);
        dialog.setText(Messages.getString("ExportItems.ChooseFolder")); //$NON-NLS-1$
        String folder = startFolder(source);
        if (folder != null) {
            dialog.setFilterPath(folder);
        }
        String dir = dialog.open();
        return dir != null ? new File(dir) : null;
    }

    private static File chooseFile(Shell shell, IPEDMultiSource source, String hookName, String[] extensions,
            String fileName) {
        File hook = hookFolder();
        if (hook != null) {
            return new File(hook, hookName);
        }
        FileDialog dialog = new FileDialog(shell, SWT.SAVE);
        String folder = startFolder(source);
        if (folder != null) {
            dialog.setFilterPath(folder);
        }
        if (extensions != null) {
            dialog.setFilterExtensions(extensions);
        }
        if (fileName != null) {
            dialog.setFileName(fileName);
        }
        // the legacy chooser does not ask before replacing a file
        dialog.setOverwrite(false);
        String file = dialog.open();
        return file != null ? new File(file) : null;
    }

    /**
     * The ZIP file, with the legacy default name. With {@code confirm} (the
     * file tree export), an existing file is replaced only after the legacy
     * question: yes replaces it, no asks for another file, cancel gives up.
     */
    private static File chooseZipFile(Shell shell, IPEDMultiSource source, boolean confirm) {
        String defaultName = legacy("ExportToZIP.DefaultName"); //$NON-NLS-1$
        while (true) {
            File file = chooseFile(shell, source, defaultName, null, defaultName);
            if (file == null || !confirm || !file.isFile()) {
                return file;
            }
            MessageDialog question = new MessageDialog(shell, legacy("ExportToZIP.FileAlreadyExistsMessageTitle"), //$NON-NLS-1$
                    null, legacy("ExportToZIP.FileAlreadyExistsMessageText"), MessageDialog.QUESTION, 0, //$NON-NLS-1$
                    IDialogConstants.YES_LABEL, IDialogConstants.NO_LABEL, IDialogConstants.CANCEL_LABEL);
            int answer = question.open();
            if (answer == 0) {
                return file;
            }
            if (answer != 1 || hookFolder() != null) {
                // cancel, the window closed, or the test hook that would give the same file again
                return null;
            }
        }
    }

    /** The legacy names of the fields of the visible columns ("Select visible columns"). */
    private static Set<String> legacyNames(List<String> fields) {
        Set<String> names = new TreeSet<>();
        for (String field : fields) {
            names.add(FieldGroups.legacyName(field));
        }
        return names;
    }

    /** A legacy text, formatted as the legacy {@code Messages.getString} formats every text. */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }
}
