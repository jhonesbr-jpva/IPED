package iped.rcp.viewers.hex;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Layout;

/**
 * Layout of the position bar of the hex viewer (task T268, inventory VW-02).
 * The legacy bar is a {@code BorderLayout} with the position and the charset
 * against its left edge ({@code WEST}) and the search result and "Options"
 * against its right edge ({@code EAST}, {@code HexViewerPlus.java:318-351}),
 * so the button stays at the right edge of the viewer.
 *
 * <p>
 * The children of the bar, in their order, are the controls of the left group,
 * then the search result, then the "Options" button. The left group starts at
 * the left edge, each control at the width of its {@link Width} data or at its
 * preferred width; the button ends at the right edge, at its preferred width;
 * the search result takes the room between them, so it shrinks first when the
 * bar narrows. When the left group and the button no longer fit side by side,
 * the bar wraps: the result and the button go to a second row, the button
 * again against the right edge. The control order does not change.
 *
 * <p>
 * UI thread only, as every SWT layout.
 */
final class PositionBarLayout extends Layout {

    /**
     * Fixed width of a control of the bar, the width hint of its
     * {@code computeSize} (as the {@code widthHint} of a {@code GridData}).
     */
    record Width(int hint) {
    }

    private final int margin;
    private final int spacing;

    /**
     * @param margin  room around the controls, in points
     * @param spacing room between two controls and between the two rows, in points
     */
    PositionBarLayout(int margin, int spacing) {
        this.margin = margin;
        this.spacing = spacing;
    }

    /** Preferred sizes of the children: the left group, the search result and the button. */
    private record Sizes(Point[] left, Point result, Point button) {

        int leftWidth(int spacing) {
            int width = 0;
            for (int i = 0; i < left.length; i++) {
                width += left[i].x + (i > 0 ? spacing : 0);
            }
            return width;
        }

        int leftHeight() {
            int height = 0;
            for (Point size : left) {
                height = Math.max(height, size.y);
            }
            return height;
        }

        int rightHeight() {
            return Math.max(result.y, button.y);
        }
    }

    private static Point size(Control control, boolean flushCache) {
        int hint = control.getLayoutData() instanceof Width width ? width.hint() : SWT.DEFAULT;
        return control.computeSize(hint, SWT.DEFAULT, flushCache);
    }

    /** The preferred sizes, or {@code null} for a bar without a result and a button. */
    private static Sizes sizes(Composite composite, boolean flushCache) {
        Control[] children = composite.getChildren();
        if (children.length < 2) {
            return null;
        }
        Point[] left = new Point[children.length - 2];
        for (int i = 0; i < left.length; i++) {
            left[i] = size(children[i], flushCache);
        }
        return new Sizes(left, size(children[children.length - 2], flushCache),
                size(children[children.length - 1], flushCache));
    }

    /** Whether a bar of {@code width} points wraps: the left group and the button do not fit side by side. */
    private boolean wraps(Sizes sizes, int width) {
        int leftWidth = sizes.leftWidth(spacing);
        int beside = leftWidth + (leftWidth > 0 ? spacing : 0) + sizes.button().x;
        return width - 2 * margin < beside;
    }

    @Override
    protected Point computeSize(Composite composite, int wHint, int hHint, boolean flushCache) {
        Sizes sizes = sizes(composite, flushCache);
        if (sizes == null) {
            return new Point(wHint == SWT.DEFAULT ? 2 * margin : wHint, hHint == SWT.DEFAULT ? 2 * margin : hHint);
        }
        int leftWidth = sizes.leftWidth(spacing);
        int preferred = 2 * margin + leftWidth + (leftWidth > 0 ? spacing : 0) + sizes.result().x + spacing
                + sizes.button().x;
        int width = wHint == SWT.DEFAULT ? preferred : wHint;
        int height;
        if (wHint != SWT.DEFAULT && wraps(sizes, wHint)) {
            height = 2 * margin + sizes.leftHeight() + spacing + sizes.rightHeight();
        } else {
            height = 2 * margin + Math.max(sizes.leftHeight(), sizes.rightHeight());
        }
        return new Point(width, hHint == SWT.DEFAULT ? height : hHint);
    }

    @Override
    protected void layout(Composite composite, boolean flushCache) {
        Sizes sizes = sizes(composite, flushCache);
        if (sizes == null) {
            return;
        }
        Control[] children = composite.getChildren();
        Rectangle area = composite.getClientArea();
        int top = area.y + margin;
        boolean wraps = wraps(sizes, area.width);
        int leftHeight = sizes.leftHeight();
        int firstRow = wraps ? leftHeight : Math.max(leftHeight, sizes.rightHeight());
        int x = area.x + margin;
        for (int i = 0; i < sizes.left().length; i++) {
            Point size = sizes.left()[i];
            children[i].setBounds(x, top + (firstRow - size.y) / 2, size.x, size.y);
            x += size.x + spacing;
        }
        int rightTop = wraps ? top + leftHeight + spacing : top;
        int rightRow = wraps ? sizes.rightHeight() : firstRow;
        int resultLeft = wraps ? area.x + margin : x;
        Point button = sizes.button();
        // the button ends at the right edge; only a bar narrower than the button itself cuts it
        int buttonX = Math.max(area.x + margin, area.x + area.width - margin - button.x);
        children[children.length - 1].setBounds(buttonX, rightTop + (rightRow - button.y) / 2, button.x, button.y);
        Point result = sizes.result();
        children[children.length - 2].setBounds(resultLeft, rightTop + (rightRow - result.y) / 2,
                Math.max(0, buttonX - spacing - resultLeft), result.y);
    }
}
