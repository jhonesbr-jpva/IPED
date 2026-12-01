package iped.rcp.tests.swtbot;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Generated content that is heavy to load in the preview (task T126, inventory
 * VW-13): a large JPEG, a multipage TIFF and a PDF whose pages draw a large
 * JPEG. The reference case of the harness has small images, single-page TIFFs
 * and short PDFs only. Test code: the AWT image classes used here are outside
 * the FR-031 rules (research R17, test exemptions).
 */
final class HeavyContent {

    private HeavyContent() {
    }

    /** A {@code width} x {@code height} JPEG with a noisy gradient (expensive to decode). */
    static Path jpeg(Path dir, String name, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(width * 31L + height);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int noise = random.nextInt(48);
                int r = (x * 255 / width + noise) & 0xFF;
                int g = (y * 255 / height + noise) & 0xFF;
                int b = ((x + y) * 255 / (width + height) + noise) & 0xFF;
                row[x] = (r << 16) | (g << 8) | b;
            }
            image.setRGB(0, y, width, 1, row, 0, width);
        }
        Path file = dir.resolve(name);
        if (!ImageIO.write(image, "jpg", file.toFile())) { //$NON-NLS-1$
            throw new IOException("no JPEG writer");
        }
        return file;
    }

    /** A TIFF of {@code pages} LZW-compressed RGB pages of {@code width} x {@code height}. */
    static Path multipageTiff(Path dir, String name, int pages, int width, int height) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("tiff"); //$NON-NLS-1$
        if (!writers.hasNext()) {
            throw new IOException("no TIFF writer");
        }
        ImageWriter writer = writers.next();
        Path file = dir.resolve(name);
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionType("LZW"); //$NON-NLS-1$
            writer.prepareWriteSequence(null);
            int[] row = new int[width];
            for (int page = 0; page < pages; page++) {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        int v = ((x / 16 + y / 16 + page) & 1) == 0 ? 0x20 : 0xE0;
                        row[x] = (v << 16) | (((x * 255) / width) << 8) | ((y * 255) / height);
                    }
                    image.setRGB(0, y, width, 1, row, 0, width);
                }
                writer.writeToSequence(new IIOImage(image, null, null), param);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return file;
    }

    /**
     * A PDF of {@code pages} pages that all draw the same JPEG (a DCT image
     * XObject of {@code imageWidth} x {@code imageHeight}) over the whole page.
     */
    static Path pdfWithImage(Path dir, String name, Path jpeg, int imageWidth, int imageHeight, int pages)
            throws IOException {
        byte[] jpegBytes = Files.readAllBytes(jpeg);
        ByteArrayOutputStream pdf = new ByteArrayOutputStream(jpegBytes.length + 64 * 1024);
        List<Integer> offsets = new ArrayList<>();
        int pageWidth = 612;
        int pageHeight = Math.max(1, Math.round(612f * imageHeight / imageWidth));
        int imageObject = 3 + 2 * pages;

        write(pdf, "%PDF-1.4\n%âãÏÓ\n"); //$NON-NLS-1$
        offsets.add(pdf.size());
        write(pdf, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"); //$NON-NLS-1$
        offsets.add(pdf.size());
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages; i++) {
            kids.append(3 + 2 * i).append(" 0 R "); //$NON-NLS-1$
        }
        write(pdf, "2 0 obj\n<< /Type /Pages /Kids [" + kids + "] /Count " + pages + " >>\nendobj\n"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        String content = "q " + pageWidth + " 0 0 " + pageHeight + " 0 0 cm /Im0 Do Q\n"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        for (int i = 0; i < pages; i++) {
            int pageObject = 3 + 2 * i;
            offsets.add(pdf.size());
            write(pdf, pageObject + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + pageWidth + " " //$NON-NLS-1$ //$NON-NLS-2$
                    + pageHeight + "] /Resources << /XObject << /Im0 " + imageObject + " 0 R >> >> /Contents " //$NON-NLS-1$ //$NON-NLS-2$
                    + (pageObject + 1) + " 0 R >>\nendobj\n"); //$NON-NLS-1$
            offsets.add(pdf.size());
            write(pdf, (pageObject + 1) + " 0 obj\n<< /Length " + content.length() + " >>\nstream\n" + content //$NON-NLS-1$ //$NON-NLS-2$
                    + "endstream\nendobj\n"); //$NON-NLS-1$
        }
        offsets.add(pdf.size());
        write(pdf, imageObject + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + imageWidth + " /Height " //$NON-NLS-1$ //$NON-NLS-2$
                + imageHeight + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " //$NON-NLS-1$
                + jpegBytes.length + " >>\nstream\n"); //$NON-NLS-1$
        pdf.write(jpegBytes);
        write(pdf, "\nendstream\nendobj\n"); //$NON-NLS-1$
        int xref = pdf.size();
        write(pdf, "xref\n0 " + (offsets.size() + 1) + "\n0000000000 65535 f \n"); //$NON-NLS-1$ //$NON-NLS-2$
        for (int offset : offsets) {
            write(pdf, String.format(Locale.ROOT, "%010d 00000 n \n", offset)); //$NON-NLS-1$
        }
        write(pdf, "trailer\n<< /Size " + (offsets.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref //$NON-NLS-1$ //$NON-NLS-2$
                + "\n%%EOF\n"); //$NON-NLS-1$
        Path file = dir.resolve(name);
        try (OutputStream out = Files.newOutputStream(file)) {
            pdf.writeTo(out);
        }
        return file;
    }

    private static void write(ByteArrayOutputStream out, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.ISO_8859_1);
        out.write(bytes, 0, bytes.length);
    }
}
