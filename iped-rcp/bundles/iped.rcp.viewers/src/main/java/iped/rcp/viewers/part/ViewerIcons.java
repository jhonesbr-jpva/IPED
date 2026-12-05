package iped.rcp.viewers.part;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.Version;
import iped.rcp.views.common.SwtImageData;

/**
 * Chrome icons of the viewer parts (task T126): the legacy 48 px toolbar art
 * of {@code iped-app} ({@code /iped/app/ui/<name>.png}: {@code pin},
 * {@code prev}, {@code next}, {@code search}, {@code copy}, {@code up},
 * {@code down}; the legacy docks used them through {@code IconUtil}), read
 * from the {@code iped.rcp.libs} wrapper class loader like the other legacy
 * icons of the RCP, and scaled per monitor zoom by
 * {@link SwtImageData#scaledTo} (area averaging in pure Java, alpha channel
 * kept), the scaler of the other legacy icons of the RCP. Task T144 copies
 * these files into the RCP when the {@code iped-app} classes jar leaves the
 * wrapper.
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
                return SwtImageData.scaledTo(source, size, size);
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
}
