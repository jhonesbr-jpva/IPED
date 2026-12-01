package iped.rcp.app.startup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.app.settings.UiScaleSettings;

/**
 * T148 (Principle IV, finding C4): the early activator that maps the UI scale
 * setting onto {@code swt.autoScale} never prints on the console. A setting it
 * cannot read or parse leaves the boot on native scaling, and the failure is
 * kept for the {@code LifeCycle}, which logs it with SLF4J once the logging is
 * set up. Same package as {@link EarlyStartup} (on the plain test class path)
 * to reach its package-visible step; the setting files are temporary, never
 * the user's.
 */
class EarlyStartupTest {

    private String previousAutoScale;
    private PrintStream previousErr;
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void isolate() {
        previousAutoScale = System.getProperty(EarlyStartup.SWT_AUTOSCALE_PROP);
        System.clearProperty(EarlyStartup.SWT_AUTOSCALE_PROP);
        EarlyStartup.takeStartupProblem();
        previousErr = System.err;
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void restore() {
        System.setErr(previousErr);
        if (previousAutoScale == null) {
            System.clearProperty(EarlyStartup.SWT_AUTOSCALE_PROP);
        } else {
            System.setProperty(EarlyStartup.SWT_AUTOSCALE_PROP, previousAutoScale);
        }
        EarlyStartup.takeStartupProblem();
    }

    private static Path setting(Path tmp, String content) throws IOException {
        Path file = tmp.resolve(".iped").resolve(UiScaleSettings.FILE_NAME);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void aMalformedSettingBootsWithNativeScalingAndNothingOnTheConsole(@TempDir Path tmp) throws IOException {
        Path file = setting(tmp, "uiScale = 1,5x\n");

        EarlyStartup.applyUserScale(() -> file);

        assertNull(System.getProperty(EarlyStartup.SWT_AUTOSCALE_PROP), "a malformed setting must leave native scaling");
        assertEquals("", stderr(), "nothing may be printed on stderr");
        Optional<Exception> problem = EarlyStartup.takeStartupProblem();
        assertTrue(problem.isPresent(), "the failure must be kept for the LifeCycle to log it");
        assertTrue(problem.get().getMessage().contains("'1,5x'"), problem.get()::toString);
        assertTrue(EarlyStartup.takeStartupProblem().isEmpty(), "the failure is handed over once");
    }

    @Test
    void anUnreadableSettingBootsWithNativeScalingToo(@TempDir Path tmp) throws IOException {
        // a folder where the file should be cannot be read as a file
        Path file = Files.createDirectories(tmp.resolve(".iped").resolve(UiScaleSettings.FILE_NAME));

        EarlyStartup.applyUserScale(() -> file);

        assertNull(System.getProperty(EarlyStartup.SWT_AUTOSCALE_PROP));
        assertEquals("", stderr());
        assertTrue(EarlyStartup.takeStartupProblem().isPresent(), "an unreadable setting is a failure to log");
    }

    @Test
    void aValidSettingSetsTheSwtAutoScaleWithoutAProblem(@TempDir Path tmp) throws IOException {
        Path file = setting(tmp, "uiScale = 1.5\n");

        EarlyStartup.applyUserScale(() -> file);

        assertEquals("150", System.getProperty(EarlyStartup.SWT_AUTOSCALE_PROP));
        assertTrue(EarlyStartup.takeStartupProblem().isEmpty());
        assertEquals("", stderr());
    }

    @Test
    void aMissingSettingIsNativeScalingWithoutAProblem(@TempDir Path tmp) {
        EarlyStartup.applyUserScale(() -> tmp.resolve(".iped").resolve(UiScaleSettings.FILE_NAME));

        assertNull(System.getProperty(EarlyStartup.SWT_AUTOSCALE_PROP));
        assertTrue(EarlyStartup.takeStartupProblem().isEmpty(), "a missing file is no failure");
        assertEquals("", stderr());
    }

    @Test
    void anExplicitSwtAutoScaleWinsAndTheSettingIsNotRead(@TempDir Path tmp) throws IOException {
        System.setProperty(EarlyStartup.SWT_AUTOSCALE_PROP, "200");
        Path file = setting(tmp, "uiScale = not a number\n");

        EarlyStartup.applyUserScale(() -> file);

        assertEquals("200", System.getProperty(EarlyStartup.SWT_AUTOSCALE_PROP));
        assertTrue(EarlyStartup.takeStartupProblem().isEmpty(), "with -Dswt.autoScale the file is not read");
    }

    /**
     * A setting file that cannot even be named (a {@code user.home} that is no
     * path) must not fail the activation either: the activator runs before
     * the workbench, and an exception would keep the product from booting.
     */
    @Test
    void aSettingThatCannotBeNamedBootsWithNativeScaling() {
        EarlyStartup.applyUserScale(() -> {
            throw new InvalidPathException("bad\u0000home", "Nul character not allowed");
        });

        assertNull(System.getProperty(EarlyStartup.SWT_AUTOSCALE_PROP));
        assertEquals("", stderr());
        Optional<Exception> problem = EarlyStartup.takeStartupProblem();
        assertTrue(problem.isPresent() && problem.get() instanceof InvalidPathException, String.valueOf(problem));
    }
}
