package iped.rcp.viewers.image;

import org.eclipse.swt.graphics.ImageData;

import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.views.common.SwtImageData;

/**
 * Pixels the SWT image viewers show (task T132, inventory VW-03 and VW-26):
 * the decoded image with the tools of the legacy viewer applied in the legacy
 * order ({@code ImageViewer.update}) — the video frame mosaic rearranged to the
 * panel, the rotation, the blur, the gray filter, then the brightness
 * ({@code ImageViewPanel.adjustBrightness}) — every pixel operation through the
 * headless boundary {@link AwtImages} (T122).
 *
 * <p>
 * Needs no display and no workbench: the viewers call it from their Jobs, and
 * the pixel harness of T132 calls it in a plain JVM against the legacy viewer.
 * Thread-safe.
 */
public final class ImageRenderer {

    /** Blur: the image is shrunk into this size first ({@code ImageViewer.maxBlurDim}). */
    public static final int MAX_BLUR_DIM = 512;
    /** Blur window relative to the image ({@code ImageViewer.blurIntensity}, a float in the legacy). */
    public static final double BLUR_INTENSITY = 0.02f;

    /**
     * The tools a render applies.
     *
     * @param rotation   quarter turns clockwise, 0 to 3
     * @param blur       the blur filter
     * @param gray       the gray filter
     * @param brightness the brightness slider, 0 (off) to 100
     * @param width      width of the panel, for the video mosaic (0: unknown)
     * @param height     height of the panel, for the video mosaic (0: unknown)
     */
    public record State(int rotation, boolean blur, boolean gray, int brightness, int width, int height) {
    }

    /**
     * What a render produced.
     *
     * @param base             the image after the mosaic, the rotation and the
     *                         filters, before the brightness
     * @param data             the shown pixels, with the brightness; without
     *                         alpha channel when the image is opaque
     * @param placement        how the decoded image became the shown one, for
     *                         the face rectangles
     * @param brightnessRedraw whether the legacy brightness would first draw
     *                         the base into a {@code TYPE_4BYTE_ABGR} image
     *                         ({@code AwtImages.DecodedImage})
     */
    public record Rendered(ArgbImage base, ImageData data, FaceOverlay.Placement placement,
            boolean brightnessRedraw) {
    }

    private ImageRenderer() {
    }

    /**
     * Renders {@code content}, which must hold an image, with {@code state}. A
     * video mosaic is rearranged only when the panel size is known. Off the UI
     * thread.
     */
    public static Rendered render(ImageDecoder.Decoded content, State state) {
        ArgbImage decoded = content.image();
        ArgbImage image = decoded;
        // traits of the type of the legacy image at each step: the alpha
        // channel picks the conversion of the gray filter, and the custom,
        // indexed and premultiplied types are redrawn by the brightness
        boolean alphaChannel = content.alphaChannel();
        boolean brightnessRedraw = content.brightnessRedraw();
        VideoMosaic.Layout mosaic = null;
        if (content.videoComment() != null && state.width() > 0 && state.height() > 0) {
            mosaic = VideoMosaic.layout(image.width(), image.height(), content.videoComment(), state.width(),
                    state.height());
            if (mosaic != null) {
                image = VideoMosaic.apply(image, mosaic);
                // ImageUtil.getBestFramesFit draws the frames into a TYPE_INT_BGR image
                alphaChannel = false;
                brightnessRedraw = false;
            }
        }
        if (state.rotation() != 0) {
            // ImageUtil.rotate keeps the image type
            image = AwtImages.rotate(image, state.rotation());
        }
        if (state.blur()) {
            image = AwtImages.blur(image, MAX_BLUR_DIM, BLUR_INTENSITY);
            // ImageUtil.blur returns a TYPE_4BYTE_ABGR image
            alphaChannel = true;
            brightnessRedraw = false;
        }
        if (state.gray()) {
            // ImageUtil.grayscale: a custom gray and alpha type when converting
            // an image with alpha, else TYPE_BYTE_GRAY
            brightnessRedraw = alphaChannel || !image.isOpaque();
            image = AwtImages.grayscale(image, alphaChannel);
        }
        FaceOverlay.Placement placement = new FaceOverlay.Placement(decoded.width(), decoded.height(), mosaic,
                state.rotation(), image.width(), image.height());
        return new Rendered(image, imageData(AwtImages.brightness(image, state.brightness(), brightnessRedraw)),
                placement, brightnessRedraw);
    }

    /**
     * {@code render} with another brightness, keeping its base and placement
     * (the slider keeps zoom and position). Off the UI thread.
     */
    public static Rendered withBrightness(Rendered render, int brightness) {
        return new Rendered(render.base(),
                imageData(AwtImages.brightness(render.base(), brightness, render.brightnessRedraw())),
                render.placement(), render.brightnessRedraw());
    }

    /**
     * The image data of {@code image}; an opaque image gets no alpha channel,
     * so the platform draws it without blending.
     */
    static ImageData imageData(ArgbImage image) {
        ImageData data = SwtImageData.toImageData(image);
        if (image.isOpaque()) {
            data.alphaData = null;
        }
        return data;
    }

    /**
     * The pixels of {@code data} over white, without alpha channel: the image
     * "copy viewer image" puts on the clipboard ({@code ImageViewer.copyScreen}
     * copied the shown image made opaque).
     */
    public static ImageData overWhite(ImageData data) {
        ImageData opaque = (ImageData) data.clone();
        if (data.alphaData == null) {
            return opaque;
        }
        int[] row = new int[data.width];
        for (int y = 0; y < data.height; y++) {
            data.getPixels(0, y, data.width, row, 0);
            for (int x = 0; x < data.width; x++) {
                int alpha = data.alphaData[y * data.width + x] & 0xFF;
                if (alpha != 0xFF) {
                    row[x] = overWhite(row[x], alpha);
                }
            }
            opaque.setPixels(0, y, data.width, row, 0);
        }
        opaque.alphaData = null;
        return opaque;
    }

    /** One {@code 0xRRGGBB} pixel of the direct palette of {@link SwtImageData} composited over white. */
    private static int overWhite(int pixel, int alpha) {
        int result = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int value = (pixel >> shift) & 0xFF;
            result |= ((value * alpha + 255 * (255 - alpha) + 127) / 255) << shift;
        }
        return result;
    }
}
