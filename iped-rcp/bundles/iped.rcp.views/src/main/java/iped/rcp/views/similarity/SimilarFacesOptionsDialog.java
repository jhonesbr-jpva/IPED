package iped.rcp.views.similarity;

import java.util.List;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.graphics.Region;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Spinner;

import iped.rcp.core.filters.ReferenceFaces;
import iped.rcp.core.filters.SimilarityFilters.FaceOptions;
import iped.rcp.core.i18n.Messages;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.common.SwtImageData;

/**
 * The options of a similar faces search, asked before the search (task T174,
 * inventory SI-05): the legacy {@code SimilarFacesOptionsDialog} in JFace,
 * modal, titled as the menu ({@code MenuClass.FindSimilarFaces}).
 *
 * <ul>
 * <li>the minimum score, 1 to 100 in steps of 5, opening with the score of
 * the last search of the process (50 at first);</li>
 * <li>with more than one face: the modes "at least one selected face" (OR)
 * and "all selected faces" (AND), enabled with more than one face selected,
 * the count of the selected faces, the hint to click the faces and, left of
 * OK and Cancel, "All" and "None";</li>
 * <li>the image of the reference ({@link ReferenceFaces}), when one decodes,
 * fitted to the dialog (at most twice its size) with each face in a rounded
 * rectangle — red when selected, gray when not — and everything but the
 * selected faces lightened; with more than one face a click on a face
 * selects it or leaves it out;</li>
 * <li>OK needs a selected face and gives the choice ({@link #getChoice()});
 * Cancel, Escape and closing give none.</li>
 * </ul>
 * The labels are the legacy texts ({@code FaceSimilarity.*}). The picture
 * keeps where its faces are and which are selected in its data
 * ({@link #SCREEN_FACES_KEY}, {@link #SELECTED_KEY}), for the SWTBot tests.
 */
public class SimilarFacesOptionsDialog extends Dialog {

    /** SWTBot id of the minimum score spinner. */
    public static final String SCORE_WIDGET_ID = "iped.rcp.views.similarity.faces.score";

    /** SWTBot id of the radio of the OR mode (at least one selected face). */
    public static final String OR_WIDGET_ID = "iped.rcp.views.similarity.faces.or";

    /** SWTBot id of the radio of the AND mode (all selected faces). */
    public static final String AND_WIDGET_ID = "iped.rcp.views.similarity.faces.and";

    /** SWTBot id of the count of the selected faces. */
    public static final String COUNT_WIDGET_ID = "iped.rcp.views.similarity.faces.count";

    /** SWTBot id of the hint to click the faces. */
    public static final String HINT_WIDGET_ID = "iped.rcp.views.similarity.faces.hint";

    /** SWTBot id of the picture of the reference. */
    public static final String PICTURE_WIDGET_ID = "iped.rcp.views.similarity.faces.picture";

    /** SWTBot id of "All". */
    public static final String ALL_WIDGET_ID = "iped.rcp.views.similarity.faces.all";

    /** SWTBot id of "None". */
    public static final String NONE_WIDGET_ID = "iped.rcp.views.similarity.faces.none";

    /**
     * Data key of the picture: where the faces are on it, as last laid out
     * ({@code double[][]}, the x, y, width and height of each face, in points).
     */
    public static final String SCREEN_FACES_KEY = "iped.rcp.views.similarity.faces.screen";

    /** Data key of the picture: the selected faces ({@code int[]}, ascending). */
    public static final String SELECTED_KEY = "iped.rcp.views.similarity.faces.selected";

    private static final int ALL_ID = IDialogConstants.CLIENT_ID + 1;
    private static final int NONE_ID = IDialogConstants.CLIENT_ID + 2;

    /** Smallest size of the dialog (legacy {@code setMinimumSize(320, 240)}). */
    private static final int MIN_WIDTH = 320;
    private static final int MIN_HEIGHT = 240;

    /** Segments of the polygon of each rounded corner of a selected face, cut out of the lightening. */
    private static final int CORNER_STEPS = 4;

    // the legacy colors: alpha of the lightening, of the halo and of the outline
    private static final int OVERLAY_ALPHA = 80;
    private static final int HALO_ALPHA = 120;
    private static final int HALO_WIDTH = 4;
    private static final int OUTLINE_ALPHA = 200;
    private static final int OUTLINE_WIDTH = 2;
    private static final int OPAQUE = 255;

    private final ReferenceFaces reference;
    private final FaceOptions initial;
    private final FaceSelection selection;

    private Spinner scoreSpinner;
    private Button orButton;
    private Button andButton;
    private Label countLabel;
    private Canvas picture;
    private Image image;
    private Color selectedColor;
    private Color unselectedColor;
    private List<FaceSelection.ScreenFace> screenFaces = List.of();

    /** Where button 1 went down on the picture, until it goes up. */
    private Point pressed;

    private FaceOptions choice;

    /**
     * @param reference
     *            the image and the faces of the reference
     * @param initial
     *            the minimum score and the mode the dialog opens with (the
     *            faces start all selected)
     */
    public SimilarFacesOptionsDialog(Shell parentShell, ReferenceFaces reference, FaceOptions initial) {
        super(parentShell);
        this.reference = reference;
        this.initial = initial;
        this.selection = new FaceSelection(reference.faces().size());
    }

    /** The options chosen on OK, or {@code null} when the dialog was canceled. */
    public FaceOptions getChoice() {
        return choice;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(legacy("MenuClass.FindSimilarFaces"));
        shell.setMinimumSize(MIN_WIDTH, MIN_HEIGHT);
    }

    @Override
    protected boolean isResizable() {
        return true;
    }

    @Override
    protected Point getInitialSize() {
        Point size = super.getInitialSize();
        return new Point(Math.max(MIN_WIDTH, size.x), Math.max(MIN_HEIGHT, size.y));
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.addListener(SWT.Dispose, event -> disposeResources());

        Composite input = new Composite(area, SWT.NONE);
        GridLayout inputLayout = new GridLayout(2, false);
        inputLayout.marginWidth = 0;
        inputLayout.marginHeight = 0;
        input.setLayout(inputLayout);
        input.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Label scoreLabel = new Label(input, SWT.NONE);
        scoreLabel.setText(legacy("FaceSimilarity.MinScore") + ":  ");
        scoreSpinner = new Spinner(input, SWT.BORDER);
        scoreSpinner.setValues(initial.minScore(), FaceOptions.MIN_SCORE, FaceOptions.MAX_SCORE, 0,
                FaceOptions.SCORE_STEP, FaceOptions.SCORE_STEP * 2);
        scoreSpinner.setData(SearchBarPart.SWTBOT_KEY, SCORE_WIDGET_ID);

        if (selection.choosable()) {
            orButton = radio(area, legacy("FaceSimilarity.ModeOR"), OR_WIDGET_ID,
                    initial.mode() == FaceOptions.OR);
            andButton = radio(area, legacy("FaceSimilarity.ModeAND"), AND_WIDGET_ID,
                    initial.mode() == FaceOptions.AND);
            Composite multi = new Composite(area, SWT.NONE);
            GridLayout multiLayout = new GridLayout(2, true);
            multiLayout.marginWidth = 0;
            multiLayout.marginHeight = 0;
            multi.setLayout(multiLayout);
            multi.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            countLabel = new Label(multi, SWT.NONE);
            countLabel.setData(SearchBarPart.SWTBOT_KEY, COUNT_WIDGET_ID);
            countLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            Label hint = new Label(multi, SWT.RIGHT);
            hint.setText("(" + legacy("FaceSimilarity.ClickToSelect") + ")");
            hint.setData(SearchBarPart.SWTBOT_KEY, HINT_WIDGET_ID);
            hint.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        }

        if (reference.image() != null) {
            image = new Image(area.getDisplay(), SwtImageData.toImageData(reference.image()));
            selectedColor = new Color(area.getDisplay(), 255, 0, 0);
            unselectedColor = new Color(area.getDisplay(), 128, 128, 128);
            picture = new Canvas(area, SWT.DOUBLE_BUFFERED);
            picture.setData(SearchBarPart.SWTBOT_KEY, PICTURE_WIDGET_ID);
            int[] size = FaceSelection.preferredSize(reference.image().width(), reference.image().height());
            GridData pictureData = new GridData(SWT.FILL, SWT.FILL, true, true);
            pictureData.widthHint = size[0];
            pictureData.heightHint = size[1];
            picture.setLayoutData(pictureData);
            picture.addListener(SWT.Paint, this::paint);
            picture.addListener(SWT.Resize, event -> layoutFaces(fit()));
            picture.addListener(SWT.MouseDown, event -> pressed = event.button == 1 ? new Point(event.x, event.y)
                    : null);
            picture.addListener(SWT.MouseUp, this::onRelease);
        }
        update();
        return area;
    }

    private static Button radio(Composite parent, String text, String widgetId, boolean selected) {
        Button button = new Button(parent, SWT.RADIO);
        button.setText(text);
        button.setSelection(selected);
        button.setData(SearchBarPart.SWTBOT_KEY, widgetId);
        return button;
    }

    /** "All" and "None" left of OK and Cancel, when the faces can be chosen (legacy bottom panel). */
    @Override
    protected Control createButtonBar(Composite parent) {
        if (!selection.choosable()) {
            return super.createButtonBar(parent);
        }
        Composite bar = new Composite(parent, SWT.NONE);
        GridLayout barLayout = new GridLayout(2, false);
        barLayout.marginWidth = 0;
        barLayout.marginHeight = 0;
        barLayout.horizontalSpacing = 0;
        bar.setLayout(barLayout);
        bar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        bar.setFont(parent.getFont());

        Composite allNone = new Composite(bar, SWT.NONE);
        GridLayout allNoneLayout = new GridLayout(0, true); // createButton adds the columns
        allNoneLayout.marginWidth = convertHorizontalDLUsToPixels(IDialogConstants.HORIZONTAL_MARGIN);
        allNoneLayout.marginHeight = convertVerticalDLUsToPixels(IDialogConstants.VERTICAL_MARGIN);
        allNoneLayout.horizontalSpacing = convertHorizontalDLUsToPixels(IDialogConstants.HORIZONTAL_SPACING);
        allNone.setLayout(allNoneLayout);
        allNone.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, true, false));
        allNone.setFont(parent.getFont());
        createButton(allNone, ALL_ID, legacy("FaceSimilarity.All"), false).setData(SearchBarPart.SWTBOT_KEY,
                ALL_WIDGET_ID);
        createButton(allNone, NONE_ID, legacy("FaceSimilarity.None"), false).setData(SearchBarPart.SWTBOT_KEY,
                NONE_WIDGET_ID);

        super.createButtonBar(bar);
        return bar;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, legacy("Ok"), true);
        createButton(parent, IDialogConstants.CANCEL_ID, legacy("Cancel"), false);
        update();
    }

    @Override
    protected void buttonPressed(int buttonId) {
        if (buttonId == ALL_ID) {
            selection.selectAll();
            update();
        } else if (buttonId == NONE_ID) {
            selection.selectNone();
            update();
        } else {
            super.buttonPressed(buttonId);
        }
    }

    @Override
    protected void okPressed() {
        if (!selection.okEnabled()) {
            return;
        }
        // legacy: with one face or none the modes are not shown and the mode stays as it was
        int mode = orButton == null ? initial.mode()
                : orButton.getSelection() ? FaceOptions.OR : FaceOptions.AND;
        choice = new FaceOptions(scoreSpinner.getSelection(), mode, selection.selected());
        super.okPressed();
    }

    /**
     * A click on the picture — button 1 down and up on the same face — selects
     * that face or leaves it out, when the faces can be chosen (legacy
     * {@code mouseClicked}).
     */
    private void onRelease(Event event) {
        Point press = pressed;
        pressed = null;
        if (event.button != 1 || press == null || !selection.choosable()) {
            return;
        }
        int face = FaceSelection.faceAt(screenFaces, press.x, press.y);
        if (face >= 0 && face == FaceSelection.faceAt(screenFaces, event.x, event.y) && selection.toggle(face)) {
            update();
        }
    }

    /** The legacy {@code update}: the count, OK, the modes and the picture follow the selection. */
    private void update() {
        if (countLabel != null && !countLabel.isDisposed()) {
            countLabel.setText(selection.countText(legacy("FaceSimilarity.SelectedFaces")));
        }
        Button ok = getButton(IDialogConstants.OK_ID);
        if (ok != null && !ok.isDisposed()) {
            ok.setEnabled(selection.okEnabled());
        }
        if (orButton != null && !orButton.isDisposed()) {
            orButton.setEnabled(selection.modesEnabled());
            andButton.setEnabled(selection.modesEnabled());
        }
        if (picture != null && !picture.isDisposed()) {
            picture.setData(SELECTED_KEY, selection.selected().stream().mapToInt(Integer::intValue).toArray());
            picture.redraw();
        }
    }

    /** The fit of the image on the picture as it is now. */
    private FaceSelection.Fit fit() {
        Rectangle area = picture.getClientArea();
        return FaceSelection.fit(area.width, area.height, reference.image().width(), reference.image().height());
    }

    /** Places the faces on the picture for {@code fit} and publishes them in its data. */
    private void layoutFaces(FaceSelection.Fit fit) {
        if (picture.isDisposed()) {
            return;
        }
        screenFaces = FaceSelection.screenFaces(fit, reference.faces());
        double[][] published = new double[screenFaces.size()][];
        for (int i = 0; i < published.length; i++) {
            FaceSelection.ScreenFace face = screenFaces.get(i);
            published[i] = new double[] { face.x(), face.y(), face.width(), face.height() };
        }
        picture.setData(SCREEN_FACES_KEY, published);
    }

    /**
     * Paints the picture as the legacy {@code paintComponent}: the image,
     * everything but the selected faces lightened with white, and each face
     * outlined over a white halo.
     */
    private void paint(Event event) {
        FaceSelection.Fit fit = fit();
        layoutFaces(fit);
        if (!fit.visible()) {
            return;
        }
        GC gc = event.gc;
        Color white = picture.getDisplay().getSystemColor(SWT.COLOR_WHITE);
        gc.setAntialias(SWT.ON);
        gc.setInterpolation(SWT.HIGH);
        Rectangle bounds = image.getBounds();
        gc.drawImage(image, 0, 0, bounds.width, bounds.height, fit.x(), fit.y(), fit.width(), fit.height());

        Region lightened = new Region(picture.getDisplay());
        try {
            lightened.add(fit.x(), fit.y(), fit.width(), fit.height());
            for (int i = 0; i < screenFaces.size(); i++) {
                if (selection.isSelected(i)) {
                    lightened.subtract(FaceSelection.polygon(screenFaces.get(i), CORNER_STEPS));
                }
            }
            gc.setClipping(lightened);
            gc.setAlpha(OVERLAY_ALPHA);
            gc.setBackground(white);
            gc.fillRectangle(fit.x(), fit.y(), fit.width(), fit.height());
        } finally {
            gc.setClipping((Rectangle) null);
            lightened.dispose();
        }

        for (int i = 0; i < screenFaces.size(); i++) {
            FaceSelection.ScreenFace face = screenFaces.get(i);
            int x = (int) Math.round(face.x());
            int y = (int) Math.round(face.y());
            int width = (int) Math.round(face.width());
            int height = (int) Math.round(face.height());
            gc.setLineWidth(HALO_WIDTH);
            gc.setAlpha(HALO_ALPHA);
            gc.setForeground(white);
            gc.drawRoundRectangle(x, y, width, height, FaceSelection.ARC, FaceSelection.ARC);
            gc.setLineWidth(OUTLINE_WIDTH);
            gc.setAlpha(OUTLINE_ALPHA);
            gc.setForeground(selection.isSelected(i) ? selectedColor : unselectedColor);
            gc.drawRoundRectangle(x, y, width, height, FaceSelection.ARC, FaceSelection.ARC);
        }
        gc.setAlpha(OPAQUE);
    }

    private void disposeResources() {
        if (image != null) {
            image.dispose();
        }
        if (selectedColor != null) {
            selectedColor.dispose();
        }
        if (unselectedColor != null) {
            unselectedColor.dispose();
        }
    }

    /** A legacy text, formatted as the legacy formats every text ({@code d''ouvrir} in French). */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }
}
