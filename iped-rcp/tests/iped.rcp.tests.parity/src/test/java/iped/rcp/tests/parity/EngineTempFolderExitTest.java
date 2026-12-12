package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.EngineTempFolder;

/**
 * T156 (inventory CI-03): the engine temporary folder ({@code iped-temp<n>})
 * of a JVM that opened a case is gone once that JVM ended, as the UI has it
 * deleted when it exits ({@code LifeCycle.preSave}), and no other folder named
 * as the engine names its folders is touched. In the legacy UI the parent
 * {@code Bootstrap} deleted the folder of its child JVM.
 *
 * <p>
 * A child JVM opens {@code -Dcase.dir} (its {@code LocalConfig} creates the
 * folder, in the {@code indexTemp} of the case or in the temporary folder of
 * the system), reads the content of an item of the image (the sleuthkit
 * server process starts and works in the folder, and the native libraries
 * the JVM loads are copied there), creates a folder named as the engine names
 * them next to its own, closes the case, asks for its folder to be deleted
 * once it ends, as the UI does on exit, and ends. The folder of the child goes
 * within the bound, the other one stays (and is deleted by the test). The
 * bookmark files of the case are put back byte for byte afterwards
 * ({@link CaseBookmarkFiles}), in case the open or the close wrote them.
 *
 * <p>
 * Review of the wave 3 integration: the case open itself hands the folder
 * over, so a child that ends without the exit of the UI (a second launch on a
 * locked workspace, Ctrl+C on the console launcher, a kill of the UI process
 * alone) has its folder deleted too.
 *
 * <p>
 * Task T201: a child that opens the case on the plain engine, without the
 * case session ({@link PlainEngineCase}, as the children of the bookmark round
 * trips, of the bookmark keys and of the column groups do), hands its folder
 * over too: it goes once that child ended, and another folder named as the
 * engine names them stays.
 *
 * <p>
 * Task T221: the read of the image item in the child of the exit of the UI
 * goes through a {@code SleuthkitServer} process the child starts, whose
 * {@code tsk-server-<n>} folder (task T213) and mapped file ({@code pipe-<n>})
 * are in the folder. The exit ({@link EngineTempFolder#releaseAtExit()}, as
 * the {@code LifeCycle} calls it) stops the server before the child ends: no
 * server is alive when the exit returns, its mapped file is gone, no server is
 * alive after the child ended, and the folder goes whole, with the
 * {@code tsk-server-<n>} folders.
 */
class EngineTempFolderExitTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(EngineTempFolderExitTest.class);

    private static final String FOLDER_LINE = "T156-TEMP-FOLDER ";
    private static final String DECOY_LINE = "T156-TEMP-DECOY ";
    private static final String FILES_LINE = "T156-TEMP-FILES ";
    private static final String READ_LINE = "T156-TEMP-READ ";
    private static final String REAPED_LINE = "T156-TEMP-REAPED ";
    private static final String FAILED_LINE = "T156-TEMP-FAILED ";
    /** T221: the processes the read started (pid@start), the SleuthkitServer ones. */
    private static final String SERVERS_LINE = "T221-SERVERS ";
    /** T221: the tsk-server-<n> folders and the mapped files of the servers in the folder before the exit. */
    private static final String SERVER_FILES_LINE = "T221-SERVER-FILES ";
    /** T221: the servers alive and the mapped files left when the exit returned (both empty). */
    private static final String AFTER_EXIT_LINE = "T221-AFTER-EXIT ";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(5);
    private static final long DELETE_TIMEOUT_MILLIS = 120_000;

    /** Second argument of the child: it ends right after the open, without the exit of the UI. */
    private static final String NO_UI_EXIT = "no-ui-exit";

    /**
     * The exit of the UI in a child that read an image item through a
     * {@code SleuthkitServer}: the server is stopped by the exit, before the
     * child ends (T221), and the folder of the child goes whole, with the
     * {@code tsk-server-<n>} folders, once it ended (T156), and no other one.
     */
    @Test
    void theServersStopAtTheExitAndTheFolderGoesWholeOnceTheJvmEndedAndNoOtherOne() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the temporary folder check");
        CaseBookmarkFiles bookmarks = CaseBookmarkFiles.snapshot(List.of(Path.of(caseDir)));
        List<String> lines;
        try {
            lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, caseDir);
        } finally {
            bookmarks.restore();
        }
        Path folder = Path.of(line(lines, FOLDER_LINE));
        Path decoy = Path.of(line(lines, DECOY_LINE));
        try {
            assertEquals(folder.toString(), line(lines, REAPED_LINE), "the UI exit path asked for the folder");
            List<String> servers = words(line(lines, SERVERS_LINE));
            List<String> serverFiles = words(line(lines, SERVER_FILES_LINE));
            assertFalse(servers.isEmpty(), "the read of the image item started no SleuthkitServer (robust image "
                    + "reading off?): " + line(lines, READ_LINE));
            assertTrue(serverFiles.stream().anyMatch(name -> name.startsWith("tsk-server-")),
                    "no tsk-server-<n> folder of a server in the folder: " + serverFiles);
            assertTrue(serverFiles.stream().anyMatch(name -> name.startsWith("pipe-")),
                    "no mapped file of a server in the folder: " + serverFiles);
            assertEquals("", line(lines, AFTER_EXIT_LINE).trim(),
                    "SleuthkitServer processes alive or mapped files left when the exit of the UI returned");
            long deadline = System.currentTimeMillis() + DELETE_TIMEOUT_MILLIS;
            while (Files.exists(folder) && System.currentTimeMillis() < deadline) {
                Thread.sleep(250);
            }
            assertEquals(List.of(), aliveProcesses(servers), "SleuthkitServer processes alive after the JVM ended");
            assertFalse(Files.exists(folder), "the folder of the ended JVM is still there: " + folder);
            assertTrue(Files.isDirectory(decoy), "another engine folder must stay: " + decoy);
            assertTrue(Files.exists(decoy.resolve("other.txt")), "the content of another engine folder must stay");
            LOGGER.info("T156/T221 engine temporary folder {} of the child JVM ({} entries: {}; {}) deleted whole after "
                    + "it ended; its SleuthkitServer processes {} stopped at the exit", folder,
                    line(lines, FILES_LINE), serverFiles, line(lines, READ_LINE), servers);
        } finally {
            deleteTree(decoy);
        }
    }

    @Test
    void theFolderAlsoGoesWhenTheProcessEndsWithoutTheExitOfTheUi() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the temporary folder check");
        CaseBookmarkFiles bookmarks = CaseBookmarkFiles.snapshot(List.of(Path.of(caseDir)));
        List<String> lines;
        try {
            lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, caseDir, NO_UI_EXIT);
        } finally {
            bookmarks.restore();
        }
        Path folder = Path.of(line(lines, FOLDER_LINE));
        long deadline = System.currentTimeMillis() + DELETE_TIMEOUT_MILLIS;
        while (Files.exists(folder) && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
        }
        assertFalse(Files.exists(folder), "the folder of a JVM that ended without the exit of the UI is still there: "
                + folder);
        LOGGER.info("T156 engine temporary folder {} of a child JVM that ended without the exit of the UI ({}) deleted",
                folder, line(lines, READ_LINE));
    }

    /**
     * T201: the folder of a JVM that opened the case on the plain engine
     * ({@link PlainEngineCase}), without the case session and without the exit
     * of the UI, goes once that JVM ended, and no other folder.
     */
    @Test
    void theFolderOfAPlainEngineJvmGoesOnceItEndedAndNoOtherOne() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the temporary folder check");
        CaseBookmarkFiles bookmarks = CaseBookmarkFiles.snapshot(List.of(Path.of(caseDir)));
        List<String> lines;
        try {
            lines = ChildJvm.run(PlainEngineChild.class, CHILD_TIMEOUT, caseDir);
        } finally {
            bookmarks.restore();
        }
        Path folder = Path.of(line(lines, FOLDER_LINE));
        Path decoy = Path.of(line(lines, DECOY_LINE));
        try {
            long deadline = System.currentTimeMillis() + DELETE_TIMEOUT_MILLIS;
            while (Files.exists(folder) && System.currentTimeMillis() < deadline) {
                Thread.sleep(250);
            }
            assertFalse(Files.exists(folder), "the folder of the ended plain-engine JVM is still there: " + folder);
            assertTrue(Files.isDirectory(decoy), "another engine folder must stay: " + decoy);
            assertTrue(Files.exists(decoy.resolve("other.txt")), "the content of another engine folder must stay");
            LOGGER.info("T201 engine temporary folder {} of the plain-engine child JVM ({} entries, {}) deleted after "
                    + "it ended", folder, line(lines, FILES_LINE), line(lines, READ_LINE));
        } finally {
            deleteTree(decoy);
        }
    }

    private static String line(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst()
                .map(line -> line.substring(prefix.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no " + prefix.trim() + " line:\n"
                        + String.join("\n", lines)));
    }

    private static List<String> words(String text) {
        return text.isBlank() ? List.of() : List.of(text.trim().split(" "));
    }

    /** Whether {@code process} runs a {@code java} executable ({@code java}, {@code java.exe}, {@code javaw.exe}). */
    static boolean isJava(ProcessHandle process) {
        return process.info().command().map(command -> Path.of(command).getFileName().toString())
                .map(name -> name.toLowerCase(Locale.ROOT).startsWith("java")).orElse(false);
    }

    /** {@code pid@start} of a process, the start in epoch milliseconds (-1 when the system does not tell it). */
    static String describe(ProcessHandle process) {
        return process.pid() + "@" + process.info().startInstant().map(Instant::toEpochMilli).orElse(-1L);
    }

    /** The processes of {@code described} ({@link #describe}) still alive: the same pid with the same start. */
    private static List<String> aliveProcesses(List<String> described) {
        List<String> alive = new ArrayList<>();
        for (String process : described) {
            String[] parts = process.split("@");
            long start = Long.parseLong(parts[1]);
            Optional<ProcessHandle> handle = ProcessHandle.of(Long.parseLong(parts[0]));
            if (handle.isPresent() && handle.get().isAlive()
                    && (start < 0 || handle.get().info().startInstant().map(Instant::toEpochMilli).orElse(start) == start)) {
                alive.add(process);
            }
        }
        return alive;
    }

    /** The {@code tsk-server-<n>} folders and the {@code pipe-<n>} mapped files of {@code folder}, by name. */
    static List<String> serverFiles(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.startsWith("tsk-server-") || name.matches("pipe-\\d+")).sorted().toList();
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Entry point of the child JVM: the exit of the UI over the case given as
     * the first argument, with the lines the test reads.
     */
    static final class Child {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                CaseSessionService sessions = new CaseSessionService();
                sessions.open(List.of(Path.of(args[0])));
                Path folder = EngineTempFolder.ofThisJvm()
                        .orElseThrow(() -> new AssertionError("no engine temporary folder after the case opened"));
                out.println(FOLDER_LINE + folder);
                // the processes started so far: the helper that deletes the folder (T156)
                Set<Long> before = ProcessHandle.current().descendants().map(ProcessHandle::pid)
                        .collect(Collectors.toSet());
                out.println(READ_LINE + readContent(sessions.getSession().getSource()));
                if (args.length > 1 && NO_UI_EXIT.equals(args[1])) {
                    // the process ends without the exit of the UI: no close, no hand-over
                    System.exit(0);
                }
                // T221: the Java processes the read started, the SleuthkitServer ones
                // (on Windows each has a conhost.exe child, which is not a server)
                List<ProcessHandle> servers = ProcessHandle.current().descendants()
                        .filter(process -> !before.contains(process.pid()) && isJava(process)).toList();
                out.println(SERVERS_LINE + servers.stream().map(EngineTempFolderExitTest::describe)
                        .collect(Collectors.joining(" ")));
                out.println(SERVER_FILES_LINE + String.join(" ", serverFiles(folder)));
                try (Stream<Path> files = Files.walk(folder)) {
                    out.println(FILES_LINE + (files.count() - 1));
                }
                Path decoy = Files.createTempDirectory(folder.getParent(), "iped-temp");
                Files.writeString(decoy.resolve("other.txt"), "another JVM", StandardCharsets.UTF_8);
                out.println(DECOY_LINE + decoy);

                // the exit of the UI (LifeCycle.preSave): the session closes, then the
                // servers stop (T221) and the folder is handed over
                sessions.close();
                Optional<Path> reaped = EngineTempFolder.releaseAtExit();
                out.println(REAPED_LINE + reaped.map(Path::toString).orElse(""));
                List<String> afterExit = new ArrayList<>();
                servers.stream().filter(ProcessHandle::isAlive).map(EngineTempFolderExitTest::describe)
                        .forEach(afterExit::add);
                serverFiles(folder).stream().filter(name -> name.startsWith("pipe-")).forEach(afterExit::add);
                out.println(AFTER_EXIT_LINE + String.join(" ", afterExit));
            } catch (Throwable e) {
                LoggerFactory.getLogger(Child.class).error("T156 temporary folder child failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }

        /**
         * Reads the first bytes of the first item of the image with content:
         * the read of the image goes through the sleuthkit server process.
         */
        private static String readContent(IPEDMultiSource source) throws Exception {
            MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
            int limit = Math.min(all.getLength(), 500);
            for (int i = 0; i < limit; i++) {
                IItemId id = all.getItem(i);
                IItem item = source.getItemByItemId(id);
                if (item == null || item.isDir() || item.isSubItem() || item.isCarved() || item.getLength() == null
                        || item.getLength() <= 0) {
                    continue;
                }
                try (InputStream in = item.getBufferedInputStream()) {
                    int read = in.read(new byte[512]);
                    return "read " + read + " bytes of " + item.getPath();
                } finally {
                    item.dispose();
                }
            }
            return "no item of the image with content in the first " + limit;
        }
    }

    /**
     * Entry point of the child JVM of the plain-engine leg (task T201): opens
     * the case given as the only argument on the plain engine
     * ({@link PlainEngineCase}), reads an item of the image, creates a folder
     * named as the engine names them next to its own, closes the case and
     * ends, without asking for its folder to be deleted itself.
     */
    static final class PlainEngineChild {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                IPEDMultiSource source = PlainEngineCase.open(List.of(args[0]));
                try {
                    Path folder = EngineTempFolder.ofThisJvm()
                            .orElseThrow(() -> new AssertionError("no engine temporary folder after the case opened"));
                    out.println(FOLDER_LINE + folder);
                    out.println(READ_LINE + Child.readContent(source));
                    try (Stream<Path> files = Files.walk(folder)) {
                        out.println(FILES_LINE + (files.count() - 1));
                    }
                    Path decoy = Files.createTempDirectory(folder.getParent(), "iped-temp");
                    Files.writeString(decoy.resolve("other.txt"), "another JVM", StandardCharsets.UTF_8);
                    out.println(DECOY_LINE + decoy);
                } finally {
                    source.close();
                }
            } catch (Throwable e) {
                LoggerFactory.getLogger(PlainEngineChild.class).error("T201 temporary folder child failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            }
            // threads of the engine would keep the JVM alive after the case closed
            System.exit(status);
        }
    }
}
