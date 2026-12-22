package iped.rcp.core.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.e4.core.contexts.ContextFunction;
import org.eclipse.e4.core.contexts.ContextInjectionFactory;
import org.eclipse.e4.core.contexts.EclipseContextFactory;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.contexts.RunAndTrack;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.core.services.log.Logger;
import org.eclipse.e4.ui.internal.workbench.ActivePartLookupFunction;
import org.eclipse.e4.ui.internal.workbench.SelectionAggregator;
import org.eclipse.e4.ui.internal.workbench.SelectionServiceImpl;
import org.eclipse.e4.ui.internal.workbench.UIEventPublisher;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.MApplicationFactory;
import org.eclipse.e4.ui.model.application.ui.basic.MBasicFactory;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.model.application.ui.basic.impl.BasicPackageImpl;
import org.eclipse.e4.ui.services.IServiceConstants;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.Notifier;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;

import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;

/**
 * {@link UiEventsAddon} (task T253; ui-extension-api contract): the selection a
 * part publishes only through the {@code ESelectionService} becomes the shared
 * one, under {@link UiEventTopics#SELECTION_KEY} of the application context, in
 * every window, however late the window gets its context.
 * <ul>
 * <li>The active part: at once. A part in the background: when it is
 * activated, as the e4 service hands its selection over.</li>
 * <li>A selection that was already the shared one never comes back with the
 * activation of a part, and neither does one of a closed case, so the parts of
 * the RCP, which also set the key themselves and give the service the
 * selections they only follow, work as without the mirror.</li>
 * </ul>
 * The selection service, its aggregator, the lookup of the active part and the
 * events of the model are the ones of e4, wired in this plain JVM as
 * {@code E4Application} wires them (the services of the application, then an
 * aggregator per window when its context is set, then the events); the broker
 * delivers at once, on the calling thread, as the real one does on the UI
 * thread. The SWTBot {@code SelectionServiceMirrorTest} covers the workbench.
 */
class UiEventsAddonTest {

    private static final String TABLE = "test.table";
    private static final String GALLERY = "test.gallery";

    private final DirectBroker broker = new DirectBroker();
    private final List<Throwable> failures = new ArrayList<>();
    private final MApplication application = MApplicationFactory.INSTANCE.createApplication();
    private final IEclipseContext applicationContext = EclipseContextFactory.create("application");
    private final UiEventsAddon addon = new UiEventsAddon();

    /** Every value the shared selection took after the start of the test. */
    private final List<Object> shared = new ArrayList<>();

    @BeforeEach
    void startTheApplication() {
        applicationContext.set(MApplication.class, application);
        applicationContext.set(IEventBroker.class, broker);
        applicationContext.set(Logger.class, new FailureLogger(failures));
        applicationContext.set(IServiceConstants.ACTIVE_PART, new ActivePartLookupFunction());
        applicationContext.set(ESelectionService.class.getName(), new ContextFunction() {
            @Override
            public Object compute(IEclipseContext context, String contextKey) {
                return ContextInjectionFactory.make(SelectionServiceImpl.class, context);
            }
        });
        application.setContext(applicationContext);
        ((Notifier) application).eAdapters().add(new UIEventPublisher(applicationContext));
        applicationContext.runAndTrack(new RunAndTrack() {
            private boolean started;

            @Override
            public boolean changed(IEclipseContext context) {
                Object value = context.get(UiEventTopics.SELECTION_KEY);
                if (started) {
                    shared.add(value);
                }
                started = true;
                return true;
            }
        });
    }

    @AfterEach
    void noListenerFailed() {
        assertEquals(List.of(), failures, "the aggregator of e4 logs what a listener throws");
    }

    @Test
    void theSelectionOfTheActivePartBecomesTheSharedOneAtOnce() {
        addon.init(applicationContext, application, broker);
        MWindow window = newWindow(TABLE);
        // as in the product: the window gets its context after the addon
        open(window);
        MPart table = part(window, TABLE);
        activate(table);
        assertEquals(List.of(), shared);

        SelectionContext first = selection(TABLE, 1);
        publish(table, first);
        assertSame(first, sharedSelection(), "the object the part published");
        SelectionContext second = selection(TABLE, 2);
        publish(table, second);
        assertSame(second, sharedSelection());
        SelectionContext none = new SelectionContext(null, List.of(), TABLE);
        publish(table, none);
        assertSame(none, sharedSelection(), "the empty selection, which empties the viewers");
        assertEquals(3, shared.size(), "one change per selection: " + shared);
    }

    @Test
    void aWindowThatAlreadyHasAContextIsMirroredToo() {
        MWindow window = newWindow(TABLE);
        open(window);
        MPart table = part(window, TABLE);
        activate(table);
        addon.init(applicationContext, application, broker);

        SelectionContext first = selection(TABLE, 1);
        publish(table, first);
        assertSame(first, sharedSelection());
    }

    @Test
    void everyWindowOfTheApplicationIsMirroredAlsoAfterItIsOpenedAgain() {
        addon.init(applicationContext, application, broker);
        MWindow one = newWindow(TABLE);
        MWindow two = newWindow(GALLERY);
        open(one);
        open(two);
        activate(part(one, TABLE));
        activate(part(two, GALLERY));

        SelectionContext ofTheFirst = selection(TABLE, 1);
        publish(part(one, TABLE), ofTheFirst);
        assertSame(ofTheFirst, sharedSelection(), "the active part of each window, whichever window is active");
        SelectionContext ofTheSecond = selection(GALLERY, 2);
        publish(part(two, GALLERY), ofTheSecond);
        assertSame(ofTheSecond, sharedSelection());

        // the window goes and comes back with another context, and so with another service
        close(two);
        open(two);
        activate(part(two, GALLERY));
        SelectionContext again = selection(GALLERY, 3);
        publish(part(two, GALLERY), again);
        assertSame(again, sharedSelection());
        SelectionContext still = selection(TABLE, 4);
        publish(part(one, TABLE), still);
        assertSame(still, sharedSelection(), "the other window went on");
        assertEquals(4, shared.size(), "one change per selection: " + shared);
    }

    @Test
    void aDetachedPartPublishesThroughTheWindowThatHoldsIt() {
        addon.init(applicationContext, application, broker);
        MWindow main = newWindow(TABLE);
        open(main);
        activate(part(main, TABLE));
        // the window of a detached part: inside the main window, whose context is the parent of its own
        MWindow detached = MBasicFactory.INSTANCE.createWindow();
        MPart gallery = newPart(GALLERY);
        detached.getChildren().add(gallery);
        main.getWindows().add(detached);
        IEclipseContext detachedContext = main.getContext().createChild("detached");
        detachedContext.set(MWindow.class, detached);
        detached.setContext(detachedContext);
        createPartContexts(detached);
        activate(gallery);

        SelectionContext first = selection(GALLERY, 1);
        publish(gallery, first);
        assertSame(first, sharedSelection());
        assertEquals(1, shared.size(), "one listener for both windows: " + shared);

        // the detached window goes, and the main one is still mirrored
        detached.setContext(null);
        detachedContext.dispose();
        activate(part(main, TABLE));
        SelectionContext second = selection(TABLE, 2);
        publish(part(main, TABLE), second);
        assertSame(second, sharedSelection());
    }

    @Test
    void aSelectionPublishedInTheBackgroundBecomesTheSharedOneWithTheActivationOfItsPart() {
        addon.init(applicationContext, application, broker);
        MWindow window = newWindow(TABLE, GALLERY);
        open(window);
        MPart table = part(window, TABLE);
        MPart gallery = part(window, GALLERY);
        activate(table);
        SelectionContext ofTheTable = selection(TABLE, 1);
        publish(table, ofTheTable);

        SelectionContext inTheBackground = selection(GALLERY, 2);
        publish(gallery, inTheBackground);
        assertSame(ofTheTable, sharedSelection(), "the selection of a part that is not the active one waits");
        activate(gallery);
        assertSame(inTheBackground, sharedSelection());
        assertEquals(2, shared.size(), "one change per selection: " + shared);
    }

    @Test
    void theActivationOfAPartNeverBringsAnOlderSelectionBack() {
        addon.init(applicationContext, application, broker);
        MWindow window = newWindow(TABLE, GALLERY);
        open(window);
        MPart table = part(window, TABLE);
        MPart gallery = part(window, GALLERY);

        // the gallery publishes as the parts of the RCP do, and the table,
        // in the background, gives the service the selection it follows
        activate(gallery);
        SelectionContext followed = selection(GALLERY, 1);
        publish(gallery, followed);
        applicationContext.set(UiEventTopics.SELECTION_KEY, followed);
        publish(table, followed);
        SelectionContext newer = selection(GALLERY, 2);
        publish(gallery, newer);
        applicationContext.set(UiEventTopics.SELECTION_KEY, newer);
        assertEquals(2, shared.size(), "the key set by the part and by the mirror changes once: " + shared);

        activate(table);
        assertSame(newer, sharedSelection(), "a tab brought to the front is no selection");
        assertSame(followed, window.getContext().get(IServiceConstants.ACTIVE_SELECTION),
                "e4 did hand the older selection over");

        // a selection only set under the key, as "go to chat" does, then followed in the background
        SelectionContext chat = selection("iped.rcp.gotochat", 3);
        applicationContext.set(UiEventTopics.SELECTION_KEY, chat);
        publish(gallery, chat);
        SelectionContext ofTheTable = selection(TABLE, 4);
        publish(table, ofTheTable);
        activate(gallery);
        assertSame(ofTheTable, sharedSelection());

        // a new selection of the same items is another selection
        SelectionContext equal = selection(TABLE, 4);
        assertEquals(ofTheTable, equal);
        publish(gallery, equal);
        assertSame(equal, sharedSelection());
        assertEquals(5, shared.size(), "one change per selection: " + shared);
    }

    @Test
    void noSelectionOfAClosedCaseIsLeftOrComesBack() {
        addon.init(applicationContext, application, broker);
        MWindow window = newWindow(TABLE, GALLERY);
        open(window);
        MPart table = part(window, TABLE);
        MPart gallery = part(window, GALLERY);
        activate(table);
        publish(table, selection(TABLE, 1));
        SelectionContext inTheBackground = selection(GALLERY, 2);
        publish(gallery, inTheBackground);

        broker.send(UiEventTopics.CASE_CLOSED, List.of("case"));
        assertNull(sharedSelection(), "the case closed");
        activate(gallery);
        assertNull(sharedSelection(), "a selection of the closed case");
        assertSame(inTheBackground, window.getContext().get(IServiceConstants.ACTIVE_SELECTION),
                "e4 did hand the selection of the closed case over");

        SelectionContext ofTheNextCase = selection(GALLERY, 2);
        publish(gallery, ofTheNextCase);
        assertSame(ofTheNextCase, sharedSelection());
    }

    @Test
    void whatIsNoSelectionOfItemsStaysOutOfTheSharedSelection() {
        addon.init(applicationContext, application, broker);
        MWindow window = newWindow(TABLE);
        open(window);
        MPart table = part(window, TABLE);
        activate(table);
        SelectionContext first = selection(TABLE, 1);
        publish(table, first);

        publish(table, "a selection of another kind");
        publish(table, null);
        assertSame(first, sharedSelection());
        assertEquals(1, shared.size(), shared.toString());
    }

    @Test
    void nothingIsMirroredOnceTheAddonIsGone() {
        addon.init(applicationContext, application, broker);
        MWindow window = newWindow(TABLE);
        open(window);
        MPart table = part(window, TABLE);
        activate(table);
        SelectionContext first = selection(TABLE, 1);
        publish(table, first);

        addon.dispose();
        assertTrue(broker.handlersOf(UiEventTopics.CASE_CLOSED).isEmpty());
        publish(table, selection(TABLE, 2));
        MWindow later = newWindow(GALLERY);
        open(later);
        activate(part(later, GALLERY));
        publish(part(later, GALLERY), selection(GALLERY, 3));
        assertSame(first, sharedSelection());
    }

    // ------------------------------------------------------------------

    private Object sharedSelection() {
        return applicationContext.get(UiEventTopics.SELECTION_KEY);
    }

    private static SelectionContext selection(String origin, int item) {
        ItemId id = new ItemId(0, item);
        return new SelectionContext(id, List.of(id), origin);
    }

    /** What a part does with the service it was injected with. */
    private static void publish(MPart part, Object selection) {
        part.getContext().get(ESelectionService.class).setSelection(selection);
    }

    private static void activate(MPart part) {
        part.getContext().activateBranch();
        assertSame(part, part.getContext().get(IServiceConstants.ACTIVE_PART));
    }

    private static MPart newPart(String id) {
        MPart part = MBasicFactory.INSTANCE.createPart();
        part.setElementId(id);
        return part;
    }

    private static MPart part(MWindow window, String id) {
        MPart part = (MPart) window.getChildren().stream().filter(child -> id.equals(child.getElementId())).findFirst()
                .orElse(null);
        assertNotNull(part, id);
        return part;
    }

    /** A window of the application without a context yet; its aggregator comes with its context, as in {@code E4Application}. */
    private MWindow newWindow(String... parts) {
        MWindow window = MBasicFactory.INSTANCE.createWindow();
        window.setElementId("test.window." + application.getChildren().size());
        for (String part : parts) {
            window.getChildren().add(newPart(part));
        }
        ((Notifier) window).eAdapters().add(new AdapterImpl() {
            @Override
            public void notifyChanged(Notification notification) {
                if (notification.getFeatureID(MWindow.class) == BasicPackageImpl.WINDOW__CONTEXT
                        && notification.getNewValue() instanceof IEclipseContext windowContext) {
                    windowContext.set(SelectionAggregator.class,
                            ContextInjectionFactory.make(SelectionAggregator.class, windowContext));
                }
            }
        });
        application.getChildren().add(window);
        return window;
    }

    /** Gives {@code window} its context, as its renderer does, then the parts theirs. */
    private void open(MWindow window) {
        IEclipseContext windowContext = applicationContext.createChild(window.getElementId());
        windowContext.set(MWindow.class, window);
        windowContext.set(EPartService.class, partsOf(window));
        window.setContext(windowContext);
        createPartContexts(window);
    }

    private static void createPartContexts(MWindow window) {
        for (Object child : window.getChildren()) {
            MPart part = (MPart) child;
            IEclipseContext partContext = window.getContext().createChild(part.getElementId());
            partContext.set(MPart.class, part);
            part.setContext(partContext);
        }
    }

    /** Takes the contexts of {@code window} away, as the rendering engine does when the window goes. */
    private static void close(MWindow window) {
        IEclipseContext windowContext = window.getContext();
        window.getChildren().forEach(child -> ((MPart) child).setContext(null));
        window.setContext(null);
        windowContext.dispose();
    }

    /** The part service of a window: the two lookups the selection service and the addon use. */
    private static EPartService partsOf(MWindow window) {
        return (EPartService) Proxy.newProxyInstance(UiEventsAddonTest.class.getClassLoader(),
                new Class<?>[] { EPartService.class }, (proxy, method, args) -> {
                    Collection<MPart> parts = window.getChildren().stream().map(MPart.class::cast).toList();
                    return switch (method.getName()) {
                        case "getParts" -> parts;
                        case "findPart" -> parts.stream().filter(part -> part.getElementId().equals(args[0]))
                                .findFirst().orElse(null);
                        case "toString" -> "parts of " + window.getElementId();
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.toString());
                    };
                });
    }

    /** A broker that delivers each event at once, on the calling thread. */
    private static final class DirectBroker implements IEventBroker {

        private final Map<EventHandler, String> handlers = new LinkedHashMap<>();

        List<EventHandler> handlersOf(String topic) {
            return handlers.entrySet().stream().filter(entry -> matches(entry.getValue(), topic))
                    .map(Map.Entry::getKey).toList();
        }

        private static boolean matches(String subscribed, String topic) {
            return subscribed.endsWith("/*") ? topic.startsWith(subscribed.substring(0, subscribed.length() - 1))
                    : subscribed.equals(topic);
        }

        @Override
        public boolean send(String topic, Object data) {
            Map<String, Object> properties = new LinkedHashMap<>();
            if (data instanceof Map<?, ?> map) {
                map.forEach((key, value) -> properties.put((String) key, value));
            } else if (data != null) {
                properties.put(DATA, data);
            }
            Event event = new Event(topic, properties);
            List<EventHandler> receivers = handlersOf(topic);
            receivers.forEach(handler -> handler.handleEvent(event));
            return !receivers.isEmpty();
        }

        @Override
        public boolean post(String topic, Object data) {
            return send(topic, data);
        }

        @Override
        public boolean subscribe(String topic, EventHandler eventHandler) {
            assertFalse(handlers.containsKey(eventHandler), "one subscription per handler in these tests");
            handlers.put(eventHandler, topic);
            return true;
        }

        @Override
        public boolean subscribe(String topic, String filter, EventHandler eventHandler, boolean headless) {
            return subscribe(topic, eventHandler);
        }

        @Override
        public boolean unsubscribe(EventHandler eventHandler) {
            return handlers.remove(eventHandler) != null;
        }
    }

    /** The logger of e4, which gets what a selection listener throws. */
    private static final class FailureLogger extends Logger {

        private final List<Throwable> failures;

        FailureLogger(List<Throwable> failures) {
            this.failures = failures;
        }

        @Override
        public boolean isErrorEnabled() {
            return true;
        }

        @Override
        public void error(Throwable t, String message) {
            failures.add(t == null ? new AssertionError(message) : t);
        }

        @Override
        public boolean isWarnEnabled() {
            return false;
        }

        @Override
        public void warn(Throwable t, String message) {
            // not of interest here
        }

        @Override
        public boolean isInfoEnabled() {
            return false;
        }

        @Override
        public void info(Throwable t, String message) {
            // not of interest here
        }

        @Override
        public boolean isTraceEnabled() {
            return false;
        }

        @Override
        public void trace(Throwable t, String message) {
            // not of interest here
        }

        @Override
        public boolean isDebugEnabled() {
            return false;
        }

        @Override
        public void debug(Throwable t) {
            // not of interest here
        }

        @Override
        public void debug(Throwable t, String message) {
            // not of interest here
        }
    }
}
