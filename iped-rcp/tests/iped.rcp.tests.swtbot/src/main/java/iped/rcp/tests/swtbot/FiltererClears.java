package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;

import iped.rcp.core.filters.AppliedFilters.Filterer;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.views.filters.AppliedFiltersTree;
import iped.rcp.views.filters.FiltererMenu;
import iped.rcp.views.filters.FiltersPanelPart;

/**
 * The three clears of the filter of a filterer the user has (task T260,
 * inventory FI-15), driven as the user does, and the listing they ask:
 * <ul>
 * <li>{@link Way#CLEAR_ALL}: "Clear" of the filters panel, which clears every
 * filter;</li>
 * <li>{@link Way#BOX}: the box of the filterer in the list of the applied
 * filters, a mouse-down event of the first button at its image, as a click
 * there gives;</li>
 * <li>{@link Way#MENU}: "Clear filters" of the menu of the filterer in that
 * list, opened by the menu-detect event of the tree.</li>
 * </ul>
 * Each clear, and any action of {@link #listOnce}, must ask exactly one
 * listing: the listings of the filter parts are the jobs of {@code SearchJobs}
 * (named {@code SearchBar.Searching}), and none more may be scheduled, nor
 * another result set listed, until the UI thread has run what the action left
 * for it and a while has passed. The stack of the filters panel shows the part
 * it showed before once the clear is made.
 */
final class FiltererClears {

    /** How the filter of a filterer is cleared. */
    enum Way {
        /** "Clear" of the filters panel, which clears every filter. */
        CLEAR_ALL,
        /** The box of the filterer in the list of the applied filters. */
        BOX,
        /** "Clear filters" of the menu of the filterer in the list of the applied filters. */
        MENU
    }

    /** The part of the filters panel ({@code Application.e4xmi}). */
    static final String FILTERS_PART_ID = "iped.rcp.views.part.filterspanel"; //$NON-NLS-1$

    private static final long TIMEOUT_MS = 120_000;

    /** How long, after a listing, no other listing may start: what an action leaves for the UI thread runs by then. */
    private static final long QUIET_MS = 700;

    private FiltererClears() {
    }

    /**
     * Clears the filter of the filterer {@code filtererId} (an id of
     * {@code AppliedFilters.LEGACY_IDS}) the way {@code way}, waits for the
     * listing of the clear and checks that it is the only one.
     *
     * @return the result set the clear listed
     */
    static ResultSet clear(Way way, String filtererId, SearchService search) {
        MPart shownBefore = shownInTheStackOf(FILTERS_PART_ID);
        try {
            showPart(FILTERS_PART_ID);
            return listOnce(way + " of " + filtererId, () -> act(way, filtererId), search);
        } finally {
            if (shownBefore != null) {
                UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(shownBefore, PartState.VISIBLE));
            }
        }
    }

    /**
     * Runs {@code action}, waits for the listing it asks, listed by the results
     * table, and checks that it asked exactly one listing and that no other
     * result set was listed after it.
     *
     * @return the result set {@code action} listed
     */
    static ResultSet listOnce(String what, Runnable action, SearchService search) {
        ResultSet current = search.getCurrent();
        long before = current == null ? -1 : current.generation();
        AtomicInteger listings = new AtomicInteger();
        String name = Messages.getString("SearchBar.Searching"); //$NON-NLS-1$
        JobChangeAdapter counter = new JobChangeAdapter() {
            @Override
            public void scheduled(IJobChangeEvent event) {
                if (name.equals(event.getJob().getName())) {
                    listings.incrementAndGet();
                }
            }
        };
        Job.getJobManager().addJobChangeListener(counter);
        try {
            action.run();
            Table table = (Table) MainWindow.control(TriageFlowTest.RESULTS_TABLE_ID);
            assertNotNull("the main window has the results table", table);
            waitUntil(what + ": the results must list anew", () -> {
                ResultSet listed = search.getCurrent();
                return !listingRunning() && listed != null && listed.generation() > before
                        && UIThreadRunnable.syncExec((Result<Integer>) table::getItemCount) == listed.size();
            });
            ResultSet listed = search.getCurrent();
            // what the action left for the UI thread runs, and a while for a listing it would ask
            UIThreadRunnable.syncExec((VoidResult) () -> {
            });
            UIThreadRunnable.syncExec((VoidResult) () -> {
            });
            sleep(QUIET_MS);
            waitUntil(what + ": the listings must end", () -> !listingRunning());
            assertEquals(what + ": the listings asked", 1, listings.get());
            assertEquals(what + ": a result set listed after the one of the action", listed.generation(),
                    search.getCurrent().generation());
            return listed;
        } finally {
            Job.getJobManager().removeJobChangeListener(counter);
        }
    }

    /** The clear itself. */
    private static void act(Way way, String filtererId) {
        switch (way) {
            case CLEAR_ALL:
                waitUntil("'Clear' of the filters panel must show", FiltererClears::clearAllShown);
                MainWindow.bot().buttonWithId(FiltersPanelPart.CLEAR_ALL_WIDGET_ID).click();
                break;
            case BOX:
                waitForTheBox(filtererId);
                clickTheBox(appliedFilters(), filtererId);
                break;
            case MENU:
                waitForTheBox(filtererId);
                SWTBotShell menu = openTheMenu(appliedFilters(), filtererId, -1);
                menu.bot().buttonWithId(FiltererMenu.CLEAR_WIDGET_ID).click();
                break;
            default:
                throw new IllegalArgumentException(String.valueOf(way));
        }
    }

    /** The tree of the list of the applied filters (the filters panel shown). */
    static Tree appliedFilters() {
        Control tree = MainWindow.control(FiltersPanelPart.ACTIVE_FILTERS_WIDGET_ID);
        assertTrue("the filters panel has the list of the applied filters: " + tree, tree instanceof Tree);
        return (Tree) tree;
    }

    /** Waits until the filterer {@code filtererId} shows its box in the list: it has filters. */
    private static void waitForTheBox(String filtererId) {
        Tree list = appliedFilters();
        waitUntil("the filterer " + filtererId + " must show its box in the list of the applied filters",
                () -> UIThreadRunnable.syncExec((Result<Boolean>) () -> {
                    TreeItem item = itemOf(list, filtererId, -1);
                    return item.getData(AppliedFiltersTree.FILTERER_KEY) instanceof Filterer filterer
                            && filterer.hasFilters() && item.getImage() != null;
                }));
    }

    /**
     * UI thread: the item of the filterer {@code id}, or of its filter
     * {@code filter} (-1: the filterer), scrolled into view.
     */
    static TreeItem itemOf(Tree list, String id, int filter) {
        for (TreeItem item : list.getItems()) {
            if (item.getData(AppliedFiltersTree.FILTERER_KEY) instanceof Filterer filterer
                    && id.equals(filterer.id())) {
                TreeItem target = filter < 0 ? item : item.getItem(filter);
                list.showItem(target);
                return target;
            }
        }
        throw new AssertionError("the list has no filterer " + id);
    }

    /** A click on the box of the filterer {@code id}: a mouse-down event of the first button at its image. */
    static void clickTheBox(Tree list, String id) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            TreeItem item = itemOf(list, id, -1);
            Rectangle image = item.getImageBounds(0);
            Event event = new Event();
            event.button = 1;
            event.x = image.x + image.width / 2;
            event.y = image.y + image.height / 2;
            list.notifyListeners(SWT.MouseDown, event);
        });
    }

    /**
     * Opens the menu of the filterer {@code id}, or of its filter
     * {@code filter} (-1: the filterer), as a click of the right button over
     * it does, and returns its shell.
     */
    static SWTBotShell openTheMenu(Tree list, String id, int filter) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            TreeItem item = itemOf(list, id, filter);
            Rectangle bounds = item.getBounds();
            Point at = list.toDisplay(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2);
            Event event = new Event();
            event.x = at.x;
            event.y = at.y;
            event.detail = SWT.MENU_MOUSE;
            list.notifyListeners(SWT.MenuDetect, event);
        });
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withId(FiltererMenu.SHELL_ID));
        MainWindow.bot().waitUntil(opened, TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** Whether "Clear" of the filters panel is in the layout and shown (task T227: out of it without a filter). */
    private static boolean clearAllShown() {
        Control control = MainWindow.control(FiltersPanelPart.CLEAR_ALL_WIDGET_ID);
        if (!(control instanceof Button button)) {
            return false;
        }
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> !button.isDisposed() && button.getVisible()
                && !((GridData) button.getLayoutData()).exclude);
    }

    /** Whether a listing of the filter parts or of the search bar is waiting or running. */
    static boolean listingRunning() {
        String name = Messages.getString("SearchBar.Searching"); //$NON-NLS-1$
        return Stream.of(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    // ------------------------------------------------------------------
    // workbench

    /** UI thread: the part service of the main window. */
    private static EPartService partService() {
        return ((MWindow) MainWindow.find().getData("modelElement")).getContext().get(EPartService.class); //$NON-NLS-1$
    }

    /** The part the stack of the part {@code partId} shows, or {@code null}. */
    private static MPart shownInTheStackOf(String partId) {
        MainWindow.shell();
        return UIThreadRunnable.syncExec((Result<MPart>) () -> {
            MPart part = partService().findPart(partId);
            MElementContainer<MUIElement> stack = part == null ? null : part.getParent();
            return stack != null && stack.getSelectedElement() instanceof MPart shown ? shown : null;
        });
    }

    /** Shows the part {@code id} in its stack, without activating it. */
    private static void showPart(String id) {
        MainWindow.shell();
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(id, PartState.VISIBLE));
    }

    private static void waitUntil(String failureMessage, BooleanSupplier check) {
        MainWindow.bot().waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage;
            }
        }, TIMEOUT_MS);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted", e);
        }
    }
}
