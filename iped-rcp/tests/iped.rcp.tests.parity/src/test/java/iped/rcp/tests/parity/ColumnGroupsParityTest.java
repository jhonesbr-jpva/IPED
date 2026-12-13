package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.rcp.core.metadata.FieldGroups;

/**
 * Column groups of the RCP against those of the Swing UI on the reference
 * case (task T097, parity inventory TB-07, FR-007). The oracle is the legacy
 * class itself: {@link LegacyColumnGroupsDump} runs the
 * {@code ColumnsManager.updateDinamicFields()} of the Swing UI over the case in
 * a plain child JVM, next to the RCP {@link FieldGroups}, from the same JVM
 * state (extra attribute names, collator, locale).
 *
 * <p>
 * Compared: the group names and their order, the members of each group in
 * the legacy order (the legacy score and bookmark headers stand for the RCP
 * pseudo-fields), the order the dialogs list them, and the YARA group against
 * the {@code yara:*} fields of the case. Needs {@code -Dcase.dir} and a
 * display (the legacy {@code App} singleton is a {@code JFrame}, never shown).
 */
class ColumnGroupsParityTest {

    private static final long CHILD_TIMEOUT_MINUTES = 10;

    private static Dump dump;

    @BeforeAll
    static void groupTheCaseColumnsInBothUis() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the column groups parity test");
        List<String> lines = runChild(caseDir);
        assumeFalse(lines.contains("HEADLESS"), "no display: the legacy ColumnsManager needs the App JFrame");
        dump = Dump.parse(lines);
        // evidence in the surefire report (the test output is kept there)
        System.out.println(dump.summary());
    }

    @Test
    void sameGroupsInTheSameOrder() {
        assertEquals(FieldGroups.GROUP_KEYS.size(), dump.legacyGroupNames.size(), "legacy group count");
        assertEquals(FieldGroups.GROUP_KEYS, dump.rcpGroupKeys, "RCP group keys");
        assertEquals(dump.legacyGroupNames, dump.rcpGroupLabels,
                "the RCP groups must be the legacy ones, with the same names and in the same order");
    }

    @Test
    void sameMembersInTheLegacyOrder() {
        for (int i = 0; i < dump.legacyGroupNames.size(); i++) {
            assertEquals(dump.legacyFieldsAsRcp(i), dump.rcpFields.get(i),
                    "members of the group '" + dump.legacyGroupNames.get(i) + "', in the legacy order");
        }
        int all = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
        assertTrue(dump.rcpFields.get(all).contains(FieldGroups.BOOKMARK),
                "the All group lists the bookmark column (upstream #2958/#2960)");
    }

    @Test
    void sameOrderInTheDialogs() {
        for (int i = 0; i < dump.legacyGroupNames.size(); i++) {
            assertEquals(dump.legacyDisplay.get(i), dump.rcpDisplay.get(i),
                    "labels of the group '" + dump.legacyGroupNames.get(i) + "', in the order the dialogs list them");
        }
    }

    @Test
    void theYaraGroupListsTheYaraFieldsOfTheCase() {
        assumeFalse(dump.caseYara.isEmpty(), "the case has no yara:* field");
        int yara = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.YARA_GROUP);
        assertEquals(dump.caseYara, new TreeSet<>(dump.rcpFields.get(yara)), "RCP YARA group");
        assertEquals(dump.caseYara, new TreeSet<>(dump.legacyFields.get(yara)), "legacy YARA group");
    }

    /** Parsed output of {@link LegacyColumnGroupsDump}. */
    private static final class Dump {

        final List<String> legacyGroupNames = new ArrayList<>();
        final Map<Integer, List<String>> legacyFields = new TreeMap<>();
        final Map<Integer, List<String>> legacyDisplay = new TreeMap<>();
        final List<String> rcpGroupKeys = new ArrayList<>();
        final List<String> rcpGroupLabels = new ArrayList<>();
        final Map<Integer, List<String>> rcpFields = new TreeMap<>();
        final Map<Integer, List<String>> rcpDisplay = new TreeMap<>();
        final TreeSet<String> caseYara = new TreeSet<>();
        String locale;
        String scoreHeader;
        String bookmarkHeader;

        static Dump parse(List<String> lines) {
            assertTrue(lines.contains("DUMP_OK"), "the child JVM did not finish the dump: " + lines);
            Dump dump = new Dump();
            for (String line : lines) {
                // the last value is kept whole: a field name may hold '|'
                String tag = line.indexOf('|') < 0 ? line : line.substring(0, line.indexOf('|'));
                switch (tag) {
                    case "LOCALE" -> dump.locale = line.split("\\|", 2)[1];
                    case "PSEUDO" -> {
                        String[] parts = line.split("\\|", 3);
                        if ("score".equals(parts[1])) {
                            dump.scoreHeader = parts[2];
                        } else {
                            dump.bookmarkHeader = parts[2];
                        }
                    }
                    case "LEGACY_GROUP" -> dump.legacyGroupNames.add(line.split("\\|", 3)[2]);
                    case "LEGACY_FIELD" -> add(dump.legacyFields, line);
                    case "LEGACY_DISPLAY" -> add(dump.legacyDisplay, line);
                    case "RCP_GROUP" -> {
                        String[] parts = line.split("\\|", 4);
                        dump.rcpGroupKeys.add(parts[2]);
                        dump.rcpGroupLabels.add(parts[3]);
                    }
                    case "RCP_FIELD" -> add(dump.rcpFields, line);
                    case "RCP_DISPLAY" -> add(dump.rcpDisplay, line);
                    case "CASE_YARA" -> dump.caseYara.add(line.split("\\|", 2)[1]);
                    default -> {
                        // engine log lines of the child
                    }
                }
            }
            for (int i = 0; i < dump.legacyGroupNames.size(); i++) {
                // empty groups print no field line
                dump.legacyFields.putIfAbsent(i, Collections.emptyList());
                dump.legacyDisplay.putIfAbsent(i, Collections.emptyList());
                dump.rcpFields.putIfAbsent(i, Collections.emptyList());
                dump.rcpDisplay.putIfAbsent(i, Collections.emptyList());
            }
            return dump;
        }

        /** Adds the value of a {@code TAG|group|value} record. */
        private static void add(Map<Integer, List<String>> groups, String line) {
            String[] parts = line.split("\\|", 3);
            groups.computeIfAbsent(Integer.parseInt(parts[1]), key -> new ArrayList<>()).add(parts[2]);
        }

        /** One line with the group sizes of both UIs, for the test report. */
        String summary() {
            int legacyEntries = 0;
            int rcpEntries = 0;
            StringBuilder sizes = new StringBuilder();
            for (int i = 0; i < legacyGroupNames.size(); i++) {
                legacyEntries += legacyFields.get(i).size();
                rcpEntries += rcpFields.get(i).size();
                sizes.append(i == 0 ? "" : ", ").append(legacyGroupNames.get(i)).append('=')
                        .append(legacyFields.get(i).size());
            }
            return "T097 column groups (locale " + locale + "): " + legacyGroupNames.size() + " legacy groups, "
                    + legacyEntries + " legacy entries, " + rcpEntries + " RCP entries, " + caseYara.size()
                    + " yara:* fields in the case; legacy sizes: " + sizes;
        }

        /** Legacy members of a group, with the column headers as RCP pseudo-fields. */
        List<String> legacyFieldsAsRcp(int group) {
            List<String> fields = new ArrayList<>();
            for (String field : legacyFields.get(group)) {
                if (field.equals(scoreHeader)) {
                    fields.add(FieldGroups.SCORE);
                } else if (field.equals(bookmarkHeader)) {
                    fields.add(FieldGroups.BOOKMARK);
                } else {
                    fields.add(field);
                }
            }
            return fields;
        }
    }

    /**
     * Launches {@link LegacyColumnGroupsDump} in a plain JVM with this JVM's
     * classpath and returns its output lines.
     */
    private static List<String> runChild(String... args) throws Exception {
        String javaBin = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java").toString();
        List<String> cmd = new ArrayList<>(List.of(javaBin, "-Xmx2g",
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
                LegacyColumnGroupsDump.class.getName()));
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
        }, "T097 child output");
        reader.setDaemon(true);
        reader.start();
        if (!process.waitFor(CHILD_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            throw new AssertionError("child JVM did not end in " + CHILD_TIMEOUT_MINUTES + " min: " + lines);
        }
        reader.join(TimeUnit.SECONDS.toMillis(30));
        int exit = process.exitValue();
        assertEquals(0, exit, "child JVM failed (exit " + exit + "): " + String.join("\n", lines));
        return new ArrayList<>(lines);
    }
}
