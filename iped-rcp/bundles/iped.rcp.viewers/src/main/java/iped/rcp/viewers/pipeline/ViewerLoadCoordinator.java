package iped.rcp.viewers.pipeline;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.contexts.ContextInjectionFactory;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.swt.widgets.Display;
import org.osgi.service.event.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.io.IStreamSource;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.IUiEventPublisher;
import iped.rcp.core.events.StatusLineTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.items.CaseHelp;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.ContentServer;
import iped.utils.FileContentSource;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * Load pipeline of the viewer parts, one per workbench window (task T126,
 * absorbs T092; inventory VW-13, VW-16, VW-30): the SWT counterpart of the
 * legacy {@code ViewerController} + {@code FileProcessor} pair, without the EDT.
 *
 * <p>
 * Every selection gets a new <em>stamp</em>. The coordinator tells the parts
 * that a new input is coming ({@link Listener#inputPending}: a visible part
 * stops showing the previous item at once), cancels the resolution of the
 * previous selection and resolves the new one in a {@link ViewerResolveJob}.
 * The resolved {@link ViewerInput} reaches the parts only while its stamp is
 * still the current one; each part loads it in a Job of its own and shows it
 * only if it is still current ({@link #isCurrent}), so a quick change of
 * selection never shows a superseded item. The legacy pipeline did the same
 * with a {@code CancelableWorker} that canceled the previous load
 * ({@code FileProcessor.java:117-143}).
 *
 * <p>
 * Besides the selection, the coordinator:
 * <ul>
 * <li>shows nothing when the selection is emptied or the case closes
 * (inventory VW-16; legacy {@code ResultTableListener.java:82-89});</li>
 * <li>shows the help page of the case in the preview when a case opens, also
 * the case of the program arguments, opened before this coordinator existed,
 * and when Help ▸ Help asks ({@link #showCaseHelp}, task T127, inventory
 * VW-21; legacy {@code FileProcessor(-1)});</li>
 * <li>resolves the selection again on {@code case/RELOADED}: the near-live
 * reload swaps the engine source, and items of the replaced source stop being
 * readable one reload later;</li>
 * <li>gives the input of a selection the scroll target the view that made it
 * asked for ({@link ViewerScroll}, task T134: the entry of the item in the
 * preview chosen in the "referenced by" table, the message of "go to
 * chat"), also when the same selection is resolved again;</li>
 * <li>resolves the selection again when the reference item of the similar
 * faces filter changes (task T094; legacy {@code App.similarFacesRefItem}):
 * the shown image highlights its faces that match the new reference, and none
 * once the filter is cleared;</li>
 * <li>releases the items of a superseded input ({@link IItem#dispose()}: their
 * temporary copies) two seconds after it was superseded, like the legacy
 * {@code FileProcessor.disposeItem}, and those of the input shown when the
 * window closes at once, like the legacy {@code FileProcessor.disposeLastItem}
 * when the application closes;</li>
 * <li>posts the "Opening evidence" indicator of the status line around the
 * first access to an evidence ({@link StatusLineTopics#EVIDENCE_OPENING} of
 * {@code iped.rcp.core}, task T127, rule (8);
 * {@link ViewerResolveJob.StatusListener}); the status line reads the path of
 * the selected item itself, from the shared selection;</li>
 * <li>re-renders the current input with a new stamp when the theme changes
 * (inventory VW-30; legacy {@code App.java:964-972} calling
 * {@code ViewerController.reload()});</li>
 * <li>takes the case topics through the event broker
 * ({@link UiEventSubscriptions}, task T195), never through
 * {@code @UIEventTopic}, whose e4 supplier could fail the creation of the
 * coordinator (with the first viewer part) while one of them was being
 * delivered off the UI thread; only the theme topic, which the theme engine
 * sends on the UI thread, keeps the annotation;</li>
 * <li>keeps the "fix viewer" state shared by the chrome of every viewer part
 * (legacy single {@code chkFixed} check box of all viewer docks,
 * {@code App.java:1137-1141});</li>
 * <li>shares resources computed once per stamp between parts
 * ({@link #shared}): the text document of Text and Hits (task T129);</li>
 * <li>opens the stamp of every input it publishes in the local delivery of
 * the web viewers ({@link ContentServer}, task T128) and retires it when it
 * releases the input: the routes of a superseded stamp answer 404 from then
 * on. Stamps come from one counter of the process, so the stamps of two
 * windows never meet in the delivery.</li>
 * </ul>
 *
 * <p>
 * Threads: everything except {@link #isCurrent}, {@link #isViewerFixed},
 * {@link #currentStamp} and {@link #shared} runs on the UI thread, and so do
 * all listener calls.
 */
public final class ViewerLoadCoordinator {

    /**
     * Topic the e4 theme engine broadcasts after every theme change
     * ({@code IThemeEngine.Events.THEME_CHANGED}, sent synchronously through the
     * OSGi event admin by {@code ThemeEngine.setTheme}). Kept as a literal so
     * this bundle does not depend on the CSS theme bundle.
     */
    public static final String THEME_CHANGED_TOPIC = "org/eclipse/e4/ui/css/swt/theme/ThemeManager/themeChanged"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerLoadCoordinator.class);

    /** Delay before the items of a superseded input are released (legacy {@code FileProcessor.disposeItem}). */
    public static final long ITEM_RELEASE_DELAY_MS = 2_000;

    /** Receiver of the inputs of the coordinator (the viewer parts). UI thread. */
    public interface Listener {

        /** The current input changed: show it (an empty input shows nothing). */
        void inputChanged(ViewerInput input);

        /**
         * A new selection, made in part {@code originPartId} (or {@code null}),
         * is being resolved under {@code stamp}: the previous input is
         * superseded and must no longer be shown.
         */
        default void inputPending(long stamp, String originPartId) {
            // nothing by default
        }

        /** The shared "fix viewer" state changed. */
        default void viewerFixedChanged(boolean fixed) {
            // nothing by default
        }
    }

    /** Receiver of the render notifications of the parts (probes, telemetry). UI thread. */
    @FunctionalInterface
    public interface RenderListener {

        /**
         * Part {@code partId} finished showing {@code input} with
         * {@code viewer} ({@code null}: nothing to show, or no viewer for its
         * type); {@code current} tells whether the input was the current one
         * at that moment.
         */
        void rendered(String partId, ViewerInput input, ContentViewer viewer, boolean current);
    }

    /** Loader of a resource shared per stamp ({@link #shared}). */
    @FunctionalInterface
    public interface SharedLoader<T> {
        T load(ViewerInput input, IProgressMonitor monitor) throws Exception;
    }

    @Inject
    private ItemAccessService itemAccess;

    @Inject
    private SearchService searchService;

    /** Publisher of the status-line topics (task T127); absent in a plain test context. */
    @Inject
    @Optional
    private IUiEventPublisher eventPublisher;

    @Inject
    private FilterStateService filterState;

    @Inject
    private IEventBroker eventBroker;

    /** The case session, for its help page (task T127); absent in a plain test context. */
    @Inject
    @Optional
    private ICaseSessionManager sessions;

    /**
     * The latest scroll request of the application context
     * ({@link ViewerScroll#KEY}, task T134), taken by {@link #scrollRequested}
     * before the selection it is for; written on the thread that set it.
     */
    private volatile ViewerScroll scrollRequest;

    /** The case topics of the coordinator (task T195); closed with it. */
    private UiEventSubscriptions subscriptions;

    private final Display display;
    private final List<Listener> listeners = new ArrayList<>();
    private final List<RenderListener> renderListeners = new CopyOnWriteArrayList<>();

    /**
     * Source of the stamps of every coordinator of the process (task T128):
     * each coordinator still sees its own stamps grow, and the local delivery
     * of the web viewers, one per process, never gets the same stamp from two
     * windows.
     */
    private static final AtomicLong STAMPS = new AtomicLong();

    /** Stamp of the latest selection or content; written on the UI thread only. */
    private volatile long stamp;
    /** Latest published input, {@code null} before the first one. */
    private ViewerInput current;
    /** A selection is being resolved under {@link #stamp}. */
    private boolean pending;
    /** Selection behind the current or pending input; {@code null} for content shown without one. */
    private SelectionContext selection;
    private ViewerResolveJob resolveJob;
    private volatile boolean viewerFixed;
    private boolean disposed;
    /**
     * Reference item of the similar faces filter that the latest resolution
     * used, or {@code null}; written on the UI thread, read by the filter
     * listener on any thread.
     */
    private volatile IItem facesReference;
    private Runnable filterUnsubscriber;

    private final Object sharedLock = new Object();
    private long sharedStamp = -1;
    private final Map<String, CompletableFuture<Object>> sharedValues = new HashMap<>();

    /** Created by {@link #forWindow} through the e4 injector, on the UI thread. */
    public ViewerLoadCoordinator() {
        Display currentDisplay = Display.getCurrent();
        this.display = currentDisplay != null ? currentDisplay : Display.getDefault();
    }

    /**
     * Follows the case topics (task T195: through the broker, see the class
     * comment) and the similar faces filter (task T094). The injector already
     * called {@link #selectionChanged}, so a filter set meanwhile is checked
     * once here; the case events carry no state to read again: a case closed
     * before the coordinator existed left it no selection. UI thread.
     */
    @PostConstruct
    void start() {
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::caseOpened)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::caseClosed)
                .on(UiEventTopics.CASE_RELOADED, Object.class, this::caseReloaded);
        if (filterState != null) {
            filterUnsubscriber = filterState.addChangeListener(this::filtersChanged);
            runOnUi(this::facesReferenceChanged);
        }
        // the case the program arguments named opened before the workbench,
        // and so before this coordinator: its help page goes to the preview
        // now (task T127; legacy UICaseDataLoader.java:127-128)
        runOnUi(this::showCaseHelpWhenIdle);
    }

    /** Shows the help page of the open case unless the viewers show something. UI thread. */
    private void showCaseHelpWhenIdle() {
        if (!disposed && !hasActiveSelection() && (current == null || current.isEmpty())) {
            showCaseHelp();
        }
    }

    /**
     * The coordinator of {@code window}, created in the window context on first
     * use. UI thread.
     */
    public static ViewerLoadCoordinator forWindow(MWindow window) {
        IEclipseContext context = window.getContext();
        ViewerLoadCoordinator coordinator = context.getLocal(ViewerLoadCoordinator.class);
        if (coordinator == null) {
            coordinator = ContextInjectionFactory.make(ViewerLoadCoordinator.class, context);
            context.set(ViewerLoadCoordinator.class, coordinator);
        }
        return coordinator;
    }

    // ------------------------------------------------------------------
    // inputs

    /**
     * Selection sync (FR-011): the active item of the shared selection drives
     * the viewers. The e4 injector calls this at creation and on every change
     * of {@link UiEventTopics#SELECTION_KEY}, on the thread that changed it.
     */
    @Inject
    @Optional
    void selectionChanged(@Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext newSelection) {
        runOnUi(() -> onSelection(newSelection));
    }

    /**
     * A scroll request of a view (task T134): the view puts it in the
     * application context right before the selection it is for, so it is kept
     * here before {@link #selectionChanged} takes that selection. The e4
     * injector calls this at creation and on every change of
     * {@link ViewerScroll#KEY}, on the thread that changed it.
     */
    @Inject
    @Optional
    void scrollRequested(@Named(ViewerScroll.KEY) @Optional ViewerScroll request) {
        scrollRequest = request;
    }

    /**
     * A case opened (File ▸ Open Case, Recent Cases, the near-live open after
     * New Case): its help page goes to the preview (task T127; legacy
     * {@code UICaseDataLoader.java:127-128}, which showed it at every case
     * load, not at the reloads of a case being processed). An item selected
     * meanwhile keeps the viewers.
     */
    private void caseOpened(Object payload) {
        if (payload == null || disposed || hasActiveSelection()) {
            return;
        }
        showCaseHelp();
    }

    /** The case closed: show nothing (the addon also empties the selection). */
    private void caseClosed(Object payload) {
        if (payload == null || disposed) {
            return;
        }
        selection = null;
        cancelResolve();
        publish(ViewerInput.empty(nextStamp(), null));
    }

    /**
     * Near-live reload (FR-029): resolve the selection again on the new engine
     * source. The parts keep showing the current item meanwhile. A resolution
     * still running may have read the replaced source, so it starts over under
     * a new stamp (a pending selection stays pending).
     */
    private void caseReloaded(Object payload) {
        if (payload == null || disposed || selection == null || selection.activeItem() == null) {
            return;
        }
        boolean selectionPending = pending;
        cancelResolve();
        pending = selectionPending;
        long newStamp = nextStamp();
        resolve(newStamp, selection);
    }

    /**
     * A filter changed, on the thread that changed it: only a new reference of
     * the similar faces filter (set, replaced or cleared) changes what the
     * viewers show.
     */
    private void filtersChanged() {
        if (SimilarityFilters.similarFacesReference(filterState) != facesReference) {
            runOnUi(this::facesReferenceChanged);
        }
    }

    /**
     * The reference of the similar faces filter may have changed: resolve the
     * selection again with it, so the highlighted faces follow the filter (the
     * legacy cleared the viewers on every new listing and highlighted the faces
     * at the next selection). The parts keep showing the current item meanwhile,
     * as on a near-live reload. UI thread.
     */
    private void facesReferenceChanged() {
        if (disposed) {
            return;
        }
        IItem reference = SimilarityFilters.similarFacesReference(filterState);
        if (reference == facesReference) {
            return;
        }
        if (selection == null || selection.activeItem() == null) {
            // nothing resolved is shown; the next selection uses the reference
            facesReference = reference;
            return;
        }
        boolean selectionPending = pending;
        cancelResolve();
        pending = selectionPending;
        long newStamp = nextStamp();
        resolve(newStamp, selection);
    }

    /**
     * Theme change: re-render what is shown (inventory VW-30). The one topic
     * kept on {@code @UIEventTopic} (task T195): the theme engine sends it
     * synchronously on the UI thread ({@code ThemeEngine.setTheme}, from the
     * workbench and the theme menu), so its delivery never runs beside the
     * creation of an object on that thread, which is what the race of the e4
     * supplier needs.
     */
    @Inject
    @Optional
    void themeChanged(@UIEventTopic(THEME_CHANGED_TOPIC) Event event) {
        if (event != null) {
            reload();
        }
    }

    private void onSelection(SelectionContext newSelection) {
        if (disposed) {
            return;
        }
        selection = newSelection;
        cancelResolve();
        long newStamp = nextStamp();
        if (newSelection == null || newSelection.activeItem() == null) {
            publish(ViewerInput.empty(newStamp, newSelection == null ? null : newSelection.originPartId()));
            return;
        }
        pending = true;
        for (Listener listener : List.copyOf(listeners)) {
            try {
                listener.inputPending(newStamp, newSelection.originPartId());
            } catch (RuntimeException e) {
                LOGGER.warn("Viewer listener failed on a pending input", e);
            }
        }
        resolve(newStamp, newSelection);
    }

    /**
     * The scroll target the view that made {@code toResolve} asked for (task
     * T134), or {@code null}: the request must be for that very selection.
     */
    private String scrollTargetOf(SelectionContext toResolve) {
        return ViewerScroll.targetOf(scrollRequest, toResolve);
    }

    /** A new stamp from the counter of the process, as the current one. UI thread. */
    private long nextStamp() {
        stamp = STAMPS.incrementAndGet();
        return stamp;
    }

    private void resolve(long resolveStamp, SelectionContext toResolve) {
        IItem reference = SimilarityFilters.similarFacesReference(filterState);
        facesReference = reference;
        ViewerResolveJob job = new ViewerResolveJob(resolveStamp, toResolve, itemAccess, searchService, reference,
                scrollTargetOf(toResolve), input -> runOnUi(() -> resolved(input)),
                opening -> postStatus(StatusLineTopics.EVIDENCE_OPENING, opening));
        resolveJob = job;
        job.schedule();
    }

    private void resolved(ViewerInput input) {
        if (disposed || input.stamp() != stamp) {
            // superseded meanwhile: no part shows the item resolved for it
            releaseItems(input, null, ITEM_RELEASE_DELAY_MS);
            return;
        }
        publish(input);
    }

    /** Posts a status-line topic of {@code iped.rcp.core} (rule (8): the views bundle shows it). */
    private void postStatus(String topic, Object payload) {
        IUiEventPublisher publisher = eventPublisher;
        if (publisher != null) {
            publisher.post(topic, payload);
        }
    }

    private void publish(ViewerInput input) {
        ViewerInput previous = current;
        current = input;
        pending = false;
        resolveJob = null;
        if (!input.isEmpty()) {
            // before the parts load it: a web viewer publishes its content
            // under this stamp in the local delivery (task T128)
            ContentServer.get().openStamp(input.stamp());
        }
        releaseSharedBefore(input.stamp());
        for (Listener listener : List.copyOf(listeners)) {
            try {
                listener.inputChanged(input);
            } catch (RuntimeException e) {
                LOGGER.warn("Viewer listener failed on input {}", input.stamp(), e);
            }
        }
        releaseItems(previous, input, ITEM_RELEASE_DELAY_MS);
    }

    /**
     * Releases the items of a superseded input ({@link IItem#dispose()}: their
     * temporary copies and text cache) that {@code keep} does not show again (a
     * re-render keeps the same item objects), after {@code delayMs}: a delay
     * lets the viewers move to the new input — the legacy {@code FileProcessor}
     * disposed the previous item two seconds after the next one started
     * loading ({@code FileProcessor.java:154,248-260}) —, and no delay releases
     * them in the calling thread (the window closes: legacy
     * {@code FileProcessor.disposeLastItem}, {@code App.java:477}). Every
     * resolution creates item objects of its own, so no other input shares
     * them. Only items the coordinator resolved itself are released; content
     * shown through {@link #showContent} stays the caller's. The stamp of the
     * input is retired in the local delivery at the same moment, before the
     * items (task T128).
     */
    private static void releaseItems(ViewerInput old, ViewerInput keep, long delayMs) {
        if (old == null) {
            return;
        }
        long oldStamp = old.stamp();
        Set<IItem> items = Collections.newSetFromMap(new IdentityHashMap<>());
        if (old.item() != null) {
            items.add(old.item());
        }
        if (old.viewItem() != null) {
            items.add(old.viewItem());
        }
        if (keep != null) {
            items.remove(keep.item());
            items.remove(keep.viewItem());
        }
        boolean open = ContentServer.get().isOpen(oldStamp);
        if (items.isEmpty() && !open) {
            return;
        }
        if (delayMs <= 0) {
            // the stamp goes first: no request of the delivery reads an item
            // released below
            ContentServer.get().retireStamp(oldStamp);
            disposeAll(items);
            return;
        }
        Job job = Job.create("Release the items of a superseded viewer input", monitor -> { //$NON-NLS-1$
            ContentServer.get().retireStamp(oldStamp);
            disposeAll(items);
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        try {
            job.schedule(delayMs);
        } catch (IllegalStateException e) {
            // the job manager is already shut down (the application is exiting):
            // the stamp goes at once, the items with the process
            ContentServer.get().retireStamp(oldStamp);
            LOGGER.debug("Viewer items not released: {}", e.toString());
        }
    }

    private static void disposeAll(Set<IItem> items) {
        for (IItem item : items) {
            try {
                item.dispose();
            } catch (RuntimeException e) {
                LOGGER.debug("Could not release viewer item {}", item.getId(), e);
            }
        }
    }

    private void cancelResolve() {
        ViewerResolveJob job = resolveJob;
        resolveJob = null;
        if (job != null) {
            job.cancel();
        }
        pending = false;
    }

    /**
     * Shows content that is not a case item (e.g. the case help page, task
     * T127) in the viewer parts: the preview renders {@code content}; parts
     * that render items show nothing. Replaces the selection-driven input
     * until the next selection. UI thread.
     *
     * @return the stamp of the new input
     */
    public long showContent(String name, IStreamSource content, String mediaType) {
        checkUiThread();
        selection = null;
        cancelResolve();
        long newStamp = nextStamp();
        publish(new ViewerInput(newStamp, null, null, null, content, null, mediaType, Set.of(), null, null, null,
                name));
        return newStamp;
    }

    /**
     * Shows the help page of the open case in the preview (task T127,
     * inventory VW-21; legacy {@code FileProcessor(-1)},
     * {@code FileProcessor.java:97-114}): {@code <case>/iped/help/Help_<locale>.htm},
     * else {@code Help.htm} ({@link CaseHelp}), through {@link #showContent},
     * so the parts that render items show nothing meanwhile. Called when a
     * case opens and by Help ▸ Help. UI thread.
     *
     * @return whether a help page was shown: {@code false} without an open
     *         case or when the case has no help page
     */
    public boolean showCaseHelp() {
        checkUiThread();
        if (disposed || sessions == null) {
            return false;
        }
        CaseSession session = sessions.getSession();
        File help = session == null ? null : CaseHelp.of(session);
        if (help == null) {
            LOGGER.debug("No help page to show: {}", session == null ? "no case is open" : "the case has none"); //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        showContent(CaseHelp.NAME, new FileContentSource(help), CaseHelp.MEDIA_TYPE);
        return true;
    }

    /** Whether the shared selection has an item (the viewers show it, or will). */
    private boolean hasActiveSelection() {
        return selection != null && selection.activeItem() != null;
    }

    /**
     * Re-renders the current input under a new stamp (legacy
     * {@code ViewerController.reload()}); nothing when no input is shown or a
     * resolution is running — a new selection, or the selection again after a
     * near-live reload: the input it publishes is rendered anew anyway, and a
     * re-render under a newer stamp would drop it as superseded. UI thread.
     */
    public void reload() {
        checkUiThread();
        if (disposed || pending || resolveJob != null || current == null || current.isEmpty()) {
            return;
        }
        publish(current.withStamp(nextStamp()));
    }

    // ------------------------------------------------------------------
    // listeners and state

    /**
     * Registers a part. It immediately gets the current state (pending or
     * current input, fix state): parts are created lazily, often after the
     * selection changed (the replay of the pending selection of the bridged
     * base of the viewer parts, deleted with the bridge in task T143). UI
     * thread.
     */
    public void addListener(Listener listener) {
        checkUiThread();
        listeners.add(listener);
        listener.viewerFixedChanged(viewerFixed);
        if (pending) {
            listener.inputPending(stamp, selection == null ? null : selection.originPartId());
        } else if (current != null) {
            listener.inputChanged(current);
        }
    }

    /** UI thread. */
    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** Any thread. */
    public void addRenderListener(RenderListener listener) {
        renderListeners.add(listener);
    }

    /** Any thread. */
    public void removeRenderListener(RenderListener listener) {
        renderListeners.remove(listener);
    }

    /** Called by a part when it finished showing {@code input}. UI thread. */
    public void fireRendered(String partId, ViewerInput input, ContentViewer viewer) {
        boolean isCurrent = isCurrent(input);
        for (RenderListener listener : renderListeners) {
            try {
                listener.rendered(partId, input, viewer, isCurrent);
            } catch (RuntimeException e) {
                LOGGER.warn("Render listener failed", e);
            }
        }
    }

    /** Whether {@code input} is the latest input of this coordinator. Any thread. */
    public boolean isCurrent(ViewerInput input) {
        return input != null && input.stamp() == stamp;
    }

    /** Stamp of the latest selection or content. Any thread. */
    public long currentStamp() {
        return stamp;
    }

    /** Latest published input, or {@code null}. UI thread. */
    public ViewerInput currentInput() {
        return current;
    }

    /** Whether a selection is being resolved. UI thread. */
    public boolean isPending() {
        return pending;
    }

    /**
     * Reference item of the similar faces filter that the latest resolution
     * used (task T094), or {@code null}. Any thread.
     */
    public IItem facesReference() {
        return facesReference;
    }

    /** The shared "fix viewer" state. Any thread. */
    public boolean isViewerFixed() {
        return viewerFixed;
    }

    /** Sets the shared "fix viewer" state of every viewer part. UI thread. */
    public void setViewerFixed(boolean fixed) {
        checkUiThread();
        if (viewerFixed == fixed) {
            return;
        }
        viewerFixed = fixed;
        for (Listener listener : List.copyOf(listeners)) {
            listener.viewerFixedChanged(fixed);
        }
    }

    // ------------------------------------------------------------------
    // shared resources

    /**
     * A resource computed once for the stamp of {@code input} and shared by
     * every part that asks for the same {@code key} (task T129: one text
     * document per stamp for Text and Hits). The first caller loads it in its
     * own thread; the others wait for it, giving up when their monitor is
     * canceled. Resources of older stamps are dropped when a newer input is
     * published, and closed when they are {@link AutoCloseable}: a caller must
     * not use one after the coordinator moved past its stamp. Called from the
     * {@code prepare} Jobs, never on the UI thread.
     *
     * @return the resource, or {@code null} when {@code input} is no longer
     *         current
     * @throws OperationCanceledException when {@code monitor} is canceled
     * @throws Exception                  the failure of the loader
     */
    @SuppressWarnings("unchecked")
    public <T> T shared(ViewerInput input, String key, SharedLoader<T> loader, IProgressMonitor monitor)
            throws Exception {
        while (true) {
            CompletableFuture<Object> future;
            boolean loads = false;
            List<CompletableFuture<Object>> released = null;
            synchronized (sharedLock) {
                if (!isCurrent(input)) {
                    return null;
                }
                if (sharedStamp != input.stamp()) {
                    released = new ArrayList<>(sharedValues.values());
                    sharedValues.clear();
                    sharedStamp = input.stamp();
                }
                future = sharedValues.get(key);
                if (future == null) {
                    future = new CompletableFuture<>();
                    sharedValues.put(key, future);
                    loads = true;
                }
            }
            closeAll(released);
            if (loads) {
                try {
                    T value = loader.load(input, monitor);
                    future.complete(value);
                    return value;
                } catch (Exception | Error e) {
                    // let another caller (another part) try again
                    synchronized (sharedLock) {
                        sharedValues.remove(key, future);
                    }
                    future.completeExceptionally(e);
                    throw e;
                }
            }
            try {
                return (T) awaitShared(future, monitor);
            } catch (RetryException e) {
                // the loading caller was canceled: load it here if still wanted
            }
        }
    }

    private static Object awaitShared(CompletableFuture<Object> future, IProgressMonitor monitor) throws Exception {
        while (true) {
            if (monitor != null && monitor.isCanceled()) {
                throw new OperationCanceledException();
            }
            try {
                return future.get(100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // check the monitor again
            } catch (CancellationException e) {
                throw new RetryException();
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof OperationCanceledException) {
                    throw new RetryException();
                }
                if (cause instanceof Exception exception) {
                    throw exception;
                }
                throw e;
            }
        }
    }

    /** Signals a shared load whose loading caller was canceled. */
    private static final class RetryException extends Exception {
        private static final long serialVersionUID = 1L;

        RetryException() {
            super(null, null, false, false);
        }
    }

    private void releaseSharedBefore(long newStamp) {
        List<CompletableFuture<Object>> released;
        synchronized (sharedLock) {
            if (sharedStamp == newStamp || sharedValues.isEmpty()) {
                return;
            }
            released = new ArrayList<>(sharedValues.values());
            sharedValues.clear();
            sharedStamp = newStamp;
        }
        closeAll(released);
    }

    private static void closeAll(List<CompletableFuture<Object>> released) {
        if (released == null) {
            return;
        }
        for (CompletableFuture<Object> future : released) {
            future.thenAccept(value -> {
                if (value instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (Exception e) {
                        LOGGER.debug("Could not release a shared viewer resource", e);
                    }
                }
            });
        }
    }

    // ------------------------------------------------------------------

    @PreDestroy
    void dispose() {
        disposed = true;
        if (subscriptions != null) {
            subscriptions.close();
        }
        if (filterUnsubscriber != null) {
            filterUnsubscriber.run();
            filterUnsubscriber = null;
        }
        cancelResolve();
        listeners.clear();
        renderListeners.clear();
        releaseSharedBefore(Long.MIN_VALUE);
        // the window closes: what it showed is released at once, as the
        // legacy FileProcessor.disposeLastItem when the application closes
        // (a delayed job could be dropped by the job manager shutting down)
        releaseItems(current, null, 0);
        current = null;
    }

    private void runOnUi(Runnable runnable) {
        if (display.isDisposed()) {
            return;
        }
        if (Display.getCurrent() == display) {
            runnable.run();
        } else {
            display.asyncExec(runnable);
        }
    }

    private void checkUiThread() {
        if (Display.getCurrent() != display) {
            throw new IllegalStateException("ViewerLoadCoordinator must be used on the UI thread"); //$NON-NLS-1$
        }
    }
}
