package iped.rcp.views.similarity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.RoundRectangle2D;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import iped.rcp.core.filters.ReferenceFaces;

/**
 * Task T174 (inventory SI-05): the choice of the faces of the similar faces
 * options dialog ({@link FaceSelection}) follows the rules of the legacy
 * {@code SimilarFacesOptionsDialog} ({@code SimilarFacesOptionsDialog.java:
 * 262-330,353-378}), and its picture the geometry of the legacy panel: the
 * fit of the image and the preferred size (the legacy lines copied below, as
 * they are inline in {@code paintComponent} and in the constructor) and the
 * click test of the faces, against the {@code RoundRectangle2D} the legacy
 * tests. No display.
 */
class FaceSelectionTest {

    @Test
    void severalFacesCanBeChosenAsInTheLegacy() {
        FaceSelection selection = new FaceSelection(3);
        assertTrue(selection.choosable(), "more than one face: modes, count, All, None and clicks");
        assertEquals(Set.of(0, 1, 2), selection.selected(), "every face starts selected");
        assertTrue(selection.okEnabled());
        assertTrue(selection.modesEnabled());
        assertEquals("Selected: 3 / 3", selection.countText("Selected"));

        assertTrue(selection.toggle(1));
        assertEquals(Set.of(0, 2), selection.selected());
        assertFalse(selection.isSelected(1));
        assertEquals("Selected: 2 / 3", selection.countText("Selected"));
        assertTrue(selection.modesEnabled());

        selection.selectNone();
        assertEquals(Set.of(), selection.selected());
        assertFalse(selection.okEnabled(), "OK needs a selected face");
        assertFalse(selection.modesEnabled());
        assertEquals("Selected: 0 / 3", selection.countText("Selected"));

        assertTrue(selection.toggle(0));
        assertTrue(selection.okEnabled());
        assertFalse(selection.modesEnabled(), "the modes need more than one selected face");
        assertEquals(1, selection.selectedCount());

        assertFalse(selection.toggle(3), "no such face");
        assertFalse(selection.toggle(-1), "no such face");
        selection.selectAll();
        assertEquals(Set.of(0, 1, 2), selection.selected());
        assertTrue(selection.modesEnabled());
    }

    @Test
    void oneFaceOrNoneCannotBeChosen() {
        FaceSelection one = new FaceSelection(1);
        assertFalse(one.choosable());
        assertFalse(one.toggle(0), "a click does nothing with one face");
        assertEquals(Set.of(0), one.selected(), "the legacy searches the face of the dialog");
        assertTrue(one.okEnabled());
        assertFalse(one.modesEnabled());

        FaceSelection none = new FaceSelection(0);
        assertFalse(none.choosable());
        assertEquals(Set.of(), none.selected(), "no face: the engine searches every face");
        assertTrue(none.okEnabled(), "OK is enabled without faces to choose");
    }

    @Test
    void theImageFitsThePictureAsInTheLegacyPanel() {
        int[][] images = { { 320, 240 }, { 1024, 768 }, { 240, 320 }, { 100, 50 }, { 1, 1 }, { 1000, 13 } };
        int[][] pictures = { { 320, 240 }, { 480, 480 }, { 96, 96 }, { 1200, 900 }, { 300, 10 }, { 17, 640 } };
        for (int[] image : images) {
            for (int[] picture : pictures) {
                FaceSelection.Fit fit = FaceSelection.fit(picture[0], picture[1], image[0], image[1]);
                double[] legacy = legacyFit(picture[0], picture[1], image[0], image[1]);
                String what = image[0] + "x" + image[1] + " on " + picture[0] + "x" + picture[1];
                assertEquals(legacy[0], fit.zoom(), what + ": zoom");
                assertEquals((int) legacy[1], fit.x(), what + ": x");
                assertEquals((int) legacy[2], fit.y(), what + ": y");
                assertEquals((int) legacy[3], fit.width(), what + ": width");
                assertEquals((int) legacy[4], fit.height(), what + ": height");
            }
        }
    }

    /** The legacy fit ({@code SimilarFacesOptionsDialog.java:213-221}): zoom, x, y, w, h. */
    private static double[] legacyFit(int panelWidth, int panelHeight, int imgWidth, int imgHeight) {
        double sw = panelWidth;
        double sh = panelHeight - 16;
        double zw = sw / imgWidth;
        double zh = sh / imgHeight;
        double zoom = Math.min(2, Math.min(zw, zh));
        int w = (int) (imgWidth * zoom);
        int h = (int) (imgHeight * zoom);
        int x = (panelWidth - w) / 2;
        int y = (panelHeight - h) / 2;
        return new double[] { zoom, x, y, w, h };
    }

    @Test
    void thePreferredSizeIsThatOfTheLegacyPanel() {
        int[][] images = { { 320, 240 }, { 1024, 768 }, { 240, 320 }, { 50, 40 }, { 2000, 100 }, { 100, 2000 } };
        for (int[] image : images) {
            // legacy SimilarFacesOptionsDialog.java:257-258
            int w = Math.max(96, Math.min(480, image[0]));
            int h = Math.max(96, Math.min(480, w * image[1] / image[0]));
            assertArrayEquals(new int[] { w, h }, FaceSelection.preferredSize(image[0], image[1]),
                    image[0] + "x" + image[1]);
        }
    }

    @Test
    void theFacesArePlacedAndClickedAsTheLegacyRoundRectangles() {
        FaceSelection.Fit fit = FaceSelection.fit(320, 240, 640, 480);
        List<ReferenceFaces.Face> faces = List.of(new ReferenceFaces.Face(40, 60, 160, 160),
                new ReferenceFaces.Face(240, 60, 160, 160), new ReferenceFaces.Face(250.5, 70.25, 3.5, 7),
                new ReferenceFaces.Face(440, 260, 160, 180), new ReferenceFaces.Face(10, 10, 0, 20));
        List<FaceSelection.ScreenFace> screen = FaceSelection.screenFaces(fit, faces);
        assertEquals(faces.size(), screen.size());
        for (int i = 0; i < faces.size(); i++) {
            ReferenceFaces.Face face = faces.get(i);
            FaceSelection.ScreenFace on = screen.get(i);
            // legacy: new RoundRectangle2D.Double(x + rc.getX() * zoom, y + rc.getY() * zoom, ...)
            RoundRectangle2D legacy = new RoundRectangle2D.Double(fit.x() + face.x() * fit.zoom(),
                    fit.y() + face.y() * fit.zoom(), face.width() * fit.zoom(), face.height() * fit.zoom(), 10, 10);
            assertEquals(legacy.getX(), on.x(), "x of face " + i);
            assertEquals(legacy.getY(), on.y(), "y of face " + i);
            assertEquals(legacy.getWidth(), on.width(), "width of face " + i);
            assertEquals(legacy.getHeight(), on.height(), "height of face " + i);
            // the click test, on whole and half points over the face and around it
            for (double px = legacy.getX() - 3; px <= legacy.getMaxX() + 3; px += 0.5) {
                for (double py = legacy.getY() - 3; py <= legacy.getMaxY() + 3; py += 0.5) {
                    assertEquals(legacy.contains(px, py), on.contains(px, py),
                            "face " + i + " contains (" + px + ", " + py + ")");
                }
            }
        }
        // the first face that contains the point, as the legacy loop
        FaceSelection.ScreenFace a = screen.get(1);
        assertEquals(1, FaceSelection.faceAt(screen, a.x() + a.width() / 2, a.y() + a.height() / 2));
        assertEquals(1, FaceSelection.faceAt(screen, screen.get(2).x() + 1, screen.get(2).y() + 2),
                "the second face covers the third");
        assertEquals(-1, FaceSelection.faceAt(screen, 0, 0));
    }

    @Test
    void theCutOutPolygonFollowsTheRoundedRectangle() {
        FaceSelection.ScreenFace face = new FaceSelection.ScreenFace(20.4, 30.6, 80, 60);
        int[] polygon = FaceSelection.polygon(face, 4);
        assertEquals(4 * 5 * 2, polygon.length, "five vertices per corner");
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        RoundRectangle2D legacy = new RoundRectangle2D.Double(face.x(), face.y(), face.width(), face.height(), 10, 10);
        for (int i = 0; i < polygon.length; i += 2) {
            minX = Math.min(minX, polygon[i]);
            maxX = Math.max(maxX, polygon[i]);
            minY = Math.min(minY, polygon[i + 1]);
            maxY = Math.max(maxY, polygon[i + 1]);
            // every vertex on the outline, up to the rounding to whole points: points of the shape
            // and points out of it within one point of the vertex
            boolean inside = false;
            boolean outside = false;
            for (double dx = -1; dx <= 1; dx += 0.25) {
                for (double dy = -1; dy <= 1; dy += 0.25) {
                    if (legacy.contains(polygon[i] + dx, polygon[i + 1] + dy)) {
                        inside = true;
                    } else {
                        outside = true;
                    }
                }
            }
            assertTrue(inside && outside, "vertex (" + polygon[i] + ", " + polygon[i + 1] + ") is off the outline");
        }
        assertEquals(Math.round(face.x()), minX);
        assertEquals(Math.round(face.x() + face.width()), maxX);
        assertEquals(Math.round(face.y()), minY);
        assertEquals(Math.round(face.y() + face.height()), maxY);
    }
}
