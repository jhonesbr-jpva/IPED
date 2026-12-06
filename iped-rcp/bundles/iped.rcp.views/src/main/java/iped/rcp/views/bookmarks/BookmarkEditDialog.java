package iped.rcp.views.bookmarks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.i18n.Messages;
import iped.rcp.views.SearchBarPart;

/**
 * The edit dialog of the bookmark manager (task T171, inventory BM-08): the
 * legacy {@code bookmarks/BookmarkEditDialog} in JFace, which "Edit" opens
 * ({@code BookmarksManager.java:494-525}) instead of a name prompt and of the
 * color dialog of the system. It has the name (at most
 * {@value #MAX_NAME_LENGTH} chars, selected whenever the field gets the focus),
 * the grid of the standard colors with the color of the bookmark checked, in
 * an extra cell when it is not a palette color ({@link BookmarkColorGrid}), and
 * a preview of the bookmark as the bookmark column of the results table paints
 * it ({@link BookmarkChips}). The cells are the checkable icons of the legacy
 * grid ({@link BookmarkIconRaster#renderChoice}); a click on a cell chooses its
 * color, and so do the arrow keys while the grid has the focus. OK gives the
 * trimmed name and the chosen color; Cancel, Escape and closing give neither.
 */
public class BookmarkEditDialog extends Dialog {

    /** SWTBot id of the name field. */
    public static final String NAME_WIDGET_ID = "iped.rcp.views.bookmarks.edit.name";

    /** SWTBot id of the color grid. */
    public static final String GRID_WIDGET_ID = "iped.rcp.views.bookmarks.edit.grid";

    /** SWTBot id of the preview. */
    public static final String PREVIEW_WIDGET_ID = "iped.rcp.views.bookmarks.edit.preview";

    /** Data key of the color grid: the colors of its cells, row by row ({@code int[]}, {@code 0xRRGGBB}). */
    public static final String COLORS_KEY = "iped.rcp.views.bookmarks.edit.colors";

    /** Data key of the color grid: the position of the chosen cell ({@code Integer}). */
    public static final String CHOSEN_KEY = "iped.rcp.views.bookmarks.edit.chosen";

    /** Longest name (legacy {@code BookmarksManager.maxBookmarkNameLength}). */
    public static final int MAX_NAME_LENGTH = 256;

    /** Distance from a cell to the next one, in points. */
    public static final int PITCH = BookmarkIconRaster.CHOICE + BookmarkColorGrid.GAP;

    /** Margin around the cells, room for the focus rectangle. */
    public static final int INSET = 1;

    /** Height of the preview, in points (legacy preferred height of the preview). */
    private static final int PREVIEW_HEIGHT = 20;

    /** Space above the color label and above the preview (legacy borders). */
    private static final int SECTION_SPACE = 10;

    private final String currentName;
    private final BookmarkColorGrid grid;
    private int chosen;

    private BookmarkIcons icons;
    private final Map<Integer, Color> colors = new HashMap<>();
    private Text nameText;
    private Canvas gridCanvas;
    private Canvas preview;

    private String newName;
    private int newColor;

    /**
     * @param currentName
     *            the name of the bookmark
     * @param currentColor
     *            its color, {@code 0xRRGGBB}: the default color when it has
     *            none, as the legacy dialog takes it
     */
    public BookmarkEditDialog(Shell parentShell, String currentName, int currentColor) {
        super(parentShell);
        this.currentName = currentName;
        this.grid = BookmarkColorGrid.of(currentColor);
        this.chosen = grid.currentIndex();
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(Messages.getString("BookmarksManager.Edit.Title"));
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        icons = new BookmarkIcons(area.getDisplay());
        area.addListener(SWT.Dispose, event -> disposeResources());

        Label nameLabel = new Label(area, SWT.NONE);
        nameLabel.setText(Messages.getString("BookmarksManager.Edit.Name") + ":");
        nameText = new Text(area, SWT.BORDER | SWT.SINGLE);
        nameText.setTextLimit(MAX_NAME_LENGTH);
        nameText.setText(currentName);
        nameText.setData(SearchBarPart.SWTBOT_KEY, NAME_WIDGET_ID);
        nameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        // legacy: the whole name is selected whenever the field gets the focus
        nameText.addListener(SWT.FocusIn, event -> nameText.selectAll());
        nameText.addListener(SWT.Modify, event -> redraw(preview));

        Label colorLabel = new Label(area, SWT.NONE);
        colorLabel.setText(Messages.getString("BookmarksManager.Edit.Color") + ":");
        GridData colorLabelData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        colorLabelData.verticalIndent = SECTION_SPACE;
        colorLabel.setLayoutData(colorLabelData);

        gridCanvas = new Canvas(area, SWT.DOUBLE_BUFFERED);
        gridCanvas.setData(SearchBarPart.SWTBOT_KEY, GRID_WIDGET_ID);
        gridCanvas.setData(COLORS_KEY, grid.colors());
        gridCanvas.setData(CHOSEN_KEY, chosen);
        GridData gridData = new GridData(SWT.LEFT, SWT.TOP, false, false);
        gridData.widthHint = 2 * INSET + BookmarkColorGrid.COLUMNS * PITCH - BookmarkColorGrid.GAP;
        gridData.heightHint = 2 * INSET + BookmarkColorGrid.ROWS * PITCH - BookmarkColorGrid.GAP;
        gridCanvas.setLayoutData(gridData);
        gridCanvas.addListener(SWT.Paint, this::paintGrid);
        gridCanvas.addListener(SWT.MouseDown, this::onGridClick);
        gridCanvas.addListener(SWT.KeyDown, this::onGridKey);
        gridCanvas.addListener(SWT.Traverse, BookmarkEditDialog::onGridTraverse);
        gridCanvas.addListener(SWT.FocusIn, event -> gridCanvas.redraw());
        gridCanvas.addListener(SWT.FocusOut, event -> gridCanvas.redraw());

        preview = new Canvas(area, SWT.DOUBLE_BUFFERED);
        preview.setData(SearchBarPart.SWTBOT_KEY, PREVIEW_WIDGET_ID);
        GridData previewData = new GridData(SWT.FILL, SWT.TOP, true, false);
        previewData.heightHint = PREVIEW_HEIGHT;
        previewData.verticalIndent = SECTION_SPACE;
        preview.setLayoutData(previewData);
        preview.addListener(SWT.Paint, this::paintPreview);
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, Messages.getString("Ok"), true);
        createButton(parent, IDialogConstants.CANCEL_ID, Messages.getString("Cancel"), false);
    }

    @Override
    protected void okPressed() {
        newName = nameText.getText().trim();
        newColor = chosenColor();
        super.okPressed();
    }

    /** The trimmed name given on OK, or {@code null} when the dialog was canceled. */
    public String getNewName() {
        return newName;
    }

    /** The color chosen on OK, {@code 0xRRGGBB}; meaningful only when {@link #getNewName()} is not {@code null}. */
    public int getNewColor() {
        return newColor;
    }

    /** The color of the chosen cell. */
    private int chosenColor() {
        return grid.cells().get(chosen).color();
    }

    /** Left of the cell of a column, in points. */
    private static int cellX(int column) {
        return INSET + column * PITCH;
    }

    /** Top of the cell of a row, in points. */
    private static int cellY(int row) {
        return INSET + row * PITCH;
    }

    private void paintGrid(Event event) {
        RGB border = gridCanvas.getForeground().getRGB();
        List<BookmarkColorGrid.Cell> cells = grid.cells();
        for (int i = 0; i < cells.size(); i++) {
            BookmarkColorGrid.Cell cell = cells.get(i);
            event.gc.drawImage(icons.getChoice(cell.color(), i == chosen, border), cellX(cell.column()),
                    cellY(cell.row()));
        }
        if (gridCanvas.isFocusControl()) {
            BookmarkColorGrid.Cell cell = cells.get(chosen);
            event.gc.drawFocus(cellX(cell.column()) - INSET, cellY(cell.row()) - INSET,
                    BookmarkIconRaster.CHOICE + 2 * INSET, BookmarkIconRaster.CHOICE + 2 * INSET);
        }
    }

    /** A click on a cell chooses its color (legacy: each cell is a button); the gaps choose nothing. */
    private void onGridClick(Event event) {
        if (event.button != 1) {
            return;
        }
        int column = Math.floorDiv(event.x - INSET, PITCH);
        int row = Math.floorDiv(event.y - INSET, PITCH);
        boolean inCell = event.x - cellX(column) < BookmarkIconRaster.CHOICE
                && event.y - cellY(row) < BookmarkIconRaster.CHOICE;
        if (!inCell) {
            return;
        }
        int index = grid.indexAt(column, row);
        if (index >= 0) {
            gridCanvas.setFocus();
            choose(index);
        }
    }

    /** The arrow keys choose the color of the next cell in their direction. */
    private void onGridKey(Event event) {
        BookmarkColorGrid.Cell cell = grid.cells().get(chosen);
        int column = cell.column();
        int row = cell.row();
        switch (event.keyCode) {
            case SWT.ARROW_LEFT -> column--;
            case SWT.ARROW_RIGHT -> column++;
            case SWT.ARROW_UP -> row--;
            case SWT.ARROW_DOWN -> row++;
            default -> {
                return;
            }
        }
        event.doit = false;
        int index = grid.indexAt(column, row);
        if (index >= 0) {
            choose(index);
        }
    }

    /** Tab, Enter and Escape keep their dialog roles; the arrows stay with the grid. */
    private static void onGridTraverse(Event event) {
        switch (event.detail) {
            case SWT.TRAVERSE_TAB_NEXT, SWT.TRAVERSE_TAB_PREVIOUS, SWT.TRAVERSE_RETURN, SWT.TRAVERSE_ESCAPE -> {
                event.doit = true;
            }
            case SWT.TRAVERSE_ARROW_NEXT, SWT.TRAVERSE_ARROW_PREVIOUS -> {
                event.doit = false;
            }
            default -> {
                // the platform decides
            }
        }
    }

    private void choose(int index) {
        if (index == chosen) {
            return;
        }
        chosen = index;
        gridCanvas.setData(CHOSEN_KEY, chosen);
        gridCanvas.redraw();
        redraw(preview);
    }

    /** The bookmark as the results table shows it: a chip of the name in the chosen color. */
    private void paintPreview(Event event) {
        BookmarkChips.paint(event.gc, preview.getClientArea(),
                List.of(new BookmarkChips.Chip(nameText.getText(), chosenColor())), this::colorOf);
    }

    private Color colorOf(int rgb) {
        return colors.computeIfAbsent(rgb & 0xFFFFFF,
                value -> new Color((value >> 16) & 0xFF, (value >> 8) & 0xFF, value & 0xFF));
    }

    private static void redraw(Control control) {
        if (control != null && !control.isDisposed()) {
            control.redraw();
        }
    }

    private void disposeResources() {
        if (icons != null) {
            icons.dispose();
        }
        for (Color color : colors.values()) {
            color.dispose();
        }
        colors.clear();
    }
}
