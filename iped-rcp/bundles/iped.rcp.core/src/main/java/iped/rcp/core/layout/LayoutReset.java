package iped.rcp.core.layout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.advanced.MPerspective;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MPartSashContainerElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPartStack;
import org.eclipse.e4.ui.model.application.ui.basic.MStackElement;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.IPresentationEngine;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * "Restore layout" of the results context menu (task T153, inventory WS-09;
 * legacy {@code MenuClass.ResetLayout}, which calls
 * {@code App.adjustLayout(true)}, {@code App.java:1444-1527}): puts every part
 * of the main perspective back in the arrangement of {@code Application.e4xmi},
 * the e4 model the workspace area of the case persists (inventory WS-02,
 * divergence DV-12). The stacks leave their maximized and minimized states,
 * the parts dragged to other stacks or to windows of their own go back to
 * their stacks, in their order, the sashes get their weights back and each
 * stack shows its first part again.
 *
 * <p>
 * The default arrangement is a snippet of the application model: a copy of
 * the perspective taken when the model comes from {@code Application.e4xmi}
 * ({@link #keepDefault}, from the lifecycle), persisted with the rest of the
 * model. The layout version of the workspace area (bumped when the snippet
 * came in) resets the persisted models that lack it.
 *
 * <p>
 * The parts are moved, never created again: each keeps its object, its
 * widgets and what it shows (the legacy recreates its docks around the same
 * components). The new containers are rendered first and the parts moved into
 * them one at a time; in each old stack the shown part moves last, so no other
 * part of it is shown, and created, on the way. Parts the default arrangement
 * does not list (a drop-in extension installed later) go to the stack they
 * were in, or to the center stack. Listeners ({@link #addListener}) restore
 * the appearance kept outside the model, as the legacy reset brings the
 * gallery back to its default column count. UI thread only.
 */
public final class LayoutReset {

    private static final Logger LOGGER = LoggerFactory.getLogger(LayoutReset.class);

    /** The main perspective of {@code Application.e4xmi}. */
    public static final String PERSPECTIVE_ID = "iped.rcp.app.perspective.main";

    /** The stack of the results views, which gets the parts no stack takes. */
    public static final String CENTER_STACK_ID = "iped.rcp.app.partstack.center";

    /** The part the reset activates, as the legacy reset selects the table tab. */
    public static final String RESULTS_PART_ID = "iped.rcp.views.part.results";

    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private LayoutReset() {
    }

    /**
     * Keeps the arrangement of the main perspective as the default one, unless
     * the model has it already (a model restored from the workspace area keeps
     * the snippet of the model it was saved from). Call before the workbench
     * renders, while the model is the one of {@code Application.e4xmi} or the
     * restored one ({@code @ProcessAdditions}).
     */
    public static void keepDefault(MApplication application, EModelService modelService) {
        if (modelService.findSnippet(application, PERSPECTIVE_ID) != null) {
            return;
        }
        List<MPerspective> perspectives = modelService.findElements(application, PERSPECTIVE_ID, MPerspective.class,
                null);
        if (perspectives.isEmpty()) {
            LOGGER.warn("No perspective {} in the application model: 'Restore layout' is not available",
                    PERSPECTIVE_ID);
            return;
        }
        MUIElement snippet = modelService.cloneElement(perspectives.get(0), application);
        // the clone keeps the original in its transient data: drop it
        snippet.getTransientData().remove(EModelService.CLONED_FROM_KEY);
    }

    /**
     * Calls {@code listener} after each reset (UI thread).
     *
     * @return the action that removes the listener
     */
    public static Runnable addListener(Runnable listener) {
        LISTENERS.add(listener);
        return () -> LISTENERS.remove(listener);
    }

    /**
     * Puts the parts of the main perspective back in the default arrangement.
     *
     * @return whether the layout was reset (false without the default
     *         arrangement or the perspective)
     */
    public static boolean reset(MApplication application) {
        EModelService models = application.getContext().get(EModelService.class);
        MWindow window = null;
        MPerspective live = null;
        for (MWindow candidate : application.getChildren()) {
            List<MPerspective> found = models.findElements(candidate, PERSPECTIVE_ID, MPerspective.class, null);
            if (!found.isEmpty()) {
                window = candidate;
                live = found.get(0);
                break;
            }
        }
        MUIElement copy = live == null ? null : models.cloneSnippet(application, PERSPECTIVE_ID, window);
        if (!(copy instanceof MPerspective fresh) || fresh.getChildren().isEmpty()) {
            LOGGER.warn("'Restore layout' not done: no default arrangement of perspective {}", PERSPECTIVE_ID);
            return false;
        }
        Shell shell = window.getWidget() instanceof Shell windowShell ? windowShell : null;
        if (shell != null) {
            shell.setRedraw(false);
        }
        try {
            rearrange(models, window, live, fresh);
        } finally {
            if (shell != null && !shell.isDisposed()) {
                shell.setRedraw(true);
            }
        }
        EPartService parts = window.getContext().get(EPartService.class);
        MPart results = parts == null ? null : parts.findPart(RESULTS_PART_ID);
        if (results != null) {
            parts.activate(results);
        }
        for (Runnable listener : LISTENERS) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                LOGGER.warn("A listener of the layout reset failed", e);
            }
        }
        return true;
    }

    private static void rearrange(EModelService models, MWindow window, MPerspective live, MPerspective fresh) {
        // 1. the stacks leave their maximized and minimized states (the MinMax
        // addon restores them and drops their trim stacks)
        for (String tag : List.of(IPresentationEngine.MAXIMIZED, IPresentationEngine.MINIMIZED,
                IPresentationEngine.MINIMIZED_BY_ZOOM)) {
            for (MUIElement element : models.findElements(live, null, MUIElement.class, List.of(tag))) {
                element.getTags().remove(tag);
            }
        }

        // 2. the slots of the default arrangement: the parts leave the copy,
        // which keeps only its containers, their weights and their ids
        Map<String, Slot> slots = new LinkedHashMap<>();
        Map<MElementContainer<MUIElement>, String> selectedIds = new HashMap<>();
        // the default index of every element of the copy in its container
        Map<MUIElement, Integer> defaultIndex = new IdentityHashMap<>();
        for (MElementContainer<?> container : models.findElements(fresh, null, MElementContainer.class, null)) {
            List<?> children = container.getChildren();
            for (int i = 0; i < children.size(); i++) {
                defaultIndex.put((MUIElement) children.get(i), i);
            }
        }
        for (MPart part : models.findElements(fresh, null, MPart.class, null)) {
            MElementContainer<MUIElement> parent = part.getParent();
            if (part.getElementId() == null || parent == null || slots.containsKey(part.getElementId())) {
                continue;
            }
            slots.put(part.getElementId(), new Slot(parent, parent.getChildren().indexOf(part),
                    part.getContainerData()));
            if (parent.getSelectedElement() == part) {
                selectedIds.put(parent, part.getElementId());
            }
        }
        for (MPartStack stack : models.findElements(fresh, null, MPartStack.class, null)) {
            stack.setSelectedElement(null);
        }
        for (MPart part : models.findElements(fresh, null, MPart.class, null)) {
            MElementContainer<MUIElement> parent = part.getParent();
            if (parent != null) {
                parent.getChildren().remove(part);
            }
        }

        // 3. the empty containers are rendered next to the current ones
        List<MPartSashContainerElement> oldRoots = new ArrayList<>(live.getChildren());
        List<MPartSashContainerElement> newRoots = new ArrayList<>(fresh.getChildren());
        live.getChildren().addAll(newRoots);

        // 4. the parts move into them; in each old stack the shown part moves
        // last, so the stack shows no other part on the way
        Map<String, MPartStack> newStacks = new HashMap<>();
        for (MPartStack stack : models.findElements(live, null, MPartStack.class, null)) {
            if (isUnder(stack, newRoots) && stack.getElementId() != null) {
                newStacks.putIfAbsent(stack.getElementId(), stack);
            }
        }
        for (MPart part : partsInMoveOrder(models, live, newRoots)) {
            Slot slot = part.getElementId() == null ? null : slots.remove(part.getElementId());
            if (slot != null) {
                part.setContainerData(slot.containerData());
                insert(slot.parent(), part, slot.index(), defaultIndex);
            } else {
                // a part the default arrangement does not list
                String previousStack = part.getParent() != null ? part.getParent().getElementId() : null;
                MPartStack target = previousStack != null ? newStacks.get(previousStack) : null;
                if (target == null) {
                    target = newStacks.get(CENTER_STACK_ID);
                }
                if (target != null) {
                    target.getChildren().add(part);
                } else {
                    LOGGER.warn("Part {} kept out of the restored layout: no stack to take it",
                            part.getElementId());
                }
            }
        }

        // 5. each stack shows its default part again (or its first one)
        for (Map.Entry<MElementContainer<MUIElement>, String> entry : selectedIds.entrySet()) {
            MElementContainer<MUIElement> container = entry.getKey();
            for (MUIElement child : container.getChildren()) {
                if (entry.getValue().equals(child.getElementId())) {
                    container.setSelectedElement(child);
                    break;
                }
            }
        }
        for (MPartStack stack : newStacks.values()) {
            if (stack.getSelectedElement() == null && !stack.getChildren().isEmpty()) {
                stack.setSelectedElement(stack.getChildren().get(0));
            }
        }

        // 6. the old containers, now without parts, and the windows of their
        // own go; then the trim stacks left for the perspective
        for (MPartSashContainerElement old : oldRoots) {
            old.setToBeRendered(false);
            live.getChildren().remove(old);
        }
        for (MWindow detached : new ArrayList<>(live.getWindows())) {
            detached.setToBeRendered(false);
            live.getWindows().remove(detached);
        }
        models.resetPerspectiveModel(live, window);
    }

    /**
     * Inserts {@code part} in {@code parent} before the first element whose
     * default index is greater than {@code index}, and records its index.
     */
    private static void insert(MElementContainer<MUIElement> parent, MPart part, int index,
            Map<MUIElement, Integer> defaultIndex) {
        List<MUIElement> children = parent.getChildren();
        int position = 0;
        while (position < children.size()) {
            Integer other = defaultIndex.get(children.get(position));
            if (other != null && other > index) {
                break;
            }
            position++;
        }
        defaultIndex.put(part, index);
        children.add(position, part);
    }

    /**
     * The parts of {@code live} outside {@code newRoots}, in the order they
     * move: per container, the parts it does not show first.
     */
    private static List<MPart> partsInMoveOrder(EModelService models, MPerspective live,
            List<MPartSashContainerElement> newRoots) {
        List<MPart> ordered = new ArrayList<>();
        List<MPart> shownLast = new ArrayList<>();
        for (MPart part : models.findElements(live, null, MPart.class, null)) {
            if (isUnder(part, newRoots)) {
                continue;
            }
            MElementContainer<MUIElement> parent = part.getParent();
            if (parent instanceof MPartStack stack && stack.getSelectedElement() == (MStackElement) part) {
                shownLast.add(part);
            } else {
                ordered.add(part);
            }
        }
        // a stack's shown part goes after the other parts of every stack
        ordered.addAll(shownLast);
        return ordered;
    }

    private static boolean isUnder(MUIElement element, List<? extends MUIElement> roots) {
        for (MUIElement current = element; current != null; current = current.getParent()) {
            if (roots.contains(current)) {
                return true;
            }
        }
        return false;
    }

    /** The place of a part in the default arrangement. */
    private record Slot(MElementContainer<MUIElement> parent, int index, String containerData) {
    }
}
