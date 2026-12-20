package iped.rcp.views.bfac;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;

import iped.bfac.api.Category;
import iped.bfac.api.Submission;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.bookmarks.BookmarkIcons;

/**
 * The submission page of the BFAC dialog (task T114, inventory EX-05): the
 * port of the legacy {@code iped.bfac.ui.SubmissionPanel} and of its
 * {@code BookmarkSelectionPanel} to SWT. The user logged in and "Logout"; the
 * bookmarks of the case, in the collation order of the legacy panel, each with
 * a check box and the icon of its color (the legacy
 * {@code BookmarkColorIcon}, the look of the bookmark icon of the UI, here the
 * {@link BookmarkIcons} of the views), the header of the check column checking
 * or unchecking them all; a new submission (name, category, comment) or an open
 * one of the backend (with the button that lists them again), whose category
 * the category list then shows; "Upload files"; and the button that creates or
 * adds to the submission, after the legacy checks (a bookmark, a name, a
 * category or a submission chosen). UI thread.
 */
final class BfacSubmissionPage {

    /** SWTBot ids of the widgets of the page. */
    static final String USER_WIDGET_ID = "iped.rcp.views.bfac.user";
    static final String LOGOUT_WIDGET_ID = "iped.rcp.views.bfac.logout";
    static final String BOOKMARKS_WIDGET_ID = "iped.rcp.views.bfac.bookmarks";
    static final String NEW_SUBMISSION_WIDGET_ID = "iped.rcp.views.bfac.newSubmission";
    static final String EXISTING_SUBMISSION_WIDGET_ID = "iped.rcp.views.bfac.existingSubmission";
    static final String SUBMISSIONS_WIDGET_ID = "iped.rcp.views.bfac.submissions";
    static final String REFRESH_WIDGET_ID = "iped.rcp.views.bfac.refreshSubmissions";
    static final String NAME_WIDGET_ID = "iped.rcp.views.bfac.name";
    static final String CATEGORY_WIDGET_ID = "iped.rcp.views.bfac.category";
    static final String COMMENT_WIDGET_ID = "iped.rcp.views.bfac.comment";
    static final String UPLOAD_FILES_WIDGET_ID = "iped.rcp.views.bfac.uploadFiles";
    static final String CREATE_WIDGET_ID = "iped.rcp.views.bfac.create";

    /** The data key of a bookmark row: its color, {@code 0xRRGGBB} (for the tests). */
    static final String COLOR_KEY = "iped.rcp.views.bfac.bookmarkColor";

    /** The header of the check column, unchecked and checked (the legacy select-all check box). */
    static final String UNCHECKED_HEADER = "\u2610"; //$NON-NLS-1$
    static final String CHECKED_HEADER = "\u2611"; //$NON-NLS-1$

    /** What the submission page asks of the dialog: the legacy {@code SubmissionPanel.SubmissionInput}. */
    record Input(boolean newSubmission, int submissionId, String name, String categoryName, String comment,
            Set<String> bookmarks, boolean uploadFiles) {
    }

    /** What the page tells the dialog (UI thread). */
    interface Listener {
        void onLogout();

        void onRefreshSubmissions();

        void onCreateSubmission(Input input);
    }

    private final Composite control;
    private final Listener listener;
    private final Label userInfoLabel;
    private final Table bookmarksTable;
    private final TableColumn checkColumn;
    private final TableColumn nameColumn;
    private final Button newSubmissionRadio;
    private final Button existingSubmissionRadio;
    private final Combo existingSubmissionCombo;
    private final Button refreshSubmissionsButton;
    private final Text submissionNameField;
    private final Text submissionCommentArea;
    private final Combo categoryCombo;
    private final Button uploadFilesCheckBox;
    private final Button createSubmissionButton;
    private final List<Category> categories = new ArrayList<>();
    private final List<Submission> submissions = new ArrayList<>();
    private BookmarkIcons icons;
    private boolean allChecked;

    BfacSubmissionPage(Composite parent, Listener listener) {
        this.listener = listener;
        control = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 10;
        layout.marginHeight = 10;
        layout.verticalSpacing = 10;
        control.setLayout(layout);

        Composite top = new Composite(control, SWT.NONE);
        top.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout topLayout = new GridLayout(2, false);
        topLayout.marginWidth = 0;
        topLayout.marginHeight = 0;
        top.setLayout(topLayout);
        userInfoLabel = new Label(top, SWT.NONE);
        userInfoLabel.setText(
                BfacDialog.text("BfacDialog.LoggedInAs", BfacDialog.text("BfacDialog.DefaultUser")));
        userInfoLabel.setFont(JFaceResources.getFontRegistry().getItalic(JFaceResources.DIALOG_FONT));
        userInfoLabel.setData(SearchBarPart.SWTBOT_KEY, USER_WIDGET_ID);
        userInfoLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Button logoutButton = new Button(top, SWT.PUSH);
        logoutButton.setText(BfacDialog.text("BfacDialog.Logout"));
        logoutButton.setData(SearchBarPart.SWTBOT_KEY, LOGOUT_WIDGET_ID);
        logoutButton.addListener(SWT.Selection, event -> listener.onLogout());

        Group bookmarkGroup = new Group(control, SWT.NONE);
        bookmarkGroup.setText(BfacDialog.text("BfacDialog.SelectBookmarks"));
        bookmarkGroup.setLayout(new GridLayout(1, false));
        bookmarkGroup.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        bookmarksTable = new Table(bookmarkGroup, SWT.CHECK | SWT.BORDER | SWT.FULL_SELECTION | SWT.V_SCROLL);
        bookmarksTable.setData(SearchBarPart.SWTBOT_KEY, BOOKMARKS_WIDGET_ID);
        bookmarksTable.setHeaderVisible(true);
        GridData tableData = new GridData(SWT.FILL, SWT.FILL, true, true);
        tableData.heightHint = 120;
        bookmarksTable.setLayoutData(tableData);
        // the legacy table: a check column whose header checks every bookmark,
        // then the bookmark with the icon of its color
        checkColumn = new TableColumn(bookmarksTable, SWT.CENTER);
        checkColumn.setText(UNCHECKED_HEADER);
        checkColumn.setResizable(false);
        checkColumn.addListener(SWT.Selection, event -> setAllChecked(!allChecked));
        nameColumn = new TableColumn(bookmarksTable, SWT.LEFT);
        nameColumn.setText(""); //$NON-NLS-1$
        bookmarksTable.addListener(SWT.Resize, event -> fitColumns());
        icons = new BookmarkIcons(bookmarksTable.getDisplay());
        bookmarksTable.addListener(SWT.Dispose, event -> icons.dispose());
        fitColumns();

        Group detailsGroup = new Group(control, SWT.NONE);
        detailsGroup.setText(BfacDialog.text("BfacDialog.Submission"));
        detailsGroup.setLayout(new GridLayout(2, false));
        detailsGroup.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, false));

        newSubmissionRadio = new Button(detailsGroup, SWT.RADIO);
        newSubmissionRadio.setText(BfacDialog.text("BfacDialog.CreateNewSubmission"));
        newSubmissionRadio.setSelection(true);
        newSubmissionRadio.setData(SearchBarPart.SWTBOT_KEY, NEW_SUBMISSION_WIDGET_ID);
        newSubmissionRadio.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        existingSubmissionRadio = new Button(detailsGroup, SWT.RADIO);
        existingSubmissionRadio.setText(BfacDialog.text("BfacDialog.UseExistingSubmission"));
        existingSubmissionRadio.setData(SearchBarPart.SWTBOT_KEY, EXISTING_SUBMISSION_WIDGET_ID);
        existingSubmissionRadio.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        newSubmissionRadio.addListener(SWT.Selection, event -> onSubmissionModeChanged());
        existingSubmissionRadio.addListener(SWT.Selection, event -> onSubmissionModeChanged());

        Composite existingPanel = new Composite(detailsGroup, SWT.NONE);
        GridData existingData = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
        existingData.horizontalIndent = 20;
        existingPanel.setLayoutData(existingData);
        GridLayout existingLayout = new GridLayout(2, false);
        existingLayout.marginWidth = 0;
        existingLayout.marginHeight = 0;
        existingPanel.setLayout(existingLayout);
        existingSubmissionCombo = new Combo(existingPanel, SWT.READ_ONLY | SWT.DROP_DOWN);
        existingSubmissionCombo.setData(SearchBarPart.SWTBOT_KEY, SUBMISSIONS_WIDGET_ID);
        existingSubmissionCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        existingSubmissionCombo.setEnabled(false);
        existingSubmissionCombo.addListener(SWT.Selection, event -> syncCategoryWithSelectedSubmission());
        refreshSubmissionsButton = new Button(existingPanel, SWT.PUSH);
        refreshSubmissionsButton.setText("\u21BB"); //$NON-NLS-1$
        refreshSubmissionsButton.setToolTipText(BfacDialog.text("BfacDialog.RefreshSubmissions.tooltip"));
        refreshSubmissionsButton.setData(SearchBarPart.SWTBOT_KEY, REFRESH_WIDGET_ID);
        refreshSubmissionsButton.setEnabled(false);
        refreshSubmissionsButton.addListener(SWT.Selection, event -> listener.onRefreshSubmissions());

        label(detailsGroup, BfacDialog.text("BfacDialog.Name"), SWT.CENTER);
        submissionNameField = new Text(detailsGroup, SWT.BORDER | SWT.SINGLE);
        submissionNameField.setData(SearchBarPart.SWTBOT_KEY, NAME_WIDGET_ID);
        GridData nameData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        nameData.widthHint = BfacDialog.columnsWidth(submissionNameField, 30);
        submissionNameField.setLayoutData(nameData);

        label(detailsGroup, BfacDialog.text("BfacDialog.Category"), SWT.CENTER);
        categoryCombo = new Combo(detailsGroup, SWT.READ_ONLY | SWT.DROP_DOWN);
        categoryCombo.setData(SearchBarPart.SWTBOT_KEY, CATEGORY_WIDGET_ID);
        categoryCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        label(detailsGroup, BfacDialog.text("BfacDialog.Comment"), SWT.TOP);
        submissionCommentArea = new Text(detailsGroup, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        submissionCommentArea.setData(SearchBarPart.SWTBOT_KEY, COMMENT_WIDGET_ID);
        GridData commentData = new GridData(SWT.FILL, SWT.FILL, true, true);
        commentData.heightHint = 2 * submissionCommentArea.getLineHeight();
        submissionCommentArea.setLayoutData(commentData);

        uploadFilesCheckBox = new Button(detailsGroup, SWT.CHECK);
        uploadFilesCheckBox.setText(BfacDialog.text("BfacDialog.UploadFiles"));
        uploadFilesCheckBox.setSelection(true);
        uploadFilesCheckBox.setData(SearchBarPart.SWTBOT_KEY, UPLOAD_FILES_WIDGET_ID);
        uploadFilesCheckBox.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false, 2, 1));

        createSubmissionButton = new Button(control, SWT.PUSH);
        createSubmissionButton.setText(BfacDialog.text("BfacDialog.CreateSubmissionAndUpload"));
        createSubmissionButton.setData(SearchBarPart.SWTBOT_KEY, CREATE_WIDGET_ID);
        createSubmissionButton.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
        createSubmissionButton.addListener(SWT.Selection, event -> onCreateSubmission());
    }

    Control control() {
        return control;
    }

    void setLoggedInUser(String username) {
        userInfoLabel.setText(BfacDialog.text("BfacDialog.LoggedInAs", username));
        userInfoLabel.getParent().layout(true);
    }

    /** The categories of the backend; the first one chosen, as the legacy combo box chooses it. */
    void setCategories(List<Category> list) {
        categories.clear();
        categories.addAll(list);
        String[] names = new String[list.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = String.valueOf(list.get(i));
        }
        categoryCombo.setItems(names);
        if (names.length > 0) {
            categoryCombo.select(0);
        }
    }

    /**
     * The open submissions of the backend; the first one chosen and its
     * category shown, or, without one, "Create new submission" chosen
     * (legacy {@code setSubmissions}).
     */
    void setSubmissions(List<Submission> list) {
        submissions.clear();
        submissions.addAll(list);
        String[] names = new String[list.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = String.valueOf(list.get(i));
        }
        existingSubmissionCombo.setItems(names);
        if (list.isEmpty()) {
            newSubmissionRadio.setSelection(true);
            existingSubmissionRadio.setSelection(false);
            onSubmissionModeChanged();
        } else {
            existingSubmissionCombo.select(0);
            syncCategoryWithSelectedSubmission();
        }
    }

    void setSubmissionsLoading(boolean loading) {
        boolean enabled = !loading && existingSubmissionRadio.getSelection();
        refreshSubmissionsButton.setEnabled(enabled);
        existingSubmissionCombo.setEnabled(enabled);
    }

    /**
     * The bookmarks of the case, sorted as the legacy panel sorts them
     * ({@code Collator.getInstance()}), none checked (legacy
     * {@code setBookmarks}).
     *
     * @param colors the color of each bookmark, {@code 0xRRGGBB}
     */
    void setBookmarks(Map<String, Integer> colors) {
        List<String> names = new ArrayList<>(colors.keySet());
        names.sort(Collator.getInstance());
        BookmarkIcons previous = icons;
        icons = new BookmarkIcons(bookmarksTable.getDisplay());
        bookmarksTable.removeAll();
        for (String name : names) {
            int color = colors.get(name);
            TableItem item = new TableItem(bookmarksTable, SWT.NONE);
            item.setText(1, name);
            item.setImage(1, icons.get(List.of(color), bookmarksTable.getForeground().getRGB()));
            item.setData(name);
            item.setData(COLOR_KEY, color);
        }
        previous.dispose();
        setAllCheckedHeader(false);
        fitColumns();
    }

    /** The legacy {@code resetForm}: name and comment cleared, no bookmark checked and "Upload files" unchecked. */
    void resetForm() {
        submissionNameField.setText(""); //$NON-NLS-1$
        submissionCommentArea.setText(""); //$NON-NLS-1$
        for (TableItem item : bookmarksTable.getItems()) {
            item.setChecked(false);
        }
        setAllCheckedHeader(false);
        uploadFilesCheckBox.setSelection(false);
    }

    /** The checked bookmarks, in the order of the table (legacy {@code getCheckedBookmarks}). */
    List<String> checkedBookmarks() {
        List<String> checked = new ArrayList<>();
        for (TableItem item : bookmarksTable.getItems()) {
            if (item.getChecked()) {
                checked.add((String) item.getData());
            }
        }
        return checked;
    }

    /** The header check box of the legacy panel: every row checked or unchecked. */
    private void setAllChecked(boolean checked) {
        for (TableItem item : bookmarksTable.getItems()) {
            item.setChecked(checked);
        }
        setAllCheckedHeader(checked);
    }

    private void setAllCheckedHeader(boolean checked) {
        allChecked = checked;
        checkColumn.setText(checked ? CHECKED_HEADER : UNCHECKED_HEADER);
    }

    /** The check column as wide as the check box and its header, the bookmark column the rest. */
    private void fitColumns() {
        if (bookmarksTable.isDisposed()) {
            return;
        }
        GC gc = new GC(bookmarksTable);
        int header;
        try {
            header = Math.max(gc.textExtent(CHECKED_HEADER).x, gc.textExtent(UNCHECKED_HEADER).x);
        } finally {
            gc.dispose();
        }
        int checkWidth = Math.max(header + 16, 34);
        checkColumn.setWidth(checkWidth);
        int width = bookmarksTable.getClientArea().width - checkWidth;
        nameColumn.setWidth(Math.max(width, 120));
    }

    private void onSubmissionModeChanged() {
        boolean isNewSubmission = newSubmissionRadio.getSelection();
        existingSubmissionCombo.setEnabled(!isNewSubmission);
        refreshSubmissionsButton.setEnabled(!isNewSubmission);
        submissionNameField.setEnabled(isNewSubmission);
        categoryCombo.setEnabled(isNewSubmission);
        submissionCommentArea.setEnabled(isNewSubmission);
        if (isNewSubmission) {
            createSubmissionButton.setText(BfacDialog.text("BfacDialog.CreateSubmissionAndUpload"));
        } else {
            createSubmissionButton.setText(BfacDialog.text("BfacDialog.AddToSubmissionAndUpload"));
            syncCategoryWithSelectedSubmission();
        }
        createSubmissionButton.getParent().layout(true);
    }

    /** The category of the chosen open submission, shown in the category list (legacy). */
    private void syncCategoryWithSelectedSubmission() {
        Submission selected = selectedSubmission();
        if (selected == null) {
            return;
        }
        String categoryName = selected.getCategoryName();
        if (categoryName == null || categoryName.isEmpty()) {
            return;
        }
        for (int i = 0; i < categories.size(); i++) {
            Category category = categories.get(i);
            if (category != null && categoryName.equals(category.getName())) {
                categoryCombo.select(i);
                break;
            }
        }
    }

    private Submission selectedSubmission() {
        int index = existingSubmissionCombo.getSelectionIndex();
        return index >= 0 && index < submissions.size() ? submissions.get(index) : null;
    }

    private Category selectedCategory() {
        int index = categoryCombo.getSelectionIndex();
        return index >= 0 && index < categories.size() ? categories.get(index) : null;
    }

    /** The legacy {@code onCreateSubmission}: the checks, then the input of the submission. */
    private void onCreateSubmission() {
        List<String> selectedBookmarks = checkedBookmarks();
        if (selectedBookmarks.isEmpty()) {
            warn("BfacDialog.NoBookmarksSelectedTitle", "BfacDialog.NoBookmarksSelected");
            return;
        }
        Set<String> bookmarks = new HashSet<>(selectedBookmarks);
        boolean uploadFiles = uploadFilesCheckBox.getSelection();
        if (newSubmissionRadio.getSelection()) {
            String name = submissionNameField.getText().trim();
            if (name.isEmpty()) {
                warn("BfacDialog.NameRequiredTitle", "BfacDialog.NameRequired");
                return;
            }
            Category category = selectedCategory();
            if (category == null) {
                warn("BfacDialog.CategoryRequiredTitle", "BfacDialog.CategoryRequired");
                return;
            }
            listener.onCreateSubmission(new Input(true, 0, name, category.getName(),
                    submissionCommentArea.getText().trim(), bookmarks, uploadFiles));
        } else {
            Submission submission = selectedSubmission();
            if (submission == null) {
                warn("BfacDialog.SubmissionRequiredTitle", "BfacDialog.SubmissionRequired");
                return;
            }
            listener.onCreateSubmission(new Input(false, submission.getId(), submission.getName(),
                    submission.getCategoryName(), null, bookmarks, uploadFiles));
        }
    }

    private void warn(String titleKey, String messageKey) {
        MessageDialog.openWarning(control.getShell(), BfacDialog.text(titleKey), BfacDialog.text(messageKey));
    }

    private static void label(Composite parent, String text, int verticalAlignment) {
        Label label = new Label(parent, SWT.NONE);
        label.setText(text);
        label.setLayoutData(new GridData(SWT.BEGINNING, verticalAlignment, false, false));
    }
}
