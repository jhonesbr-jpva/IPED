package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.rcp.tests.parity.ChildClassPath;

/**
 * T156 (inventory CI-03): the helper process that deletes the engine
 * temporary folder of the UI once the UI process ended
 * ({@link EngineTempFolder}, {@link TempFolderReaper}). It waits for the
 * process it is given, deletes that folder as the legacy
 * {@code Bootstrap.cleanTempFolder} does (everything but an {@code index}
 * subfolder, then the folder unless that subfolder is there), deletes the
 * folder its own class was copied to, and leaves every other folder alone,
 * also one named as the engine names its folders. The folder of a JVM that
 * opened a case is {@code EngineTempFolderExitTest}.
 */
class EngineTempFolderTest {

    private Path base;

    @BeforeEach
    void createBase() throws IOException {
        base = Files.createTempDirectory("t156-engine-temp");
    }

    @AfterEach
    void deleteBase() {
        if (base != null) {
            TempFolderReaper.deleteTree(base);
        }
    }

    @Test
    void onlyFoldersNamedAsTheEngineNamesThemAreEngineFolders() throws IOException {
        for (String name : List.of("iped-temp123", "iped-temp-4567890123456789", "iped-temp0")) {
            assertTrue(EngineTempFolder.isEngineTempFolder(Files.createDirectory(base.resolve(name))), name);
        }
        for (String name : List.of("iped-temp", "iped-tempx", "iped-temp12a", "temp123", "iped-temp--1")) {
            assertFalse(EngineTempFolder.isEngineTempFolder(Files.createDirectory(base.resolve(name))), name);
        }
        Path file = Files.writeString(base.resolve("iped-temp99"), "a file", StandardCharsets.UTF_8);
        assertFalse(EngineTempFolder.isEngineTempFolder(file), "a file is no folder");
        assertFalse(EngineTempFolder.isEngineTempFolder(base.resolve("iped-temp77")), "a folder that is not there");
    }

    @Test
    void theHelperRefusesAFolderNotNamedAsTheEngineNamesIt() throws IOException {
        Path other = Files.createDirectory(base.resolve("not-an-engine-folder"));
        assertThrows(IOException.class, () -> EngineTempFolder.startReaper(ProcessHandle.current().pid(), other));
        assertTrue(Files.isDirectory(other));
        try (Stream<Path> left = Files.list(base)) {
            assertEquals(List.of(other), left.toList(), "no folder of the helper is left behind");
        }
    }

    @Test
    void theFolderGoesOnceTheProcessEndedAndNothingElse() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp4242"));
        Files.createDirectories(folder.resolve("tsk-server-1/nested"));
        Files.writeString(folder.resolve("tsk-server-1/nested/lib.dll"), "library", StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("pipe-0"), "pipe", StandardCharsets.UTF_8);
        Path readOnly = Files.writeString(folder.resolve("read-only.txt"), "read only", StandardCharsets.UTF_8);
        readOnly.toFile().setReadOnly();
        Path decoy = Files.createDirectory(base.resolve("iped-temp4343"));
        Files.writeString(decoy.resolve("other.dll"), "another process", StandardCharsets.UTF_8);

        Process watched = sleeper(4_000);
        try {
            Process helper = EngineTempFolder.startReaper(watched.pid(), folder);
            Thread.sleep(1_000);
            if (watched.isAlive()) {
                assertTrue(Files.isDirectory(folder), "the folder stays while the process runs");
                assertTrue(helper.isAlive(), "the helper waits for the process");
            }
            assertTrue(watched.waitFor(60, TimeUnit.SECONDS), "the watched process ends");
            assertTrue(helper.waitFor(90, TimeUnit.SECONDS), "the helper ends once it deleted the folder");
            assertEquals(0, helper.exitValue(), "the helper deleted the folder");
        } finally {
            watched.destroyForcibly();
        }
        assertFalse(Files.exists(folder), "the folder of the ended process is gone");
        assertTrue(Files.exists(decoy.resolve("other.dll")), "another engine folder is left alone");
        try (Stream<Path> left = Files.list(base)) {
            assertEquals(List.of(decoy), left.toList(), "the folder of the helper class is gone too");
        }
    }

    @Test
    void anIndexSubfolderStaysAsInTheLegacyCleanUp() throws Exception {
        Path folder = Files.createDirectory(base.resolve("iped-temp5151"));
        Files.createDirectories(folder.resolve("index"));
        Files.writeString(folder.resolve("index/segments_1"), "index", StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("sqlite.dll"), "library", StandardCharsets.UTF_8);

        assertTrue(TempFolderReaper.deleteWithRetries(folder, 0), "nothing else is left");
        assertTrue(Files.exists(folder.resolve("index/segments_1")), "the temporary index is kept");
        assertFalse(Files.exists(folder.resolve("sqlite.dll")));

        // a process that already ended: the helper deletes at once
        Process ended = sleeper(0);
        assertTrue(ended.waitFor(60, TimeUnit.SECONDS));
        Files.writeString(folder.resolve("late.txt"), "late", StandardCharsets.UTF_8);
        Process helper = EngineTempFolder.startReaper(ended.pid(), folder);
        assertTrue(helper.waitFor(90, TimeUnit.SECONDS));
        assertEquals(0, helper.exitValue());
        assertTrue(Files.exists(folder.resolve("index/segments_1")));
        assertFalse(Files.exists(folder.resolve("late.txt")));
    }

    @Test
    void aFolderThatIsGoneIsDeleted() {
        assertTrue(TempFolderReaper.deleteFolder(base.resolve("iped-temp6161")));
    }

    /** A JVM of the runtime of this one that sleeps {@code millis} milliseconds. */
    private static Process sleeper(long millis) throws IOException {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows") ? "java.exe"
                : "java";
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                "-Xmx16m", Sleeper.class.getName(), Long.toString(millis));
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        // the class path of this JVM goes in an argument file of the java
        // launcher (T243): once this JVM has opened a few cases, it is longer
        // than Linux takes for one argument or environment string
        return ChildClassPath.start(builder);
    }

    /** Main class of {@link #sleeper}. */
    static final class Sleeper {

        public static void main(String[] args) throws InterruptedException {
            Thread.sleep(Long.parseLong(args[0]));
        }
    }
}
