package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.IPEDSource;
import iped.exception.IPEDException;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException.Reason;
import iped.rcp.tests.parity.UiLocale;

/**
 * Feature 005 (US2, SC-007): the Open Case and Recent Cases dialogs explain a
 * failed open in the UI language ({@link CaseOpenMessages}). Each known failure
 * of the session service maps to its own catalog text naming the path; any
 * other failure gets the generic text followed by the summary of the
 * underlying failure. Since T147 (PG-15) the same text is the error dialog of
 * a case given at startup, and no text carries an exception class name or the
 * technical English message of the session service: both stay in the log.
 * Expectations are built with {@link Messages} itself, so the test holds in
 * any JVM locale, except the startup test, which runs in pt-BR and in English
 * and reads each catalog itself.
 */
class CaseOpenMessagesTest {

    @BeforeAll
    static void catalogsAvailable() {
        assumeTrue(!Messages.getString("OpenCase.error.failed").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    @Test
    void serviceFailuresGetTheirOwnLocalizedText(@TempDir Path tmp) throws Exception {
        ICaseSessionManager sessions = new CaseSessionService();
        Path missing = tmp.resolve("unplugged-drive").resolve("case");
        Path emptyFolder = Files.createDirectories(tmp.resolve("empty-mount-point"));
        Path badList = Files.writeString(tmp.resolve("cases.txt"), emptyFolder + "\n", StandardCharsets.UTF_8);

        CaseOpenException notFound = assertThrows(CaseOpenException.class,
                () -> sessions.resolveCaseFolders(List.of(missing)));
        assertDescribed(Messages.getString("OpenCase.recent.unavailable", (Object) missing.toString()), notFound);

        CaseOpenException notACase = assertThrows(NotACaseException.class,
                () -> sessions.resolveCaseFolders(List.of(emptyFolder)));
        assertDescribed(Messages.getString("OpenCase.error.notACase", (Object) emptyFolder.toString()), notACase);

        CaseOpenException invalid = assertThrows(CaseOpenException.class,
                () -> sessions.resolveCaseFolders(List.of(badList)));
        assertDescribed(Messages.getString("OpenCase.error.invalidCaseFolder", (Object) emptyFolder.toString()),
                invalid);
    }

    /**
     * T197 (inventory CI-06): among several case paths and in a case list,
     * the session tells a path that does not exist from one that exists and
     * is not a case folder, in the order given. The first is "this case is not
     * available" naming it, as a single case path that is not there; only the
     * second keeps the text of a listed folder that is not a case. Before,
     * both got that text. Since T230 an existing file there gets the text of a
     * listed file that is not a case, which does not call it a folder (before,
     * the folder text). {@code CaseArgumentsTest} checks the command-line
     * formats in pt-BR and English.
     */
    @Test
    void aMissingPathAmongSeveralOrInACaseListIsNotAvailable(@TempDir Path tmp) throws Exception {
        ICaseSessionManager sessions = new CaseSessionService();
        Path caseDir = caseLayout(tmp.resolve("case"));
        Path otherCase = caseLayout(tmp.resolve("other").resolve("case"));
        Path missing = tmp.resolve("unplugged-drive").resolve("case");
        Path emptyFolder = Files.createDirectories(tmp.resolve("empty-mount-point"));
        Path file = Files.writeString(tmp.resolve("notes.dat"), "not a case\n", StandardCharsets.UTF_8);
        String unavailable = Messages.getString("OpenCase.recent.unavailable", (Object) missing.toString());

        for (List<Path> paths : List.of(List.of(caseDir, missing), List.of(missing, caseDir),
                List.of(caseDir, missing, emptyFolder))) {
            assertFailure(Reason.PATH_NOT_FOUND, missing, unavailable, sessions, paths);
        }
        String invalidFolder = Messages.getString("OpenCase.error.invalidCaseFolder", (Object) emptyFolder.toString());
        assertFailure(Reason.INVALID_CASE_FOLDER, emptyFolder, invalidFolder, sessions, List.of(caseDir, emptyFolder));
        assertFailure(Reason.INVALID_CASE_FOLDER, emptyFolder, invalidFolder, sessions, List.of(emptyFolder, missing));
        // T230: a file, a case list next to another case among them, is not called a folder
        Path otherList = caseList(tmp.resolve("other-cases.txt"), caseDir);
        for (Path existingFile : List.of(file, otherList)) {
            String invalidFile = Messages.getString("OpenCase.error.invalidCaseFile", (Object) existingFile.toString());
            assertFailure(Reason.INVALID_CASE_FILE, existingFile, invalidFile, sessions, List.of(caseDir, existingFile));
            assertFailure(Reason.INVALID_CASE_FILE, existingFile, invalidFile, sessions, List.of(existingFile, missing));
        }

        // case lists (comments and blank lines skipped): the first listed path that fails is named
        Path list = caseList(tmp.resolve("cases.txt"), caseDir, missing, emptyFolder);
        assertFailure(Reason.PATH_NOT_FOUND, missing, unavailable, sessions, List.of(list));
        Path onlyMissing = caseList(tmp.resolve("only-missing.txt"), missing);
        assertFailure(Reason.PATH_NOT_FOUND, missing, unavailable, sessions, List.of(onlyMissing));
        Path invalidFirst = caseList(tmp.resolve("invalid-first.txt"), emptyFolder, missing);
        assertFailure(Reason.INVALID_CASE_FOLDER, emptyFolder, invalidFolder, sessions, List.of(invalidFirst));
        Path fileListed = caseList(tmp.resolve("file-listed.txt"), caseDir, file, missing);
        assertFailure(Reason.INVALID_CASE_FILE, file,
                Messages.getString("OpenCase.error.invalidCaseFile", (Object) file.toString()), sessions,
                List.of(fileListed));

        // without a path that fails, the cases resolve in the order given
        assertEquals(List.of(otherCase, caseDir), sessions.resolveCaseFolders(List.of(otherCase, caseDir)));
        assertEquals(List.of(caseDir, otherCase),
                sessions.resolveCaseFolders(List.of(caseList(tmp.resolve("good.txt"), caseDir, otherCase))));
    }

    /**
     * T230 (inventory CI-06): a line of a case list that is not even a valid
     * path on this system (a NUL character on every system; a reserved
     * character such as {@code ?} or {@code |} on Windows) names a case that
     * cannot exist. It fails as "this case is not available" naming the line
     * as written (trimmed), like a case path given at startup that is not a
     * valid path (T177). Before, it failed without a path, and the text was
     * the generic failure one, which named nothing.
     */
    @Test
    void aCaseListLineThatIsNotAValidPathIsNamedAsWritten(@TempDir Path tmp) throws Exception {
        ICaseSessionManager sessions = new CaseSessionService();
        Path caseDir = caseLayout(tmp.resolve("case"));
        List<String> lines = new ArrayList<>(List.of("case\u0000name"));
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            lines.add(tmp.resolve("unplugged-drive") + File.separator + "case?");
            lines.add("relative|case");
        }
        String generic = Messages.getString("OpenCase.error.failed");
        for (String line : lines) {
            Path list = Files.writeString(tmp.resolve("invalid-line.txt"), "# cases\n" + caseDir + "\n  " + line + "  \n",
                    StandardCharsets.UTF_8);
            CaseOpenException failure = assertThrows(CaseOpenException.class,
                    () -> sessions.resolveCaseFolders(List.of(list)), line);
            assertEquals(Reason.PATH_NOT_FOUND, failure.getReason(), line);
            assertNull(failure.getPath(), line);
            assertEquals(line, failure.getShownPath(), line);
            assertDescribed(Messages.getString("OpenCase.recent.unavailable", (Object) line), failure);
            assertNotEquals(generic, CaseOpenMessages.describe(failure), line);
        }
    }

    private static void assertFailure(Reason reason, Path path, String text, ICaseSessionManager sessions,
            List<Path> paths) {
        CaseOpenException failure = assertThrows(CaseOpenException.class, () -> sessions.resolveCaseFolders(paths),
                paths.toString());
        assertEquals(reason, failure.getReason(), paths.toString());
        assertEquals(path, failure.getPath(), paths.toString());
        assertDescribed(text, failure);
    }

    /** A UTF-8 case list of {@code cases}, one per line, after a comment and a blank line. */
    private static Path caseList(Path file, Path... cases) throws IOException {
        StringBuilder text = new StringBuilder("# cases\n\n");
        for (Path caseDir : cases) {
            text.append(caseDir).append('\n');
        }
        return Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    /** A folder with the layout the engine checks for a case folder ({@link IPEDSource#checkIfIsCaseFolder}). */
    private static Path caseLayout(Path folder) throws IOException {
        Path module = folder.resolve(IPEDSource.MODULE_DIR);
        for (String dir : List.of(IPEDSource.INDEX_DIR, IPEDSource.LIB_DIR, IPEDSource.DATA_DIR)) {
            Files.createDirectories(module.resolve(dir));
        }
        return folder;
    }

    @Test
    void failuresWithADedicatedTextAndACause() {
        Path list = Path.of("cases.txt").toAbsolutePath();
        String unreadableText = Messages.getString("OpenCase.error.unreadableList", (Object) list.toString());
        // the message of the cause is only the path the text names, and its
        // class (the only hint of the reason) stays in the log (T147): its
        // reason comes from the catalog, after the text
        CaseOpenException denied = new CaseOpenException(Reason.UNREADABLE_CASE_LIST, list,
                "Error reading multicase list: " + list, new AccessDeniedException(list.toString()));
        assertDescribed(Messages.getString("OpenCase.error.cause", unreadableText,
                Messages.getString("ErrorSummary.accessDenied")), denied);
        // a cause with a reason of its own is summarized after the text
        CaseOpenException locked = new CaseOpenException(Reason.UNREADABLE_CASE_LIST, list,
                "Error reading multicase list: " + list,
                new FileSystemException(list.toString(), null, "The file is in use by another process"));
        assertDescribed(Messages.getString("OpenCase.error.cause", unreadableText,
                list + ": The file is in use by another process"), locked);
        // without a cause, the text alone (never the technical message)
        assertDescribed(unreadableText, new CaseOpenException(Reason.UNREADABLE_CASE_LIST, list,
                "Error reading multicase list: " + list));

        // the engine's message is already localized and names the image
        String engineMessage = "Image Not Found: " + Path.of("evidence.E01").toAbsolutePath();
        CaseOpenException evidence = new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, null,
                "Evidence image check failed: " + engineMessage, new IPEDException(engineMessage));
        assertDescribed(Messages.getString("OpenCase.error.evidenceNotFound", (Object) engineMessage), evidence);
    }

    /**
     * The usual missing-evidence failure: the IPEDSource constructor can
     * neither find nor relocate an image of the case (unplugged evidence
     * drive) and, never asking the user here, throws a plain
     * RuntimeException with an English message naming the image. The
     * session service passes the image as the path, and the text names it
     * after the engine's own localized label. The same wrapping covers each
     * case of a multicase (the failure of its loading task).
     * NearLiveProcessingTest checks it against a real case.
     */
    @Test
    void anImageTheEngineCannotFindWhileLoadingIsMissingEvidence() {
        Path image = Path.of("unplugged-drive", "ev", "disk.E01").toAbsolutePath();
        RuntimeException engine = new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND + image);

        CaseOpenException failure = CaseSessionService.openFailure(engine);
        assertEquals(Reason.EVIDENCE_NOT_FOUND, failure.getReason());
        assertEquals(image, failure.getPath());
        assertSame(engine, failure.getCause());
        String label = Messages.getString("iped-engine-messages", "IPEDSource.ImageNotFound");
        assertFalse(label.startsWith("!"), "engine catalog not found: " + label);
        assertDescribed(Messages.getString("OpenCase.error.evidenceNotFound", (Object) (label + image)), failure);

        // only that engine failure: other load failures keep the generic text
        Reason other = CaseSessionService.openFailure(new RuntimeException("Index not found: " + image)).getReason();
        assertEquals(Reason.LOAD_FAILED, other);
        assertNull(CaseSessionService.missingImage(new IllegalStateException(engine.getMessage())));
        assertNull(CaseSessionService.missingImage(new RuntimeException((String) null)));
        assertNull(CaseSessionService.missingImage(new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND)));
    }

    /**
     * Any other failure: the generic text, then the summary of the underlying
     * failure (T147: its most specific message, without class names; before
     * it, the technical message of the session service or the exception type
     * and message), or the generic text alone when there is nothing to add.
     */
    @Test
    void otherFailuresGetTheGenericTextWithTheSummaryOfTheirCause() {
        String generic = Messages.getString("OpenCase.error.failed");

        CaseOpenException loadFailed = new CaseOpenException("Error opening case: Index not found",
                new IllegalStateException("Index not found"));
        assertDescribed(Messages.getString("OpenCase.error.cause", generic, "Index not found"), loadFailed);

        // the engine wraps the I/O failure: Error opening case: java.lang.RuntimeException: java.io.IOException: ...
        CaseOpenException wrapped = CaseSessionService
                .openFailure(new RuntimeException(new IOException("read past EOF: segments_3")));
        assertDescribed(Messages.getString("OpenCase.error.cause", generic, "read past EOF: segments_3"), wrapped);

        IllegalStateException unexpected = new IllegalStateException("A case session is already OPENING");
        assertDescribed(Messages.getString("OpenCase.error.cause", generic, "A case session is already OPENING"),
                unexpected);

        // a file system failure without a reason (the JDK gives the path
        // alone): the path and the reason from the catalog
        Path index = Path.of("case", "iped", "index").toAbsolutePath();
        CaseOpenException denied = CaseSessionService
                .openFailure(new RuntimeException(new AccessDeniedException(index.toString())));
        assertDescribed(Messages.getString("OpenCase.error.cause", generic,
                index + ": " + Messages.getString("ErrorSummary.accessDenied")), denied);

        // nothing to summarize: an interruption, a cause without a message
        assertDescribed(generic, new CaseOpenException("Case opening interrupted", new InterruptedException()));
        assertDescribed(generic, CaseSessionService.openFailure(new NullPointerException()));

        // a known kind without the path its text needs falls back to the generic text
        NotACaseException pathless = new NotACaseException("No case folders found under: somewhere");
        assertDescribed(generic, pathless);
    }

    /**
     * T147 (PG-15): the error dialog of a case given at startup
     * ({@code LifeCycle}) shows {@link CaseOpenMessages#describe} in the UI
     * language, in pt-BR and in English: catalog text, no raw key, no class
     * name, no technical message. The failures of the startup shapes: a
     * {@code -multicases} path that does not exist (since T177 a bare case
     * path that does not exist fails the same way, {@code CaseArgumentsTest}),
     * a folder without a case and a case the engine cannot load.
     */
    @Test
    void startupFailuresAreExplainedInTheUiLanguage(@TempDir Path tmp) throws Throwable {
        ICaseSessionManager sessions = new CaseSessionService();
        Path missing = tmp.resolve("unplugged-drive").resolve("case");
        Path emptyFolder = Files.createDirectories(tmp.resolve("empty-mount-point"));
        CaseOpenException notFound = assertThrows(CaseOpenException.class,
                () -> sessions.resolveCaseFolders(List.of(missing)));
        CaseOpenException notACase = assertThrows(NotACaseException.class,
                () -> sessions.resolveCaseFolders(List.of(emptyFolder)));
        CaseOpenException loadFailed = CaseSessionService
                .openFailure(new RuntimeException(new IOException("read past EOF: segments_3")));
        Path index = tmp.resolve("case").resolve("iped").resolve("index");
        CaseOpenException denied = CaseSessionService
                .openFailure(new RuntimeException(new AccessDeniedException(index.toString())));

        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                assertDescribed(UiLocale.format(catalog, "OpenCase.recent.unavailable", missing.toString()), notFound);
                assertDescribed(UiLocale.format(catalog, "OpenCase.error.notACase", emptyFolder.toString()),
                        notACase);
                assertDescribed(UiLocale.format(catalog, "OpenCase.error.cause",
                        catalog.getProperty("OpenCase.error.failed"), "read past EOF: segments_3"), loadFailed);
                // the reason of a file system failure without one, in the UI language
                assertDescribed(UiLocale.format(catalog, "OpenCase.error.cause",
                        catalog.getProperty("OpenCase.error.failed"),
                        index + ": " + catalog.getProperty("ErrorSummary.accessDenied")), denied);
                assertFalse(Messages.getString("AppLifeCycle.openError.title").startsWith("!"), "dialog title");
                assertEquals(catalog.getProperty("AppLifeCycle.openError.title"),
                        Messages.getString("AppLifeCycle.openError.title"));
            });
        }
    }

    /**
     * Task T125 (divergence DV-109): a case refused because a data source
     * container is missing and was not relocated — the question cancelled, no
     * resolver, or read-only media — is explained in the UI language, in pt-BR
     * and in English: the missing-evidence text naming the container with the
     * line of the question ({@code SelectImage.ImageNotFound} of the legacy
     * catalog and the normalized location), and on read-only media its own
     * text, which says why the new location cannot be recorded.
     */
    @Test
    void aMovedContainerThatWasNotRelocatedIsExplainedInTheUiLanguage(@TempDir Path tmp) throws Throwable {
        Path recorded = tmp.resolve("case").resolve("..").resolve("phone.ufdr");
        MovedDataSources.Missing container = new MovedDataSources.Missing(
                Files.createDirectories(tmp.resolve("case").resolve("iped").resolve("data")).getParent().toFile(),
                recorded, recorded.toString(), "iped.engine.io.UFDRInputStreamFactory");
        CaseOpenException noResolver = assertThrows(CaseOpenException.class,
                () -> MovedDataSources.relocate(List.of(container), null));
        CaseOpenException cancelled = assertThrows(CaseOpenException.class,
                () -> MovedDataSources.relocate(List.of(container), (missing, selection) -> null));
        CaseOpenException readOnly = new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, container.shown(),
                "Data source container not found and not relocated (NOT_RECORDABLE): " + recorded,
                new MovedDataSources.NotRelocated(MovedDataSources.NotRelocated.Why.NOT_RECORDABLE, null));

        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties desktop = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                String line = UiLocale.catalog("iped-utils-messages", locale).getProperty("SelectImage.ImageNotFound")
                        + recorded.toAbsolutePath().normalize();
                assertDescribed(UiLocale.format(desktop, "OpenCase.error.evidenceNotFound", line), noResolver);
                assertDescribed(UiLocale.format(desktop, "OpenCase.error.evidenceNotFound", line), cancelled);
                assertDescribed(UiLocale.format(desktop, "OpenCase.error.movedSourceReadOnly", line), readOnly);
                assertNotEquals(CaseOpenMessages.describe(cancelled), CaseOpenMessages.describe(readOnly));
            });
        }
    }

    /**
     * Task T209 (divergence DV-141): a case refused because its Sleuthkit
     * image is missing and was not relocated is explained in the UI language,
     * in pt-BR and in English: without a resolver, the text of before (the
     * engine's label of a missing image and the path it named); the question
     * cancelled, the missing-evidence text naming the image with the line of
     * the question; read-only media, the text that says why the new paths
     * cannot be recorded; a missing segment of the file chosen, the
     * missing-evidence text with the engine's label of a missing segment
     * ({@code IPEDSource.ImgFragNotFound}) and the segment.
     */
    @Test
    void aMovedImageThatWasNotRelocatedIsExplainedInTheUiLanguage(@TempDir Path tmp) throws Throwable {
        File caseDir = Files.createDirectories(tmp.resolve("case")).toFile();
        String recorded = tmp.resolve("evidence").resolve(".").resolve("t209.001").toString();
        Path shown = Path.of(recorded).toAbsolutePath().normalize();
        RuntimeException engine = new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND + recorded);
        MissingImageException noResolver = new MissingImageException(caseDir, engine);
        CaseOpenException cancelled = new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, shown,
                "Sleuthkit image not found and not relocated (CANCELLED): " + recorded,
                new MovedDataSources.NotRelocated(MovedDataSources.NotRelocated.Why.CANCELLED, engine));
        CaseOpenException readOnly = new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, shown,
                "Sleuthkit image not found and not relocated (NOT_RECORDABLE): " + recorded,
                new MovedDataSources.NotRelocated(MovedDataSources.NotRelocated.Why.NOT_RECORDABLE, engine));
        Path segment = tmp.resolve("moved").resolve("t209-renamed.002");
        CaseOpenException segmentMissing = new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, segment,
                "Sleuthkit image " + recorded + " not relocated: Image segment not found: " + segment,
                new MovedDataSources.NotRelocated(MovedDataSources.NotRelocated.Why.SEGMENT_MISSING, null));

        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties desktop = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                Properties engineCatalog = UiLocale.catalog("iped-engine-messages", locale);
                String before = engineCatalog.getProperty("IPEDSource.ImageNotFound") + Path.of(recorded);
                assertDescribed(UiLocale.format(desktop, "OpenCase.error.evidenceNotFound", before), noResolver);
                String line = UiLocale.catalog("iped-utils-messages", locale).getProperty("SelectImage.ImageNotFound")
                        + shown;
                assertDescribed(UiLocale.format(desktop, "OpenCase.error.evidenceNotFound", line), cancelled);
                assertDescribed(UiLocale.format(desktop, "OpenCase.error.movedSourceReadOnly", line), readOnly);
                String segmentLine = engineCatalog.getProperty("IPEDSource.ImgFragNotFound") + segment;
                assertDescribed(UiLocale.format(desktop, "OpenCase.error.evidenceNotFound", segmentLine),
                        segmentMissing);
                assertEquals(segmentLine, MovedDataSources.segmentText(segment));
            });
        }
    }

    private static void assertDescribed(String expected, Throwable error) {
        String text = CaseOpenMessages.describe(error);
        assertEquals(expected, text, "text shown for " + error);
        assertFalse(text.startsWith("!"), "raw catalog key: " + text);
        for (Throwable t = error; t != null; t = t.getCause()) {
            assertFalse(text.contains(t.getClass().getSimpleName()), "exception class name shown: " + text);
        }
        if (error instanceof CaseOpenException) {
            assertFalse(text.contains(error.getMessage()), "technical message shown: " + text);
        }
    }
}
