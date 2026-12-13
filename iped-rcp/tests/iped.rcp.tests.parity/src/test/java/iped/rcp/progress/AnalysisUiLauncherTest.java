package iped.rcp.progress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
 */
class AnalysisUiLauncherTest {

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
