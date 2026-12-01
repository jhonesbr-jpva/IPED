package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.app.settings.UiScaleSettings;
import iped.rcp.app.settings.UiScaleSettings.Reading;

/**
 * T124 (inventory WS-04, FR-019/FR-031): the analysis UI reads and writes the
 * user's UI scale setting, {@code ~/.iped/UiScale.txt}, through its own
 * {@link UiScaleSettings} instead of the legacy Swing
 * {@code iped.app.ui.utils.UiScale}, and both keep one file in one format.
 *
 * <p>
 * The round trips run against the legacy class itself, loaded in a class
 * loader of its own whose {@code user.home} is a temporary folder (the legacy
 * class fixes its file when it initializes): the real home folder is never
 * read nor written. The legacy reader also sets {@code sun.java2d.uiScale},
 * which each call restores.
 */
class UiScaleSettingsTest {

    private static final String LEGACY_CLASS = "iped.app.ui.utils.UiScale";
    private static final String LEGACY_PROPERTIES_CLASS = "iped.utils.UTF8Properties";
    private static final String JAVA2D_SCALE_PROP = "sun.java2d.uiScale";

    private static Path settingsFile(Path home) {
        return home.resolve(".iped").resolve(UiScaleSettings.FILE_NAME);
    }

    @Test
    void theNewReaderReadsWhatTheLegacyWriterWrote(@TempDir Path tmp) throws Exception {
        Path home = tmp.resolve("home");
        Path file = settingsFile(home);
        try (LegacyUiScale legacy = new LegacyUiScale(home)) {
            for (String value : List.of("auto", "AUTO", "1.5", "2", "0.75", "1.23456", " 1.25 ", "3.0")) {
                legacy.save(value);
                Reading reading = UiScaleSettings.read(file);
                assertNull(reading.problem(), () -> "problem reading '" + value + "': " + reading.problem());
                assertEquals(legacy.load(), reading.value(), "value of the file the legacy writer wrote: " + value);
            }
        }
    }

    @Test
    void theNewWriterWritesTheLegacyFormatByteForByte(@TempDir Path tmp) throws Exception {
        Path legacyFile = settingsFile(tmp.resolve("legacy-home"));
        Path newFile = settingsFile(tmp.resolve("new-home"));
        try (LegacyUiScale legacy = new LegacyUiScale(tmp.resolve("legacy-home"))) {
            for (String value : List.of(UiScaleSettings.AUTO, "1.5", "2", "0.8")) {
                legacy.save(value);
                UiScaleSettings.write(newFile, value);
                assertArrayEquals(Files.readAllBytes(legacyFile), Files.readAllBytes(newFile),
                        () -> "file of '" + value + "':\n" + text(newFile));
            }
            // and the legacy reader reads what the new writer wrote, replacing an existing file
            UiScaleSettings.write(legacyFile, "1.75");
            assertEquals("1.750", legacy.load());
            UiScaleSettings.write(legacyFile, UiScaleSettings.normalize(" Auto "));
            assertEquals(UiScaleSettings.AUTO, legacy.load());
            assertEquals(List.of(UiScaleSettings.FILE_NAME), fileNames(legacyFile.getParent()),
                    "the atomic replace leaves no temporary file");
        }
    }

    @Test
    void theReaderFollowsTheLegacyParsingRules(@TempDir Path tmp) throws Exception {
        Path home = tmp.resolve("home");
        Path file = settingsFile(home);
        Files.createDirectories(file.getParent());
        List<String> fixtures = List.of(
                // byte order mark, comment, no spaces around '='
                "\uFEFF# comment\nuiScale=1.75\n",
                // the last occurrence wins, other keys and escaped '=' are ignored
                "uiScale = 1.1\nother\\=key = 3\nuiScale = 2.5\n",
                // indentation and spaces around the value, CRLF line endings
                "   uiScale   =   1.2   \r\n",
                // a commented setting does not count; auto in another case
                "#uiScale = 3\nuiScale = Auto\n",
                // a line that starts with blanks before '#' is no comment for the legacy parser
                "  # uiScale = 3\nuiScale = 1.3\n",
                // no setting at all
                "# nothing here\n");
        try (LegacyUiScale legacy = new LegacyUiScale(home)) {
            for (String fixture : fixtures) {
                Files.write(file, fixture.getBytes(StandardCharsets.UTF_8));
                Reading reading = UiScaleSettings.read(file);
                assertNull(reading.problem(), () -> "problem reading " + fixture + ": " + reading.problem());
                assertEquals(legacy.load(), reading.value(), "value of " + fixture);
            }
        }
    }

    /**
     * A comment saved in another encoding (a byte that is not UTF-8) does not
     * hide the setting: the legacy reader replaces such bytes, and so does the
     * new one.
     */
    @Test
    void bytesThatAreNotUtf8DoNotHideTheSetting(@TempDir Path tmp) throws Exception {
        Path home = tmp.resolve("home");
        Path file = settingsFile(home);
        Files.createDirectories(file.getParent());
        Files.write(file, "# escala padrão\r\nuiScale = 1.5\r\n".getBytes(StandardCharsets.ISO_8859_1));
        try (LegacyUiScale legacy = new LegacyUiScale(home)) {
            Reading reading = UiScaleSettings.read(file);
            assertNull(reading.problem(), () -> String.valueOf(reading.problem()));
            assertEquals("1.500", reading.value());
            assertEquals(legacy.load(), reading.value());
        }
    }

    @Test
    void aMissingFileIsNativeScalingWithoutBeingCreated(@TempDir Path tmp) {
        Path file = settingsFile(tmp.resolve("home"));
        Reading reading = UiScaleSettings.read(file);
        assertEquals(UiScaleSettings.AUTO, reading.value());
        assertTrue(reading.isAuto());
        assertNull(reading.problem(), "a missing file is no problem");
        assertFalse(Files.exists(file.getParent()), "reading must not create the file nor its folder");
    }

    /**
     * The SWT autoscale of the setting, as the EarlyStartup activator has
     * always mapped it: the percentage of a fixed factor, rounded, and nothing
     * for native scaling.
     */
    @Test
    void theSwtAutoScaleIsThePercentageOfAFixedFactor(@TempDir Path tmp) throws IOException {
        Path file = settingsFile(tmp.resolve("home"));
        String[][] cases = { { UiScaleSettings.AUTO, null }, { "1.5", "150" }, { "1.25", "125" }, { "2", "200" },
                { "0.75", "75" }, { "1.23456", "123" } };
        for (String[] c : cases) {
            UiScaleSettings.write(file, c[0]);
            Optional<String> expected = Optional.ofNullable(c[1]);
            assertEquals(expected, UiScaleSettings.read(file).swtAutoScale(), "swt.autoScale of " + c[0]);
        }
    }

    @Test
    void theDialogAcceptsAutoAndPositiveFactorsOnly() {
        for (String valid : List.of("auto", "AUTO", " Auto ", "1.5", "2", "0.5", " 1.25 ")) {
            assertTrue(UiScaleSettings.isValid(valid), valid);
        }
        for (String invalid : Arrays.asList("0", "-1", "abc", "1,5", "NaN", "Infinity", "", " ", null)) {
            assertFalse(UiScaleSettings.isValid(invalid), String.valueOf(invalid));
        }
        assertEquals(UiScaleSettings.AUTO, UiScaleSettings.normalize(" AUTO "));
        assertEquals("1.5", UiScaleSettings.normalize(" 1.5 "));
    }

    private static List<String> fileNames(Path folder) throws IOException {
        try (var files = Files.list(folder)) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }

    private static String text(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return e.toString();
        }
    }

    /**
     * The legacy {@code UiScale}, initialized against {@code home}: its file is
     * {@code <home>/.iped/UiScale.txt}. It lives in its own class loader (the
     * iped-app classes jar and the iped-utils jar over the JDK), so the
     * {@code user.home} it saw at initialization holds for its whole life.
     */
    private static final class LegacyUiScale implements AutoCloseable {

        private final URLClassLoader loader;
        private final Class<?> type;

        LegacyUiScale(Path home) throws ReflectiveOperationException {
            loader = new URLClassLoader(new URL[] { codeSource(LEGACY_CLASS), codeSource(LEGACY_PROPERTIES_CLASS) },
                    ClassLoader.getPlatformClassLoader());
            String previousHome = System.getProperty("user.home");
            System.setProperty("user.home", home.toString());
            try {
                type = Class.forName(LEGACY_CLASS, true, loader);
            } finally {
                System.setProperty("user.home", previousHome);
            }
        }

        /** {@code UiScale.loadUserSetting()}: {@code auto} or the factor as {@code 0.000}. */
        String load() throws ReflectiveOperationException {
            String previous = System.getProperty(JAVA2D_SCALE_PROP);
            try {
                return (String) type.getMethod("loadUserSetting").invoke(null);
            } finally {
                if (previous == null) {
                    System.clearProperty(JAVA2D_SCALE_PROP);
                } else {
                    System.setProperty(JAVA2D_SCALE_PROP, previous);
                }
            }
        }

        /** {@code UiScale.saveUserSetting(value)}. */
        void save(String value) throws ReflectiveOperationException {
            type.getMethod("saveUserSetting", String.class).invoke(null, value);
        }

        @Override
        public void close() throws IOException {
            loader.close();
        }

        private static URL codeSource(String className) throws ReflectiveOperationException {
            Class<?> type = Class.forName(className, false, UiScaleSettingsTest.class.getClassLoader());
            return type.getProtectionDomain().getCodeSource().getLocation();
        }
    }
}
