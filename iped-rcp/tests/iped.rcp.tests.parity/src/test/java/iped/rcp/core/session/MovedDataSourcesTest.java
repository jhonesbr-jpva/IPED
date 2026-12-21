package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.task.index.IndexItem;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException.Reason;
import iped.rcp.core.session.IMovedDataSourceResolver.Selection;
import iped.rcp.core.session.MovedDataSources.Missing;
import iped.rcp.core.session.MovedDataSources.NotRelocated;
import iped.rcp.tests.parity.ReadOnlyFolder;
import iped.rcp.tests.parity.UiLocale;
import iped.utils.FileInputStreamFactory;

/**
 * Task T125 (inventory CI-01; DV-109, DV-110): the rules of the moved data
 * source containers without a case on disk. The mapping is written and read as
 * the private {@code saveDataSourcePath} and {@code loadDataSourcePath} of the
 * engine's {@code IndexItem} do (called by reflection: same bytes, same
 * locations); the texts of the question are the legacy ones of
 * {@code SelectImagePathWithDialog} in the UI language; and the open-time
 * decision ({@code MovedDataSources.relocate}) asks once per container, asks
 * again when the answer does not exist, refuses on read-only media without
 * asking, and writes nothing when the case is refused. The case-based legs
 * (detection in a processed case, the engine reading the mapping in a headless
 * JVM, the multicase) are in {@code MovedDataSourceCaseTest}.
 */
class MovedDataSourcesTest {

    private static final String DECODER = FileInputStreamFactory.class.getName();

    @BeforeAll
    static void catalogsAvailable() {
        assumeTrue(!Messages.getString("OpenCase.error.failed").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    /** The extension of the legacy {@code ImageFilter}: the last dot within the last five characters. */
    @Test
    void theFileChooserFiltersOnTheExtensionOfTheLegacyFilter() {
        assertEquals(".ufdr", MovedDataSources.filterExtension(Path.of("ev", "phone.UFDR")));
        assertEquals(".ad1", MovedDataSources.filterExtension(Path.of("ev", "image.ad1")));
        assertEquals(".e01", MovedDataSources.filterExtension(Path.of("ev", "disk.v2.E01")));
        assertEquals(".json", MovedDataSources.filterExtension(Path.of("ev", "export.json")));
        // a folder without an extension, an extension too long, a lone dot
        assertNull(MovedDataSources.filterExtension(Path.of("ev", "evidence")));
        assertNull(MovedDataSources.filterExtension(Path.of("ev", "export.backup")));
        assertNull(MovedDataSources.filterExtension(Path.of("ev", "evidence.")));
    }

    /**
     * The warning and the chooser title are the legacy texts of the
     * {@code iped-utils-messages} catalogs, in the UI language; the German
     * title gets the space its catalog lacks.
     */
    @Test
    void theQuestionUsesTheLegacyTextsInTheUiLanguage(@TempDir Path tmp) throws Throwable {
        Path missing = tmp.resolve("case").resolve("..").resolve("phone.ufdr");
        Path shown = missing.toAbsolutePath().normalize();
        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH, Locale.forLanguageTag("de-DE"))) {
            UiLocale.run(locale, () -> {
                Properties utils = UiLocale.catalog("iped-utils-messages", locale);
                assertEquals(utils.getProperty("SelectImage.ImageNotFound") + shown,
                        MovedDataSources.warningText(missing));
                String label = utils.getProperty("SelectImage.NewImgPath");
                String expected = label.endsWith(" ") ? label + "phone.ufdr" : label + " phone.ufdr";
                assertEquals(expected, MovedDataSources.chooserTitle(missing));
                Properties desktop = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                for (String key : List.of("OpenCase.movedSource.title", "OpenCase.movedSource.file",
                        "OpenCase.movedSource.folder", "Cancel")) {
                    assertEquals(desktop.getProperty(key), Messages.getString(key), key);
                }
            });
        }
        // the German catalog has no space after its label: the title adds one
        UiLocale.run(Locale.forLanguageTag("de-DE"), () -> assertTrue(
                MovedDataSources.chooserTitle(missing).endsWith(" phone.ufdr"), MovedDataSources.chooserTitle(missing)));
    }

    /**
     * The mapping file the RCP writes is the one the legacy UI writes, byte for
     * byte: alone, and merged into a mapping that already holds another
     * container. The engine's reading of it gives the new location.
     */
    @Test
    void theMappingIsWrittenAndReadAsTheLegacyUiDoes(@TempDir Path tmp) throws Exception {
        File moduleDir = moduleDir(tmp.resolve("case"));
        Path evidence = Files.createDirectories(tmp.resolve("evidence-moved"));
        Path key = tmp.resolve("case").resolve("..").resolve("evidence");
        Path mapping = moduleDir.toPath().resolve(MovedDataSources.MAPPING_FILE);

        for (String before : new String[] { null, "C:\\old\\phone.ufdr = ..\\phone-moved.ufdr\r\n" }) {
            byte[] rcp = written(mapping, before, () -> MovedDataSources.record(moduleDir, key.toString(), evidence));
            byte[] legacy = written(mapping, before, () -> legacySave(moduleDir, key, evidence));
            assertArrayEquals(legacy, rcp, () -> "RCP mapping:\n" + new String(rcp, StandardCharsets.UTF_8)
                    + "\nlegacy mapping:\n" + new String(legacy, StandardCharsets.UTF_8));
        }
        String text = new String(Files.readAllBytes(mapping), StandardCharsets.UTF_8);
        assertTrue(text.contains(key + " = " + Path.of("..", "evidence-moved")), text);

        Path mapped = MovedDataSources.mappedLocation(moduleDir, key.toString());
        assertEquals(legacyLoad(moduleDir, key), mapped);
        assertEquals(evidence.normalize(), mapped.normalize());
        assertNull(MovedDataSources.mappedLocation(moduleDir, tmp.resolve("other").toString()));
    }

    /** On Windows a location on another drive is recorded absolute, as the legacy UI records it. */
    @Test
    void aLocationOnAnotherRootIsRecordedAbsolute(@TempDir Path tmp) throws Exception {
        assumeTrue(File.separatorChar == '\\', "only Windows has more than one root");
        File moduleDir = moduleDir(tmp.resolve("case"));
        String drive = tmp.getRoot().toString().toUpperCase(Locale.ROOT).startsWith("Q") ? "R:\\" : "Q:\\";
        Path elsewhere = Path.of(drive, "moved", "phone.ufdr");
        Path key = tmp.resolve("phone.ufdr");
        Path mapping = moduleDir.toPath().resolve(MovedDataSources.MAPPING_FILE);
        byte[] rcp = written(mapping, null, () -> MovedDataSources.record(moduleDir, key.toString(), elsewhere));
        byte[] legacy = written(mapping, null, () -> legacySave(moduleDir, key, elsewhere));
        assertArrayEquals(legacy, rcp);
        assertTrue(new String(rcp, StandardCharsets.UTF_8).contains(" = " + elsewhere), new String(rcp,
                StandardCharsets.UTF_8));
    }

    /** No resolver (the harness): the refusal of DV-109, naming the container, and nothing written. */
    @Test
    void withoutAResolverAMovedContainerRefusesTheCase(@TempDir Path tmp) throws Exception {
        Missing container = missing(tmp, "case", "evidence");
        CaseOpenException refusal = assertThrows(CaseOpenException.class,
                () -> MovedDataSources.relocate(List.of(container), null));
        assertRefusal(refusal, container, NotRelocated.Why.NO_RESOLVER);
        assertFalse(Files.exists(mappingOf(container)));
    }

    /** Cancel: asked once, about the normalized location, files and folders allowed; refused, nothing written. */
    @Test
    void cancellingTheQuestionRefusesTheCase(@TempDir Path tmp) throws Exception {
        Missing container = missing(tmp, "case", "evidence");
        Answers answers = new Answers((Path) null);
        CaseOpenException refusal = assertThrows(CaseOpenException.class,
                () -> MovedDataSources.relocate(List.of(container), answers));
        assertRefusal(refusal, container, NotRelocated.Why.CANCELLED);
        assertEquals(List.of(container.shown() + " " + Selection.FILE_OR_FOLDER), answers.asked);
        assertFalse(Files.exists(mappingOf(container)));
    }

    /** An answer that does not exist is asked again (the engine would ask by Swing); the existing one is recorded. */
    @Test
    void anAnswerThatDoesNotExistIsAskedAgain(@TempDir Path tmp) throws Exception {
        Missing container = missing(tmp, "case", "evidence");
        Path moved = Files.createDirectories(tmp.resolve("evidence-moved"));
        Answers answers = new Answers(tmp.resolve("nowhere"), moved);
        MovedDataSources.relocate(List.of(container), answers);
        assertEquals(2, answers.asked.size());
        assertEquals(moved, MovedDataSources.mappedLocation(container.moduleDir(), container.key()).normalize());
    }

    /**
     * A multicase: two cases referring to the same container are asked once
     * and each records it under its own key; two containers are asked in
     * order, and a cancel of the second writes nothing in either case.
     */
    @Test
    void eachContainerIsAskedOnceAndNothingIsWrittenOnARefusal(@TempDir Path tmp) throws Exception {
        Path shared = tmp.resolve("evidence");
        Missing inFirst = missing(tmp, "first", "evidence");
        Missing inSecond = new Missing(moduleDir(tmp.resolve("second")),
                tmp.resolve("second").resolve("..").resolve("evidence"),
                tmp.resolve("second").resolve("..").resolve("evidence").toString(), DECODER);
        assertEquals(inFirst.shown(), inSecond.shown());
        Path moved = Files.createDirectories(tmp.resolve("evidence-moved"));
        Answers once = new Answers(moved);
        MovedDataSources.relocate(List.of(inFirst, inSecond), once);
        assertEquals(List.of(shared.toAbsolutePath().normalize() + " " + Selection.FILE_OR_FOLDER), once.asked);
        for (Missing container : List.of(inFirst, inSecond)) {
            assertEquals(moved, MovedDataSources.mappedLocation(container.moduleDir(), container.key()).normalize());
        }

        Missing first = missing(tmp, "third", "phone.ufdr");
        Missing second = missing(tmp, "third", "image.ad1");
        Answers cancelSecond = new Answers(Files.createFile(tmp.resolve("phone-moved.ufdr")), null);
        CaseOpenException refusal = assertThrows(CaseOpenException.class,
                () -> MovedDataSources.relocate(List.of(first, second), cancelSecond));
        assertRefusal(refusal, second, NotRelocated.Why.CANCELLED);
        assertEquals(2, cancelSecond.asked.size());
        assertFalse(Files.exists(mappingOf(first)), "a refused open writes no mapping");
    }

    /**
     * Read-only media: the mapping cannot be recorded, so nothing is asked and
     * the case is refused with its own text; a writable case is not asked
     * either when another case of the multicase is read-only.
     */
    @Test
    void onReadOnlyMediaNothingIsAskedAndTheCaseIsRefused(@TempDir Path tmp) throws Exception {
        Missing writable = missing(tmp, "writable", "evidence");
        Missing readOnly = missing(tmp, "readonly", "phone.ufdr");
        assertTrue(MovedDataSources.canRecord(writable.moduleDir()));
        Path data = readOnly.moduleDir().toPath().resolve("data");
        try (ReadOnlyFolder denied = ReadOnlyFolder.deny(data)) {
            assumeTrue(denied.refusesNewFiles(), "this file system lets the test write into a denied folder");
            assertFalse(MovedDataSources.canRecord(readOnly.moduleDir()));
            Answers never = new Answers();
            CaseOpenException refusal = assertThrows(CaseOpenException.class,
                    () -> MovedDataSources.relocate(List.of(writable, readOnly), never));
            assertRefusal(refusal, readOnly, NotRelocated.Why.NOT_RECORDABLE);
            assertEquals(List.of(), never.asked, "nothing is asked on read-only media");
        }
        assertFalse(Files.exists(mappingOf(writable)));
        assertFalse(Files.exists(mappingOf(readOnly)));
    }

    /**
     * Task T264 (inventory CI-01): the open entries log at INFO, without the
     * stack, only the refusal that the user's Cancel causes (the refusals of
     * {@code relocate} are checked by {@link #assertRefusal}, the ones of the
     * moved image by {@code MovedImagesTest}); every other failure keeps its
     * WARN (Open Case, Recent Cases) or ERROR (the boot) with the stack: a
     * missing image that is not asked for, the image check after the load, a
     * failed load, a path that is missing or holds no case, a cause that is
     * not the direct one, and anything that is not a {@link CaseOpenException}.
     */
    @Test
    void onlyTheRefusalOfTheUsersCancelIsAnActionOfTheUser(@TempDir Path tmp) throws Exception {
        Path image = tmp.resolve("evidence").resolve("t264.E01");
        NotRelocated cancelled = new NotRelocated(NotRelocated.Why.CANCELLED, null);
        assertTrue(MovedDataSources.cancelledByUser(new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, image,
                "Data source container not found and not relocated (CANCELLED): " + image, cancelled)));

        List<Throwable> failures = List.of(
                // the missing image that is not asked for (no resolver): the refusal of before
                new MissingImageException(tmp.toFile(),
                        new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND + image)),
                CaseSessionService.openFailure(new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND + image)),
                // the image check after the load, with the localized message of the engine
                new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, null, "Evidence image check failed: " + image,
                        new IllegalStateException(image.toString())),
                CaseSessionService.openFailure(new UnsatisfiedLinkError("no tsk_jni")),
                new CaseOpenException(Reason.PATH_NOT_FOUND, tmp.resolve("missing"), "Case path not found"),
                new NotACaseException(tmp, "not a case"),
                // the Cancel deeper than the direct cause, or under another reason
                new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, image, "wrapped", new RuntimeException(cancelled)),
                new CaseOpenException(Reason.LOAD_FAILED, image, "another reason", cancelled),
                new RuntimeException("not a case open failure", cancelled), cancelled);
        for (Throwable failure : failures) {
            assertFalse(MovedDataSources.cancelledByUser(failure), failure.toString());
        }
        assertFalse(MovedDataSources.cancelledByUser(null));
    }

    // ------------------------------------------------------------------

    /** A resolver that gives its answers in order (null = cancel) and records what it was asked. */
    private static final class Answers implements IMovedDataSourceResolver {

        final List<String> asked = Collections.synchronizedList(new ArrayList<>());
        private final List<Path> answers;

        Answers(Path... answers) {
            this.answers = new ArrayList<>(java.util.Arrays.asList(answers));
        }

        @Override
        public Path askNewLocation(Path missing, Selection selection) {
            asked.add(missing + " " + selection);
            if (answers.isEmpty()) {
                throw new AssertionError("unexpected question about " + missing);
            }
            return answers.remove(0);
        }
    }

    private interface Write {
        void run() throws Exception;
    }

    /** The bytes {@code write} leaves in {@code mapping}, starting from {@code before} (null: no file). */
    private static byte[] written(Path mapping, String before, Write write) throws Exception {
        Files.deleteIfExists(mapping);
        if (before != null) {
            Files.write(mapping, before.getBytes(StandardCharsets.UTF_8));
        }
        write.run();
        return Files.readAllBytes(mapping);
    }

    private static void legacySave(File moduleDir, Path oldPath, Path newPath) throws Exception {
        Method save = IndexItem.class.getDeclaredMethod("saveDataSourcePath", File.class, Path.class, Path.class);
        save.setAccessible(true);
        save.invoke(null, moduleDir, oldPath, newPath);
    }

    private static Path legacyLoad(File moduleDir, Path oldPath) throws Exception {
        Method load = IndexItem.class.getDeclaredMethod("loadDataSourcePath", File.class, Path.class);
        load.setAccessible(true);
        return (Path) load.invoke(null, moduleDir, oldPath);
    }

    /** {@code <caseDir>/iped} with its {@code data} folder, as a processed case has. */
    private static File moduleDir(Path caseDir) throws Exception {
        return Files.createDirectories(caseDir.resolve("iped").resolve("data")).getParent().toFile();
    }

    /** A container of case {@code caseName} recorded as {@code ../name}, which does not exist. */
    private static Missing missing(Path tmp, String caseName, String name) throws Exception {
        Path recorded = tmp.resolve(caseName).resolve("..").resolve(name);
        return new Missing(moduleDir(tmp.resolve(caseName)), recorded, recorded.toString(), DECODER);
    }

    private static Path mappingOf(Missing container) {
        return container.moduleDir().toPath().resolve(MovedDataSources.MAPPING_FILE);
    }

    private static void assertRefusal(CaseOpenException refusal, Missing container, NotRelocated.Why why) {
        assertEquals(Reason.EVIDENCE_NOT_FOUND, refusal.getReason());
        assertEquals(container.shown(), refusal.getPath());
        NotRelocated cause = assertInstanceOf(NotRelocated.class, refusal.getCause());
        assertEquals(why, cause.why());
        // T264: only the refusal of the user's Cancel is logged as an action of the user (INFO, no stack)
        assertEquals(why == NotRelocated.Why.CANCELLED, MovedDataSources.cancelledByUser(refusal), why.toString());
    }
}
