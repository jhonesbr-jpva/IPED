package iped.rcp.core.filters;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.search.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.FaceRecognitionConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.lucene.DocValuesUtil;
import iped.engine.search.ImageSimilarityLowScoreFilter;
import iped.engine.search.ImageSimilarityScorer;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.SimilarDocumentSearch;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.search.SimilarImagesSearch;
import iped.engine.task.index.IndexItem;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.rcp.core.i18n.Messages;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IQueryFilter;
import iped.viewers.api.IResultSetFilter;

/**
 * Engine-backed similarity and duplicate filters (task T032, FR-013, legacy
 * {@code App.SimilarImageFilter}/{@code SimilarFacesSearchFilter}/
 * {@code SimilarDocumentFilter}/{@code DuplicateFilter}): thin factories over
 * the exact engine search classes the current UI uses, shaped as
 * {@code IQueryFilter}/{@code IResultSetFilter} for the
 * {@link FilterStateService} slots. The similar faces filter also gives the
 * viewers the faces to highlight (task T094), and its search runs with the
 * options of its options dialog ({@link FaceOptions}, task T174). A reference
 * may be an item of the case or an image file outside it
 * ({@link ExternalReferences}, task T107).
 */
public final class SimilarityFilters {

    private static final Logger LOGGER = LoggerFactory.getLogger(SimilarityFilters.class);

    private SimilarityFilters() {
    }

    /**
     * Whether the case was configured with the image similarity task, which
     * enables the similar images searches of the menu (legacy
     * {@code SimilarImagesFilterActions.isFeatureEnabled}). The configuration
     * is the engine one of the JVM; false before any case was opened.
     */
    public static boolean isImageSimilarityEnabled() {
        return isTaskEnabled(ImageSimilarityTask.enableParam);
    }

    /**
     * Whether the case was configured with the face recognition, which enables
     * the similar faces searches of the menu (legacy
     * {@code SimilarFacesFilterActions.isFeatureEnabled}).
     */
    public static boolean isFaceRecognitionEnabled() {
        return isTaskEnabled(FaceRecognitionConfig.enableParam);
    }

    private static boolean isTaskEnabled(String enableProperty) {
        ConfigurationManager configuration = ConfigurationManager.get();
        return configuration != null && configuration.getEnableTaskProperty(enableProperty);
    }

    /**
     * Sets the similar images search of {@code reference} — an item of the
     * case or an external image — in the {@link FilterStateService#SIMILAR_IMAGES}
     * slot: the candidate query and the score-and-cut leg, labeled as in the
     * legacy UI. The caller refreshes the results and sorts them by score.
     *
     * @return false, setting nothing, when the reference has no similarity
     *         features (the legacy search does nothing then)
     */
    public static boolean setSimilarImages(FilterStateService filterState, IPEDMultiSource source, IItem reference) {
        Query query = similarImagesQuery(reference).getQuery();
        if (query == null) {
            return false;
        }
        String label = Messages.getString("FilterValue.SimilarImage") + " " + reference.getName();
        filterState.setQueryFilter(FilterStateService.SIMILAR_IMAGES, query, label);
        filterState.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, similarImagesRescore(source, reference),
                label);
        return true;
    }

    /**
     * Sets the similar faces search of {@code reference} — an item of the case
     * or an external image — in the {@link FilterStateService#SIMILAR_FACES}
     * slot, labeled as in the legacy UI, with the options of the engine as
     * they are. The caller refreshes the results and sorts them by score.
     *
     * @see #setSimilarFaces(FilterStateService, IPEDMultiSource, IItem,
     *      FaceOptions)
     */
    public static void setSimilarFaces(FilterStateService filterState, IPEDMultiSource source, IItem reference) {
        filterState.setResultSetFilter(FilterStateService.SIMILAR_FACES, similarFaces(source, reference),
                Messages.getString("FilterValue.SimilarFace") + " " + reference.getName());
    }

    /**
     * Sets the similar faces search of {@code reference} with the options the
     * options dialog chose (task T174, inventory SI-05): the options go to the
     * engine first ({@link #applyFaceOptions}), as the legacy OK of the dialog
     * does before it sets the filter ({@code SimilarFacesFilterActions.java:
     * 169-184}), then the filter, as
     * {@link #setSimilarFaces(FilterStateService, IPEDMultiSource, IItem)}.
     */
    public static void setSimilarFaces(FilterStateService filterState, IPEDMultiSource source, IItem reference,
            FaceOptions options) {
        applyFaceOptions(options);
        setSimilarFaces(filterState, source, reference);
    }

    // ------------------------------------------------------------------
    // Options of the similar faces search (task T174, inventory SI-05)

    /**
     * The options of a similar faces search that its options dialog chooses
     * (legacy {@code SimilarFacesOptionsDialog}): the minimum score, the mode
     * by which more than one reference face counts, and the reference faces
     * searched. The engine keeps them in statics of
     * {@link SimilarFacesSearch}, shared by the process: the search reads the
     * faces when its filter is created and the score and the mode whenever it
     * filters, and the viewers read the score and the faces to highlight the
     * faces that match ({@link #similarFaceLocations}).
     *
     * @param minScore
     *            minimum score of a match, clamped to {@value #MIN_SCORE} ..
     *            {@value #MAX_SCORE}
     * @param mode
     *            {@link #OR}: at least one of the faces; {@link #AND}: all of
     *            them
     * @param faces
     *            positions of the searched faces among the faces of the
     *            reference; empty searches all of them, as the engine reads an
     *            empty set
     */
    public record FaceOptions(int minScore, int mode, Set<Integer> faces) {

        /** Lowest minimum score of the dialog. */
        public static final int MIN_SCORE = 1;
        /** Highest minimum score of the dialog. */
        public static final int MAX_SCORE = 100;
        /** Step of the score spinner of the dialog. */
        public static final int SCORE_STEP = 5;
        /** Minimum score of the first search of the process (legacy {@code SimilarFacesFilterActions.minScore}). */
        public static final int DEFAULT_MIN_SCORE = 50;
        /** At least one of the reference faces (legacy mode 0, the default). */
        public static final int OR = 0;
        /** All the reference faces (legacy mode 1). */
        public static final int AND = 1;

        public FaceOptions {
            if (mode != OR && mode != AND) {
                throw new IllegalArgumentException("Unknown similar faces mode " + mode);
            }
            minScore = Math.max(MIN_SCORE, Math.min(MAX_SCORE, minScore));
            faces = faces == null ? Set.of() : Collections.unmodifiableSet(new TreeSet<>(faces));
        }
    }

    /** Minimum score of the last search of the process (legacy static {@code minScore}). */
    private static int lastMinScore = FaceOptions.DEFAULT_MIN_SCORE;
    /** Mode of the last search of the process (legacy static {@code mode}). */
    private static int lastMode = FaceOptions.OR;

    /**
     * The options the next options dialog opens with: the minimum score and
     * the mode of the last search of the process — 50 and {@link FaceOptions#OR}
     * before the first one — and no face, which the dialog replaces by all the
     * faces of its reference (legacy {@code SimilarFacesFilterActions.java:62-63,170}).
     */
    public static synchronized FaceOptions faceOptions() {
        return new FaceOptions(lastMinScore, lastMode, Set.of());
    }

    /**
     * Gives the options to the engine through the public setters of
     * {@link SimilarFacesSearch} (FR-028: no engine change) and remembers the
     * score and the mode for the next dialog, as the legacy OK does
     * ({@code SimilarFacesFilterActions.java:172-175}).
     */
    public static synchronized void applyFaceOptions(FaceOptions options) {
        SimilarFacesSearch.setMinScore(options.minScore());
        SimilarFacesSearch.setMode(options.mode());
        SimilarFacesSearch.setSelectedIdxs(options.faces());
        lastMinScore = options.minScore();
        lastMode = options.mode();
    }

    /**
     * The options of a new process, in the engine and for the next dialog: a
     * minimum score of 50 (the default distance of the engine), the mode
     * {@link FaceOptions#OR} and all the faces. For the tests, which share the
     * process (the options are process-wide, like those of the legacy).
     */
    public static synchronized void resetFaceOptions() {
        SimilarFacesSearch.setMinScore(FaceOptions.DEFAULT_MIN_SCORE);
        SimilarFacesSearch.setMode(FaceOptions.OR);
        SimilarFacesSearch.setSelectedIdxs(null);
        lastMinScore = FaceOptions.DEFAULT_MIN_SCORE;
        lastMode = FaceOptions.OR;
    }

    /**
     * Candidate query for similar images (legacy {@code SimilarImageFilter}
     * query leg). {@code getQuery()} is null when the reference item has no
     * similarity features (task disabled when the case was processed).
     */
    public static IQueryFilter similarImagesQuery(IItem refItem) {
        Query query = new SimilarImagesSearch().getQueryForSimilarImages(refItem);
        return new IQueryFilter() {
            @Override
            public Query getQuery() {
                return query;
            }

            @Override
            public String toString() {
                return "similarImages:" + refItem.getName();
            }
        };
    }

    /**
     * Score-and-cut leg of the similar images search (legacy
     * {@code SimilarImageFilter.filterResult}): engine scorer over the
     * candidates, then the low-score cut.
     */
    public static IResultSetFilter similarImagesRescore(IPEDMultiSource source, IItem refItem) {
        return new IResultSetFilter() {
            @Override
            public IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
                long start = System.currentTimeMillis();
                MultiSearchResult result = (MultiSearchResult) src;
                new ImageSimilarityScorer(source, result, refItem).score();
                MultiSearchResult filtered = ImageSimilarityLowScoreFilter.filter(result);
                LOGGER.info("Similar image search took {}ms to find {} images",
                        System.currentTimeMillis() - start, filtered.getLength());
                return filtered;
            }

            @Override
            public String toString() {
                return "similarImages:" + refItem.getName();
            }
        };
    }

    /**
     * Similar faces filter (legacy {@code SimilarFacesSearchFilter}) for the
     * {@link FilterStateService#SIMILAR_FACES} slot. It keeps its reference
     * item: while the slot holds it, the viewers highlight the faces of the
     * shown item that match the reference (task T094,
     * {@link #similarFacesReference}).
     */
    public static SimilarFacesFilter similarFaces(IPEDMultiSource source, IItem refItem) {
        return new SimilarFacesFilter(refItem, new SimilarFacesSearch(source, refItem));
    }

    /**
     * The similar faces filter: the engine {@link SimilarFacesSearch} over the
     * result set, plus the reference item it searches with — the legacy kept
     * that item in {@code App.similarFacesRefItem} ({@code App.java:278}) while
     * the filter was active.
     */
    public static final class SimilarFacesFilter implements IResultSetFilter {

        private final IItem reference;
        private final SimilarFacesSearch search;

        /** {@code search} may be {@code null} for a filter that never filters (tests). */
        SimilarFacesFilter(IItem reference, SimilarFacesSearch search) {
            this.reference = reference;
            this.search = search;
        }

        /** The item whose faces are searched (legacy {@code App.similarFacesRefItem}). */
        public IItem reference() {
            return reference;
        }

        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
            return search.filter((MultiSearchResult) src);
        }

        @Override
        public String toString() {
            return "similarFaces:" + reference.getName();
        }
    }

    /**
     * Reference item of the active similar faces filter (legacy
     * {@code App.similarFacesRefItem}): the item of the
     * {@link SimilarFacesFilter} in the {@link FilterStateService#SIMILAR_FACES}
     * slot, or {@code null} when the slot is empty — the legacy
     * {@code SimilarFacesFilterActions.clear} set it to {@code null}. Any thread.
     */
    public static IItem similarFacesReference(FilterStateService filterState) {
        if (filterState == null) {
            return null;
        }
        return filterState.getResultSetFilter(FilterStateService.SIMILAR_FACES) instanceof SimilarFacesFilter faces
                ? faces.reference()
                : null;
    }

    /**
     * Locations of the faces of {@code item} that match a face of
     * {@code reference}, each the {@code [top, right, bottom, left]} text the
     * face recognition stored — {@link SimilarFacesSearch#getMatchLocations},
     * what the legacy {@code FileProcessor} handed to the image viewer
     * ({@code FileProcessor.java:178-183}). Empty when either item is
     * {@code null}. The legacy turned the missing location of an item without
     * face locations into a highlight term that matched nothing; it is left
     * out here, and so are locations the engine cannot compare (an item with
     * locations but no face encodings).
     */
    public static List<String> similarFaceLocations(IItem reference, IItem item) {
        if (reference == null || item == null) {
            return List.of();
        }
        List<String> locations = new ArrayList<>();
        try {
            for (String location : SimilarFacesSearch.getMatchLocations(reference, item)) {
                if (location != null) {
                    locations.add(location);
                }
            }
        } catch (RuntimeException e) {
            LOGGER.debug("Could not compare the faces of item {} with the reference: {}", item.getId(),
                    e.toString());
            return List.of();
        }
        return locations;
    }

    /**
     * Similar document query (legacy {@code SimilarDocumentFilter}); needs
     * stored term vectors — null query when unavailable.
     */
    public static IQueryFilter similarDocument(IPEDMultiSource source, IItemId refId, int matchPercent) {
        Query query = new SimilarDocumentSearch().getQueryForSimilarDocs(refId, matchPercent, source);
        return new IQueryFilter() {
            @Override
            public Query getQuery() {
                return query;
            }

            @Override
            public String toString() {
                return "similarDocument(" + matchPercent + "%)";
            }
        };
    }

    /**
     * Dynamic duplicates filter — port of the legacy
     * {@code iped.app.ui.DynamicDuplicateFilter} (lives in the Swing UI
     * module, so it cannot be reused): keeps the first occurrence of each
     * hash, in result order, letting hashless items through.
     */
    public static IResultSetFilter duplicates(IPEDMultiSource source) {
        return new IResultSetFilter() {
            @Override
            public IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
                BitSet ordSet = new BitSet(1 << 23);
                LeafReader reader = source.getLeafReader();
                SortedDocValues docValues = reader.getSortedDocValues(IndexItem.HASH);

                List<IItemId> filteredItems = new ArrayList<>();
                List<Float> scores = new ArrayList<>();
                boolean filterOrdZero = false;
                try {
                    if (docValues != null && !docValues.lookupOrd(0).utf8ToString().isEmpty()) {
                        filterOrdZero = true;
                    }
                } catch (IOException e) {
                    LOGGER.warn("Error checking hash ord 0", e);
                }
                int i = 0;
                for (IItemId item : src.getIterator()) {
                    int docId = source.getLuceneId(item);
                    int ord = docValues == null ? -1 : DocValuesUtil.getOrd(docValues, docId);
                    if (ord < 0 || !ordSet.get(ord)) {
                        filteredItems.add(item);
                        scores.add(src.getScore(i));
                        if (ord > 0 || (ord == 0 && filterOrdZero)) {
                            ordSet.set(ord);
                        }
                    }
                    i++;
                }
                float[] primitive = new float[scores.size()];
                for (int k = 0; k < primitive.length; k++) {
                    primitive[k] = scores.get(k);
                }
                return new MultiSearchResult(filteredItems.toArray(new IItemId[0]), primitive);
            }

            @Override
            public String toString() {
                return "duplicates";
            }
        };
    }

}
