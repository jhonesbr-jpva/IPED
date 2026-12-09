package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.core.export.ReportPropertySelection;

/**
 * Task T190 (parity inventory EX-03, FR-015): the RCP report wizard keeps the
 * properties of the HTML report in the file of the legacy report dialog, the
 * file the report generation reads ({@code HTMLReportTask.SELECTED_PROPERTIES_FILE},
 * {@code ~/.iped/reportProps.dat}), in the legacy format, so:
 * <ul>
 * <li>the file of the RCP is the file of the engine, and the basic properties
 * the RCP starts with are the ones of the engine, in its order;</li>
 * <li>a choice the RCP saves is what the report generation reads
 * ({@code HTMLReportTask.loadReportSelectedProps}) and what the legacy dialog
 * reads ({@code ColumnsSelectUI.loadSavedFields});</li>
 * <li>a choice the legacy dialog saves (a {@link TreeSet} through
 * {@code Util.writeObject}) is what the RCP dialog opens with, byte for byte
 * the file the RCP writes for the same choice;</li>
 * <li>without a file, the report generation reads the basic properties and
 * both dialogs start with them.</li>
 * </ul>
 * The legacy code runs in child JVMs ({@link LegacyReportProps}) whose
 * {@code user.home} is a folder of the test: no test reads or writes the
 * {@code ~/.iped} of the user. The class initializer of {@code HTMLReportTask}
 * needs an engine configuration: the one of {@code -Dcase.dir} (its
 * {@code iped} folder), else the one of {@code -Diped.install.dir}; without
 * either the test is skipped. The report generated with a choice, against the
 * one of the engine, is {@code ExportParityTest} (EX-03).
 */
class ReportPropertiesParityTest {

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(3);

    /** A choice other than the basic one: two basic properties less, two others more. */
    static final List<String> CHOICE = List.of(BasicProps.NAME, BasicProps.PATH, BasicProps.TYPE, BasicProps.LENGTH,
            BasicProps.CREATED, BasicProps.MODIFIED, BasicProps.DELETED, BasicProps.CARVED, IndexItem.ID_IN_SOURCE,
            BasicProps.CONTENTTYPE, IndexItem.EXT);

    @Test
    void theFileAndTheBasicPropertiesAreTheOnesOfTheEngine(@TempDir Path tmp) throws Exception {
        Path home = Files.createDirectories(tmp.resolve("home"));
        Map<String, String> read = legacy("read", home, null);
        Path file = home.resolve(".iped").resolve("reportProps.dat");
        assertEquals(file.toString(), read.get("FILE"), "the file the engine reads");
        assertEquals(read.get("FILE"), read.get("RCP_FILE"), "the file of the RCP in the same JVM");
        assertEquals(ReportPropertySelection.BASIC, Arrays.asList(read.get("BASIC").split(",")),
                "the basic properties of the report, in the order of the engine");
        assertTrue(ReportPropertySelection.BASIC.containsAll(ReportPropertySelection.REQUIRED),
                "the required properties are basic ones");

        // without a file: the report reads the basic properties, the legacy dialog
        // reads none and starts with the basic ones, as the RCP dialog does
        assertEquals(new TreeSet<>(ReportPropertySelection.BASIC), names(read.get("REPORT")),
                "the report generation without a file");
        assertTrue(names(read.get("DIALOG")).isEmpty(), "the legacy dialog reads no choice without a file");
        assertEquals(new TreeSet<>(ReportPropertySelection.BASIC),
                ReportPropertySelection.initial(file.toFile()), "the RCP dialog starts with the basic properties");
        assertFalse(Files.exists(file), "reading writes no file");
    }

    @Test
    void aChoiceTheRcpSavesIsReadByTheReportAndTheLegacyDialog(@TempDir Path tmp) throws Exception {
        Path home = Files.createDirectories(tmp.resolve("home"));
        Path file = home.resolve(".iped").resolve("reportProps.dat");
        ReportPropertySelection.save(file.toFile(), CHOICE);
        assertTrue(Files.isRegularFile(file), "the RCP saves the choice, its folder created");

        Map<String, String> read = legacy("read", home, null);
        assertEquals(new TreeSet<>(CHOICE), names(read.get("REPORT")), "what the report generation reads");
        assertEquals(new TreeSet<>(CHOICE), names(read.get("DIALOG")), "what the legacy dialog reads");
    }

    @Test
    void aChoiceTheLegacyDialogSavesIsTheChoiceOfTheRcpDialog(@TempDir Path tmp) throws Exception {
        Path home = Files.createDirectories(tmp.resolve("home"));
        // the legacy writer does not create the folder of the user (the engine does)
        Files.createDirectories(home.resolve(".iped"));
        Path file = home.resolve(".iped").resolve("reportProps.dat");
        Map<String, String> written = legacy("write", home, String.join(",", CHOICE));
        assertEquals(file.toString(), written.get("WRITTEN"), "the legacy dialog saves the file of the report");

        assertEquals(new TreeSet<>(CHOICE), ReportPropertySelection.load(file.toFile()), "what the RCP reads");
        assertEquals(new TreeSet<>(CHOICE), ReportPropertySelection.initial(file.toFile()),
                "the choice the RCP dialog opens with");

        // the same bytes as the file the RCP writes for the same choice
        Path rcp = tmp.resolve("rcp").resolve("reportProps.dat");
        ReportPropertySelection.save(rcp.toFile(), new ArrayList<>(CHOICE));
        assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(rcp), "the file of the two UIs");
        // and the file is closed after the RCP read it (Windows keeps an open file)
        Files.delete(file);
    }

    /** Runs the legacy code in a child JVM and returns its lines {@code KEY|value} as a map. */
    private static Map<String, String> legacy(String mode, Path home, String names) throws Exception {
        List<String> args = new ArrayList<>(List.of(mode, home.toString(), configFolder().toString()));
        if (names != null) {
            args.add(names);
        }
        List<String> lines = ChildJvm.run(LegacyReportProps.class, CHILD_TIMEOUT, args.toArray(new String[0]));
        assertTrue(lines.contains(LegacyReportProps.DONE), () -> "the legacy child did not end:\n" + lines);
        Map<String, String> values = new HashMap<>();
        for (String line : lines) {
            int bar = line.indexOf('|');
            if (bar > 0 && line.substring(0, bar).matches("[A-Z_]+")) {
                values.put(line.substring(0, bar), line.substring(bar + 1));
            }
        }
        return values;
    }

    /**
     * The engine configuration the child loads: the {@code iped} folder of
     * {@code -Dcase.dir}, else {@code -Diped.install.dir}.
     */
    private static Path configFolder() {
        String caseDir = System.getProperty("case.dir");
        if (caseDir != null && !caseDir.isBlank()) {
            Path folder = Path.of(caseDir.trim(), "iped");
            assumeTrue(Files.isDirectory(folder), "no iped folder in -Dcase.dir " + caseDir);
            return folder;
        }
        String install = System.getProperty("iped.install.dir");
        assumeTrue(install != null && !install.isBlank(),
                "neither -Dcase.dir nor -Diped.install.dir set: no engine configuration for HTMLReportTask");
        return Path.of(install.trim());
    }

    private static TreeSet<String> names(String joined) {
        TreeSet<String> names = new TreeSet<>();
        if (joined != null && !joined.isEmpty()) {
            names.addAll(Set.of(joined.split(",")));
        }
        return names;
    }
}
