package iped.rcp.viewers.image;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.LineAttributes;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.RGBA;

import iped.data.IItem;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.image.ImageSize;

/**
 * Face rectangles of the image viewers (task T132, inventory VW-03 and VW-12):
 * the faces of a similar-faces search in red, and, with "highlight faces" on,
 * the faces the recognition found in green, or in the color of their estimated
 * age when every face has an age label ({@code ImageViewer.drawRectangles} and
 * {@code applyHighlightFaces}).
 *
 * <p>
 * The legacy viewer burned the rectangles into the bitmap before rotating and
 * filtering it; here they are kept in the coordinates of the decoded image and
 * drawn by the {@code GC} over the shown image, following the frame
 * rearrangement of a video mosaic, the rotation and the zoom — visually the
 * same rectangles, in their colors even over the gray or blurred image.
 *
 * <p>
 * A location is the text {@code [top, right, bottom, left]} in pixels of the
 * original image, prefixed with {@link #HIGHLIGHT_LOCATION}; it is scaled by
 * the ratio between the larger sides of the decoded and the original images.
 */
public final class FaceOverlay {

    /**
     * Prefix of a face location among the highlight terms: the literal value of
     * the legacy {@code ImageViewer.HIGHLIGHT_LOCATION}, redefined here because
     * referencing it would load the Swing viewer (FR-031).
     */
    public static final String HIGHLIGHT_LOCATION = "iped.viewers.ImageViewerHighlightLocation:"; //$NON-NLS-1$

    /** Age labels of the age estimation, in the legacy menu order. */
    static final List<String> AGE_OPTIONS = List.of("Child", "Teenager", "Adult", "MiddleAge", "Aged"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    /** Faces of a similar-faces search ({@code rectColorMainFacesInTerms}). */
    static final RGBA SIMILAR_FACE = new RGBA(255, 0, 0, 200);
    /** Faces of the recognition without age labels ({@code rectColorMainFacesOthers}). */
    static final RGBA DETECTED_FACE = new RGBA(0, 255, 0, 200);
    /** Halo drawn under every rectangle, twice as wide ({@code rectColorBack}). */
    static final RGBA HALO = new RGBA(255, 255, 255, 50);

    /** Color of each age label ({@code ageRectangleColors}). */
    static RGBA ageColor(String age) {
        return switch (age) {
            case "Child" -> new RGBA(255, 153, 204, 255); //$NON-NLS-1$
            case "Teenager" -> new RGBA(255, 165, 0, 200); //$NON-NLS-1$
            case "Adult" -> new RGBA(0, 0, 255, 200); //$NON-NLS-1$
            case "MiddleAge" -> new RGBA(0, 255, 255, 200); //$NON-NLS-1$
            case "Aged" -> new RGBA(255, 255, 0, 200); //$NON-NLS-1$
            default -> DETECTED_FACE;
        };
    }

    /**
     * One rectangle in the coordinates of the decoded image (before the mosaic
     * rearrangement and the rotation).
     */
    record Box(double left, double top, double right, double bottom, RGBA color) {
    }

    /**
     * How the decoded image became the shown one: the rearrangement of its
     * frames (null for none), its rotation in quarter turns clockwise, and the
     * size of the shown image (the blur shrinks it to at most 512 pixels).
     */
    public record Placement(int decodedWidth, int decodedHeight, VideoMosaic.Layout mosaic, int rotation, int shownWidth,
            int shownHeight) {
    }

    private FaceOverlay() {
    }

    /**
     * Highlight terms of the faces of {@code item} that match a face of the
     * similar-faces reference (task T094): each location of
     * {@link SimilarityFilters#similarFaceLocations} prefixed with
     * {@link #HIGHLIGHT_LOCATION}, the terms the legacy {@code FileProcessor}
     * added to the highlights ({@code FileProcessor.java:178-183}). Empty
     * without a reference. Any thread.
     */
    public static List<String> similarFaceTerms(IItem reference, IItem item) {
        List<String> terms = new ArrayList<>();
        for (String location : SimilarityFilters.similarFaceLocations(reference, item)) {
            terms.add(HIGHLIGHT_LOCATION + location);
        }
        return terms;
    }

    /**
     * Stroke width of the rectangles in pixels of the decoded image: 0.5 % of
     * its smaller side, at least 2.
     */
    static int strokeWidth(int width, int height) {
        return Math.max(2, Math.min(width, height) / 200);
    }

    /**
     * Ratio between the decoded and the original image ({@code ImageViewer.getZoom}),
     * or 0 when the original dimensions are unknown.
     */
    static double scale(ImageSize original, int decodedWidth, int decodedHeight) {
        if (original == null) {
            return 0;
        }
        int originalMax = original.maxSide();
        int decodedMax = Math.max(decodedWidth, decodedHeight);
        if (originalMax == 0 || decodedMax == 0) {
            return 0;
        }
        return decodedMax / (double) originalMax;
    }

    /**
     * Rectangles of the locations among {@code highlights} in {@code color};
     * {@code expanded} grows them by the stroke width, as the legacy viewer did
     * for the faces of a similar-faces search.
     */
    static List<Box> boxes(Collection<String> highlights, double scale, int stroke, RGBA color, boolean expanded) {
        List<Box> boxes = new ArrayList<>();
        if (highlights == null || scale <= 0) {
            return boxes;
        }
        for (String text : highlights) {
            double[] location = parse(text);
            if (location == null) {
                continue;
            }
            double top = location[0] * scale;
            double right = location[1] * scale;
            double bottom = location[2] * scale;
            double left = location[3] * scale;
            if (expanded) {
                top = Math.max(0, top - stroke);
                left = Math.max(0, left - stroke);
                right += stroke;
                bottom += stroke;
            }
            boxes.add(new Box(left, top, right, bottom, color));
        }
        return boxes;
    }

    /**
     * The rectangles of the detected faces with "highlight faces" on: by age
     * color for the selected ages when every face has an age label, else all in
     * green ({@code ImageViewer.applyHighlightFaces}).
     */
    static List<Box> detectedBoxes(List<String> locations, List<String> ageLabels, Set<String> selectedAges,
            double scale, int stroke) {
        if (locations.isEmpty()) {
            return List.of();
        }
        if (ageLabels.size() == locations.size()) {
            List<Box> boxes = new ArrayList<>();
            for (String age : AGE_OPTIONS) {
                if (!selectedAges.contains(age)) {
                    continue;
                }
                List<String> ageLocations = new ArrayList<>();
                for (int i = 0; i < ageLabels.size(); i++) {
                    if (age.equals(ageLabels.get(i))) {
                        ageLocations.add(locations.get(i));
                    }
                }
                boxes.addAll(boxes(ageLocations, scale, stroke, ageColor(age), false));
            }
            return boxes;
        }
        return boxes(locations, scale, stroke, DETECTED_FACE, false);
    }

    /** {@code [top, right, bottom, left]} of a prefixed location, or null when the text is not one. */
    static double[] parse(String text) {
        if (text == null || !text.startsWith(HIGHLIGHT_LOCATION + "[") || !text.endsWith("]")) { //$NON-NLS-1$ //$NON-NLS-2$
            return null;
        }
        String[] values = text.substring(HIGHLIGHT_LOCATION.length() + 1, text.length() - 1).split(", "); //$NON-NLS-1$
        if (values.length < 4) {
            return null;
        }
        try {
            return new double[] { Integer.parseInt(values[0].trim()), Integer.parseInt(values[1].trim()),
                    Integer.parseInt(values[2].trim()), Integer.parseInt(values[3].trim()) };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * {@code box} in the pixels of the shown image: moved with its frame of a
     * rearranged mosaic (null when that frame is not shown), rotated by quarter
     * turns clockwise as {@code ImageUtil.rotate}, then scaled to the shown
     * size.
     *
     * @return {left, top, right, bottom}, or null
     */
    static double[] place(Box box, Placement placement) {
        double left = box.left();
        double top = box.top();
        double right = box.right();
        double bottom = box.bottom();
        int width = placement.decodedWidth();
        int height = placement.decodedHeight();
        VideoMosaic.Layout mosaic = placement.mosaic();
        if (mosaic != null) {
            int[] offset = mosaic.offsetOf((left + right) / 2, (top + bottom) / 2);
            if (offset == null) {
                return null;
            }
            left += offset[0];
            right += offset[0];
            top += offset[1];
            bottom += offset[1];
            width = mosaic.width();
            height = mosaic.height();
        }
        double[] rect = switch (placement.rotation()) {
            // (x, y) -> (height - y, x)
            case 1 -> new double[] { height - bottom, left, height - top, right };
            // (x, y) -> (width - x, height - y)
            case 2 -> new double[] { width - right, height - bottom, width - left, height - top };
            // (x, y) -> (y, width - x)
            case 3 -> new double[] { top, width - right, bottom, width - left };
            default -> new double[] { left, top, right, bottom };
        };
        int rotatedWidth = placement.rotation() % 2 == 1 ? height : width;
        int rotatedHeight = placement.rotation() % 2 == 1 ? width : height;
        double sx = placement.shownWidth() / (double) rotatedWidth;
        double sy = placement.shownHeight() / (double) rotatedHeight;
        return new double[] { rect[0] * sx, rect[1] * sy, rect[2] * sx, rect[3] * sy };
    }

    /** Ratio between the shown image and the decoded one, which scales the stroke. */
    static double shownScale(Placement placement) {
        VideoMosaic.Layout mosaic = placement.mosaic();
        int width = mosaic != null ? mosaic.width() : placement.decodedWidth();
        int height = mosaic != null ? mosaic.height() : placement.decodedHeight();
        int rotatedWidth = placement.rotation() % 2 == 1 ? height : width;
        return placement.shownWidth() / (double) rotatedWidth;
    }

    /**
     * Draws the rectangles over the shown image: rounded corners of four times
     * the stroke, a white halo of twice the stroke under each one, all scaled
     * by {@code zoom} from the pixels of the shown image and offset by
     * ({@code dx}, {@code dy}). UI thread.
     */
    static void paint(GC gc, List<Box> boxes, Placement placement, int stroke, double zoom, double dx, double dy) {
        if (boxes.isEmpty()) {
            return;
        }
        int oldAlpha = gc.getAlpha();
        int oldAntialias = gc.getAntialias();
        LineAttributes oldLine = gc.getLineAttributes();
        Color oldForeground = gc.getForeground();
        gc.setAntialias(SWT.ON);
        double strokeZoom = zoom * shownScale(placement);
        float mainWidth = (float) Math.max(1, stroke * strokeZoom);
        float arc = (float) (4 * stroke * strokeZoom);
        try {
            for (Box box : boxes) {
                double[] rect = place(box, placement);
                if (rect == null) {
                    continue;
                }
                int x = (int) Math.round(dx + rect[0] * zoom);
                int y = (int) Math.round(dy + rect[1] * zoom);
                int w = (int) Math.round((rect[2] - rect[0]) * zoom);
                int h = (int) Math.round((rect[3] - rect[1]) * zoom);
                stroke(gc, HALO, 2 * mainWidth, x, y, w, h, arc);
                stroke(gc, box.color(), mainWidth, x, y, w, h, arc);
            }
        } finally {
            gc.setForeground(oldForeground);
            gc.setLineAttributes(oldLine);
            gc.setAntialias(oldAntialias);
            gc.setAlpha(oldAlpha);
        }
    }

    private static void stroke(GC gc, RGBA rgba, float width, int x, int y, int w, int h, float arc) {
        Color color = new Color(gc.getDevice(), new RGB(rgba.rgb.red, rgba.rgb.green, rgba.rgb.blue));
        try {
            gc.setForeground(color);
            gc.setAlpha(rgba.alpha);
            gc.setLineAttributes(new LineAttributes(width, SWT.CAP_FLAT, SWT.JOIN_MITER));
            int arcSize = Math.round(arc);
            gc.drawRoundRectangle(x, y, w, h, arcSize, arcSize);
        } finally {
            color.dispose();
        }
    }
}
