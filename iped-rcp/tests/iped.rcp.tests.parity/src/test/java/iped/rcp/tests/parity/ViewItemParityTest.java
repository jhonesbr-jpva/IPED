package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.FieldExistsQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.tika.Tika;
import org.apache.tika.io.TikaInputStream;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.preview.PreviewConstants;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.items.ItemAccessService.ViewerItems;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * What the preview renders, against the legacy path, over the reference case
 * (task T094, inventory VW-11 and VW-12). For items with a preview of the
 * processing ({@code hasPreview}) or a view file, the content and the type
 * that the viewer pipeline resolves for the preview
 * ({@link ItemAccessService#resolveForViewers}, {@link ItemAccessService#viewType})
 * are those of the legacy {@code FileProcessor} and {@code ViewerController}:
 * the stream of {@code IndexItem.getItem(doc, case, true)} (SHA-256; a preview
 * that cannot be read must be unreadable on both sides) and the type
 * {@code new Tika().detect} finds in it ({@code FileProcessor.java:167-171},
 * {@code ViewerController.java:360-375}). The item that Text, Hex and Metadata
 * render is still the item itself, the one {@link ItemAccessService#resolve}
 * gives (same source, type, length and leading bytes), and an item without a
 * preview is its own view item, typed by its media type.
 *
 * <p>
 * The sample takes up to {@value #PER_TYPE} items of each media type with a
 * preview (at most {@value #MAX_PREVIEWS}), up to {@value #MAX_VIEW_FILES}
 * items whose view file is in the {@code view} folder of the case (report
 * cases; modern cases keep their previews in {@code previews.mv.db}) and
 * {@value #PLAIN_SAMPLE} items without either. With face encodings in the case
 * (the capability guard of SI-02), the faces highlighted for a similar faces
 * filter on the first image with faces are the engine locations, for up to
 * {@value #MAX_FACE_ITEMS} items with face locations.
 *
 * <p>
 * Reads item content, so it runs in a child JVM whose only case is the
 * reference copy ({@link ChildJvm}). Needs {@code -Dcase.dir}; skipped without
 * it and when the case has no item with a preview or a view file.
 */
class ViewItemParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewItemParityTest.class);

    private static final int PER_TYPE = 4;
    private static final int MAX_PREVIEWS = 60;
    private static final int MAX_VIEW_FILES = 20;
    private static final int PLAIN_SAMPLE = 20;
    private static final int MAX_FACE_ITEMS = 50;
    /** Leading bytes of the item itself compared with the item of {@code resolve}. */
    private static final int HEAD_BYTES = 64 * 1024;

    private static final long CHILD_TIMEOUT_MINUTES = 10;

    private static final String RESULT_LINE = "T094-VIEW-RESULT ";
    private static final String TYPE_LINE = "T094-VIEW-TYPE ";
    private static final String FACES_LINE = "T094-VIEW-FACES ";
    private static final String SKIP_LINE = "T094-VIEW-SKIP ";
    private static final String FAILED_LINE = "T094-VIEW-FAILED ";

    @Test
    void thePreviewRendersTheViewOfTheLegacyPath() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the view item parity");

        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RESULT_LINE).orElseThrow(
                () -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T094 view items: " + result.substring(RESULT_LINE.length()));
        for (String line : lines) {
            if (line.startsWith(TYPE_LINE)) {
                System.out.println("T094 view type: " + line.substring(TYPE_LINE.length()));
            } else if (line.startsWith(FACES_LINE)) {
                System.out.println("T094 faces: " + line.substring(FACES_LINE.length()));
            }
        }
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: compares the sample of the case given as
     * the first argument and prints the result lines, or the reason to skip;
     * on a failure it prints the failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                for (String line : compare(new File(args[0]))) {
                    out.println(line);
                }
            } catch (Throwable e) {
                LOGGER.error("T094 view item parity failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }
    }

    /** One sampled item and why it has a view. */
    private record Sampled(ItemId id, String reason) {
    }

    /**
     * What the legacy path shows in the preview: its type and the SHA-256 of
     * its content ({@code null}: the content cannot be read).
     */
    private record Shown(boolean view, String type, String sha256) {
    }

    private static List<String> compare(File caseDir) throws Exception {
        ICaseSessionManager manager = new CaseSessionService();
        try {
            CaseSession session = manager.open(List.of(caseDir.toPath()));
            IPEDMultiSource source = session.getSource();
            ItemAccessService access = new ItemAccessService(manager);
            // the legacy ViewerController built its Tika after the case was open
            Tika tika = new Tika();

            List<Sampled> sample = new ArrayList<>(previewSample(source));
            int previews = sample.size();
            sample.addAll(viewFileSample(source));
            int viewFiles = sample.size() - previews;
            if (sample.isEmpty()) {
                return List.of(SKIP_LINE + "the case has no item with a preview or a view file");
            }

            Map<String, Integer> types = new TreeMap<>();
            int unreadable = 0;
            int unreadablePreviews = 0;
            for (Sampled sampled : sample) {
                Shown legacy = legacy(source, sampled.id(), tika);
                ViewerItems items = access.resolveForViewers(sampled.id());
                assertNotNull(items, "the RCP resolved nothing for " + sampled);
                try {
                    assertTrue(legacy.view(), "the legacy preview of " + sampled + " is not a view");
                    assertTrue(items.hasView(), "the RCP preview of " + sampled + " is the item itself");
                    String type = ItemAccessService.viewType(items);
                    assertEquals(legacy.type(), type, "type of the preview of " + sampled);
                    String content = digestOrNull(items.viewItem(), Long.MAX_VALUE);
                    assertEquals(legacy.sha256(), content, "content of the preview of " + sampled);
                    if (content == null) {
                        unreadablePreviews++;
                    }
                    if (!sameItemAsResolve(access, sampled.id(), items.item())) {
                        unreadable++;
                    }
                    String mediaType = String.valueOf(items.item().getMediaType());
                    types.merge(sampled.reason() + " " + mediaType + " -> " + type, 1, Integer::sum);
                } finally {
                    items.item().dispose();
                    items.viewItem().dispose();
                }
            }

            int plain = 0;
            for (ItemId id : plainSample(source)) {
                ViewerItems items = access.resolveForViewers(id);
                assertNotNull(items, "the RCP resolved nothing for " + id);
                assertFalse(items.hasView(), id + " has no preview but the RCP renders a view");
                assertSame(items.item(), items.viewItem());
                String mediaType = items.item().getMediaType() == null ? null
                        : items.item().getMediaType().toString();
                assertEquals(mediaType, ItemAccessService.viewType(items), "type of the preview of " + id);
                plain++;
            }

            List<String> lines = new ArrayList<>();
            lines.add(RESULT_LINE + String.format(Locale.ROOT,
                    "%d items with a preview and %d with a view file render the stream and the type of the legacy "
                            + "path (%d types; %d previews unreadable on both sides); the item itself kept for "
                            + "Text, Hex and Metadata (leading bytes compared for %d, %d without readable content); "
                            + "%d items without either render themselves",
                    previews, viewFiles, types.size(), unreadablePreviews, sample.size() - unreadable, unreadable,
                    plain));
            types.forEach((key, count) -> lines.add(TYPE_LINE + key + " x" + count));
            lines.add(FACES_LINE + faces(source));
            return lines;
        } finally {
            manager.close();
        }
    }

    /** The legacy {@code FileProcessor} + {@code ViewerController.updateViewType} for one item. */
    private static Shown legacy(IPEDMultiSource source, ItemId id, Tika tika) throws IOException {
        IPEDSource atomic = source.getAtomicSourceBySourceId(id.sourceId());
        Document doc = atomic.getSearcher().doc(atomic.getLuceneId(id.id()));
        IItem item = IndexItem.getItem(doc, atomic, false);
        IItem viewItem = item;
        if (item.getViewFile() != null || item.hasPreview()) {
            viewItem = IndexItem.getItem(doc, atomic, true);
        }
        try {
            String contentType = item.getMediaType() == null ? null : item.getMediaType().toString();
            String viewType = contentType;
            if (!item.equals(viewItem)) {
                try (TikaInputStream stream = TikaInputStream.get(viewItem.getSeekableInputStream())) {
                    viewType = tika.detect(stream);
                } catch (IOException e) {
                    viewType = contentType;
                }
            }
            return new Shown(viewItem != item, viewType, digestOrNull(viewItem, Long.MAX_VALUE));
        } finally {
            item.dispose();
            if (viewItem != item) {
                viewItem.dispose();
            }
        }
    }

    /**
     * Whether the item for Text, Hex and Metadata is the one {@code resolve}
     * gives: same source, type and length, and the same leading bytes when the
     * content can be read.
     *
     * @return false when neither content can be read (compared without bytes)
     */
    private static boolean sameItemAsResolve(ItemAccessService access, ItemId id, IItem item) throws IOException {
        IItem resolved = access.resolve(id);
        try {
            assertEquals(resolved.getIdInDataSource(), item.getIdInDataSource(), "source of the item " + id);
            assertEquals(resolved.getMediaType(), item.getMediaType(), "type of the item " + id);
            assertEquals(resolved.getLength(), item.getLength(), "length of the item " + id);
            assertEquals(resolved.getInputStreamFactory() == null ? null : resolved.getInputStreamFactory().getClass(),
                    item.getInputStreamFactory() == null ? null : item.getInputStreamFactory().getClass(),
                    "content factory of the item " + id);
            String expected = digestOrNull(resolved, HEAD_BYTES);
            String actual = digestOrNull(item, HEAD_BYTES);
            assertEquals(expected, actual, "leading bytes of the item " + id);
            return expected != null;
        } finally {
            resolved.dispose();
        }
    }

    /**
     * SHA-256 of the first {@code max} bytes of the content, or null when it
     * cannot be read (the viewers then show nothing, on either side).
     */
    private static String digestOrNull(IItem item, long max) {
        try (InputStream in = item.getSeekableInputStream()) {
            return HexFormat.of().formatHex(digest(in, max));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static byte[] digest(InputStream in, long max) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buffer = new byte[1 << 16];
        long total = 0;
        for (int read; total < max && (read = in.read(buffer, 0, (int) Math.min(buffer.length, max - total))) >= 0;) {
            digest.update(buffer, 0, read);
            total += read;
        }
        return digest.digest();
    }

    // ------------------------------------------------------------------
    // samples

    /** Up to {@value #PER_TYPE} items per media type among those with a preview. */
    private static List<Sampled> previewSample(IPEDMultiSource source) throws Exception {
        MultiSearchResult result = new IPEDSearcher(source,
                new TermQuery(new Term(IndexItem.HAS_PREVIEW, Boolean.TRUE.toString()))).multiSearch();
        Map<String, Integer> perType = new LinkedHashMap<>();
        List<Sampled> sample = new ArrayList<>();
        Set<String> fields = Set.of(BasicProps.CONTENTTYPE, BasicProps.ISDIR);
        for (int i = 0; i < result.getLength() && sample.size() < MAX_PREVIEWS; i++) {
            IItemId engineId = result.getItem(i);
            IPEDSource atomic = source.getAtomicSourceBySourceId(engineId.getSourceId());
            Document doc = atomic.getSearcher().doc(atomic.getLuceneId(engineId.getId()), fields);
            if (Boolean.parseBoolean(doc.get(BasicProps.ISDIR))) {
                continue;
            }
            String type = String.valueOf(doc.get(BasicProps.CONTENTTYPE));
            if (perType.merge(type, 1, Integer::sum) <= PER_TYPE) {
                sample.add(new Sampled(new ItemId(engineId.getSourceId(), engineId.getId()), "preview"));
            }
        }
        return sample;
    }

    /**
     * Up to {@value #MAX_VIEW_FILES} items whose view file is in the
     * {@code view} folder of their case (named after the item hash).
     */
    private static List<Sampled> viewFileSample(IPEDMultiSource source) throws Exception {
        List<Sampled> sample = new ArrayList<>();
        for (IPEDSource atomic : source.getAtomicSources()) {
            File[] first = new File(atomic.getModuleDir(), PreviewConstants.VIEW_FOLDER_NAME).listFiles();
            if (first == null) {
                continue;
            }
            for (File level1 : first) {
                for (File level2 : Objects.requireNonNullElse(level1.listFiles(), new File[0])) {
                    for (File view : Objects.requireNonNullElse(level2.listFiles(), new File[0])) {
                        if (sample.size() >= MAX_VIEW_FILES) {
                            return sample;
                        }
                        String name = view.getName();
                        int dot = name.indexOf('.');
                        String hash = (dot > 0 ? name.substring(0, dot) : name).toLowerCase(Locale.ROOT);
                        MultiSearchResult result = new IPEDSearcher(source, BasicProps.HASH + ":" + hash)
                                .multiSearch();
                        for (int i = 0; i < result.getLength(); i++) {
                            IItemId engineId = result.getItem(i);
                            if (engineId.getSourceId() != atomic.getSourceId()) {
                                continue;
                            }
                            IItem item = atomic.getItemByID(engineId.getId());
                            boolean hasViewFile = item != null && !item.isDir() && item.getViewFile() != null;
                            if (item != null) {
                                item.dispose();
                            }
                            if (hasViewFile) {
                                sample.add(new Sampled(new ItemId(atomic.getSourceId(), engineId.getId()),
                                        "view-file"));
                                break;
                            }
                        }
                    }
                }
            }
        }
        return sample;
    }

    /** {@value #PLAIN_SAMPLE} items spread over the index without a preview nor a view file. */
    private static List<ItemId> plainSample(IPEDMultiSource source) throws IOException {
        IndexReader reader = source.getReader();
        Set<String> fields = Set.of(IndexItem.HAS_PREVIEW);
        int stride = Math.max(1, reader.maxDoc() / (PLAIN_SAMPLE * 4));
        List<ItemId> sample = new ArrayList<>();
        for (int docId = 0; docId < reader.maxDoc() && sample.size() < PLAIN_SAMPLE; docId += stride) {
            IItemId engineId = source.getItemId(docId);
            if (engineId.getId() < 0 || Boolean.parseBoolean(reader.document(docId, fields).get(IndexItem.HAS_PREVIEW))) {
                continue;
            }
            IItem item = source.getItemByItemId(engineId);
            boolean plain = item != null && item.getViewFile() == null && !item.hasPreview();
            if (item != null) {
                item.dispose();
            }
            if (plain) {
                sample.add(new ItemId(engineId.getSourceId(), engineId.getId()));
            }
        }
        return sample;
    }

    // ------------------------------------------------------------------
    // faces

    /**
     * The faces of a similar faces search on the first item with face
     * encodings: the filter keeps it as the reference of the viewers, and the
     * locations highlighted on the items with face locations are those of the
     * engine. The summary line, or why the case has nothing to compare.
     */
    private static String faces(IPEDMultiSource source) throws Exception {
        MultiSearchResult withFeatures = new IPEDSearcher(source,
                new FieldExistsQuery(SimilarFacesSearch.FACE_FEATURES)).multiSearch();
        if (withFeatures.getLength() == 0) {
            return "skipped: the case has no face encodings (face recognition disabled?)";
        }
        IItem reference = source.getItemByItemId(withFeatures.getItem(0));
        FilterStateService filters = new FilterStateService(null);
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, SimilarityFilters.similarFaces(source, reference),
                reference.getName());
        assertSame(reference, SimilarityFilters.similarFacesReference(filters), "reference of the filter");

        int compared = 0;
        int highlighted = 0;
        for (int i = 0; i < withFeatures.getLength() && compared < MAX_FACE_ITEMS; i++) {
            IItem item = source.getItemByItemId(withFeatures.getItem(i));
            if (item == null || item.getExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS) == null) {
                continue;
            }
            List<String> legacy = new ArrayList<>(SimilarFacesSearch.getMatchLocations(reference, item));
            legacy.removeIf(Objects::isNull);
            List<String> rcp = SimilarityFilters
                    .similarFaceLocations(SimilarityFilters.similarFacesReference(filters), item);
            assertEquals(legacy, rcp, "faces highlighted on " + item.getName());
            compared++;
            highlighted += rcp.isEmpty() ? 0 : 1;
            item.dispose();
        }
        filters.clear(FilterStateService.SIMILAR_FACES);
        assertEquals(null, SimilarityFilters.similarFacesReference(filters), "a cleared filter has no reference");
        return String.format(Locale.ROOT, "%d items with face locations compared against the faces of %s; %d of them "
                + "highlight matching faces", compared, reference.getName(), highlighted);
    }
}
