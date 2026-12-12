package iped.parsers.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * T213: the JVM of the external conversion of PDF pages to images (OCR with
 * {@code pdfToImg.externalConv}) gets the {@code java.io.tmpdir} of the JVM
 * that launches it, the temporary folder of the run in the processing, instead
 * of the system temporary folder.
 */
public class PDFToImageCommandTest {

    @Test
    public void externalConversionCommandGivesTheChildTheTemporaryFolder() throws Exception {
        File pdf = new File("some folder", "doc.pdf");
        File output = new File("out folder", "page.png");

        try (PDFToImage converter = new PDFToImage()) {
            List<String> cmd = Arrays.asList(converter.externalConversionCommand("lib/*", pdf, 3, output));

            String option = "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir");
            int main = cmd.indexOf(PDFToImage.class.getCanonicalName());
            assertEquals(1, cmd.stream().filter(arg -> arg.startsWith("-Djava.io.tmpdir")).count());
            // a JVM option: before the main class
            assertTrue(cmd.toString(), cmd.indexOf(option) > 0 && cmd.indexOf(option) < main);
            assertEquals(Arrays.asList("java", "-cp", "lib/*"), cmd.subList(0, 3));
            assertEquals(Arrays.asList(pdf.getAbsolutePath(), output.getAbsolutePath(), "3"),
                    cmd.subList(main + 1, main + 4));
        }
    }
}
