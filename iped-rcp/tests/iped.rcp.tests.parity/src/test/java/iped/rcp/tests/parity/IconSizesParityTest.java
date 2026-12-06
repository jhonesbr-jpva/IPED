package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.views.common.IconSizes;

/**
 * Task T153 (inventory WS-09): the icon sizes of "Icon size" live in the file
 * of the legacy UI, {@code ~/.iped/UiIconSize.txt}, and the two UIs read and
 * write it alike: a file the Swing UI writes ({@code UiIconSize.saveUserSetting})
 * reads as the same sizes in the RCP ({@link IconSizes#read}), a file the RCP
 * writes ({@link IconSizes#write}) has the lines of the legacy writer and reads
 * as the same sizes in the Swing UI, and incomplete, low, invalid and missing
 * files read as the legacy reader ({@code loadUserSetting}) reads them. The
 * only difference is that the legacy reader writes a missing or incomplete
 * file, the RCP only a changed size. The legacy class runs in child JVMs
 * ({@link LegacyUiIconSize}) whose {@code user.home} is a folder of the test:
 * no test reads or writes the file of the user. No case is needed.
 */
class IconSizesParityTest {

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(3);

    /** File contents read by both readers, by scenario name. */
    private static Map<String, String> scenarios() {
        Map<String, String> scenarios = new LinkedHashMap<>();
        scenarios.put("a-complete", "# Size of icons used for categories\nCatIconSize = 16\n\n"
                + "# Size of icons used in the gallery\nGalleryIconSize = 32\n\n"
                + "# Size of icons used in tables and other UI elements\nTableIconSize = 26\n\n"
                + "LastSaved = Sun Dec 06 10:00:00 BRT 2026\n");
        scenarios.put("b-no-last-saved-low", "CatIconSize = 16\nGalleryIconSize = 18\nTableIconSize = 16\n");
        scenarios.put("c-no-last-saved-high", "CatIconSize = 30\nGalleryIconSize = 32\nTableIconSize = 28\n");
        scenarios.put("d-one-size", "TableIconSize = 30\nLastSaved = x\n");
        scenarios.put("e-invalid", "CatIconSize = 22\nGalleryIconSize = big\nTableIconSize = 30\nLastSaved = x\n");
        scenarios.put("f-spaces", "  CatIconSize=24  \nGalleryIconSize:   20\nTableIconSize = 22   \nLastSaved = x\n");
        scenarios.put("g-empty", "");
        scenarios.put(LegacyUiIconSize.MISSING, null);
        return scenarios;
    }

    @Test
    void incompleteLowInvalidAndMissingFilesReadAsTheLegacyReader(@TempDir Path temp) throws Exception {
        Path scenarioDir = Files.createDirectories(temp.resolve("scenarios"));
        Map<String, int[]> rcp = new LinkedHashMap<>();
        for (Map.Entry<String, String> scenario : scenarios().entrySet()) {
            Path file = scenarioDir.resolve(scenario.getKey());
            if (scenario.getValue() == null) {
                // the marker of the scenario without a file
                Files.writeString(file, "", StandardCharsets.UTF_8);
                rcp.put(scenario.getKey(), IconSizes.read(temp.resolve("none").resolve("UiIconSize.txt")));
            } else {
                Files.writeString(file, scenario.getValue(), StandardCharsets.UTF_8);
                rcp.put(scenario.getKey(), IconSizes.read(file));
            }
        }
        List<String> lines = ChildJvm.run(LegacyUiIconSize.class, CHILD_TIMEOUT, "load",
                Files.createDirectories(temp.resolve("home")).toString(), scenarioDir.toString());
        List<String> compared = new ArrayList<>();
        for (String line : lines) {
            if (!line.startsWith("SIZES|")) {
                continue;
            }
            String[] parts = line.split("\\|");
            int[] expected = rcp.get(parts[1]);
            assertEquals(parts[2], LegacyUiIconSize.join(expected), "the sizes of the scenario " + parts[1]);
            compared.add(parts[1] + (Boolean.parseBoolean(parts[3]) ? " (rewritten by the legacy reader)" : ""));
        }
        assertEquals(rcp.size(), compared.size(), "scenarios compared: " + compared + "\n" + String.join("\n", lines));
        assertArrayEquals(new int[] { 20, 24, 18 }, rcp.get(LegacyUiIconSize.MISSING), "the defaults");
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T153 icon size files read alike: " + compared);
    }

    @Test
    void aFileOfTheSwingUiReadsTheSameInTheRcp(@TempDir Path home) throws Exception {
        List<String> output = ChildJvm.run(LegacyUiIconSize.class, CHILD_TIMEOUT, "save", home.toString(),
                "16,30,22");
        assertTrue(output.contains("SAVE_OK"), String.join("\n", output));
        Path file = home.resolve(".iped").resolve("UiIconSize.txt");
        assertArrayEquals(new int[] { 16, 30, 22 }, IconSizes.read(file));
    }

    @Test
    void aFileOfTheRcpHasTheLegacyLinesAndReadsTheSameInTheSwingUi(@TempDir Path temp) throws Exception {
        int[] sizes = { 26, 18, 32 };
        Path rcpHome = temp.resolve("rcp");
        Path rcpFile = rcpHome.resolve(".iped").resolve("UiIconSize.txt");
        IconSizes.write(rcpFile, sizes);

        // the legacy writer, for the lines
        Path legacyHome = Files.createDirectories(temp.resolve("legacy"));
        List<String> output = ChildJvm.run(LegacyUiIconSize.class, CHILD_TIMEOUT, "save", legacyHome.toString(),
                "26,18,32");
        assertTrue(output.contains("SAVE_OK"), String.join("\n", output));
        List<String> rcpLines = Files.readAllLines(rcpFile, StandardCharsets.UTF_8);
        List<String> legacyLines = Files.readAllLines(legacyHome.resolve(".iped").resolve("UiIconSize.txt"),
                StandardCharsets.UTF_8);
        assertEquals(legacyLines.size(), rcpLines.size(), "lines of the file: " + rcpLines);
        // every line but the time of the save
        assertEquals(legacyLines.subList(0, legacyLines.size() - 1), rcpLines.subList(0, rcpLines.size() - 1));
        assertTrue(rcpLines.get(rcpLines.size() - 1).startsWith("LastSaved = "), rcpLines.toString());
        assertFalse(rcpLines.get(rcpLines.size() - 1).equals("LastSaved = "), rcpLines.toString());

        // the legacy reader, for the sizes (it keeps a complete file as it is)
        Path scenarioDir = Files.createDirectories(temp.resolve("scenarios"));
        Files.copy(rcpFile, scenarioDir.resolve("rcp"));
        List<String> lines = ChildJvm.run(LegacyUiIconSize.class, CHILD_TIMEOUT, "load",
                Files.createDirectories(temp.resolve("reader")).toString(), scenarioDir.toString());
        assertTrue(lines.contains("SIZES|rcp|26,18,32|false"), String.join("\n", lines));
    }
}
