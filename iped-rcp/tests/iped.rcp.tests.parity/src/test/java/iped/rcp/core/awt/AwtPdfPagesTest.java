package iped.rcp.core.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.core.image.ArgbImage;
import iped.utils.FileContentSource;

/**
 * T136 (inventory VW-07 and VW-10; user decisions DS-01 (a) and DS-03 (a);
 * divergence DV-85) — the degraded mode of the PDF viewer: the first page of a
 * PDF rendered by PDFBox through the headless boundary
 * ({@link AwtPdfPages}), read in place from the seekable stream of the
 * source: its size fits the limits, a page rotated by its {@code /Rotate}
 * keeps the rotation, the drawing is where the document puts it, the page
 * count is the one of the document, and a file that is not a PDF fails.
 */
class AwtPdfPagesTest {

    @TempDir
    Path dir;

    @Test
    void theFirstPageIsRenderedWithinTheLimits() throws Exception {
        File pdf = pdf(dir.resolve("letter.pdf"), 3, 0); //$NON-NLS-1$
        AwtPdfPages.RenderedPage page = AwtPdfPages.firstPage(new FileContentSource(pdf), 2000, 2f);
        assertNotNull(page);
        assertEquals(3, page.pageCount());
        ArgbImage image = page.image();
        // a letter page (612 x 792 pt) at the largest scale, 2: 1224 x 1584 pixels
        assertEquals(1224, image.width());
        assertEquals(1584, image.height());
        // the black square of the page (from 72,72 to 172,172 pt, origin at the bottom left)
        assertEquals(0xFF000000, pixel(image, 244, 1584 - 244) & 0xFFFFFFFF, "inside the square");
        assertEquals(0xFFFFFFFF, pixel(image, 600, 200) & 0xFFFFFFFF, "the white page outside it");

        AwtPdfPages.RenderedPage small = AwtPdfPages.firstPage(new FileContentSource(pdf), 396, 2f);
        assertEquals(396, small.image().height(), "the longest side fits the limit");
        assertEquals(306, small.image().width());
    }

    @Test
    void aRotatedPageKeepsItsRotation() throws Exception {
        File pdf = pdf(dir.resolve("rotated.pdf"), 1, 90); //$NON-NLS-1$
        AwtPdfPages.RenderedPage page = AwtPdfPages.firstPage(new FileContentSource(pdf), 2000, 1f);
        assertEquals(792, page.image().width(), "rotated by 90 degrees: landscape");
        assertEquals(612, page.image().height());
    }

    @Test
    void aFileThatIsNotAPdfFails() throws Exception {
        Path junk = dir.resolve("junk.pdf"); //$NON-NLS-1$
        Files.write(junk, "%PDF-1.4\nthis is not a PDF at all\n".getBytes(StandardCharsets.US_ASCII)); //$NON-NLS-1$
        assertNoPage(junk);
        Path empty = dir.resolve("empty.pdf"); //$NON-NLS-1$
        Files.write(empty, new byte[0]);
        assertNoPage(empty);
        Path text = dir.resolve("text.pdf"); //$NON-NLS-1$
        Files.write(text, "just some text".getBytes(StandardCharsets.US_ASCII)); //$NON-NLS-1$
        assertNoPage(text);
    }

    @Test
    void theScaleFitsTheLongestSide() {
        PDPage page = new PDPage(PDRectangle.LETTER);
        assertEquals(1f, AwtPdfPages.scaleFor(page, 792, 2f), 1e-6);
        assertEquals(2f, AwtPdfPages.scaleFor(page, 100_000, 2f), 1e-6);
        assertTrue(AwtPdfPages.scaleFor(page, 1, 2f) > 0);
    }

    /** A PDF of {@code pages} letter pages, the first with a black square, all rotated by {@code rotation}. */
    private static File pdf(Path file, int pages, int rotation) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                page.setRotation(rotation);
                document.addPage(page);
                if (i == 0) {
                    try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                        content.setNonStrokingColor(0f, 0f, 0f);
                        content.addRect(72, 72, 100, 100);
                        content.fill();
                    }
                }
            }
            document.save(file.toFile());
        }
        return file.toFile();
    }

    /** The raster viewer shows the legacy message for a document that fails or has no page. */
    private static void assertNoPage(Path file) {
        try {
            assertNull(AwtPdfPages.firstPage(new FileContentSource(file.toFile()), 2000, 2f), file + " has a page");
        } catch (IOException | RuntimeException e) {
            // expected: not a PDF
        }
    }

    private static int pixel(ArgbImage image, int x, int y) {
        return image.argb()[y * image.width() + x];
    }
}
