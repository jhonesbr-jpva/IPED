package iped.rcp.tests.swtbot;

import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.LoggerFactory;

/**
 * The lines one class of the product logs at WARN and above while a test runs
 * (task T225: the log of the UI without the {@code Error rendering field}
 * WARN of the results table), or every class of a package
 * ({@link #startPackage}, task T257: the log of the RCP without ERROR).
 *
 * <p>
 * The RCP logs through SLF4J into the log4j 2 core that {@code iped.rcp.libs}
 * embeds and does not export, so this class reaches log4j by reflection,
 * through the class loader of the SLF4J logger the binding hands out. Without
 * {@code -Dui.log4j} the default configuration of log4j keeps only ERROR, and
 * with it the configuration of the run may keep any level: in every logger
 * context of log4j (one per class loader that logs, a bundle each) the logger
 * of the class gets an appender that writes into memory, at WARN or at the
 * more verbose level the configuration already gives it, with its other
 * appenders kept (additive), so the log of the run still gets the lines. Every
 * change is undone by {@link #close()}.
 */
final class UiLogCapture implements AutoCloseable {

    private static final String PATTERN = "%level %logger - %msg%n%ex{3}"; //$NON-NLS-1$

    /** The first line of a record of {@link #PATTERN}: the level, the logger and the message. */
    private static final Pattern RECORD = Pattern.compile("(TRACE|DEBUG|INFO|WARN|ERROR|FATAL) (\\S+) - (.*)"); //$NON-NLS-1$

    private final StringWriter text = new StringWriter();
    private final List<Runnable> undo = new ArrayList<>();
    private final Log4j log4j;
    private final Object appender;
    private final Object least;
    private final int contexts;

    /**
     * @param loggerName the logger whose lines are captured: a class, or a
     *                   package whose loggers are all captured
     * @param anchor     a class whose class loaders reach log4j (the one of
     *                   its SLF4J logger) and its logger context
     */
    private UiLogCapture(String loggerName, Class<?> anchor, String levelName) throws ReflectiveOperationException {
        log4j = new Log4j(LoggerFactory.getLogger(anchor).getClass().getClassLoader());
        least = log4j.levelNamed(levelName);
        appender = log4j.newAppender("iped-rcp-test-capture-" + System.identityHashCode(this), text); //$NON-NLS-1$
        int attached = 0;
        try {
            for (Object context : log4j.contexts(anchor)) {
                attach(context, loggerName);
                attached++;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            try {
                close();
            } catch (RuntimeException undoFailure) {
                e.addSuppressed(undoFailure);
            }
            throw e;
        }
        contexts = attached;
    }

    /**
     * Starts capturing the lines {@code loggerClass} logs at WARN and above.
     *
     * @throws AssertionError when the SLF4J binding of the RCP is not the log4j
     *             2 core the capture expects
     */
    static UiLogCapture start(Class<?> loggerClass) {
        return start(loggerClass, "WARN"); //$NON-NLS-1$
    }

    /**
     * Starts capturing the lines {@code loggerClass} logs at {@code levelName}
     * ({@code DEBUG}, {@code INFO}...) and above (task T128: the DEBUG lines of
     * the requests of the local delivery and of the navigation veto); the
     * logger is set to that level while the capture runs.
     */
    static UiLogCapture start(Class<?> loggerClass, String levelName) {
        return start(loggerClass.getName(), loggerClass, levelName);
    }

    /**
     * Starts capturing the lines every logger of the package
     * {@code packageName} ({@code iped.rcp}: the log of the RCP) logs at WARN
     * and above, in every logger context of log4j (task T257: no ERROR of the
     * UI while the listings of a query that does not parse list nothing).
     * Read the lines by level: a {@code -Dui.log4j} that gives the package a
     * more verbose level keeps it.
     */
    static UiLogCapture startPackage(String packageName) {
        return start(packageName, UiLogCapture.class, "WARN"); //$NON-NLS-1$
    }

    private static UiLogCapture start(String loggerName, Class<?> anchor, String levelName) {
        UiLogCapture capture;
        try {
            capture = new UiLogCapture(loggerName, anchor, levelName);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new AssertionError("could not capture the log of " + loggerName
                    + " through the log4j 2 core of iped.rcp.libs: " + e, e);
        }
        if (capture.contexts == 0) {
            capture.close();
            throw new AssertionError("log4j has no logger context for " + loggerName);
        }
        return capture;
    }

    /**
     * Raises the level of {@code loggerName} (a package of a library) to
     * {@code levelName} in every logger context of log4j until the handle is
     * closed (task T136: the WARN lines PDFBox writes for the fonts of the PDFs
     * of the case copy while the oracle of the PDF viewer reads their text,
     * about a thousand per run). Best effort: when log4j cannot be reached the
     * handle does nothing.
     */
    static AutoCloseable quiet(String loggerName, String levelName) {
        List<Runnable> steps = new ArrayList<>();
        try {
            Log4j log4j = new Log4j(LoggerFactory.getLogger(UiLogCapture.class).getClass().getClassLoader());
            Object level = log4j.levelNamed(levelName);
            for (Object context : log4j.contexts(UiLogCapture.class)) {
                Object configuration = log4j.configuration(context);
                Object found = log4j.loggerConfig(configuration, loggerName);
                if (loggerName.equals(log4j.name(found))) {
                    Object before = log4j.level(found);
                    log4j.setLevel(found, level);
                    steps.add(unchecked(() -> {
                        log4j.setLevel(found, before);
                        log4j.updateLoggers(context);
                    }));
                } else {
                    // additive and without appenders: what passes the level goes to the parents
                    log4j.addLogger(configuration, loggerName, log4j.newLoggerConfig(loggerName, level));
                    steps.add(unchecked(() -> {
                        log4j.removeLogger(configuration, loggerName);
                        log4j.updateLoggers(context);
                    }));
                }
                log4j.updateLoggers(context);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            LoggerFactory.getLogger(UiLogCapture.class).info("Could not quiet {}: {}", loggerName, e.toString()); //$NON-NLS-1$
        }
        return () -> {
            Collections.reverse(steps);
            for (Runnable step : steps) {
                step.run();
            }
        };
    }

    /** The lines captured so far. */
    String text() {
        return text.toString();
    }

    /**
     * The records captured so far at {@code level} ({@code ERROR},
     * {@code WARN}...), each its text: the line {@code LEVEL logger - message}
     * and the lines after it up to the next record — the rest of a message of
     * several lines, and the frames of a throwable, which the pattern of the
     * capture prints as lines starting with a tab and {@code at } (task T257).
     */
    List<String> recordsAt(String level) {
        List<String> found = new ArrayList<>();
        StringBuilder current = null;
        String currentLevel = null;
        for (String line : text().split("\\R")) { //$NON-NLS-1$
            Matcher record = RECORD.matcher(line);
            if (record.matches()) {
                if (current != null && level.equals(currentLevel)) {
                    found.add(current.toString());
                }
                current = new StringBuilder(line);
                currentLevel = record.group(1);
            } else if (current != null) {
                current.append('\n').append(line);
            }
        }
        if (current != null && level.equals(currentLevel)) {
            found.add(current.toString());
        }
        return found;
    }

    /** The logger contexts the capture listens to. */
    int contexts() {
        return contexts;
    }

    /** Takes the appender out of every logger context and puts the levels back. */
    @Override
    public void close() {
        List<Runnable> steps = new ArrayList<>(undo);
        undo.clear();
        Collections.reverse(steps);
        RuntimeException failure = null;
        for (Runnable step : steps) {
            try {
                step.run();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        try {
            log4j.stop(appender);
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (failure == null) {
                failure = new IllegalStateException("could not stop the capture appender", e);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Adds the appender to the logger configuration of {@code loggerName} in
     * {@code context}: to its own configuration, if it has one (the level
     * lowered to WARN if it is less verbose), else to a new configuration of
     * that name under the nearest one, at WARN or at its more verbose level.
     */
    private void attach(Object context, String loggerName) throws ReflectiveOperationException {
        Object configuration = log4j.configuration(context);
        Object found = log4j.loggerConfig(configuration, loggerName);
        Object foundLevel = log4j.level(found);
        Object level = log4j.moreVerboseOf(foundLevel, least);
        String appenderName = log4j.name(appender);
        if (loggerName.equals(log4j.name(found))) {
            log4j.addAppender(found, appender);
            if (level != foundLevel) {
                log4j.setLevel(found, level);
            }
            undo.add(unchecked(() -> {
                log4j.removeAppender(found, appenderName);
                log4j.setLevel(found, foundLevel);
                log4j.updateLoggers(context);
            }));
        } else {
            Object created = log4j.newLoggerConfig(loggerName, level);
            log4j.addAppender(created, appender);
            log4j.addLogger(configuration, loggerName, created);
            undo.add(unchecked(() -> {
                log4j.removeLogger(configuration, loggerName);
                log4j.updateLoggers(context);
            }));
        }
        log4j.updateLoggers(context);
    }

    private interface Step {
        void run() throws ReflectiveOperationException;
    }

    private static Runnable unchecked(Step step) {
        return () -> {
            try {
                step.run();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("could not undo a change of the log capture", e);
            }
        };
    }

    /** The members of log4j 2 the capture calls, loaded by the class loader of its SLF4J binding. */
    private static final class Log4j {

        private final Class<?> levelType;
        private final Class<?> coreContextType;
        private final Class<?> configurationType;
        private final Class<?> loggerConfigType;
        private final Class<?> appenderType;
        private final Class<?> filterType;
        private final Method intLevel;
        private final Object warn;
        private final ClassLoader loader;

        Log4j(ClassLoader loader) throws ReflectiveOperationException {
            this.loader = loader;
            levelType = load("org.apache.logging.log4j.Level"); //$NON-NLS-1$
            coreContextType = load("org.apache.logging.log4j.core.LoggerContext"); //$NON-NLS-1$
            configurationType = load("org.apache.logging.log4j.core.config.Configuration"); //$NON-NLS-1$
            loggerConfigType = load("org.apache.logging.log4j.core.config.LoggerConfig"); //$NON-NLS-1$
            appenderType = load("org.apache.logging.log4j.core.Appender"); //$NON-NLS-1$
            filterType = load("org.apache.logging.log4j.core.Filter"); //$NON-NLS-1$
            intLevel = levelType.getMethod("intLevel"); //$NON-NLS-1$
            warn = levelType.getField("WARN").get(null); //$NON-NLS-1$
        }

        /** The level of log4j of that name ({@code WARN}, {@code DEBUG}...). */
        Object levelNamed(String name) throws ReflectiveOperationException {
            return levelType.getField(name).get(null);
        }

        private Class<?> load(String name) throws ClassNotFoundException {
            return Class.forName(name, true, loader);
        }

        /**
         * The logger contexts of log4j: every one its context selector keeps,
         * and the one of the class loader of {@code loggerClass} (the context
         * the SLF4J binding gives the loggers of that class).
         */
        List<Object> contexts(Class<?> loggerClass) throws ReflectiveOperationException {
            Set<Object> found = Collections.newSetFromMap(new IdentityHashMap<>());
            List<Object> ordered = new ArrayList<>();
            Class<?> logManager = load("org.apache.logging.log4j.LogManager"); //$NON-NLS-1$
            Object own = logManager.getMethod("getContext", ClassLoader.class, boolean.class).invoke(null, //$NON-NLS-1$
                    loggerClass.getClassLoader(), false);
            if (coreContextType.isInstance(own) && found.add(own)) {
                ordered.add(own);
            }
            Object factory = logManager.getMethod("getFactory").invoke(null); //$NON-NLS-1$
            Class<?> contextFactory = load("org.apache.logging.log4j.core.impl.Log4jContextFactory"); //$NON-NLS-1$
            if (contextFactory.isInstance(factory)) {
                Object selector = contextFactory.getMethod("getSelector").invoke(factory); //$NON-NLS-1$
                Class<?> selectorType = load("org.apache.logging.log4j.core.selector.ContextSelector"); //$NON-NLS-1$
                for (Object context : (List<?>) selectorType.getMethod("getLoggerContexts").invoke(selector)) { //$NON-NLS-1$
                    if (coreContextType.isInstance(context) && found.add(context)) {
                        ordered.add(context);
                    }
                }
            }
            return ordered;
        }

        Object newAppender(String name, Writer target) throws ReflectiveOperationException {
            Class<?> layoutType = load("org.apache.logging.log4j.core.layout.PatternLayout"); //$NON-NLS-1$
            Object builder = layoutType.getMethod("newBuilder").invoke(null); //$NON-NLS-1$
            builder.getClass().getMethod("withPattern", String.class).invoke(builder, PATTERN); //$NON-NLS-1$
            Object layout = builder.getClass().getMethod("build").invoke(builder); //$NON-NLS-1$
            Class<?> writerAppender = load("org.apache.logging.log4j.core.appender.WriterAppender"); //$NON-NLS-1$
            Object appender = writerAppender.getMethod("createAppender", //$NON-NLS-1$
                    load("org.apache.logging.log4j.core.StringLayout"), filterType, Writer.class, String.class, //$NON-NLS-1$
                    boolean.class, boolean.class).invoke(null, layout, null, target, name, false, true);
            load("org.apache.logging.log4j.core.LifeCycle").getMethod("start").invoke(appender); //$NON-NLS-1$ //$NON-NLS-2$
            return appender;
        }

        void stop(Object appender) throws ReflectiveOperationException {
            load("org.apache.logging.log4j.core.LifeCycle").getMethod("stop").invoke(appender); //$NON-NLS-1$ //$NON-NLS-2$
        }

        String name(Object appenderOrConfig) throws ReflectiveOperationException {
            Class<?> type = appenderType.isInstance(appenderOrConfig) ? appenderType : loggerConfigType;
            return (String) type.getMethod("getName").invoke(appenderOrConfig); //$NON-NLS-1$
        }

        Object configuration(Object context) throws ReflectiveOperationException {
            return coreContextType.getMethod("getConfiguration").invoke(context); //$NON-NLS-1$
        }

        Object loggerConfig(Object configuration, String loggerName) throws ReflectiveOperationException {
            return configurationType.getMethod("getLoggerConfig", String.class).invoke(configuration, loggerName); //$NON-NLS-1$
        }

        Object level(Object loggerConfig) throws ReflectiveOperationException {
            return loggerConfigType.getMethod("getLevel").invoke(loggerConfig); //$NON-NLS-1$
        }

        void setLevel(Object loggerConfig, Object level) throws ReflectiveOperationException {
            loggerConfigType.getMethod("setLevel", levelType).invoke(loggerConfig, level); //$NON-NLS-1$
        }

        /** The more verbose of two levels (log4j gives the more verbose level the greater {@code intLevel}). */
        Object moreVerboseOf(Object level, Object other) throws ReflectiveOperationException {
            if (level == null) {
                return other;
            }
            int first = (int) intLevel.invoke(level);
            int second = (int) intLevel.invoke(other);
            return first >= second ? level : other;
        }

        Object newLoggerConfig(String loggerName, Object level) throws ReflectiveOperationException {
            try {
                return loggerConfigType.getConstructor(String.class, levelType, boolean.class).newInstance(loggerName,
                        level, true);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException("could not make the logger configuration of " + loggerName,
                        e.getCause());
            }
        }

        void addAppender(Object loggerConfig, Object appender) throws ReflectiveOperationException {
            loggerConfigType.getMethod("addAppender", appenderType, levelType, filterType).invoke(loggerConfig, //$NON-NLS-1$
                    appender, null, null);
        }

        void removeAppender(Object loggerConfig, String appenderName) throws ReflectiveOperationException {
            loggerConfigType.getMethod("removeAppender", String.class).invoke(loggerConfig, appenderName); //$NON-NLS-1$
        }

        void addLogger(Object configuration, String loggerName, Object loggerConfig)
                throws ReflectiveOperationException {
            configurationType.getMethod("addLogger", String.class, loggerConfigType).invoke(configuration, //$NON-NLS-1$
                    loggerName, loggerConfig);
        }

        void removeLogger(Object configuration, String loggerName) throws ReflectiveOperationException {
            configurationType.getMethod("removeLogger", String.class).invoke(configuration, loggerName); //$NON-NLS-1$
        }

        void updateLoggers(Object context) throws ReflectiveOperationException {
            coreContextType.getMethod("updateLoggers").invoke(context); //$NON-NLS-1$
        }
    }
}
