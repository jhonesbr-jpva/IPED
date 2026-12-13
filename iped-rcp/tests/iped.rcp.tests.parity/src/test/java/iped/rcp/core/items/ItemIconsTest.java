package iped.rcp.core.items;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import javax.imageio.ImageIO;
import javax.swing.Icon;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.app.ui.IconManager;

/**
 * Parity of {@link ItemIcons} with the legacy {@code IconManager} (task T110,
 * inventory TB-05): the same icon keys per folder (the {@code file/} and
 * {@code tree/} listings, {@code wbmP.png} as {@code wbmp}), the same media
 * types with an icon, and for each media type, type, folder, drive and file
 * case the same picture the legacy {@code TableCellRenderer} would show,
 * compared pixel by pixel with the image the legacy decoded. Since task T207
 * the icons of {@link ItemIcons} are the copies of the iped.rcp.core jar
 * ({@link LegacyIcons}), as in the release, and the legacy decodes its own
 * from the iped-app classes jar of the test class path.
 */
class ItemIconsTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemIconsTest.class);

    private static Map<String, ?> legacyMime;
    private static Map<String, ?> legacyExt;
    private static Map<String, ?> legacyTree;

    @BeforeAll
    static void readLegacyMaps() throws ReflectiveOperationException {
        legacyMime = legacyMap("mimeIconMap");
        legacyExt = legacyMap("extIconMap");
        legacyTree = legacyMap("treeIconMap");
        LOGGER.info("Legacy icon maps: {} media types, {} types, {} tree icons", legacyMime.size(), legacyExt.size(),
                legacyTree.size());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ?> legacyMap(String name) throws ReflectiveOperationException {
        Field field = IconManager.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<String, ?>) field.get(null);
    }

    /** The picture the legacy decoded for an icon ({@code QualityIcon.img}). */
    private static BufferedImage legacyImage(Object qualityIcon) throws ReflectiveOperationException {
        Field field = qualityIcon.getClass().getDeclaredField("img");
        field.setAccessible(true);
        return (BufferedImage) field.get(qualityIcon);
    }

    private static BufferedImage image(ItemIcons.Icon icon) throws IOException {
        try (InputStream in = LegacyIcons.open(icon.resource())) {
            assertNotNull(in, () -> "missing copy " + icon.resource());
            return ImageIO.read(in);
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static void assertSamePicture(Object legacyIcon, ItemIcons.Icon icon, String what) throws Exception {
        assertNotNull(legacyIcon, () -> "legacy has no icon for " + what);
        assertNotNull(icon, () -> "no icon for " + what);
        BufferedImage expected = legacyImage(legacyIcon);
        BufferedImage actual = image(icon);
        assertEquals(expected.getWidth(), actual.getWidth(), () -> "width of " + what + " (" + icon + ")");
        assertEquals(expected.getHeight(), actual.getHeight(), () -> "height of " + what + " (" + icon + ")");
        assertArrayEquals(pixels(expected), pixels(actual), () -> "pixels of " + what + " (" + icon + ")");
    }

    @Test
    void foldersListTheLegacyKeys() {
        assertEquals(new TreeSet<>(legacyExt.keySet()), new TreeSet<>(ItemIcons.keys(ItemIcons.FILE_FOLDER)));
        assertEquals(new TreeSet<>(legacyTree.keySet()), new TreeSet<>(ItemIcons.keys(ItemIcons.TREE_FOLDER)));
        assertTrue(ItemIcons.keys(ItemIcons.FILE_FOLDER).contains("wbmp"), "wbmP.png is listed as wbmp");
        assertTrue(ItemIcons.icon(ItemIcons.FILE_FOLDER, "wbmp").resource().endsWith("/wbmP.png"));
    }

    @Test
    void mediaTypesWithAnIconAreTheLegacyOnes() throws Exception {
        Set<String> withIcon = new TreeSet<>();
        for (Map.Entry<String, String> entry : ItemIcons.mimeIcons().entrySet()) {
            if (ItemIcons.icon(ItemIcons.MIME_FOLDER, entry.getValue()) != null) {
                withIcon.add(entry.getKey());
            }
        }
        assertEquals(new TreeSet<>(legacyMime.keySet()), withIcon);
        for (Map.Entry<String, ?> entry : legacyMime.entrySet()) {
            ItemIcons.Icon icon = ItemIcons.forItem(false, false, entry.getKey(), "pdf");
            assertEquals(ItemIcons.MIME_FOLDER, icon.folder(), entry.getKey());
            assertSamePicture(entry.getValue(), icon, entry.getKey());
        }
    }

    @Test
    void typesShowTheLegacyTypeIcon() throws Exception {
        for (Map.Entry<String, ?> entry : legacyExt.entrySet()) {
            ItemIcons.Icon icon = ItemIcons.forItem(false, false, "application/octet-stream", entry.getKey());
            assertSamePicture(entry.getValue(), icon, "type " + entry.getKey());
        }
    }

    /**
     * The decision of the legacy renderer through its public methods
     * ({@code TableCellRenderer.java:88-94}) for a matrix of items: folders,
     * roots, media types with and without icon, known, unknown, blank and
     * padded types.
     */
    @Test
    void choiceFollowsTheLegacyRenderer() throws Exception {
        String knownMime = legacyMime.keySet().iterator().next();
        List<String> mimes = new ArrayList<>(List.of("", " ", "application/octet-stream", knownMime,
                " " + knownMime + " ", "application/x-unknown-to-iped"));
        mimes.add(null);
        List<String> types = new ArrayList<>(List.of("", " ", "pdf", " pdf ", "PDF", "wbmp", "no-such-type"));
        types.add(null);
        int checked = 0;
        for (boolean isDir : new boolean[] { false, true }) {
            for (boolean isRoot : new boolean[] { false, true }) {
                for (String mime : mimes) {
                    for (String type : types) {
                        Icon legacy;
                        if (isDir) {
                            legacy = IconManager.getFolderIcon();
                        } else if (isRoot) {
                            legacy = IconManager.getFileIcon(mime, type, IconManager.getDiskIcon());
                        } else {
                            legacy = IconManager.getFileIcon(mime, type);
                        }
                        String what = "dir=" + isDir + " root=" + isRoot + " mime='" + mime + "' type='" + type + "'";
                        assertSamePicture(legacy, ItemIcons.forItem(isDir, isRoot, mime, type), what);
                        checked++;
                    }
                }
            }
        }
        LOGGER.info("{} item kinds show the legacy icon", checked);
    }

    @Test
    void noIconForWhatTheLegacyHasNot() {
        assertNull(ItemIcons.icon(ItemIcons.FILE_FOLDER, "no-such-type"));
        assertNull(ItemIcons.icon(ItemIcons.FILE_FOLDER, "PDF"), "keys are matched as given, like the legacy maps");
        assertNull(ItemIcons.icon(ItemIcons.FILE_FOLDER, null));
        assertEquals(ItemIcons.FIELDS, Set.of("isDir", "isRoot", "contentType", "type"));
    }
}
