package iped.rcp.viewers.image;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGBA;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.part.AbstractViewerPart;

/**
 * Age filter of the face rectangles (task T132, inventory VW-03): the popup of
 * the legacy "Age ▾" button ({@code ImageViewer.createAgeSelectionToolBarButton}),
 * one check box per age label with the color of its rectangles. Every age is
 * selected at start, and the selection is shared by the image viewers of the
 * application, as the legacy static set was.
 *
 * <p>
 * UI thread only.
 */
final class AgeFilterMenu {

    /** Catalog of the legacy viewer texts. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$
    /** SWTBot id prefix of the check boxes: the age label follows. */
    static final String AGE_CHECK_ID_PREFIX = "iped.rcp.viewers.image.age."; //$NON-NLS-1$

    private static final Set<String> SELECTED = new LinkedHashSet<>(FaceOverlay.AGE_OPTIONS);
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private static final int SWATCH_SIZE = 15;

    private AgeFilterMenu() {
    }

    /** The selected age labels (a copy). */
    static synchronized Set<String> selectedAges() {
        return Set.copyOf(SELECTED);
    }

    /** Selects or deselects an age label and tells the listeners. */
    static void setSelected(String age, boolean selected) {
        synchronized (AgeFilterMenu.class) {
            if (selected ? !SELECTED.add(age) : !SELECTED.remove(age)) {
                return;
            }
        }
        for (Runnable listener : LISTENERS) {
            listener.run();
        }
    }

    /**
     * Subscribes to selection changes.
     *
     * @return the unsubscriber
     */
    static Runnable addListener(Runnable listener) {
        LISTENERS.add(listener);
        return () -> LISTENERS.remove(listener);
    }

    /** Text of the button that opens the popup ({@code ImageViewer.AgeSelectionOptionTitle} and a down arrow). */
    static String buttonText() {
        return Messages.getString(VIEWER_BUNDLE, "ImageViewer.AgeSelectionOptionTitle") + " ▾"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Opens the popup under {@code anchor} (screen coordinates of its bottom
     * left corner); it closes when it loses the focus.
     */
    static Shell open(Control owner, Point anchor) {
        Shell popup = new Shell(owner.getShell(), SWT.ON_TOP | SWT.TOOL | SWT.NO_TRIM);
        GridLayout layout = new GridLayout(2, false);
        layout.marginWidth = 6;
        layout.marginHeight = 4;
        layout.horizontalSpacing = 5;
        popup.setLayout(layout);
        Set<String> selected = selectedAges();
        for (String age : FaceOverlay.AGE_OPTIONS) {
            Canvas swatch = new Canvas(popup, SWT.NONE);
            swatch.setLayoutData(new GridData(SWATCH_SIZE, SWATCH_SIZE));
            RGBA rgba = FaceOverlay.ageColor(age);
            swatch.addListener(SWT.Paint, event -> {
                Color fill = new Color(event.display, rgba.rgb);
                try {
                    Rectangle area = swatch.getClientArea();
                    event.gc.setBackground(fill);
                    event.gc.fillRectangle(area);
                    event.gc.setForeground(event.display.getSystemColor(SWT.COLOR_BLACK));
                    event.gc.drawRectangle(0, 0, area.width - 1, area.height - 1);
                } finally {
                    fill.dispose();
                }
            });
            Button check = new Button(popup, SWT.CHECK);
            check.setText(Messages.getString(VIEWER_BUNDLE, "ImageViewer.AgeSelectionOption." + age)); //$NON-NLS-1$
            check.setSelection(selected.contains(age));
            check.setData(AbstractViewerPart.SWTBOT_KEY, AGE_CHECK_ID_PREFIX + age);
            check.addListener(SWT.Selection, event -> setSelected(age, check.getSelection()));
        }
        popup.pack();
        popup.setLocation(anchor);
        popup.addListener(SWT.Deactivate, event -> popup.getDisplay().asyncExec(() -> {
            if (!popup.isDisposed()) {
                popup.dispose();
            }
        }));
        popup.open();
        return popup;
    }
}
