package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.IPEDSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException.Reason;
import iped.rcp.core.session.IMovedDataSourceResolver.Selection;
import iped.rcp.core.session.MovedDataSources.ImagePaths;
import iped.rcp.core.session.MovedDataSources.ImageQuestions;
import iped.rcp.core.session.MovedDataSources.NotRelocated;
import iped.rcp.core.session.MovedDataSources.SegmentMissing;
import iped.rcp.tests.parity.ReadOnlyFolder;

/**
 * Task T209 (inventory CI-09; DV-141): the rules of the moved Sleuthkit image
 * without a case on disk. The segments are derived as the legacy
 * {@code IPEDSource.askNewImagePath} derives them, checked against a literal
 * copy of its code ({@link #legacySegments}, {@code IPEDSource.java:724-734});
 * the read-only probe is the one of the engine's {@code getWriteableDBPath};
 * and the open-time decision ({@code MovedDataSources.ImageQuestions}) asks for
 * a file only, once per image path, asks again when the answer does not exist
 * or is a folder, refuses on read-only media without asking, keeps the refusal
 * of before without a resolver, and writes nothing of an image it refuses. The
 * {@code sleuth.db} is an in-memory map behind the {@code ImagePaths} seam; the
 * case-based legs (the processed split image, the write read back in a new
 * JVM, the reopen, the multicase) are in {@code MovedImageCaseTest}.
 */
class MovedImagesTest {

    @BeforeAll
    static void catalogsAvailable() {
        assumeTrue(!Messages.getString("OpenCase.error.failed").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    // ------------------------------------------------------------------
    // The segments

    /** An image of one path takes the file chosen, as it is (absolute). */
    @Test
    void anImageOfOnePathTakesTheFileChosen(@TempDir Path tmp) throws Exception {
        Path chosen = Files.createFile(tmp.resolve("renamed.iso"));
        List<String> recorded = List.of("E:\\evidence\\disk.iso");
        assertEquals(List.of(chosen.toFile().getAbsolutePath()), MovedDataSources.segments(recorded, chosen));
        assertEquals(legacySegments(recorded, chosen.toFile()), MovedDataSources.segments(recorded, chosen));
    }

    /**
     * Several segments: the name chosen up to its last dot and the extension
     * of each recorded path, in the recorded order; the same paths as the
     * legacy code, whether the user picks the first segment or another one,
     * renamed or not, and keeping the case of the recorded extensions.
     */
    @Test
    void theSegmentsAreTheOnesOfTheLegacyCode(@TempDir Path tmp) throws Exception {
        Path moved = Files.createDirectories(tmp.resolve("moved").resolve("deeper"));
        for (String name : List.of("renamed.001", "renamed.002", "renamed.003", "disk.E01", "disk.E02")) {
            Files.createFile(moved.resolve(name));
        }
        List<String> raw = List.of("D:\\cases\\t209.001", "D:\\cases\\t209.002", "D:\\cases\\t209.003");
        List<String> expected = List.of(moved.resolve("renamed.001").toString(), moved.resolve("renamed.002").toString(),
                moved.resolve("renamed.003").toString());
        for (String pick : List.of("renamed.001", "renamed.002", "renamed.003")) {
            Path chosen = moved.resolve(pick);
            assertEquals(expected, MovedDataSources.segments(raw, chosen), pick);
            assertEquals(legacySegments(raw, chosen.toFile()), MovedDataSources.segments(raw, chosen), pick);
        }
        // E01 segments, the lower-case name of a case-insensitive chooser
        List<String> ewf = List.of("/mnt/ev/disk.E01", "/mnt/ev/disk.E02");
        Path lower = moved.resolve("disk.e01");
        assumeTrue(Files.exists(lower), "a case-insensitive file system");
        assertEquals(List.of(moved.resolve("disk.E01").toString(), moved.resolve("disk.E02").toString()),
                MovedDataSources.segments(ewf, lower));
        assertEquals(legacySegments(ewf, lower.toFile()), MovedDataSources.segments(ewf, lower));
    }

    /** The first segment that is not there is named, as the legacy code names it. */
    @Test
    void aMissingSegmentIsNamed(@TempDir Path tmp) throws Exception {
        Path moved = Files.createDirectories(tmp.resolve("moved"));
        Files.createFile(moved.resolve("t209.001"));
        Files.createFile(moved.resolve("t209.003"));
        List<String> recorded = List.of("C:\\ev\\t209.001", "C:\\ev\\t209.002", "C:\\ev\\t209.003");
        SegmentMissing missing = assertThrows(SegmentMissing.class,
                () -> MovedDataSources.segments(recorded, moved.resolve("t209.001")));
        assertEquals(moved.resolve("t209.002").toString(), missing.segment());
        IOException legacy = assertThrows(IOException.class,
                () -> legacySegments(recorded, moved.resolve("t209.001").toFile()));
        assertTrue(legacy.getMessage().endsWith(missing.segment()), legacy.getMessage());
    }

    /**
     * Where the legacy code fails with a {@link StringIndexOutOfBoundsException}
     * (a file chosen without a dot), the file chosen is the missing segment; a
     * dot in a folder name and none in the file name gives the path the legacy
     * code derives from the last dot of the whole path, which is not there.
     */
    @Test
    void aFileChosenWithoutAnExtensionIsAMissingSegment(@TempDir Path tmp) throws Exception {
        List<String> recorded = List.of("C:\\ev\\t209.001", "C:\\ev\\t209.002");
        // no dot anywhere in the path (a temporary folder may have one, as a
        // user name with a dot): refused before any file is looked at
        Path noDot = tmp.getRoot().resolve("nodots").resolve("t209");
        SegmentMissing missing = assertThrows(SegmentMissing.class, () -> MovedDataSources.segments(recorded, noDot));
        assertEquals(noDot.toFile().getAbsolutePath(), missing.segment());
        assertThrows(StringIndexOutOfBoundsException.class, () -> legacySegments(recorded, noDot.toFile()));

        Path dotted = Files.createDirectories(tmp.resolve("case.v2"));
        Path inDotted = Files.createFile(dotted.resolve("t209"));
        SegmentMissing derived = assertThrows(SegmentMissing.class,
                () -> MovedDataSources.segments(recorded, inDotted));
        String base = inDotted.toFile().getAbsolutePath();
        assertEquals(base.substring(0, base.lastIndexOf('.')) + ".001", derived.segment());
        IOException legacy = assertThrows(IOException.class, () -> legacySegments(recorded, inDotted.toFile()));
        assertTrue(legacy.getMessage().endsWith(derived.segment()), legacy.getMessage());
    }

    // ------------------------------------------------------------------
    // The read-only probe

    /**
     * The probe of the engine's {@code getWriteableDBPath}: the database must
     * accept appends and its folder a new file.
     */
    @Test
    void theProbeOfTheEngineTellsReadOnlyMedia(@TempDir Path tmp) throws Exception {
        Path caseDir = Files.createDirectories(tmp.resolve("case"));
        Path database = Files.createFile(caseDir.resolve(IPEDSource.SLEUTH_DB));
        assertTrue(MovedDataSources.canRecordImagePaths(database));
        assertFalse(MovedDataSources.canRecordImagePaths(caseDir.resolve("no-such.db")));
        try (ReadOnlyFolder denied = ReadOnlyFolder.deny(caseDir)) {
            assumeTrue(denied.refusesNewFiles(), "this file system lets the test write into a denied folder");
            assertFalse(MovedDataSources.canRecordImagePaths(database), "a case folder that refuses new files");
        }
        assertTrue(MovedDataSources.canRecordImagePaths(database));
        try (ReadOnlyFolder denied = ReadOnlyFolder.deny(database)) {
            assertFalse(MovedDataSources.canRecordImagePaths(database), "a database that refuses writes");
        }
        assertTrue(MovedDataSources.canRecordImagePaths(database));
    }

    // ------------------------------------------------------------------
    // The questions of an open

    /**
     * The question: a file only, about the recorded path normalized; the
     * derived segments written to the image the engine named, and the other
     * images left alone; a case of the same open that names the same image
     * takes the file chosen without a question.
     */
    @Test
    void theImageIsAskedForOnceAndItsSegmentsWritten(@TempDir Path tmp) throws Exception {
        Path moved = segmentsAt(tmp.resolve("moved"), "renamed", ".001", ".002");
        Path caseA = sleuthCase(tmp.resolve("case-a"));
        Path caseB = sleuthCase(tmp.resolve("case-b"));
        String original = tmp.resolve("evidence").resolve(".").resolve("t209.001").toString();
        List<String> recorded = List.of(original, tmp.resolve("evidence").resolve("t209.002").toString());
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseA, 7L, recorded);
        databases.put(caseA, 9L, List.of("C:\\other\\disk.E01"));
        databases.put(caseB, 3L, recorded);
        Answers answers = new Answers(moved.resolve("renamed.001"));
        ImageQuestions questions = new ImageQuestions(databases);

        questions.relocate(missing(caseA, original), answers);
        Path shown = Path.of(original).toAbsolutePath().normalize();
        assertEquals(List.of(shown + " " + Selection.FILE), answers.asked);
        List<String> expected = List.of(moved.resolve("renamed.001").toString(), moved.resolve("renamed.002").toString());
        assertEquals(expected, databases.paths(caseA, 7L));
        assertEquals(List.of("C:\\other\\disk.E01"), databases.paths(caseA, 9L));

        // the same image in another case of the open: the file chosen, no question
        questions.relocate(missing(caseB, original), answers);
        assertEquals(1, answers.asked.size());
        assertEquals(expected, databases.paths(caseB, 3L));
    }

    /** No resolver (the headless harness): the refusal of before, the failure itself, and nothing written. */
    @Test
    void withoutAResolverTheRefusalIsTheOneOfBefore(@TempDir Path tmp) throws Exception {
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String original = tmp.resolve("evidence").resolve("t209.iso").toString();
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(original));
        MissingImageException missing = missing(caseDir, original);
        CaseOpenException refusal = assertThrows(CaseOpenException.class,
                () -> new ImageQuestions(databases).relocate(missing, null));
        assertSame(missing, refusal);
        assertEquals(Reason.EVIDENCE_NOT_FOUND, refusal.getReason());
        assertEquals(Path.of(original), refusal.getPath());
        // T264: the missing image keeps the log of a failure (WARN or ERROR with the stack)
        assertFalse(MovedDataSources.cancelledByUser(refusal));
        assertEquals(List.of(original), databases.paths(caseDir, 1L));
        assertEquals(0, databases.opened, "without a resolver the database is not even read");
        // also on read-only media: the refusal of before, not the read-only one
        try (ReadOnlyFolder denied = ReadOnlyFolder.deny(caseDir)) {
            assertSame(missing, assertThrows(CaseOpenException.class,
                    () -> new ImageQuestions(databases).relocate(missing, null)));
        }
        assertEquals(0, databases.writes);
    }

    /** Cancel: refused with the image and the CANCELLED cause, nothing written. */
    @Test
    void cancellingTheQuestionRefusesTheCase(@TempDir Path tmp) throws Exception {
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String original = tmp.resolve("evidence").resolve("t209.iso").toString();
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(original));
        Answers cancel = new Answers((Path) null);
        CaseOpenException refusal = assertThrows(CaseOpenException.class,
                () -> new ImageQuestions(databases).relocate(missing(caseDir, original), cancel));
        assertRefusal(refusal, Path.of(original).toAbsolutePath().normalize(), NotRelocated.Why.CANCELLED);
        assertEquals(1, cancel.asked.size());
        assertEquals(0, databases.writes);
    }

    /**
     * Two images of a case, the first answered and the second cancelled: the
     * case is refused, the first image keeps the new paths written when it was
     * answered, as in the legacy UI, which writes each image before it asks for
     * the next, and the second keeps the recorded one, so the next open asks
     * for the second only (rules audit of the wave 6 integration: only the
     * refused image has nothing written).
     */
    @Test
    void anImageAnsweredBeforeARefusalStaysRelocated(@TempDir Path tmp) throws Exception {
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String first = tmp.resolve("evidence").resolve("first.iso").toString();
        String second = tmp.resolve("evidence").resolve("second.iso").toString();
        Path moved = Files.createFile(tmp.resolve("first-moved.iso"));
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(first));
        databases.put(caseDir, 2L, List.of(second));
        Answers answers = new Answers(moved, null);
        ImageQuestions questions = new ImageQuestions(databases);

        // the engine names one missing image at each open of the case
        questions.relocate(missing(caseDir, first), answers);
        CaseOpenException refusal = assertThrows(CaseOpenException.class,
                () -> questions.relocate(missing(caseDir, second), answers));

        assertRefusal(refusal, Path.of(second).toAbsolutePath().normalize(), NotRelocated.Why.CANCELLED);
        assertEquals(2, answers.asked.size());
        assertEquals(1, databases.writes);
        assertEquals(List.of(moved.toString()), databases.paths(caseDir, 1L));
        assertEquals(List.of(second), databases.paths(caseDir, 2L));
    }

    /** An answer that does not exist, and then a folder, are asked again; the file is written. */
    @Test
    void anAnswerThatIsNotAFileIsAskedAgain(@TempDir Path tmp) throws Exception {
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String original = tmp.resolve("evidence").resolve("t209.iso").toString();
        Path file = Files.createFile(tmp.resolve("t209-moved.iso"));
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(original));
        Answers answers = new Answers(tmp.resolve("nowhere.iso"), Files.createDirectories(tmp.resolve("a-folder")),
                file);
        new ImageQuestions(databases).relocate(missing(caseDir, original), answers);
        assertEquals(3, answers.asked.size());
        assertEquals(List.of(file.toString()), databases.paths(caseDir, 1L));
    }

    /** A segment that is not there: refused naming it, with the SEGMENT_MISSING cause, nothing written. */
    @Test
    void aMissingSegmentRefusesTheCase(@TempDir Path tmp) throws Exception {
        Path moved = segmentsAt(tmp.resolve("moved"), "t209", ".001");
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String original = tmp.resolve("evidence").resolve("t209.001").toString();
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(original, tmp.resolve("evidence").resolve("t209.002").toString()));
        CaseOpenException refusal = assertThrows(CaseOpenException.class, () -> new ImageQuestions(databases)
                .relocate(missing(caseDir, original), new Answers(moved.resolve("t209.001"))));
        assertRefusal(refusal, moved.resolve("t209.002"), NotRelocated.Why.SEGMENT_MISSING);
        assertEquals(0, databases.writes);
    }

    /** Read-only media: refused without asking and without reading the database. */
    @Test
    void onReadOnlyMediaNothingIsAsked(@TempDir Path tmp) throws Exception {
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String original = tmp.resolve("evidence").resolve("t209.iso").toString();
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(original));
        Answers never = new Answers();
        try (ReadOnlyFolder denied = ReadOnlyFolder.deny(caseDir)) {
            assumeTrue(denied.refusesNewFiles(), "this file system lets the test write into a denied folder");
            CaseOpenException refusal = assertThrows(CaseOpenException.class,
                    () -> new ImageQuestions(databases).relocate(missing(caseDir, original), never));
            assertRefusal(refusal, Path.of(original).toAbsolutePath().normalize(), NotRelocated.Why.NOT_RECORDABLE);
        }
        assertEquals(List.of(), never.asked);
        assertEquals(0, databases.opened);
    }

    /**
     * An image still missing after its new paths were written is refused with
     * the failure itself, never asked again; a failed write refuses with its
     * cause; an image the database does not name keeps the refusal of before.
     */
    @Test
    void theQuestionsNeverLoop(@TempDir Path tmp) throws Exception {
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String original = tmp.resolve("evidence").resolve("t209.iso").toString();
        Path file = Files.createFile(tmp.resolve("t209-moved.iso"));
        // a write that does not reach what the engine reads: the image fails again
        FakeDatabases unchanged = new FakeDatabases();
        unchanged.put(caseDir, 1L, List.of(original));
        unchanged.keepPaths = true;
        Answers answers = new Answers(file);
        ImageQuestions questions = new ImageQuestions(unchanged);
        questions.relocate(missing(caseDir, original), answers);
        assertEquals(1, unchanged.writes);
        MissingImageException again = missing(caseDir, original);
        assertSame(again, assertThrows(CaseOpenException.class, () -> questions.relocate(again, answers)));
        assertEquals(1, answers.asked.size());
        assertEquals(1, unchanged.writes);

        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(original));

        FakeDatabases failing = new FakeDatabases();
        failing.put(caseDir, 1L, List.of(original));
        failing.failWrites = true;
        CaseOpenException refusal = assertThrows(CaseOpenException.class,
                () -> new ImageQuestions(failing).relocate(missing(caseDir, original), new Answers(file)));
        assertRefusal(refusal, Path.of(original).toAbsolutePath().normalize(), NotRelocated.Why.NOT_RECORDABLE);
        assertInstanceOf(IOException.class, refusal.getCause().getCause());

        MissingImageException unknown = missing(caseDir, tmp.resolve("elsewhere.iso").toString());
        assertSame(unknown, assertThrows(CaseOpenException.class,
                () -> new ImageQuestions(databases).relocate(unknown, new Answers())));
    }

    /** A relative recorded path (a portable case) is shown resolved against the case folder. */
    @Test
    void aRelativeImagePathIsShownUnderTheCaseFolder(@TempDir Path tmp) throws Exception {
        Path caseDir = sleuthCase(tmp.resolve("case"));
        String relative = ".." + File.separator + "evidence" + File.separator + "t209.iso";
        Path file = Files.createFile(tmp.resolve("t209-moved.iso"));
        FakeDatabases databases = new FakeDatabases();
        databases.put(caseDir, 1L, List.of(relative));
        Answers answers = new Answers(file);
        new ImageQuestions(databases).relocate(missing(caseDir, relative), answers);
        assertEquals(List.of(tmp.resolve("evidence").resolve("t209.iso").toAbsolutePath().normalize() + " "
                + Selection.FILE), answers.asked);
        assertEquals(List.of(file.toString()), databases.paths(caseDir, 1L));
    }

    // ------------------------------------------------------------------

    /**
     * A literal copy of the derivation of the legacy {@code IPEDSource.askNewImagePath}
     * ({@code IPEDSource.java:724-734}), the dialog left out: the oracle of the
     * segments.
     */
    static List<String> legacySegments(List<String> paths, File newImage) throws IOException {
        ArrayList<String> newPaths = new ArrayList<String>();
        if (paths.size() == 1) {
            newPaths.add(newImage.getAbsolutePath());
        } else
            for (String path : paths) {
                String ext = path.substring(path.lastIndexOf('.'));
                String basePath = newImage.getAbsolutePath().substring(0, newImage.getAbsolutePath().lastIndexOf('.'));
                if (!new File(basePath + ext).exists())
                    throw new IOException("IPEDSource.ImgFragNotFound " + basePath + ext);
                newPaths.add(basePath + ext);
            }
        return newPaths;
    }

    /** {@code folder} with the segments {@code base + extension}; @return the folder. */
    private static Path segmentsAt(Path folder, String base, String... extensions) throws IOException {
        Files.createDirectories(folder);
        for (String extension : extensions) {
            Files.write(folder.resolve(base + extension), new byte[] { 1, 2, 3 });
        }
        return folder;
    }

    /** A case folder with a {@code sleuth.db} file (the probe only opens it). */
    private static Path sleuthCase(Path caseDir) throws IOException {
        Files.createDirectories(caseDir);
        Files.write(caseDir.resolve(IPEDSource.SLEUTH_DB), new byte[0]);
        return caseDir;
    }

    private static MissingImageException missing(Path caseDir, String recorded) {
        return new MissingImageException(caseDir.toFile(),
                new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND + recorded));
    }

    private static void assertRefusal(CaseOpenException refusal, Path path, NotRelocated.Why why) {
        assertEquals(Reason.EVIDENCE_NOT_FOUND, refusal.getReason());
        assertEquals(path, refusal.getPath());
        NotRelocated cause = assertInstanceOf(NotRelocated.class, refusal.getCause());
        assertEquals(why, cause.why());
        // T264: only the refusal of the user's Cancel is logged as an action of the user (INFO, no stack)
        assertEquals(why == NotRelocated.Why.CANCELLED, MovedDataSources.cancelledByUser(refusal), why.toString());
    }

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

    /** The {@code sleuth.db} of each case, in memory: the image paths by object id. */
    private static final class FakeDatabases implements MovedDataSources.ImagePathsOpener {

        private final Map<Path, Map<Long, List<String>>> images = new LinkedHashMap<>();
        int opened;
        int writes;
        boolean failWrites;
        /** Counts the writes and keeps the paths: a write the engine does not see. */
        boolean keepPaths;

        void put(Path caseDir, long image, List<String> paths) {
            images.computeIfAbsent(caseDir.resolve(IPEDSource.SLEUTH_DB), k -> new LinkedHashMap<>()).put(image,
                    new ArrayList<>(paths));
        }

        List<String> paths(Path caseDir, long image) {
            return images.get(caseDir.resolve(IPEDSource.SLEUTH_DB)).get(image);
        }

        @Override
        public ImagePaths open(Path database) {
            opened++;
            Map<Long, List<String>> ofCase = images.get(database);
            if (ofCase == null) {
                throw new AssertionError("no fake sleuth.db for " + database);
            }
            return new ImagePaths() {

                @Override
                public Map<Long, List<String>> read() {
                    Map<Long, List<String>> copy = new LinkedHashMap<>();
                    ofCase.forEach((id, paths) -> copy.put(id, new ArrayList<>(paths)));
                    return copy;
                }

                @Override
                public void write(long image, List<String> paths) throws IOException {
                    if (failWrites) {
                        throw new IOException("attempt to write a readonly database");
                    }
                    writes++;
                    if (!keepPaths) {
                        ofCase.put(image, new ArrayList<>(paths));
                    }
                }
            };
        }
    }
}
