package iped.rcp.core.events;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import org.eclipse.e4.core.services.events.IEventBroker;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;

/**
 * The event subscriptions of one UI object of the RCP (a part, the status
 * line, the viewer coordinator), made through the e4 {@link IEventBroker}
 * (task T195): the object subscribes its topics in its {@code @PostConstruct},
 * right before it reads the state of the moment, and {@link #close() closes}
 * the subscriptions in its {@code @PreDestroy}.
 *
 * <p>
 * Never {@code @UIEventTopic} (nor {@code @EventTopic}) for the topics of the
 * RCP: the e4 of the 4.32 platform resolves that annotation through a supplier
 * ({@code EventObjectSupplier}) that keeps the event being delivered in one map
 * shared by every subscriber of the application. The thread that delivers an
 * event puts it there and takes it out again (under a lock) around the
 * delivery to each {@code @UIEventTopic} subscriber, while the injector that
 * creates an object with a {@code @UIEventTopic} method reads the map without
 * the lock ({@code containsKey}, then {@code get}). The topics of the RCP are
 * posted asynchronously ({@link UiEventPublisher}), so they are delivered off
 * the UI thread, and an object created while one of its topics was being
 * delivered to another subscriber could fail to be created (a
 * {@code NullPointerException} at {@code EventObjectSupplier.java:168}): once
 * the status line stayed off the window for the whole session, subscribed to
 * its topics without its injected fields. A subscription of the broker does
 * not go through that map. Kept elsewhere only for a topic that is always sent
 * synchronously on the UI thread (the theme change of the viewer coordinator).
 *
 * <p>
 * Threads: subscribe and close on the UI thread (the broker keeps its
 * registrations in a map without synchronization). The handlers run on the UI
 * thread: the broker hands each event over with
 * {@code UISynchronize.syncExec}, as the supplier did for
 * {@code @UIEventTopic}. A handler never runs after {@link #close()}: an event
 * already handed over to the UI thread when the object was disposed is
 * dropped. An event posted before the subscription is not delivered, so the
 * object reads the current state once it subscribed (a handler that also
 * delivers that state runs twice at worst, which the handlers allow).
 */
public final class UiEventSubscriptions {

    private final IEventBroker broker;
    private final List<EventHandler> handlers = new ArrayList<>();
    private volatile boolean closed;

    /**
     * Subscriptions through {@code broker}, the one injected in the object
     * (its context's broker, which also drops what is left when that context
     * is disposed).
     */
    public UiEventSubscriptions(IEventBroker broker) {
        this.broker = Objects.requireNonNull(broker, "broker");
    }

    /**
     * Subscribes {@code handler} to {@code topic}, with the payload of each
     * event ({@link IEventBroker#DATA}): {@code null} when the event carries
     * none or a payload that is not a {@code type}.
     *
     * @return these subscriptions, to chain the next one
     * @throws IllegalStateException when the subscriptions were closed
     */
    public <T> UiEventSubscriptions on(String topic, Class<T> type, Consumer<? super T> handler) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(handler, "handler");
        return onEvent(topic, event -> {
            Object data = event.getProperty(IEventBroker.DATA);
            handler.accept(type.isInstance(data) ? type.cast(data) : null);
        });
    }

    /**
     * Subscribes {@code handler} to {@code topic}, with the whole event (the
     * properties of a topic posted without {@link IEventBroker#DATA}).
     *
     * @return these subscriptions, to chain the next one
     * @throws IllegalStateException when the subscriptions were closed
     */
    public UiEventSubscriptions onEvent(String topic, Consumer<Event> handler) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(handler, "handler");
        if (closed) {
            throw new IllegalStateException("Subscription to " + topic + " after a close");
        }
        EventHandler eventHandler = event -> {
            if (!closed) {
                handler.accept(event);
            }
        };
        broker.subscribe(topic, eventHandler);
        handlers.add(eventHandler);
        return this;
    }

    /** Number of topics subscribed and not closed yet. */
    public int size() {
        return handlers.size();
    }

    /** Whether {@link #close()} ran. */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Unsubscribes every handler; a delivery already on its way to the UI
     * thread is dropped. Idempotent.
     */
    public void close() {
        closed = true;
        for (EventHandler handler : handlers) {
            broker.unsubscribe(handler);
        }
        handlers.clear();
    }
}
