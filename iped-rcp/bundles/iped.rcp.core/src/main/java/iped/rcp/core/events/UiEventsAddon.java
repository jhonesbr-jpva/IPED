package iped.rcp.core.events;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.contexts.RunAndTrack;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.UIEvents;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.e4.ui.workbench.modeling.ISelectionListener;
import org.osgi.service.event.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;

/**
 * e4 model addon wiring the selection contract (task T012, data-model
 * "SelectionContext"). Contributed by {@code Application.e4xmi}, so it lives
 * in the application context.
 *
 * <p>
 * Parts publish their selection through the standard e4 mechanism
 * ({@code ESelectionService.setSelection(new SelectionContext(...))}); this
 * addon mirrors the {@link SelectionContext} of the active part of every
 * window into the application {@link IEclipseContext} under
 * {@link UiEventTopics#SELECTION_KEY}, the shared selection, so any part —
 * including third-party ones (ui-extension-api contract) — can simply inject
 * {@code @Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext} and
 * be re-injected on every change, regardless of which part is active.
 *
 * <p>
 * The selections of a window go through a service that lives in its context,
 * and e4 makes the context after the addons, so this one listens to the
 * service of each window once the window has a context (task T253: the
 * listener it added when it was created, before any window had one, was
 * dropped without a word, and nothing was mirrored).
 *
 * <p>
 * The service hands over what the active part publishes, at once and on the
 * thread of the part (the UI thread), and what a part published in the
 * background once that part is activated. A selection that was already the
 * shared one never comes back that way: a part also gives the service the
 * selections it only follows (the results table does it with those of the
 * gallery), and activating it must not take the viewers back to an older item,
 * as in the legacy UI, where only a new selection changes them. So a part
 * publishes a new {@link SelectionContext} for each selection (e4 itself
 * ignores the object that the part already has), and an empty one to empty the
 * viewers: a {@code null}, or an object of another type, changes nothing here.
 * The parts of the RCP also set the key themselves, with the same object,
 * because they publish while another part is the active one too: the mirror
 * adds nothing to what they do.
 *
 * <p>
 * On {@link UiEventTopics#CASE_CLOSED} the shared selection is cleared: a
 * selection referencing items of a disposed session must not outlive it, not
 * even one published in the background by a part that is activated later.
 */
public class UiEventsAddon {

    private static final Logger LOGGER = LoggerFactory.getLogger(UiEventsAddon.class);

    private IEclipseContext context;
    private UiEventSubscriptions subscriptions;

    /** The selection service of each window that has a context. UI thread. */
    private final Map<MWindow, ESelectionService> services = new HashMap<>();

    /** The selections that were already the shared one, and those of a closed case. */
    private final PastSelections past = new PastSelections();

    private final ISelectionListener selectionListener = (part, selection) -> {
        if (selection instanceof SelectionContext published && !past.contains(published)) {
            context.set(UiEventTopics.SELECTION_KEY, published);
        }
    };

    @jakarta.annotation.PostConstruct
    void init(IEclipseContext context, MApplication application, IEventBroker eventBroker) {
        this.context = context;
        subscriptions = new UiEventSubscriptions(eventBroker)
                .onEvent(UIEvents.Context.TOPIC_CONTEXT, this::contextChanged)
                .onEvent(UiEventTopics.CASE_CLOSED, this::caseClosed);
        // every shared selection, whoever set the key: this addon, a part of
        // the RCP or an action ("go to chat")
        context.runAndTrack(new RunAndTrack() {
            @Override
            public boolean changed(IEclipseContext applicationContext) {
                if (applicationContext.get(UiEventTopics.SELECTION_KEY) instanceof SelectionContext shared) {
                    past.add(shared);
                }
                return !subscriptions.isClosed();
            }
        });
        for (MWindow window : application.getChildren()) {
            mirror(window);
        }
        LOGGER.debug("Selection/event wiring installed");
    }

    @jakarta.annotation.PreDestroy
    void dispose() {
        if (subscriptions != null) {
            subscriptions.close();
        }
        for (ESelectionService service : services.values()) {
            service.removeSelectionListener(selectionListener);
        }
        services.clear();
    }

    /** An element of the model got its context or lost it (e4 sends the event synchronously, on the UI thread). */
    private void contextChanged(Event event) {
        if (event.getProperty(UIEvents.EventTags.ELEMENT) instanceof MWindow window) {
            mirror(window);
        }
    }

    /**
     * Listens to the selection service of {@code window} while the window has a
     * context: the listeners of the service go with it. The window of a
     * detached part has the service of the window that holds it, which takes
     * the listener once.
     */
    private void mirror(MWindow window) {
        IEclipseContext windowContext = window.getContext();
        if (windowContext == null) {
            services.remove(window);
            return;
        }
        ESelectionService service = windowContext.get(ESelectionService.class);
        service.addSelectionListener(selectionListener);
        services.put(window, service);
        LOGGER.debug("The selections of the window {} go to the shared selection", window.getElementId());
    }

    /**
     * The case closed: there is no shared selection any more, and no selection
     * that the parts still have of the case becomes it when they are activated.
     */
    private void caseClosed(Event event) {
        context.set(UiEventTopics.SELECTION_KEY, null);
        services.forEach((window, service) -> {
            EPartService parts = window.getContext().get(EPartService.class);
            for (MPart part : parts.getParts()) {
                if (service.getSelection(part.getElementId()) instanceof SelectionContext ofTheClosedCase) {
                    past.add(ofTheClosedCase);
                }
            }
        });
    }

    /**
     * Selections told apart by identity (a record compares its items, up to
     * the whole listing) and held weakly: a part that may hand one over again
     * still has it, and the others need not be kept. Any thread.
     */
    private static final class PastSelections {

        private final List<WeakReference<SelectionContext>> references = new ArrayList<>();

        synchronized void add(SelectionContext selection) {
            references.removeIf(reference -> reference.refersTo(null));
            if (!contains(selection)) {
                references.add(new WeakReference<>(selection));
            }
        }

        synchronized boolean contains(SelectionContext selection) {
            for (WeakReference<SelectionContext> reference : references) {
                if (reference.refersTo(selection)) {
                    return true;
                }
            }
            return false;
        }
    }
}
