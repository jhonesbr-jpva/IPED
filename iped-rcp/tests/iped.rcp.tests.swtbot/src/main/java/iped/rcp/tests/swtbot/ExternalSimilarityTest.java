package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.IJobChangeListener;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCanvas;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotLabel;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRadio;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotSpinner;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.configuration.IConfigurationDirectory;
import iped.data.IItem;
import iped.data.IItemId;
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
import iped.engine.task.ImageThumbTask;
import iped.engine.task.index.IndexItem.KnnVector;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.ExternalReferences;
import iped.rcp.core.filters.ExternalReferences.FaceEncoder;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.ReferenceFaces;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.filters.SimilarityFilters.FaceOptions;
import iped.rcp.core.filters.SimilarityReference;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.ResultSorter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.filters.FiltersPanelPart;
import iped.rcp.views.filters.SimilarityFilterControl;
import iped.rcp.views.filters.SimilarityFilterGeometry;
import iped.rcp.views.similarity.FaceSelection;
import iped.rcp.views.similarity.SimilarFacesOptionsDialog;
import iped.rcp.views.similarity.SimilarityActions;

/**
 * SWTBot flow of the similarity searches from an image file outside the case
 * (task T107, FR-013, inventory SI-01 and SI-02) through the context menu of
 * the results table, as the legacy {@code MenuClass} offers them: a "Find
 * Similar Images" and a "Find Similar Faces" submenu, each with "Highlighted
 * item" and "External image..."/"External face...".
 *
 * <ul>
 * <li>each submenu follows the configuration of the case (the task enabled
 * when it was processed) and "Highlighted item" the selection of the
 * table;</li>
 * <li>"External image..." over an image lists the result of the engine search
 * with the reference of that image, sorted by score, best first, and labels
 * the filter as the legacy; over a file that is no image it shows the legacy
 * error and sets no filter;</li>
 * <li>"External face..." without the Python of IPED shows the warning of the
 * RCP and sets no filter (on Windows the Python is the one of the installation
 * root; the test points {@code iped.root} to a missing folder, so no Python is
 * loaded into the workbench);</li>
 * <li>(task T173, inventory SI-04) sorted by name, a similarity search lists
 * by score and "Clear" of the filters panel lists by name again, while a sort
 * chosen during the filter stays when it is cleared: with the similar images
 * of an external image and, on a case processed with the face recognition
 * (skipped on the copies of the reference case, which have no
 * {@code face_encodings}), with the similar faces of the highlighted
 * item;</li>
 * <li>(task T174, inventory SI-05) a similar faces search asks its options
 * first, in the legacy dialog: the score, the mode and the faces of the
 * picture, chosen with clicks, "All" and "None", with the legacy enablement;
 * OK searches with the options chosen and the next dialog opens with its
 * score and mode, Cancel searches nothing. The faces come from a stub of the
 * face recognition over a generated picture, through the test hook of
 * {@code SimilarityActions}; the dialog of the highlighted item needs a case
 * with {@code face_encodings} and is skipped on the copies of the reference
 * case.</li>
 * <li>(task T199, inventory SI-06) with a bookmark filter on, an active
 * similar images or faces filter has its control after "Clear" in the filters
 * panel: the thumbnail of the reference, painted with the outline and the
 * "x", and the legacy tips; a click on the "x" takes out only that filter,
 * the bookmark filter stays, the sort of before the search comes back (T173)
 * and the control goes, as it goes when "Clear" takes every filter out. The
 * faces of an external face come from the stub of the face recognition; the
 * similar faces of the highlighted item need a case with
 * {@code face_encodings} and are skipped on the copies of the reference
 * case.</li>
 * </ul>
 * The reference copy of the case was processed without the image similarity
 * and the face recognition, so the test switches them on in memory for the
 * menu (and back), and the external image finds nothing in that case: the
 * comparison of the results with the legacy flow on a case with features is
 * {@code ExternalSimilarityParityTest}. The native file dialog is bypassed by
 * the test hook of {@code SimilarityActions}. The test leaves no filter set
 * and the whole case listed; a test that sorted reopens the case at the end,
 * so the tests after it list their results in the engine order.
 */
public class ExternalSimilarityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalSimilarityTest.class);

    /** {@code SimilarityActions.EXTERNAL_FILE_PROP} (contract of the tests with the views bundle). */
    static final String EXTERNAL_FILE_PROP = "iped.rcp.similarity.external.file";

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long SEARCH_TIMEOUT_MS = 180_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;

    /** Names starting with "a": a listing to sort, neither empty nor the whole case (T173). */
    private static final String NAMES_WITH_A = BasicProps.NAME + ":a*";

    /** Items in which the face recognition of the processing found a face (T173). */
    private static final String WITH_FACES = ExtraProperties.FACE_COUNT + ":[1 TO *]";

    private static final String FILTERS_TAB = Messages.getString("App.appliedFilters");

    /** The label the bookmark tree gives the filter of "[No Bookmarks]" (T199). */
    private static final String NO_BOOKMARKS_LABEL = Messages.getString("BookmarksTreeModel.NoBookmarks");

    /** Title of the options dialog of the similar faces, the legacy one (T174). */
    private static final String FACES_DIALOG = legacy("MenuClass.FindSimilarFaces");

    /**
     * A query that lists no item (T174): the similar faces filter scores every
     * listed item with the {@code face_encodings} of the case, which the
     * copies of the reference case do not have.
     */
    private static final String NOTHING = BasicProps.NAME + ":zzt174nothingzz";

    /** Size of the picture of {@link #writePng}. */
    private static final int PICTURE_WIDTH = 320;
    private static final int PICTURE_HEIGHT = 240;

    /**
     * The faces of the picture that the stub of the face recognition finds
     * ({@link #stubFaces}), as {@code FaceRecognitionTask.py} stores them:
     * {@code [top, right, bottom, left]} (T174).
     */
    private static final List<List<Long>> PICTURE_FACES = List.of(List.of(30L, 100L, 110L, 20L),
            List.of(30L, 200L, 110L, 120L), List.of(130L, 300L, 220L, 220L));

    /** Length of the face encodings of the face recognition. */
    private static final int FACE_ENCODING_SIZE = 128;

    /** Attributes an external reference sets, recorded by the engine in its shared set. */
    private static final List<String> REFERENCE_ATTRIBUTES = List.of(ImageSimilarityTask.IMAGE_FEATURES,
            ImageThumbTask.HAS_THUMB, SimilarFacesSearch.FACE_FEATURES, SimilarFacesSearch.FACE_LOCATIONS);

    private final SWTBot bot = MainWindow.bot();
    private SWTBotShell main;
    private FilterStateService filterState;
    private SearchService searchService;
    private ICaseSessionManager sessions;
    private final Map<String, Boolean> enabledBefore = new LinkedHashMap<>();
    private Set<String> attributeNames;
    private Path work;

    /** Whether the test chose a sort that the session still keeps (T173). */
    private boolean sorted;

    @Before
    public void listTheCase() throws IOException {
        sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        assertNotNull("no engine configuration", ConfigurationManager.get());
        main = mainWindow();
        filterState = service(FilterStateService.class);
        searchService = service(SearchService.class);
        // the options of the similar faces are process-wide: each test starts from those of a new process (T174)
        SimilarityFilters.resetFaceOptions();
        synchronized (Item.getAllExtraAttributes()) {
            attributeNames = new HashSet<>(Item.getAllExtraAttributes());
        }
        work = Files.createTempDirectory("iped-rcp-t107-swtbot");
        SearchBarDriver.runSearch(main.bot(), "", SEARCH_TIMEOUT_MS);
    }

    @After
    public void restoreTheWorkbench() throws Exception {
        // every step runs, also after one failed (review of the wave 3
        // integration); the failures are thrown together at the end
        List<Throwable> failures = new ArrayList<>();
        // an options dialog a failed test left open would block the workbench (T174)
        attempt(failures, ExternalSimilarityTest::closeFacesDialogs);
        System.clearProperty(EXTERNAL_FILE_PROP);
        attempt(failures, () -> enabledBefore.forEach(ExternalSimilarityTest::setTaskEnabled));
        enabledBefore.clear();
        if (filterState != null) {
            attempt(failures, () -> filterState.clear(FilterStateService.SIMILAR_IMAGES));
            attempt(failures, () -> filterState.clear(FilterStateService.SIMILAR_FACES));
            // the other filter of the T199 tests
            attempt(failures, () -> filterState.clear(FilterStateService.BOOKMARKS));
        }
        if (attributeNames != null) {
            for (String name : REFERENCE_ATTRIBUTES) {
                if (!attributeNames.contains(name)) {
                    Item.getAllExtraAttributes().remove(name);
                }
            }
        }
        if (main != null) {
            if (sorted) {
                // the sort keys belong to the session (T164): reopening the case drops them
                sorted = false;
                attempt(failures, () -> SearchBarDriver.reopenCase(main.bot(), OPEN_TIMEOUT_MS));
            } else {
                // the next tests start from the whole case, in index order (clearing the
                // similar images filter gave back the sort of before the search, T173)
                attempt(failures, () -> SearchBarDriver.runSearch(main.bot(), "", SEARCH_TIMEOUT_MS));
            }
        }
        if (work != null) {
            attempt(failures, () -> deleteRecursively(work));
        }
        SimilarityFilters.resetFaceOptions();
        if (!failures.isEmpty()) {
            Throwable first = failures.get(0);
            failures.subList(1, failures.size()).forEach(first::addSuppressed);
            if (first instanceof Exception exception) {
                throw exception;
            }
            throw (Error) first;
        }
    }

    /** A step of the clean-up. */
    private interface Step {
        void run() throws Exception;
    }

    /** Runs {@code step}, keeping its failure. */
    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Exception | AssertionError e) {
            failures.add(e);
        }
    }

    // ------------------------------------------------------------------
    // The submenus

    @Test
    public void theSubmenusFollowTheConfigurationAndTheSelection() {
        SWTBotTable table = main.bot().tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        assumeTrue("the case lists no item", table.rowCount() > 0);
        String images = Messages.getString("MenuClass.FindSimilarImages");
        String faces = Messages.getString("MenuClass.FindSimilarFaces");
        String imagesCurrent = images + " > " + Messages.getString("MenuClass.FindSimilarImages.Current");
        String imagesExternal = images + " > " + Messages.getString("MenuClass.FindSimilarImages.External");
        String facesCurrent = faces + " > " + Messages.getString("MenuClass.FindSimilarFaces.Current");
        String facesExternal = faces + " > " + Messages.getString("MenuClass.FindSimilarFaces.External");

        // tasks off when the case was processed: the submenus are disabled (legacy isFeatureEnabled)
        enableTask(ImageSimilarityTask.enableParam, false);
        enableTask(FaceRecognitionConfig.enableParam, false);
        table.unselect();
        Map<String, Boolean> state = menuState(table);
        LOGGER.info("T107 similarity menu, tasks off: {}", state);
        assertEquals(Boolean.FALSE, state.get(images));
        assertEquals(Boolean.FALSE, state.get(faces));
        assertTrue("the submenu items of the legacy MenuClass: " + state,
                state.containsKey(imagesCurrent) && state.containsKey(imagesExternal)
                        && state.containsKey(facesCurrent) && state.containsKey(facesExternal));

        // tasks on, nothing highlighted: only the external searches
        enableTask(ImageSimilarityTask.enableParam, true);
        enableTask(FaceRecognitionConfig.enableParam, true);
        state = menuState(table);
        LOGGER.info("T107 similarity menu, tasks on, no selection: {}", state);
        assertEquals(Boolean.TRUE, state.get(images));
        assertEquals(Boolean.TRUE, state.get(faces));
        assertEquals(Boolean.FALSE, state.get(imagesCurrent));
        assertEquals(Boolean.TRUE, state.get(imagesExternal));
        assertEquals(Boolean.FALSE, state.get(facesCurrent));
        assertEquals(Boolean.TRUE, state.get(facesExternal));

        // a highlighted item: the searches from it too
        table.select(0);
        state = menuState(table);
        LOGGER.info("T107 similarity menu, tasks on, one item selected: {}", state);
        assertEquals(Boolean.TRUE, state.get(imagesCurrent));
        assertEquals(Boolean.TRUE, state.get(facesCurrent));
        table.unselect();
    }

    // ------------------------------------------------------------------
    // SI-01: external image

    @Test
    public void anExternalImageListsItsSimilarImagesByScore() throws Exception {
        enableTask(ImageSimilarityTask.enableParam, true);
        Path image = writePng(work.resolve("external.png"));
        long before = generation();

        clickExternal("MenuClass.FindSimilarImages", "MenuClass.FindSimilarImages.External", image);
        ResultSet sorted = waitForSortedResult(before);

        // the engine search with the reference of the image, as the legacy runs it
        IItem reference = ExternalReferences.similarImage(image);
        assertNotNull("the reference of the image", reference);
        MultiSearchResult expected = legacySimilarImages(reference);
        assertEquals("similar images of the external image", expected.getLength(), sorted.size());
        for (int i = 1; i < sorted.size(); i++) {
            assertTrue("best score first at row " + i,
                    sorted.result().getScore(i - 1) >= sorted.result().getScore(i));
        }
        assertEquals("the filter is labeled as the legacy",
                Messages.getString("FilterValue.SimilarImage") + " external.png",
                filterState.getActiveFilters().get(FilterStateService.SIMILAR_IMAGES));
        SWTBotTable table = main.bot().tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return table.rowCount() == sorted.size();
            }

            @Override
            public String getFailureMessage() {
                return "the table shows " + table.rowCount() + " rows, not the " + sorted.size() + " similar images";
            }
        }, UI_TIMEOUT_MS);
        LOGGER.info("T107 external image: {} similar images (the engine search finds {})", sorted.size(),
                expected.getLength());
    }

    @Test
    public void aFileThatIsNoImageShowsTheLegacyError() throws Exception {
        enableTask(ImageSimilarityTask.enableParam, true);
        Path text = work.resolve("notimage.txt");
        Files.writeString(text, "not an image\n", StandardCharsets.UTF_8);

        clickExternal("MenuClass.FindSimilarImages", "MenuClass.FindSimilarImages.External", text);
        SWTBotShell dialog = waitForShell(legacy("ImageSimilarity.ExternalTitle"));
        String shown = dialogText(dialog);
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);

        assertTrue("the legacy error: " + shown, shown.contains(legacy("ImageSimilarity.ExternalError")));
        assertFalse("raw key: " + shown, shown.contains("!ImageSimilarity"));
        assertNull("no filter without a reference", filterState.getResultSetFilter(FilterStateService.SIMILAR_IMAGES));
    }

    // ------------------------------------------------------------------
    // SI-02: external face without Python

    @Test
    public void anExternalFaceWithoutPythonShowsTheWarning() throws Exception {
        assumeTrue("the missing Python is simulated by a missing installation root, which only Windows reads",
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"));
        enableTask(FaceRecognitionConfig.enableParam, true);
        Path image = writePng(work.resolve("face.png"));
        String root = System.getProperty(IConfigurationDirectory.IPED_ROOT);
        System.setProperty(IConfigurationDirectory.IPED_ROOT, work.resolve("no-iped-root").toString());
        String shown;
        try {
            clickExternal("MenuClass.FindSimilarFaces", "MenuClass.FindSimilarFaces.External", image);
            SWTBotShell dialog = waitForShell(legacy("FaceSimilarity.ExternalTitle"));
            shown = dialogText(dialog);
            dialog.bot().button(IDialogConstants.OK_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
        } finally {
            if (root == null) {
                System.clearProperty(IConfigurationDirectory.IPED_ROOT);
            } else {
                System.setProperty(IConfigurationDirectory.IPED_ROOT, root);
            }
        }
        LOGGER.info("T107 external face without Python: {}", shown.replace('\n', ' '));
        assertTrue("the warning of the RCP: " + shown,
                shown.contains(Messages.getString("RcpFaceSimilarity.PythonUnavailable")));
        assertTrue("where the setup is described: " + shown,
                shown.contains(Messages.getString("RcpFaceSimilarity.SeeManual")));
        assertFalse("raw key: " + shown, shown.contains("!RcpFaceSimilarity"));
        assertNull("no filter without faces", filterState.getResultSetFilter(FilterStateService.SIMILAR_FACES));
    }

    // ------------------------------------------------------------------
    // T156: the case switched during a search

    /**
     * T156 (FR-016): the case is switched — closed and opened again, as File ▸
     * Open Case does — while the external similar images search sets its
     * filter. The Job of the search is held in a filter change listener when
     * it has set the candidate query; once the case opened again and listed
     * its items, it goes on, sets the score filter bound to the source of the
     * closed case, sees that its session is gone, takes the filter out and
     * ends canceled: the case opened since keeps no filter of the search, and
     * the search is no error (before T156 it went on with the refresh of the
     * new case, through the score filter of the closed one, which read a
     * closed index: an error status and the log "Similarity search failed").
     */
    @Test
    public void switchingTheCaseDuringASearchCancelsIt() throws Exception {
        enableTask(ImageSimilarityTask.enableParam, true);
        Path image = writePng(work.resolve("switch.png"));
        CaseSession first = sessions.getSession();
        String jobName = Messages.getString("SearchBar.Searching");

        AtomicReference<Job> held = new AtomicReference<>();
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Runnable unsubscribe = filterState.addChangeListener(() -> {
            Job job = Job.getJobManager().currentJob();
            if (job != null && jobName.equals(job.getName())
                    && filterState.getActiveFilters().containsKey(FilterStateService.SIMILAR_IMAGES)
                    && held.compareAndSet(null, job)) {
                reached.countDown();
                try {
                    release.await(SEARCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        AtomicReference<IStatus> result = new AtomicReference<>();
        CountDownLatch ended = new CountDownLatch(1);
        IJobChangeListener endOfSearch = new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                if (event.getJob() == held.get() && result.compareAndSet(null, event.getResult())) {
                    ended.countDown();
                }
            }
        };
        Job.getJobManager().addJobChangeListener(endOfSearch);
        try {
            clickExternal("MenuClass.FindSimilarImages", "MenuClass.FindSimilarImages.External", image);
            assertTrue("the search did not set its filter", reached.await(SEARCH_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            // the switch, on this thread (open() blocks on the index load), up to the listing of the case
            SearchBarDriver.reopenCase(main.bot(), SEARCH_TIMEOUT_MS);
            assertNotSame("the case must be open in another session", first, sessions.getSession());
            release.countDown();
            assertTrue("the search did not end", ended.await(SEARCH_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
            unsubscribe.run();
            Job.getJobManager().removeJobChangeListener(endOfSearch);
        }
        LOGGER.info("T156 similarity search overtaken by a case switch: {}", result.get());
        assertEquals("a search the case switch overtook ends canceled, not failed: " + result.get(), IStatus.CANCEL,
                result.get().getSeverity());
        assertNull("the case opened since got the score filter of the search",
                filterState.getResultSetFilter(FilterStateService.SIMILAR_IMAGES));
        assertFalse("the case opened since got a filter of the search: " + filterState.getActiveFilters(),
                filterState.getActiveFilters().containsKey(FilterStateService.SIMILAR_IMAGES));
    }

    // ------------------------------------------------------------------
    // SI-04: clearing the filter gives back the sort of before (T173)

    /**
     * T173 (SI-04): sorted by name, the external similar images search lists
     * its result by score, best first, and "Clear" of the filters panel lists
     * the query again sorted by name, with the indicator on the name column,
     * as the legacy {@code SimilarImagesFilterActions.clear} gives back the
     * sort keys of before the search while the table is still sorted by score.
     */
    @Test
    public void clearingTheSimilarImagesGivesBackTheSortOfBefore() throws Exception {
        enableTask(ImageSimilarityTask.enableParam, true);
        SWTBotTable table = listSortedByName(NAMES_WITH_A);

        searchSimilarImagesOf(writePng(work.resolve("sorted-by-name.png")), table);

        assertListedBy(clearTheFilters(table), NAMES_WITH_A, BasicProps.NAME, true, table);
    }

    /**
     * T173 (SI-04): a sort chosen while the similar images filter is on stays
     * when the filter is cleared: the legacy clear gives back the sort of
     * before the search only while the table is still sorted by score.
     */
    @Test
    public void aSortChosenDuringTheSimilarImagesStaysWhenTheyAreCleared() throws Exception {
        enableTask(ImageSimilarityTask.enableParam, true);
        SWTBotTable table = listSortedByName(NAMES_WITH_A);

        searchSimilarImagesOf(writePng(work.resolve("sorted-by-size.png")), table);
        SearchBarDriver.sortByHeader(main.bot(), table, BasicProps.LENGTH, SEARCH_TIMEOUT_MS);
        assertEquals(BasicProps.LENGTH + " UP", indicatorOf(table));

        assertListedBy(clearTheFilters(table), NAMES_WITH_A, BasicProps.LENGTH, true, table);
    }

    /**
     * T173 (SI-04), the two sequences with the similar faces of the
     * highlighted item ("Find Similar Faces" > "Highlighted item"): sorted by
     * name, the search and "Clear" give the name sort back; a sort by size
     * chosen during the filter stays. Needs a case processed with the face
     * recognition (items with {@code face_encodings}); the copies of the
     * reference case have none, so the test is skipped there.
     */
    @Test
    public void clearingTheSimilarFacesGivesBackTheSortOfBefore() throws Exception {
        assumeTrue("the case has no item with faces (processed without the face recognition, as the copies of the"
                + " reference case): the faces sequences need a case with face_encodings", countOf(WITH_FACES) > 0);
        enableTask(FaceRecognitionConfig.enableParam, true);
        SWTBotTable table = listSortedByName(WITH_FACES);

        searchSimilarFacesOfTheFirstRow(table);
        assertListedBy(clearTheFilters(table), WITH_FACES, BasicProps.NAME, true, table);

        searchSimilarFacesOfTheFirstRow(table);
        SearchBarDriver.sortByHeader(main.bot(), table, BasicProps.LENGTH, SEARCH_TIMEOUT_MS);
        assertEquals(BasicProps.LENGTH + " UP", indicatorOf(table));
        assertListedBy(clearTheFilters(table), WITH_FACES, BasicProps.LENGTH, true, table);
    }

    // ------------------------------------------------------------------
    // SI-05: the options of the similar faces (T174)

    /**
     * T174 (SI-05): once the faces of the picture are known, the external
     * similar faces search asks its options in the legacy dialog: the minimum
     * score 50 (1 to 100 in steps of 5), the modes with OR chosen, the count
     * of the selected faces, the hint, "All" and "None", and the picture with
     * its three faces where the legacy panel places them. A click on a face
     * leaves it out; "None" turns OK and the modes off; a click selects a face
     * again (OK on, the modes still off with one face); a click beside the
     * faces does nothing; "All" selects them all. Cancel searches nothing: no
     * filter, no new listing, the options of the engine as they were.
     */
    @Test
    public void theOptionsDialogShowsTheFacesAndCancelSearchesNothing() throws Exception {
        Path picture = writePng(work.resolve("faces.png"));
        long before = generation();
        String selectedFaces = legacy("FaceSimilarity.SelectedFaces");

        try (JobWatch search = searchExternalFaces(picture, PICTURE_FACES)) {
            SWTBotShell dialog = waitForShell(FACES_DIALOG);
            SWTBot window = dialog.bot();
            SWTBotSpinner score = window.spinnerWithId(SimilarFacesOptionsDialog.SCORE_WIDGET_ID);
            assertEquals("the score of the first search of the process", 50, score.getSelection());
            assertEquals(1, score.getMinimum());
            assertEquals(100, score.getMaximum());
            assertEquals(5, score.getIncrement());
            SWTBotRadio or = window.radioWithId(SimilarFacesOptionsDialog.OR_WIDGET_ID);
            SWTBotRadio and = window.radioWithId(SimilarFacesOptionsDialog.AND_WIDGET_ID);
            assertEquals(legacy("FaceSimilarity.ModeOR"), or.getText());
            assertEquals(legacy("FaceSimilarity.ModeAND"), and.getText());
            assertTrue("OR is the mode of the first search", or.isSelected());
            assertFalse(and.isSelected());
            assertTrue("the modes with three faces selected", or.isEnabled() && and.isEnabled());
            SWTBotLabel count = window.labelWithId(SimilarFacesOptionsDialog.COUNT_WIDGET_ID);
            assertEquals(selectedFaces + ": 3 / 3", count.getText());
            assertEquals("(" + legacy("FaceSimilarity.ClickToSelect") + ")",
                    window.labelWithId(SimilarFacesOptionsDialog.HINT_WIDGET_ID).getText());
            assertEquals(legacy("FaceSimilarity.All"),
                    window.buttonWithId(SimilarFacesOptionsDialog.ALL_WIDGET_ID).getText());
            assertEquals(legacy("FaceSimilarity.None"),
                    window.buttonWithId(SimilarFacesOptionsDialog.NONE_WIDGET_ID).getText());
            SWTBotButton ok = window.button(legacy("Ok"));
            assertTrue(ok.isEnabled());

            SWTBotCanvas canvas = window.canvasWithId(SimilarFacesOptionsDialog.PICTURE_WIDGET_ID);
            double[][] faces = screenFaces(canvas, PICTURE_FACES);
            assertArrayEquals("every face starts selected", new int[] { 0, 1, 2 }, selectedOf(canvas));

            clickFace(canvas, faces[1]);
            assertArrayEquals("a click leaves the face out", new int[] { 0, 2 }, selectedOf(canvas));
            assertEquals(selectedFaces + ": 2 / 3", count.getText());
            assertTrue(or.isEnabled() && and.isEnabled());

            window.buttonWithId(SimilarFacesOptionsDialog.NONE_WIDGET_ID).click();
            assertArrayEquals(new int[0], selectedOf(canvas));
            assertEquals(selectedFaces + ": 0 / 3", count.getText());
            assertFalse("OK needs a selected face", ok.isEnabled());
            assertFalse("the modes need two selected faces", or.isEnabled() || and.isEnabled());

            clickFace(canvas, faces[0]);
            assertArrayEquals("a click selects the face again", new int[] { 0 }, selectedOf(canvas));
            assertEquals(selectedFaces + ": 1 / 3", count.getText());
            assertTrue(ok.isEnabled());
            assertFalse(or.isEnabled() || and.isEnabled());

            canvas.click(1, 1);
            assertArrayEquals("a click beside the faces", new int[] { 0 }, selectedOf(canvas));

            window.buttonWithId(SimilarFacesOptionsDialog.ALL_WIDGET_ID).click();
            assertArrayEquals(new int[] { 0, 1, 2 }, selectedOf(canvas));
            assertEquals(selectedFaces + ": 3 / 3", count.getText());
            assertTrue(or.isEnabled() && and.isEnabled());

            window.button(legacy("Cancel")).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
            assertEquals("Cancel ends the search canceled", IStatus.CANCEL, search.await().getSeverity());
        }
        assertNull("Cancel sets no filter", filterState.getResultSetFilter(FilterStateService.SIMILAR_FACES));
        assertFalse(filterState.getActiveFilters().containsKey(FilterStateService.SIMILAR_FACES));
        assertEquals("Cancel lists nothing", before, generation());
        assertEquals("the options of the next dialog", new FaceOptions(50, FaceOptions.OR, null),
                SimilarityFilters.faceOptions());
        assertEquals("the options of the engine as they were", 50, SimilarFacesSearch.getMinScore());
        assertEquals(0, engineStatic("mode"));
        assertNull(engineStatic("selectedIdxs"));
    }

    /**
     * T174 (SI-05): OK searches with the options chosen — score 65, mode AND,
     * the second face left out — given to the engine as the legacy OK gives
     * them ({@code SimilarFacesSearch.setMinScore}, {@code setMode},
     * {@code setSelectedIdxs}), with the filter of the picture, listed by
     * score; the next search opens with the score and the mode of this one
     * and every face selected, and its Cancel leaves the search of before as
     * it is. The listing is empty ({@link #NOTHING}).
     */
    @Test
    public void theChosenOptionsSearchAndTheNextDialogOpensWithThem() throws Exception {
        SearchBarDriver.runSearch(main.bot(), NOTHING, SEARCH_TIMEOUT_MS);
        String label = Messages.getString("FilterValue.SimilarFace") + " faces.png";
        long before = generation();

        try (JobWatch search = searchExternalFaces(writePng(work.resolve("faces.png")), PICTURE_FACES)) {
            SWTBotShell dialog = waitForShell(FACES_DIALOG);
            SWTBot window = dialog.bot();
            window.spinnerWithId(SimilarFacesOptionsDialog.SCORE_WIDGET_ID).setSelection(65);
            window.radioWithId(SimilarFacesOptionsDialog.AND_WIDGET_ID).click();
            SWTBotCanvas canvas = window.canvasWithId(SimilarFacesOptionsDialog.PICTURE_WIDGET_ID);
            clickFace(canvas, screenFaces(canvas, PICTURE_FACES)[1]);
            assertArrayEquals(new int[] { 0, 2 }, selectedOf(canvas));
            window.button(legacy("Ok")).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
            assertEquals("OK ends the search", IStatus.OK, search.await().getSeverity());
        }
        ResultSet byScore = waitForSortedResult(before);
        assertEquals("the query of before the search", NOTHING, byScore.queryText());
        assertEquals(0, byScore.size());
        assertEquals("the filter is labeled as the legacy", label,
                filterState.getActiveFilters().get(FilterStateService.SIMILAR_FACES));
        IItem reference = SimilarityFilters.similarFacesReference(filterState);
        assertNotNull("the reference of the filter", reference);
        assertEquals("faces.png", reference.getName());
        assertOptions(65, FaceOptions.AND, Set.of(0, 2));

        long afterTheSearch = generation();
        try (JobWatch again = searchExternalFaces(writePng(work.resolve("again.png")), PICTURE_FACES)) {
            SWTBotShell dialog = waitForShell(FACES_DIALOG);
            SWTBot window = dialog.bot();
            assertEquals("the score of the last search", 65,
                    window.spinnerWithId(SimilarFacesOptionsDialog.SCORE_WIDGET_ID).getSelection());
            assertTrue("the mode of the last search",
                    window.radioWithId(SimilarFacesOptionsDialog.AND_WIDGET_ID).isSelected());
            assertFalse(window.radioWithId(SimilarFacesOptionsDialog.OR_WIDGET_ID).isSelected());
            assertEquals("every face of the new picture", legacy("FaceSimilarity.SelectedFaces") + ": 3 / 3",
                    window.labelWithId(SimilarFacesOptionsDialog.COUNT_WIDGET_ID).getText());
            window.button(legacy("Cancel")).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
            assertEquals(IStatus.CANCEL, again.await().getSeverity());
        }
        assertSame("Cancel keeps the search of before", reference, SimilarityFilters.similarFacesReference(filterState));
        assertEquals(label, filterState.getActiveFilters().get(FilterStateService.SIMILAR_FACES));
        assertEquals("Cancel lists nothing", afterTheSearch, generation());
        assertOptions(65, FaceOptions.AND, Set.of(0, 2));
    }

    /**
     * T174 (SI-05): with one face there is nothing to choose, as in the legacy
     * dialog — no modes, no count, no hint, no "All" or "None", and a click on
     * the face changes nothing — and OK is enabled; a reference whose picture
     * does not decode shows no picture.
     */
    @Test
    public void withOneFaceOrWithoutPictureThereIsNothingToChoose() throws Exception {
        List<String> choosing = List.of(SimilarFacesOptionsDialog.OR_WIDGET_ID,
                SimilarFacesOptionsDialog.AND_WIDGET_ID, SimilarFacesOptionsDialog.COUNT_WIDGET_ID,
                SimilarFacesOptionsDialog.HINT_WIDGET_ID, SimilarFacesOptionsDialog.ALL_WIDGET_ID,
                SimilarFacesOptionsDialog.NONE_WIDGET_ID);
        List<List<Long>> oneFace = PICTURE_FACES.subList(0, 1);
        try (JobWatch search = searchExternalFaces(writePng(work.resolve("one.png")), oneFace)) {
            SWTBotShell dialog = waitForShell(FACES_DIALOG);
            Set<String> ids = widgetIds(dialog);
            assertTrue("the score and the picture: " + ids, ids.contains(SimilarFacesOptionsDialog.SCORE_WIDGET_ID)
                    && ids.contains(SimilarFacesOptionsDialog.PICTURE_WIDGET_ID));
            for (String id : choosing) {
                assertFalse(id + " with one face", ids.contains(id));
            }
            SWTBotCanvas canvas = dialog.bot().canvasWithId(SimilarFacesOptionsDialog.PICTURE_WIDGET_ID);
            clickFace(canvas, screenFaces(canvas, oneFace)[0]);
            assertArrayEquals("a click changes nothing with one face", new int[] { 0 }, selectedOf(canvas));
            assertTrue(dialog.bot().button(legacy("Ok")).isEnabled());
            dialog.bot().button(legacy("Cancel")).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
            assertEquals(IStatus.CANCEL, search.await().getSeverity());
        }

        Path text = work.resolve("notimage.png");
        Files.writeString(text, "not an image\n", StandardCharsets.UTF_8);
        try (JobWatch search = searchExternalFaces(text, PICTURE_FACES)) {
            SWTBotShell dialog = waitForShell(FACES_DIALOG);
            Set<String> ids = widgetIds(dialog);
            assertTrue("the score: " + ids, ids.contains(SimilarFacesOptionsDialog.SCORE_WIDGET_ID));
            assertFalse("no picture: " + ids, ids.contains(SimilarFacesOptionsDialog.PICTURE_WIDGET_ID));
            for (String id : choosing) {
                assertFalse(id + " without picture", ids.contains(id));
            }
            assertTrue(dialog.bot().button(legacy("Ok")).isEnabled());
            dialog.bot().button(legacy("Cancel")).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
            assertEquals(IStatus.CANCEL, search.await().getSeverity());
        }
        assertNull("Cancel sets no filter", filterState.getResultSetFilter(FilterStateService.SIMILAR_FACES));
    }

    /**
     * T174 (SI-05): "Highlighted item" asks the options too, over the faces of
     * the item, and its Cancel sets no filter. Needs a case processed with the
     * face recognition: skipped on the copies of the reference case.
     */
    @Test
    public void theHighlightedItemAsksTheOptionsOverItsFaces() throws Exception {
        assumeTrue("the case has no item with faces (processed without the face recognition, as the copies of the"
                + " reference case): the dialog of an item needs a case with face_encodings", countOf(WITH_FACES) > 0);
        enableTask(FaceRecognitionConfig.enableParam, true);
        SWTBotTable table = SearchBarDriver.runSearch(main.bot(), WITH_FACES, SEARCH_TIMEOUT_MS);
        assumeTrue("no item with faces listed", table.rowCount() > 0);
        long before = generation();
        try (JobWatch search = new JobWatch(Messages.getString("SearchBar.Searching"))) {
            table.select(0);
            table.contextMenu().menu(Messages.getString("MenuClass.FindSimilarFaces"))
                    .menu(Messages.getString("MenuClass.FindSimilarFaces.Current")).click();
            SWTBotShell dialog = waitForShell(FACES_DIALOG);
            Set<String> ids = widgetIds(dialog);
            assertTrue(ids.contains(SimilarFacesOptionsDialog.SCORE_WIDGET_ID));
            int faces = 0;
            if (ids.contains(SimilarFacesOptionsDialog.PICTURE_WIDGET_ID)) {
                SWTBotCanvas canvas = dialog.bot().canvasWithId(SimilarFacesOptionsDialog.PICTURE_WIDGET_ID);
                faces = publishedFaces(canvas).length;
                assertEquals("every face starts selected", faces, selectedOf(canvas).length);
            }
            assertEquals("the modes and the count with more than one face: " + ids, faces > 1,
                    ids.contains(SimilarFacesOptionsDialog.COUNT_WIDGET_ID));
            if (faces > 1) {
                assertEquals(legacy("FaceSimilarity.SelectedFaces") + ": " + faces + " / " + faces,
                        dialog.bot().labelWithId(SimilarFacesOptionsDialog.COUNT_WIDGET_ID).getText());
            }
            LOGGER.info("T174 options dialog of the highlighted item: {} faces, widgets {}", faces, ids);
            dialog.bot().button(legacy("Cancel")).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
            assertEquals(IStatus.CANCEL, search.await().getSeverity());
        }
        assertNull("Cancel sets no filter", filterState.getResultSetFilter(FilterStateService.SIMILAR_FACES));
        assertEquals("Cancel lists nothing", before, generation());
    }

    // ------------------------------------------------------------------
    // SI-06: the controls of the similarity filters in the filters panel (T199)

    /**
     * T199 (SI-06): sorted by name, with a bookmark filter on — the items of
     * a bookmark of the case, listed from the whole case, or, in a case
     * without bookmarked items, the items of {@code name:a*} without
     * bookmarks —, the external similar images search shows, after "Clear"
     * of the filters panel, the control of its filter: the thumbnail of the
     * image painted on the light rounded rectangle with the red outline and
     * the "x", and the legacy tips — over the thumbnail the kind of filter,
     * the external reference and its name, over the "x" the remove tip. A
     * click on the "x" takes out only the similar images filter: the bookmark
     * filter stays, the listing is again the one of before the search, row by
     * row, sorted by name (T173), and the control goes. It goes too when the
     * filter is cleared another way: a new search shows it again with the new
     * reference, and "Clear" takes it away with every filter.
     */
    @Test
    public void theControlOfTheSimilarImagesShowsTheReferenceAndItsXClearsOnlyThatFilter() throws Exception {
        enableTask(ImageSimilarityTask.enableParam, true);
        listSortedByName(NAMES_WITH_A);
        String bookmarkFilter = setBookmarkFilter(true);
        // the whole case through the bookmark filter, or name:a* without bookmarks, still by name (T164)
        SWTBotTable table = SearchBarDriver.runSearch(main.bot(),
                NO_BOOKMARKS_LABEL.equals(bookmarkFilter) ? NAMES_WITH_A : "", SEARCH_TIMEOUT_MS);
        ResultSet bookmarked = searchService.getCurrent();
        assertEquals("the sort of the session follows the search", BasicProps.NAME, bookmarked.sortField());
        LOGGER.info("T199: '{}' lists {} items through the bookmark filter {}", bookmarked.queryText(),
                bookmarked.size(), bookmarkFilter);
        try (FiltersTab filtersTab = new FiltersTab()) {
            waitForHidden(SimilarityFilterControl.IMAGES_WIDGET_ID);
            waitForHidden(SimilarityFilterControl.FACES_WIDGET_ID);

            searchSimilarImagesOf(writePng(work.resolve("reference.png")), table);
            Canvas control = waitForControl(SimilarityFilterControl.IMAGES_WIDGET_ID, "reference.png");
            assertTrue("an image file outside the case", referenceOf(control).external());
            assertArrayEquals("the thumbnail of the external search, the picture of 320 x 240 in 256 x 192",
                    new int[] { 256, 192 }, thumbnailOf(control));
            assertPainted(control);
            assertTips(control, "ImageSimilarity", true, "reference.png");
            waitForHidden(SimilarityFilterControl.FACES_WIDGET_ID);

            ResultSet listed = clickTheX(control, table);
            Map<String, String> active = filterState.getActiveFilters();
            assertFalse("the x takes out the similar images filter: " + active,
                    active.containsKey(FilterStateService.SIMILAR_IMAGES));
            assertEquals("the bookmark filter stays: " + active, bookmarkFilter,
                    active.get(FilterStateService.BOOKMARKS));
            assertSameListing(bookmarked, listed, table);
            waitForHidden(SimilarityFilterControl.IMAGES_WIDGET_ID);
            LOGGER.info("T199: the x of the similar images control listed '{}' again by {} ({} items), {} kept",
                    listed.queryText(), listed.sortField(), listed.size(), active.keySet());

            // cleared another way: a new search shows the control again, "Clear" takes it away
            searchSimilarImagesOf(writePng(work.resolve("again.png")), table);
            waitForControl(SimilarityFilterControl.IMAGES_WIDGET_ID, "again.png");
            clearTheFilters(table);
            waitForHidden(SimilarityFilterControl.IMAGES_WIDGET_ID);
        }
    }

    /**
     * T199 (SI-06): the control of the similar faces filter of an external
     * face — the faces of the picture come from the stub of the face
     * recognition, as in the T174 tests — with a bookmark filter on and the
     * table sorted by name: the thumbnail of the picture, painted, and the
     * legacy tips of the similar faces filter; the "x" takes out only that
     * filter, with the reference the viewers highlight, the bookmark filter
     * stays and the sort by name comes back (T173). The query lists nothing
     * ({@link #NOTHING}): the filter scores every listed item with the
     * {@code face_encodings} of the case, which the copies of the reference
     * case do not have; the similar faces of an item of the case are
     * {@link #theControlOfTheSimilarFacesOfAnItemOfTheCaseClearsOnlyThatFilter}.
     */
    @Test
    public void theControlOfTheSimilarFacesOfAnExternalFaceClearsOnlyThatFilter() throws Exception {
        SWTBotTable table = listSortedByName(NAMES_WITH_A);
        String bookmarkFilter = setBookmarkFilter(true);
        SearchBarDriver.runSearch(main.bot(), NOTHING, SEARCH_TIMEOUT_MS);
        ResultSet before = searchService.getCurrent();
        assertEquals("the sort of the session", BasicProps.NAME, before.sortField());
        try (FiltersTab filtersTab = new FiltersTab()) {
            waitForHidden(SimilarityFilterControl.FACES_WIDGET_ID);
            try (JobWatch search = searchExternalFaces(writePng(work.resolve("faces.png")), PICTURE_FACES)) {
                SWTBotShell dialog = waitForShell(FACES_DIALOG);
                dialog.bot().button(legacy("Ok")).click();
                bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
                assertEquals("OK ends the search", IStatus.OK, search.await().getSeverity());
            }
            waitForSortedResult(before.generation());
            Canvas control = waitForControl(SimilarityFilterControl.FACES_WIDGET_ID, "faces.png");
            assertTrue("an image file outside the case", referenceOf(control).external());
            assertNotNull("the thumbnail of the picture", thumbnailOf(control));
            assertPainted(control);
            assertTips(control, "FaceSimilarity", true, "faces.png");
            waitForHidden(SimilarityFilterControl.IMAGES_WIDGET_ID);

            ResultSet listed = clickTheX(control, table);
            Map<String, String> active = filterState.getActiveFilters();
            assertFalse("the x takes out the similar faces filter: " + active,
                    active.containsKey(FilterStateService.SIMILAR_FACES));
            assertNull("with the reference the viewers highlight", SimilarityFilters.similarFacesReference(filterState));
            assertEquals("the bookmark filter stays: " + active, bookmarkFilter,
                    active.get(FilterStateService.BOOKMARKS));
            assertEquals("the query of before the search", NOTHING, listed.queryText());
            assertEquals("the sort of before the search comes back", BasicProps.NAME, listed.sortField());
            assertTrue(listed.sortAscending());
            waitForHidden(SimilarityFilterControl.FACES_WIDGET_ID);
            LOGGER.info("T199: the x of the similar faces control of an external face listed '{}' by {}, {} kept",
                    listed.queryText(), listed.sortField(), active.keySet());
        }
    }

    /**
     * T199 (SI-06): the control of the similar faces of the highlighted item,
     * a reference of the case, with a bookmark filter on and the table sorted
     * by name: the tips name the reference face of the case, and the "x"
     * takes out only the similar faces filter and lists again what was listed
     * before the search, sorted by name (T173). Needs a case processed with
     * the face recognition (items with {@code face_encodings}); the copies of
     * the reference case have none, so the test is skipped there.
     */
    @Test
    public void theControlOfTheSimilarFacesOfAnItemOfTheCaseClearsOnlyThatFilter() throws Exception {
        assumeTrue("the case has no item with faces (processed without the face recognition, as the copies of the"
                + " reference case): the faces leg of T199 needs a case with face_encodings", countOf(WITH_FACES) > 0);
        enableTask(FaceRecognitionConfig.enableParam, true);
        SWTBotTable table = listSortedByName(WITH_FACES);
        long beforeTheFilter = generation();
        String bookmarkFilter = setBookmarkFilter(false);
        searchService.refresh();
        ResultSet bookmarked = waitForListing(beforeTheFilter, table, "the bookmark filter");
        assumeTrue("no item with faces and without bookmarks", bookmarked.size() > 0);
        String name = sessions.getSession().getSource().getItemByItemId(bookmarked.result().getItem(0)).getName();
        try (FiltersTab filtersTab = new FiltersTab()) {
            waitForHidden(SimilarityFilterControl.FACES_WIDGET_ID);
            searchSimilarFacesOfTheFirstRow(table);
            Canvas control = waitForControl(SimilarityFilterControl.FACES_WIDGET_ID, name);
            assertFalse("an item of the case", referenceOf(control).external());
            assertTips(control, "FaceSimilarity", false, name);

            ResultSet listed = clickTheX(control, table);
            Map<String, String> active = filterState.getActiveFilters();
            assertFalse("the x takes out the similar faces filter: " + active,
                    active.containsKey(FilterStateService.SIMILAR_FACES));
            assertEquals("the bookmark filter stays: " + active, bookmarkFilter,
                    active.get(FilterStateService.BOOKMARKS));
            assertSameListing(bookmarked, listed, table);
            waitForHidden(SimilarityFilterControl.FACES_WIDGET_ID);
            LOGGER.info("T199: the x of the similar faces control of {} listed '{}' again by {} ({} items)", name,
                    listed.queryText(), listed.sortField(), listed.size());
        }
    }

    // ------------------------------------------------------------------
    // helpers of the controls of the similarity filters (T199)

    /**
     * Sets a bookmark filter as the bookmark tree sets it, with its label
     * (T199): the other filter, which the "x" of a similarity filter leaves
     * on. With {@code ofABookmark}, the items of the first bookmark of the
     * case, by name, that has items — a filter that narrows the whole case —
     * when there is one; otherwise the items without bookmarks ("[No
     * Bookmarks]"). The caller lists through it.
     *
     * @return the label of the filter
     */
    private String setBookmarkFilter(boolean ofABookmark) throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        if (ofABookmark) {
            MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
            for (String name : new TreeSet<>(source.getMultiBookmarks().getBookmarkSet())) {
                if (source.getMultiBookmarks().filterBookmarks(all, Set.of(name)).getLength() > 0) {
                    Set<String> names = new LinkedHashSet<>(List.of(name));
                    filterState.setResultSetFilter(FilterStateService.BOOKMARKS,
                            BookmarkFilters.selection(names, false), names.toString());
                    return names.toString();
                }
            }
            LOGGER.info("T199: the case has no bookmarked item: the bookmark filter is {}", NO_BOOKMARKS_LABEL);
        }
        filterState.setResultSetFilter(FilterStateService.BOOKMARKS, BookmarkFilters.selection(Set.of(), true),
                NO_BOOKMARKS_LABEL);
        return NO_BOOKMARKS_LABEL;
    }

    /** Waits until the table lists a result set newer than {@code before}, its columns settled (T199). */
    private ResultSet waitForListing(long before, SWTBotTable table, String what) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > before && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation();
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                return what + " did not list a new result: active "
                        + (current == null ? "none" : "generation " + current.generation() + " (before " + before + ")")
                        + ", table rows=" + table.rowCount() + ", columns settled for generation "
                        + SearchBarDriver.columnsSettled(table);
            }
        }, SEARCH_TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /**
     * {@code listed}, the listing the "x" of a similarity filter made, is
     * {@code expected}, the listing of before the search: the same query, the
     * same rows in the same order and the same sort, with its indicator
     * (T199, T173).
     */
    private static void assertSameListing(ResultSet expected, ResultSet listed, SWTBotTable table) {
        assertEquals("the query of before the search is listed again", expected.queryText(), listed.queryText());
        assertFalse("a result set of a query is not a sort", listed.fromSort());
        assertEquals("the sort of before the search comes back", expected.sortField(), listed.sortField());
        assertEquals("the sort direction of before the search", expected.sortAscending(), listed.sortAscending());
        assertEquals("the rows of before the search", expected.size(), listed.size());
        for (int i = 0; i < expected.size(); i++) {
            IItemId before = expected.result().getItem(i);
            IItemId after = listed.result().getItem(i);
            if (!before.equals(after)) {
                fail("row " + i + " holds " + after.getSourceId() + "/" + after.getId() + ", before the search "
                        + before.getSourceId() + "/" + before.getId());
            }
        }
        assertEquals("the indicator of the sort of before the search",
                expected.sortField() + (expected.sortAscending() ? " UP" : " DOWN"), indicatorOf(table));
    }

    /**
     * The tab of the filters panel shown until closed, then the tab its stack
     * showed before (T199); looked up under the main window.
     */
    private final class FiltersTab implements AutoCloseable {

        private final SWTBotCTabItem tab;
        private final CTabItem previous;

        FiltersTab() {
            tab = main.bot().cTabItem(FILTERS_TAB);
            previous = UIThreadRunnable.syncExec((Result<CTabItem>) () -> tab.widget.getParent().getSelection());
            tab.activate();
        }

        @Override
        public void close() {
            if (previous != null && previous != tab.widget
                    && UIThreadRunnable.syncExec((Result<Boolean>) () -> !previous.isDisposed())) {
                new SWTBotCTabItem(previous).activate();
            }
        }
    }

    /** The control of a similarity filter with the SWTBot id {@code id}, or null before the panel exists. */
    private Canvas control(String id) {
        Shell shell = main.widget;
        return UIThreadRunnable.syncExec((Result<Canvas>) () -> shell.isDisposed() ? null : find(shell, id));
    }

    private static Canvas find(Control control, String id) {
        if (control instanceof Canvas canvas && id.equals(canvas.getData(SearchBarPart.SWTBOT_KEY))) {
            return canvas;
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                Canvas found = find(child, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Waits until the control {@code id} shows the reference {@code name}, laid out at the legacy size (T199). */
    private Canvas waitForControl(String id, String name) {
        AtomicReference<Canvas> shown = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                Canvas control = control(id);
                shown.set(control);
                return control != null && UIThreadRunnable.syncExec((Result<Boolean>) () -> {
                    Rectangle area = control.getClientArea();
                    return control.getVisible()
                            && control.getData(SimilarityFilterControl.REFERENCE_KEY) instanceof SimilarityReference r
                            && name.equals(r.name()) && area.width == SimilarityFilterGeometry.WIDTH
                            && area.height == SimilarityFilterGeometry.HEIGHT;
                });
            }

            @Override
            public String getFailureMessage() {
                return "the control " + id + " does not show " + name + ": " + describe(shown.get());
            }
        }, UI_TIMEOUT_MS);
        return shown.get();
    }

    /** Waits until the control {@code id} is hidden, with no reference (T199). */
    private void waitForHidden(String id) {
        AtomicReference<Canvas> hidden = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                Canvas control = control(id);
                hidden.set(control);
                return control != null && UIThreadRunnable.syncExec((Result<Boolean>) () -> !control.getVisible()
                        && control.getData(SimilarityFilterControl.REFERENCE_KEY) == null);
            }

            @Override
            public String getFailureMessage() {
                return "the control " + id + " is not hidden: " + describe(hidden.get());
            }
        }, UI_TIMEOUT_MS);
    }

    /** What a control shows, for the failure messages. */
    private static String describe(Canvas control) {
        if (control == null) {
            return "no such control in the main window";
        }
        return UIThreadRunnable.syncExec((StringResult) () -> control.isDisposed() ? "disposed"
                : "visible=" + control.getVisible() + ", reference="
                        + control.getData(SimilarityFilterControl.REFERENCE_KEY) + ", client area "
                        + control.getClientArea());
    }

    private static SimilarityReference referenceOf(Canvas control) {
        return UIThreadRunnable.syncExec((Result<SimilarityReference>) () -> (SimilarityReference) control
                .getData(SimilarityFilterControl.REFERENCE_KEY));
    }

    private static int[] thumbnailOf(Canvas control) {
        return UIThreadRunnable
                .syncExec((Result<int[]>) () -> (int[]) control.getData(SimilarityFilterControl.THUMBNAIL_KEY));
    }

    /** Where the parts of the control are, as it lays them out. UI thread. */
    private static SimilarityFilterGeometry.Placement placementOf(Canvas control) {
        Rectangle area = control.getClientArea();
        int[] thumbnail = (int[]) control.getData(SimilarityFilterControl.THUMBNAIL_KEY);
        return SimilarityFilterGeometry.of(area.width, area.height, thumbnail == null ? 0 : thumbnail[0],
                thumbnail == null ? 0 : thumbnail[1]);
    }

    /**
     * The control as it paints itself, painted into an image (its paint
     * listener with the GC of the image): the red outline on the left, the
     * picture of {@link #writePng} in the middle of the thumbnail — its
     * gradients there, about {@code 0x8080}60 —, the dark gray "x" and the
     * light background above it (T199).
     */
    private static void assertPainted(Canvas control) {
        int[] pixels = UIThreadRunnable.syncExec((Result<int[]>) () -> {
            Rectangle area = control.getClientArea();
            SimilarityFilterGeometry.Placement placement = placementOf(control);
            Image image = new Image(control.getDisplay(), area.width, area.height);
            try {
                GC gc = new GC(image);
                try {
                    Event paint = new Event();
                    paint.gc = gc;
                    paint.width = area.width;
                    paint.height = area.height;
                    control.notifyListeners(SWT.Paint, paint);
                } finally {
                    gc.dispose();
                }
                ImageData data = image.getImageData();
                int closeX = placement.closeX();
                int closeY = placement.closeY();
                int darkest = 0xFFFFFF;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int rgb = rgbAt(data, closeX + dx, closeY + dy);
                        if (brightness(rgb) < brightness(darkest)) {
                            darkest = rgb;
                        }
                    }
                }
                return new int[] { rgbAt(data, SimilarityFilterGeometry.INSET, area.height / 2),
                        rgbAt(data, placement.imageX() + placement.imageWidth() / 2,
                                placement.imageY() + placement.imageHeight() / 2),
                        darkest, rgbAt(data, closeX, closeY - SimilarityFilterGeometry.CLOSE_SIZE - 3) };
            } finally {
                image.dispose();
            }
        });
        String painted = String.format("outline %06x, thumbnail %06x, x %06x, background %06x", pixels[0], pixels[1],
                pixels[2], pixels[3]);
        LOGGER.info("T199: the control paints {}", painted);
        int outline = pixels[0];
        assertTrue("the red outline: " + painted,
                red(outline) > 0xC0 && green(outline) < 0x70 && blue(outline) < 0x70);
        int thumbnail = pixels[1];
        assertTrue("the middle of the picture in the thumbnail: " + painted, Math.abs(red(thumbnail) - 0x80) < 0x28
                && Math.abs(green(thumbnail) - 0x80) < 0x28 && Math.abs(blue(thumbnail) - 0x60) < 0x28);
        int cross = pixels[2];
        assertTrue("the dark gray x: " + painted, brightness(cross) < 0x90 && Math.abs(red(cross) - green(cross)) < 0x18
                && Math.abs(green(cross) - blue(cross)) < 0x18);
        int background = pixels[3];
        assertTrue("the light background: " + painted,
                red(background) > 0xD8 && green(background) > 0xD8 && blue(background) > 0xD8);
    }

    private static int rgbAt(ImageData data, int x, int y) {
        org.eclipse.swt.graphics.RGB rgb = data.palette.getRGB(data.getPixel(x, y));
        return rgb.red << 16 | rgb.green << 8 | rgb.blue;
    }

    private static int red(int rgb) {
        return (rgb >> 16) & 0xFF;
    }

    private static int green(int rgb) {
        return (rgb >> 8) & 0xFF;
    }

    private static int blue(int rgb) {
        return rgb & 0xFF;
    }

    private static int brightness(int rgb) {
        return Math.max(red(rgb), Math.max(green(rgb), blue(rgb)));
    }

    /**
     * The legacy tips of the control (T199): over the "x" the remove tip,
     * over the thumbnail the kind of filter, the kind of reference and its
     * name, as the pointer moves there.
     */
    private static void assertTips(Canvas control, String kind, boolean external, String name) {
        String reference = legacy(kind + ".FilterTipTitle") + "\n"
                + legacy(kind + (external ? ".FilterTipExternal" : ".FilterTipInternal")) + ": " + name;
        String remove = legacy(kind + ".RemoveFilter");
        String[] tips = UIThreadRunnable.syncExec((Result<String[]>) () -> {
            SimilarityFilterGeometry.Placement placement = placementOf(control);
            String overTheX = tipAt(control, placement.closeX(), placement.closeY());
            String overTheThumbnail = tipAt(control, placement.split() - 2, placement.closeY());
            String rightOfTheThumbnail = tipAt(control, placement.split(), placement.closeY());
            return new String[] { overTheX, overTheThumbnail, rightOfTheThumbnail };
        });
        LOGGER.info("T199: the tips of the control: '{}' and '{}'", tips[1].replace('\n', '|'), tips[0]);
        assertEquals("the tip over the x", remove, tips[0]);
        assertEquals("the tip over the thumbnail", reference, tips[1]);
        assertEquals("the tip from the right edge of the thumbnail on", remove, tips[2]);
        for (String tip : tips) {
            assertFalse("raw key: " + tip, tip.contains("!"));
        }
    }

    /** The tip of the control once the pointer moves to {@code x}, {@code y}. UI thread. */
    private static String tipAt(Canvas control, int x, int y) {
        Event move = new Event();
        move.x = x;
        move.y = y;
        control.notifyListeners(SWT.MouseMove, move);
        return control.getToolTipText();
    }

    /**
     * Clicks the "x" of the control of a similarity filter and waits until
     * the table lists the result of the clear (T199).
     */
    private ResultSet clickTheX(Canvas control, SWTBotTable table) {
        long before = generation();
        int[] center = UIThreadRunnable.syncExec((Result<int[]>) () -> {
            SimilarityFilterGeometry.Placement placement = placementOf(control);
            return new int[] { placement.closeX(), placement.closeY() };
        });
        new SWTBotCanvas(control).click(center[0], center[1]);
        return waitForListing(before, table, "the x of the control");
    }

    // ------------------------------------------------------------------
    // helpers

    /**
     * Lists {@code query} without filters and sorts it by name with a click
     * on the name header (T173). A sort or a filter an earlier test left goes
     * first, with the session (the sort keys and the filters belong to it).
     */
    private SWTBotTable listSortedByName(String query) {
        SWTBot window = main.bot();
        ResultSet current = searchService.getCurrent();
        if (filterState.hasFilters() || current != null && current.sortField() != null) {
            SearchBarDriver.reopenCase(window, OPEN_TIMEOUT_MS);
        }
        SWTBotTable table = SearchBarDriver.runSearch(window, query, SEARCH_TIMEOUT_MS);
        assumeTrue("the case must list more than one item for '" + query + "'", table.rowCount() > 1);
        sorted = true;
        ResultSet byName = SearchBarDriver.sortByHeader(window, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
        assertTrue(byName.sortAscending());
        assertEquals(BasicProps.NAME + " UP", indicatorOf(table));
        return table;
    }

    /** The external similar images search of {@code image}, listed by score, best first (T173). */
    private ResultSet searchSimilarImagesOf(Path image, SWTBotTable table) {
        long before = generation();
        clickExternal("MenuClass.FindSimilarImages", "MenuClass.FindSimilarImages.External", image);
        return listedByScore(waitForSortedResult(before), table);
    }

    /**
     * The similar faces search of the item of the first row, with the options
     * its dialog opens with (T174), listed by score, best first (T173).
     */
    private ResultSet searchSimilarFacesOfTheFirstRow(SWTBotTable table) {
        long before = generation();
        table.select(0);
        table.contextMenu().menu(Messages.getString("MenuClass.FindSimilarFaces"))
                .menu(Messages.getString("MenuClass.FindSimilarFaces.Current")).click();
        SWTBotShell options = waitForShell(FACES_DIALOG);
        options.bot().button(legacy("Ok")).click();
        bot.waitUntil(Conditions.shellCloses(options), UI_TIMEOUT_MS);
        return listedByScore(waitForSortedResult(before), table);
    }

    /**
     * Starts the external similar faces search of {@code picture} through the
     * test hook of {@link SimilarityActions}, with the stub of the face
     * recognition that finds the faces at {@code locations} (T174), as the
     * menu item starts it: on the UI thread, in the window of the workbench.
     *
     * @return the watch of the Job of the search
     */
    private JobWatch searchExternalFaces(Path picture, List<List<Long>> locations) {
        JobWatch search = new JobWatch(legacy("FaceSimilarity.LoadingFace"));
        Shell shell = main.widget;
        UIThreadRunnable.syncExec((VoidResult) () -> {
            UISynchronize uiSync = ((MWindow) shell.getData("modelElement")).getContext().get(UISynchronize.class);
            SimilarityActions.searchSimilarFacesExternal(shell, picture, stubFaces(locations), sessions, filterState,
                    searchService, uiSync);
        });
        return search;
    }

    /**
     * The stub of the face recognition (T174): it stores the faces at
     * {@code locations} as {@code FaceRecognitionTask.py} does — the locations
     * as lists of numbers and a distinct encoding of {@value #FACE_ENCODING_SIZE}
     * doubles per face.
     */
    private static FaceEncoder stubFaces(List<List<Long>> locations) {
        return (item, canceled) -> {
            List<KnnVector> encodings = new ArrayList<>();
            for (int face = 0; face < locations.size(); face++) {
                double[] encoding = new double[FACE_ENCODING_SIZE];
                for (int i = 0; i < encoding.length; i++) {
                    encoding[i] = Math.sin(face * FACE_ENCODING_SIZE + i) / 10;
                }
                encodings.add(new KnnVector(encoding));
            }
            item.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, encodings);
            item.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, new ArrayList<>(locations));
        };
    }

    /**
     * The end of the first Job named {@code name} that ends once the watch is
     * created (T174).
     */
    private static final class JobWatch implements AutoCloseable {

        private final String name;
        private final AtomicReference<IStatus> result = new AtomicReference<>();
        private final CountDownLatch ended = new CountDownLatch(1);
        private final IJobChangeListener listener = new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                if (name.equals(event.getJob().getName()) && result.compareAndSet(null, event.getResult())) {
                    ended.countDown();
                }
            }
        };

        JobWatch(String name) {
            this.name = name;
            Job.getJobManager().addJobChangeListener(listener);
        }

        /** The status the Job ended with. */
        IStatus await() throws InterruptedException {
            assertTrue("the Job '" + name + "' did not end", ended.await(SEARCH_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            return result.get();
        }

        /**
         * Waits for the end of the Job, closing the options dialogs a failed
         * test left open, which the Job waits for; then stops watching.
         */
        @Override
        public void close() {
            long deadline = System.currentTimeMillis() + SEARCH_TIMEOUT_MS;
            try {
                while (!ended.await(200, TimeUnit.MILLISECONDS) && System.currentTimeMillis() < deadline) {
                    closeFacesDialogs();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                Job.getJobManager().removeJobChangeListener(listener);
            }
        }
    }

    /** Closes the options dialogs of the similar faces that are open, as their close box does (T174). */
    private static void closeFacesDialogs() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && FACES_DIALOG.equals(shell.getText())) {
                    shell.close();
                }
            }
        });
    }

    /**
     * Where the options dialog placed the faces on its picture, checked
     * against the placement of the legacy panel of the faces at
     * {@code locations} on the picture of {@link #writePng} (T174): the image
     * fitted to the picture ({@link FaceSelection#fit}) and each face
     * {@code [top, right, bottom, left]} on it.
     *
     * @return the x, y, width and height of each face on the picture
     */
    private double[][] screenFaces(SWTBotCanvas canvas, List<List<Long>> locations) {
        double[][] shown = publishedFaces(canvas);
        Rectangle area = UIThreadRunnable.syncExec((Result<Rectangle>) () -> canvas.widget.getClientArea());
        List<ReferenceFaces.Face> faces = new ArrayList<>();
        for (List<Long> location : locations) {
            long top = location.get(0);
            long right = location.get(1);
            long bottom = location.get(2);
            long left = location.get(3);
            faces.add(new ReferenceFaces.Face(left, top, right - left, bottom - top));
        }
        List<FaceSelection.ScreenFace> expected = FaceSelection
                .screenFaces(FaceSelection.fit(area.width, area.height, PICTURE_WIDTH, PICTURE_HEIGHT), faces);
        assertEquals("faces on the picture", expected.size(), shown.length);
        for (int i = 0; i < shown.length; i++) {
            FaceSelection.ScreenFace face = expected.get(i);
            assertArrayEquals("face " + i + " on a picture of " + area.width + "x" + area.height,
                    new double[] { face.x(), face.y(), face.width(), face.height() }, shown[i], 1e-9);
        }
        return shown;
    }

    /** Where the options dialog placed the faces on its picture, once it laid them out (T174). */
    private double[][] publishedFaces(SWTBotCanvas canvas) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return UIThreadRunnable.syncExec((Result<Object>) () -> canvas.widget
                        .getData(SimilarFacesOptionsDialog.SCREEN_FACES_KEY)) != null;
            }

            @Override
            public String getFailureMessage() {
                return "the options dialog did not lay out the faces of its picture";
            }
        }, UI_TIMEOUT_MS);
        return UIThreadRunnable.syncExec(
                (Result<double[][]>) () -> (double[][]) canvas.widget.getData(SimilarFacesOptionsDialog.SCREEN_FACES_KEY));
    }

    /** The faces selected in the options dialog (T174). */
    private static int[] selectedOf(SWTBotCanvas canvas) {
        return UIThreadRunnable
                .syncExec((Result<int[]>) () -> (int[]) canvas.widget.getData(SimilarFacesOptionsDialog.SELECTED_KEY));
    }

    /** Clicks the middle of a face of the picture: button 1 down and up there (T174). */
    private static void clickFace(SWTBotCanvas canvas, double[] face) {
        canvas.click((int) Math.round(face[0] + face[2] / 2), (int) Math.round(face[1] + face[3] / 2));
    }

    /** The SWTBot ids of the controls of a dialog (T174). */
    private static Set<String> widgetIds(SWTBotShell shell) {
        return UIThreadRunnable.syncExec((Result<Set<String>>) () -> {
            Set<String> ids = new HashSet<>();
            collectIds(shell.widget, ids);
            return ids;
        });
    }

    private static void collectIds(Control control, Set<String> ids) {
        if (control.getData(SearchBarPart.SWTBOT_KEY) instanceof String id) {
            ids.add(id);
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collectIds(child, ids);
            }
        }
    }

    /**
     * The options of a search with this score, mode and faces (T174): in the
     * engine, as the legacy setters store them, and for the next dialog, the
     * score and the mode.
     */
    private static void assertOptions(int minScore, int mode, Set<Integer> faces) throws ReflectiveOperationException {
        assertEquals("the options of the next dialog", new FaceOptions(minScore, mode, null),
                SimilarityFilters.faceOptions());
        float distance = 1 - ((float) minScore / 100);
        assertEquals("the distance SimilarFacesSearch.setMinScore stores", distance * distance,
                (Float) engineStatic("minDistSquared"), 0f);
        assertEquals("the mode of the engine", mode, engineStatic("mode"));
        assertEquals("the faces of the engine", faces, engineStatic("selectedIdxs"));
    }

    /** A static option of {@link SimilarFacesSearch}, which has no getter but for the score (T174). */
    private static Object engineStatic(String name) throws ReflectiveOperationException {
        Field field = SimilarFacesSearch.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    /**
     * The result of a similarity search: one result set of the query, sorted
     * by score, best first, that the table lists with the indicator on the
     * score column.
     */
    private ResultSet listedByScore(ResultSet byScore, SWTBotTable table) {
        assertFalse("one result set of the query, sorted before it is listed", byScore.fromSort());
        assertTrue("a similarity filter is on: " + filterState.getActiveFilters(), filterState.hasFilters());
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return table.rowCount() == byScore.size()
                        && SearchBarDriver.columnsSettled(table) >= byScore.generation();
            }

            @Override
            public String getFailureMessage() {
                return "the table did not list the result sorted by score (" + byScore.size() + " items, generation "
                        + byScore.generation() + "): " + table.rowCount() + " rows, columns settled for generation "
                        + SearchBarDriver.columnsSettled(table);
            }
        }, UI_TIMEOUT_MS);
        assertEquals(ResultSorter.FIELD_SCORE + " DOWN", indicatorOf(table));
        return byScore;
    }

    /**
     * Clicks "Clear" of the filters panel, as the user clears a similarity
     * filter in the RCP, and waits until the table lists the new result; the
     * tab the filters stack showed is selected again (T173).
     */
    private ResultSet clearTheFilters(SWTBotTable table) {
        // under the main window: a bot of the active shell finds nothing while another
        // window of the desktop is in front (finding of wave 4, lane C, step 1)
        SWTBotCTabItem filtersTab = main.bot().cTabItem(FILTERS_TAB);
        CTabItem previous = UIThreadRunnable.syncExec((Result<CTabItem>) () -> filtersTab.widget.getParent()
                .getSelection());
        long before = generation();
        filtersTab.activate();
        try {
            main.bot().buttonWithId(FiltersPanelPart.CLEAR_ALL_WIDGET_ID).click();
        } finally {
            if (previous != null && previous != filtersTab.widget) {
                new SWTBotCTabItem(previous).activate();
            }
        }
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > before && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation();
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                return "'Clear' did not list a new result: active "
                        + (current == null ? "none" : "generation " + current.generation() + " (before " + before + ")")
                        + ", table rows=" + table.rowCount() + ", columns settled for generation "
                        + SearchBarDriver.columnsSettled(table);
            }
        }, SEARCH_TIMEOUT_MS);
        assertFalse("'Clear' leaves no filter: " + filterState.getActiveFilters(), filterState.hasFilters());
        return searchService.getCurrent();
    }

    /**
     * {@code listed}, the result set "Clear" listed, is the result of
     * {@code query} sorted by {@code field} in the order of
     * {@link ResultSorter} over its engine order (stable; descending is the
     * exact reverse, DV-01), with the indicator on the column of the field.
     */
    private void assertListedBy(ResultSet listed, String query, String field, boolean ascending, SWTBotTable table)
            throws IOException {
        assertEquals("the query of before the search is listed again", query, listed.queryText());
        assertFalse("a result set of a query is not a sort", listed.fromSort());
        assertEquals("the sort after the clear", field, listed.sortField());
        assertEquals("the sort direction after the clear", ascending, listed.sortAscending());
        MultiSearchResult reference = ResultSorter.sort(sessions.getSession().getSource(), listed.engineOrder(), field,
                ascending);
        assertEquals("rows of '" + query + "'", reference.getLength(), listed.size());
        for (int i = 0; i < reference.getLength(); i++) {
            IItemId expected = reference.getItem(i);
            IItemId actual = listed.result().getItem(i);
            if (!expected.equals(actual)) {
                fail("'" + query + "' sorted by " + field + ": row " + i + " holds " + actual.getSourceId() + "/"
                        + actual.getId() + ", expected " + expected.getSourceId() + "/" + expected.getId());
            }
        }
        assertEquals("the indicator after the clear", field + (ascending ? " UP" : " DOWN"), indicatorOf(table));
        LOGGER.info("T173: 'Clear' listed '{}' by {} {} ({} items)", query, field,
                ascending ? "ascending" : "descending", listed.size());
    }

    /** The sort indicator of the table: "field UP|DOWN", or "none". */
    private static String indicatorOf(SWTBotTable table) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            TableColumn column = table.widget.getSortColumn();
            int direction = table.widget.getSortDirection();
            if (column == null) {
                return direction == SWT.NONE ? "none" : "no column, direction " + direction;
            }
            return column.getData() + (direction == SWT.UP ? " UP" : direction == SWT.DOWN ? " DOWN" : " NONE");
        });
    }

    /** Items of the engine search of {@code query} in the open case, 0 when it fails (T173 guard). */
    private int countOf(String query) {
        try {
            return new IPEDSearcher(sessions.getSession().getSource(), query).multiSearch().getLength();
        } catch (Exception e) {
            LOGGER.info("T173: the search '{}' failed in this case: {}", query, e.toString());
            return 0;
        }
    }

    /** Clicks an external search of a similarity submenu with {@code file} as the chosen file. */
    private void clickExternal(String submenuKey, String itemKey, Path file) {
        SWTBotTable table = main.bot().tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        System.setProperty(EXTERNAL_FILE_PROP, file.toString());
        try {
            table.contextMenu().menu(Messages.getString(submenuKey)).menu(Messages.getString(itemKey)).click();
        } finally {
            System.clearProperty(EXTERNAL_FILE_PROP);
        }
    }

    /** Waits for the result set the search sorted by score, best first, after {@code before}. */
    private ResultSet waitForSortedResult(long before) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > before
                        && ResultSorter.FIELD_SCORE.equals(current.sortField()) && !current.sortAscending();
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                return "no result sorted by score after the external search; active: "
                        + (current == null ? "none"
                                : current.size() + " items, generation " + current.generation() + " (before "
                                        + before + "), sorted by " + current.sortField());
            }
        }, SEARCH_TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /**
     * The legacy external similar images search over the open case: the
     * candidates of the legacy UI search (the parsed empty text and the filter
     * query), the engine scorer and the low score cut.
     */
    private MultiSearchResult legacySimilarImages(IItem reference) throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        Query similar = new SimilarImagesSearch().getQueryForSimilarImages(reference);
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        query.add(new QueryBuilder(source).getQuery(""), Occur.MUST);
        query.add(similar, Occur.MUST);
        MultiSearchResult candidates = new IPEDSearcher(source, query.build()).multiSearch();
        candidates.setIPEDSource(source);
        new ImageSimilarityScorer(source, candidates, reference).score();
        return ImageSimilarityLowScoreFilter.filter(candidates);
    }

    /**
     * The enablement of the cascades of the context menu and of their items
     * ({@code "<cascade> > <item>"}), after the {@code SWT.Show} the menu gets
     * when it opens.
     */
    private static Map<String, Boolean> menuState(SWTBotTable table) {
        Table widget = table.widget;
        return UIThreadRunnable.syncExec((Result<Map<String, Boolean>>) () -> {
            Menu menu = widget.getMenu();
            menu.notifyListeners(SWT.Show, new Event());
            Map<String, Boolean> state = new LinkedHashMap<>();
            for (MenuItem item : menu.getItems()) {
                Menu submenu = item.getMenu();
                if (submenu != null) {
                    state.put(item.getText(), item.getEnabled());
                    for (MenuItem child : submenu.getItems()) {
                        state.put(item.getText() + " > " + child.getText(), child.getEnabled());
                    }
                }
            }
            menu.notifyListeners(SWT.Hide, new Event());
            return state;
        });
    }

    /** Switches a task on or off in the engine configuration, remembering the first state to restore. */
    private void enableTask(String property, boolean enabled) {
        EnableTaskProperty task = ConfigurationManager.get().getEnableTaskConfigurable(property);
        assertNotNull("no enable property " + property, task);
        enabledBefore.putIfAbsent(property, task.isEnabled());
        task.setEnabled(enabled);
    }

    private static void setTaskEnabled(String property, boolean enabled) {
        EnableTaskProperty task = ConfigurationManager.get().getEnableTaskConfigurable(property);
        if (task != null) {
            task.setEnabled(enabled);
        }
    }

    private long generation() {
        ResultSet current = searchService.getCurrent();
        return current == null ? Long.MIN_VALUE : current.generation();
    }

    /** A 320x240 PNG of gradients, written by SWT. */
    private static Path writePng(Path file) {
        ImageData data = new ImageData(PICTURE_WIDTH, PICTURE_HEIGHT, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
        for (int y = 0; y < data.height; y++) {
            for (int x = 0; x < data.width; x++) {
                data.setPixel(x, y, (x * 255 / data.width) << 16 | (y * 255 / data.height) << 8 | 0x60);
            }
        }
        ImageLoader loader = new ImageLoader();
        loader.data = new ImageData[] { data };
        loader.save(file.toString(), SWT.IMAGE_PNG);
        return file;
    }

    /** A legacy text of the desktop catalog, formatted as the legacy formats every text. */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private SWTBotShell waitForShell(String title) {
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, SEARCH_TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** The title and every label of a dialog (a MessageDialog shows its message in a Label). */
    private static String dialogText(SWTBotShell shell) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            StringBuilder texts = new StringBuilder(shell.widget.getText());
            collectLabels(shell.widget, texts);
            return texts.toString();
        });
    }

    private static void collectLabels(Control control, StringBuilder texts) {
        if (control instanceof Label label) {
            texts.append('\n').append(label.getText());
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collectLabels(child, texts);
            }
        }
    }

    private static SWTBotShell mainWindow() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell candidate : Display.getDefault().getShells()) {
                if (candidate.getData("modelElement") instanceof MWindow) {
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ExternalSimilarityTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    private static void deleteRecursively(Path root) {
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            LOGGER.warn("Could not delete {}: {}", root, e.toString());
        }
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
