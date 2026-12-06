package iped.rcp.core.filters;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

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
 * viewers the faces to highlight (task T094). A reference may be an item of
 * the case or an image file outside it ({@link ExternalReferences}, task T107).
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
     * slot, labeled as in the legacy UI. The caller refreshes the results and
     * sorts them by score.
     */
    public static void setSimilarFaces(FilterStateService filterState, IPEDMultiSource source, IItem reference) {
        filterState.setResultSetFilter(FilterStateService.SIMILAR_FACES, similarFaces(source, reference),
                Messages.getString("FilterValue.SimilarFace") + " " + reference.getName());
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
