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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
 * harness) and the values of the e4 and harness options stay ignored. Every
 * path is temporary or does not exist.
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
     * of the session; a case that exists, and several cases, go to the
     * session (a missing one among several is task T197).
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
        assertEquals(Optional.empty(),
                CaseArguments.parse(new String[] { existing.toString(), missing.toString() }).missingCasePath());
        assertEquals(Optional.empty(), CaseArguments.parse(new String[0]).missingCasePath());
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
