package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.Bits;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.configuration.IConfigurationDirectory;
import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.AbstractTaskConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.EnableTaskProperty;
import iped.engine.config.FaceRecognitionConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.Item;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.ImageSimilarityLowScoreFilter;
import iped.engine.search.ImageSimilarityScorer;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.search.SimilarImagesSearch;
import iped.engine.task.index.IndexItem;
import iped.engine.task.index.IndexItem.KnnVector;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.rcp.core.awt.LegacyFaceDialog;
import iped.rcp.core.filters.ExternalReferences;
import iped.rcp.core.filters.ExternalReferences.FaceRecognitionUnavailableException;
import iped.rcp.core.filters.ExternalReferences.NoFaceFoundException;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.PythonFaceEncoder;
import iped.rcp.core.filters.ReferenceFaces;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.filters.SimilarityFilters.FaceOptions;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.ResultSorter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.IpedRootFileGuard;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.PycacheGuard;
import iped.rcp.tests.parity.SimilarityImages.LegacyImageReference;
import iped.utils.FileInputStreamFactory;

/**
 * The similarity searches from an image file outside the case against the
 * legacy UI (task T107, FR-013, inventory SI-01, SI-02 and VW-12), on a case
 * opened by the core: the result set that "External image..." and "External
 * face..." of the RCP list ({@code SimilarityActions}: the reference of
 * {@link ExternalReferences}, the filters of {@link SimilarityFilters}, the
 * refresh of the {@link SearchService} and its score-descending sort) holds
 * the items of the legacy flow, in its order, with the same scores.
 *
 * <p>
 * The legacy flow is computed with the legacy code: the external reference of
 * {@code SimilarImagesFilterActions.searchSimilarImages(true)}
 * ({@link SimilarityImages#legacyReference}), the query of the legacy UI search
 * ({@code CaseSearcherFilter}: the parsed text and the filter query, both
 * required), {@code App.SimilarImageFilter} (the engine scorer and the low
 * score cut) or {@code SimilarFacesSearch.filter}, then the score-descending
 * sort of the results table, whose ties keep the order of the model
 * ({@code DefaultRowSorter}). The RCP sorts in descending order by reversing
 * the ascending sort, so its tied items come in the reverse order: the
 * comparison is exact for the set, the score of every position and the items
 * of every group of tied scores, and reports the tied groups whose order
 * differs (DV-01, a pending decision of the user).
 *
 * <h2>Legs</h2>
 * <ul>
 * <li>{@code -Dcase.dir}, external images: the capability guard of SI-01 (the
 * case has similarity features); the generated images of
 * {@link SimilarityImages#writeExternals} plus the thumbnail of an image of the
 * case, so at least one search finds items;</li>
 * <li>{@code -Dcase.dir}, external face: the capability guard of SI-02 (the
 * case has face encodings); the face recognition is a stub that returns the
 * encodings of a face of the case (the legacy and the RCP run the same Python
 * script), so the leg compares the conversion, the search, the sort and the
 * faces highlighted in the results (VW-12); then (task T174, SI-05) the image
 * and the faces the options dialog shows for that item and for the external
 * reference, against the legacy dialog, and the results of options chosen in
 * it (score, mode, faces), against the legacy setters of the engine;</li>
 * <li>{@code -Diped.install.dir}: a case processed from generated pictures
 * with the {@value #PROFILE} profile (it enables the image similarity task),
 * searched with the generated external images, which must find the picture
 * they copy; then the real face recognition of the release over an external
 * image, with the face recognition switched on in memory: it must end with a
 * result of the legacy flow (faces, no face) or the warning of the RCP when
 * the Python of the release or its modules are missing, the same way twice.
 * Cost: one processing of about a minute and about 1.3 GB of temporary disk
 * (a case folder carries a copy of the release).</li>
 * </ul>
 * The legs read only stored fields and doc values of the case, no item
 * content, but they open their case in a child JVM ({@link ChildJvm}): the
 * engine configuration of a JVM is that of its first case, and the processed
 * case is not the first case of the surefire JVM.
 *
 * <p>
 * A processing writes {@code ~/.iped/ipedRoot.txt} and the bytecode caches of
 * the embedded Python into the release: the processing runs with a home
 * folder in the work folder ({@link #process}), the test restores the file of
 * the user if it changed anyway and removes the caches that did not exist
 * ({@link PycacheGuard}, {@link IpedRootFileGuard}), and asks Python to write none
 * ({@value #NO_BYTECODE_ENV}). {@code -Diped.test.keep=true} keeps the work
 * folder.
 */
class ExternalSimilarityParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalSimilarityParityTest.class);

    /** Built-in profile of the processed leg: it enables the image similarity task. */
    static final String PROFILE = "forensic";
    /** Asks Python not to write bytecode caches (into the release). */
    static final String NO_BYTECODE_ENV = "PYTHONDONTWRITEBYTECODE";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(15);
    private static final Duration PROBE_TIMEOUT = Duration.ofMinutes(5);
    /** Items of a similar faces result whose highlighted faces are compared (VW-12). */
    private static final int MAX_HIGHLIGHT_ITEMS = 50;
    /** Images of the case read for a thumbnail. */
    private static final int MAX_THUMB_CANDIDATES = 100;

    private static final String IMAGES = "images";
    private static final String CASE_THUMB = "case-thumb";
    private static final String EVIDENCE = "evidence";
    private static final String FACES = "faces";
    private static final String PROBE = "probe";

    private static final String RESULT_LINE = "T107-RESULT ";
    private static final String SKIP_LINE = "T107-SKIP ";
    private static final String FAILED_LINE = "T107-FAILED ";

    @Test
    void externalImagesFindWhatTheLegacyFinds() throws Exception {
        Path caseDir = caseDirOrSkip();
        Path work = Files.createTempDirectory("iped-rcp-t107-").toRealPath();
        try {
            Path externals = work.resolve("externals");
            SimilarityImages.writeExternals(externals);
            List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, caseDir.toString(), externals.toString(),
                    IMAGES + "," + CASE_THUMB);
            check("external images", lines, true);
        } finally {
            cleanUp(work);
        }
    }

    @Test
    void anExternalFaceFindsWhatTheLegacyFinds() throws Exception {
        Path caseDir = caseDirOrSkip();
        Path work = Files.createTempDirectory("iped-rcp-t107-").toRealPath();
        try {
            Path externals = Files.createDirectories(work.resolve("externals"));
            List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, caseDir.toString(), externals.toString(),
                    FACES);
            check("external face", lines, true);
        } finally {
            cleanUp(work);
        }
    }

    @Test
    void externalImagesFindTheirCopiesInAProcessedCase() throws Exception {
        Path installRoot = installRootOrSkip();
        assertTrue(Files.isDirectory(installRoot.resolve("profiles").resolve(PROFILE)),
                "built-in profile '" + PROFILE + "' missing in " + installRoot);
        Path work = Files.createTempDirectory("iped-rcp-t107-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Path evidence = work.resolve("evidence");
            SimilarityImages.writeEvidence(evidence);
            Path caseDir = work.resolve("case");
            ProcessingRun run = process(installRoot, evidence, caseDir, work);
            if (!run.succeeded()) {
                fail(run.failureReport());
            }
            Path externals = work.resolve("externals");
            SimilarityImages.writeExternals(externals);
            List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, Map.of(NO_BYTECODE_ENV, "1"),
                    caseDir.toString(), externals.toString(), IMAGES + "," + EVIDENCE + "," + PROBE,
                    installRoot.toString());
            LOGGER.info("Processed the evidence in {} s", run.elapsed.toMillis() / 1000.0);
            check("processed case", lines, false);
        } finally {
            cleanUp(work);
        }
    }

    /**
     * Fails on a missing result, skips on the reason the child printed (only
     * where a skip is allowed) and prints the results for the surefire report.
     */
    private static void check(String leg, List<String> lines, boolean skippable) {
        for (String line : lines) {
            if (line.startsWith(RESULT_LINE)) {
                // evidence in the surefire report (the test output is kept there)
                System.out.println("T107 " + leg + ": " + line.substring(RESULT_LINE.length()));
            }
        }
        Optional<String> skip = lines.stream().filter(line -> line.startsWith(SKIP_LINE)).findFirst();
        if (skip.isPresent()) {
            String reason = skip.get().substring(SKIP_LINE.length());
            if (!skippable) {
                fail(leg + ": " + reason + "\n" + String.join("\n", lines));
            }
            assumeTrue(false, reason);
        }
        assertTrue(lines.stream().anyMatch(line -> line.startsWith(RESULT_LINE)),
                () -> leg + ": the child JVM printed no result:\n" + String.join("\n", lines));
    }

    /**
     * The processing of the processed leg: the CLI of a user, plus the harness
     * options of T012. Also the processed case of the near-live leg of the
     * similar images filter ({@code NearLiveReloadTest}, task T196). It runs
     * with a home folder in the work folder, which the Bootstrap passes on to
     * the processing JVM with its other system properties, so the processing
     * writes its {@code .iped/ipedRoot.txt} and its regex cache there and not
     * in the home of the user, as the report runs of {@code ExportParityTest}
     * (T190) do (audit of the wave 4 integration, 2026-12-12); the
     * {@link IpedRootFileGuard} of the callers stays as a backstop.
     */
    static ProcessingRun process(Path installRoot, Path evidence, Path caseDir, Path work)
            throws IOException, InterruptedException {
        Path tempDir = Files.createDirectories(work.resolve("tmp"));
        Path home = Files.createDirectories(work.resolve("home"));
        Path processingLog = work.resolve("processing.log");
        List<String> command = List.of(java(installRoot).toString(), "-splash:" + work.resolve("no-splash.png"),
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + tempDir, "-Djava.security.manager=allow", "-jar",
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o", caseDir.toString(),
                "-profile", PROFILE, "-log", processingLog.toString(), "--nogui");
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile());
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) {
            builder.environment().put(variable, tempDir.toString());
        }
        builder.environment().put(NO_BYTECODE_ENV, "1");
        Duration timeout = Duration.ofMinutes(Long.getLong(CaseCreationEquivalenceTest.TIMEOUT_PROP,
                CaseCreationEquivalenceTest.DEFAULT_TIMEOUT_MINUTES));
        return ProcessingRun.run("t107", builder, work.resolve("console.log"), processingLog, timeout);
    }

    /** The java of a CLI user: the bundled JRE of the release, else the Java of this JVM. */
    private static Path java(Path installRoot) {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        return Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
    }

    private static Path caseDirOrSkip() {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the external similarity parity");
        return Path.of(caseDir.trim());
    }

    static Path installRootOrSkip() {
        String value = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        assumeTrue(value != null && !value.isBlank(),
                "-D" + ProcessingLaunchService.INSTALL_DIR_PROP + " not set, skipping the processed case leg");
        Path root = Path.of(value.trim()).toAbsolutePath().normalize();
        assumeTrue(Files.isRegularFile(root.resolve("iped.jar")), "no iped.jar in " + root + ", skipping");
        return root;
    }

    static void cleanUp(Path work) {
        String keep = System.getProperty(CaseCreationEquivalenceTest.KEEP_PROP);
        if (keep != null && !keep.isBlank() && !"false".equalsIgnoreCase(keep.trim())) {
            LOGGER.info("Kept the work folder {}", work);
            return;
        }
        try {
            CaseCreationEquivalenceTest.deleteRecursively(work);
        } catch (IOException e) {
            LOGGER.warn("Could not delete the work folder {}: {}", work, e.toString());
        }
    }

    // ------------------------------------------------------------------
    // Child JVM

    /**
     * Entry point of the child JVM: {@code <case> <externals folder> <legs>
     * [<install root>]}. Prints the result lines, or the reason to skip; on a
     * failure it prints the failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                Set<String> legs = Set.of(args[2].split(","));
                String installRoot = args.length > 3 ? args[3] : null;
                for (String line : compare(Path.of(args[0]), Path.of(args[1]), legs, installRoot)) {
                    out.println(line);
                }
            } catch (Throwable e) {
                LOGGER.error("T107 external similarity parity failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            }
            // threads of the engine (and the face recognition) would keep the JVM alive
            System.exit(status);
        }
    }

    private static List<String> compare(Path caseDir, Path externalsDir, Set<String> legs, String installRoot)
            throws Exception {
        ICaseSessionManager manager = new CaseSessionService();
        try {
            CaseSession session = manager.open(List.of(caseDir));
            IPEDMultiSource source = session.getSource();
            FilterStateService filterState = new FilterStateService(manager);
            SearchService searchService = new SearchService(manager, filterState);
            List<String> lines = new ArrayList<>();
            if (legs.contains(IMAGES)) {
                lines.addAll(images(session, source, filterState, searchService, externalsDir,
                        legs.contains(CASE_THUMB), legs.contains(EVIDENCE)));
            }
            if (legs.contains(FACES)) {
                lines.addAll(faces(session, source, filterState, searchService, externalsDir));
            }
            if (legs.contains(PROBE) && lines.stream().noneMatch(line -> line.startsWith(SKIP_LINE))) {
                lines.add(probe(source, externalsDir, installRoot));
            }
            return lines;
        } finally {
            manager.close();
        }
    }

    // ------------------------------------------------------------------
    // SI-01: external images

    private static List<String> images(CaseSession session, IPEDMultiSource source, FilterStateService filterState,
            SearchService searchService, Path externalsDir, boolean caseThumb, boolean evidence) throws Exception {
        LeafReader reader = source.getLeafReader();
        Bits live = reader.getLiveDocs();
        if (firstDoc(reader.getBinaryDocValues(ImageSimilarityTask.IMAGE_FEATURES), live) < 0) {
            // the capability guard of SI-01 (FilterParityTest)
            return List.of(SKIP_LINE + "case has no imageSimilarity features (task disabled?)");
        }
        List<String> lines = new ArrayList<>();
        lines.add(RESULT_LINE + "configuration of the case: image similarity "
                + SimilarityFilters.isImageSimilarityEnabled() + ", face recognition "
                + SimilarityFilters.isFaceRecognitionEnabled());
        List<Path> files = files(externalsDir);
        if (caseThumb) {
            Path thumb = writeCaseThumb(source, reader, live, externalsDir);
            if (thumb != null) {
                files.add(thumb);
            } else {
                lines.add(RESULT_LINE + "no image of the case with features has a thumbnail");
            }
        }

        int found = 0;
        for (Path file : files) {
            String name = file.getFileName().toString();
            LegacyImageReference legacyReference = SimilarityImages.legacyReference(file.toFile());
            IItem reference = ExternalReferences.similarImage(file);
            if (legacyReference == null) {
                assertNull(reference, name + ": the legacy shows \"Unable to open the selected image\"");
                lines.add(RESULT_LINE + name + ": no reference on both sides (the error dialog)");
                continue;
            }
            assertNotNull(reference, name + ": the legacy searches with this image");
            assertArrayEquals(legacyReference.features(),
                    (byte[]) reference.getExtraAttribute(ImageSimilarityTask.IMAGE_FEATURES), name + ": features");
            assertArrayEquals(legacyReference.thumbnail(), reference.getThumb(), name + ": thumbnail");

            List<Row> legacy = legacyOrder(legacySimilarImages(source, file.toFile().getName(), legacyReference));

            filterState.clearAll();
            assertTrue(SimilarityFilters.setSimilarImages(filterState, source, reference));
            List<Row> rcp = rcpOrder(searchService, session, FilterStateService.SIMILAR_IMAGES);

            String comparison = compareOrders(name, legacy, rcp);
            lines.add(RESULT_LINE + name + ": " + comparison + names(source, rcp, 3));
            if (!rcp.isEmpty()) {
                found++;
            }
            if (evidence && name.equals("same11.jpg")) {
                // the copy of an evidence picture finds that picture
                assertTrue(names(source, rcp).stream().anyMatch(item -> item.startsWith("picture11")),
                        "same11.jpg must find picture11.jpg: " + names(source, rcp));
            }
        }
        filterState.clearAll();
        assertTrue(found > 0, "no external image found any item: the comparison would hold vacuously");
        return lines;
    }

    /**
     * The legacy external similar images search: the reference item of
     * {@code SimilarImagesFilterActions}, the candidates of the legacy UI search
     * ({@code CaseSearcherFilter}: the parsed empty text and the filter query,
     * both required), the engine scorer and the low score cut
     * ({@code App.SimilarImageFilter}).
     */
    private static MultiSearchResult legacySimilarImages(IPEDMultiSource source, String name,
            LegacyImageReference legacyReference) throws Exception {
        Item reference = new Item();
        reference.setName(name);
        reference.setThumb(legacyReference.thumbnail());
        reference.setExtraAttribute(ImageSimilarityTask.IMAGE_FEATURES, legacyReference.features());
        Query similar = new SimilarImagesSearch().getQueryForSimilarImages(reference);
        MultiSearchResult candidates = legacySearch(source, similar);
        candidates.setIPEDSource(source);
        new ImageSimilarityScorer(source, candidates, reference).score();
        return ImageSimilarityLowScoreFilter.filter(candidates);
    }

    /** Writes the thumbnail of the first image of the case with features and a thumbnail, or null. */
    private static Path writeCaseThumb(IPEDMultiSource source, LeafReader reader, Bits live, Path dir)
            throws IOException {
        var values = reader.getBinaryDocValues(ImageSimilarityTask.IMAGE_FEATURES);
        int read = 0;
        for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS
                && read < MAX_THUMB_CANDIDATES; doc = values.nextDoc()) {
            if (live != null && !live.get(doc)) {
                continue;
            }
            read++;
            IItem item = source.getItemByLuceneID(doc);
            byte[] thumb = item == null ? null : item.getThumb();
            if (thumb != null && thumb.length > 0) {
                Path file = dir.resolve("case-thumb-" + source.getItemId(doc).getId() + ".jpg");
                Files.write(file, thumb);
                return file;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // SI-02 and VW-12: external face

    private static List<String> faces(CaseSession session, IPEDMultiSource source, FilterStateService filterState,
            SearchService searchService, Path externalsDir) throws Exception {
        LeafReader reader = source.getLeafReader();
        int doc = firstDoc(reader.getSortedSetDocValues(SimilarFacesSearch.FACE_FEATURES), reader.getLiveDocs());
        if (doc < 0) {
            // the capability guard of SI-02 (FilterParityTest)
            return List.of(SKIP_LINE + "case has no face features (face recognition disabled?)");
        }
        IItem caseFace = source.getItemByLuceneID(doc);
        IItemId caseFaceId = source.getItemId(doc);
        List<byte[]> stored = byteEncodings(caseFace.getExtraAttribute(SimilarFacesSearch.FACE_FEATURES));
        assertFalse(stored.isEmpty(), "the item with face doc values has no face encodings: " + caseFaceId);
        Object locations = caseFace.getExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS);

        // the external file: the thumbnail of the item (the recognition is a stub)
        Path file = externalsDir.resolve("case-face-" + caseFaceId.getId() + ".jpg");
        byte[] thumb = caseFace.getThumb();
        if (thumb != null && thumb.length > 0) {
            Files.write(file, thumb);
        } else {
            SimilarityImages.writeFormats(externalsDir.resolve("formats"));
            Files.copy(externalsDir.resolve("formats").resolve("photo.jpg"), file);
        }
        // what FaceRecognitionTask.py stores for the faces of the case item: KnnVectors of doubles
        List<KnnVector> vectors = new ArrayList<>();
        for (byte[] encoding : stored) {
            vectors.add(new KnnVector(toDoubles(encoding)));
        }

        IItem reference = ExternalReferences.similarFaces(file, (item, canceled) -> {
            item.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, new ArrayList<>(vectors));
            if (locations != null) {
                item.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, locations);
            }
        }, () -> false);

        // legacy FaceFeatureExtractor: the reference item and its converted encodings
        Item legacyReference = new Item();
        legacyReference.setName(file.getFileName().toString());
        legacyReference.setIdInDataSource("");
        legacyReference.setInputStreamFactory(new FileInputStreamFactory(file));
        List<byte[]> legacyEncodings = new ArrayList<>();
        for (KnnVector vector : vectors) {
            legacyEncodings.add(IndexItem.convFloatArrayToByteArray(IndexItem.convDoubleToFloatArray(vector.getArray())));
        }
        legacyReference.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, legacyEncodings);
        @SuppressWarnings("unchecked")
        List<byte[]> rcpEncodings = (List<byte[]>) reference.getExtraAttribute(SimilarFacesSearch.FACE_FEATURES);
        assertEquals(legacyEncodings.size(), rcpEncodings.size(), "faces of the reference");
        for (int i = 0; i < legacyEncodings.size(); i++) {
            assertArrayEquals(legacyEncodings.get(i), rcpEncodings.get(i), "encoding of face " + i);
            assertArrayEquals(stored.get(i), rcpEncodings.get(i), "the encoding of face " + i + " of the case");
        }

        // legacy: the listing of the search (empty text), the engine filter, the score sort
        MultiSearchResult all = legacySearch(source, null);
        all.setIPEDSource(source);
        List<Row> legacy = legacyOrder(new SimilarFacesSearch(source, legacyReference).filter(all));

        filterState.clearAll();
        SimilarityFilters.setSimilarFaces(filterState, source, reference);
        List<Row> rcp = rcpOrder(searchService, session, FilterStateService.SIMILAR_FACES);
        String comparison = compareOrders(file.getFileName().toString(), legacy, rcp);
        assertTrue(rcp.stream().anyMatch(row -> row.key().equals(key(caseFaceId))),
                "the item whose faces are searched must be found: " + caseFaceId);

        // VW-12: the faces the viewers highlight in the found items
        int highlighted = 0;
        for (Row row : rcp.subList(0, Math.min(MAX_HIGHLIGHT_ITEMS, rcp.size()))) {
            IItem item = source.getItemByItemId(row.id());
            List<String> expected = SimilarFacesSearch.getMatchLocations(legacyReference, item).stream()
                    .filter(location -> location != null).collect(Collectors.toList());
            List<String> shown = SimilarityFilters.similarFaceLocations(reference, item);
            assertEquals(expected, shown, "faces highlighted in " + row.key());
            highlighted += shown.size();
        }
        filterState.clearAll();
        List<String> lines = new ArrayList<>();
        lines.add(RESULT_LINE + "external face (" + stored.size() + " faces of item " + caseFaceId.getId() + "): "
                + comparison + "; " + highlighted + " faces highlighted in the first "
                + Math.min(MAX_HIGHLIGHT_ITEMS, rcp.size()) + " items" + names(source, rcp, 3));
        lines.addAll(faceOptions(session, source, filterState, searchService, caseFace, reference, legacyReference,
                stored.size()));
        return lines;
    }

    /**
     * T174 (SI-05): the options dialog of the similar faces shows the image and
     * the faces that the legacy {@code SimilarFacesOptionsDialog} shows
     * ({@link LegacyFaceDialog}), for the item of the case and for the external
     * reference, and the options chosen in it give the result of the legacy:
     * the legacy OK sets the statics of the engine
     * ({@code SimilarFacesFilterActions.java:172-175}) before the filter, the
     * RCP sets them through {@link SimilarityFilters#setSimilarFaces(FilterStateService,
     * IPEDMultiSource, IItem, FaceOptions)}.
     */
    private static List<String> faceOptions(CaseSession session, IPEDMultiSource source,
            FilterStateService filterState, SearchService searchService, IItem caseFace, IItem reference,
            Item legacyReference, int faces) throws Exception {
        List<String> lines = new ArrayList<>();
        try {
            String shownForItem = LegacyFaceDialog.compare(LegacyFaceDialog.read(caseFace),
                    ReferenceFaces.of(caseFace), "options dialog of the item of the case");
            String shownForFile = LegacyFaceDialog.compare(LegacyFaceDialog.read(reference),
                    ReferenceFaces.of(reference), "options dialog of the external face");
            lines.add(RESULT_LINE + "T174 options dialog: the item of the case shows " + shownForItem
                    + "; the external face shows " + shownForFile + ", as the legacy");

            Set<Integer> all = IntStream.range(0, faces).boxed().collect(Collectors.toSet());
            List<FaceOptions> choices = new ArrayList<>(List.of(
                    new FaceOptions(FaceOptions.DEFAULT_MIN_SCORE, FaceOptions.OR, all),
                    new FaceOptions(65, FaceOptions.AND, all), new FaceOptions(35, FaceOptions.OR, Set.of(0))));
            if (faces > 1) {
                choices.add(new FaceOptions(50, FaceOptions.AND, Set.of(0, faces - 1)));
            }
            for (FaceOptions options : choices) {
                String what = "options " + options.minScore() + "/" + (options.mode() == FaceOptions.AND ? "AND" : "OR")
                        + "/faces " + options.faces();
                // legacy: the OK of the dialog sets the statics, then the filter scores the listing
                SimilarFacesSearch.setMinScore(options.minScore());
                SimilarFacesSearch.setMode(options.mode());
                SimilarFacesSearch.setSelectedIdxs(new HashSet<>(options.faces()));
                MultiSearchResult listed = legacySearch(source, null);
                listed.setIPEDSource(source);
                List<Row> legacy = legacyOrder(new SimilarFacesSearch(source, legacyReference).filter(listed));

                filterState.clearAll();
                SimilarityFilters.setSimilarFaces(filterState, source, reference, options);
                List<Row> rcp = rcpOrder(searchService, session, FilterStateService.SIMILAR_FACES);
                lines.add(RESULT_LINE + "T174 " + what + ": " + compareOrders(what, legacy, rcp));
            }
        } finally {
            filterState.clearAll();
            SimilarityFilters.resetFaceOptions();
        }
        return lines;
    }

    // ------------------------------------------------------------------
    // SI-02: the face recognition of the release

    /**
     * Runs the face recognition of the release ({@link PythonFaceEncoder}) over
     * the first external image, with the face recognition switched on in
     * memory (the profile leaves it off, which disables the menu item), twice.
     */
    private static String probe(IPEDMultiSource source, Path externalsDir, String installRoot) throws Exception {
        if (installRoot != null) {
            // the root the processing used; opening the case set it from ~/.iped/ipedRoot.txt
            System.setProperty(IConfigurationDirectory.IPED_ROOT, installRoot);
        }
        ConfigurationManager configuration = ConfigurationManager.get();
        EnableTaskProperty enabled = configuration.getEnableTaskConfigurable(FaceRecognitionConfig.enableParam);
        if (enabled != null) {
            enabled.setEnabled(true);
        }
        // the configuration the script reads (absent when JEP was missing when the case opened)
        AbstractTaskConfig<?> taskConfig = configuration.getTaskConfigurable("FaceRecognitionConfig.txt");
        if (taskConfig != null) {
            try {
                taskConfig.setEnabled(true);
            } catch (RuntimeException e) {
                LOGGER.warn("Could not switch on the configuration of the face recognition script", e);
            }
        }
        assertTrue(SimilarityFilters.isFaceRecognitionEnabled(), "the menu item would be enabled");
        File moduleDir = source.getAtomicSources().get(0).getModuleDir();
        assertTrue(new File(moduleDir, "scripts/tasks/FaceRecognitionTask.py").isFile(),
                "the script of the case: " + moduleDir);

        Path file = files(externalsDir).get(0);
        Probe first = probeOnce(file, moduleDir);
        Probe second = probeOnce(file, moduleDir);
        assertEquals(first.outcome(), second.outcome(), "a second search ends the same way: " + second.detail());
        return RESULT_LINE + "face recognition of the release over " + file.getFileName() + " ("
                + (taskConfig != null ? "task configuration loaded" : "no task configuration") + "): "
                + first.outcome() + " - " + first.detail();
    }

    private record Probe(String outcome, String detail) {
    }

    private static Probe probeOnce(Path file, File moduleDir) throws Exception {
        long deadline = System.nanoTime() + PROBE_TIMEOUT.toNanos();
        try {
            IItem reference = ExternalReferences.similarFaces(file, new PythonFaceEncoder(moduleDir),
                    () -> System.nanoTime() - deadline > 0);
            List<?> faces = (List<?>) reference.getExtraAttribute(SimilarFacesSearch.FACE_FEATURES);
            return new Probe("faces", faces.size() + " faces");
        } catch (FaceRecognitionUnavailableException e) {
            String message = e.userMessage();
            assertFalse(message.contains("!RcpFaceSimilarity"), "raw key: " + message);
            return new Probe("unavailable " + e.reason(), e.getMessage() + " / warning: " + message.replace('\n', ' '));
        } catch (NoFaceFoundException e) {
            String message = e.userMessage();
            assertFalse(message.contains("!FaceSimilarity"), "raw key: " + message);
            return new Probe("no face", "the Python of the face recognition ran / error: " + message);
        }
    }

    // ------------------------------------------------------------------
    // Orders

    /** An item of a result and its score. */
    private record Row(IItemId id, String key, float score) {
    }

    /**
     * The legacy table order: by score, best first, ties in the order of the
     * model ({@code DefaultRowSorter} falls back to the model index).
     */
    private static List<Row> legacyOrder(MultiSearchResult result) {
        List<Row> rows = rows(result);
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            indexes.add(i);
        }
        indexes.sort((a, b) -> {
            int byScore = Float.compare(rows.get(b).score(), rows.get(a).score());
            return byScore != 0 ? byScore : Integer.compare(a, b);
        });
        return indexes.stream().map(rows::get).collect(Collectors.toList());
    }

    /**
     * The RCP: the refresh of {@code SimilarityActions}, sorted by score, best
     * first ({@link SearchService#refreshByScore}, task T173; each search
     * starts after a clear of the filters, which gives back the engine order).
     */
    private static List<Row> rcpOrder(SearchService searchService, CaseSession session, String slot) {
        ResultSet sorted = searchService.refreshByScore(session, slot);
        assertNotNull(sorted, "the RCP listed nothing");
        assertEquals(ResultSorter.FIELD_SCORE, sorted.sortField());
        assertFalse(sorted.sortAscending(), "best score first");
        return rows(sorted.result());
    }

    private static List<Row> rows(MultiSearchResult result) {
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < result.getLength(); i++) {
            IItemId id = result.getItem(i);
            rows.add(new Row(id, key(id), result.getScore(i)));
        }
        return rows;
    }

    private static String key(IItemId id) {
        return id.getSourceId() + ":" + id.getId();
    }

    /**
     * Asserts the same items, the same score at every position and the same
     * items in every group of tied scores; describes the result and the tied
     * groups in another order (DV-01).
     */
    private static String compareOrders(String name, List<Row> legacy, List<Row> rcp) {
        assertEquals(keys(legacy), keys(rcp), name + ": the items of the legacy search");
        assertEquals(legacy.size(), rcp.size(), name + ": result size");
        int ties = 0;
        int reordered = 0;
        int start = 0;
        while (start < legacy.size()) {
            float score = legacy.get(start).score();
            int end = start + 1;
            while (end < legacy.size() && legacy.get(end).score() == score) {
                end++;
            }
            for (int i = start; i < end; i++) {
                assertEquals(score, rcp.get(i).score(), name + ": score at position " + i);
            }
            List<String> legacyGroup = legacy.subList(start, end).stream().map(Row::key).collect(Collectors.toList());
            List<String> rcpGroup = rcp.subList(start, end).stream().map(Row::key).collect(Collectors.toList());
            assertEquals(new HashSet<>(legacyGroup), new HashSet<>(rcpGroup),
                    name + ": items tied at score " + score + " (positions " + start + "-" + (end - 1) + ")");
            if (end - start > 1) {
                ties++;
                if (!legacyGroup.equals(rcpGroup)) {
                    reordered++;
                }
            }
            start = end;
        }
        if (rcp.isEmpty()) {
            return "no item on both sides";
        }
        return String.format(Locale.ROOT, "%d items, the same set and scores (%.2f to %.2f) as the legacy; "
                + "%d groups of tied scores, %d of them in another order (DV-01)", rcp.size(), rcp.get(0).score(),
                rcp.get(rcp.size() - 1).score(), ties, reordered);
    }

    private static Set<String> keys(List<Row> rows) {
        return rows.stream().map(Row::key).collect(Collectors.toSet());
    }

    private static List<String> names(IPEDMultiSource source, List<Row> rows) {
        List<String> names = new ArrayList<>();
        for (Row row : rows) {
            IItem item = source.getItemByItemId(row.id());
            names.add(item == null ? row.key() : item.getName());
        }
        return names;
    }

    private static String names(IPEDMultiSource source, List<Row> rows, int max) {
        if (rows.isEmpty()) {
            return "";
        }
        return "; best: " + names(source, rows.subList(0, Math.min(max, rows.size())));
    }

    // ------------------------------------------------------------------
    // helpers

    /** The legacy UI search ({@code CaseSearcherFilter}): the parsed empty text and the filter query. */
    private static MultiSearchResult legacySearch(IPEDMultiSource source, Query filterQuery) throws Exception {
        Query text = new QueryBuilder(source).getQuery("");
        if (filterQuery == null) {
            return new IPEDSearcher(source, text).multiSearch();
        }
        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        builder.add(text, Occur.MUST);
        builder.add(filterQuery, Occur.MUST);
        return new IPEDSearcher(source, builder.build()).multiSearch();
    }

    /** The first live document of {@code values}, or -1 (no values). */
    private static int firstDoc(DocIdSetIterator values, Bits live) throws IOException {
        if (values == null) {
            return -1;
        }
        for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
            if (live == null || live.get(doc)) {
                return doc;
            }
        }
        return -1;
    }

    /** The external images, by name. */
    private static List<Path> files(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile).sorted().collect(Collectors.toCollection(ArrayList::new));
        }
    }

    /** The face encodings of an item read from the case: one {@code byte[]} or a list of them. */
    private static List<byte[]> byteEncodings(Object value) {
        List<byte[]> encodings = new ArrayList<>();
        if (value instanceof byte[] bytes) {
            encodings.add(bytes);
        } else if (value instanceof Collection<?> collection) {
            for (Object element : collection) {
                if (element instanceof byte[] bytes) {
                    encodings.add(bytes);
                }
            }
        }
        return encodings;
    }

    private static double[] toDoubles(byte[] encoding) {
        ByteBuffer buffer = ByteBuffer.wrap(encoding);
        double[] doubles = new double[encoding.length / Float.BYTES];
        for (int i = 0; i < doubles.length; i++) {
            doubles[i] = buffer.getFloat();
        }
        return doubles;
    }
}
