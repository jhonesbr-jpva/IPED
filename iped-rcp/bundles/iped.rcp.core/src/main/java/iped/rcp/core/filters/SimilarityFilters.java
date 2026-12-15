package iped.rcp.core.filters;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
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
import iped.engine.config.IndexTaskConfig;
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
 * ({@link ExternalReferences}, task T107); the filters panel reads the
 * reference of an active similar images or faces search back from its slot to
 * show it ({@link #similarityReference}, task T199).
 *
 * <p>
 * Near-live reload (task T196, inventory FI-11, FR-029): the duplicates, similar
 * images and similar faces filters read the case source they were built on,
 * which a reload replaces and closes one reload later. They are
 * {@link SourceBoundFilter}s, which {@link FilterStateService} rebuilds over
 * the new source when the reload swaps it in and, failing that, when a run on
 * the new source applies them, as it rebuilds the facet filter (task T156):
 * the duplicates filter over the new source; the similar images and faces
 * filters over the new source with their reference item of the case found
 * again by its id there, and an external reference (an image file outside the
 * case, no id) as it is. The slot keeps its label, and the search service the
 * sort keys a similarity search replaced by the score (task T173). The legacy
 * UI has no near-live reload.
 *
 * <p>
 * The list of the applied filters of the filters panel (task T235, inventory
 * FI-14) goes to the item a similar documents search references and changes
 * its percentage ({@link #setSimilarDocument}, {@link #similarDocumentFilter},
 * {@link #setSimilarDocumentPercent}), and the minimum score of the similar
 * faces searches ({@link #facesMinScore}, {@link #setFacesMinScore}), as the
 * legacy menu of a filter of that list ({@code FiltererMenu}).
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

    /**
     * Whether the index of the case stores the term vectors that the similar
     * documents search needs, which enables "Find similar documents" of the
     * menu (task T153, inventory SI-03; legacy {@code MenuClass.java:288-291},
     * {@code IndexTaskConfig.isStoreTermVectors}). The configuration is the
     * engine one of the JVM, the one of the (first) case opened; false before
     * any case was opened.
     */
    public static boolean isSimilarDocumentsEnabled() {
        ConfigurationManager configuration = ConfigurationManager.get();
        IndexTaskConfig index = configuration == null ? null : configuration.findObject(IndexTaskConfig.class);
        return index != null && index.isStoreTermVectors();
    }

    private static boolean isTaskEnabled(String enableProperty) {
        ConfigurationManager configuration = ConfigurationManager.get();
        return configuration != null && configuration.getEnableTaskProperty(enableProperty);
    }

    /**
     * Sets the similar images search of {@code reference}, an image outside
     * the case ({@link ExternalReferences#similarImage}), as
     * {@link #setSimilarImages(FilterStateService, IPEDMultiSource, IItem, IItemId)}
     * does without an id: a near-live reload keeps the reference as it is.
     */
    public static boolean setSimilarImages(FilterStateService filterState, IPEDMultiSource source, IItem reference) {
        return setSimilarImages(filterState, source, reference, null);
    }

    /**
     * Sets the similar images search of {@code reference} — an item of the
     * case or an external image — in the {@link FilterStateService#SIMILAR_IMAGES}
     * slot: the candidate query and the score-and-cut leg, labeled as in the
     * legacy UI. The caller refreshes the results and sorts them by score.
     *
     * @param referenceId the id of {@code reference} in the case, by which a
     *                    near-live reload finds it again in the new source
     *                    (task T196), or {@code null} for an external image
     * @return false, setting nothing, when the reference has no similarity
     *         features (the legacy search does nothing then)
     */
    public static boolean setSimilarImages(FilterStateService filterState, IPEDMultiSource source, IItem reference,
            IItemId referenceId) {
        Query query = similarImagesQuery(reference).getQuery();
        if (query == null) {
            return false;
        }
        String label = Messages.getString("FilterValue.SimilarImage") + " " + reference.getName();
        filterState.setQueryFilter(FilterStateService.SIMILAR_IMAGES, query, label);
        filterState.setResultSetFilter(FilterStateService.SIMILAR_IMAGES,
                similarImagesRescore(source, reference, referenceId), label);
        return true;
    }

    /**
     * Sets the similar faces search of {@code reference}, an image outside the
     * case ({@link ExternalReferences#similarFaces}), as
     * {@link #setSimilarFaces(FilterStateService, IPEDMultiSource, IItem, IItemId)}
     * does without an id: a near-live reload keeps the reference as it is.
     */
    public static void setSimilarFaces(FilterStateService filterState, IPEDMultiSource source, IItem reference) {
        setSimilarFaces(filterState, source, reference, (IItemId) null);
    }

    /**
     * Sets the similar faces search of {@code reference} — an item of the case
     * or an external image — in the {@link FilterStateService#SIMILAR_FACES}
     * slot, labeled as in the legacy UI, with the options of the engine as
     * they are. The caller refreshes the results and sorts them by score.
     *
     * @param referenceId the id of {@code reference} in the case, by which a
     *                    near-live reload finds it again in the new source
     *                    (task T196), or {@code null} for an external image
     * @see #setSimilarFaces(FilterStateService, IPEDMultiSource, IItem, IItemId,
     *      FaceOptions)
     */
    public static void setSimilarFaces(FilterStateService filterState, IPEDMultiSource source, IItem reference,
            IItemId referenceId) {
        filterState.setResultSetFilter(FilterStateService.SIMILAR_FACES, similarFaces(source, reference, referenceId),
                Messages.getString("FilterValue.SimilarFace") + " " + reference.getName());
    }

    /**
     * {@link #setSimilarFaces(FilterStateService, IPEDMultiSource, IItem, IItemId, FaceOptions)}
     * of an image outside the case, without an id.
     */
    public static void setSimilarFaces(FilterStateService filterState, IPEDMultiSource source, IItem reference,
            FaceOptions options) {
        setSimilarFaces(filterState, source, reference, null, options);
    }

    /**
     * Sets the similar faces search of {@code reference} with the options the
     * options dialog chose (task T174, inventory SI-05): the options go to the
     * engine first ({@link #applyFaceOptions}), as the legacy OK of the dialog
     * does before it sets the filter ({@code SimilarFacesFilterActions.java:
     * 169-184}), then the filter, as
     * {@link #setSimilarFaces(FilterStateService, IPEDMultiSource, IItem, IItemId)}.
     *
     * @param referenceId the id of {@code reference} in the case, or
     *                    {@code null} for an external image (task T196)
     */
    public static void setSimilarFaces(FilterStateService filterState, IPEDMultiSource source, IItem reference,
            IItemId referenceId, FaceOptions options) {
        applyFaceOptions(options);
        setSimilarFaces(filterState, source, reference, referenceId);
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
     * The reference faces the engine searches now: the value this class last
     * gave to {@link SimilarFacesSearch#setSelectedIdxs}, which the engine has
     * no getter for ({@code null} or empty: every face). This class is the only
     * writer of that static in the RCP (FR-028: the engine is unchanged).
     */
    private static Set<Integer> lastFaces;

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
        lastFaces = options.faces();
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
        lastFaces = null;
    }

    /**
     * The search of the faces of {@code reference} over {@code source} that
     * compares the reference faces {@code faces} (task T196): the engine reads
     * the faces of the reference when its search is created, from a static of
     * the process ({@code SimilarFacesSearch.selectedIdxs}), so a filter
     * rebuilt over the source of a near-live reload gives the engine the faces
     * of the search it rebuilds for that moment, and then the faces of the
     * options again, should the options have changed since (a search whose
     * filter could not be set). The score and the mode are read whenever the
     * search filters, as for the search it rebuilds.
     */
    private static synchronized SimilarFacesSearch searchWith(IPEDMultiSource source, IItem reference,
            Set<Integer> faces) {
        if (Objects.equals(faces, lastFaces)) {
            return new SimilarFacesSearch(source, reference);
        }
        SimilarFacesSearch.setSelectedIdxs(faces);
        try {
            return new SimilarFacesSearch(source, reference);
        } finally {
            SimilarFacesSearch.setSelectedIdxs(lastFaces);
        }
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
     * Score-and-cut leg of the similar images search of {@code refItem}, an
     * image outside the case: {@link #similarImagesRescore(IPEDMultiSource, IItem, IItemId)}
     * without an id, whose rebuild keeps the reference as it is.
     */
    public static IResultSetFilter similarImagesRescore(IPEDMultiSource source, IItem refItem) {
        return similarImagesRescore(source, refItem, null);
    }

    /**
     * Score-and-cut leg of the similar images search (legacy
     * {@code SimilarImageFilter.filterResult}): engine scorer over the
     * candidates, then the low-score cut. Bound to {@code source}, which it
     * scores on (task T196).
     *
     * @param referenceId the id of {@code refItem} in the case, by which the
     *                    rebuild over another source finds it again, or
     *                    {@code null} for an external image
     */
    public static IResultSetFilter similarImagesRescore(IPEDMultiSource source, IItem refItem, IItemId referenceId) {
        return new SimilarImagesFilter(source, refItem, referenceId);
    }

    /**
     * The score-and-cut leg of the similar images search: the engine
     * {@link ImageSimilarityScorer} over the source it was built on, and the
     * low-score cut. A {@link SourceBoundFilter} (task T196): over another
     * source it scores with its reference of the case found again there by its
     * id, or with its external reference as it is.
     */
    private static final class SimilarImagesFilter implements SourceBoundFilter {

        private final IPEDMultiSource source;
        private final IItem reference;
        private final IItemId referenceId;

        SimilarImagesFilter(IPEDMultiSource source, IItem reference, IItemId referenceId) {
            this.source = source;
            this.reference = reference;
            this.referenceId = referenceId;
        }

        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
            long start = System.currentTimeMillis();
            MultiSearchResult result = (MultiSearchResult) src;
            new ImageSimilarityScorer(source, result, reference).score();
            MultiSearchResult filtered = ImageSimilarityLowScoreFilter.filter(result);
            LOGGER.info("Similar image search took {}ms to find {} images", System.currentTimeMillis() - start,
                    filtered.getLength());
            return filtered;
        }

        @Override
        public IPEDMultiSource source() {
            return source;
        }

        @Override
        public IResultSetFilter on(IPEDMultiSource target) {
            if (source == null || target == null || target == source) {
                return this;
            }
            return new SimilarImagesFilter(target, foundAgain(target, reference, referenceId), referenceId);
        }

        @Override
        public String toString() {
            return "similarImages:" + reference.getName();
        }
    }

    /**
     * Similar faces filter of {@code refItem}, an image outside the case:
     * {@link #similarFaces(IPEDMultiSource, IItem, IItemId)} without an id,
     * whose rebuild keeps the reference as it is.
     */
    public static SimilarFacesFilter similarFaces(IPEDMultiSource source, IItem refItem) {
        return similarFaces(source, refItem, null);
    }

    /**
     * Similar faces filter (legacy {@code SimilarFacesSearchFilter}) for the
     * {@link FilterStateService#SIMILAR_FACES} slot. It keeps its reference
     * item: while the slot holds it, the viewers highlight the faces of the
     * shown item that match the reference (task T094,
     * {@link #similarFacesReference}). It searches the reference faces the
     * options give the engine now ({@link #applyFaceOptions}).
     *
     * @param referenceId the id of {@code refItem} in the case, by which the
     *                    rebuild over another source finds it again (task
     *                    T196), or {@code null} for an external image
     */
    public static synchronized SimilarFacesFilter similarFaces(IPEDMultiSource source, IItem refItem,
            IItemId referenceId) {
        return new SimilarFacesFilter(source, refItem, referenceId, lastFaces,
                new SimilarFacesSearch(source, refItem));
    }

    /**
     * The similar faces filter: the engine {@link SimilarFacesSearch} over the
     * result set, plus the reference item it searches with — the legacy kept
     * that item in {@code App.similarFacesRefItem} ({@code App.java:278}) while
     * the filter was active. A {@link SourceBoundFilter} (task T196): over
     * another source it searches the same reference faces with its reference
     * of the case found again there by its id, or with its external reference
     * as it is; the rebuilt filter gives the viewers the reference found again.
     */
    public static final class SimilarFacesFilter implements SourceBoundFilter {

        private final IPEDMultiSource source;
        private final IItem reference;
        private final IItemId referenceId;
        /** The reference faces the search compares ({@code null} or empty: all). */
        private final Set<Integer> faces;
        private final SimilarFacesSearch search;

        /** {@code search} may be {@code null} for a filter that never filters nor is rebuilt (tests). */
        SimilarFacesFilter(IItem reference, SimilarFacesSearch search) {
            this(reference, null, search);
        }

        /**
         * A filter of {@code reference}, with its id in the case or
         * {@code null} for an external reference; {@code search} may be
         * {@code null} for a filter that never filters nor is rebuilt (tests).
         */
        SimilarFacesFilter(IItem reference, IItemId referenceId, SimilarFacesSearch search) {
            this(null, reference, referenceId, null, search);
        }

        private SimilarFacesFilter(IPEDMultiSource source, IItem reference, IItemId referenceId, Set<Integer> faces,
                SimilarFacesSearch search) {
            this.source = source;
            this.reference = reference;
            this.referenceId = referenceId;
            this.faces = faces;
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
        public IPEDMultiSource source() {
            return source;
        }

        @Override
        public IResultSetFilter on(IPEDMultiSource target) {
            if (source == null || search == null || target == null || target == source) {
                return this;
            }
            IItem found = foundAgain(target, reference, referenceId);
            return new SimilarFacesFilter(target, found, referenceId, faces, searchWith(target, found, faces));
        }

        @Override
        public String toString() {
            return "similarFaces:" + reference.getName();
        }
    }

    /**
     * The reference of a similarity search over {@code target} (task T196): an
     * item of the case found again by its id in {@code target}, the source of
     * a near-live reload; an external reference ({@code referenceId}
     * {@code null}) as it is. An item {@code target} cannot give keeps the
     * reference read from the source it was chosen on, whose features (the
     * only part of it the searches read) are in memory.
     */
    private static IItem foundAgain(IPEDMultiSource target, IItem reference, IItemId referenceId) {
        if (referenceId == null) {
            return reference;
        }
        try {
            IItem found = target.getItemByItemId(referenceId);
            if (found != null) {
                return found;
            }
            LOGGER.debug("Reference item {} of a similarity search not found in the reloaded case source",
                    referenceId.getId());
        } catch (RuntimeException e) {
            LOGGER.debug("Reference item {} of a similarity search could not be read in the reloaded case source: {}",
                    referenceId.getId(), e.toString());
        }
        return reference;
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
     * The reference of the similar images or similar faces search whose filter
     * slot {@code slot} holds (task T199, inventory SI-06): the reference item
     * and its id in the case, {@code null} for an image file outside the case,
     * as the legacy panel of the filter shows them
     * ({@code SimilarImagesFilterPanel.setCurrentItem}, with the
     * {@code external} flag of the search). {@code null} when the slot holds
     * no similarity filter — also while a similar images search has set its
     * query leg and not yet its score leg in an empty slot — and for any
     * other slot. Any thread.
     *
     * @param slot {@link FilterStateService#SIMILAR_IMAGES} or
     *             {@link FilterStateService#SIMILAR_FACES}
     */
    public static SimilarityReference similarityReference(FilterStateService filterState, String slot) {
        if (filterState == null) {
            return null;
        }
        IResultSetFilter filter = filterState.getResultSetFilter(slot);
        if (FilterStateService.SIMILAR_IMAGES.equals(slot) && filter instanceof SimilarImagesFilter images
                && images.reference != null) {
            return new SimilarityReference(slot, images.reference, images.referenceId);
        }
        if (FilterStateService.SIMILAR_FACES.equals(slot) && filter instanceof SimilarFacesFilter faces
                && faces.reference != null) {
            return new SimilarityReference(slot, faces.reference, faces.referenceId);
        }
        return null;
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

    // ------------------------------------------------------------------
    // The threshold of the menu of the list of the applied filters (task T235)

    /**
     * The minimum score of the similar faces searches: the engine one of the
     * process, which every similar faces filter reads whenever it filters
     * (legacy {@code SimilarFacesSearchFilter.getQuantityValue},
     * {@code App.java:1994-1997}).
     */
    public static int facesMinScore() {
        return SimilarFacesSearch.getMinScore();
    }

    /**
     * Sets the minimum score of the similar faces searches of the process, as
     * the slider of the legacy menu of a similar faces filter does
     * ({@code SimilarFacesSearchFilter.setQuantityValue},
     * {@code App.java:1999-2002}); the caller lists the results again. The
     * options dialog of the next search still opens with the score of the
     * last search ({@link #faceOptions}), as the legacy dialog opens with its
     * own ({@code SimilarFacesFilterActions.minScore}).
     */
    public static synchronized void setFacesMinScore(int minScore) {
        if (minScore < DefinedFilter.MIN_THRESHOLD || minScore > DefinedFilter.MAX_THRESHOLD) {
            throw new IllegalArgumentException("Minimum score out of 0..100: " + minScore);
        }
        SimilarFacesSearch.setMinScore(minScore);
    }

    /**
     * Sets the similar documents search of {@code reference}, an item of the
     * case, in the {@link FilterStateService#SIMILAR_DOCUMENT} slot: the query
     * of the engine search with {@code percent} (legacy
     * {@code SimilarDocumentFilter.getQuery}, {@code App.java:2141-2147}),
     * labeled as the legacy filter ({@link #similarDocumentLabel}), with the
     * reference and the percentage as the threshold of its one filter, which
     * the list of the applied filters goes to and changes (task T235). The
     * caller lists the results again.
     *
     * @param name the name of the reference item, for the label
     * @return false, setting nothing, when the engine gives no query (the
     *         term vectors are not stored)
     */
    public static boolean setSimilarDocument(FilterStateService filterState, IPEDMultiSource source,
            IItemId reference, String name, int percent) {
        Query query = similarDocument(source, reference, percent).getQuery();
        if (query == null) {
            return false;
        }
        String label = similarDocumentLabel(percent, name);
        filterState.setQueryFilter(FilterStateService.SIMILAR_DOCUMENT, query, label,
                List.of(new DefinedFilter(label, reference, percent)));
        return true;
    }

    /**
     * The label of a similar documents search, as the legacy filter shows it
     * ({@code SimilarDocumentFilter.toString}, {@code App.java:2169-2171}).
     */
    public static String similarDocumentLabel(int percent, String name) {
        return Messages.getString("FilterValue.SimilarDocument") + " (" + percent + "%): " + name;
    }

    /**
     * The filter of the similar documents search of the slot, with its
     * reference and its percentage ({@link #setSimilarDocument}), or
     * {@code null} when the slot holds none.
     */
    public static DefinedFilter similarDocumentFilter(FilterStateService filterState) {
        for (DefinedFilter filter : filterState.getDefinedFilters(FilterStateService.SIMILAR_DOCUMENT)) {
            if (filter.reference() != null && filter.threshold() != null) {
                return filter;
            }
        }
        return null;
    }

    /**
     * Makes the similar documents search of the slot again with
     * {@code percent} (task T235), as the slider of the legacy menu of that
     * filter does ({@code SimilarDocumentFilter.setQuantityValue}: the query
     * is made again for the next listing, {@code App.java:2178-2182}): the
     * same reference, with its name read again from {@code source}. The caller
     * lists the results again.
     *
     * @return false, changing nothing, when the slot holds no similar
     *         documents search or the engine gives no query
     */
    public static boolean setSimilarDocumentPercent(FilterStateService filterState, IPEDMultiSource source,
            int percent) {
        DefinedFilter current = similarDocumentFilter(filterState);
        if (current == null) {
            return false;
        }
        IItem item = source.getItemByItemId(current.reference());
        String name = item != null ? item.getName() : String.valueOf(current.reference().getId());
        return setSimilarDocument(filterState, source, current.reference(), name, percent);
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
     * hash, in result order, letting hashless items through. Bound to
     * {@code source}, whose hashes it reads, and rebuilt over the source of a
     * near-live reload (task T196).
     */
    public static IResultSetFilter duplicates(IPEDMultiSource source) {
        return new DuplicatesFilter(source);
    }

    /** The duplicates filter over the hashes of one source (task T196: a {@link SourceBoundFilter}). */
    private static final class DuplicatesFilter implements SourceBoundFilter {

        private final IPEDMultiSource source;

        DuplicatesFilter(IPEDMultiSource source) {
            this.source = source;
        }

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
        public IPEDMultiSource source() {
            return source;
        }

        @Override
        public IResultSetFilter on(IPEDMultiSource target) {
            return source == null || target == null || target == source ? this : new DuplicatesFilter(target);
        }

        @Override
        public String toString() {
            return "duplicates";
        }
    }

}
