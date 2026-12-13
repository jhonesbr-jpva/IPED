package iped.engine.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import iped.utils.IOUtil;

/**
 * T240 (inventory CI-14): outside Windows, {@code Manager.prepareOutputFolder}
 * gives the launchers it copies into a new case, {@code <case>/iped/ui/iped-ui}
 * and {@code <case>/IPED-SearchApp.sh}, the executable bit for everyone. The
 * {@link IOUtil#copyDirectory} of {@code ui/} and {@code bin/} writes each file
 * through a stream, so the copies had no executable bit, and on Linux the
 * case-root shim and the "open analysis" button of the progress window failed
 * with "Permission denied". On Windows nothing changes. The copies here are
 * made as {@code prepareOutputFolder} makes them, from a folder laid out like a
 * release; the permission legs need a POSIX file system and are skipped
 * elsewhere.
 */
public class ManagerExecutableBitTest {

    private static final Set<PosixFilePermission> EXECUTE = EnumSet.of(PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_EXECUTE);

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void theCopiedLaunchersGetTheExecutableBitOutsideWindows() throws IOException {
        assumeTrue("no POSIX permissions on " + tmp.getRoot(), posix());
        File output = copiedCase();
        File launcher = new File(output, Manager.RCP_UI_LAUNCHER);
        File shim = new File(output.getParentFile(), Manager.RCP_CASE_ROOT_SHIM);
        String launcherMode = mode(launcher);
        String shimMode = mode(shim);
        // the cause: the stream copy leaves both without any executable bit
        assertEquals(Set.of(), executeBits(launcher));
        assertEquals(Set.of(), executeBits(shim));

        try (WarnCapture warnings = new WarnCapture()) {
            Manager.setExecutableOutsideWindows(launcher, false);
            Manager.setExecutableOutsideWindows(shim, false);
            assertEquals(List.of(), warnings.messages());
        }
        // for everyone, as the release has ui/iped-ui; read and write as they were
        assertEquals(EXECUTE, executeBits(launcher));
        assertEquals(EXECUTE, executeBits(shim));
        assertEquals(withExecute(launcherMode), mode(launcher));
        assertEquals(withExecute(shimMode), mode(shim));
        assertTrue(launcher.canExecute());
        assertTrue(shim.canExecute());
        // only the launcher of ui/: its other files keep the mode of the copy
        assertEquals(Set.of(), executeBits(new File(output, "ui/iped-ui.ini")));
    }

    @Test
    public void nothingChangesOnWindows() throws IOException {
        File output = copiedCase();
        File launcher = new File(output, Manager.RCP_UI_LAUNCHER);
        File shim = new File(output.getParentFile(), Manager.RCP_CASE_ROOT_SHIM);
        String launcherBefore = attributes(launcher);
        String shimBefore = attributes(shim);
        List<File> calls = new ArrayList<>();

        try (WarnCapture warnings = new WarnCapture()) {
            Manager.setExecutableOutsideWindows(launcher, true, calls::add);
            Manager.setExecutableOutsideWindows(shim, true, calls::add);
            // and the operation the processing uses
            Manager.setExecutableOutsideWindows(launcher, true);
            Manager.setExecutableOutsideWindows(shim, true);
            assertEquals(List.of(), warnings.messages());
        }
        assertEquals("the operation never runs on Windows", List.of(), calls);
        assertEquals(launcherBefore, attributes(launcher));
        assertEquals(shimBefore, attributes(shim));
    }

    @Test
    public void aMissingLauncherIsSkippedWithoutWarning() {
        // a release without the RCP UI (the default build) has neither file
        File output = new File(tmp.getRoot(), "case/iped");
        List<File> calls = new ArrayList<>();

        try (WarnCapture warnings = new WarnCapture()) {
            Manager.setExecutableOutsideWindows(new File(output, Manager.RCP_UI_LAUNCHER), false, calls::add);
            Manager.setExecutableOutsideWindows(new File(output.getParentFile(), Manager.RCP_CASE_ROOT_SHIM), false,
                    calls::add);
            assertEquals(List.of(), warnings.messages());
        }
        assertEquals(List.of(), calls);
    }

    @Test
    public void aRefusedBitIsLoggedAsAWarningAndTheProcessingGoesOn() throws IOException {
        File output = copiedCase();
        File launcher = new File(output, Manager.RCP_UI_LAUNCHER);
        File shim = new File(output.getParentFile(), Manager.RCP_CASE_ROOT_SHIM);

        try (WarnCapture warnings = new WarnCapture()) {
            // a medium that does not accept the bit: File.setExecutable returns false
            Manager.setExecutableOutsideWindows(launcher, false, f -> false);
            // a security manager that denies it: File.setExecutable throws
            Manager.setExecutableOutsideWindows(shim, false, f -> {
                throw new SecurityException("denied by the test");
            });
            assertEquals(List.of("WARN Could not set the executable bit of " + launcher + ": it needs chmod +x to run",
                    "WARN Could not set the executable bit of " + shim
                            + ": it needs chmod +x to run (java.lang.SecurityException: denied by the test)"),
                    warnings.messages());
        }
    }

    /**
     * A folder laid out like a -P rcp release, its {@code ui/} and {@code bin/}
     * copied as {@code prepareOutputFolder} copies them.
     *
     * @return the {@code iped} folder of the new case
     */
    private File copiedCase() throws IOException {
        File release = tmp.newFolder("release");
        File ui = new File(release, "ui");
        File bin = new File(release, "bin");
        assertTrue(ui.mkdirs());
        assertTrue(bin.mkdirs());
        Path launcher = Files.writeString(new File(ui, "iped-ui").toPath(), "native launcher stand-in",
                StandardCharsets.UTF_8);
        Files.writeString(new File(ui, "iped-ui.ini").toPath(), "-nosplash\n", StandardCharsets.UTF_8);
        Path shim = Files.writeString(new File(bin, "IPED-SearchApp.sh").toPath(), "#!/bin/sh\n",
                StandardCharsets.UTF_8);
        if (posix()) {
            // as the release has them: the product's chmod-linux-launcher and the rcp profile of iped-app
            Files.setPosixFilePermissions(launcher, PosixFilePermissions.fromString("rwxr-xr-x"));
            Files.setPosixFilePermissions(shim, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        File output = new File(tmp.getRoot(), "case/iped");
        assertTrue(output.mkdirs());
        IOUtil.copyDirectory(ui, new File(output, "ui"), true);
        IOUtil.copyDirectory(bin, output.getParentFile());
        return output;
    }

    private boolean posix() throws IOException {
        return Files.getFileStore(tmp.getRoot().toPath()).supportsFileAttributeView(PosixFileAttributeView.class);
    }

    private static Set<PosixFilePermission> executeBits(File file) throws IOException {
        Set<PosixFilePermission> bits = EnumSet.noneOf(PosixFilePermission.class);
        bits.addAll(Files.getPosixFilePermissions(file.toPath()));
        bits.retainAll(EXECUTE);
        return bits;
    }

    private static String mode(File file) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()));
    }

    /** {@code mode} with the executable bit for everyone ({@code rw-r--r--} becomes {@code rwxr-xr-x}). */
    private static String withExecute(String mode) {
        char[] chars = mode.toCharArray();
        for (int i = 2; i < chars.length; i += 3) {
            chars[i] = 'x';
        }
        return new String(chars);
    }

    /** The permissions of {@code file} on a POSIX file system, else its DOS attributes, with its time and size. */
    private String attributes(File file) throws IOException {
        Path path = file.toPath();
        String attributes = posix() ? mode(file) : Files.readAttributes(path, "dos:readonly,hidden,system,archive").toString();
        return attributes + " " + Files.getLastModifiedTime(path) + " " + Files.size(path);
    }

    /** The INFO and higher events of the {@link Manager} logger while it is open, as {@code <level> <message>}. */
    private static final class WarnCapture implements AutoCloseable {

        private final List<String> messages = Collections.synchronizedList(new ArrayList<>());
        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final String name = Manager.class.getName();
        private final AbstractAppender appender;

        WarnCapture() {
            appender = new AbstractAppender("T240-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    Throwable thrown = event.getThrown();
                    messages.add(event.getLevel() + " " + event.getMessage().getFormattedMessage()
                            + (thrown != null ? " (" + thrown + ")" : ""));
                }
            };
            appender.start();
            LoggerConfig logger = new LoggerConfig(name, Level.INFO, false);
            logger.addAppender(appender, Level.INFO, null);
            context.getConfiguration().addLogger(name, logger);
            context.updateLoggers();
        }

        List<String> messages() {
            synchronized (messages) {
                return List.copyOf(messages);
            }
        }

        @Override
        public void close() {
            context.getConfiguration().removeLogger(name);
            context.updateLoggers();
            appender.stop();
        }
    }
}
