package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.eclipse.e4.core.di.extensions.EventTopic;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ScannedClass;

/**
 * Guard of task T195: no production class of the RCP takes an event topic
 * through the e4 injector ({@code @UIEventTopic}, {@code @EventTopic}), but
 * the classes of {@link #ALLOWED}, each with the topics it may take that way
 * and why. The supplier of those annotations keeps the event being delivered
 * in a map shared by every subscriber, written by the delivering thread and
 * read without a lock by the injector that creates an object with such a
 * method; the topics of the RCP are posted asynchronously, so an object
 * created while one of its topics was delivered to another subscriber could
 * fail to be created (the status line once stayed off the window). The UI
 * objects subscribe through {@code iped.rcp.core.events.UiEventSubscriptions}
 * instead. A topic only ever sent synchronously on the UI thread cannot race
 * with a creation on that thread and may stay on the annotation.
 *
 * <p>
 * It reads the same classes as the toolkit guard (the modules of
 * {@link RcpToolkitFreeBytecodeTest#SCANNED_MODULES}): a class that names
 * either annotation type in a descriptor (the annotations of its methods,
 * parameters and fields) uses it. The list only shrinks: an allowed class that
 * no longer uses the annotation fails the guard, and the topics of an allowed
 * class are checked by reflection.
 *
 * <p>
 * The drop-in sample ({@value #SAMPLE_MODULE}) must be among the classes read
 * (task T231): it is the living example of the extension contract
 * ({@code contracts/ui-extension-api.contract.md}), which tells the parts of
 * third parties to subscribe to the public topics {@code iped/rcp/*} through
 * the injected {@code IEventBroker} ({@code subscribe} in
 * {@code @PostConstruct}, {@code unsubscribe} in {@code @PreDestroy}), never
 * through the annotations; the sample cannot use the internal
 * {@code UiEventSubscriptions}.
 */
class UiEventTopicGuardTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(UiEventTopicGuardTest.class);

    /** The drop-in sample, the example of the extension contract (artifact id). */
    static final String SAMPLE_MODULE = "iped.rcp.sample.view";

    /** The annotation types of the e4 event supplier, as internal names. */
    static final Set<String> EVENT_ANNOTATIONS = Set.of("org/eclipse/e4/ui/di/UIEventTopic",
            "org/eclipse/e4/core/di/extensions/EventTopic");

    /**
     * The theme topic of the viewer coordinator
     * ({@code ViewerLoadCoordinator.THEME_CHANGED_TOPIC}, the
     * {@code IThemeEngine.Events.THEME_CHANGED} of the platform).
     */
    static final String THEME_CHANGED_TOPIC = "org/eclipse/e4/ui/css/swt/theme/ThemeManager/themeChanged";

    /** A class allowed on the annotations: the topics it may name and why. */
    record Allowed(Set<String> topics, String reason) {
    }

    /** The classes that keep the annotations (top-level, internal names). */
    static final Map<String, Allowed> ALLOWED = Map.of("iped/rcp/viewers/pipeline/ViewerLoadCoordinator",
            new Allowed(Set.of(THEME_CHANGED_TOPIC), "the theme engine sends its theme topic synchronously on"
                    + " the UI thread (ThemeEngine.setTheme), so the delivery never runs beside a creation"));

    @Test
    void onlyTheAllowedClassesTakeATopicThroughTheInjector() throws IOException {
        List<ScannedClass> classes = RcpToolkitFreeBytecodeTest.rcpClasses();
        long sampleClasses = classes.stream().filter(scanned -> SAMPLE_MODULE.equals(scanned.module())).count();
        assertTrue(sampleClasses > 0, () -> "the classes of the drop-in sample " + SAMPLE_MODULE + " must be read"
                + " (task T231): it is the example of the extension contract, whose parts subscribe through the"
                + " IEventBroker");
        Map<String, Set<String>> users = new TreeMap<>();
        for (ScannedClass scanned : classes) {
            Set<String> used = new TreeSet<>(scanned.refs().descriptorTypes());
            used.retainAll(EVENT_ANNOTATIONS);
            if (!used.isEmpty()) {
                users.computeIfAbsent(topLevel(scanned.refs().name()), name -> new TreeSet<>()).addAll(used);
            }
        }
        LOGGER.info("Event topic guard: {} classes read ({} of the drop-in sample), the injector's event"
                + " annotations in {}", classes.size(), sampleClasses, users);
        Set<String> denied = new TreeSet<>(users.keySet());
        denied.removeAll(ALLOWED.keySet());
        assertTrue(denied.isEmpty(), () -> "these classes take an event topic through @UIEventTopic or"
                + " @EventTopic, which races with the creation of objects while a topic posted off the UI thread"
                + " is delivered (task T195); subscribe through UiEventSubscriptions in @PostConstruct and close"
                + " it in @PreDestroy (the drop-in sample, as a part of a third party: IEventBroker.subscribe in"
                + " @PostConstruct and unsubscribe in @PreDestroy, task T231): " + denied);
        Set<String> stale = new TreeSet<>(ALLOWED.keySet());
        stale.removeAll(users.keySet());
        assertTrue(stale.isEmpty(), () -> "these allowed classes no longer use the annotations: drop them from"
                + " ALLOWED (the list only shrinks): " + stale);
    }

    @Test
    void theAllowedClassesTakeOnlyTheirListedTopics() throws ClassNotFoundException {
        for (Map.Entry<String, Allowed> entry : ALLOWED.entrySet()) {
            Set<String> topics = new TreeSet<>();
            Class<?> type = Class.forName(entry.getKey().replace('/', '.'), false,
                    UiEventTopicGuardTest.class.getClassLoader());
            collectTopics(type, topics);
            assertTrue(!topics.isEmpty(), () -> entry.getKey() + " no longer names a topic on the annotations");
            assertEquals(entry.getValue().topics(), topics, () -> entry.getKey()
                    + " may take only its listed topics through the injector (" + entry.getValue().reason() + ")");
        }
    }

    /** The topics named on the annotations of the class and its nested classes. */
    private static void collectTopics(Class<?> type, Set<String> topics) {
        for (Method method : type.getDeclaredMethods()) {
            for (Annotation annotation : method.getAnnotations()) {
                addTopic(annotation, topics);
            }
            for (Annotation[] parameter : method.getParameterAnnotations()) {
                for (Annotation annotation : parameter) {
                    addTopic(annotation, topics);
                }
            }
        }
        for (Field field : type.getDeclaredFields()) {
            for (Annotation annotation : field.getAnnotations()) {
                addTopic(annotation, topics);
            }
        }
        for (Class<?> nested : type.getDeclaredClasses()) {
            collectTopics(nested, topics);
        }
    }

    private static void addTopic(Annotation annotation, Set<String> topics) {
        if (annotation instanceof UIEventTopic topic) {
            topics.add(topic.value());
        } else if (annotation instanceof EventTopic topic) {
            topics.add(topic.value());
        }
    }

    private static String topLevel(String className) {
        int nested = className.indexOf('$');
        return nested < 0 ? className : className.substring(0, nested);
    }
}
