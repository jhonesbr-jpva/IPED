package iped.rcp.tests.parity;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.RescaleOp;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import javax.imageio.ImageIO;

import iped.engine.task.similarity.ImageSimilarity;
import iped.utils.ExternalImageConverter;
import iped.utils.IOUtil;
import iped.utils.ImageUtil;

/**
 * Images of the external similarity search tests (task T107, inventory SI-01):
 * generated pictures in the formats and image types the legacy reference
 * pipeline treats differently, evidence for a case processed with the image
 * similarity task and the external images searched in it, and the legacy
 * reference pipeline itself, copied from
 * {@code SimilarImagesFilterActions.searchSimilarImages(true)}
 * ({@code SimilarImagesFilterActions.java:74-110}), as the baseline.
 */
public final class SimilarityImages {

    /** Legacy {@code SimilarImagesFilterActions.sampleFactor}. */
    private static final int LEGACY_SAMPLE_FACTOR = 3;

    private SimilarityImages() {
    }

    /** The JPEG thumbnail and the similarity features of a reference image of the legacy UI. */
    public record LegacyImageReference(byte[] thumbnail, byte[] features) {
    }

    /**
     * The reference of the legacy external similar images search of
     * {@code file}, computed by the legacy code
     * ({@code SimilarImagesFilterActions.java:74-110}; its stack traces are
     * dropped).
     *
     * @return the reference, or null when the legacy shows "Unable to open
     *         the selected image"
     */
    public static LegacyImageReference legacyReference(File file) throws IOException {
        BufferedImage img = null;
        BufferedInputStream is = null;
        try {
            is = new BufferedInputStream(new FileInputStream(file));
            img = ImageUtil.getSubSampledImage(is, ImageSimilarity.maxDim * LEGACY_SAMPLE_FACTOR);
        } catch (Exception e) {
            // legacy: e.printStackTrace()
        } finally {
            IOUtil.closeQuietly(is);
        }
        if (img == null) {
            try (ExternalImageConverter externalImageConverter = new ExternalImageConverter()) {
                is = new BufferedInputStream(new FileInputStream(file));
                img = externalImageConverter.getImage(is, ImageSimilarity.maxDim, false, file.length());
            } catch (Exception e) {
                // legacy: e.printStackTrace()
            } finally {
                IOUtil.closeQuietly(is);
            }
        }
        if (img == null) {
            return null;
        }
        img = ImageUtil.resizeImage(img, ImageSimilarity.maxDim, ImageSimilarity.maxDim, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", baos);
        return new LegacyImageReference(baos.toByteArray(), new ImageSimilarity().extractFeatures(img));
    }

    /**
     * Images of every path of the legacy reference pipeline: ImageIO formats
     * (PNG, JPEG, GIF, BMP), opaque, translucent, gray and indexed types,
     * images larger than the subsampling size and smaller than the similarity
     * size, and a file that is no image.
     */
    public static List<Path> writeFormats(Path dir) throws IOException {
        Files.createDirectories(dir);
        List<Path> files = new ArrayList<>();
        files.add(write(pattern(1, 640, 480, BufferedImage.TYPE_INT_RGB), "png", dir.resolve("rgb.png")));
        files.add(write(translucent(pattern(2, 300, 200, BufferedImage.TYPE_INT_ARGB)), "png",
                dir.resolve("alpha.png")));
        files.add(write(gray(pattern(3, 200, 300, BufferedImage.TYPE_INT_RGB)), "png", dir.resolve("gray.png")));
        files.add(write(pattern(4, 1600, 1200, BufferedImage.TYPE_INT_RGB), "jpg", dir.resolve("photo.jpg")));
        files.add(write(indexed(pattern(5, 64, 48, BufferedImage.TYPE_INT_RGB)), "gif", dir.resolve("small.gif")));
        files.add(write(convert(pattern(6, 1000, 100, BufferedImage.TYPE_INT_RGB), BufferedImage.TYPE_3BYTE_BGR),
                "bmp", dir.resolve("wide.bmp")));
        Path text = dir.resolve("notimage.txt");
        Files.writeString(text, "not an image\n", StandardCharsets.UTF_8);
        files.add(text);
        return files;
    }

    /**
     * Evidence of a case processed with the image similarity task: five
     * pictures, each also as a smaller PNG copy, a byte copy of the first one
     * (the same features and hash), two more scaled copies of it (a search for
     * it finds more than three images, which the engine scorer re-ranks and
     * scores again) and a gray picture.
     */
    public static List<Path> writeEvidence(Path dir) throws IOException {
        Files.createDirectories(dir);
        List<Path> files = new ArrayList<>();
        for (int seed = 11; seed <= 15; seed++) {
            BufferedImage picture = pattern(seed, 800, 600, BufferedImage.TYPE_INT_RGB);
            files.add(write(picture, "jpg", dir.resolve("picture" + seed + ".jpg")));
            files.add(write(scale(picture, 320, 240), "png", dir.resolve("picture" + seed + "-small.png")));
            if (seed == 11) {
                files.add(write(scale(picture, 640, 480), "png", dir.resolve("picture11-medium.png")));
                files.add(write(scale(picture, 200, 150), "jpg", dir.resolve("picture11-tiny.jpg")));
            }
        }
        Path copy = dir.resolve("picture11-copy.jpg");
        Files.copy(dir.resolve("picture11.jpg"), copy);
        files.add(copy);
        files.add(write(gray(pattern(16, 640, 480, BufferedImage.TYPE_INT_RGB)), "png", dir.resolve("gray16.png")));
        return files;
    }

    /**
     * External images searched in the case of {@link #writeEvidence}: a byte
     * copy of an evidence picture, a lossless and a smaller copy of others, a
     * brighter, a cropped and a translucent variant of others, a picture unlike
     * any of them and a file that is no image.
     */
    public static List<Path> writeExternals(Path dir) throws IOException {
        Files.createDirectories(dir);
        List<Path> files = new ArrayList<>();
        files.add(write(pattern(11, 800, 600, BufferedImage.TYPE_INT_RGB), "jpg", dir.resolve("same11.jpg")));
        files.add(write(pattern(12, 800, 600, BufferedImage.TYPE_INT_RGB), "png", dir.resolve("lossless12.png")));
        files.add(write(scale(pattern(15, 800, 600, BufferedImage.TYPE_INT_RGB), 400, 300), "jpg",
                dir.resolve("half15.jpg")));
        files.add(write(brighter(pattern(12, 800, 600, BufferedImage.TYPE_INT_RGB)), "jpg",
                dir.resolve("brighter12.jpg")));
        files.add(write(convert(pattern(13, 800, 600, BufferedImage.TYPE_INT_RGB).getSubimage(100, 75, 600, 450),
                BufferedImage.TYPE_3BYTE_BGR), "bmp", dir.resolve("cropped13.bmp")));
        files.add(write(translucent(convert(pattern(14, 800, 600, BufferedImage.TYPE_INT_RGB),
                BufferedImage.TYPE_INT_ARGB)), "png", dir.resolve("translucent14.png")));
        files.add(write(noise(97, 400, 300), "png", dir.resolve("noise.png")));
        Path text = dir.resolve("notimage.txt");
        Files.writeString(text, "not an image\n", StandardCharsets.UTF_8);
        files.add(text);
        return files;
    }

    /** A picture of seeded gradients and shapes. */
    public static BufferedImage pattern(int seed, int width, int height, int type) {
        Random random = new Random(seed);
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color top = new Color(random.nextInt(256), random.nextInt(256), random.nextInt(256));
            Color bottom = new Color(random.nextInt(256), random.nextInt(256), random.nextInt(256));
            g.setPaint(new java.awt.GradientPaint(0, 0, top, width, height, bottom));
            g.fillRect(0, 0, width, height);
            for (int i = 0; i < 12; i++) {
                g.setColor(new Color(random.nextInt(256), random.nextInt(256), random.nextInt(256)));
                int x = random.nextInt(width);
                int y = random.nextInt(height);
                int w = 1 + random.nextInt(Math.max(1, width / 3));
                int h = 1 + random.nextInt(Math.max(1, height / 3));
                if (random.nextBoolean()) {
                    g.fillOval(x, y, w, h);
                } else {
                    g.fillRect(x, y, w, h);
                }
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    private static BufferedImage noise(int seed, int width, int height) {
        Random random = new Random(seed);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        return image;
    }

    /** A copy with translucent pixels (an ARGB overlay with alpha from 0 to 255). */
    private static BufferedImage translucent(BufferedImage argb) {
        Graphics2D g = argb.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setColor(new Color(255, 255, 255, 0));
            g.fillRect(0, 0, argb.getWidth() / 4, argb.getHeight() / 4);
            g.setColor(new Color(20, 120, 220, 96));
            g.fillOval(argb.getWidth() / 3, argb.getHeight() / 3, argb.getWidth() / 2, argb.getHeight() / 2);
        } finally {
            g.dispose();
        }
        return argb;
    }

    private static BufferedImage gray(BufferedImage image) {
        return convert(image, BufferedImage.TYPE_BYTE_GRAY);
    }

    private static BufferedImage indexed(BufferedImage image) {
        return convert(image, BufferedImage.TYPE_BYTE_INDEXED);
    }

    private static BufferedImage brighter(BufferedImage image) {
        return new RescaleOp(1.15f, 12f, null).filter(image, null);
    }

    private static BufferedImage scale(BufferedImage image, int width, int height) {
        BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = scaled.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return scaled;
    }

    private static BufferedImage convert(BufferedImage image, int type) {
        BufferedImage converted = new BufferedImage(image.getWidth(), image.getHeight(), type);
        Graphics2D g = converted.createGraphics();
        try {
            g.drawImage(image, 0, 0, null);
        } finally {
            g.dispose();
        }
        return converted;
    }

    private static Path write(BufferedImage image, String format, Path file) throws IOException {
        if (!ImageIO.write(image, format, file.toFile())) {
            throw new IOException("No ImageIO writer for " + format + " (" + image.getType() + ")");
        }
        return file;
    }
}
