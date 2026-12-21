package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.eclipse.core.runtime.Platform;
import org.eclipse.e4.core.contexts.ContextInjectionFactory;
import org.eclipse.e4.core.contexts.EclipseContextFactory;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.di.suppliers.ExtendedObjectSupplier;
import org.eclipse.e4.core.di.suppliers.IObjectDescriptor;
import org.eclipse.e4.core.di.suppliers.IRequestor;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MTrimBar;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.model.application.ui.menu.MToolControl;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.junit.AfterClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.IUiEventPublisher;
import iped.rcp.core.events.StatusLineTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.layout.LayoutReset;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.StatusLineControl;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Qualifier;

/**
 * The status line is born under the events of its topics (task T195,
 * inventory BU-04, VW-22 and VW-23). In the e4 of the 4.32 platform the
 * supplier of {@code @UIEventTopic} keeps the event being delivered in a map
 * shared by every subscriber: the thread that delivers the event puts it there
 * and takes it out again around the delivery to each {@code @UIEventTopic}
 * subscriber, and the injector that creates an object with a
 * {@code @UIEventTopic} method reads the map without a lock
 * ({@code containsKey}, then {@code get}). The topics of the RCP are posted
 * off the UI thread, so the status line, created with the trim of the window
 * while the listing of the case posts {@code results/CHANGED}, once failed to
 * be created ({@code NullPointerException} at
 * {@code EventObjectSupplier.java:168}) and the window had no status line.
 * Since T195 the UI objects take their topics through the event broker.
 *
 * <p>
 * {@link #b_theStatusLineIsBornAndShowsTheCountWhileResultsEventsArrive}
 * forces the race in two legs. First it holds a delivery of
 * {@code results/CHANGED} to a {@code @UIEventTopic} subscriber with the event
 * in the map of the supplier (the subscriber waits in the resolution of a
 * test qualifier, {@link Held}), as the delivery of the listing had it while
 * the window created its trim: meanwhile a twin with the injection shape the
 * line had before T195 must take the held event before its
 * {@code @PostConstruct}, which shows that the test reaches the window of the
 * race, and the status line, made by the injector in a hidden shell and by the
 * renderer as a tool control of the trim of the window, must be born, show the
 * count of the listing and subscribe its three topics through the broker,
 * once. Then a thread posts {@code results/CHANGED} in a loop through the
 * publisher of the RCP, with {@code @UIEventTopic} subscribers keeping the map
 * busy, while the status line (and the twin, whose failures and early events
 * are only logged: the timing decides) is created and dropped over and over:
 * each one must be born, show the count and hold its three subscriptions until
 * it is dropped; the subscriptions registered in the framework are counted on
 * a sample of the creations and once at the end (none may be left), because a
 * query of the service registry costs about a quarter of a second once the
 * engine installed its security manager. A tool control created then follows
 * the events (the opening indicator and the count of two searches), and the
 * workbench log has no {@code NullPointerException}.
 *
 * <p>
 * {@link #a_noSubscriptionGoesThroughTheInjectorNorDoublesOnAResetOrACaseSwitch}
 * checks the product objects that exist: none takes an RCP topic through the
 * injector, and "Restore layout" (task T153) and a case switch keep every
 * object and its subscriptions, none doubled.
 *
 * <p>
 * All the classes share one workbench and run in file-system order: this one
 * lists the whole case before the race, whatever the class before left
 * listed, and leaves it listed (the follow leg runs a search and the listing
 * again, also when it fails; the case switch reopens the same case), its tool controls
 * out of the trim (taken out of rendering, which disposes them, before they
 * leave the model: a plain removal only hides an element) and its test
 * objects and services dropped.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class StatusLineRaceTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(StatusLineRaceTest.class);

    /** Element id of the status line tool control in {@code Application.e4xmi}. */
    static final String STATUS_LINE_ELEMENT_ID = "iped.rcp.views.statusline";
    /** Element id of the bottom trim bar of the main window. */
    static final String BOTTOM_TRIM_ID = "iped.rcp.app.trimbar.bottom";
    /** Element id of the tool controls this test adds to the trim. */
    static final String RACE_CONTROL_ID = "iped.rcp.tests.swtbot.statusline.race";
    /** Bundle that registers the subscriptions of the e4 event broker. */
    static final String BROKER_BUNDLE = "org.eclipse.e4.ui.services";
    /** Bundle that registers the subscriptions of {@code @UIEventTopic} ({@code EventObjectSupplier}). */
    static final String INJECTOR_BUNDLE = "org.eclipse.e4.core.di.extensions.supplier";

    /** The topics of the RCP (public and internal). */
    static final List<String> RCP_TOPICS = List.of(UiEventTopics.CASE_OPENED, UiEventTopics.CASE_CLOSED,
            UiEventTopics.CASE_RELOADED, UiEventTopics.RESULTS_CHANGED, UiEventTopics.BOOKMARKS_CHANGED,
            StatusLineTopics.EVIDENCE_OPENING);
    /** The topics of the status line. */
    static final List<String> LINE_TOPICS = List.of(UiEventTopics.RESULTS_CHANGED, UiEventTopics.CASE_CLOSED,
            StatusLineTopics.EVIDENCE_OPENING);

    /** The narrower search of the follow leg (the images of the case, as {@code FiltersGalleryTest}). */
    private static final String NARROWER_QUERY = "type:jpg";

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long UI_TIMEOUT_MS = 30_000;
    /** Most creations of the status line by the injector under the events. */
    private static final int RACE_CREATIONS = 2_000;
    /** Most time for the creations by the injector under the events. */
    private static final long RACE_MAX_MS = 30_000;
    /** Creations of the status line as a tool control of the trim under the events. */
    private static final int TRIM_CREATIONS = 20;
    /** {@code @UIEventTopic} subscribers that keep the map of the supplier busy under the events. */
    private static final int BUSY_SUBSCRIBERS = 4;
    /** Most {@code results/CHANGED} events posted and not yet delivered to every subscriber. */
    private static final int MAX_PENDING_EVENTS = 4;
    /** Under the events, the subscriptions registered in the framework are counted every so many creations. */
    private static final int REGISTRY_SAMPLE = 200;

    private final SWTBot bot = MainWindow.bot();

    @Test
    public void a_noSubscriptionGoesThroughTheInjectorNorDoublesOnAResetOrACaseSwitch() throws Exception {
        ICaseSessionManager sessions = openSession();
        waitListed();
        Path log = workbenchLog();
        long logMark = sizeOf(log);

        Map<String, Integer> injector = registrations(INJECTOR_BUNDLE, RCP_TOPICS);
        assertTrue("no product object may take an RCP topic through @UIEventTopic (task T195): " + injector,
                injector.values().stream().allMatch(count -> count == 0));

        // the default arrangement first: the second reset then moves nothing
        // and creates no part, so whatever changes in it is a subscription
        assertTrue("the default arrangement must be kept", ui(() -> LayoutReset.reset(application())));
        Map<String, Object> objects = ui(StatusLineRaceTest::liveObjects);
        Map<String, Integer> subscribed = registrations(BROKER_BUNDLE, RCP_TOPICS);
        assertTrue("the results table and the status line subscribe results/CHANGED: " + subscribed,
                subscribed.get(UiEventTopics.RESULTS_CHANGED) >= 2);
        assertTrue("the status line subscribes the opening indicator: " + subscribed,
                subscribed.get(StatusLineTopics.EVIDENCE_OPENING) >= 1);
        LOGGER.info("T195: {} live UI objects, broker subscriptions {}", objects.size(), subscribed); //$NON-NLS-1$

        assertTrue("the default arrangement must be kept", ui(() -> LayoutReset.reset(application())));
        assertSameObjects("Restore layout", objects, ui(StatusLineRaceTest::liveObjects));
        assertEquals("Restore layout must not double nor drop a subscription", subscribed,
                registrations(BROKER_BUNDLE, RCP_TOPICS));

        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        try {
            SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS);
        } finally {
            files.restore();
        }
        assertSameObjects("a case switch", objects, ui(StatusLineRaceTest::liveObjects));
        assertEquals("a case switch must not double nor drop a subscription", subscribed,
                registrations(BROKER_BUNDLE, RCP_TOPICS));
        // the line still takes its events, once: the count of the new listing
        String count = StatusLineControl.countText(listing().size());
        waitUntil("the status line must show the count of the reopened case: " + count,
                () -> count.equals(ui(() -> text(statusLineWidget(), StatusLineControl.COUNT_WIDGET_ID))));

        assertNoNullPointerLogged(log, logMark);
    }

    @Test
    public void b_theStatusLineIsBornAndShowsTheCountWhileResultsEventsArrive() throws Exception {
        openSession();
        waitListed();
        // the whole case, whatever the class before left listed (audit of the wave 4 integration, 2026-12-12:
        // the order of the classes is the order of the file system, alphabetical only on NTFS)
        SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS); //$NON-NLS-1$
        ResultSet listed = listing();
        String expectedCount = StatusLineControl.countText(listed.size());
        Path log = workbenchLog();
        long logMark = sizeOf(log);
        IUiEventPublisher publisher = service(IUiEventPublisher.class);
        String uri = ui(() -> realStatusLine().getContributionURI());
        LOGGER.info("T195: {} event handlers registered in the framework", eventHandlerCount()); //$NON-NLS-1$

        HoldSupplier hold = new HoldSupplier();
        ServiceRegistration<ExtendedObjectSupplier> holdRegistration = registerHoldSupplier(hold);
        IEclipseContext race = ui(() -> mainWindow().getContext().createChild("T195 race")); //$NON-NLS-1$
        Shell hidden = ui(() -> new Shell(Display.getCurrent()));
        List<Object> subscribers = new ArrayList<>();
        AtomicLong delivered = new AtomicLong();
        AtomicLong posted = new AtomicLong();
        AtomicBoolean posting = new AtomicBoolean(true);
        // the pacer, registered after the subscribers of the product, gets each
        // event after them: posted minus delivered is what is still on its way
        ServiceRegistration<EventHandler> pacer = registerHandler(UiEventTopics.RESULTS_CHANGED,
                event -> delivered.incrementAndGet());
        Thread poster = null;
        Stats stats = new Stats();
        try {
            subscribers.add(ui(() -> ContextInjectionFactory.make(HeldSubscriber.class, race)));
            createWhileADeliveryIsHeld(hold, publisher, listed, race, hidden, uri, expectedCount, stats, posted);
            waitUntil("the held event must be delivered: " + delivered + " of " + posted,
                    () -> delivered.get() >= posted.get());

            for (int i = 0; i < BUSY_SUBSCRIBERS; i++) {
                subscribers.add(ui(() -> ContextInjectionFactory.make(BusySubscriber.class, race)));
            }
            poster = new Thread(() -> {
                long generation = listed.generation();
                while (posting.get()) {
                    if (posted.get() - delivered.get() < MAX_PENDING_EVENTS) {
                        posted.incrementAndGet();
                        publisher.post(UiEventTopics.RESULTS_CHANGED, generation);
                    } else {
                        LockSupport.parkNanos(20_000);
                    }
                }
            }, "T195 results/CHANGED poster"); //$NON-NLS-1$
            poster.setDaemon(true);
            poster.start();

            // the injector makes the line in a hidden shell, as the renderer of
            // the trim does in the window, and the twin between them
            Map<String, Integer> subscribedBefore = registrations(BROKER_BUNDLE, LINE_TOPICS);
            long deliveredBefore = delivered.get();
            long deadline = System.currentTimeMillis() + RACE_MAX_MS;
            while (stats.lines < RACE_CREATIONS && System.currentTimeMillis() < deadline) {
                boolean registry = stats.lines < 3 || stats.lines % REGISTRY_SAMPLE == 0;
                stats.line(ui(() -> createLine(race, hidden, registry)), expectedCount);
                stats.twin(ui(() -> createTwin(race, hidden)));
            }
            for (int i = 0; i < TRIM_CREATIONS; i++) {
                boolean registry = i < 2 || i == TRIM_CREATIONS - 1;
                stats.trim(ui(() -> createInTrim(uri, registry)), expectedCount);
            }
            long events = delivered.get() - deliveredBefore;
            assertEquals("no status line may stay subscribed once dropped", subscribedBefore,
                    registrations(BROKER_BUNDLE, LINE_TOPICS));
            LOGGER.info("T195 race: {} status lines made by the injector and {} by the renderer of the trim"
                    + " under {} results/CHANGED events, {} problems; mean ms per line {}, of which {} making it,"
                    + " {} counting the subscriptions in the registry ({} times) and {} dropping it; per trim"
                    + " control {}; the twin: {}"
                    + " made in {} ms on average, {} failed ({}), {} took the event of another subscriber" //$NON-NLS-1$
                    + " before its @PostConstruct", stats.lines, stats.trims, events, stats.problems.size(),
                    stats.mean(stats.lineNanos, stats.lines), stats.mean(stats.makeNanos, stats.lines),
                    stats.mean(stats.registryNanos, stats.registryChecks), stats.registryChecks,
                    stats.mean(stats.dropNanos, stats.lines),
                    stats.mean(stats.trimNanos, stats.trims), stats.twins, stats.mean(stats.twinNanos, stats.twins),
                    stats.twinFailures, stats.firstTwinFailure, InjectorSubscribedLine.EARLY.get());
            assertTrue("every status line must be born, show the count " + expectedCount
                    + " and subscribe its topics through the broker, once: " + stats.problems,
                    stats.problems.isEmpty());
            assertTrue("events must arrive during the creations: " + events, events > 0);
            assertEquals("the renderer must make the line each time", TRIM_CREATIONS + 1, stats.trims);
        } finally {
            posting.set(false);
            hold.release();
            if (poster != null) {
                poster.join(UI_TIMEOUT_MS);
            }
            waitUntil("the results/CHANGED events must all be delivered: " + delivered + " of " + posted,
                    () -> delivered.get() >= posted.get());
            pacer.unregister();
            ui(() -> {
                for (Object subscriber : subscribers) {
                    ContextInjectionFactory.uninject(subscriber, race);
                }
                race.dispose();
                hidden.dispose();
            });
            holdRegistration.unregister();
        }

        followTheEvents(publisher, listed.size(), uri);
        assertNoNullPointerLogged(log, logMark);
    }

    /**
     * Holds a delivery of {@code results/CHANGED} to the {@link HeldSubscriber}
     * with the event in the map of the e4 supplier, as the delivery of the
     * listing of the case had it while the window created its trim, and
     * creates meanwhile the twin, which must take the held event before its
     * {@code @PostConstruct} (the window of the race), and the status line by
     * the injector and by the renderer of the trim, which must be born, show
     * the count and subscribe through the broker.
     */
    private static void createWhileADeliveryIsHeld(HoldSupplier hold, IUiEventPublisher publisher, ResultSet listed,
            IEclipseContext race, Shell hidden, String uri, String expectedCount, Stats stats, AtomicLong posted)
            throws InterruptedException {
        int early = InjectorSubscribedLine.EARLY.get();
        hold.arm();
        try {
            posted.incrementAndGet();
            publisher.post(UiEventTopics.RESULTS_CHANGED, listed.generation());
            assertTrue("the delivery to the @UIEventTopic subscriber must be held", hold.awaitHeld(UI_TIMEOUT_MS));
            TwinCreation twin = ui(() -> createTwin(race, hidden));
            assertNull("the twin must be made while the delivery is held: " + twin.failure(), twin.failure());
            assertEquals("the twin, with the @UIEventTopic methods of the status line before T195, must take"
                    + " the held event of another subscriber before its @PostConstruct: the window of the race of"
                    + " the e4 supplier", early + 1, InjectorSubscribedLine.EARLY.get());
            stats.line(ui(() -> createLine(race, hidden, true)), expectedCount);
            stats.trim(ui(() -> createInTrim(uri, true)), expectedCount);
            assertTrue("while the delivery is held, the status line must be born, show the count " + expectedCount
                    + " and subscribe its topics through the broker, once: " + stats.problems,
                    stats.problems.isEmpty());
        } finally {
            hold.release();
        }
    }

    /**
     * A status line created after the events follows the next ones: the
     * opening indicator and the count of two searches (the narrower one and
     * the listing again).
     */
    private void followTheEvents(IUiEventPublisher publisher, int listedSize, String uri) {
        MToolControl kept = ui(() -> {
            MToolControl control = newToolControl(uri);
            bottomTrim().getChildren().add(control);
            return control;
        });
        try {
            Control line = ui(() -> (Control) kept.getWidget());
            assertNotNull("the tool control must be rendered", line);
            publisher.post(StatusLineTopics.EVIDENCE_OPENING, Boolean.TRUE);
            waitUntil("the opening indicator of the new line must show",
                    () -> ui(() -> showing(line, StatusLineControl.OPENING_WIDGET_ID)));
            publisher.post(StatusLineTopics.EVIDENCE_OPENING, Boolean.FALSE);
            waitUntil("the opening indicator of the new line must hide",
                    () -> !ui(() -> showing(line, StatusLineControl.OPENING_WIDGET_ID)));

            SearchBarDriver.runSearch(bot, NARROWER_QUERY, SEARCH_TIMEOUT_MS);
            int narrower = listing().size();
            assertNotEquals("the narrower search must list another number of items", listedSize, narrower);
            String narrowerCount = StatusLineControl.countText(narrower);
            waitUntil("the new line must show the count of the search: " + narrowerCount,
                    () -> narrowerCount.equals(ui(() -> text(line, StatusLineControl.COUNT_WIDGET_ID))));

            SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS); //$NON-NLS-1$
            String listedCount = StatusLineControl.countText(listing().size());
            waitUntil("the new line must show the count of the listing: " + listedCount,
                    () -> listedCount.equals(ui(() -> text(line, StatusLineControl.COUNT_WIDGET_ID))));
        } finally {
            publisher.post(StatusLineTopics.EVIDENCE_OPENING, Boolean.FALSE);
            ui(() -> dropFromTrim(kept));
            // the whole case listed, as the leg found it, also when it failed after the narrower search
            ResultSet current = service(SearchService.class).getCurrent();
            if (current != null && !current.queryText().isEmpty()) {
                try {
                    SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS); //$NON-NLS-1$
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not list the whole case again after the test", e); //$NON-NLS-1$
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // creations (UI thread)

    /**
     * What one creation of the status line showed and subscribed, and its
     * times: {@code subscribed}, the topics its {@link UiEventSubscriptions}
     * held once made; {@code closed}, whether they were closed once it was
     * dropped; {@code added} and {@code left}, the subscriptions of the broker
     * registered in the framework once it was made and once it was dropped
     * ({@code null} when the registry was not counted).
     */
    private record Creation(String how, Throwable failure, boolean rendered, String count, int subscribed,
            boolean closed, Map<String, Integer> added, Map<String, Integer> left, long nanos, long makeNanos,
            long registryNanos, long dropNanos) {
    }

    /**
     * The status line made by the injector in {@code parent}, read and
     * dropped; with {@code registry}, the subscriptions registered in the
     * framework are counted too. UI thread.
     */
    private static Creation createLine(IEclipseContext context, Composite parent, boolean registry) {
        long start = System.nanoTime();
        Map<String, Integer> before = registry ? registrations(BROKER_BUNDLE, LINE_TOPICS) : null;
        long registryTime = System.nanoTime() - start;
        IEclipseContext local = EclipseContextFactory.create("T195 status line"); //$NON-NLS-1$
        local.set(Composite.class, parent);
        Object control = null;
        try {
            long makeStart = System.nanoTime();
            control = ContextInjectionFactory.make(StatusLineControl.class, context, local);
            long make = System.nanoTime() - makeStart;
            UiEventSubscriptions subscriptions = subscriptionsOf(control);
            int subscribed = subscriptions == null || subscriptions.isClosed() ? 0 : subscriptions.size();
            Control[] children = parent.getChildren();
            Control line = children.length == 0 ? null : children[children.length - 1];
            String count = line == null ? null : text(line, StatusLineControl.COUNT_WIDGET_ID);
            long registryStart = System.nanoTime();
            Map<String, Integer> added = registry
                    ? difference(registrations(BROKER_BUNDLE, LINE_TOPICS), before)
                    : null;
            registryTime += System.nanoTime() - registryStart;
            long dropStart = System.nanoTime();
            ContextInjectionFactory.uninject(control, context);
            control = null;
            long drop = System.nanoTime() - dropStart;
            boolean closed = subscriptions != null && subscriptions.isClosed() && subscriptions.size() == 0;
            registryStart = System.nanoTime();
            Map<String, Integer> left = registry ? difference(registrations(BROKER_BUNDLE, LINE_TOPICS), before)
                    : null;
            registryTime += System.nanoTime() - registryStart;
            return new Creation("injector", null, line != null, count, subscribed, closed, added, left,
                    System.nanoTime() - start, make, registryTime, drop);
        } catch (RuntimeException e) {
            return new Creation("injector", e, false, null, 0, false, null, null, System.nanoTime() - start, 0,
                    registryTime, 0);
        } finally {
            if (control != null) {
                ContextInjectionFactory.uninject(control, context);
            }
            local.dispose();
            for (Control child : parent.getChildren()) {
                child.dispose();
            }
        }
    }

    /**
     * The status line made by the renderer as a tool control of the trim of
     * the window, read and dropped; with {@code registry}, the subscriptions
     * registered in the framework are counted too. UI thread.
     */
    private static Creation createInTrim(String uri, boolean registry) {
        long start = System.nanoTime();
        Map<String, Integer> before = registry ? registrations(BROKER_BUNDLE, LINE_TOPICS) : null;
        MToolControl control = newToolControl(uri);
        long makeStart = System.nanoTime();
        bottomTrim().getChildren().add(control);
        long make = System.nanoTime() - makeStart;
        Object object = control.getObject();
        UiEventSubscriptions subscriptions = object == null ? null : subscriptionsOf(object);
        boolean rendered;
        int subscribed;
        String count;
        Map<String, Integer> added;
        long drop;
        try {
            rendered = object instanceof StatusLineControl && control.getWidget() instanceof Control;
            subscribed = subscriptions == null || subscriptions.isClosed() ? 0 : subscriptions.size();
            count = rendered ? text((Control) control.getWidget(), StatusLineControl.COUNT_WIDGET_ID) : null;
            added = registry ? difference(registrations(BROKER_BUNDLE, LINE_TOPICS), before) : null;
        } finally {
            long dropStart = System.nanoTime();
            dropFromTrim(control);
            drop = System.nanoTime() - dropStart;
        }
        boolean closed = subscriptions != null && subscriptions.isClosed() && subscriptions.size() == 0;
        Map<String, Integer> left = registry ? difference(registrations(BROKER_BUNDLE, LINE_TOPICS), before) : null;
        return new Creation("trim", null, rendered, count, subscribed, closed, added, left, System.nanoTime() - start,
                make, 0, drop);
    }

    /** The subscriptions of a status line (its private field). */
    private static UiEventSubscriptions subscriptionsOf(Object control) {
        try {
            Field field = StatusLineControl.class.getDeclaredField("subscriptions"); //$NON-NLS-1$
            field.setAccessible(true);
            return (UiEventSubscriptions) field.get(control);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("StatusLineControl.subscriptions", e); //$NON-NLS-1$
        }
    }

    /** What one creation of the injector-subscribed twin gave. */
    private record TwinCreation(Throwable failure, boolean atCreation, long nanos) {
    }

    /** The twin made by the injector in {@code parent} and dropped. UI thread. */
    private static TwinCreation createTwin(IEclipseContext context, Composite parent) {
        long start = System.nanoTime();
        IEclipseContext local = EclipseContextFactory.create("T195 injector-subscribed twin"); //$NON-NLS-1$
        local.set(Composite.class, parent);
        try {
            Object twin;
            try {
                twin = ContextInjectionFactory.make(InjectorSubscribedLine.class, context, local);
            } catch (RuntimeException e) {
                return new TwinCreation(e, true, System.nanoTime() - start);
            }
            try {
                ContextInjectionFactory.uninject(twin, context);
            } catch (RuntimeException e) {
                return new TwinCreation(e, false, System.nanoTime() - start);
            }
            return new TwinCreation(null, false, System.nanoTime() - start);
        } finally {
            local.dispose();
            for (Control child : parent.getChildren()) {
                child.dispose();
            }
        }
    }

    private static MToolControl newToolControl(String uri) {
        MToolControl control = mainWindow().getContext().get(EModelService.class)
                .createModelElement(MToolControl.class);
        control.setElementId(RACE_CONTROL_ID);
        control.setContributionURI(uri);
        return control;
    }

    /**
     * Takes a tool control of this test out of the trim: out of rendering
     * first, which disposes it and calls its {@code @PreDestroy} (a plain
     * removal from the model only hides an element), then out of the model.
     * UI thread.
     */
    private static void dropFromTrim(MToolControl control) {
        control.setToBeRendered(false);
        bottomTrim().getChildren().remove(control);
    }

    /** What the creations of the race gave. Test thread. */
    private static final class Stats {
        int lines;
        int trims;
        int twins;
        int twinFailures;
        String firstTwinFailure = "none"; //$NON-NLS-1$
        long lineNanos;
        long makeNanos;
        long registryNanos;
        int registryChecks;
        long dropNanos;
        long trimNanos;
        long twinNanos;
        final List<String> problems = new ArrayList<>();

        void line(Creation creation, String expectedCount) {
            lines++;
            lineNanos += creation.nanos();
            makeNanos += creation.makeNanos();
            if (creation.added() != null) {
                registryChecks++;
                registryNanos += creation.registryNanos();
            }
            dropNanos += creation.dropNanos();
            check(creation, expectedCount);
        }

        void trim(Creation creation, String expectedCount) {
            if (creation.rendered()) {
                trims++;
            }
            trimNanos += creation.nanos();
            check(creation, expectedCount);
        }

        void twin(TwinCreation creation) {
            twins++;
            twinNanos += creation.nanos();
            if (creation.failure() != null) {
                twinFailures++;
                if (twinFailures == 1) {
                    firstTwinFailure = (creation.atCreation() ? "at creation: " : "at the drop: ")
                            + creation.failure();
                    LOGGER.info("T195: the injector-subscribed twin failed", creation.failure()); //$NON-NLS-1$
                }
            }
        }

        String mean(long nanos, int count) {
            return count == 0 ? "-" : String.format("%.2f", nanos / 1e6 / count); //$NON-NLS-1$ //$NON-NLS-2$
        }

        private void check(Creation creation, String expectedCount) {
            Map<String, Integer> once = new LinkedHashMap<>();
            Map<String, Integer> none = new LinkedHashMap<>();
            for (String topic : LINE_TOPICS) {
                once.put(topic, 1);
                none.put(topic, 0);
            }
            String problem = null;
            if (creation.failure() != null) {
                problem = "not created: " + creation.failure(); //$NON-NLS-1$
            } else if (!creation.rendered()) {
                problem = "no control"; //$NON-NLS-1$
            } else if (!expectedCount.equals(creation.count())) {
                problem = "count '" + creation.count() + "'";
            } else if (creation.subscribed() != LINE_TOPICS.size()) {
                problem = creation.subscribed() + " topics subscribed";
            } else if (!creation.closed()) {
                problem = "subscriptions not closed when dropped";
            } else if (creation.added() != null && !once.equals(creation.added())) {
                problem = "subscribed in the registry " + creation.added();
            } else if (creation.left() != null && !none.equals(creation.left())) {
                problem = "left subscribed in the registry " + creation.left();
            }
            if (problem != null && problems.size() < 20) {
                problems.add(creation.how() + " creation " + (lines + trims) + ": " + problem);
            }
        }
    }

    // ------------------------------------------------------------------
    // test objects of the injector

    /** Qualifier of the parameter that the {@link HoldSupplier} resolves. */
    @Qualifier
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ ElementType.PARAMETER, ElementType.FIELD })
    public @interface Held {
    }

    /**
     * Supplier of the {@link Held} parameters, registered for the test as an
     * extended object supplier of the injector: while armed, the resolution of
     * one off the UI thread waits until it is released, so the delivery that
     * resolves it keeps its event in the map of the supplier of
     * {@code @UIEventTopic}. Never waits on the UI thread.
     */
    public static final class HoldSupplier extends ExtendedObjectSupplier {

        private volatile CountDownLatch release;
        private final Semaphore held = new Semaphore(0);

        void arm() {
            held.drainPermits();
            release = new CountDownLatch(1);
        }

        boolean awaitHeld(long timeoutMs) throws InterruptedException {
            return held.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS);
        }

        void release() {
            CountDownLatch latch = release;
            release = null;
            if (latch != null) {
                latch.countDown();
            }
        }

        @Override
        public Object get(IObjectDescriptor descriptor, IRequestor requestor, boolean track, boolean group) {
            CountDownLatch latch = release;
            if (latch != null && Display.getCurrent() == null) {
                held.release();
                try {
                    latch.await(UI_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return Boolean.TRUE;
        }
    }

    /**
     * A subscriber of {@code results/CHANGED} through {@code @UIEventTopic}
     * whose deliveries the {@link HoldSupplier} can hold: the event stays in
     * the map of the supplier while the resolution of its second parameter
     * waits.
     */
    public static final class HeldSubscriber {

        @Inject
        @Optional
        public void onResultsChanged(@UIEventTopic(UiEventTopics.RESULTS_CHANGED) Long generation,
                @Held Object held) {
            // the delivery is what matters
        }
    }

    /**
     * A subscriber of {@code results/CHANGED} through {@code @UIEventTopic}:
     * each delivery to it puts the event in the map of the e4 supplier and
     * takes it out again, on the thread that delivers the event.
     */
    public static final class BusySubscriber {

        @Inject
        @Optional
        public void onResultsChanged(@UIEventTopic(UiEventTopics.RESULTS_CHANGED) Long generation) {
            // the delivery is what matters
        }
    }

    /**
     * The injection shape of the status line before task T195: the same
     * services, the same {@code @UIEventTopic} methods and the selection, and
     * a composite in the parent.
     */
    public static final class InjectorSubscribedLine {

        /** Events of another subscriber taken before the {@code @PostConstruct}. */
        static final AtomicInteger EARLY = new AtomicInteger();

        @Inject
        private SearchService searchService;

        @Inject
        private ItemAccessService itemAccess;

        @Inject
        private UISynchronize uiSync;

        private Composite line;

        @PostConstruct
        public void createControls(Composite parent) {
            line = new Composite(parent, SWT.NONE);
            line.setLayout(new GridLayout(3, false));
            new Label(line, SWT.LEFT);
            new Label(line, SWT.RIGHT).setText(searchService.getCurrent() == null ? "" : "listed");
        }

        @Inject
        @Optional
        public void onResultsChanged(@UIEventTopic(UiEventTopics.RESULTS_CHANGED) Long generation) {
            if (line == null && generation != null) {
                EARLY.incrementAndGet();
            }
        }

        @Inject
        @Optional
        public void onCaseClosed(@UIEventTopic(UiEventTopics.CASE_CLOSED) Object payload) {
            // the shape only
        }

        @Inject
        @Optional
        public void onSelection(@Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext selection) {
            // the shape only
        }

        @Inject
        @Optional
        public void onEvidenceOpening(@UIEventTopic(StatusLineTopics.EVIDENCE_OPENING) Boolean opening) {
            // the shape only
        }
    }

    private static ServiceRegistration<ExtendedObjectSupplier> registerHoldSupplier(HoldSupplier supplier) {
        BundleContext context = FrameworkUtil.getBundle(StatusLineRaceTest.class).getBundleContext();
        Dictionary<String, Object> properties = new Hashtable<>();
        properties.put(ExtendedObjectSupplier.SERVICE_CONTEXT_KEY, Held.class.getName());
        return context.registerService(ExtendedObjectSupplier.class, supplier, properties);
    }

    // ------------------------------------------------------------------
    // the workbench

    /** UI thread: the main window of the model. */
    private static MWindow mainWindow() {
        for (Shell shell : Display.getCurrent().getShells()) {
            if (!shell.isDisposed() && shell.getData("modelElement") instanceof MWindow window) { //$NON-NLS-1$
                return window;
            }
        }
        throw new IllegalStateException("the main window must be open"); //$NON-NLS-1$
    }

    private static MApplication application() {
        return mainWindow().getContext().get(MApplication.class);
    }

    /** UI thread: the bottom trim bar of the main window. */
    private static MTrimBar bottomTrim() {
        MWindow window = mainWindow();
        Object trim = window.getContext().get(EModelService.class).find(BOTTOM_TRIM_ID, window);
        if (!(trim instanceof MTrimBar bar)) {
            throw new IllegalStateException("no bottom trim bar " + BOTTOM_TRIM_ID); //$NON-NLS-1$
        }
        return bar;
    }

    /** UI thread: the status line tool control of the model. */
    private static MToolControl realStatusLine() {
        MWindow window = mainWindow();
        Object control = window.getContext().get(EModelService.class).find(STATUS_LINE_ELEMENT_ID, window);
        if (!(control instanceof MToolControl toolControl)) {
            throw new IllegalStateException("no status line " + STATUS_LINE_ELEMENT_ID); //$NON-NLS-1$
        }
        return toolControl;
    }

    /** UI thread: the widget of the status line of the window. */
    private static Control statusLineWidget() {
        Object widget = realStatusLine().getWidget();
        if (!(widget instanceof Control control)) {
            throw new IllegalStateException("the status line of the window has no widget"); //$NON-NLS-1$
        }
        return control;
    }

    /**
     * UI thread: the objects of the rendered parts and tool controls of the
     * main window, and its viewer coordinator, by element id.
     */
    private static Map<String, Object> liveObjects() {
        MWindow window = mainWindow();
        EModelService models = window.getContext().get(EModelService.class);
        Map<String, Object> objects = new TreeMap<>();
        for (MPart part : models.findElements(window, null, MPart.class, null)) {
            if (part.getObject() != null) {
                objects.put(part.getElementId(), part.getObject());
            }
        }
        for (MToolControl control : models.findElements(window, null, MToolControl.class, null)) {
            if (control.getObject() != null) {
                objects.put(control.getElementId(), control.getObject());
            }
        }
        Object coordinator = window.getContext().getLocal(ViewerLoadCoordinator.class);
        if (coordinator != null) {
            objects.put(ViewerLoadCoordinator.class.getName(), coordinator);
        }
        return objects;
    }

    private static void assertSameObjects(String what, Map<String, Object> before, Map<String, Object> after) {
        assertEquals(what + " must neither create nor drop a UI object", before.keySet(), after.keySet());
        for (Map.Entry<String, Object> entry : before.entrySet()) {
            assertSame(what + " must keep the object of " + entry.getKey(), entry.getValue(),
                    after.get(entry.getKey()));
        }
    }

    /**
     * The event subscriptions that {@code owner} registered, by topic: the
     * broker registers those of {@code IEventBroker.subscribe}, the supplier
     * of the injector those of {@code @UIEventTopic}. Any thread.
     */
    static Map<String, Integer> registrations(String owner, List<String> topics) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String topic : topics) {
            counts.put(topic, 0);
        }
        for (ServiceReference<?> reference : eventHandlers()) {
            if (reference.getBundle() == null || !owner.equals(reference.getBundle().getSymbolicName())) {
                continue;
            }
            for (String topic : topicsOf(reference)) {
                counts.computeIfPresent(topic, (key, count) -> count + 1);
            }
        }
        return counts;
    }

    private static int eventHandlerCount() {
        return eventHandlers().length;
    }

    private static ServiceReference<?>[] eventHandlers() {
        BundleContext context = FrameworkUtil.getBundle(StatusLineRaceTest.class).getBundleContext();
        try {
            ServiceReference<?>[] references = context.getAllServiceReferences(EventHandler.class.getName(), null);
            return references == null ? new ServiceReference<?>[0] : references;
        } catch (InvalidSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> topicsOf(ServiceReference<?> reference) {
        Object property = reference.getProperty(EventConstants.EVENT_TOPIC);
        if (property instanceof String topic) {
            return List.of(topic);
        }
        if (property instanceof String[] topics) {
            return List.of(topics);
        }
        if (property instanceof java.util.Collection<?> topics) {
            List<String> names = new ArrayList<>();
            for (Object topic : topics) {
                names.add(String.valueOf(topic));
            }
            return names;
        }
        return List.of();
    }

    private static Map<String, Integer> difference(Map<String, Integer> after, Map<String, Integer> before) {
        Map<String, Integer> difference = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : after.entrySet()) {
            difference.put(entry.getKey(), entry.getValue() - before.getOrDefault(entry.getKey(), 0));
        }
        return difference;
    }

    private static ServiceRegistration<EventHandler> registerHandler(String topic, EventHandler handler) {
        BundleContext context = FrameworkUtil.getBundle(StatusLineRaceTest.class).getBundleContext();
        Dictionary<String, Object> properties = new Hashtable<>();
        properties.put(EventConstants.EVENT_TOPIC, topic);
        return context.registerService(EventHandler.class, handler, properties);
    }

    /** UI thread: the text of the label with SWTBot id {@code id} under {@code root} ({@code null}: none). */
    private static String text(Control root, String id) {
        Control control = find(root, id);
        return control instanceof Label label ? label.getText() : null;
    }

    /** UI thread: whether the control with SWTBot id {@code id} under {@code root} is showing. */
    private static boolean showing(Control root, String id) {
        Control control = find(root, id);
        return control != null && control.isVisible();
    }

    private static Control find(Control control, String id) {
        if (control == null || control.isDisposed()) {
            return null;
        }
        if (id.equals(control.getData(SearchBarPart.SWTBOT_KEY))) {
            return control;
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                Control found = find(child, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // the session and the log

    private ICaseSessionManager openSession() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the status line race test",
                caseDir != null && !caseDir.isBlank());
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        return sessions;
    }

    /** Waits until no search of the bar runs and a result set is listed. */
    private void waitListed() {
        bot.waitUntil(Conditions.widgetIsEnabled(bot.buttonWithId(TriageFlowTest.SEARCH_BUTTON_ID)),
                SEARCH_TIMEOUT_MS);
        waitUntil("a result set must be listed", () -> service(SearchService.class).getCurrent() != null);
    }

    private static ResultSet listing() {
        ResultSet current = service(SearchService.class).getCurrent();
        assertNotNull("the case must be listed", current);
        return current;
    }

    /** The workbench log file (the e4 logger writes the framework log). */
    private static Path workbenchLog() {
        String configured = System.getProperty("osgi.logfile"); //$NON-NLS-1$
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured);
        }
        try {
            return Platform.getLogFileLocation().toFile().toPath();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static long sizeOf(Path file) {
        try {
            return file != null && Files.isRegularFile(file) ? Files.size(file) : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    /** Nothing appended to the workbench log since {@code mark} names a {@code NullPointerException}. */
    private static void assertNoNullPointerLogged(Path log, long mark) throws IOException {
        if (log == null || !Files.isRegularFile(log)) {
            return;
        }
        byte[] bytes = Files.readAllBytes(log);
        int from = mark <= bytes.length ? (int) mark : 0;
        String appended = new String(bytes, from, bytes.length - from, StandardCharsets.UTF_8);
        int at = appended.indexOf("NullPointerException"); //$NON-NLS-1$
        if (at >= 0) {
            int start = Math.max(0, appended.lastIndexOf("!ENTRY", at)); //$NON-NLS-1$
            throw new AssertionError("the workbench log names a NullPointerException: "
                    + appended.substring(start, Math.min(appended.length(), at + 2_000)));
        }
    }

    // ------------------------------------------------------------------

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static void ui(Runnable runnable) {
        UIThreadRunnable.syncExec((VoidResult) runnable::run);
    }

    private static void waitUntil(String message, BooleanSupplier condition) {
        waitUntil(message, condition, UI_TIMEOUT_MS);
    }

    private static void waitUntil(String message, BooleanSupplier condition, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError(message);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(message, e);
            }
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(StatusLineRaceTest.class).getBundleContext();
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
