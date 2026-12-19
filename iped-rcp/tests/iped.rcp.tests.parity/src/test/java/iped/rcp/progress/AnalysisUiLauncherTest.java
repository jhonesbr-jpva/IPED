package iped.rcp.progress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.config.LocalConfig;
import iped.engine.config.LocalConfig.RunTempFolder;

/**
 * T240 (inventory CI-14 and PG-09): the launcher that the "open analysis"
 * button of the progress window starts ({@link AnalysisUiLauncher}). Outside
 * Windows a candidate without the executable bit is skipped with a warning and
 * the next one is tried: in a case processed on Linux before T240 the copy of
 * {@code ui/} had no executable bit, the button took it because it is a file,
 * and starting it failed with "error: 13 (Permission denied)"; now the
 * {@code ui/} of the installation opens the case. On Windows, and for
 * launchers that can run, the order of T040 holds: the override, the case, the
 * installation. The legs with permissions need a POSIX file system and are
 * skipped elsewhere; the others take the rule of each system as a parameter.
 *
 * <p>
 * T229 (inventory CI-12): the launch gives the JVM of the UI the run folder it
 * creates by {@code LocalConfig} from the {@code LocalConfig.txt} of the case,
 * after {@code --launcher.appendVmargs -vmargs}, as {@code -Djava.io.tmpdir},
 * {@code -Djava.io.basetmpdir} and {@code -Diped.runTempDir}; without a
 * {@code LocalConfig.txt}, the command of before; and a launch that fails
 * deletes the folder again. A JVM started with these options is
 * {@code UiRunTempFolderTest}.
 */
class AnalysisUiLauncherTest {

    private static final Pattern RUN_FOLDER_NAME = Pattern.compile("iped-temp-?\\d+");

    private static final String NOT_EXECUTABLE = " is not executable; trying the next location";

    @TempDir
    Path folder;

    @Test
    void aLauncherWithoutTheExecutableBitIsSkippedOutsideWindows() throws IOException {
        assumeTrue(posix(), "no POSIX permissions on " + folder);
        File caseRoot = folder.resolve("case").toFile();
        File install = folder.resolve("release").toFile();
        File override = folder.resolve("product").toFile();
        File caseLauncher = launcher(new File(caseRoot, "iped/ui"), "iped-ui", "rw-r--r--");
        File installLauncher = launcher(new File(install, "ui"), "iped-ui", "rwxr-xr-x");

        // a case processed before T240: the ui/ of the installation
        try (WarnCapture warnings = new WarnCapture()) {
            assertEquals(installLauncher, AnalysisUiLauncher.resolveLauncher(caseRoot, null, install.getPath(), false));
            assertEquals(List.of("WARN Analysis UI launcher " + caseLauncher + NOT_EXECUTABLE), warnings.messages());
        }

        // a case processed with T240: its own launcher, as before
        mode(caseLauncher, "rwxr-xr-x");
        try (WarnCapture warnings = new WarnCapture()) {
            assertEquals(caseLauncher, AnalysisUiLauncher.resolveLauncher(caseRoot, null, install.getPath(), false));
            assertEquals(List.of(), warnings.messages());
        }

        // the override is skipped the same way
        File overrideLauncher = launcher(override, "iped-ui", "rw-r--r--");
        try (WarnCapture warnings = new WarnCapture()) {
            assertEquals(caseLauncher,
                    AnalysisUiLauncher.resolveLauncher(caseRoot, override.getPath(), install.getPath(), false));
            assertEquals(List.of("WARN Analysis UI launcher " + overrideLauncher + NOT_EXECUTABLE),
                    warnings.messages());
        }

        // no launcher that can run: none, and the button says the product was not found
        mode(caseLauncher, "rw-r--r--");
        mode(installLauncher, "rw-r--r--");
        try (WarnCapture warnings = new WarnCapture()) {
            assertNull(AnalysisUiLauncher.resolveLauncher(caseRoot, override.getPath(), install.getPath(), false));
            List<String> messages = warnings.messages();
            assertEquals(List.of("WARN Analysis UI launcher " + overrideLauncher + NOT_EXECUTABLE,
                    "WARN Analysis UI launcher " + caseLauncher + NOT_EXECUTABLE,
                    "WARN Analysis UI launcher " + installLauncher + NOT_EXECUTABLE), messages.subList(0, 3));
            assertEquals(4, messages.size(), messages.toString());
            assertTrue(messages.get(3).startsWith("WARN Analysis UI product not found; tried: "), messages.get(3));
        }
    }

    @Test
    void onWindowsTheFirstLauncherFoundIsTakenAsBefore() throws IOException {
        File caseRoot = folder.resolve("case").toFile();
        File install = folder.resolve("release").toFile();
        // on a POSIX file system without the executable bit, which iped-ui.exe does not need
        File caseLauncher = launcher(new File(caseRoot, "iped/ui"), "iped-ui.exe", "rw-r--r--");
        launcher(new File(install, "ui"), "iped-ui.exe", "rwxr-xr-x");
        // the launcher of the other systems is not taken
        launcher(new File(caseRoot, "iped/ui"), "iped-ui", "rwxr-xr-x");

        try (WarnCapture warnings = new WarnCapture()) {
            assertEquals(caseLauncher, AnalysisUiLauncher.resolveLauncher(caseRoot, null, install.getPath(), true));
            assertEquals(List.of(), warnings.messages());
        }
    }

    @Test
    void theOverrideComesFirstThenTheCaseThenTheInstallation() throws IOException {
        for (boolean windows : new boolean[] { true, false }) {
            Path base = folder.resolve(windows ? "windows" : "others");
            String name = windows ? "iped-ui.exe" : "iped-ui";
            File caseRoot = base.resolve("case").toFile();
            File install = base.resolve("release").toFile();
            File override = base.resolve("product").toFile();
            File installLauncher = launcher(new File(install, "ui"), name, "rwxr-xr-x");
            assertEquals(installLauncher,
                    AnalysisUiLauncher.resolveLauncher(caseRoot, override.getPath(), install.getPath(), windows));
            File caseLauncher = launcher(new File(caseRoot, "iped/ui"), name, "rwxr-xr-x");
            assertEquals(caseLauncher,
                    AnalysisUiLauncher.resolveLauncher(caseRoot, override.getPath(), install.getPath(), windows));
            File overrideLauncher = launcher(override, name, "rwxr-xr-x");
            assertEquals(overrideLauncher,
                    AnalysisUiLauncher.resolveLauncher(caseRoot, override.getPath(), install.getPath(), windows));
            // a blank override and an unknown installation are no candidates
            assertEquals(caseLauncher, AnalysisUiLauncher.resolveLauncher(caseRoot, " ", null, windows));
            assertNull(AnalysisUiLauncher.resolveLauncher(null, null, null, windows));
        }
    }

    @Test
    void theUiGetsTheRunFolderOfTheCaseAfterAppendVmargs() throws IOException {
        File caseRoot = folder.resolve("case").toFile();
        File launcher = launcher(new File(caseRoot, "iped/ui"), "iped-ui.exe", "rwxr-xr-x");
        File base = Files.createDirectories(folder.resolve("system temp")).toFile();
        File indexTemp = folder.resolve("index temp").toFile();

        // without LocalConfig.txt: no folder, the command of before
        assertNull(AnalysisUiLauncher.createRunTempFolder(caseRoot, base));
        assertEquals(List.of(launcher.getAbsolutePath(), caseRoot.getAbsolutePath()),
                AnalysisUiLauncher.command(launcher, caseRoot, null, base));
        assertEquals(List.of(), runFolders(base));

        // under the indexTemp of the LocalConfig.txt of the case, the one the session of the UI reads
        localConfig(caseRoot, "indexTemp = " + indexTemp.getAbsolutePath() + "\r\nnumThreads = default\r\n");
        RunTempFolder runTemp = AnalysisUiLauncher.createRunTempFolder(caseRoot, base);
        assertNotNull(runTemp);
        assertTrue(runTemp.onIndexTemp());
        assertEquals(indexTemp.getAbsoluteFile(), runTemp.folder().getParentFile());
        assertTrue(RUN_FOLDER_NAME.matcher(runTemp.folder().getName()).matches(), runTemp.folder().getName());
        assertEquals(List.of(launcher.getAbsolutePath(), caseRoot.getAbsolutePath(), "--launcher.appendVmargs",
                "-vmargs", "-Djava.io.tmpdir=" + runTemp.folder().getAbsolutePath(),
                "-Djava.io.basetmpdir=" + base.getAbsolutePath(), "-Diped.runTempDir=indexTemp"),
                AnalysisUiLauncher.command(launcher, caseRoot, runTemp, base));
        assertEquals(LocalConfig.SYS_PROP_BASE_TMPDIR, "java.io.basetmpdir");
        assertEquals(LocalConfig.SYS_PROP_RUN_TEMP_DIR, "iped.runTempDir");

        // default: under the base folder
        localConfig(caseRoot, "indexTemp = default\n");
        runTemp = AnalysisUiLauncher.createRunTempFolder(caseRoot, base);
        assertFalse(runTemp.onIndexTemp());
        assertEquals(base.getAbsoluteFile(), runTemp.folder().getParentFile());
        assertEquals("-Diped.runTempDir=base", AnalysisUiLauncher.command(launcher, caseRoot, runTemp, base).get(6));
    }

    @Test
    void aLaunchThatFailsDeletesTheRunFolder() throws IOException {
        File caseRoot = folder.resolve("case").toFile();
        File indexTemp = folder.resolve("index temp").toFile();
        localConfig(caseRoot, "indexTemp = " + indexTemp.getAbsolutePath() + "\n");
        File missing = folder.resolve("no product").resolve("iped-ui.exe").toFile();

        assertThrows(IOException.class, () -> AnalysisUiLauncher.launch(missing, caseRoot));
        assertTrue(indexTemp.isDirectory(), "the folder was made under the indexTemp");
        assertEquals(List.of(), runFolders(indexTemp), "and deleted again");
    }

    private static void localConfig(File caseRoot, String body) throws IOException {
        File file = new File(caseRoot, "iped/" + LocalConfig.CONFIG_FILE);
        assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
        Files.writeString(file.toPath(), body, StandardCharsets.UTF_8);
    }

    private static List<String> runFolders(File dir) throws IOException {
        if (!dir.isDirectory()) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(dir.toPath())) {
            return children.map(path -> path.getFileName().toString())
                    .filter(name -> RUN_FOLDER_NAME.matcher(name).matches()).sorted().toList();
        }
    }

    /** A stand-in launcher {@code dir/name}, with {@code mode} on a POSIX file system. */
    private File launcher(File dir, String name, String mode) throws IOException {
        assertTrue(dir.isDirectory() || dir.mkdirs(), dir.toString());
        File launcher = new File(dir, name);
        Files.writeString(launcher.toPath(), "#!/bin/sh\n", StandardCharsets.UTF_8);
        if (posix()) {
            mode(launcher, mode);
        }
        return launcher;
    }

    private static void mode(File file, String mode) throws IOException {
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString(mode));
    }

    private boolean posix() throws IOException {
        return Files.getFileStore(folder).supportsFileAttributeView(PosixFileAttributeView.class);
    }

    /**
     * The events of the logger of {@link AnalysisUiLauncher} from INFO up, as
     * {@code LEVEL message}, while it is open; the logger stays out of the
     * console.
     */
    private static final class WarnCapture implements AutoCloseable {

        private static final String LOGGER = AnalysisUiLauncher.class.getName();

        private final List<String> messages = Collections.synchronizedList(new ArrayList<>());
        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final AbstractAppender appender;

        WarnCapture() {
            appender = new AbstractAppender("T240-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    messages.add(event.getLevel() + " " + event.getMessage().getFormattedMessage());
                }
            };
            appender.start();
            LoggerConfig logger = new LoggerConfig(LOGGER, Level.INFO, false);
            logger.addAppender(appender, Level.INFO, null);
            context.getConfiguration().addLogger(LOGGER, logger);
            context.updateLoggers();
        }

        List<String> messages() {
            synchronized (messages) {
                return List.copyOf(messages);
            }
        }

        @Override
        public void close() {
            context.getConfiguration().removeLogger(LOGGER);
            context.updateLoggers();
            appender.stop();
        }
    }
}
