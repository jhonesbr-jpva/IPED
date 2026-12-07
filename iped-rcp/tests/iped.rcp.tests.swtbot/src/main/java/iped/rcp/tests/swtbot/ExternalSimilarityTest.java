package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.PaletteData;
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
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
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
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.ExternalReferences;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.ResultSorter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.filters.FiltersPanelPart;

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
 * item.</li>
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

    /** Attributes an external reference sets, recorded by the engine in its shared set. */
    private static final List<String> REFERENCE_ATTRIBUTES = List.of(ImageSimilarityTask.IMAGE_FEATURES,
            ImageThumbTask.HAS_THUMB, SimilarFacesSearch.FACE_FEATURES, SimilarFacesSearch.FACE_LOCATIONS);

    private final SWTBot bot = new SWTBot();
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
        synchronized (Item.getAllExtraAttributes()) {
            attributeNames = new HashSet<>(Item.getAllExtraAttributes());
        }
        work = Files.createTempDirectory("iped-rcp-t107-swtbot");
        SearchBarDriver.runSearch(main.bot(), "", SEARCH_TIMEOUT_MS);
    }

    @After
    public void restoreTheWorkbench() throws IOException {
        System.clearProperty(EXTERNAL_FILE_PROP);
        enabledBefore.forEach(ExternalSimilarityTest::setTaskEnabled);
        enabledBefore.clear();
        if (filterState != null) {
            filterState.clear(FilterStateService.SIMILAR_IMAGES);
            filterState.clear(FilterStateService.SIMILAR_FACES);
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
                SearchBarDriver.reopenCase(main.bot(), OPEN_TIMEOUT_MS);
            } else {
                // the next tests start from the whole case, in index order (clearing the
                // similar images filter gave back the sort of before the search, T173)
                SearchBarDriver.runSearch(main.bot(), "", SEARCH_TIMEOUT_MS);
            }
        }
        if (work != null) {
            deleteRecursively(work);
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

    /** The similar faces search of the item of the first row, listed by score, best first (T173). */
    private ResultSet searchSimilarFacesOfTheFirstRow(SWTBotTable table) {
        long before = generation();
        table.select(0);
        table.contextMenu().menu(Messages.getString("MenuClass.FindSimilarFaces"))
                .menu(Messages.getString("MenuClass.FindSimilarFaces.Current")).click();
        return listedByScore(waitForSortedResult(before), table);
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
        SWTBotCTabItem filtersTab = bot.cTabItem(FILTERS_TAB);
        CTabItem previous = UIThreadRunnable.syncExec((Result<CTabItem>) () -> filtersTab.widget.getParent()
                .getSelection());
        long before = generation();
        filtersTab.activate();
        try {
            bot.buttonWithId(FiltersPanelPart.CLEAR_ALL_WIDGET_ID).click();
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
        ImageData data = new ImageData(320, 240, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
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
}
