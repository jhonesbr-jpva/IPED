package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import org.apache.lucene.document.Document;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.contexts.RunAndTrack;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MBasicFactory;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MPartStack;
import org.eclipse.e4.ui.model.application.ui.basic.MStackElement;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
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

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.ModelAnchors;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * Task T253 (contract ui-extension-api, "Seleção e eventos"): what a part
 * publishes only through the {@code ESelectionService} of e4 becomes the shared
 * selection ({@link UiEventTopics#SELECTION_KEY}), mirrored by the
 * {@code UiEventsAddon} of the workbench, and so reaches the viewers.
 * <ul>
 * <li>An extension part ({@link SelectionProbePart}, which e4 makes in the live
 * model from its contribution URI and which never touches the key): the item it
 * selects is the shared selection at once, once and as the same object, and the
 * Preview shows it; an empty selection empties the Preview; a selection it
 * publishes while another part is the active one arrives when the part is
 * activated.</li>
 * <li>The parts of the RCP, which set the key themselves too, go on as before:
 * a selection in the results table, in the gallery or in the related items
 * changes the shared selection once, and a part brought to the front never
 * brings the older selection it still has back.</li>
 * <li>The audit leg of 2026-12-19: an item chosen in the "referenced by" table
 * gives the viewers the entry its preview scrolls to (task T134). The request is
 * for that very selection and the mirror gives the selection to the viewers
 * from inside {@code ESelectionService.setSelection}, so the table must make the
 * request before it publishes the selection anywhere.</li>
 * </ul>
 * The unit {@code UiEventsAddonTest} covers the rules of the mirror. The legs
 * write nothing in the case; each one lists the whole case again and gives the
 * parts back as it found them.
 */
public class SelectionServiceMirrorTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(SelectionServiceMirrorTest.class);

    private static final long WAIT_MS = 120_000;

    private static final String GALLERY_PART_ID = "iped.rcp.views.part.gallery";

    /** The items of the legs: pages, which the Preview shows in its web viewer. */
    private static final String QUERY = "contentType:html";
    private static final int ITEMS = 3;
    /** Rows of the listing read for items with a hash, which the scroll request of the related items takes. */
    private static final int ROWS_READ = 500;

    /** The tab of the related items with the items that refer to the listed one ({@code AuxTablesPart}). */
    private static final int REFERENCED_BY_TAB = 4;
    /** The Job that reads the related items ({@code AuxTablesPart.list}). */
    private static final String RELATED_ITEMS_JOB = "aux-tables-refresh";

    private static final List<String> STACKS = List.of(ModelAnchors.PART_STACK_LEFT, ModelAnchors.PART_STACK_CENTER,
            ModelAnchors.PART_STACK_RIGHT, ModelAnchors.PART_STACK_BOTTOM);

    /** An item of the listing, its row and its hash. */
    private record Listed(int row, ItemId id, String hash) {
    }

    private final SWTBot bot = MainWindow.bot();

    private MWindow window;
    private IEclipseContext application;
    private EPartService parts;
    private ESelectionService selections;
    private PreviewViewerPart preview;
    private ViewerLoadCoordinator coordinator;
    private SWTBotTable table;
    private List<Listed> items;
    private SharedSelections shared;

    /** The workbench as the leg found it. */
    private final Map<MPartStack, MStackElement> shownBefore = new LinkedHashMap<>();
    private MPart activeBefore;
    private int relatedTabBefore = -1;
    private final List<MPart> probes = new ArrayList<>();

    /** The values the shared selection takes while a leg runs. UI thread. */
    private static final class SharedSelections extends RunAndTrack {

        private final List<SelectionContext> values = new ArrayList<>();
        private boolean started;
        private boolean stopped;

        @Override
        public boolean changed(IEclipseContext context) {
            SelectionContext value = (SelectionContext) context.get(UiEventTopics.SELECTION_KEY);
            if (started && !stopped) {
                values.add(value);
            }
            started = true;
            return !stopped;
        }
    }

    @Before
    public void listTheItemsAndShowThePreview() throws IOException {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("set -Dcase.dir=<copy of the case> to run the legs of the selection service",
                sessions.getSession() != null);
        window = ui(() -> (MWindow) MainWindow.find().getData("modelElement"));
        parts = window.getContext().get(EPartService.class);
        selections = window.getContext().get(ESelectionService.class);
        application = window.getContext().get(MApplication.class).getContext();
        ui(() -> {
            activeBefore = parts.getActivePart();
            EModelService models = window.getContext().get(EModelService.class);
            for (String id : STACKS) {
                if (models.find(id, window) instanceof MPartStack stack && stack.getSelectedElement() != null) {
                    shownBefore.put(stack, stack.getSelectedElement());
                }
            }
            return null;
        });

        activate(ViewerPipelineTest.RESULTS_PART_ID);
        table = SearchBarDriver.runSearch(bot, QUERY, WAIT_MS);
        items = itemsWithAHash(sessions.getSession().getSource(), service(SearchService.class).getCurrent());
        assumeTrue("the case needs " + ITEMS + " pages with a hash among the first " + ROWS_READ,
                items.size() == ITEMS);
        show(ViewerPipelineTest.PREVIEW_PART_ID);
        preview = (PreviewViewerPart) part(ViewerPipelineTest.PREVIEW_PART_ID).getObject();
        coordinator = ui(preview::coordinator);
        shared = ui(() -> {
            SharedSelections made = new SharedSelections();
            application.runAndTrack(made);
            return made;
        });
    }

    @After
    public void giveTheWorkbenchBack() {
        if (window == null) {
            return;
        }
        ui(() -> {
            if (shared != null) {
                shared.stopped = true;
            }
            for (MPart probe : probes) {
                parts.hidePart(probe, true);
            }
            if (relatedTabBefore >= 0) {
                relatedFolder().setSelection(relatedTabBefore);
            }
            return null;
        });
        try {
            if (table != null) {
                activate(ViewerPipelineTest.RESULTS_PART_ID);
                SearchBarDriver.runSearch(bot, "", WAIT_MS);
            }
        } finally {
            ui(() -> {
                shownBefore.forEach((stack, element) -> {
                    if (stack.getChildren().contains(element)) {
                        stack.setSelectedElement(element);
                    }
                });
                if (activeBefore != null && activeBefore.getContext() != null) {
                    parts.activate(activeBefore);
                }
                return null;
            });
        }
        for (MPart probe : probes) {
            assertTrue("the part of the test left the model", ui(() -> probe.getParent() == null));
        }
    }

    // ------------------------------------------------------------------
    // an extension part

    @Test
    public void theItemAnExtensionSelectsThroughTheServiceIsTheSharedSelectionAndThePreviewShowsIt() {
        MPart extension = extensionPart(1);
        activate(extension);
        watch();

        for (Listed item : items.subList(0, 2)) {
            SelectionContext published = choose(extension, item.id());
            assertEquals(item.id(), published.activeItem());
            assertEquals("the part that made the selection", extension.getElementId(), published.originPartId());
            waitPreviewShows(item.id());
        }
        SelectionContext none = choose(extension, null);
        assertEquals("no item", List.of(), none.selectedItems());
        waitPreviewEmpty();
        assertEquals("one change for each selection: " + changes(), 3, changes().size());
        LOGGER.info("T253: the Preview showed {} and {}, selected only through the ESelectionService",
                items.get(0).id(), items.get(1).id());
    }

    @Test
    public void aSelectionPublishedInTheBackgroundIsSharedWhenItsPartIsActivated() {
        MPart front = extensionPart(1);
        MPart background = extensionPart(2);
        activate(front);
        SelectionContext ofTheFront = choose(front, items.get(0).id());
        waitPreviewShows(items.get(0).id());
        watch();

        SelectionContext waiting = ui(() -> {
            ((SelectionProbePart) background.getObject()).choose(items.get(1).id());
            return (SelectionContext) selections.getSelection(background.getElementId());
        });
        assertEquals(items.get(1).id(), waiting.activeItem());
        assertSame("the selection of a part in the background waits", ofTheFront, sharedSelection());
        activate(background);
        assertSame("the selection comes with the activation of its part", waiting, sharedSelection());
        waitPreviewShows(items.get(1).id());
        // and only once: the part in the front does not bring its own back
        activate(front);
        assertSame(waiting, sharedSelection());
        assertEquals(List.of(waiting), changes());
    }

    // ------------------------------------------------------------------
    // the parts of the RCP

    @Test
    public void aSelectionInTheTableOrInTheGalleryChangesTheSharedOneOnce() {
        activate(ViewerPipelineTest.RESULTS_PART_ID);
        watch();
        SelectionContext ofTheTable = selectRow(items.get(0));
        assertEquals(ViewerPipelineTest.RESULTS_PART_ID, ofTheTable.originPartId());
        assertEquals("one selection in the table, one change", List.of(ofTheTable), changes());

        Gallery gallery = showTheGallery();
        watch();
        SelectionContext ofTheGallery = selectCell(gallery, items.get(1));
        assertEquals(GALLERY_PART_ID, ofTheGallery.originPartId());
        assertEquals("one selection in the gallery, one change", List.of(ofTheGallery), changes());
        assertSame("the table follows the gallery with the same selection", ofTheGallery,
                ui(() -> selections.getSelection(ViewerPipelineTest.RESULTS_PART_ID)));
    }

    @Test
    public void aPartBroughtToTheFrontNeverBringsItsOlderSelectionBack() {
        Gallery gallery = showTheGallery();
        SelectionContext older = selectCell(gallery, items.get(0));
        assertSame("the table follows the gallery with the same selection", older,
                ui(() -> selections.getSelection(ViewerPipelineTest.RESULTS_PART_ID)));
        MPart extension = extensionPart(1);
        activate(extension);
        SelectionContext newer = choose(extension, items.get(1).id());
        waitResolved(items.get(1).id());
        watch();

        for (String id : List.of(ViewerPipelineTest.RESULTS_PART_ID, GALLERY_PART_ID)) {
            activate(id);
            assertSame("e4 hands the older selection of " + id + " over again", older,
                    ui(() -> selections.getSelection()));
            assertSame("a part brought to the front selects nothing: " + id, newer, sharedSelection());
        }
        show(ViewerPipelineTest.PREVIEW_PART_ID);
        waitPreviewShows(items.get(1).id());
        assertEquals("nothing changed the shared selection", List.of(), changes());

        // a row selected after that is a new selection, also of the older item
        activate(ViewerPipelineTest.RESULTS_PART_ID);
        SelectionContext again = selectRow(items.get(0));
        assertEquals(items.get(0).id(), again.activeItem());
        waitResolved(items.get(0).id());
    }

    /**
     * The audit leg of 2026-12-19. No item of the case copy is referred to by
     * another one, so the test puts a row in the "referenced by" table of the
     * listed item, as the listing makes it, for another item.
     */
    @Test
    public void anItemOfTheReferencedByTableGivesTheViewersTheEntryToScrollTo() {
        Listed listed = items.get(0);
        Listed referring = items.get(1);
        // the related items of the listed item
        MPart extension = extensionPart(1);
        activate(extension);
        show(ViewerPipelineTest.RELATED_PART_ID);
        choose(extension, listed.id());
        waitUntil("the related items of " + listed.id() + " must be read", () -> Arrays
                .stream(Job.getJobManager().find(null)).noneMatch(job -> RELATED_ITEMS_JOB.equals(job.getName())));
        waitResolved(listed.id());
        // the Job gives the rows to the UI thread before it ends, in order
        Table referencedBy = ui(() -> {
            CTabFolder folder = relatedFolder();
            relatedTabBefore = folder.getSelectionIndex();
            folder.setSelection(REFERENCED_BY_TAB);
            return (Table) folder.getItem(REFERENCED_BY_TAB).getControl();
        });
        activate(ViewerPipelineTest.RELATED_PART_ID);
        watch();

        SelectionContext published = select(ViewerPipelineTest.RELATED_PART_ID, referring.id(), () -> {
            TableItem row = new TableItem(referencedBy, SWT.NONE);
            row.setData(referring.id());
            referencedBy.setSelection(row);
            Event event = new Event();
            event.item = row;
            referencedBy.notifyListeners(SWT.Selection, event);
        });
        assertEquals(ViewerPipelineTest.RELATED_PART_ID, published.originPartId());
        assertEquals("one selection in the related items, one change", List.of(published), changes());

        String entry = ViewerScroll.byName(listed.hash());
        assertEquals("the request is for the selection the viewers got", entry,
                ViewerScroll.targetOf(application.get(ViewerScroll.KEY), published));
        waitResolved(referring.id());
        assertEquals("the viewers scroll the item to the entry of the listed one", entry,
                ui(coordinator::currentInput).scrollTarget());
        LOGGER.info("T253: the viewers got {} with the scroll target of {}", referring.id(), listed.id());

        // the next listing takes the row of the test away
        activate(extension);
        choose(extension, items.get(2).id());
        waitUntil("the row of the test must go with the next listing", () -> ui(() -> Arrays
                .stream(referencedBy.getItems()).noneMatch(row -> referring.id().equals(row.getData()))));
    }

    // ------------------------------------------------------------------
    // selections

    /** The shared selection now. */
    private SelectionContext sharedSelection() {
        return (SelectionContext) application.get(UiEventTopics.SELECTION_KEY);
    }

    /** Counts the changes of the shared selection from now on. */
    private void watch() {
        ui(() -> {
            shared.values.clear();
            return null;
        });
    }

    /** The values the shared selection took since {@link #watch}. */
    private List<SelectionContext> changes() {
        return ui(() -> new ArrayList<>(shared.values));
    }

    /**
     * Runs {@code selecting} on the UI thread and checks that the selection the
     * part {@code partId} then has in the service, of the item {@code item}
     * ({@code null}: of none), is the shared one, the same object, before the
     * UI thread goes on.
     */
    private SelectionContext select(String partId, ItemId item, Runnable selecting) {
        SelectionContext[] seen = ui(() -> {
            selecting.run();
            return new SelectionContext[] { (SelectionContext) selections.getSelection(partId), sharedSelection() };
        });
        assertNotNull("the service has the selection of " + partId, seen[0]);
        assertEquals(item, seen[0].activeItem());
        assertSame("what " + partId + " gives the service is the shared selection at once", seen[0], seen[1]);
        return seen[0];
    }

    /** Has the active part {@code extension} select {@code item} ({@code null}: nothing). */
    private SelectionContext choose(MPart extension, ItemId item) {
        return select(extension.getElementId(), item,
                () -> ((SelectionProbePart) extension.getObject()).choose(item));
    }

    /** Selects a row of the results table as a click does. */
    private SelectionContext selectRow(Listed item) {
        return select(ViewerPipelineTest.RESULTS_PART_ID, item.id(), () -> {
            table.widget.setSelection(item.row());
            Event event = new Event();
            event.item = table.widget.getItem(item.row());
            table.widget.notifyListeners(SWT.Selection, event);
        });
    }

    /** Clicks a cell of the gallery. */
    private SelectionContext selectCell(Gallery gallery, Listed item) {
        return select(GALLERY_PART_ID, item.id(), () -> {
            GalleryItem cell = gallery.getItem(0).getItem(item.row());
            gallery.showItem(cell);
            // paint (and lay out) the scrolled cells before reading their bounds
            gallery.redraw();
            gallery.update();
            Rectangle bounds = cell.getBounds();
            for (int type : new int[] { SWT.MouseDown, SWT.MouseUp }) {
                Event event = new Event();
                event.button = 1;
                event.x = bounds.x + bounds.width / 2;
                event.y = bounds.y + bounds.height / 2;
                gallery.notifyListeners(type, event);
            }
        });
    }

    private void waitResolved(ItemId item) {
        waitUntil("the viewers must take " + item, () -> ui(() -> {
            ViewerInput input = coordinator.currentInput();
            return !coordinator.isPending() && input != null && item.equals(input.itemId());
        }));
    }

    private void waitPreviewShows(ItemId item) {
        waitUntil("the Preview must show " + item, () -> ui(() -> {
            ViewerInput shown = preview.multiViewer().shownInput();
            return shown != null && item.equals(shown.itemId()) && coordinator.isCurrent(shown);
        }));
    }

    private void waitPreviewEmpty() {
        waitUntil("the Preview must show nothing", () -> ui(() -> {
            SwtMultiViewer viewers = preview.multiViewer();
            ViewerInput shown = viewers.shownInput();
            return viewers.isBlank() && shown != null && shown.isEmpty();
        }));
    }

    // ------------------------------------------------------------------
    // parts and items

    /** A new extension part, which e4 makes in the right area, behind the part shown there. */
    private MPart extensionPart(int number) {
        MPart made = ui(() -> {
            MPart part = MBasicFactory.INSTANCE.createPart();
            part.setElementId("iped.rcp.tests.selectionprobe." + number);
            part.setLabel("T253 " + number);
            part.setContributionURI(SelectionProbePart.CONTRIBUTION_URI);
            part.setCloseable(true);
            part.getTags().add(EPartService.REMOVE_ON_HIDE_TAG);
            MUIElement stack = window.getContext().get(EModelService.class).find(ModelAnchors.PART_STACK_RIGHT, window);
            @SuppressWarnings("unchecked")
            MElementContainer<MUIElement> right = (MElementContainer<MUIElement>) stack;
            right.getChildren().add(part);
            probes.add(part);
            parts.showPart(part, PartState.CREATE);
            return part;
        });
        assertTrue("e4 made the extension part", made.getObject() instanceof SelectionProbePart);
        return made;
    }

    private MPart part(String id) {
        return Objects.requireNonNull(ui(() -> parts.findPart(id)), id);
    }

    /** Shows the part without activating it. */
    private void show(String id) {
        ui(() -> parts.showPart(id, PartState.VISIBLE));
    }

    private void activate(String id) {
        activate(part(id));
    }

    private void activate(MPart part) {
        assertSame("the active part of the window", part, ui(() -> {
            parts.showPart(part, PartState.ACTIVATE);
            return parts.getActivePart();
        }));
    }

    /** Activates the gallery and waits until it lists the rows of the table. */
    private Gallery showTheGallery() {
        activate(GALLERY_PART_ID);
        Gallery gallery = ui(() -> descendant((Control) part(GALLERY_PART_ID).getWidget(), Gallery.class));
        assertNotNull("the gallery", gallery);
        waitUntil("the gallery must list the rows of the table", () -> ui(() -> gallery.getItemCount() > 0
                && gallery.getItem(0).getItemCount() == table.widget.getItemCount()));
        return gallery;
    }

    /** UI thread: the folder of the tabs of the related items. */
    private CTabFolder relatedFolder() {
        return descendant((Control) parts.findPart(ViewerPipelineTest.RELATED_PART_ID).getWidget(), CTabFolder.class);
    }

    private static <T extends Control> T descendant(Control control, Class<T> type) {
        if (type.isInstance(control)) {
            return type.cast(control);
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                T found = descendant(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The first items of the listing that have a hash, at most {@value #ITEMS}. */
    private static List<Listed> itemsWithAHash(IPEDMultiSource source, ResultSet listing) throws IOException {
        List<Listed> found = new ArrayList<>();
        for (int row = 0; row < Math.min(listing.size(), ROWS_READ) && found.size() < ITEMS; row++) {
            IItemId id = listing.result().getItem(row);
            Document document = source.getReader().document(source.getLuceneId(id));
            String hash = document.get(BasicProps.HASH);
            if (hash != null && !hash.isBlank()) {
                found.add(new Listed(row, new ItemId(id.getSourceId(), id.getId()), hash));
            }
        }
        return found;
    }

    private static <T> T ui(Result<T> action) {
        return UIThreadRunnable.syncExec(action);
    }

    private void waitUntil(String failureMessage, BooleanSupplier check) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage + "; the viewers have " + ui(() -> {
                    ViewerInput input = coordinator.currentInput();
                    return input == null ? "nothing"
                            : "the input " + input.stamp() + " of " + input.itemId() + (coordinator.isPending()
                                    ? ", and another one is pending" : "");
                });
            }
        }, WAIT_MS);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(SelectionServiceMirrorTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
