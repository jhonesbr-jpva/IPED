package iped.rcp.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.IPEDSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseOpenException.Reason;
import iped.rcp.core.session.CaseOpenMessages;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.tests.parity.UiLocale;

/**
 * T177 (inventory CI-05): the cases given on the command line of the analysis
 * UI, parsed by {@link CaseArguments}, which the {@code LifeCycle} runs before
 * the workbench exists. A bare case path that does not exist is a case, so the
 * boot fails with the same localized dialog as a {@code -multicases} path that
 * does not exist, instead of opening the UI without a case and without a word;
 * existing files that are not cases (the {@code surefire.properties} of the UI
 * harness) and the values of the e4 and harness options stay ignored. Since
 * T197 (inventory CI-06) a missing case among several, or in a case list,
 * fails with the same text. Every path is temporary or does not exist.
 */
class CaseArgumentsTest {

    private static List<Path> cases(String... args) {
        return CaseArguments.parse(args).casePaths();
    }

    private static void assumeCatalogs() {
        assumeTrue(!Messages.getString("OpenCase.recent.unavailable").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    @Test
    void anExistingFolderIsACaseInTheOrderGiven(@TempDir Path tmp) throws IOException {
        Path first = Files.createDirectories(tmp.resolve("case1"));
        Path second = Files.createDirectories(tmp.resolve("cases").resolve("case2"));

        assertEquals(List.of(first), cases(first.toString()));
        assertEquals(List.of(second, first), cases(second.toString(), first.toString()));
        // a folder of cases is a case argument too: the session looks for the cases under it
        assertEquals(List.of(second.getParent()), cases(second.getParent().toString()));
        assertTrue(CaseArguments.parse(new String[] { first.toString() }).invalidCasePath().isEmpty());
    }

    /**
     * The defect: a bare path that does not exist was ignored, and the UI
     * opened without a case. It is a case now, whose open fails like the one
     * of {@code -multicases} with the same path: "this case is not available"
     * naming the path, in the UI language, the text of the startup error
     * dialog (pt-BR and English).
     */
    @Test
    void aPathThatDoesNotExistIsACaseThatFailsLikeAMissingMulticasesPath(@TempDir Path tmp) throws Throwable {
        assumeCatalogs();
        Path missing = tmp.resolve("unplugged-drive").resolve("case");

        List<Path> bare = cases(missing.toString());
        assertEquals(List.of(missing), bare);
        assertEquals(bare, cases(CaseArguments.MULTICASES_ARG, missing.toString()));

        CaseOpenException failure = assertThrows(CaseOpenException.class,
                () -> new CaseSessionService().resolveCaseFolders(bare));
        assertEquals(Reason.PATH_NOT_FOUND, failure.getReason());
        assertEquals(missing, failure.getPath());
        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                String expected = UiLocale.format(catalog, "OpenCase.recent.unavailable", missing.toString());
                assertEquals(expected, CaseOpenMessages.describe(failure));
                assertEquals(expected, CaseOpenMessages.unavailable(missing.toString()));
            });
        }

        // a relative path is resolved against the working folder of the launcher
        String relative = "no-such-case-" + UUID.randomUUID();
        assertEquals(List.of(Path.of(System.getProperty("user.dir")).resolve(relative).toAbsolutePath()),
                cases(relative));
    }

    /**
     * Review of the wave 3 integration: one case that does not exist fails the
     * boot before the per-case workspace area is made for it, with the dialog
     * of the session; a case that exists goes to the session. A missing case
     * among several fails before the session too since task T197
     * ({@link #aMissingCaseAmongSeveralOrInACaseListIsNotAvailable}).
     */
    @Test
    void aSingleCaseThatDoesNotExistFailsBeforeTheSession(@TempDir Path tmp) throws IOException {
        Path missing = tmp.resolve("unplugged-drive").resolve("case");
        Path existing = Files.createDirectories(tmp.resolve("case"));
        Path missingList = tmp.resolve("missing.txt");

        assertEquals(Optional.of(missing), CaseArguments.parse(new String[] { missing.toString() }).missingCasePath());
        assertEquals(Optional.of(missing), CaseArguments
                .parse(new String[] { CaseArguments.MULTICASES_ARG, missing.toString() }).missingCasePath());
        assertEquals(Optional.of(missingList),
                CaseArguments.parse(new String[] { missingList.toString() }).missingCasePath());
        assertEquals(Optional.empty(), CaseArguments.parse(new String[] { existing.toString() }).missingCasePath());
        assertEquals(Optional.empty(), CaseArguments.parse(new String[0]).missingCasePath());
    }

    /**
     * T197 (inventory CI-06): a case path that does not exist, among several
     * cases of the command line or in a case list, is "this case is not
     * available" naming it, in the UI language, like one case alone; before,
     * it got the text of a listed folder that is not a case, which only a
     * path that exists and is not a case folder keeps. The three formats: bare
     * paths, a bare path with {@code -multicases}, and a case list. The boot
     * fails the first two before the session ({@link CaseArguments#missingCasePath()},
     * the first missing case), with the text the session gives the same
     * paths; the session fails the list. The cases are folders with the layout
     * of a case (nothing is opened), and the paths have spaces, as a quoted
     * command line gives them.
     */
    @Test
    void aMissingCaseAmongSeveralOrInACaseListIsNotAvailable(@TempDir Path tmp) throws Throwable {
        assumeCatalogs();
        Path caseDir = caseLayout(tmp.resolve("cases dir").resolve("case one"));
        Path otherCase = caseLayout(tmp.resolve("cases dir").resolve("case two"));
        Path missing = tmp.resolve("unplugged drive").resolve("case three");
        Path notACase = Files.createDirectories(tmp.resolve("empty mount point"));
        Path list = Files.writeString(tmp.resolve("case list.txt"), caseDir + "\n" + missing + "\n" + otherCase + "\n",
                StandardCharsets.UTF_8);
        Path listWithNotACase = Files.writeString(tmp.resolve("other list.txt"), caseDir + "\n" + notACase + "\n",
                StandardCharsets.UTF_8);
        CaseSessionService sessions = new CaseSessionService();
        // only the missing path fails: the other cases resolve
        assertEquals(List.of(caseDir, otherCase), sessions.resolveCaseFolders(List.of(caseDir, otherCase)));

        // bare paths, and a bare path with -multicases: the boot fails before the session
        String[][] beforeTheSession = { { caseDir.toString(), missing.toString() },
                { missing.toString(), CaseArguments.MULTICASES_ARG, caseDir.toString() },
                { caseDir.toString(), missing.toString(), notACase.toString() } };
        for (String[] args : beforeTheSession) {
            CaseArguments parsed = CaseArguments.parse(args);
            assertEquals(Optional.of(missing), parsed.missingCasePath(), Arrays.toString(args));
            CaseOpenException failure = assertThrows(CaseOpenException.class,
                    () -> sessions.resolveCaseFolders(parsed.casePaths()), Arrays.toString(args));
            assertEquals(Reason.PATH_NOT_FOUND, failure.getReason(), Arrays.toString(args));
            assertEquals(missing, failure.getPath(), Arrays.toString(args));
            assertShownInPortugueseAndEnglish("OpenCase.recent.unavailable", missing, failure, true);
        }
        // the session checks the cases in order and names first an existing one
        // that is not a case; the boot names the missing one before it
        String[] notACaseFirst = { notACase.toString(), missing.toString() };
        assertEquals(Optional.of(missing), CaseArguments.parse(notACaseFirst).missingCasePath());
        assertEquals(Reason.INVALID_CASE_FOLDER, assertThrows(CaseOpenException.class,
                () -> sessions.resolveCaseFolders(CaseArguments.parse(notACaseFirst).casePaths())).getReason());

        // a case list, bare or with -multicases: the session names the missing line
        for (String[] args : new String[][] { { list.toString() }, { CaseArguments.MULTICASES_ARG, list.toString() } }) {
            CaseArguments parsed = CaseArguments.parse(args);
            assertEquals(List.of(list), parsed.casePaths());
            assertEquals(Optional.empty(), parsed.missingCasePath(), "the list exists");
            CaseOpenException failure = assertThrows(CaseOpenException.class,
                    () -> sessions.resolveCaseFolders(parsed.casePaths()));
            assertEquals(Reason.PATH_NOT_FOUND, failure.getReason());
            assertEquals(missing, failure.getPath());
            assertShownInPortugueseAndEnglish("OpenCase.recent.unavailable", missing, failure, false);
        }

        // a folder that exists and is not a case keeps its own text, among several and listed
        for (String[] args : new String[][] { { caseDir.toString(), notACase.toString() },
                { notACase.toString(), CaseArguments.MULTICASES_ARG, caseDir.toString() },
                { CaseArguments.MULTICASES_ARG, listWithNotACase.toString() } }) {
            CaseArguments parsed = CaseArguments.parse(args);
            assertEquals(Optional.empty(), parsed.missingCasePath(), Arrays.toString(args));
            CaseOpenException failure = assertThrows(CaseOpenException.class,
                    () -> sessions.resolveCaseFolders(parsed.casePaths()), Arrays.toString(args));
            assertEquals(Reason.INVALID_CASE_FOLDER, failure.getReason(), Arrays.toString(args));
            assertEquals(notACase, failure.getPath(), Arrays.toString(args));
            assertShownInPortugueseAndEnglish("OpenCase.error.invalidCaseFolder", notACase, failure, false);
        }
    }

    /**
     * T230 (inventory CI-06): the two texts T197 left behind. (1)
     * {@code -multicases <list>}, or the list alone, with a line that is not
     * even a valid path on this system (a NUL character; on Windows also a
     * reserved character): "this case is not available" naming the line as
     * written, as for a case argument that is not a valid path (T177), where
     * the generic failure text named nothing. (2) An existing file where only
     * case folders go — a case list next to another case, bare or after
     * {@code -multicases}, any file after {@code -multicases} next to a case,
     * or a file named by a line of a case list: the text of a listed file that
     * is not a case, which does not call it a folder ("pasta" in pt-BR); an
     * existing folder that is not a case keeps the folder text
     * ({@link #aMissingCaseAmongSeveralOrInACaseListIsNotAvailable}). In pt-BR
     * and English; the boot shows the text of the session failure in its error
     * dialog and exits with 1 ({@code LifeCycle.failStartup}).
     */
    @Test
    void aListLineThatIsNotAPathAndAFileListedAsACaseAreNamedAsSuch(@TempDir Path tmp) throws Throwable {
        assumeCatalogs();
        Path caseDir = caseLayout(tmp.resolve("cases dir").resolve("case one"));
        CaseSessionService sessions = new CaseSessionService();
        List<Locale> locales = List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH);

        // (1) a list line that is not a valid path here, the list alone or after -multicases
        List<String> invalidLines = new ArrayList<>(List.of("case\u0000name"));
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            invalidLines.add(tmp.resolve("unplugged drive") + File.separator + "case?");
        }
        for (String line : invalidLines) {
            Path list = Files.writeString(tmp.resolve("bad list.txt"), caseDir + "\n" + line + "\n",
                    StandardCharsets.UTF_8);
            for (String[] args : new String[][] { { list.toString() },
                    { CaseArguments.MULTICASES_ARG, list.toString() } }) {
                CaseArguments parsed = CaseArguments.parse(args);
                assertEquals(List.of(list), parsed.casePaths());
                assertEquals(Optional.empty(), parsed.missingCasePath(), "the list exists");
                assertTrue(parsed.invalidCasePath().isEmpty(), "the list is a valid path");
                CaseOpenException failure = assertThrows(CaseOpenException.class,
                        () -> sessions.resolveCaseFolders(parsed.casePaths()));
                assertEquals(Reason.PATH_NOT_FOUND, failure.getReason());
                assertEquals(line, failure.getShownPath());
                for (Locale locale : locales) {
                    UiLocale.run(locale, () -> {
                        Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                        String expected = UiLocale.format(catalog, "OpenCase.recent.unavailable", line);
                        assertEquals(expected, CaseOpenMessages.describe(failure), locale.toString());
                        // the text of a case argument of the boot that is not a valid path (T177)
                        assertEquals(expected, CaseOpenMessages.unavailable(line), locale.toString());
                    });
                }
            }
        }

        // (2) an existing file where only case folders go
        Path otherList = Files.writeString(tmp.resolve("case list.txt"), caseDir + "\n", StandardCharsets.UTF_8);
        Path notes = Files.writeString(tmp.resolve("notes.dat"), "not a case\n", StandardCharsets.UTF_8);
        Path listWithAFile = Files.writeString(tmp.resolve("list with a file.txt"), caseDir + "\n" + notes + "\n",
                StandardCharsets.UTF_8);
        Object[][] legs = { { new String[] { caseDir.toString(), otherList.toString() }, otherList },
                { new String[] { otherList.toString(), CaseArguments.MULTICASES_ARG, caseDir.toString() }, otherList },
                { new String[] { caseDir.toString(), CaseArguments.MULTICASES_ARG, notes.toString() }, notes },
                { new String[] { CaseArguments.MULTICASES_ARG, listWithAFile.toString() }, notes } };
        for (Object[] leg : legs) {
            String[] args = (String[]) leg[0];
            Path file = (Path) leg[1];
            CaseArguments parsed = CaseArguments.parse(args);
            assertEquals(Optional.empty(), parsed.missingCasePath(), Arrays.toString(args));
            CaseOpenException failure = assertThrows(CaseOpenException.class,
                    () -> sessions.resolveCaseFolders(parsed.casePaths()), Arrays.toString(args));
            assertEquals(Reason.INVALID_CASE_FILE, failure.getReason(), Arrays.toString(args));
            assertEquals(file, failure.getPath(), Arrays.toString(args));
            assertShownInPortugueseAndEnglish("OpenCase.error.invalidCaseFile", file, failure, false);
            for (Locale locale : locales) {
                UiLocale.run(locale, () -> {
                    String text = CaseOpenMessages.describe(failure).replace(file.toString(), "")
                            .toLowerCase(Locale.ROOT);
                    String folder = "pt".equals(locale.getLanguage()) ? "pasta" : "folder";
                    assertFalse(text.contains(folder), locale + " " + Arrays.toString(args) + ": " + text);
                });
            }
        }
    }

    /**
     * The text of {@code key} naming {@code path}, read from the catalog of
     * each language, is the one the session failure gives ({@code describe}:
     * the startup dialog of a case the session could not open) and, for a
     * boot that fails before the session, the one it shows
     * ({@code unavailable}, as the {@code LifeCycle} calls it).
     */
    private static void assertShownInPortugueseAndEnglish(String key, Path path, CaseOpenException failure,
            boolean bootFailsBeforeTheSession) throws Throwable {
        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                String expected = UiLocale.format(catalog, key, path.toString());
                assertEquals(expected, CaseOpenMessages.describe(failure), locale + " " + key);
                if (bootFailsBeforeTheSession) {
                    assertEquals(expected, CaseOpenMessages.unavailable(path.toString()), locale + " " + key);
                }
            });
        }
    }

    /** A folder with the layout the engine checks for a case folder ({@link IPEDSource#checkIfIsCaseFolder}). */
    private static Path caseLayout(Path folder) throws IOException {
        Path module = folder.resolve(IPEDSource.MODULE_DIR);
        for (String dir : List.of(IPEDSource.INDEX_DIR, IPEDSource.LIB_DIR, IPEDSource.DATA_DIR)) {
            Files.createDirectories(module.resolve(dir));
        }
        assertTrue(IPEDSource.checkIfIsCaseFolder(folder.toFile()), folder.toString());
        return folder;
    }

    @Test
    void aCaseListIsACaseWhetherItExistsOrNot(@TempDir Path tmp) throws IOException {
        Path list = Files.writeString(tmp.resolve("cases.txt"), tmp + "\n", StandardCharsets.UTF_8);
        Path missingList = tmp.resolve("missing.TXT");

        assertEquals(List.of(list, missingList), cases(list.toString(), missingList.toString()));
    }

    /**
     * An existing file that is neither a folder nor a case list is an
     * artifact of the launcher or of a test harness: tycho-surefire passes
     * its {@code surefire.properties} as a program argument.
     */
    @Test
    void anExistingFileThatIsNotACaseListIsIgnored(@TempDir Path tmp) throws IOException {
        Path properties = Files.writeString(tmp.resolve("surefire.properties"), "testclass=x\n",
                StandardCharsets.UTF_8);
        Path caseDir = Files.createDirectories(tmp.resolve("case"));

        assertEquals(List.of(), cases(properties.toString()));
        assertEquals(List.of(caseDir), cases(properties.toString(), caseDir.toString()));
    }

    /**
     * The application arguments of the SWTBot harness as tycho-surefire
     * launches it (its {@code -application} and {@code -product} are consumed
     * before them; the run log of the UI suite prints the whole command line):
     * only the case folder of {@code appArgLine}, and no case without one.
     */
    @Test
    void theApplicationArgumentsOfTheUiHarnessGiveOnlyItsCase(@TempDir Path tmp) throws IOException {
        Path properties = Files.writeString(tmp.resolve("surefire.properties"), "testclass=x\n",
                StandardCharsets.UTF_8);
        Path caseDir = Files.createDirectories(tmp.resolve("test_case_copy"));
        String[] args = { "-testproperties", properties.toString(), "-testApplication",
                "org.eclipse.e4.ui.workbench.swt.E4Application", "-nouithread", caseDir.toString() };

        CaseArguments parsed = CaseArguments.parse(args);
        assertEquals(List.of(caseDir), parsed.casePaths());
        assertTrue(parsed.invalidCasePath().isEmpty());
        assertEquals(List.of(), cases(Arrays.copyOf(args, args.length - 1)), "an empty case.dir: no case");
    }

    /**
     * The e4 workbench reads its options from the application arguments and
     * leaves them there: their values are never cases, whether they exist or
     * not. Matched ignoring case, like Equinox.
     */
    @Test
    void theValuesOfTheE4OptionsAreIgnored(@TempDir Path tmp) throws IOException {
        Path caseDir = Files.createDirectories(tmp.resolve("case"));
        String[][] options = { { "-applicationXMI", "iped.rcp.app/Application.e4xmi" },
                { "-applicationCSS", "platform:/plugin/iped.rcp.app/css/default.css" },
                { "-applicationCSSResources", "platform:/plugin/iped.rcp.app/images/" },
                { "-cssTheme", "org.eclipse.e4.ui.css.theme.e4_dark" },
                { "-lifeCycleURI", "bundleclass://iped.rcp.app/iped.rcp.app.LifeCycle" },
                { "-presentationURI", "bundleclass://org.eclipse.e4.ui.workbench.swt/x.PartRenderingEngine" },
                { "-rendererFactoryUri", "bundleclass://org.eclipse.e4.ui.workbench.renderers.swt/x.Factory" },
                { "-modelResourceHandler", "bundleclass://org.eclipse.e4.ui.workbench/x.ResourceHandler" },
                { "-persistState", "false" }, { "-perspective", "iped.rcp.app.perspective.main" },
                { "-timeout", "600" }, { "-testApplication", "iped.rcp.app.product" },
                // an existing value too: never opened as a case
                { "-testproperties", caseDir.toString() } };
        for (String[] option : options) {
            String name = option[0];
            assertEquals(List.of(), cases(name, option[1]), name);
            Path other = Files.createDirectories(tmp.resolve("after" + name));
            assertEquals(List.of(other), cases(name, option[1], other.toString()), name);
            assertEquals(List.of(other), cases(name.toUpperCase(Locale.ROOT), option[1], other.toString()), name);
        }

        // -showLocation takes the next argument as its value only when it has no '-', as e4 reads it
        assertEquals(List.of(caseDir), cases("-showLocation", "IPED", caseDir.toString()));
        Path dashed = Files.createDirectories(tmp.resolve("my-case"));
        assertEquals(List.of(dashed), cases("-showLocation", dashed.toString()));
    }

    @Test
    void otherOptionsAreFlags(@TempDir Path tmp) throws IOException {
        Path caseDir = Files.createDirectories(tmp.resolve("case"));
        Path missing = tmp.resolve("missing");

        // flags of e4 and of the legacy UI: the argument after them is still a case
        assertEquals(List.of(caseDir), cases("-clearPersistedState", caseDir.toString()));
        assertEquals(List.of(caseDir), cases("--nologfile", caseDir.toString()));
        // the value of an option unknown here becomes a case that fails loudly, never a hidden case
        assertEquals(List.of(missing), cases("-unknownOption", missing.toString()));
        // an option value is never the next option, -multicases included
        assertEquals(List.of(caseDir), cases("-persistState", CaseArguments.MULTICASES_ARG, caseDir.toString()));
        // -multicases without a value, at the end, is ignored as before
        assertEquals(List.of(caseDir), cases(caseDir.toString(), CaseArguments.MULTICASES_ARG));
    }

    /**
     * A case argument that is not even a valid path on this system cannot
     * exist: kept apart, so the boot fails with the "not available" text
     * naming it as given, while the valid ones are still parsed. A NUL
     * character is invalid on every system; the reserved characters of
     * Windows only there.
     */
    @Test
    void aCaseArgumentThatIsNotAPathIsKeptApart(@TempDir Path tmp) throws IOException {
        Path caseDir = Files.createDirectories(tmp.resolve("case"));
        String notAPath = "case\u0000name";

        CaseArguments parsed = CaseArguments.parse(new String[] { notAPath, caseDir.toString() });
        assertEquals(Optional.of(notAPath), parsed.invalidCasePath());
        assertEquals(List.of(caseDir), parsed.casePaths());
        assertEquals(Optional.of(notAPath),
                CaseArguments.parse(new String[] { CaseArguments.MULTICASES_ARG, notAPath }).invalidCasePath());
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            String reserved = tmp + File.separator + "case?";
            assertEquals(Optional.of(reserved), CaseArguments.parse(new String[] { reserved }).invalidCasePath());
        }

        assumeCatalogs();
        String text = CaseOpenMessages.unavailable(notAPath);
        assertEquals(Messages.getString("OpenCase.recent.unavailable", (Object) notAPath), text);
        assertFalse(text.startsWith("!"), text);
    }

    @Test
    void noArgumentsGiveNoCase() {
        assertEquals(List.of(), CaseArguments.parse(null).casePaths());
        assertEquals(List.of(), cases());
        assertTrue(CaseArguments.parse(null).invalidCasePath().isEmpty());
    }
}
