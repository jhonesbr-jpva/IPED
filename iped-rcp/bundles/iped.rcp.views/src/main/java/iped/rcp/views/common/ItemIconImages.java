package iped.rcp.views.common;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.Version;
import iped.rcp.core.items.ItemIcons;

/**
 * SWT images of the legacy item icons (task T110, inventory TB-05) that
 * {@link ItemIcons} chooses for the name column of the results and auxiliary
 * tables, at the table icon size of "Icon size" per monitor zoom (task T153;
 * a new size takes new instances) (technique of the
 * category icons, T066: the PNG of the iped-app jar the {@code iped.rcp.libs}
 * wrapper embeds, read through a wrapper class and scaled by
 * {@link SwtImageData#scaledTo}). One instance per control or part, which
 * disposes it; the cache is bounded by the legacy icon set. UI thread. Since
 * task T189 the gallery has its own instances, at the gallery icon size, for
 * the folder and type icons of its cells without a thumbnail.
 */
public final class ItemIconImages {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemIconImages.class);

    /**
     * Default display size at 100%: the legacy table icon size
     * ({@code IconManager.defaultSize}, the default of the icon size option),
     * also the row height of the legacy tables.
     */
    public static final int ICON_SIZE = 18;

    private final Display display;

    /**
     * Display size at 100% of these images: the "tables and others" size of
     * "Icon size" when they were created ({@link IconSizes#TABLES}, task
     * T153; {@link #ICON_SIZE} by default), or the size given (task T189).
     */
    private final int size;
    /** By resource path; a resource that cannot be read caches {@code null}. */
    private final Map<String, Image> cache = new HashMap<>();

    /** Images at the "tables and others" size of "Icon size" ({@link IconSizes#TABLES}). */
    public ItemIconImages(Display display) {
        this(display, IconSizes.get(IconSizes.TABLES));
    }

    /** Images at {@code size} points at 100% (task T189: the gallery icon size). */
    public ItemIconImages(Display display, int size) {
        this.display = display;
        this.size = size;
    }

    /** The display size at 100% of these images. */
    public int size() {
        return size;
    }

    /** The image of an icon, or {@code null} when there is none or it cannot be read. */
    public Image get(ItemIcons.Icon icon) {
        if (icon == null) {
            return null;
        }
        String resource = icon.resource();
        if (cache.containsKey(resource)) {
            return cache.get(resource);
        }
        Image image = null;
        try (InputStream in = Version.class.getResourceAsStream(resource)) {
            if (in != null) {
                ImageData source = new ImageData(in);
                ImageDataProvider provider = zoom -> {
                    int scaled = Math.max(1, Math.round(size * zoom / 100f));
                    return SwtImageData.scaledTo(source, scaled, scaled);
                };
                image = new Image(display, provider);
            }
        } catch (Exception e) {
            LOGGER.debug("Could not load the item icon {}", resource, e);
        }
        cache.put(resource, image);
        return image;
    }

    /** Disposes every image handed out. */
    public void dispose() {
        for (Image image : cache.values()) {
            if (image != null && !image.isDisposed()) {
                image.dispose();
            }
        }
        cache.clear();
    }
}
