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
import java.util.List;
import java.util.Optional;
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
 */
class EngineTempFolderExitTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(EngineTempFolderExitTest.class);

    private static final String FOLDER_LINE = "T156-TEMP-FOLDER ";
    private static final String DECOY_LINE = "T156-TEMP-DECOY ";
    private static final String FILES_LINE = "T156-TEMP-FILES ";
    private static final String READ_LINE = "T156-TEMP-READ ";
    private static final String REAPED_LINE = "T156-TEMP-REAPED ";
    private static final String FAILED_LINE = "T156-TEMP-FAILED ";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(5);
    private static final long DELETE_TIMEOUT_MILLIS = 120_000;

    /** Second argument of the child: it ends right after the open, without the exit of the UI. */
    private static final String NO_UI_EXIT = "no-ui-exit";

    @Test
    void theFolderOfTheJvmGoesOnceItEndedAndNoOtherOne() throws Exception {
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
            long deadline = System.currentTimeMillis() + DELETE_TIMEOUT_MILLIS;
            while (Files.exists(folder) && System.currentTimeMillis() < deadline) {
                Thread.sleep(250);
            }
            assertFalse(Files.exists(folder), "the folder of the ended JVM is still there: " + folder);
            assertTrue(Files.isDirectory(decoy), "another engine folder must stay: " + decoy);
            assertTrue(Files.exists(decoy.resolve("other.txt")), "the content of another engine folder must stay");
            LOGGER.info("T156 engine temporary folder {} of the child JVM ({} entries, {}) deleted after it ended",
                    folder, line(lines, FILES_LINE), line(lines, READ_LINE));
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
                out.println(READ_LINE + readContent(sessions.getSession().getSource()));
                if (args.length > 1 && NO_UI_EXIT.equals(args[1])) {
                    // the process ends without the exit of the UI: no close, no hand-over
                    System.exit(0);
                }
                try (Stream<Path> files = Files.walk(folder)) {
                    out.println(FILES_LINE + (files.count() - 1));
                }
                Path decoy = Files.createTempDirectory(folder.getParent(), "iped-temp");
                Files.writeString(decoy.resolve("other.txt"), "another JVM", StandardCharsets.UTF_8);
                out.println(DECOY_LINE + decoy);

                // the exit of the UI (LifeCycle.preSave): the session closes, then the folder is handed over
                sessions.close();
                Optional<Path> reaped = EngineTempFolder.deleteAfterExit();
                out.println(REAPED_LINE + reaped.map(Path::toString).orElse(""));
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
