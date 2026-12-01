package iped.rcp.viewers.part;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.RGB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.Version;

/**
 * Chrome icons of the viewer parts (task T126): the legacy 48 px toolbar art
 * of {@code iped-app} ({@code /iped/app/ui/<name>.png}: {@code pin},
 * {@code prev}, {@code next}, {@code search}, {@code copy}, {@code up},
 * {@code down}; the legacy docks used them through {@code IconUtil}), read
 * from the {@code iped.rcp.libs} wrapper class loader like the other legacy
 * icons of the RCP, and scaled per monitor zoom by area averaging in plain
 * SWT, with the alpha channel kept. Task T144 copies these files into the RCP
 * when the {@code iped-app} classes jar leaves the wrapper.
 */
final class ViewerIcons {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerIcons.class);

    private static final String RES_PATH = "/iped/app/ui/"; //$NON-NLS-1$
    /** Size at 100 % zoom, as the other RCP toolbar icons (e.g. the timeline toggle of the results table). */
    private static final int ICON_SIZE = 16;

    private final Map<String, ImageDescriptor> descriptors = new HashMap<>();

    /** The descriptor of a legacy toolbar icon, or {@code null} when the art is missing. UI thread. */
    ImageDescriptor descriptor(String name) {
        if (descriptors.containsKey(name)) {
            return descriptors.get(name);
        }
        ImageData source = load(name);
        ImageDescriptor descriptor = null;
        if (source != null) {
            ImageDataProvider provider = zoom -> {
                int size = Math.max(1, Math.round(ICON_SIZE * zoom / 100f));
                return scaled(source, size, size);
            };
            descriptor = ImageDescriptor.createFromImageDataProvider(provider);
        }
        descriptors.put(name, descriptor);
        return descriptor;
    }

    private static ImageData load(String name) {
        try (InputStream is = Version.class.getResourceAsStream(RES_PATH + name + ".png")) { //$NON-NLS-1$
            if (is == null) {
                LOGGER.debug("Legacy toolbar icon '{}' not found", name);
                return null;
            }
            return new ImageData(is);
        } catch (Exception e) {
            LOGGER.debug("Could not load the legacy toolbar icon '{}'", name, e);
            return null;
        }
    }

    /**
     * Area-averaging scale with premultiplied alpha (no dark fringes on
     * transparent edges); returns the source when it already has the size.
     */
    static ImageData scaled(ImageData source, int width, int height) {
        if (source.width == width && source.height == height) {
            return source;
        }
        int[] argb = toArgb(source);
        double scaleX = (double) source.width / width;
        double scaleY = (double) source.height / height;
        ImageData result = new ImageData(width, height, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
        byte[] alpha = new byte[width * height];
        for (int y = 0; y < height; y++) {
            double y0 = y * scaleY;
            double y1 = Math.min(source.height, y0 + scaleY);
            for (int x = 0; x < width; x++) {
                double x0 = x * scaleX;
                double x1 = Math.min(source.width, x0 + scaleX);
                double sumA = 0, sumR = 0, sumG = 0, sumB = 0, area = 0;
                for (int sy = (int) y0; sy < Math.ceil(y1); sy++) {
                    double wy = Math.min(sy + 1, y1) - Math.max(sy, y0);
                    if (wy <= 0) {
                        continue;
                    }
                    for (int sx = (int) x0; sx < Math.ceil(x1); sx++) {
                        double wx = Math.min(sx + 1, x1) - Math.max(sx, x0);
                        if (wx <= 0) {
                            continue;
                        }
                        double weight = wx * wy;
                        int pixel = argb[sy * source.width + sx];
                        double a = ((pixel >>> 24) & 0xFF) / 255.0;
                        sumA += a * weight;
                        sumR += ((pixel >> 16) & 0xFF) * a * weight;
                        sumG += ((pixel >> 8) & 0xFF) * a * weight;
                        sumB += (pixel & 0xFF) * a * weight;
                        area += weight;
                    }
                }
                int a = area <= 0 ? 0 : (int) Math.round(sumA / area * 255);
                int r = sumA <= 0 ? 0 : clamp(sumR / sumA);
                int g = sumA <= 0 ? 0 : clamp(sumG / sumA);
                int b = sumA <= 0 ? 0 : clamp(sumB / sumA);
                result.setPixel(x, y, (r << 16) | (g << 8) | b);
                alpha[y * width + x] = (byte) Math.min(255, a);
            }
        }
        result.alphaData = alpha;
        return result;
    }

    private static int clamp(double value) {
        return (int) Math.max(0, Math.min(255, Math.round(value)));
    }

    /** ARGB pixels of any SWT image data (alpha channel, global alpha or transparent pixel). */
    private static int[] toArgb(ImageData data) {
        int[] argb = new int[data.width * data.height];
        PaletteData palette = data.palette;
        for (int y = 0; y < data.height; y++) {
            for (int x = 0; x < data.width; x++) {
                int pixel = data.getPixel(x, y);
                RGB rgb = palette.getRGB(pixel);
                int a;
                if (data.alphaData != null) {
                    a = data.getAlpha(x, y);
                } else if (data.alpha != -1) {
                    a = data.alpha;
                } else if (data.transparentPixel != -1 && pixel == data.transparentPixel) {
                    a = 0;
                } else {
                    a = 255;
                }
                argb[y * data.width + x] = (a << 24) | (rgb.red << 16) | (rgb.green << 8) | rgb.blue;
            }
        }
        return argb;
    }
}
