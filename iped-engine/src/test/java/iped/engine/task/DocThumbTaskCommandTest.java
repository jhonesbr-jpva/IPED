package iped.engine.task;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.util.Arrays;

import org.junit.Test;

import iped.parsers.util.PDFToThumb;

/**
 * T213: the JVM of the external PDF thumbnail conversion gets the
 * {@code java.io.tmpdir} of the processing JVM, the temporary folder of the
 * run, instead of the system temporary folder.
 */
public class DocThumbTaskCommandTest {

    @Test
    public void externalPdfThumbCommandGivesTheChildTheTemporaryFolder() {
        File pdf = new File("some folder", "doc.pdf");

        String[] cmd = DocThumbTask.externalPdfThumbCommand("lib/*", 512, pdf, 160, "item name", true);

        assertEquals(Arrays.asList("java", "-cp", "lib/*", "-Xmx512M",
                "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"), PDFToThumb.class.getCanonicalName(),
                pdf.getAbsolutePath(), "160", "item name", "true"), Arrays.asList(cmd));
    }
}
