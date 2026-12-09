package iped.rcp.views.bookmarks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;

import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.common.SelectAllKey;
import iped.utils.LocalizedFormat;

/**
 * Bookmark management dialog (task T021, FR-005/FR-014, parity
 * {@code BookmarksManager}): create, rename, delete, color, comment, and
 * add/remove the current selection to/from bookmarks, all through
 * {@link BookmarkService} (current on-disk format; writes publish
 * {@code bookmarks/CHANGED}).
 *
 * <p>
 * Quick bookmark keys (task T108, inventory KB-04): a key typed in the list
 * becomes the key of the selected bookmark, which the list shows after its
 * name as the legacy list does ({@code "name (ctrl K)"}); typing the key of the
 * selected bookmark again removes it. As in the legacy manager
 * ({@code BookmarksManager.java:608-688}) the list warns when more than one
 * bookmark is selected, when the key has Alt (Alt+key removes from the
 * bookmark), when another bookmark has the key and when another action uses it
 * ({@link BookmarkKeys}). The results table and the gallery apply the keys
 * ({@code ResultKeyActions}). Enter and Escape keep their dialog roles (default
 * button, close) and never reach the list: unlike the legacy list, they cannot
 * be given to a bookmark here (DV-28); a bookmark that has one of them from the
 * Swing UI keeps it.
 *
 * <p>
 * Task T171 (inventory BM-08): each bookmark of the list shows the icon of its
 * color before its name (legacy {@code BookmarkListRenderer.java:39-44}, the
 * default color for a bookmark without one), and "Edit" opens the legacy edit
 * dialog ({@link BookmarkEditDialog}: the name and the grid of the standard
 * colors) instead of a name prompt plus a "Color" button with the color dialog
 * of the system; the legacy manager has no "Color" button. A new color shows
 * in the list at once, and in the results views through
 * {@code bookmarks/CHANGED}.
 *
 * <p>
 * Task T153 (inventory BM-03 and BM-07): above the list, the "Dataset" of the
 * legacy manager ({@code BookmarksManager.java:101-108,137-151,166-171}) — the
 * highlighted items or the checked items, each with its count, and "Add
 * duplicates (hash)" ({@link BookmarkDataset}, kept for the process as the
 * legacy singleton keeps them). "Add", "Remove" and "New" act on that dataset
 * in a job, as the legacy does in a thread, and the list shows the new counts
 * when it ends; "New" creates the bookmark with its initial color
 * ({@link BookmarkService#newBookmark}) and adds the dataset to it, without a
 * warning when it is empty; "Edit" remembers a new color in the color memory
 * ({@link BookmarkService#rememberColor}), which gives the initial color of a
 * new bookmark of the same name.
 *
 * <p>
 * Task T151 (inventory BM-01 and BM-02): above the list, the name box and the
 * comment box of the legacy manager ({@code BookmarksManager.java:110-111,
 * 196-208}), which show the name and the comment of the first selected
 * bookmark ({@code valueChanged}, {@code :586-597}). "New" reads them, as the
 * legacy does ({@code :445-460}): a name no bookmark has, case ignored,
 * creates the bookmark with the comment and its initial color; then the
 * bookmark of that name, case ignored, is selected and gets the dataset, so a
 * name that only changes the case of an existing bookmark adds the dataset to
 * it; a blank name only clears the selection. "Update" saves the comment box
 * as the comment of the selected bookmark ({@code :462-466}). "Delete" asks
 * the legacy question, with Yes and No; after a delete or a rename the list,
 * like the legacy list listed again, has no selection and the boxes are
 * empty.
 *
 * <p>
 * Task T188 (inventory BM-09): a double click on a bookmark of the list opens
 * "Edit" on it when it is the only one selected, as the legacy list does
 * ({@code BookmarksManager.java:231-240}).
 */
public class BookmarkManagerDialog extends Dialog {

    /** SWTBot id of the bookmark list (task T108). */
    public static final String TABLE_WIDGET_ID = "iped.rcp.views.bookmarks.table";

    /** SWTBot id of the shell of the key warnings (task T108). */
    public static final String ALERT_SHELL_ID = "iped.rcp.views.bookmarks.alert";

    /** SWTBot id of the "highlighted items" choice of the dataset (task T153). */
    public static final String HIGHLIGHTED_WIDGET_ID = "iped.rcp.views.bookmarks.highlighted";

    /** SWTBot id of the "checked items" choice of the dataset (task T153). */
    public static final String CHECKED_WIDGET_ID = "iped.rcp.views.bookmarks.checked";

    /** SWTBot id of "add duplicates (hash)" (task T153). */
    public static final String DUPLICATES_WIDGET_ID = "iped.rcp.views.bookmarks.duplicates";

    /** SWTBot id of the name box of "New" (task T151). */
    public static final String NAME_WIDGET_ID = "iped.rcp.views.bookmarks.name";

    /** SWTBot id of the comment box of "New" and "Update" (task T151). */
    public static final String COMMENT_WIDGET_ID = "iped.rcp.views.bookmarks.comment";

    /** Longest name the name box takes (legacy {@code BookmarksManager.maxBookmarkNameLength}). */
    static final int MAX_NAME_LENGTH = 256;

    private final BookmarkService bookmarks;
    private final Supplier<List<ItemId>> selectionSupplier;
    private final Set<Integer> boundAccelerators;
    private final ICaseSessionManager sessionManager;

    private Table bookmarksTable;
    private Button highlightedChoice;
    private Button checkedChoice;
    private Text nameText;
    private Text commentText;

    /** Icons of the bookmark colors the list shows, renewed with the rows (task T171). */
    private BookmarkIcons bookmarkIcons;

    /**
     * @param selectionSupplier the highlighted items, read when the dialog
     *                          opens and at each action
     * @param boundAccelerators keys of the key bindings of the application
     *                          model ({@link BoundKeys#of}), which the list
     *                          does not give to a bookmark
     * @param sessionManager    the session whose items the actions bookmark
     */
    public BookmarkManagerDialog(Shell parentShell, BookmarkService bookmarks,
            Supplier<List<ItemId>> selectionSupplier, Set<Integer> boundAccelerators,
            ICaseSessionManager sessionManager) {
        super(parentShell);
        this.bookmarks = bookmarks;
        this.selectionSupplier = selectionSupplier;
        this.boundAccelerators = Set.copyOf(boundAccelerators);
        this.sessionManager = sessionManager;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(Messages.getString("BookmarksManager.Title"));
    }

    @Override
    protected boolean isResizable() {
        return true;
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite content = new Composite(area, SWT.NONE);
        content.setLayout(new GridLayout(2, false));
        content.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        // the dataset of the legacy manager, at its top (T153)
        Composite dataset = new Composite(content, SWT.NONE);
        dataset.setLayout(new GridLayout(2, true));
        dataset.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false, 2, 1));
        Label datasetLabel = new Label(dataset, SWT.NONE);
        datasetLabel.setText(Messages.getString("BookmarksManager.Dataset"));
        datasetLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        highlightedChoice = new Button(dataset, SWT.RADIO);
        highlightedChoice.setData(SearchBarPart.SWTBOT_KEY, HIGHLIGHTED_WIDGET_ID);
        checkedChoice = new Button(dataset, SWT.RADIO);
        checkedChoice.setData(SearchBarPart.SWTBOT_KEY, CHECKED_WIDGET_ID);
        highlightedChoice.setSelection(!BookmarkDataset.isChecked());
        checkedChoice.setSelection(BookmarkDataset.isChecked());
        checkedChoice.addListener(SWT.Selection, event -> BookmarkDataset.setChecked(checkedChoice.getSelection()));
        Button duplicates = new Button(dataset, SWT.CHECK);
        duplicates.setText(Messages.getString("BookmarksManager.AddDuplicates"));
        duplicates.setData(SearchBarPart.SWTBOT_KEY, DUPLICATES_WIDGET_ID);
        duplicates.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        duplicates.setSelection(BookmarkDataset.isDuplicates());
        duplicates.addListener(SWT.Selection, event -> BookmarkDataset.setDuplicates(duplicates.getSelection()));

        // the name and the comment boxes of the legacy manager, above its list (T151)
        nameText = new Text(content, SWT.BORDER | SWT.SINGLE);
        nameText.setTextLimit(MAX_NAME_LENGTH);
        nameText.setToolTipText(Messages.getString("BookmarksManager.NewBookmark.Tip"));
        nameText.setData(SearchBarPart.SWTBOT_KEY, NAME_WIDGET_ID);
        nameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        // Enter in the name box does not press the default button (Close):
        // the legacy box has no action for it
        nameText.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_RETURN) {
                event.doit = false;
            }
        });
        commentText = new Text(content, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        commentText.setToolTipText(Messages.getString("BookmarksManager.CommentsTooltip"));
        commentText.setData(SearchBarPart.SWTBOT_KEY, COMMENT_WIDGET_ID);
        GridData commentData = new GridData(SWT.FILL, SWT.FILL, true, false, 2, 1);
        commentData.heightHint = convertHeightInCharsToPixels(3);
        commentText.setLayoutData(commentData);

        // the hint of the legacy manager, right above its list
        Label keyHint = new Label(content, SWT.WRAP);
        keyHint.setText(plainText(Messages.getString("BookmarksManager.KeyStrokeBookmark")));
        keyHint.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false, 2, 1));

        bookmarksTable = new Table(content, SWT.BORDER | SWT.MULTI | SWT.FULL_SELECTION);
        bookmarksTable.setHeaderVisible(true);
        bookmarksTable.setData(SearchBarPart.SWTBOT_KEY, TABLE_WIDGET_ID);
        GridData tableData = new GridData(SWT.FILL, SWT.FILL, true, true);
        tableData.heightHint = 350;
        tableData.widthHint = 420;
        bookmarksTable.setLayoutData(tableData);
        bookmarksTable.addListener(SWT.KeyDown, this::onListKey);
        bookmarksTable.addListener(SWT.Selection, event -> showSelected());
        bookmarksTable.addListener(SWT.DefaultSelection, event -> onListDoubleClick());
        bookmarkIcons = new BookmarkIcons(bookmarksTable.getDisplay());
        bookmarksTable.addListener(SWT.Dispose, event -> bookmarkIcons.dispose());

        TableColumn nameColumn = new TableColumn(bookmarksTable, SWT.LEFT);
        nameColumn.setText(Messages.getString("BookmarksManager.Edit.Name"));
        nameColumn.setWidth(200);
        TableColumn countColumn = new TableColumn(bookmarksTable, SWT.RIGHT);
        countColumn.setText("#");
        countColumn.setWidth(80);
        TableColumn commentColumn = new TableColumn(bookmarksTable, SWT.LEFT);
        commentColumn.setText(Messages.getString("BookmarksManager.CommentsTooltip"));
        commentColumn.setWidth(220);

        Composite buttons = new Composite(content, SWT.NONE);
        buttons.setLayout(new GridLayout(1, true));
        buttons.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));

        addButton(buttons, "BookmarksManager.New", event -> newBookmark())
                .setToolTipText(Messages.getString("BookmarksManager.New.Tip"));
        addButton(buttons, "BookmarksManager.Edit", event -> editBookmark())
                .setToolTipText(Messages.getString("BookmarksManager.Edit.Tip"));
        addButton(buttons, "BookmarksManager.Update", event -> updateComment())
                .setToolTipText(Messages.getString("BookmarksManager.UpdateTooltip"));
        addButton(buttons, "BookmarksManager.Delete", event -> deleteBookmarks());
        addButton(buttons, "BookmarksManager.Add", event -> addSelection());
        addButton(buttons, "BookmarksManager.Remove", event -> removeSelection());

        refresh();
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, IDialogConstants.CLOSE_LABEL, true);
    }

    private Button addButton(Composite parent, String key, org.eclipse.swt.widgets.Listener listener) {
        Button button = new Button(parent, SWT.PUSH);
        button.setText(Messages.getString(key));
        button.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        button.addListener(SWT.Selection, listener);
        return button;
    }

    /**
     * Lists the bookmarks: the icon of the color and the name with its key,
     * the item count and the comment. The icons of the rows listed before are
     * disposed. The selected bookmarks that are still listed stay selected and
     * the list keeps its scroll position: the legacy list stays as it is after
     * "Add" and "Remove" ({@code BookmarksManager.java:556-583}), so the next
     * action acts on the same bookmarks (T153).
     */
    private void refresh() {
        updateCounters();
        Set<String> selected = new HashSet<>();
        for (TableItem item : bookmarksTable.getSelection()) {
            selected.add(nameOf(item));
        }
        int top = bookmarksTable.getTopIndex();
        BookmarkIcons previous = bookmarkIcons;
        bookmarkIcons = new BookmarkIcons(bookmarksTable.getDisplay());
        bookmarksTable.removeAll();
        List<Integer> rows = new ArrayList<>();
        for (String name : bookmarks.getBookmarkNames()) {
            TableItem item = new TableItem(bookmarksTable, SWT.NONE);
            item.setData(name);
            item.setText(0, nameWithKey(name));
            item.setImage(0, bookmarkIcons.get(List.of(BookmarkColors.orDefault(bookmarks.getColor(name))),
                    bookmarksTable.getForeground().getRGB()));
            item.setText(1, LocalizedFormat.format(bookmarks.getBookmarkCount(name)));
            item.setText(2, bookmarks.getComment(name).orElse(""));
            if (selected.contains(name)) {
                rows.add(bookmarksTable.getItemCount() - 1);
            }
        }
        bookmarksTable.select(rows.stream().mapToInt(Integer::intValue).toArray());
        bookmarksTable.setTopIndex(Math.min(top, Math.max(0, bookmarksTable.getItemCount() - 1)));
        previous.dispose();
    }

    /**
     * The counts of the dataset choices, as the legacy
     * {@code BookmarksManager.updateCounters} writes them: the highlighted
     * items and the checked items of the case.
     */
    private void updateCounters() {
        highlightedChoice.setText(Messages.getString("BookmarksManager.Highlighted") + " (" //$NON-NLS-1$
                + LocalizedFormat.format(selectionSupplier.get().size()) + ")"); //$NON-NLS-1$
        checkedChoice.setText(Messages.getString("BookmarksManager.Checked") + " (" //$NON-NLS-1$
                + LocalizedFormat.format(bookmarks.getTotalChecked()) + ")"); //$NON-NLS-1$
        highlightedChoice.requestLayout();
        checkedChoice.requestLayout();
    }

    /** Lists the bookmarks again when the dialog is still open (after an action of a job). UI thread. */
    private void refreshIfOpen() {
        if (bookmarksTable != null && !bookmarksTable.isDisposed()) {
            refresh();
        }
    }

    /** The shell of the warnings and progress of the actions: the dialog, or its parent once it closed. */
    private Shell actionOwner() {
        Shell shell = getShell();
        return shell != null && !shell.isDisposed() ? shell : getParentShell();
    }

    /** Selects the row of a bookmark, scrolled into view; nothing when the list does not have it. */
    private void select(String name) {
        for (TableItem item : bookmarksTable.getItems()) {
            if (name.equals(nameOf(item))) {
                bookmarksTable.setSelection(item);
                bookmarksTable.showSelection();
                return;
            }
        }
    }

    /** The name and, when the bookmark has one, its key, as the legacy list shows them. */
    private String nameWithKey(String name) {
        return bookmarks.getKeyText(name).map(key -> name + " (" + key + ")").orElse(name);
    }

    /** The bookmark of a row of the list. */
    private static String nameOf(TableItem item) {
        return (String) item.getData();
    }

    /**
     * A key typed in the list (legacy {@code BookmarksManager.keyPressed} with
     * the list as source, {@code :608-677}): gives the key to the selected
     * bookmark, or removes it when the bookmark already has it, or warns.
     */
    private void onListKey(Event event) {
        // Ctrl+A selects every bookmark, as the legacy list does (review of
        // the wave 3 integration): not a key the native list of Windows has
        if (SelectAllKey.selectAll(event, bookmarksTable)) {
            showSelected();
            return;
        }
        int accelerator = BookmarkKeys.accelerator(event);
        switch (BookmarkKeys.classifyListKey(accelerator, boundAccelerators)) {
            case IGNORED:
                return;
            case RESERVED:
                event.doit = false;
                showMessage("BookmarksManager.KeyStrokeAlert4");
                return;
            case CANDIDATE:
            default:
                break;
        }
        event.doit = false;
        TableItem[] selection = bookmarksTable.getSelection();
        if (selection.length != 1) {
            showMessage("BookmarksManager.KeyStrokeAlert1");
            return;
        }
        if (BookmarkKeys.hasAlt(accelerator)) {
            showMessage("BookmarksManager.KeyStrokeAlert2");
            return;
        }
        if (!bookmarks.isStorableKey(accelerator)) {
            // no key stroke of the Swing UI for it: nothing either UI could look up
            return;
        }
        String name = nameOf(selection[0]);
        if (bookmarks.hasKey(name, accelerator)) {
            bookmarks.removeKey(name);
        } else if (bookmarks.getBookmarkOfKey(accelerator).isPresent()) {
            showMessage("BookmarksManager.KeyStrokeAlert3");
            return;
        } else {
            bookmarks.setKey(name, accelerator);
        }
        // as the legacy list repaints: the selection stays
        selection[0].setText(0, nameWithKey(name));
    }

    /** A warning of the list, as the legacy {@code showMessage} (information, titled as the manager). */
    private void showMessage(String key) {
        new MessageDialog(getShell(), Messages.getString("BookmarksManager.Title"), null, Messages.getString(key),
                MessageDialog.INFORMATION, 0, IDialogConstants.OK_LABEL) {
            @Override
            protected void configureShell(Shell shell) {
                super.configureShell(shell);
                shell.setData(SearchBarPart.SWTBOT_KEY, ALERT_SHELL_ID);
            }
        }.open();
    }

    /** The text of a legacy HTML label of the catalogs ({@code <html>...<br>...</html>}). */
    static String plainText(String html) {
        return html.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("<[^>]*>", "").trim();
    }

    /**
     * The name and the comment of the first selected bookmark in their boxes,
     * or both boxes emptied without a selected bookmark (legacy
     * {@code BookmarksManager.valueChanged}, {@code :586-597}). UI thread.
     */
    private void showSelected() {
        int[] rows = bookmarksTable.getSelectionIndices();
        if (rows.length == 0) {
            nameText.setText("");
            commentText.setText("");
            return;
        }
        String name = nameOf(bookmarksTable.getItem(Arrays.stream(rows).min().getAsInt()));
        nameText.setText(name);
        commentText.setText(bookmarks.getComment(name).orElse(""));
    }

    /**
     * "New" (legacy {@code BookmarksManager.java:445-460,467-475}): the name of
     * the name box, trimmed, creates the bookmark when no bookmark has it,
     * case ignored, with the comment of the comment box, trimmed, and its
     * initial color. Then the list selects the bookmark of that name, case
     * ignored, and the items of the dataset go to it: also to the existing
     * bookmark of a name typed in another case, and without a warning when the
     * dataset is empty. A blank name creates nothing and only clears the
     * selection.
     */
    private void newBookmark() {
        String name = nameText.getText().trim();
        String comment = commentText.getText().trim();
        if (!name.isEmpty() && !hasBookmarkIgnoringCase(name)) {
            bookmarks.newBookmark(name);
            bookmarks.setComment(name, comment);
            refresh();
        }
        bookmarksTable.deselectAll();
        List<String> selected = new ArrayList<>(1);
        TableItem[] items = bookmarksTable.getItems();
        for (int row = 0; row < items.length; row++) {
            if (nameOf(items[row]).equalsIgnoreCase(name)) {
                // the legacy list keeps the last match selected
                bookmarksTable.setSelection(row);
                selected = List.of(nameOf(items[row]));
            }
        }
        bookmarksTable.showSelection();
        showSelected();
        BookmarkDataset.apply(this::actionOwner, selectionSupplier.get(), selected, true, true, bookmarks,
                sessionManager, this::refreshIfOpen);
    }

    /**
     * "Edit" (task T171, legacy {@code BookmarksManager.java:494-525}): the edit
     * dialog with the name and the color of the selected bookmark. A new name
     * renames it unless another bookmark has that name, case ignored (the
     * legacy list compares names so), which only warns; a change of case alone
     * renames. A color other than the bookmark's own is set, also on a
     * bookmark without a color that keeps the default one (as the legacy
     * compares the chosen color with none). The list keeps the bookmark
     * selected after a change of color alone; after a rename it has no
     * selection and the name and comment boxes are emptied, as the legacy
     * list, listed again by the rename ({@code updateList(old, new)},
     * {@code :253-295}), loses its selection (task T151, inventory BM-01).
     */
    private void editBookmark() {
        String selected = singleSelection();
        if (selected == null) {
            return;
        }
        Optional<Integer> color = bookmarks.getColor(selected);
        BookmarkEditDialog dialog = new BookmarkEditDialog(getShell(), selected, BookmarkColors.orDefault(color));
        if (dialog.open() != OK || dialog.getNewName() == null) {
            return;
        }
        String name = selected;
        String newName = dialog.getNewName();
        if (!newName.isEmpty() && !newName.equals(selected)) {
            if (!selected.equalsIgnoreCase(newName) && hasBookmarkIgnoringCase(newName)) {
                MessageDialog.openInformation(getShell(), Messages.getString("BookmarksManager.Title"),
                        Messages.getString("BookmarksManager.AlreadyExists"));
            } else {
                bookmarks.renameBookmark(selected, newName);
                name = newName;
            }
        }
        if (!color.equals(Optional.of(dialog.getNewColor()))) {
            bookmarks.setColor(name, dialog.getNewColor());
            // the initial color of a new bookmark of this name (T153, legacy :518)
            bookmarks.rememberColor(name, dialog.getNewColor());
        }
        refresh();
        if (name.equals(selected)) {
            select(name);
        } else {
            bookmarksTable.deselectAll();
            showSelected();
        }
    }

    /**
     * A double click in the list (task T188, inventory BM-09; legacy
     * {@code BookmarksManager.java:231-240}): with exactly one bookmark
     * selected, "Edit" opens on it, as the button does; with more than one,
     * nothing happens, without the warning of the button. The platform sends
     * the default selection of the list for the double click on a row; Enter
     * keeps its dialog role and does not reach the list (DV-28).
     */
    private void onListDoubleClick() {
        if (bookmarksTable.getSelectionCount() == 1) {
            editBookmark();
        }
    }

    /** Whether a bookmark has the name, case ignored (legacy {@code BookmarkAndKey.equals}). */
    private boolean hasBookmarkIgnoringCase(String name) {
        return bookmarks.getBookmarkNames().stream().anyMatch(existing -> existing.equalsIgnoreCase(name));
    }

    /**
     * "Update" (legacy {@code BookmarksManager.java:462-466}): the text of the
     * comment box, as typed, becomes the comment of the selected bookmark;
     * without a selected bookmark, or with more than one, the legacy warning.
     */
    private void updateComment() {
        String selected = singleSelection();
        if (selected == null) {
            return;
        }
        bookmarks.setComment(selected, commentText.getText());
        refresh();
    }

    /**
     * "Delete" (legacy {@code BookmarksManager.java:480-491}): after the
     * legacy question, with its Yes and No buttons
     * ({@code JOptionPane.YES_NO_OPTION}), the selected bookmarks are deleted;
     * the list, listed again, has no selection and the name and comment boxes
     * are emptied, as in the legacy list (task T151, inventory BM-01).
     */
    private void deleteBookmarks() {
        TableItem[] selection = bookmarksTable.getSelection();
        if (selection.length == 0) {
            MessageDialog.openInformation(getShell(), Messages.getString("BookmarksManager.Title"),
                    Messages.getString("BookmarksManager.AlertNoSelectedBookmarks"));
            return;
        }
        if (!MessageDialog.openQuestion(getShell(), Messages.getString("BookmarksManager.ConfirmDelTitle"),
                Messages.getString("BookmarksManager.ConfirmDelete"))) {
            return;
        }
        for (TableItem item : selection) {
            bookmarks.deleteBookmark(nameOf(item));
        }
        refresh();
        showSelected();
    }

    private void addSelection() {
        applyToSelectedBookmarks(true);
    }

    private void removeSelection() {
        applyToSelectedBookmarks(false);
    }

    /**
     * "Add" and "Remove" (legacy {@code BookmarksManager.java:467-475,556-583}):
     * the items of the dataset go to, or leave, every selected bookmark, in a
     * job; the list shows the new counts when it ends.
     */
    private void applyToSelectedBookmarks(boolean add) {
        TableItem[] selection = bookmarksTable.getSelection();
        if (selection.length == 0) {
            MessageDialog.openInformation(getShell(), Messages.getString("BookmarksManager.Title"),
                    Messages.getString("BookmarksManager.AlertNoSelectedBookmarks"));
            return;
        }
        List<String> names = new ArrayList<>(selection.length);
        for (TableItem bookmarkItem : selection) {
            names.add(nameOf(bookmarkItem));
        }
        BookmarkDataset.apply(this::actionOwner, selectionSupplier.get(), names, add, false, bookmarks,
                sessionManager, this::refreshIfOpen);
    }

    /**
     * The one selected bookmark of "Edit" and "Update", or {@code null} after
     * the legacy warning: no bookmark selected, or more than one
     * ({@code BookmarksManager.java:427-440}).
     */
    private String singleSelection() {
        TableItem[] selection = bookmarksTable.getSelection();
        if (selection.length != 1) {
            MessageDialog.openInformation(getShell(), Messages.getString("BookmarksManager.Title"),
                    Messages.getString(selection.length == 0 ? "BookmarksManager.AlertNoSelectedBookmarks"
                            : "BookmarksManager.AlertMultipleSelectedBookmarks"));
            return null;
        }
        return nameOf(selection[0]);
    }
}
