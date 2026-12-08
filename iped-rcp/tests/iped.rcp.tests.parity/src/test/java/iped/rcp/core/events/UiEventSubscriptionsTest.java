package iped.rcp.core.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.e4.core.services.events.IEventBroker;
import org.junit.jupiter.api.Test;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;

import iped.rcp.api.UiEventTopics;

/**
 * {@link UiEventSubscriptions} (task T195): the UI objects of the RCP take
 * their topics through the e4 event broker, in the subscription the broker
 * delivers on the UI thread, and none of their handlers runs once the object
 * dropped them, also for an event the broker had already handed over. The
 * broker here is a stand-in that records what the helper asks of it; the
 * SWTBot {@code StatusLineRaceTest} covers the real broker and the race of
 * the e4 supplier.
 */
class UiEventSubscriptionsTest {

    @Test
    void eachTopicIsSubscribedForTheUiThreadAndGetsItsPayload() {
        RecordingBroker broker = new RecordingBroker();
        List<Long> generations = new ArrayList<>();
        List<Object> closings = new ArrayList<>();
        UiEventSubscriptions subscriptions = new UiEventSubscriptions(broker)
                .on(UiEventTopics.RESULTS_CHANGED, Long.class, generations::add)
                .on(UiEventTopics.CASE_CLOSED, Object.class, closings::add);

        assertEquals(List.of(UiEventTopics.RESULTS_CHANGED, UiEventTopics.CASE_CLOSED),
                new ArrayList<>(broker.handlers.keySet()));
        assertEquals(0, broker.headlessSubscriptions, "the handlers must run on the UI thread");
        assertEquals(2, subscriptions.size());

        broker.deliver(UiEventTopics.RESULTS_CHANGED, 7L);
        broker.deliver(UiEventTopics.CASE_CLOSED, List.of("case"));
        assertEquals(List.of(7L), generations);
        assertEquals(List.of(List.of("case")), closings);
    }

    @Test
    void aMissingPayloadOrOneOfAnotherTypeGivesNull() {
        RecordingBroker broker = new RecordingBroker();
        List<Boolean> openings = new ArrayList<>();
        new UiEventSubscriptions(broker).on(StatusLineTopics.EVIDENCE_OPENING, Boolean.class, openings::add);

        broker.deliver(StatusLineTopics.EVIDENCE_OPENING, null);
        broker.deliver(StatusLineTopics.EVIDENCE_OPENING, "not a boolean");
        broker.deliver(StatusLineTopics.EVIDENCE_OPENING, Boolean.TRUE);
        assertEquals(Arrays.asList(null, null, Boolean.TRUE), openings);
    }

    @Test
    void theWholeEventReachesAnEventHandler() {
        RecordingBroker broker = new RecordingBroker();
        List<Event> events = new ArrayList<>();
        new UiEventSubscriptions(broker).onEvent("org/eclipse/e4/test/TOPIC", events::add);

        Event event = broker.deliver("org/eclipse/e4/test/TOPIC", "data");
        assertEquals(1, events.size());
        assertSame(event, events.get(0));
    }

    @Test
    void closeDropsEveryHandlerAndALateDeliveryReachesNone() {
        RecordingBroker broker = new RecordingBroker();
        List<Long> generations = new ArrayList<>();
        UiEventSubscriptions subscriptions = new UiEventSubscriptions(broker)
                .on(UiEventTopics.RESULTS_CHANGED, Long.class, generations::add)
                .on(UiEventTopics.CASE_RELOADED, Object.class, payload -> generations.add(-1L));
        // the broker took the handlers before the close: an event on its way
        // to the UI thread when the object goes
        List<EventHandler> handedOver = new ArrayList<>(broker.handlers.values());

        subscriptions.close();
        assertTrue(subscriptions.isClosed());
        assertEquals(0, subscriptions.size());
        assertTrue(broker.handlers.isEmpty(), "every handler must be unsubscribed: " + broker.handlers.keySet());
        assertEquals(handedOver, broker.unsubscribed, "each handler once, in the subscription order");

        for (EventHandler handler : handedOver) {
            handler.handleEvent(event(UiEventTopics.RESULTS_CHANGED, 9L));
        }
        assertTrue(generations.isEmpty(), "no handler may run after the close: " + generations);
    }

    @Test
    void closeIsIdempotentAndNoSubscriptionFollowsIt() {
        RecordingBroker broker = new RecordingBroker();
        UiEventSubscriptions subscriptions = new UiEventSubscriptions(broker).on(UiEventTopics.CASE_OPENED,
                Object.class, payload -> {
                });
        subscriptions.close();
        subscriptions.close();
        assertEquals(1, broker.unsubscribed.size(), "a second close unsubscribes nothing more");

        assertThrows(IllegalStateException.class,
                () -> subscriptions.on(UiEventTopics.CASE_CLOSED, Object.class, payload -> {
                }));
        assertFalse(broker.handlers.containsKey(UiEventTopics.CASE_CLOSED));
    }

    @Test
    void aBrokerIsRequired() {
        assertThrows(NullPointerException.class, () -> new UiEventSubscriptions(null));
    }

    private static Event event(String topic, Object data) {
        Map<String, Object> properties = new LinkedHashMap<>();
        if (data != null) {
            properties.put(IEventBroker.DATA, data);
        }
        return new Event(topic, properties);
    }

    /**
     * Broker stand-in: one handler per topic, the subscription kind
     * (UI-thread or headless) and the unsubscriptions recorded.
     */
    private static final class RecordingBroker implements IEventBroker {

        final Map<String, EventHandler> handlers = new LinkedHashMap<>();
        final List<EventHandler> unsubscribed = new ArrayList<>();
        int headlessSubscriptions;

        Event deliver(String topic, Object data) {
            Event event = event(topic, data);
            EventHandler handler = handlers.get(topic);
            if (handler != null) {
                handler.handleEvent(event);
            }
            return event;
        }

        @Override
        public boolean send(String topic, Object data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean post(String topic, Object data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean subscribe(String topic, EventHandler eventHandler) {
            assertNull(handlers.put(topic, eventHandler), "one subscription per topic in these tests");
            return true;
        }

        @Override
        public boolean subscribe(String topic, String filter, EventHandler eventHandler, boolean headless) {
            if (headless) {
                headlessSubscriptions++;
            }
            return subscribe(topic, eventHandler);
        }

        @Override
        public boolean unsubscribe(EventHandler eventHandler) {
            unsubscribed.add(eventHandler);
            return handlers.values().removeIf(handler -> handler == eventHandler);
        }
    }
}
