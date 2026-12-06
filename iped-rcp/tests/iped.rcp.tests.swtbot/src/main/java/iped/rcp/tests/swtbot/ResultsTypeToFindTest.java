package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import java.text.Collator;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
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

import iped.data.IItemId;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.ResultsTablePart;

/**
 * Type-to-find in the sorted column of the results table (task T169,
 * inventory KB-08, FR-021), the legacy {@code ResultTableListener.keyTyped}
 * ({@code ResultTableListener.java:386-465}): over the whole case sorted by
 * name, a typed prefix highlights the row the legacy search highlights, a
 * single letter typed again moves on to the next row that starts with it, the
 * search goes round to the top, and the row found is published as a click
 * publishes it; with a bookmark of a single key nothing happens, and neither
 * on a column of numbers or dates nor in the engine order.
 *
 * <p>
 * The oracle is the legacy algorithm restated in the test ({@link LegacySearch}:
 * the same text rules, binary search and collator) over the cell texts the
 * table shows, read from the table on the UI thread; the part searches the
 * same texts in a Job of its own. The headless side (the binary search, the
 * text rules, the key filter, the date fields, the single keys) is covered by
 * {@code TypeToFindTest}, {@code AwtBookmarkValuesTest} and
 * {@code SearchParityTest}.
 *
 * <p>
 * Keys are sent as {@code SWT.KeyDown} events to the table, as the other
 * SWTBot tests of the results views do; the keys of one burst go in one
 * runnable of the UI thread (well within the 500 ms of the legacy), and the
 * test pauses {@value #PAUSE_MS} ms before each burst, so each burst starts a
 * new text. The workbench is shared by every UI test class: each test starts
 * from its own search, a test that sorted reopens the case at the end (the
 * sort keys belong to the session, T164), and the case is left as found (the
 * test bookmark deleted, bookmark files put back byte for byte,
 * {@link CaseBookmarkFiles}).
 */
public class ResultsTypeToFindTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ResultsTypeToFindTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long WAIT_MS = 60_000;

    /** Pause before a burst of keys: more than the 500 ms within which the legacy adds a key to the text. */
    private static final long PAUSE_MS = 700;

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    /** Data key of a gallery cell with its row ({@code ResultGallery.ROW_KEY}). */
    private static final String ROW_KEY = "iped.rcp.views.gallery.row";

    private static final String BOOKMARK = "T169 tecla única";

    /** The single key of the test bookmark: Q without modifiers (an SWT accelerator). */
    private static final int SINGLE_KEY = 'q';

    private final SWTBot bot = new SWTBot();

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private BookmarkService bookmarks;

    private CaseBookmarkFiles files;
    private boolean createdBookmark;

    /** Whether the test chose a sort that the session still keeps. */
    private boolean sorted;

    @Before
    public void caseOpenWithoutASort() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the type-to-find test",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        bookmarks = service(BookmarkService.class);
        assumeFalse("a bookmark of the case has a single key: the type-to-find is off",
                bookmarks.hasSingleKeyShortcut());
        ResultSet current = searchService.getCurrent();
        if (current != null && current.sortField() != null) {
            // a sort left by an earlier test: the tests below start from the engine order
            SearchBarDriver.reopenCase(mainBot(), OPEN_TIMEOUT_MS);
        }
        bot.cTabItem(RESULTS_TAB).activate();
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        try {
            if (createdBookmark && bookmarks.getBookmarkNames().contains(BOOKMARK)) {
                bookmarks.deleteBookmark(BOOKMARK);
            }
        } finally {
            try {
                if (files != null) {
                    files.restore();
                }
            } finally {
                try {
                    bot.cTabItem(RESULTS_TAB).activate();
                } finally {
                    if (sorted) {
                        sorted = false;
                        SearchBarDriver.reopenCase(mainBot(), OPEN_TIMEOUT_MS);
                    }
                }
            }
        }
    }

    /**
     * The Aceite of T169: over the case sorted by name, a typed prefix
     * highlights the row the legacy search highlights, and the row is
     * published as a click publishes it.
     */
    @Test
    public void aTypedPrefixHighlightsTheRowOfTheLegacySearch() throws Exception {
        SWTBotTable table = sortedByName();
        int column = columnOf(table, BasicProps.NAME);
        String prefix = prefixOfARow(table, column, 2);
        unselectEveryRow(table);
        LegacySearch legacy = new LegacySearch(table, column, -1);

        int expected = legacy.type(prefix);
        assertTrue("the legacy search must find a row for '" + prefix + "'", expected >= 0);
        assertArrayEquals("every key of '" + prefix + "' is taken", consumedKeys(prefix.length()),
                burst(table, prefix));
        assertHighlighted(table, expected, "the prefix '" + prefix + "'");
        String found = cell(table, expected, column);
        assertEquals(0, TypeToFindOracle.compare(found, prefix));
        LOGGER.info("T169 type-to-find: prefix '{}' over {} rows sorted by name highlights row {} ('{}')", prefix,
                table.rowCount(), expected, found);
    }

    /**
     * The same letter typed again moves on to the next row that starts with
     * it (the text stays that letter), and past the last row the search goes
     * round to the top.
     */
    @Test
    public void aRepeatedLetterMovesOnAndTheSearchGoesRoundToTheTop() throws Exception {
        SWTBotTable table = sortedByName();
        int column = columnOf(table, BasicProps.NAME);
        String letter = prefixOfARow(table, column, 1);
        unselectEveryRow(table);
        LegacySearch legacy = new LegacySearch(table, column, -1);

        int first = legacy.type(letter);
        burst(table, letter);
        assertHighlighted(table, first, "the letter '" + letter + "'");

        // the letter twice in one burst: the text stays the letter, so each key moves on
        int third = legacy.type(letter + letter);
        assumeTrue("the case needs three names that start with '" + letter + "'", third > first);
        burst(table, letter + letter);
        assertHighlighted(table, third, "the letter '" + letter + "' twice");

        // from the last row the search goes round to the top
        int last = table.rowCount() - 1;
        highlight(table, last);
        legacy.highlighted(last);
        int round = legacy.type(letter);
        assertEquals("from the last row, the first row with '" + letter + "' from the top", first, round);
        burst(table, letter);
        assertHighlighted(table, round, "the letter '" + letter + "' from the last row");
        LOGGER.info("T169 type-to-find: letter '{}' highlights row {}, typed twice row {}, from the last row {} row {}",
                letter, first, third, last, round);
    }

    /**
     * While a bookmark has a single key (a letter without modifiers), typing
     * does nothing, as in the legacy UI; with the key removed the same keys
     * search again.
     */
    @Test
    public void aBookmarkWithASingleKeyTurnsItOff() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        assumeTrue("the case already has the bookmark " + BOOKMARK, !bookmarks.getBookmarkNames().contains(BOOKMARK));
        assumeTrue("the case already has the key Q", bookmarks.getBookmarkOfKey(SINGLE_KEY).isEmpty());
        bookmarks.createBookmark(BOOKMARK);
        createdBookmark = true;
        bookmarks.setKey(BOOKMARK, SINGLE_KEY);
        assertTrue(bookmarks.hasSingleKeyShortcut());

        SWTBotTable table = sortedByName();
        int column = columnOf(table, BasicProps.NAME);
        String prefix = prefixOfARow(table, column, 2);
        unselectEveryRow(table);
        assertNothingHappens(table, prefix, "a bookmark with a single key");
        // the key of the bookmark itself, with no row highlighted: no bookmark change, no search
        assertNothingHappens(table, "q", "the single key of the bookmark");
        assertEquals(0, bookmarks.getBookmarkCount(BOOKMARK));

        bookmarks.removeKey(BOOKMARK);
        assertFalse(bookmarks.hasSingleKeyShortcut());
        LegacySearch legacy = new LegacySearch(table, column, -1);
        int expected = legacy.type(prefix);
        assertArrayEquals(consumedKeys(prefix.length()), burst(table, prefix));
        assertHighlighted(table, expected, "the prefix '" + prefix + "' with the key removed");
        LOGGER.info("T169 type-to-find: with the single key Q nothing happens for '{}' nor 'q'; with it removed '{}'"
                + " highlights row {}", prefix, prefix, expected);
    }

    /** No reaction in the engine order, nor on a column of numbers or of dates. */
    @Test
    public void columnsOfNumbersOrDatesAndTheEngineOrderDoNotReact() throws Exception {
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        unselectEveryRow(table);
        assertNothingHappens(table, "a", "the engine order");

        for (String field : List.of(BasicProps.LENGTH, BasicProps.MODIFIED)) {
            assumeTrue("the results table shows no column for " + field, columnOf(table, field) > 0);
            sorted = true;
            SearchBarDriver.sortByHeader(main, table, field, SEARCH_TIMEOUT_MS);
            unselectEveryRow(table);
            assertNothingHappens(table, "1", "sorted by " + field);
            assertNothingHappens(table, "a", "sorted by " + field);
        }

        // the same table reacts on a column of text
        SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
        unselectEveryRow(table);
        assertArrayEquals(consumedKeys(1), burst(table, "a"));
        waitForTheSearches();
    }

    // ------------------------------------------------------------------
    // the oracle

    /**
     * The legacy type-to-find restated ({@code ResultTableListener.java:386-458}):
     * the text rules, the binary search and the collator, over the cell texts
     * of the table. Each call of {@link #type} is one burst of keys typed
     * within 500 ms after a pause, so the text starts again with it.
     */
    private static final class LegacySearch {

        private final SWTBotTable table;
        private final int column;
        private final int rows;

        /** The highlighted row, as the legacy {@code getSelectedRow}: -1 for none. */
        private int highlighted;

        LegacySearch(SWTBotTable table, int column, int highlighted) {
            this.table = table;
            this.column = column;
            this.rows = table.rowCount();
            this.highlighted = highlighted;
        }

        void highlighted(int row) {
            highlighted = row;
        }

        /** Types a burst of keys; returns the row highlighted after it. */
        int type(String burst) {
            String text = "";
            for (char key : burst.toCharArray()) {
                if (text.length() != 1 || text.charAt(0) != key) {
                    text += key;
                }
                int initialRow = highlighted < 0 ? rows - 1 : highlighted;
                int found = findRow(initialRow + 1, rows - 1, text);
                if (found < 0) {
                    found = findRow(0, initialRow - 1, text);
                }
                if (found >= 0) {
                    highlighted = found;
                }
            }
            return highlighted;
        }

        private int findRow(int from, int to, String search) {
            while (from < to) {
                int mid = (from + to) >> 1;
                int cmp = TypeToFindOracle.compare(cell(table, mid, column), search);
                if (cmp > 0) {
                    to = mid - 1;
                } else if (cmp < 0) {
                    from = mid + 1;
                } else {
                    to = mid;
                }
            }
            if (from == to && TypeToFindOracle.compare(cell(table, from, column), search) == 0) {
                return from;
            }
            return -1;
        }
    }

    /** The legacy {@code compare} ({@code ResultTableListener.java:448-458}). */
    private static final class TypeToFindOracle {

        private static final Collator COLLATOR = Collator.getInstance();

        static {
            COLLATOR.setStrength(Collator.PRIMARY);
        }

        static synchronized int compare(String a, String b) {
            if (a.isEmpty() && !b.isEmpty()) {
                return -1;
            }
            if (a.length() > b.length()) {
                a = a.substring(0, b.length());
            }
            return COLLATOR.compare(a, b);
        }
    }

    // ------------------------------------------------------------------
    // keys and checks

    /** The whole case sorted by name, ascending. */
    private SWTBotTable sortedByName() {
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs names to search", table.rowCount() >= 10);
        sorted = true;
        ResultSet byName = SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
        assertTrue("the first click on the name header sorts ascending", byName.sortAscending());
        return table;
    }

    /**
     * The first {@code length} characters of a name from about a third of the
     * rows down that starts with that many letters or digits.
     */
    private static String prefixOfARow(SWTBotTable table, int column, int length) {
        int rows = table.rowCount();
        for (int row = rows / 3; row < rows; row++) {
            String name = cell(table, row, column);
            if (name.length() >= length && name.substring(0, length).chars().allMatch(Character::isLetterOrDigit)) {
                return name.substring(0, length).toLowerCase();
            }
        }
        throw new AssertionError("no name of the case starts with " + length + " letters or digits");
    }

    /**
     * Sends the keys of a burst to the table in one runnable of the UI thread,
     * after the pause that starts a new text.
     *
     * @return for each key, whether the table took it (the event was consumed)
     */
    private static boolean[] burst(SWTBotTable table, String keys) throws InterruptedException {
        pause();
        return UIThreadRunnable.syncExec((Result<boolean[]>) () -> {
            boolean[] consumed = new boolean[keys.length()];
            for (int i = 0; i < keys.length(); i++) {
                char key = keys.charAt(i);
                Event event = new Event();
                event.character = key;
                event.keyCode = Character.toLowerCase(key);
                event.doit = true;
                table.widget.notifyListeners(SWT.KeyDown, event);
                consumed[i] = !event.doit;
            }
            return consumed;
        });
    }

    private static boolean[] consumedKeys(int count) {
        boolean[] consumed = new boolean[count];
        Arrays.fill(consumed, true);
        return consumed;
    }

    private static void pause() throws InterruptedException {
        Thread.sleep(PAUSE_MS);
    }

    /** Waits until no search of the type-to-find runs and the rows they found are shown. */
    private void waitForTheSearches() {
        waitUntil("the type-to-find searches must end",
                () -> Job.getJobManager().find(ResultsTablePart.TYPE_TO_FIND_FAMILY).length == 0, WAIT_MS);
        // the searches show their rows in runnables queued before this one
        UIThreadRunnable.syncExec((VoidResult) () -> {
        });
    }

    /** The keys are not taken, no search runs and no row is highlighted. */
    private void assertNothingHappens(SWTBotTable table, String keys, String step) throws InterruptedException {
        assertArrayEquals(step + ": no key of '" + keys + "' may be taken", new boolean[keys.length()],
                burst(table, keys));
        assertEquals(step + ": no search may run", 0,
                Job.getJobManager().find(ResultsTablePart.TYPE_TO_FIND_FAMILY).length);
        pause();
        waitForTheSearches();
        assertEquals(step + ": no row may be highlighted", "[]", Arrays.toString(selectedRows(table)));
    }

    /**
     * The row found is the only highlighted row and the published selection,
     * as after a click; the gallery, when it was created, follows.
     */
    private void assertHighlighted(SWTBotTable table, int row, String step) {
        waitForTheSearches();
        assertEquals(step + ": the highlighted row", "[" + row + "]", Arrays.toString(selectedRows(table)));
        ItemId item = itemOfRow(row);
        SelectionContext shared = sharedSelection();
        assertNotNull(step + ": a shared selection", shared);
        assertEquals(step + ": the published item", item, shared.activeItem());
        assertEquals(step + ": the published items", List.of(item), shared.selectedItems());
        Gallery gallery = findGallery();
        if (gallery != null) {
            waitUntil(step + ": the gallery must follow the row " + row,
                    () -> Arrays.equals(new int[] { row }, selectedCells(gallery)), WAIT_MS);
        }
    }

    private ItemId itemOfRow(int row) {
        IItemId itemId = searchService.getCurrent().result().getItem(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    // ------------------------------------------------------------------
    // the table

    /** The index of the column that shows {@code field}, or -1. */
    private static int columnOf(SWTBotTable table, String field) {
        return UIThreadRunnable.syncExec((IntResult) () -> {
            TableColumn[] columns = table.widget.getColumns();
            for (int i = 0; i < columns.length; i++) {
                if (field.equals(columns[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
    }

    /** The text of a cell, the row filled when read (virtual table). */
    private static String cell(SWTBotTable table, int row, int column) {
        return UIThreadRunnable.syncExec((StringResult) () -> table.widget.getItem(row).getText(column));
    }

    private static int[] selectedRows(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            int[] rows = table.widget.getSelectionIndices();
            Arrays.sort(rows);
            return rows;
        });
    }

    /** Highlights one row as a click does: the row selected, then one selection event. */
    private static void highlight(SWTBotTable table, int row) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            table.widget.setSelection(row);
            Event event = new Event();
            event.item = table.widget.getItem(row);
            table.widget.notifyListeners(SWT.Selection, event);
        });
    }

    /** Unhighlights every row as a click that leaves no row highlighted does. */
    private static void unselectEveryRow(SWTBotTable table) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            table.widget.deselectAll();
            table.widget.notifyListeners(SWT.Selection, new Event());
        });
    }

    private static SelectionContext sharedSelection() {
        return UIThreadRunnable.syncExec((Result<SelectionContext>) () -> {
            MWindow window = mainWindowModel();
            IEclipseContext application = window.getContext().get(MApplication.class).getContext();
            return application.get(UiEventTopics.SELECTION_KEY) instanceof SelectionContext selection ? selection
                    : null;
        });
    }

    // ------------------------------------------------------------------
    // the gallery

    private static int[] selectedCells(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            GalleryItem[] selection = gallery.getSelection();
            return Arrays.stream(selection).map(item -> item.getData(ROW_KEY)).filter(Integer.class::isInstance)
                    .mapToInt(Integer.class::cast).sorted().toArray();
        });
    }

    /** The gallery widget of the main window, or {@code null} when the part was never created. */
    private static Gallery findGallery() {
        return UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(mainShell()));
    }

    private static Gallery findGallery(Composite parent) {
        if (parent == null) {
            return null;
        }
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery gallery && FiltersGalleryTest.GALLERY_ID.equals(child.getData(SWTBOT_KEY))) {
                return gallery;
            }
            if (child instanceof Composite composite) {
                Gallery nested = findGallery(composite);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // workbench

    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

    /** UI thread. */
    private static MWindow mainWindowModel() {
        Shell shell = mainShell();
        return shell == null ? null : (MWindow) shell.getData("modelElement");
    }

    private static SWTBot mainBot() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) ResultsTypeToFindTest::mainShell);
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell).bot();
    }

    private void waitUntil(String failureMessage, BooleanSupplier check, long timeoutMs) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage;
            }
        }, timeoutMs);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ResultsTypeToFindTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
