package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import javax.swing.JComboBox;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.app.ui.App;
import iped.app.ui.BookmarksController;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.localization.LocaleResolver;
import iped.rcp.core.search.QueryChoices;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.IpedRootFileGuard;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.PycacheGuard;

/**
 * Task T200 (inventory BU-02): the keywords of the case that the search bar of
 * the RCP lists before its history ({@link QueryChoices}) against the legacy
 * combo ({@code BookmarksController.updateUIHistory}, the source of the Swing
 * UI, {@code appCase.getKeywords()}).
 *
 * <h2>Legs</h2>
 * <ul>
 * <li>Always: the rules of the entries without a case — the keywords first,
 * the separator only before a history that has a query (also without
 * keywords), the history; a keyword (compared without the blanks at its ends),
 * the separator and a blank query never enter the history.</li>
 * <li>{@code -Diped.install.dir}: a case processed from generated text files
 * with a keyword list ({@code -l}) in a new temporary folder: the processing
 * copies the list to {@code <case>/iped/palavras-chave.txt} and keeps only the
 * keywords with hits ({@code Manager.filterKeywords}). In a child JVM, whose
 * first case it is, the keywords the RCP reads through its case session are
 * the {@code getKeywords()} of the case opened on the plain engine, as the
 * Swing UI opens it ({@link PlainEngineCase}), and the keywords of the list
 * with hits, in the order of the list, each once. With a display, the entries
 * of the RCP are the items of the legacy combo itself, filled by
 * {@code BookmarksController.updateUIHistory} over the case with typed words
 * and without them (the legacy {@code App} frame is created and never shown,
 * with the editable combo its {@code createGUI} makes), and a query enters
 * the RCP history exactly when the legacy {@code addToRecentSearches}, reached
 * as {@code AppListener} reaches it, adds it to the typed words; the typed
 * words change only in the temporary case. Cost: one processing of about a
 * minute and about 1.3
 * GB of temporary disk (a case folder carries a copy of the release), deleted
 * at the end ({@code -Diped.test.keep=true} keeps it).</li>
 * </ul>
 * A processing writes {@code ~/.iped/ipedRoot.txt} and could write bytecode
 * caches of the embedded Python into the release: the processing runs with a
 * home folder in the work folder (audit of the wave 4 integration,
 * 2026-12-12), the test restores the file of the user if it changed anyway
 * and removes the caches that did not exist ({@link PycacheGuard},
 * {@link IpedRootFileGuard}); the processing log goes to the work folder.
 * Test code is outside FR-031 (research R17).
 */
class SearchKeywordsParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchKeywordsParityTest.class);

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    static final String RESULT_LINE = "T200-KEYWORDS ";
    static final String SKIP_LINE = "T200-KEYWORDS-SKIP ";
    static final String FAILED_LINE = "T200-KEYWORDS-FAILED ";

    /** The words of the generated text files, one file each; the keyword list searches for them. */
    static final List<String> WORDS = List.of("t200gama", "t200alfa", "t200beta", "ação");

    /**
     * The keyword list of the processing: the words of the files in another
     * order, with blanks at the ends of a line, blank lines, a repeated word and
     * a word without hits.
     */
    static final List<String> LIST = List.of("t200gama", "", "  t200alfa  ", "   ", "t200zzsemocorrencia",
            "\tt200beta\t", "t200alfa", "ação");

    /** The keywords the processed case keeps: those of the list with hits, trimmed, each once, in order. */
    static final List<String> KEPT = List.of("t200gama", "t200alfa", "t200beta", "ação");

    /** BU-02: the rules of the entries of the combo, without a case. */
    @Test
    void theEntriesFollowTheRulesOfTheLegacyCombo() {
        String separator = "---History---";
        List<String> keywords = List.of("k1", "k2 com espaço");
        List<String> history = List.of("newer", "older");

        assertEquals(List.of("k1", "k2 com espaço", separator, "newer", "older"),
                QueryChoices.entries(keywords, history, separator), "keywords, separator, history");
        assertEquals(keywords, QueryChoices.entries(keywords, List.of(), separator),
                "no separator without a query in the history");
        assertEquals(List.of(separator, "newer", "older"), QueryChoices.entries(List.of(), history, separator),
                "the separator comes first without keywords, as in the legacy combo");
        assertEquals(List.of(), QueryChoices.entries(List.of(), List.of(), separator), "nothing to list");

        assertTrue(QueryChoices.isSeparator(separator, separator), "the separator");
        assertFalse(QueryChoices.isSeparator(" " + separator, separator), "the entry is compared as it is");

        assertTrue(QueryChoices.entersHistory("another query", keywords, separator), "a query that is no keyword");
        assertFalse(QueryChoices.entersHistory("k1", keywords, separator), "a keyword of the case");
        assertFalse(QueryChoices.entersHistory("  k2 com espaço\t", keywords, separator),
                "a keyword of the case with blanks at its ends");
        assertTrue(QueryChoices.entersHistory("k2", keywords, separator), "part of a keyword is another query");
        assertFalse(QueryChoices.entersHistory(separator, keywords, separator), "the separator");
        assertFalse(QueryChoices.entersHistory("", keywords, separator), "an empty query");
        assertFalse(QueryChoices.entersHistory(" \t ", keywords, separator), "a blank query");
        assertFalse(QueryChoices.entersHistory(null, keywords, separator), "no query");
        assertEquals(List.of(), QueryChoices.keywordsOf(null), "no keywords without a session");
    }

    /**
     * BU-02 on a case processed with a keyword list: the keywords of the RCP
     * are the keywords of the engine, the source of the Swing combo, and the
     * entries and the history follow the legacy combo (see the class Javadoc).
     */
    @Test
    void theKeywordsOfACaseProcessedWithAListAreTheKeywordsOfTheLegacyCombo() throws Exception {
        Path installRoot = ExternalSimilarityParityTest.installRootOrSkip();
        Path work = Files.createTempDirectory("iped-rcp-t200-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Path evidence = writeEvidence(work.resolve("evidence"));
            Path list = work.resolve("keywords.txt");
            Files.write(list, LIST, StandardCharsets.UTF_8);
            Path caseDir = work.resolve("case");
            ProcessingRun run = process(installRoot, evidence, list, caseDir, work);
            if (!run.succeeded()) {
                fail(run.failureReport());
            }
            LOGGER.info("Processed the evidence with the keyword list in {} s", run.elapsed.toMillis() / 1000.0);
            Path keywordFile = caseDir.resolve("iped").resolve("palavras-chave.txt");
            assertTrue(Files.isRegularFile(keywordFile), "the processing must write " + keywordFile);

            List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT,
                    Map.of(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1"), caseDir.toString());
            Optional<String> failed = lineStartingWith(lines, FAILED_LINE);
            assertTrue(failed.isEmpty(), () -> failed.orElseThrow() + "\n" + String.join("\n", lines));
            String result = lineStartingWith(lines, RESULT_LINE).map(line -> line.substring(RESULT_LINE.length()))
                    .orElseThrow(() -> new AssertionError(
                            "the child JVM printed no result:\n" + String.join("\n", lines)));
            // evidence in the surefire report (the test output is kept there)
            System.out.println("T200 keywords of the search bar: " + result);
            lineStartingWith(lines, SKIP_LINE).ifPresent(skip -> System.out.println("T200 " + skip));
        } finally {
            ExternalSimilarityParityTest.cleanUp(work);
        }
    }

    /** One text file per word of {@link #WORDS}, UTF-8. */
    private static Path writeEvidence(Path folder) throws IOException {
        Files.createDirectories(folder);
        int index = 0;
        for (String word : WORDS) {
            Files.writeString(folder.resolve("t200-" + index++ + ".txt"),
                    "Texto de teste do T200 com a palavra " + word + " no meio.\r\n", StandardCharsets.UTF_8);
        }
        return folder;
    }

    /**
     * The processing of the CLI of a user with the keyword list, plus the
     * harness options of T012 (no splash, the log and the temporary files in
     * the work folder, console progress) and a home folder in the work
     * folder, as {@code ExternalSimilarityParityTest.process} runs it.
     */
    private static ProcessingRun process(Path installRoot, Path evidence, Path list, Path caseDir, Path work)
            throws IOException, InterruptedException {
        Path tempDir = Files.createDirectories(work.resolve("tmp"));
        Path home = Files.createDirectories(work.resolve("home"));
        Path processingLog = work.resolve("processing.log");
        List<String> command = List.of(java(installRoot).toString(), "-splash:" + work.resolve("no-splash.png"),
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + tempDir, "-Djava.security.manager=allow", "-jar",
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o", caseDir.toString(),
                "-l", list.toString(), "-profile", ExternalSimilarityParityTest.PROFILE, "-log",
                processingLog.toString(), "--nogui");
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile());
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) {
            builder.environment().put(variable, tempDir.toString());
        }
        builder.environment().put(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1");
        Duration timeout = Duration.ofMinutes(Long.getLong(CaseCreationEquivalenceTest.TIMEOUT_PROP,
                CaseCreationEquivalenceTest.DEFAULT_TIMEOUT_MINUTES));
        return ProcessingRun.run("t200", builder, work.resolve("console.log"), processingLog, timeout);
    }

    /** The java of a CLI user: the bundled JRE of the release, else the Java of this JVM. */
    private static Path java(Path installRoot) {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        return Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    // ------------------------------------------------------------------
    // Child JVM

    /**
     * Entry point of the child JVM: {@code <case>}. Prints the result line,
     * and the skip line of the legacy combo leg without a display; on a
     * failure it prints the failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            // both UIs read the separator from the same catalog, in the same language
            System.setProperty(LocaleResolver.LOCALE_SYS_PROP, "pt-BR");
            Locale.setDefault(Locale.forLanguageTag("pt-BR"));
            int status = 0;
            ICaseSessionManager manager = new CaseSessionService();
            IPEDMultiSource legacySource = null;
            try {
                CaseSession session = manager.open(List.of(Path.of(args[0])));
                List<String> rcp = QueryChoices.keywordsOf(session);
                // the case opened as the Swing UI opens it, on the plain engine
                legacySource = PlainEngineCase.open(List.of(args[0]));
                List<String> legacy = new ArrayList<>(legacySource.getKeywords());
                check(legacy.equals(rcp), "keywords: legacy " + legacy + ", RCP " + rcp);
                check(KEPT.equals(rcp), "keywords of the processed case: expected " + KEPT + ", RCP " + rcp);
                List<String> report = new ArrayList<>();
                report.add(rcp.size() + " keywords " + rcp + " (the list with hits, in its order)");
                if (GraphicsEnvironment.isHeadless()) {
                    out.println(SKIP_LINE + "legacy combo leg: no display (the legacy App is a JFrame)");
                } else {
                    report.add(new LegacyCombo(legacySource, rcp).compare());
                }
                out.println(RESULT_LINE + String.join("; ", report));
            } catch (Throwable e) {
                LOGGER.error("T200 keywords comparison failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                if (legacySource != null) {
                    legacySource.close();
                }
                manager.close();
            }
            // the legacy App started the AWT toolkit, and threads of the engine
            // would keep the JVM alive after the session closed
            System.exit(status);
        }
    }

    /**
     * The legacy combo over the case opened on the plain engine: its items
     * ({@code updateUIHistory}) and its history ({@code addToRecentSearches})
     * against the entries and the history rule of the RCP.
     */
    private static final class LegacyCombo {

        private final IPEDMultiSource source;
        private final List<String> keywords;
        private final String separator = QueryChoices.separator();

        LegacyCombo(IPEDMultiSource source, List<String> keywords) {
            this.source = source;
            this.keywords = keywords;
        }

        String compare() throws ReflectiveOperationException {
            App.get().appCase = source;
            check(BookmarksController.HISTORY_DIV.equals(separator),
                    "separator: legacy '" + BookmarksController.HISTORY_DIV + "', RCP '" + separator + "'");
            IMultiBookmarks bookmarks = source.getMultiBookmarks();
            JComboBox<String> combo = installQueryComboBox();
            List<String> report = new ArrayList<>();

            // the case without typed words: the keywords only
            bookmarks.clearTypedWords();
            BookmarksController.get().updateUIHistory();
            List<String> legacyItems = items(combo);
            List<String> rcpItems = QueryChoices.entries(keywords, List.of(), separator);
            check(legacyItems.equals(rcpItems), "entries without a history: legacy " + legacyItems + ", RCP " + rcpItems);
            report.add("without a history " + rcpItems.size() + " entries");

            // typed words, the oldest first: the history of the RCP lists the newest first
            bookmarks.addToTypedWords("t200 older");
            bookmarks.addToTypedWords("t200 newer");
            BookmarksController.get().updateUIHistory();
            legacyItems = items(combo);
            rcpItems = QueryChoices.entries(keywords, List.of("t200 newer", "t200 older"), separator);
            check(legacyItems.equals(rcpItems), "entries with a history: legacy " + legacyItems + ", RCP " + rcpItems);
            report.add("with a history " + rcpItems + " (the separator '" + separator + "')");

            // which query enters the history, as AppListener.java:122-134 reaches addToRecentSearches
            List<String> candidates = new ArrayList<>(keywords);
            candidates.addAll(List.of("  " + keywords.get(0) + "\t", separator, "", "   ", "t200 nova consulta",
                    keywords.get(1) + " extra"));
            int entered = 0;
            for (String query : candidates) {
                bookmarks.clearTypedWords();
                BookmarksController.get().updateUIHistory();
                if (!query.equals(BookmarksController.HISTORY_DIV)) {
                    BookmarksController.get().addToRecentSearches(query.trim());
                }
                boolean legacy = bookmarks.getTypedWords().contains(query.trim());
                boolean rcp = QueryChoices.entersHistory(query, keywords, separator);
                check(legacy == rcp, "history of '" + query + "': legacy " + legacy + ", RCP " + rcp);
                entered += rcp ? 1 : 0;
            }
            bookmarks.clearTypedWords();
            report.add(candidates.size() + " queries, " + entered + " enter the history in both UIs");
            return "legacy combo: " + String.join(", ", report);
        }

        /**
         * Puts in {@code App.queryComboBox}, a field of the package of the
         * legacy UI, the editable combo that {@code App.createGUI} makes
         * ({@code App.java:542-547}), without the window that method shows.
         */
        private static JComboBox<String> installQueryComboBox() throws ReflectiveOperationException {
            JComboBox<String> combo = new JComboBox<>();
            combo.setEditable(true);
            Field field = App.class.getDeclaredField("queryComboBox");
            field.setAccessible(true);
            field.set(App.get(), combo);
            return combo;
        }

        private static List<String> items(JComboBox<?> combo) {
            List<String> items = new ArrayList<>();
            for (int i = 0; i < combo.getItemCount(); i++) {
                items.add(String.valueOf(combo.getItemAt(i)));
            }
            return items;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
