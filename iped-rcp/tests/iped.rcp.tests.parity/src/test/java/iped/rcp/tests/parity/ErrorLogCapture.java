package iped.rcp.tests.parity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * The ERROR events logged while it is open, from any logger (task T156):
 * SLF4J logs through log4j 2 in this JVM, and the appender is added to the
 * root logger, which every logger of the RCP and of the engine reaches. The
 * near-live reload legs check with it that no part logs an error, as the
 * failure they guard against was only logged ("Near-live result refresh
 * failed", "Filtered search failed").
 */
final class ErrorLogCapture implements AutoCloseable {

    private final List<String> errors = Collections.synchronizedList(new ArrayList<>());
    private final LoggerContext context;
    private final AbstractAppender appender;

    ErrorLogCapture() {
        context = (LoggerContext) LogManager.getContext(false);
        appender = new AbstractAppender("ErrorLogCapture-" + System.nanoTime(), null, null, true,
                Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                if (event.getLevel().isMoreSpecificThan(Level.ERROR)) {
                    Throwable thrown = event.getThrown();
                    errors.add(event.getLoggerName() + ": " + event.getMessage().getFormattedMessage()
                            + (thrown != null ? " (" + thrown + ")" : ""));
                }
            }
        };
        appender.start();
        context.getConfiguration().getRootLogger().addAppender(appender, Level.ERROR, null);
        context.updateLoggers();
    }

    /** The ERROR events logged so far, as {@code logger: message (exception)}. */
    List<String> errors() {
        synchronized (errors) {
            return List.copyOf(errors);
        }
    }

    @Override
    public void close() {
        context.getConfiguration().getRootLogger().removeAppender(appender.getName());
        context.updateLoggers();
        appender.stop();
    }
}
