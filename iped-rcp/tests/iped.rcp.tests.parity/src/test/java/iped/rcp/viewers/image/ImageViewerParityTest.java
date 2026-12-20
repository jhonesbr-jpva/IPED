package iped.rcp.viewers.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.IndexColorModel;
import java.awt.image.WritableRaster;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.swing.JSlider;

import org.apache.lucene.document.Document;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.eclipse.swt.graphics.ImageData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.io.IStreamSource;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.tests.parity.ChildClassPath;
import iped.utils.ExternalImageConverter;
import iped.utils.FileContentSource;
import iped.utils.ImageUtil;
import iped.viewers.ImageViewer;
import iped.viewers.components.ImageViewPanel;
import iped.viewers.util.ImageMetadataUtil;

/**
 * Pixel harness of the SWT image viewers (task T132, inventory VW-03, VW-12,
 * VW-19, VW-26 and VW-27): the pixels the SWT viewers show
 * ({@link ImageDecoder}, {@link ImageRenderer}, {@link TiffPages}) against the
 * legacy path, for the same content and the same tools.
 *
 * <ul>
 * <li>image viewer: the real legacy {@link ImageViewer} (built headless; its
 * {@code updatePanel} and {@code updateBrightness} hooks capture the image it
 * hands to its panel), driven by its own toolbar commands and slider: the
 * load, gray, blur and the brightness, then the rotations and the filters on
 * the rotated image, each compared pixel by pixel with the render of the same
 * state;</li>
 * <li>video frame mosaic ({@code Frames=} comment): rearranged to three panel
 * sizes, and rotated;</li>
 * <li>face rectangles of a similar-faces search: the legacy burns them into
 * the bitmap, the SWT viewer draws them over it; the box of the pixels the
 * legacy rectangle changed must be the box the overlay places, through the
 * rotations and the mosaic;</li>
 * <li>TIFF: the page reads of the legacy {@code TiffViewer} (replicated: its
 * {@code getCompatibleImage} needs a display), page by page, the page count,
 * the rotation and the invalid page message;</li>
 * <li>an invalid image: nothing decodes on either side, so the panel is
 * cleared (VW-19).</li>
 * </ul>
 * The fixtures are generated (JPEG, PNG, BMP, GIF, gray, translucent, RGBA
 * without transparency, large, the EXIF orientations, CMYK through the
 * external converter, multi-page TIFF with and without compression, mosaic)
 * or taken from the repository (PSD and JPEG 2000 through the external
 * converter, TIFF, the Lena images) and from the test resources (WebP). The
 * fixtures only the external converter decodes are required only when it is
 * configured (with {@code -Diped.install.dir}, the ImageMagick of a release).
 * With {@code -Dcase.dir}, the images and TIFFs of the case are compared too.
 *
 * <p>
 * Where the legacy viewer cannot rotate an image (its rotation creates the
 * destination with the source type: a custom type throws, an indexed type
 * gets the default palette), the SWT rotation is compared with the legacy
 * rotation of the decoded colors instead, and the tally notes it.
 *
 * <p>
 * Where the legacy viewer cannot brighten an image (the {@code RescaleOp} of
 * its panel rejects an image of an indexed color model that the panel does not
 * first redraw into ABGR: {@code TYPE_BYTE_BINARY}, 1 to 4 bits per pixel, with
 * neither the gray nor the blur filter on), the legacy UI loses the exception
 * on the EDT and its panel keeps the image without the brightness; the SWT
 * viewer brightens the decoded colors, so its brightness is compared with the
 * legacy brightness of the decoded colors instead (a second legacy panel given
 * the image drawn into ARGB), and the tally notes it (DV-122).
 *
 * <p>
 * The one known difference: the gray filter applied straight to a translucent
 * image of a custom type (16-bit RGBA, gray and alpha) converts its samples in
 * the legacy ({@code ColorConvertOp} at 16 bits, or the plain copy of a gray
 * source), and the 8-bit sRGB colors of the decoded pixels in the SWT viewer:
 * there a translucent pixel may differ by up to {@value #CUSTOM_GRAY_TOLERANCE}
 * levels on screen, which the tally notes. After the blur (an ABGR image) the
 * two are equal again.
 *
 * <p>
 * Both legs run in a child JVM ({@link Child}): the case leg reads item
 * content (see {@code ChildJvm} of the parity package: in the JVM shared by
 * the tests of this module a Sleuthkit server could never start), and the
 * fixture leg needs the {@code extImgConv.*} properties of the RCP before any
 * external converter of the JVM is built. The child is killed with its
 * processes after {@value #CHILD_TIMEOUT_MINUTES} minutes.
 */
class ImageViewerParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImageViewerParityTest.class);

    private static final long CHILD_TIMEOUT_MINUTES = 10;

    /** Prefix of the line the child prints when everything matched. */
    private static final String RESULT_LINE = "T132-PARITY ";
    /** Prefix of the line the child prints when there is nothing to compare. */
    private static final String SKIP_LINE = "T132-SKIP ";
    /** Prefix of the line the child prints when the comparison failed. */
    private static final String FAILED_LINE = "T132-FAILED ";

    /** Images of the case compared, at most. */
    private static final int CASE_SAMPLE = 40;
    /** Of these, the ones also compared with every tool. */
    private static final int CASE_TOOLS_SAMPLE = 8;
    /** At most this many items of one media type in the case sample. */
    private static final int PER_TYPE = 6;
    /** TIFF items of the case compared, at most. */
    private static final int CASE_TIFFS = 6;
    /** Items probed across the case listing. */
    private static final int SPREAD_PROBES = 4000;

    /**
     * Levels a translucent pixel may differ on screen under the gray filter of
     * a custom image type (see the class comment).
     */
    static final int CUSTOM_GRAY_TOLERANCE = 3;

    /** Panel sizes the video mosaic is rearranged to (and the panel of the other fixtures, the first). */
    private static final int[][] PANELS = { { 800, 600 }, { 320, 900 }, { 1400, 300 } };

    /** A face location of the similar-faces search on the fixtures: [top, right, bottom, left]. */
    private static final String FACE = FaceOverlay.HIGHLIGHT_LOCATION + "[60, 260, 200, 120]";
    /** The same inside the second frame of the second row of the mosaic fixture. */
    private static final String MOSAIC_FACE = FaceOverlay.HIGHLIGHT_LOCATION + "[120, 300, 170, 200]";

    /** Repository fixtures, under {@code iped-parsers/iped-parsers-impl/src/test/resources/test-files/}. */
    private static final String TEST_FILES = "iped-parsers/iped-parsers-impl/src/test/resources/test-files/";

    @Test
    void fixturesMatchTheLegacyViewer(@TempDir Path tmp) throws Exception {
        List<String> lines = runChild("fixtures", tmp.toString(), installDir(), repositoryRoot());
        String result = line(lines, RESULT_LINE)
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        LOGGER.info("T132 fixture parity: {}", result);
    }

    @Test
    void caseImagesMatchTheLegacyViewer() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the case leg");
        List<String> lines = runChild("case", caseDir, installDir(), repositoryRoot());
        Optional<String> skip = line(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow());
        String result = line(lines, RESULT_LINE)
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        LOGGER.info("T132 case parity: {}", result);
    }

    private static Optional<String> line(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).map(line -> line.substring(prefix.length()))
                .findFirst();
    }

    private static String installDir() {
        String dir = System.getProperty("iped.install.dir");
        return dir == null || dir.isBlank() ? "-" : dir;
    }

    /** The root of the source tree (the folder with {@code iped-parsers} and {@code iped-rcp}), or "-". */
    private static String repositoryRoot() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            if (Files.isDirectory(base.resolve("iped-parsers")) && Files.isDirectory(base.resolve("iped-rcp"))) {
                return base.toString();
            }
            base = base.getParent();
        }
        return "-";
    }

    // ------------------------------------------------------------------
    // child JVM

    /**
     * Runs {@link Child} in a plain headless JVM with this JVM's class path and
     * the launch flags the engine and its image readers need (those of the
     * {@code argLine} of this module), and returns its output lines.
     */
    private static List<String> runChild(String... args) throws Exception {
        String javaBin = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java")
                .toString();
        List<String> cmd = new ArrayList<>(List.of(javaBin, "-Xmx3g",
                "-Djava.awt.headless=true",
                "-Djava.security.manager=allow",
                "-Dfile.encoding=UTF-8",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.math=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
                // the patched PNG reader of the engine reaches into java.desktop
                "--add-exports=java.desktop/com.sun.imageio.plugins.common=ALL-UNNAMED",
                "--add-exports=java.desktop/sun.awt.image=ALL-UNNAMED",
                Child.class.getName()));
        cmd.addAll(List.of(args));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        // the class path goes in an argument file of the java launcher (T243):
        // it overflows the Windows command line (error=206), and once this JVM
        // has opened three cases it is longer than Linux takes for one argument
        // or environment string (E2BIG), so neither -cp nor CLASSPATH would do
        Process process = ChildClassPath.start(pb);
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    lines.add(line);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, "T132 child output");
        reader.setDaemon(true);
        reader.start();
        if (!process.waitFor(CHILD_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
            // the Sleuthkit servers and converters the child started would outlive it
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(30, TimeUnit.SECONDS);
            throw new AssertionError("child JVM did not end in " + CHILD_TIMEOUT_MINUTES + " min:\n"
                    + String.join("\n", new ArrayList<>(lines)));
        }
        reader.join(TimeUnit.SECONDS.toMillis(30));
        List<String> output = new ArrayList<>(lines);
        int exit = process.exitValue();
        assertEquals(0, exit, "child JVM failed (exit " + exit + "):\n" + String.join("\n", output));
        return output;
    }

    /**
     * Entry point of the child JVM: {@code fixtures <dir> <install dir> <repository root>}
     * or {@code case <case dir> <install dir> <repository root>}; prints the
     * result, or the reason to skip, or the failure (status 1).
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                String converter = configureExternalConverter(args[2]);
                Path root = "-".equals(args[3]) ? null : Path.of(args[3]);
                String result = "fixtures".equals(args[0]) ? compareFixtures(Path.of(args[1]), root, converter)
                        : compareCase(Path.of(args[1]), converter);
                out.println(result);
            } catch (Throwable e) {
                LOGGER.error("T132 image viewer parity failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            }
            // threads of the engine and of the converters would keep the JVM alive
            System.exit(status);
        }
    }

    /**
     * The {@code extImgConv.*} properties the RCP sets at boot
     * ({@code LifeCycle.configureExternalImageConverter}): on Windows the
     * ImageMagick of the release, elsewhere the one of the PATH.
     *
     * @return a description of the converter, or null when it stays disabled
     */
    private static String configureExternalConverter(String installDir) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            if (!"-".equals(installDir) && Files.isDirectory(Path.of(installDir, "tools", "imagemagick"))) {
                System.setProperty(ExternalImageConverter.winToolPathPrefixProp, installDir);
                System.setProperty(ExternalImageConverter.enabledProp, "true");
                return "ImageMagick of the release";
            }
            return null;
        }
        System.setProperty(ExternalImageConverter.enabledProp, "true");
        return "ImageMagick of the PATH";
    }

    // ------------------------------------------------------------------
    // the legacy viewer, captured

    /**
     * The legacy image viewer, headless: the image it hands to its panel is
     * captured instead of being posted to the EDT, and the brightness is
     * applied by its own panel on the calling thread.
     */
    static final class LegacyImageViewer extends ImageViewer {

        /** The image the panel shows now (null: cleared). */
        BufferedImage shown;

        /**
         * The exception of the last brightness of the panel, or null: its
         * {@code RescaleOp} rejects an image of an indexed color model that it
         * does not first redraw (see the class comment). The legacy UI loses it
         * on the EDT, and the panel keeps showing the image without the
         * brightness.
         */
        IllegalArgumentException brightnessFailure;

        /** The image the panel got last, the one its brightness filters. */
        private BufferedImage panelImage;

        @Override
        protected void updatePanel(BufferedImage img) {
            imagePanel.setImage(img);
            panelImage = img;
            shown = img;
            brightnessFailure = null;
        }

        @Override
        protected void updateBrightness(float factor) {
            brightnessFailure = null;
            try {
                imagePanel.adjustBrightness(factor);
            } catch (IllegalArgumentException e) {
                if (panelImage == null || !(panelImage.getColorModel() instanceof IndexColorModel)) {
                    throw e;
                }
                brightnessFailure = e;
            }
            shown = imagePanel.getImage();
        }

        /**
         * The brightness of a second legacy panel, of the same size, given the
         * colors of the image this panel could not brighten drawn into an ARGB
         * image: what the SWT viewer shows (DV-122).
         */
        BufferedImage brightnessOfDecodedColors(int factor) {
            ImageViewPanel colors = new ImageViewPanel(0);
            colors.setSize(imagePanel.getWidth(), imagePanel.getHeight());
            colors.setImage(argbCopy(panelImage));
            colors.adjustBrightness(factor);
            return colors.getImage();
        }

        /** The type of the image the panel got last. */
        int panelImageType() {
            return panelImage.getType();
        }

        void setPanelSize(int width, int height) {
            imagePanel.setSize(width, height);
        }

        void command(String command) {
            actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, command));
        }

        void brightness(int value) throws ReflectiveOperationException {
            Field field = ImageViewer.class.getDeclaredField("sliderBrightness");
            field.setAccessible(true);
            ((JSlider) field.get(this)).setValue(value);
        }

        boolean gray() {
            return applyGrayScale;
        }

        boolean blur() {
            return applyBlurFilter;
        }
    }

    /** A fixture file; {@code required}: the legacy viewer must decode it. */
    private record Fixture(Path file, boolean required) {
    }

    /** What was compared. */
    private static final class Tally {
        int images;
        int renders;
        int identical;
        int bothEmpty;
        int pages;
        int faces;
        final Map<String, Integer> types = new TreeMap<>();
        final List<String> notes = new ArrayList<>();

        @Override
        public String toString() {
            return images + " images, " + renders + " renders compared (" + identical + " identical, "
                    + (renders - identical) + " equal on screen), " + pages + " TIFF pages, " + faces
                    + " face placements, " + bothEmpty + " empty on both paths; types " + types
                    + (notes.isEmpty() ? "" : "; " + String.join("; ", notes));
        }
    }

    // ------------------------------------------------------------------
    // fixtures

    private static String compareFixtures(Path dir, Path root, String converter) throws Exception {
        Tally tally = new Tally();
        LegacyImageViewer legacy = new LegacyImageViewer();
        legacy.init();
        try {
            int[] panel = PANELS[0];
            legacy.setPanelSize(panel[0], panel[1]);
            for (Fixture fixture : imageFixtures(dir, root, converter != null)) {
                String label = fixture.file().getFileName().toString();
                compareWithTools(legacy, new FileContentSource(fixture.file().toFile()), label, panel, tally,
                        fixture.required());
            }

            // VW-12: the similar faces in red, through the rotations
            Path faceFile = dir.resolve("rgb.jpg");
            compareFaces(legacy, new FileContentSource(faceFile.toFile()), "rgb.jpg", FACE, panel, tally);

            // VW-26: the video frame mosaic, rearranged to each panel and rotated
            Path mosaic = mosaic(dir);
            for (int[] size : PANELS) {
                String label = "mosaic " + size[0] + "x" + size[1];
                legacy.setPanelSize(size[0], size[1]);
                compareLoadAndRotation(legacy, new FileContentSource(mosaic.toFile()), label, size, tally);
                compareFaces(legacy, new FileContentSource(mosaic.toFile()), label, MOSAIC_FACE, size, tally);
            }
            legacy.setPanelSize(panel[0], panel[1]);

            // VW-19: a valid image, then one nothing decodes: the panel is cleared
            Path invalid = Files.write(dir.resolve("invalid.jpg"), "not an image".getBytes(StandardCharsets.UTF_8));
            legacy.loadFile(new FileContentSource(faceFile.toFile()), Set.of());
            assertNotNull(legacy.shown, "legacy shows rgb.jpg");
            legacy.loadFile(new FileContentSource(invalid.toFile()), Set.of());
            assertNull(legacy.shown, "the legacy viewer clears its panel for an invalid image");
            assertNull(ImageDecoder.decode(new FileContentSource(invalid.toFile())).image(),
                    "nothing decodes an invalid image");
            tally.bothEmpty++;

            // VW-27: TIFF pages
            for (Path tiff : tiffFixtures(dir, root)) {
                compareTiff(new FileContentSource(tiff.toFile()), tiff.getFileName().toString(), tally);
            }
            String message = TiffPages.invalidPageMessage("x1", 3);
            assertEquals("<x1> " + iped.viewers.localization.Messages.getString("TiffViewer.InvalidPage") + 3,
                    message, "invalid page message");
            tally.notes.add("external converter: " + converter);
        } finally {
            legacy.dispose();
        }
        return RESULT_LINE + tally;
    }

    /**
     * The image fixtures: generated, from the test resources and from the
     * repository. Those only the external converter reads are required only
     * when it is configured.
     */
    private static List<Fixture> imageFixtures(Path dir, Path root, boolean converter) throws IOException {
        List<Fixture> files = new ArrayList<>();
        BufferedImage pattern = pattern(640, 480);
        files.add(new Fixture(write(dir, "rgb.jpg", pattern, "jpg"), true));
        files.add(new Fixture(write(dir, "rgb.png", pattern, "png"), true));
        files.add(new Fixture(write(dir, "rgb.bmp", pattern, "bmp"), true));
        files.add(new Fixture(write(dir, "gray.jpg", convert(pattern, BufferedImage.TYPE_BYTE_GRAY), "jpg"), true));
        files.add(new Fixture(write(dir, "gray.png", convert(pattern, BufferedImage.TYPE_BYTE_GRAY), "png"), true));
        files.add(new Fixture(write(dir, "indexed.gif", convert(pattern, BufferedImage.TYPE_BYTE_INDEXED), "gif"),
                true));
        // 1 bit per pixel: the brightness of the legacy cannot rescale it (see the class comment)
        files.add(new Fixture(write(dir, "binary.png", convert(pattern, BufferedImage.TYPE_BYTE_BINARY), "png"),
                true));
        files.add(new Fixture(write(dir, "translucent.png", translucent(300, 200), "png"), true));
        // translucent custom types: the brightness of the legacy redraws them first
        files.add(new Fixture(write(dir, "gray-alpha.png", grayAlpha(300, 200), "png"), true));
        files.add(new Fixture(write(dir, "rgba16.png", rgba16(300, 200), "png"), true));
        // an alpha channel without transparency: the gray filter of the legacy converts it as translucent
        files.add(new Fixture(write(dir, "opaque-rgba.png", convert(pattern, BufferedImage.TYPE_INT_ARGB), "png"),
                true));
        // subsampled while reading: 5000 / 2400 = 2
        files.add(new Fixture(write(dir, "large.png", pattern(5000, 3000), "png"), true));
        for (int orientation : new int[] { 2, 3, 5, 6, 7, 8 }) {
            files.add(new Fixture(
                    withOrientation(dir, "orientation-" + orientation + ".jpg", pattern(400, 240), orientation),
                    true));
        }
        // no ImageIO reader of the engine decodes a CMYK JPEG: the external converter does
        Path cmyk = cmykJpeg(dir, pattern);
        if (cmyk != null) {
            files.add(new Fixture(cmyk, converter));
        }
        for (String webp : new String[] { "lossless-rgba-8x6.webp", "lossy-16x12.webp" }) {
            try (InputStream in = ImageViewerParityTest.class.getResourceAsStream("/iped/rcp/core/awt/" + webp)) {
                assertNotNull(in, "test resource " + webp);
                Path file = dir.resolve(webp);
                Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
                files.add(new Fixture(file, true));
            }
        }
        if (root != null) {
            // PSD: the legacy viewer decodes it only through the external converter, like the CMYK JPEG,
            // so a build without the ImageMagick of a release does not require it (T132)
            Path psd = root.resolve(TEST_FILES + "test_OCR.psd");
            if (Files.isRegularFile(psd)) {
                files.add(new Fixture(psd, converter));
            }
            for (String name : new String[] { "test_lenaJpeg.jpg", "test_lenaPng.png", "test_lenaBmp.bmp",
                    "test_horseGif.gif" }) {
                Path file = root.resolve(TEST_FILES + name);
                if (Files.isRegularFile(file)) {
                    files.add(new Fixture(file, true));
                }
            }
            // JPEG 2000: no ImageIO reader of the engine, the external converter
            Path jp2 = root.resolve(TEST_FILES + "test_lenaJp2.jp2");
            if (Files.isRegularFile(jp2)) {
                files.add(new Fixture(jp2, converter));
            }
        }
        return files;
    }

    /** The TIFF fixtures: a generated multi-page document and the TIFFs of the repository. */
    private static List<Path> tiffFixtures(Path dir, Path root) throws IOException {
        List<Path> files = new ArrayList<>();
        // pages subsampled by 2 and not at all, in color, gray and black and white
        List<BufferedImage> pages = List.of(pattern(2600, 1800),
                convert(pattern(900, 600), BufferedImage.TYPE_BYTE_GRAY),
                convert(pattern(1200, 1000), BufferedImage.TYPE_BYTE_BINARY));
        files.add(multipageTiff(dir.resolve("pages.tif"), pages, true));
        // uncompressed strips: some readers fetch a strip with one read call
        files.add(multipageTiff(dir.resolve("pages-uncompressed.tif"), pages, false));
        if (root != null) {
            for (String name : new String[] { "test_lenaTiff.tiff", "test_OCR.tiff" }) {
                Path tiff = root.resolve(TEST_FILES + name);
                if (Files.isRegularFile(tiff)) {
                    files.add(tiff);
                }
            }
        }
        return files;
    }

    /** A deterministic picture: gradients and asymmetric marks, so that flips and turns show. */
    static BufferedImage pattern(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = x * 255 / Math.max(1, width - 1);
                int g = y * 255 / Math.max(1, height - 1);
                int b = ((x / 16) ^ (y / 16)) * 37 & 0xFF;
                image.setRGB(x, y, r << 16 | g << 8 | b);
            }
        }
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(width / 10, height / 10, width / 5, height / 12);
        graphics.setColor(Color.BLACK);
        graphics.fillOval(width / 10, height / 2, width / 8, height / 6);
        graphics.dispose();
        return image;
    }

    private static BufferedImage translucent(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int alpha = (x * 255 / (width - 1)) & 0xFF;
                image.setRGB(x, y, alpha << 24 | (y * 255 / (height - 1)) << 16 | 0x40 << 8 | (255 - alpha));
            }
        }
        return image;
    }

    /** A gray and alpha image (a custom type), translucent from left to right. */
    private static BufferedImage grayAlpha(int width, int height) {
        ComponentColorModel model = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), true, false,
                Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE);
        WritableRaster raster = model.createCompatibleWritableRaster(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                raster.setSample(x, y, 0, y * 255 / (height - 1));
                raster.setSample(x, y, 1, x * 255 / (width - 1));
            }
        }
        return new BufferedImage(model, raster, false, null);
    }

    /** A 16-bit RGBA image (a custom type), translucent from left to right. */
    private static BufferedImage rgba16(int width, int height) {
        ComponentColorModel model = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB),
                new int[] { 16, 16, 16, 16 }, true, false, Transparency.TRANSLUCENT, DataBuffer.TYPE_USHORT);
        WritableRaster raster = model.createCompatibleWritableRaster(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                raster.setSample(x, y, 0, y * 65535 / (height - 1));
                raster.setSample(x, y, 1, 0x4000 + x * 37);
                raster.setSample(x, y, 2, 65535 - x * 200);
                raster.setSample(x, y, 3, x * 65535 / (width - 1));
            }
        }
        return new BufferedImage(model, raster, false, null);
    }

    private static BufferedImage convert(BufferedImage image, int type) {
        BufferedImage converted = new BufferedImage(image.getWidth(), image.getHeight(), type);
        Graphics2D graphics = converted.createGraphics();
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();
        return converted;
    }

    private static Path write(Path dir, String name, BufferedImage image, String format) throws IOException {
        Path file = dir.resolve(name);
        assertTrue(ImageIO.write(image, format, file.toFile()), "no ImageIO writer for " + format);
        return file;
    }

    /**
     * A JPEG with an EXIF orientation tag: a minimal APP1 segment (one IFD0
     * entry, tag 0x0112) after the JFIF segment.
     */
    private static Path withOrientation(Path dir, String name, BufferedImage image, int orientation)
            throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "jpg", jpeg));
        byte[] bytes = jpeg.toByteArray();
        byte[] exif = { (byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, // APP1, length, "Exif\0\0"
                'I', 'I', 0x2A, 0, 8, 0, 0, 0, // little endian TIFF header, IFD0 at 8
                1, 0, // one entry
                0x12, 0x01, 3, 0, 1, 0, 0, 0, (byte) orientation, 0, 0, 0, // orientation, SHORT, 1
                0, 0, 0, 0 }; // no next IFD
        int at = 2;
        if ((bytes[2] & 0xFF) == 0xFF && (bytes[3] & 0xFF) == 0xE0) {
            at = 4 + ((bytes[4] & 0xFF) << 8 | (bytes[5] & 0xFF));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(bytes, 0, at);
        out.write(exif);
        out.write(bytes, at, bytes.length - at);
        Path file = dir.resolve(name);
        Files.write(file, out.toByteArray());
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            assertEquals(orientation, ImageMetadataUtil.getOrientation(in), "EXIF orientation of " + name);
        }
        return file;
    }

    /** A four-channel (CMYK) JPEG written from a raster, or null when no writer takes it. */
    private static Path cmykJpeg(Path dir, BufferedImage rgb) throws IOException {
        int width = rgb.getWidth();
        int height = rgb.getHeight();
        BufferedImage cmyk = new BufferedImage(width, height, BufferedImage.TYPE_4BYTE_ABGR);
        WritableRaster raster = cmyk.getRaster();
        int[] pixel = new int[4];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int value = rgb.getRGB(x, y);
                int r = (value >> 16) & 0xFF;
                int g = (value >> 8) & 0xFF;
                int b = value & 0xFF;
                int k = 255 - Math.max(r, Math.max(g, b));
                pixel[0] = 255 - r - k;
                pixel[1] = 255 - g - k;
                pixel[2] = 255 - b - k;
                pixel[3] = k;
                raster.setPixel(x, y, pixel);
            }
        }
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        while (writers.hasNext()) {
            ImageWriter writer = writers.next();
            Path file = dir.resolve("cmyk.jpg");
            try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
                writer.setOutput(out);
                writer.write(null, new IIOImage(raster, null, null), writer.getDefaultWriteParam());
            } catch (IOException | RuntimeException e) {
                LOGGER.info("JPEG writer {} cannot write a CMYK raster: {}", writer, e.toString());
                continue;
            } finally {
                writer.dispose();
            }
            return file;
        }
        return null;
    }

    /** A video frame mosaic of 3 rows and 4 columns with its {@code Frames=} comment. */
    private static Path mosaic(Path dir) throws IOException {
        int rows = 3;
        int cols = 4;
        int border = 2;
        int frameWidth = 160;
        int frameHeight = 90;
        int width = cols * (frameWidth + border) + 2 * border;
        int height = rows * (frameHeight + border) + 2 * border;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.BLACK);
        graphics.fillRect(0, 0, width, height);
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int x = border + col * (frameWidth + border);
                int y = border + row * (frameHeight + border);
                float hue = (row * cols + col) / (float) (rows * cols);
                graphics.setColor(Color.getHSBColor(hue, 0.7f, 0.9f));
                graphics.fillRect(x, y, frameWidth, frameHeight);
                graphics.setColor(Color.WHITE);
                graphics.fillRect(x + 8, y + 8, 12 + 4 * col, 6 + 4 * row);
            }
        }
        graphics.dispose();
        Path file = dir.resolve("mosaic.jpg");
        ImageUtil.saveJpegWithMetadata(image, file.toFile(), "Frames=" + rows + "x" + cols, 90);
        return file;
    }

    /** A multi-page TIFF (LZW when asked and the writer offers it, else uncompressed). */
    private static Path multipageTiff(Path file, List<BufferedImage> pages, boolean lzw) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("tiff").next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (lzw && param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                if (Arrays.asList(param.getCompressionTypes()).contains("LZW")) {
                    param.setCompressionType("LZW");
                }
            }
            writer.prepareWriteSequence(null);
            for (BufferedImage page : pages) {
                writer.writeToSequence(new IIOImage(page, null, null), param);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return file;
    }

    // ------------------------------------------------------------------
    // comparisons of the image viewer

    /**
     * Loads {@code source} in the legacy viewer and compares the load, gray,
     * blur and the brightness, then the rotations and the filters on the
     * rotated image, with the renders of the same states; leaves the filters
     * off.
     */
    private static void compareWithTools(LegacyImageViewer legacy, IStreamSource source, String label, int[] panel,
            Tally tally, boolean required) throws Exception {
        legacy.loadFile(source, Set.of());
        ImageDecoder.Decoded decoded = ImageDecoder.decode(source);
        if (legacy.shown == null) {
            assertTrue(!required, label + ": the legacy viewer decoded nothing");
            assertNull(decoded.image(), label + ": decoded by the SWT viewer only");
            tally.bothEmpty++;
            tally.notes.add(label + " not decoded on either path");
            return;
        }
        assertNotNull(decoded.image(), label + ": the SWT viewer decoded nothing");
        BufferedImage loaded = legacy.shown;
        assertEquals(loaded.getColorModel().hasAlpha(), decoded.alphaChannel(), label + ": alpha channel");
        int loadedType = loaded.getType();
        assertEquals(loadedType == BufferedImage.TYPE_BYTE_INDEXED || loadedType == BufferedImage.TYPE_CUSTOM
                || loadedType == BufferedImage.TYPE_INT_ARGB_PRE || loadedType == BufferedImage.TYPE_4BYTE_ABGR_PRE,
                decoded.brightnessRedraw(), label + ": brightness redraw");
        tally.images++;
        tally.types.merge(label.substring(label.lastIndexOf('.') + 1), 1, Integer::sum);
        // the gray filter straight on a translucent custom type (see the class comment)
        int grayTolerance = loadedType == BufferedImage.TYPE_CUSTOM && loaded.getColorModel().hasAlpha()
                ? CUSTOM_GRAY_TOLERANCE
                : 0;

        compare(legacy.shown, decoded, state(0, false, false, 0, panel), label + " load", tally);
        legacy.command("gray-scale");
        compare(legacy.shown, decoded, state(0, false, true, 0, panel), label + " gray", tally, grayTolerance);
        legacy.command("blur-image");
        compare(legacy.shown, decoded, state(0, true, true, 0, panel), label + " gray and blur", tally);
        legacy.brightness(40);
        compareShown(legacy, decoded, state(0, true, true, 40, panel), label + " gray, blur, brightness 40", tally);
        legacy.command("gray-scale");
        compareShown(legacy, decoded, state(0, true, false, 40, panel), label + " blur, brightness 40", tally);
        legacy.command("blur-image");
        compareShown(legacy, decoded, state(0, false, false, 40, panel), label + " brightness 40", tally);
        legacy.brightness(100);
        compareShown(legacy, decoded, state(0, false, false, 100, panel), label + " brightness 100", tally);
        legacy.brightness(0);
        compareShown(legacy, decoded, state(0, false, false, 0, panel), label + " brightness 0", tally);
        assertTrue(!legacy.gray() && !legacy.blur(), "the filters are off again");

        int type = loaded.getType();
        if (type == BufferedImage.TYPE_CUSTOM || type == BufferedImage.TYPE_BYTE_INDEXED
                || type == BufferedImage.TYPE_BYTE_BINARY) {
            // ImageUtil.rotate draws into new BufferedImage(w, h, <source type>): a custom type throws
            // and an indexed one gets the default palette; the SWT viewer turns the decoded colors, as
            // the legacy turns those of every other type
            BufferedImage colors = argbCopy(loaded);
            for (int rotation = 1; rotation < 4; rotation++) {
                compare(ImageUtil.rotate(colors, rotation), decoded, state(rotation, false, false, 0, panel),
                        label + " rotation " + rotation + " of the decoded colors", tally);
            }
            tally.notes.add(label + " rotated from its decoded colors (legacy image type " + type + ")");
            return;
        }
        legacy.command("rotate-right");
        compare(legacy.shown, decoded, state(1, false, false, 0, panel), label + " rotate right", tally);
        legacy.command("rotate-right");
        compare(legacy.shown, decoded, state(2, false, false, 0, panel), label + " rotate right x2", tally);
        legacy.command("rotate-left");
        legacy.command("rotate-left");
        legacy.command("rotate-left");
        compare(legacy.shown, decoded, state(3, false, false, 0, panel), label + " rotate left", tally);
        legacy.command("gray-scale");
        compare(legacy.shown, decoded, state(3, false, true, 0, panel), label + " rotated, gray", tally);
        legacy.command("blur-image");
        compare(legacy.shown, decoded, state(3, true, true, 0, panel), label + " rotated, gray and blur", tally);
        legacy.brightness(60);
        compareShown(legacy, decoded, state(3, true, true, 60, panel), label + " rotated, all tools", tally);
        legacy.command("gray-scale");
        legacy.command("blur-image");
        legacy.brightness(0);
        assertTrue(!legacy.gray() && !legacy.blur(), "the filters are off again");
    }

    private static ImageRenderer.State state(int rotation, boolean blur, boolean gray, int brightness, int[] panel) {
        return new ImageRenderer.State(rotation, blur, gray, brightness, panel[0], panel[1]);
    }

    /** The load and one rotation (the mosaic at the panel size of the legacy viewer). */
    private static void compareLoadAndRotation(LegacyImageViewer legacy, IStreamSource source, String label,
            int[] panel, Tally tally) {
        legacy.loadFile(source, Set.of());
        ImageDecoder.Decoded decoded = ImageDecoder.decode(source);
        assertNotNull(legacy.shown, label);
        assertNotNull(decoded.videoComment(), label + ": the Frames= comment");
        tally.images++;
        compare(legacy.shown, decoded, state(0, false, false, 0, panel), label + " load", tally);
        legacy.command("rotate-right");
        compare(legacy.shown, decoded, state(1, false, false, 0, panel), label + " rotate right", tally);
        legacy.command("gray-scale");
        compare(legacy.shown, decoded, state(1, false, true, 0, panel), label + " rotated, gray", tally);
        legacy.command("gray-scale");
    }

    /**
     * Compares the image the legacy panel shows with the render of
     * {@code state}; where the legacy panel could not brighten its image (see
     * the class comment), the render is compared with the legacy brightness of
     * the decoded colors instead, and the tally notes it (DV-122).
     */
    private static void compareShown(LegacyImageViewer legacy, ImageDecoder.Decoded decoded,
            ImageRenderer.State state, String label, Tally tally) {
        if (legacy.brightnessFailure == null) {
            compare(legacy.shown, decoded, state, label, tally);
            return;
        }
        compare(legacy.brightnessOfDecodedColors(state.brightness()), decoded, state,
                label + " of the decoded colors", tally);
        tally.notes.add(label + " brightened from its decoded colors (legacy image type " + legacy.panelImageType()
                + ")");
    }

    /** Compares the image the legacy panel shows with the render of {@code state}. */
    private static void compare(BufferedImage expected, ImageDecoder.Decoded decoded, ImageRenderer.State state,
            String label, Tally tally) {
        compare(expected, decoded, state, label, tally, 0);
    }

    /**
     * Compares the image the legacy panel shows with the render of
     * {@code state}, accepting translucent pixels that differ on screen by up
     * to {@code tolerance} levels (noted in the tally when needed).
     */
    private static void compare(BufferedImage expected, ImageDecoder.Decoded decoded, ImageRenderer.State state,
            String label, Tally tally, int tolerance) {
        assertNotNull(expected, label + ": the legacy panel is empty");
        ImageRenderer.Rendered rendered = ImageRenderer.render(decoded, state);
        assertEquals(expected.getWidth(), rendered.data().width, label + ": width");
        assertEquals(expected.getHeight(), rendered.data().height, label + ": height");
        tally.renders++;
        int[] legacyPixels = legacyPixels(expected);
        int[] swtPixels = swtPixels(rendered.data());
        int worst = worstScreenDifference(legacyPixels, swtPixels);
        if (worst > 0 && tolerance > 0) {
            assertTrue(worst <= tolerance, label + ": translucent pixels differ by " + worst + " levels on screen");
            tally.notes.add(label + " within " + worst + " levels on screen");
            return;
        }
        if (comparePixels(legacyPixels, swtPixels, rendered.data().width, label)) {
            tally.identical++;
        }
    }

    /**
     * Compares the pixels; a difference is accepted only when both pixels look
     * the same composited (equal premultiplied channels).
     *
     * @return whether they are identical
     */
    static boolean comparePixels(int[] expected, int[] actual, int width, String label) {
        assertEquals(expected.length, actual.length, label + ": pixel count");
        boolean identical = true;
        for (int i = 0; i < expected.length; i++) {
            if (expected[i] != actual[i]) {
                identical = false;
                int index = i;
                assertTrue(sameOnScreen(expected[i], actual[i]), () -> label + ": pixel " + index % width + ","
                        + index / width + " legacy " + Integer.toHexString(expected[index]) + ", SWT "
                        + Integer.toHexString(actual[index]));
            }
        }
        return identical;
    }

    /**
     * The largest difference of a premultiplied channel between pixels of the
     * same alpha (Integer.MAX_VALUE when an alpha differs).
     */
    private static int worstScreenDifference(int[] expected, int[] actual) {
        assertEquals(expected.length, actual.length, "pixel count");
        int worst = 0;
        for (int i = 0; i < expected.length; i++) {
            if (expected[i] == actual[i]) {
                continue;
            }
            int alpha = expected[i] >>> 24;
            if (alpha != actual[i] >>> 24) {
                return Integer.MAX_VALUE;
            }
            for (int shift = 0; shift <= 16; shift += 8) {
                worst = Math.max(worst, Math.abs(
                        mul8(alpha, (expected[i] >> shift) & 0xFF) - mul8(alpha, (actual[i] >> shift) & 0xFF)));
            }
        }
        return worst;
    }

    /** The pixels the legacy panel paints: the image copied into an ARGB image as the Java2D loops do. */
    static int[] legacyPixels(BufferedImage image) {
        BufferedImage argb = argbCopy(image);
        return argb.getRGB(0, 0, argb.getWidth(), argb.getHeight(), null, 0, argb.getWidth());
    }

    /** {@code image} drawn into a {@code TYPE_INT_ARGB} image, alpha included. */
    static BufferedImage argbCopy(BufferedImage image) {
        BufferedImage argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = argb.createGraphics();
        graphics.setComposite(AlphaComposite.Src);
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();
        return argb;
    }

    /** The ARGB pixels of the image data of a render (direct 32-bit palette, alpha channel or opaque). */
    static int[] swtPixels(ImageData data) {
        int[] row = new int[data.width];
        int[] pixels = new int[data.width * data.height];
        for (int y = 0; y < data.height; y++) {
            data.getPixels(0, y, data.width, row, 0);
            for (int x = 0; x < data.width; x++) {
                int alpha = data.alphaData == null ? 0xFF : data.alphaData[y * data.width + x] & 0xFF;
                pixels[y * data.width + x] = alpha << 24 | (row[x] & 0xFFFFFF);
            }
        }
        return pixels;
    }

    private static int mul8(int alpha, int value) {
        return (alpha * value + 127) / 255;
    }

    private static boolean sameOnScreen(int expected, int actual) {
        int alpha = expected >>> 24;
        if (alpha != actual >>> 24) {
            return false;
        }
        for (int shift = 0; shift <= 16; shift += 8) {
            if (mul8(alpha, (expected >> shift) & 0xFF) != mul8(alpha, (actual >> shift) & 0xFF)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // face rectangles (VW-12)

    /**
     * The red rectangle of a similar-faces search, at load and through the
     * rotations: the box of the pixels the legacy rectangle changed (the image
     * with the face location against the image without it) is the box the
     * overlay places, grown by the halo (one stroke on each side), within two
     * pixels of antialiasing.
     */
    private static void compareFaces(LegacyImageViewer legacy, IStreamSource source, String label, String face,
            int[] panel, Tally tally) {
        Set<String> terms = Set.of(face);
        ImageDecoder.Decoded decoded = ImageDecoder.decode(source);
        assertNotNull(decoded.image(), label);
        int width = decoded.image().width();
        int height = decoded.image().height();
        int stroke = FaceOverlay.strokeWidth(width, height);
        double scale = FaceOverlay.scale(decoded.original(), width, height);
        List<FaceOverlay.Box> boxes = FaceOverlay.boxes(terms, scale, stroke, FaceOverlay.SIMILAR_FACE, true);
        assertEquals(1, boxes.size(), label + ": one face box");
        for (int rotation = 0; rotation < 4; rotation++) {
            legacy.loadFile(source, Set.of());
            for (int turn = 0; turn < rotation; turn++) {
                legacy.command("rotate-right");
            }
            BufferedImage plain = legacy.shown;
            legacy.loadFile(source, terms);
            for (int turn = 0; turn < rotation; turn++) {
                legacy.command("rotate-right");
            }
            BufferedImage marked = legacy.shown;
            int[] changed = changedBox(plain, marked);
            ImageRenderer.Rendered rendered = ImageRenderer.render(decoded, state(rotation, false, false, 0, panel));
            double[] rect = FaceOverlay.place(boxes.get(0), rendered.placement());
            String where = label + " face at rotation " + rotation;
            if (rect == null) {
                assertNull(changed, where + ": the legacy drew a face the overlay hides");
                continue;
            }
            assertNotNull(changed, where + ": the legacy drew no rectangle");
            double halo = stroke * FaceOverlay.shownScale(rendered.placement());
            double[] expected = { rect[0] - halo, rect[1] - halo, rect[2] + halo, rect[3] + halo };
            for (int side = 0; side < 4; side++) {
                assertTrue(Math.abs(expected[side] - changed[side]) <= 2.5, where + ": legacy box "
                        + Arrays.toString(changed) + ", overlay box " + Arrays.toString(expected));
            }
            tally.faces++;
        }
    }

    /** {left, top, right, bottom} (right and bottom exclusive) of the pixels that differ, or null. */
    private static int[] changedBox(BufferedImage plain, BufferedImage marked) {
        assertEquals(plain.getWidth(), marked.getWidth());
        assertEquals(plain.getHeight(), marked.getHeight());
        int[] a = legacyPixels(plain);
        int[] b = legacyPixels(marked);
        int width = plain.getWidth();
        int left = Integer.MAX_VALUE;
        int top = Integer.MAX_VALUE;
        int right = -1;
        int bottom = -1;
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                int x = i % width;
                int y = i / width;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x + 1);
                bottom = Math.max(bottom, y + 1);
            }
        }
        return right < 0 ? null : new int[] { left, top, right, bottom };
    }

    // ------------------------------------------------------------------
    // TIFF (VW-27)

    /**
     * The legacy TIFF viewer's reads ({@code TiffViewer.openContent} and
     * {@code displayPage}): the first ImageIO reader of the cached input
     * stream, each page subsampled into the first image type of the reader,
     * then the EXIF orientation of the file. Its {@code getCompatibleImage}
     * (a copy into the screen format, which needs a display) is replaced by a
     * copy into an ARGB image: it does not change what the panel paints.
     */
    private static final class LegacyTiff implements Closeable {

        private final InputStream is;
        private final ImageInputStream iis;
        private final ImageReader reader;
        final int numPages;
        final int orientation;

        LegacyTiff(IStreamSource content) throws IOException {
            is = content.getSeekableInputStream();
            iis = ImageIO.createImageInputStream(is);
            reader = ImageIO.getImageReaders(iis).next();
            reader.setInput(iis, false, true);
            numPages = reader.getNumImages(true);
            try (InputStream is2 = content.getSeekableInputStream();
                    BufferedInputStream in = new BufferedInputStream(is2)) {
                orientation = ImageMetadataUtil.getOrientation(in);
            }
        }

        /**
         * Page {@code currentPage} (from 1), as read, before the screen copy;
         * when the reader fails on the pixels, what it decoded before (the
         * legacy viewer printed the error and showed the destination image).
         */
        BufferedImage page(int currentPage) throws IOException {
            int w0 = reader.getWidth(currentPage - 1);
            int h0 = reader.getHeight(currentPage - 1);
            ImageReadParam params = reader.getDefaultReadParam();
            int sampling = w0 > h0 ? w0 / 1000 : h0 / 1000;
            if (sampling < 1) {
                sampling = 1;
            }
            int finalW = (int) Math.ceil((float) w0 / sampling);
            int finalH = (int) Math.ceil((float) h0 / sampling);
            params.setSourceSubsampling(sampling, sampling, 0, 0);
            BufferedImage image = reader.getImageTypes(currentPage - 1).next().createBufferedImage(finalW, finalH);
            params.setDestination(image);
            try {
                reader.read(currentPage - 1, params);
            } catch (IOException | RuntimeException e) {
                LOGGER.info("Legacy TIFF read of page {} failed: {}", currentPage, e.toString());
            }
            return image;
        }

        @Override
        public void close() throws IOException {
            reader.dispose();
            iis.close();
            is.close();
        }
    }

    private static void compareTiff(IStreamSource source, String label, Tally tally) throws IOException {
        LegacyTiff document;
        try {
            document = new LegacyTiff(source);
        } catch (IOException | RuntimeException e) {
            // the legacy viewer printed the error and showed no page: neither may the SWT viewer
            TiffPages.PageRead first = TiffPages.readPage(source, 0, 0);
            assertNull(first.page().image(), label + ": read by the SWT viewer only");
            tally.bothEmpty++;
            return;
        }
        try (LegacyTiff legacy = document) {
            int orientation = TiffPages.orientationOf(source);
            assertEquals(Math.max(0, legacy.orientation), orientation, label + ": orientation");
            for (int page = 1; page <= legacy.numPages; page++) {
                String where = label + " page " + page + "/" + legacy.numPages;
                BufferedImage read;
                try {
                    read = legacy.page(page);
                } catch (IOException | RuntimeException e) {
                    // no page dimensions or image type: the legacy panel stayed empty
                    assertNull(TiffPages.readPage(source, page - 1, orientation).page().image(),
                            where + ": read by the SWT viewer only");
                    tally.bothEmpty++;
                    continue;
                }
                boolean alpha = read.getColorModel().hasAlpha();
                // getCompatibleImage, then the orientation of the file
                BufferedImage expected = argbCopy(read);
                if (legacy.orientation > 0) {
                    expected = ImageUtil.applyOrientation(expected, legacy.orientation);
                }
                TiffPages.PageRead actual = TiffPages.readPage(source, page - 1, orientation);
                assertEquals(legacy.numPages, actual.pages(), where + ": page count");
                assertNotNull(actual.page().image(), where + ": the SWT viewer read nothing");
                assertEquals(alpha, actual.page().alphaChannel(), where + ": alpha channel");
                compare(expected, actual.page(), new ImageRenderer.State(0, false, false, 0, 0, 0), where, tally);
                // the rotation of the toolbar, applied after the orientation
                compare(ImageUtil.rotate(expected, 1), actual.page(), new ImageRenderer.State(1, false, false, 0, 0, 0),
                        where + " rotated", tally);
                tally.pages++;
            }
            tally.types.merge("tiff", 1, Integer::sum);
        }
    }

    // ------------------------------------------------------------------
    // case leg

    private static String compareCase(Path caseDir, String converter) throws Exception {
        ICaseSessionManager manager = new CaseSessionService();
        CaseSession session = manager.open(List.of(caseDir));
        LegacyImageViewer legacy = new LegacyImageViewer();
        legacy.init();
        try {
            IPEDMultiSource source = session.getSource();
            MultiSearchResult all = new IPEDSearcher(source, new MatchAllDocsQuery()).multiSearch();
            int total = all.getLength();
            if (total == 0) {
                return SKIP_LINE + "the case lists no item";
            }
            int[] panel = PANELS[0];
            legacy.setPanelSize(panel[0], panel[1]);
            Tally tally = new Tally();
            Set<IItemId> seen = new HashSet<>();
            Map<String, Integer> perType = new TreeMap<>();
            int tiffs = 0;
            for (int probe = 0; probe < SPREAD_PROBES + total && tally.images + tally.bothEmpty < CASE_SAMPLE;
                    probe++) {
                int index = probe < SPREAD_PROBES ? (int) ((long) probe * total / SPREAD_PROBES)
                        : probe - SPREAD_PROBES;
                IItemId id = all.getItem(index);
                if (!seen.add(id)) {
                    continue;
                }
                Document doc = source.getSearcher().doc(source.getLuceneId(id));
                String mediaType = doc.get(IndexItem.CONTENTTYPE);
                // the types the legacy image viewer takes (ImageViewer.isSupportedType)
                if (mediaType == null || !mediaType.startsWith("image")
                        || perType.getOrDefault(mediaType, 0) >= PER_TYPE) {
                    continue;
                }
                IItem item = source.getItemByItemId(id);
                String label = id + " " + doc.get(IndexItem.PATH) + " (" + mediaType + ")";
                if ("image/tiff".equals(mediaType)) {
                    if (tiffs < CASE_TIFFS) {
                        tiffs++;
                        perType.merge(mediaType, 1, Integer::sum);
                        compareTiff(item, label, tally);
                    }
                    continue;
                }
                perType.merge(mediaType, 1, Integer::sum);
                try {
                    if (tally.images < CASE_TOOLS_SAMPLE) {
                        compareWithTools(legacy, item, label, panel, tally, false);
                    } else {
                        legacy.loadFile(item, Set.of());
                        ImageDecoder.Decoded decoded = ImageDecoder.decode(item);
                        if (legacy.shown == null) {
                            assertNull(decoded.image(), label + ": decoded by the SWT viewer only");
                            tally.bothEmpty++;
                        } else {
                            assertNotNull(decoded.image(), label + ": the SWT viewer decoded nothing");
                            tally.images++;
                            compare(legacy.shown, decoded, state(0, false, false, 0, panel), label, tally);
                        }
                    }
                } catch (RuntimeException e) {
                    // an exception of the legacy or of the SWT code does not name the item
                    throw new IllegalStateException(label + ": " + e, e);
                }
            }
            tally.types.clear();
            tally.types.putAll(perType);
            tally.notes.removeIf(note -> note.endsWith(" not decoded on either path"));
            if (tally.images == 0 && tally.pages == 0) {
                return SKIP_LINE + "the case has no image the legacy viewer decodes";
            }
            tally.notes.add("external converter: " + converter);
            return RESULT_LINE + tally;
        } finally {
            legacy.dispose();
            manager.close();
        }
    }

}
