package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import iped.data.IBookmarks;
import iped.data.IMultiBookmarks;
import iped.engine.data.BitmapBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.util.Util;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Round trip of the report marks of the bookmarks through the bookmark file of
 * a case (task T226, inventory EX-03, FR-005), in the style of
 * {@link BookmarkKeyRoundTripTest}; {@code -Dcase.dir} names the case.
 *
 * <p>
 * <b>Swing to RCP</b>: a plain-engine JVM, on the flat class path of the
 * Swing UI, marks bookmarks for the report as the legacy dialog does at each
 * click ({@code ReportDialog.tableChanged}, {@code ReportDialog.java:384-393}:
 * {@code setInReport} and the save of the state) and saves; the RCP reads the
 * same marks back ({@link BookmarkService#isInReport}), the ones the bookmark
 * table of the report wizard opens with. <b>RCP to Swing</b>: marks written
 * through {@link BookmarkService#setInReport}, as the bookmark table of the
 * wizard writes each click, reach the bookmark file of the case by the save of
 * that call (the test waits for the file, without a flush of its own), and the
 * plain-engine JVM reads them as the legacy dialog lists them
 * ({@code multiBookmarks.isInReport}, {@code ReportDialog.java:147-158}).
 * The table of the wizard is the SWTBot test {@code ReportPropertiesTest}.
 *
 * <p>
 * The case is left as found: the bookmarks created here carry the
 * {@code T226} prefix and are deleted at the end, and the bookmark files are
 * put back byte for byte ({@link CaseBookmarkFiles}). The Swing leg runs first,
 * before the session has queued any save that could land after the write of
 * the other JVM.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BookmarkReportMarkRoundTripTest {

    private static final String PREFIX = "T226 ";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(5);

    private static final long SAVE_TIMEOUT_MS = 60_000;

    /** Marks given in the Swing UI, in the order of the clicks. */
    private static final Map<String, Boolean> SWING_MARKS = new LinkedHashMap<>();

    /** Marks given in the RCP: the last click on each bookmark wins. */
    private static final List<Map.Entry<String, Boolean>> RCP_CLICKS = new ArrayList<>();

    static {
        SWING_MARKS.put(PREFIX + "swing no relatório", true);
        SWING_MARKS.put(PREFIX + "swing fora", false);
        RCP_CLICKS.add(Map.entry(PREFIX + "rcp no relatório", true));
        RCP_CLICKS.add(Map.entry(PREFIX + "rcp marcado e desmarcado", true));
        RCP_CLICKS.add(Map.entry(PREFIX + "rcp marcado e desmarcado", false));
        RCP_CLICKS.add(Map.entry(PREFIX + "rcp nunca marcado", false));
    }

    private static ICaseSessionManager manager;
    private static CaseSession session;
    private static BookmarkService bookmarks;
    private static String caseDir;
    private static CaseBookmarkFiles caseBookmarks;

    @BeforeAll
    static void openCase() throws Exception {
        caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the report mark round trip");
        manager = new CaseSessionService();
        session = manager.open(List.of(Path.of(caseDir)));
        caseBookmarks = CaseBookmarkFiles.snapshot(session.getCasePaths());
        bookmarks = new BookmarkService(manager);
        for (String name : bookmarks.getBookmarkNames()) {
            assumeTrue(!name.startsWith(PREFIX), "the case already has a bookmark of the test: " + name);
        }
    }

    @AfterAll
    static void cleanup() throws Exception {
        if (session == null) {
            return;
        }
        try {
            try {
                for (String name : bookmarks.getBookmarkNames()) {
                    if (name.startsWith(PREFIX)) {
                        bookmarks.deleteBookmark(name);
                    }
                }
                bookmarks.flush();
            } finally {
                manager.close();
            }
        } finally {
            if (caseBookmarks != null) {
                caseBookmarks.restore();
            }
        }
    }

    @Test
    @Order(1)
    void marksGivenInSwingAreTheOnesTheRcpReads() throws Exception {
        List<String> args = new ArrayList<>(List.of("writemarks", caseDir));
        SWING_MARKS.forEach((name, mark) -> args.add(name + "|" + mark));
        List<String> output = ChildJvm.run(Child.class, CHILD_TIMEOUT, args.toArray(String[]::new));
        assertTrue(output.contains("WRITE_OK"), "the plain engine JVM must write the marks: " + output);

        // the state the other process saved
        session.getSource().getMultiBookmarks().loadState();
        for (Map.Entry<String, Boolean> mark : SWING_MARKS.entrySet()) {
            assertTrue(bookmarks.getBookmarkNames().contains(mark.getKey()), mark.getKey());
            assertEquals(mark.getValue(), bookmarks.isInReport(mark.getKey()),
                    "the report mark the RCP reads for " + mark.getKey());
        }
        System.out.println("T226 Swing->RCP report marks " + SWING_MARKS + " read by the RCP"); //$NON-NLS-1$
    }

    @Test
    @Order(2)
    void marksGivenInTheRcpAreTheOnesTheSwingUiReads() throws Exception {
        Map<String, Boolean> expected = new LinkedHashMap<>();
        for (Map.Entry<String, Boolean> click : RCP_CLICKS) {
            if (!bookmarks.getBookmarkNames().contains(click.getKey())) {
                bookmarks.createBookmark(click.getKey());
            }
            bookmarks.setInReport(session, click.getKey(), click.getValue());
            expected.put(click.getKey(), click.getValue());
        }
        // a mark of the Swing leg taken off in the RCP
        String swingIn = SWING_MARKS.keySet().iterator().next();
        assumeTrue(bookmarks.isInReport(swingIn), "needs the mark given by the previous test");
        bookmarks.setInReport(session, swingIn, false);
        expected.put(swingIn, false);
        for (Map.Entry<String, Boolean> mark : expected.entrySet()) {
            assertEquals(mark.getValue(), bookmarks.isInReport(mark.getKey()), mark.getKey());
        }

        // the save of the calls themselves reaches the bookmark file of the case
        Path stateFile = Path.of(caseDir).resolve(IPEDSource.MODULE_DIR).resolve(BitmapBookmarks.STATEFILENAME);
        long deadline = System.nanoTime() + SAVE_TIMEOUT_MS * 1_000_000;
        while (!expected.equals(savedMarks(stateFile, expected.keySet()))) {
            assertFalse(System.nanoTime() - deadline > 0, "the bookmark file of the case must get the marks "
                    + expected + " (read " + savedMarks(stateFile, expected.keySet()) + ")");
            Thread.sleep(100);
        }

        List<String> output = ChildJvm.run(Child.class, CHILD_TIMEOUT, "marks", PREFIX.trim(), caseDir);
        for (Map.Entry<String, Boolean> mark : expected.entrySet()) {
            assertEquals("INREPORT|" + mark.getKey() + "|" + mark.getValue(),
                    line(output, "INREPORT|" + mark.getKey() + "|"),
                    "the report mark the Swing UI reads for " + mark.getKey());
        }
        System.out.println("T226 RCP->Swing report marks " + expected + " read by the plain engine"); //$NON-NLS-1$
    }

    /**
     * The report marks of {@code names} in the bookmark file {@code stateFile}
     * (null for a bookmark the file does not have), or an empty map while the
     * file cannot be read (the saver replaces it).
     */
    private static Map<String, Boolean> savedMarks(Path stateFile, Iterable<String> names) {
        Map<String, Boolean> marks = new LinkedHashMap<>();
        try {
            if (!Files.isRegularFile(stateFile)) {
                return marks;
            }
            IBookmarks saved = (IBookmarks) Util.readObject(stateFile.toString());
            for (String name : names) {
                int id = saved.getBookmarkId(name);
                marks.put(name, id == -1 ? null : saved.isInReport(id));
            }
        } catch (Exception e) {
            marks.clear(); // replaced while read: read again
        }
        return marks;
    }

    private static String line(List<String> output, String start) {
        return output.stream().filter(l -> l.startsWith(start)).findFirst()
                .orElseThrow(() -> new AssertionError("no line '" + start + "...' in the child output: " + output));
    }

    /**
     * Plain-classpath child: the engine as the Swing UI uses it, without OSGi.
     *
     * <ul>
     * <li>{@code writemarks <caseDir> <name|true|false>...} - creates each
     * bookmark and marks it for the report or not, as the legacy dialog does
     * at each click ({@code setInReport}), then saves synchronously;</li>
     * <li>{@code marks <prefix> <caseDir>} - for each bookmark whose name
     * starts with the prefix, prints {@code INREPORT|name|mark}, the mark the
     * legacy dialog lists it with ({@code IMultiBookmarks.isInReport}).</li>
     * </ul>
     */
    static final class Child {

        public static void main(String[] args) throws Exception {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            String mode = args[0];
            if ("writemarks".equals(mode)) {
                IPEDMultiSource source = PlainEngineCase.open(List.of(args[1]));
                try {
                    IMultiBookmarks marks = source.getMultiBookmarks();
                    for (int i = 2; i < args.length; i++) {
                        int separator = args[i].lastIndexOf('|');
                        String name = args[i].substring(0, separator);
                        marks.newBookmark(name);
                        marks.setInReport(name, Boolean.parseBoolean(args[i].substring(separator + 1)));
                    }
                    marks.saveState(true);
                } finally {
                    source.close();
                }
                out.println("WRITE_OK");
            } else if ("marks".equals(mode)) {
                IPEDMultiSource source = PlainEngineCase.open(List.of(args[2]));
                try {
                    IMultiBookmarks marks = source.getMultiBookmarks();
                    for (String name : new TreeSet<>(marks.getBookmarkSet())) {
                        if (name.startsWith(args[1])) {
                            out.println("INREPORT|" + name + "|" + marks.isInReport(name));
                        }
                    }
                } finally {
                    source.close();
                }
                out.println("MARKS_OK");
            } else {
                throw new IllegalArgumentException("Unknown mode: " + mode);
            }
        }
    }
}
