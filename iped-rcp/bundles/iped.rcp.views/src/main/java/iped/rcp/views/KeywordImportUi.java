package iped.rcp.views;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.ErrorSummary;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.KeywordImport;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.common.ProgressPopup;

/**
 * "Import keywords" of the results context menu (task T153, inventory BU-06;
 * legacy {@code MenuListener.java:334-341} and {@code KeywordListImporter}):
 * a dialog asks for the list file and for the two options the legacy file
 * chooser shows below its list (one bookmark for the whole list, one bookmark
 * per keyword; unchecked at first and kept while the program runs, as the
 * legacy chooser is created once). The search of the keywords runs in a Job
 * with the legacy progress window; at its end the keywords with hits go to
 * the search history, the keywords the search refused are listed, and the
 * legacy count of imported keywords is shown.
 *
 * <p>
 * The legacy chooser is a {@code JFileChooser} with the two check boxes put
 * under its file list; the native file dialog of SWT takes no controls of the
 * application, so the RCP dialog has a file field with a button that opens it
 * (divergence DV-55).
 */
final class KeywordImportUi {

    /** SWTBot ids of the dialog. */
    static final String FILE_WIDGET_ID = "iped.rcp.views.keywords.file";
    static final String BROWSE_WIDGET_ID = "iped.rcp.views.keywords.browse";
    static final String LIST_BOOKMARK_WIDGET_ID = "iped.rcp.views.keywords.listBookmark";
    static final String KEYWORD_BOOKMARKS_WIDGET_ID = "iped.rcp.views.keywords.keywordBookmarks";

    private static final Logger LOGGER = LoggerFactory.getLogger(KeywordImportUi.class);

    /** The options of the last import (the legacy chooser keeps its check boxes). UI thread. */
    private static boolean lastListBookmark;
    private static boolean lastKeywordBookmarks;

    /** The folder of the last list chosen. UI thread. */
    private static String lastFolder;

    private KeywordImportUi() {
    }

    /** Asks for the list and imports it. UI thread. */
    static void open(Shell shell, BookmarkService bookmarks, ICaseSessionManager sessions, UISynchronize uiSync) {
        CaseSession session = sessions.getSession();
        if (session == null) {
            return;
        }
        ImportDialog dialog = new ImportDialog(shell, session);
        if (dialog.open() != Dialog.OK) {
            return;
        }
        lastListBookmark = dialog.listBookmark;
        lastKeywordBookmarks = dialog.keywordBookmarks;
        File file = dialog.file;
        List<String> keywords;
        try {
            keywords = KeywordImport.readKeywords(file.toPath());
        } catch (IOException e) {
            LOGGER.error("Could not read the keyword list {}", file, e);
            MessageDialog.openError(shell, title(), readError(file, e));
            return;
        }
        run(shell, bookmarks, uiSync, keywords, file.getName().trim(), dialog.listBookmark, dialog.keywordBookmarks);
    }

    private static void run(Shell shell, BookmarkService bookmarks, UISynchronize uiSync, List<String> keywords,
            String fileName, boolean listBookmark, boolean keywordBookmarks) {
        Display display = shell.getDisplay();
        ProgressPopup progress = new ProgressPopup(display, () -> shell.isDisposed() ? null : shell,
                ProgressPopup.searchingNote());
        String prefix = legacy("KeywordListImporter.BookmarkPrefix"); //$NON-NLS-1$
        progress.schedule();
        Job job = Job.create(title(), (IProgressMonitor monitor) -> {
            try {
                KeywordImport.Outcome outcome = bookmarks.importKeywords(keywords, prefix, fileName, listBookmark,
                        keywordBookmarks, progress);
                uiSync.asyncExec(() -> done(shell, outcome));
                return Status.OK_STATUS;
            } catch (IllegalStateException e) {
                // the case was closed or switched while the keywords ran (a
                // SessionClosedException), or there was no case
                LOGGER.debug("Keyword import cancelled: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } finally {
                progress.close();
            }
        });
        job.setUser(false);
        job.schedule();
    }

    /** The end of an import (legacy {@code KeywordListImporter.done}). UI thread. */
    private static void done(Shell shell, KeywordImport.Outcome outcome) {
        SearchHistory.addAll(outcome.withHits());
        if (shell.isDisposed()) {
            return;
        }
        if (!outcome.errors().isEmpty()) {
            StringBuilder terms = new StringBuilder();
            for (String error : outcome.errors()) {
                terms.append('\n').append(error);
            }
            MessageDialog.openInformation(shell, title(), legacy("KeywordListImporter.SyntaxError") + terms); //$NON-NLS-1$
        }
        MessageDialog.openInformation(shell, title(),
                legacy("KeywordListImporter.Msg.1") + outcome.withHits().size() //$NON-NLS-1$
                        + legacy("KeywordListImporter.Msg.2") + outcome.keywords().size()); //$NON-NLS-1$
    }

    private static String title() {
        return legacy("MenuClass.ImportKeywords"); //$NON-NLS-1$
    }

    /**
     * The message of a list that cannot be read (T147, Principle III): the
     * catalog text with the path, and the summary of the failure in the UI
     * language, without exception class names, which only the log keeps (the
     * legacy importer only printed the stack trace and imported nothing).
     */
    static String readError(File file, IOException error) {
        // the cast picks the formatting overload, not the (bundle, key) one
        String text = Messages.getString("KeywordImport.error.unreadableList", (Object) file.getAbsolutePath()); //$NON-NLS-1$
        String summary = ErrorSummary.of(error, text);
        if (summary.isEmpty() || text.contains(summary)) {
            return text;
        }
        return Messages.getString("OpenCase.error.cause", text, summary); //$NON-NLS-1$
    }

    /** A legacy text, formatted as the legacy {@code Messages.getString} formats every text. */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    /** The list file and the two options. */
    private static final class ImportDialog extends Dialog {

        private final CaseSession session;
        private Text path;
        private File file;
        private boolean listBookmark = lastListBookmark;
        private boolean keywordBookmarks = lastKeywordBookmarks;

        ImportDialog(Shell parent, CaseSession session) {
            super(parent);
            this.session = session;
        }

        @Override
        protected boolean isResizable() {
            return true;
        }

        @Override
        protected void configureShell(Shell shell) {
            super.configureShell(shell);
            shell.setText(title());
        }

        @Override
        protected Control createDialogArea(Composite parent) {
            Composite area = (Composite) super.createDialogArea(parent);
            area.setLayout(new GridLayout(2, false));

            path = new Text(area, SWT.BORDER | SWT.SINGLE);
            GridData pathData = new GridData(SWT.FILL, SWT.CENTER, true, false);
            pathData.widthHint = 420;
            path.setLayoutData(pathData);
            path.setData(SearchBarPart.SWTBOT_KEY, FILE_WIDGET_ID);
            path.addListener(SWT.Modify, event -> updateOk());

            Button browse = new Button(area, SWT.PUSH);
            browse.setText("..."); //$NON-NLS-1$
            browse.setData(SearchBarPart.SWTBOT_KEY, BROWSE_WIDGET_ID);
            browse.addListener(SWT.Selection, event -> browse());

            Button list = new Button(area, SWT.CHECK);
            list.setText(legacy("MenuListener.CheckAddKeywordsAsSingleBookmark")); //$NON-NLS-1$
            list.setSelection(listBookmark);
            list.setData(SearchBarPart.SWTBOT_KEY, LIST_BOOKMARK_WIDGET_ID);
            list.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
            list.addListener(SWT.Selection, event -> listBookmark = list.getSelection());

            Button each = new Button(area, SWT.CHECK);
            each.setText(legacy("MenuListener.CheckAddKeywordsAsMultipleBookmarks")); //$NON-NLS-1$
            each.setSelection(keywordBookmarks);
            each.setData(SearchBarPart.SWTBOT_KEY, KEYWORD_BOOKMARKS_WIDGET_ID);
            each.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
            each.addListener(SWT.Selection, event -> keywordBookmarks = each.getSelection());

            new Label(area, SWT.NONE);
            return area;
        }

        @Override
        protected void createButtonsForButtonBar(Composite parent) {
            super.createButtonsForButtonBar(parent);
            updateOk();
        }

        /** The legacy chooser takes a file only: OK waits for an existing one. */
        private void updateOk() {
            Button ok = getButton(IDialogConstants.OK_ID);
            if (ok != null && path != null) {
                ok.setEnabled(chosen() != null);
            }
        }

        private File chosen() {
            String text = path.getText().trim();
            if (text.isEmpty()) {
                return null;
            }
            File candidate = new File(text);
            return candidate.isFile() ? candidate : null;
        }

        /**
         * The native file dialog, in the folder of the last list, else the
         * case folder (legacy {@code setupFileChooserImportKeywords}).
         */
        private void browse() {
            FileDialog dialog = new FileDialog(getShell(), SWT.OPEN);
            String folder = lastFolder;
            if (folder == null) {
                File caseDir = session.getSource().getCaseDir();
                folder = caseDir == null ? null : caseDir.getAbsolutePath();
            }
            if (folder != null) {
                dialog.setFilterPath(folder);
            }
            String chosen = dialog.open();
            if (chosen != null) {
                path.setText(chosen);
                Path parent = Path.of(chosen).getParent();
                if (parent != null) {
                    lastFolder = parent.toString();
                }
            }
        }

        @Override
        protected void okPressed() {
            file = chosen();
            if (file == null) {
                return;
            }
            super.okPressed();
        }
    }
}
