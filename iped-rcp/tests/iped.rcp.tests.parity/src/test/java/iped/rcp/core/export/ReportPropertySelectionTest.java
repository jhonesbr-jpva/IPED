package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.task.index.IndexItem;
import iped.engine.util.Util;
import iped.properties.BasicProps;

/**
 * The choice of the properties of the HTML report (task T190, parity inventory
 * EX-03): {@link ReportPropertySelection} keeps it in the file of the legacy
 * report dialog, in the format of {@link PropertySelection}; the dialog starts
 * with the saved choice, or with the basic properties of the report; a test
 * property replaces the file. The engine side (the file the report generation
 * reads and its basic properties) is {@code ReportPropertiesParityTest}.
 */
class ReportPropertySelectionTest {

    @TempDir
    Path tmp;

    @Test
    void theFileIsTheLegacyOneUnlessThePropertyReplacesIt() {
        String previous = System.getProperty(ReportPropertySelection.FILE_PROP);
        try {
            System.setProperty(ReportPropertySelection.FILE_PROP, "  target/x/reportProps.dat ");
            assertEquals(new File("target/x/reportProps.dat"), ReportPropertySelection.file());
            System.clearProperty(ReportPropertySelection.FILE_PROP);
            assertEquals(new File(System.getProperty("user.home"), ".iped/reportProps.dat"),
                    ReportPropertySelection.file(), "without the property, the file of HTMLReportTask");
            System.setProperty(ReportPropertySelection.FILE_PROP, " ");
            assertEquals(new File(System.getProperty("user.home"), ".iped/reportProps.dat"),
                    ReportPropertySelection.file(), "a blank property is no property");
        } finally {
            if (previous != null) {
                System.setProperty(ReportPropertySelection.FILE_PROP, previous);
            } else {
                System.clearProperty(ReportPropertySelection.FILE_PROP);
            }
        }
    }

    @Test
    void withoutAChoiceTheDialogStartsWithTheBasicPropertiesOfTheReport() throws Exception {
        assertEquals(List.of(BasicProps.NAME, BasicProps.PATH, BasicProps.TYPE, BasicProps.LENGTH, BasicProps.CREATED,
                BasicProps.MODIFIED, BasicProps.ACCESSED, BasicProps.DELETED, BasicProps.CARVED, BasicProps.HASH,
                IndexItem.ID_IN_SOURCE), ReportPropertySelection.BASIC);
        assertEquals(Set.of(IndexItem.ID_IN_SOURCE, BasicProps.PATH), ReportPropertySelection.REQUIRED);

        File none = tmp.resolve("none").resolve("reportProps.dat").toFile();
        assertEquals(new TreeSet<>(ReportPropertySelection.BASIC), ReportPropertySelection.initial(none));
        assertFalse(none.exists(), "reading writes nothing");

        // a file that cannot be read is no choice, as the legacy loadSavedFields
        File broken = tmp.resolve("broken.dat").toFile();
        Files.write(broken.toPath(), new byte[] { 1, 2, 3 });
        assertEquals(new TreeSet<>(ReportPropertySelection.BASIC), ReportPropertySelection.initial(broken));
        assertTrue(broken.delete(), "the broken file was left open");
    }

    @Test
    void theChoiceIsTheLegacyFileBothWays() throws Exception {
        List<String> choice = List.of(BasicProps.PATH, IndexItem.ID_IN_SOURCE, BasicProps.NAME, "contentType");
        File file = tmp.resolve("home").resolve(".iped").resolve("reportProps.dat").toFile();
        ReportPropertySelection.save(file, choice);
        assertTrue(file.isFile(), "the folder of the file is created");

        // the legacy reads it with Util.readObject and casts it to a set
        Object legacy = Util.readObject(file.getAbsolutePath());
        assertEquals(TreeSet.class, legacy.getClass());
        assertEquals(new TreeSet<>(choice), legacy);

        // the RCP reads what the legacy writes, the same bytes
        File written = tmp.resolve("legacy.dat").toFile();
        Util.writeObject(new TreeSet<>(choice), written.getAbsolutePath());
        assertArrayEquals(Files.readAllBytes(written.toPath()), Files.readAllBytes(file.toPath()));
        assertEquals(new TreeSet<>(choice), ReportPropertySelection.load(written));
        assertEquals(new TreeSet<>(choice), ReportPropertySelection.initial(written));
    }

    @Test
    void anEmptyChoiceWritesNothing() throws Exception {
        File file = tmp.resolve("empty").resolve("reportProps.dat").toFile();
        ReportPropertySelection.save(file, new ArrayList<>());
        assertFalse(file.exists());
        assertFalse(file.getParentFile().exists(), "nor its folder");
    }
}
