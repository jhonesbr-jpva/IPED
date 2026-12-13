package iped.rcp.viewers.part;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.Version;
import iped.rcp.core.items.LegacyIcons;
import iped.rcp.views.common.SwtImageData;

/**
 * Chrome icons of the viewer parts (task T126): the legacy 48 px toolbar art
 * of {@code iped-app} ({@code /iped/app/ui/<name>.png}: {@code pin},
 * {@code prev}, {@code next}, {@code search}, {@code copy}, {@code up},
 * {@code down}; the legacy docks used them through {@code IconUtil}), since
 * task T207 read from their byte-for-byte copies in {@code iped.rcp.core}
 * ({@code ui/} of {@link LegacyIcons}) like the other legacy icons of the RCP,
 * and scaled per monitor zoom by {@link SwtImageData#scaledTo} (area averaging
 * in pure Java, alpha channel kept), the scaler of the other legacy icons of
 * the RCP.
 *
 * <p>
 * The SWT image viewers (task T132, inventory WS-07) read the legacy toolbar
 * art of {@code iped-viewers} ({@code /iped/viewers/res/<name>.png}) through
 * {@link #ViewerIcons(String, int)}, at the 24 px of the legacy viewer
 * toolbar, from the {@code iped.rcp.libs} wrapper, where the iped-viewers jar
 * stays (decision INT-9 (a) of 2026-12-08). The anchor of that resource lookup
 * is {@code iped.engine.Version}, a class without toolkit in the same wrapper
 * class loader: naming a legacy viewer class would load Swing (FR-031).
 */
public final class ViewerIcons {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerIcons.class);

    /** Size at 100 % zoom, as the other RCP toolbar icons (e.g. the timeline toggle of the results table). */
    private static final int ICON_SIZE = 16;

    /** Folder of the toolbar art of the legacy viewers ({@code AbstractViewer.resPath}). */
    public static final String VIEWER_RES_PATH = "/iped/viewers/res/"; //$NON-NLS-1$

    private final Map<String, ImageDescriptor> descriptors = new HashMap<>();
    /**
     * The resource folder of the wrapper with the art, or {@code null} for the
     * copies of the iped-app art ({@code ui/} of {@link LegacyIcons}).
     */
    private final String resPath;
    private final int iconSize;

    /** The chrome icons of the viewer parts: the copies of {@code ui/} of {@link LegacyIcons} at 16 px. */
    ViewerIcons() {
        this.resPath = null;
        this.iconSize = ICON_SIZE;
    }

    /**
     * Legacy icons of {@code resPath} (a resource folder of the wrapper, with
     * the trailing slash, such as {@link #VIEWER_RES_PATH}) at
     * {@code iconSize} points.
     */
    public ViewerIcons(String resPath, int iconSize) {
        this.resPath = Objects.requireNonNull(resPath, "resPath"); //$NON-NLS-1$
        this.iconSize = iconSize;
    }

    /** The descriptor of a legacy toolbar icon, or {@code null} when the art is missing. UI thread. */
    public ImageDescriptor descriptor(String name) {
        return descriptor(name, iconSize, iconSize);
    }

    /**
     * The descriptor of a legacy icon scaled to {@code width} x {@code height}
     * points (e.g. the 5 x 24 separator of the legacy viewer toolbar), or
     * {@code null} when the art is missing. UI thread.
     */
    public ImageDescriptor descriptor(String name, int width, int height) {
        String key = name + '@' + width + 'x' + height;
        if (descriptors.containsKey(key)) {
            return descriptors.get(key);
        }
        ImageData source = load(name);
        ImageDescriptor descriptor = null;
        if (source != null) {
            ImageDataProvider provider = zoom -> {
                int w = Math.max(1, Math.round(width * zoom / 100f));
                int h = Math.max(1, Math.round(height * zoom / 100f));
                return SwtImageData.scaledTo(source, w, h);
            };
            descriptor = ImageDescriptor.createFromImageDataProvider(provider);
        }
        descriptors.put(key, descriptor);
        return descriptor;
    }

    private ImageData load(String name) {
        String file = name + ".png"; //$NON-NLS-1$
        try (InputStream is = resPath == null ? LegacyIcons.open(LegacyIcons.UI + '/' + file)
                : Version.class.getResourceAsStream(resPath + file)) {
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
}
