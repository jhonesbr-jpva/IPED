package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.MultiReader;
import org.apache.lucene.store.FSDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IIPEDSource;
import iped.engine.CmdLineArgs;
import iped.engine.core.EvidenceStatus;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;

/**
 * Task T254 (inventory PG-09; FR-029): an {@link Error} while the near-live
 * mode reopens the source of the open case. A {@link LinkageError} of the
 * reopen (the {@link UnsatisfiedLinkError} of the Sleuthkit when the first
 * {@code sleuth.db} of the process only shows up in a reload and the jar of
 * {@code tskJarPath} has no library of this system, for one) is a failed
 * reload, as a {@link RuntimeException} is: a WARN, the previous source kept,
 * and a new try on the next consolidation, which swaps the source (the open
 * treats it as a failed open since task T239). Any other {@code Error} ends
 * the thread of the {@link CommitMonitor}, and goes to the log at ERROR before
 * the thread ends; before, the thread of the monitor ended on both without a
 * line in the log (only the trace of the default handler on {@code stderr}),
 * and the case was not reloaded again.
 *
 * <p>
 * The engine is replaced by the test seam of the service
 * ({@link CaseSessionService.SourcesOpener}, as in
 * {@code CaseSessionLinkageErrorTest}) over a folder with the layout of a case
 * and sources without an index, so no engine configuration is read by the
 * reloads. The reloads are called by the test, and, in the legs of the
 * monitor, by the monitor itself: the session opens over a case whose
 * processing status lists an unfinished evidence (near-live mode, as
 * {@code CaseReadinessTest} stages it) and each new Lucene commit of its index
 * is a consolidation. The threads of the monitor get an uncaught exception
 * handler from the seam, so an {@code Error} that ends one is seen by the test
 * and not printed by the default handler. The loggers of the service and of
 * the monitor are captured and kept out of the console (the harness logs only
 * errors).
 */
class CaseSessionReloadErrorTest {

    /** The message of the error of the official Sleuthkit jar on Linux (T154 L1, build step). */
    private static final String SLEUTHKIT_ERROR = CaseSessionLinkageErrorTest.SLEUTHKIT_ERROR;

    /** The name of the thread of the {@link CommitMonitor}. */
    private static final String MONITOR_THREAD = "iped-rcp-commit-monitor";

    private static final long TIMEOUT_MS = 30_000;

    @TempDir
    Path tmp;

    /**
     * Reloads called by the test, without the monitor: a LinkageError (two
     * kinds) is a failed reload, logged at WARN, with the previous source kept
     * and not closed, and no listener told of a reload; the next reload
     * without the error swaps the source; the session closes both.
     */
    @Test
    void aLinkageErrorOfAReloadKeepsThePreviousSourceAndTheNextReloadSwapsIt() throws Exception {
        Path caseDir = CaseSessionLinkageErrorTest.caseLayout(tmp.resolve("case"));
        FakeSource first = new FakeSource(caseDir);
        FakeSource second = new FakeSource(caseDir);
        List<Object> script = Collections.synchronizedList(new ArrayList<>(List.of(first,
                new UnsatisfiedLinkError(SLEUTHKIT_ERROR),
                new NoClassDefFoundError("org/sleuthkit/datamodel/SleuthkitJNI"), second)));
        CaseSessionService sessions = new CaseSessionService(caseDirs -> {
            assertEquals(List.of(caseDir.toFile()), caseDirs);
            return next(script);
        });
        AtomicInteger reloaded = new AtomicInteger();
        sessions.addReloadListener(new SessionReloadListener() {
            @Override
            public void afterReload() {
                reloaded.incrementAndGet();
            }
        });

        try (LogCapture log = new LogCapture(CaseSessionService.class)) {
            CaseSession session = sessions.open(List.of(caseDir));
            assertFalse(session.isInteractive(), "no processing status: no commit monitor");
            assertSame(first, session.getSource());
            log.clear();

            for (String error : List.of(new UnsatisfiedLinkError(SLEUTHKIT_ERROR).toString(),
                    new NoClassDefFoundError("org/sleuthkit/datamodel/SleuthkitJNI").toString())) {
                assertFalse(sessions.reloadSources(), "a LinkageError is a failed reload: " + error);
                assertEquals(SessionState.READY, sessions.getState());
                assertSame(session, sessions.getSession());
                assertSame(first, session.getSource(), "the previous source stays: " + error);
                assertEquals(0, first.closed.get(), "the previous source stays open: " + error);
                assertEquals(0, reloaded.get(), "no reload to tell the listeners of: " + error);
                assertEquals(List.of("WARN Near-live reload failed, keeping the previous source: " + error),
                        log.lines(Level.WARN));
                log.clear();
            }

            assertTrue(sessions.reloadSources(), "the next reload without the error swaps the source");
            assertSame(second, sessions.getSession().getSource());
            assertEquals(1, reloaded.get());
            assertEquals(0, first.closed.get(), "the replaced source is retired until the next reload");
            assertEquals(List.of(), log.lines(Level.WARN));
            assertTrue(log.lines(Level.INFO).stream()
                    .anyMatch(line -> line.startsWith("INFO Near-live reload: source reopened")),
                    log.lines(Level.INFO).toString());
        } finally {
            sessions.close();
        }
        assertEquals(1, first.closed.get());
        assertEquals(1, second.closed.get());
        assertEquals(List.of(), script, "every answer of the seam was used");
    }

    /**
     * The monitor: the reload of the first new consolidation fails with the
     * UnsatisfiedLinkError of the Sleuthkit, logged at WARN by the service and
     * by the monitor, and the monitor goes on; the next consolidation swaps
     * the source. Before, the error ended the thread of the monitor, and the
     * second consolidation was never reloaded.
     */
    @Test
    void theCommitMonitorRetriesAfterALinkageErrorOfAReload() throws Exception {
        Path caseDir = nearLiveCase(tmp.resolve("case"));
        FakeSource first = new FakeSource(caseDir);
        FakeSource second = new FakeSource(caseDir);
        MonitorThreads monitor = new MonitorThreads();
        AtomicInteger calls = new AtomicInteger();
        CaseSessionService sessions = new CaseSessionService(caseDirs -> {
            int call = calls.incrementAndGet();
            if (call == 1) {
                return first;
            }
            monitor.adopt();
            if (call == 2) {
                throw new UnsatisfiedLinkError(SLEUTHKIT_ERROR);
            }
            return second;
        });

        try (LogCapture log = new LogCapture(CaseSessionService.class, CommitMonitor.class);
                FSDirectory directory = FSDirectory.open(indexOf(caseDir));
                IndexWriter writer = new IndexWriter(directory, consolidations())) {
            CaseSession session = sessions.open(List.of(caseDir));
            assertTrue(session.isInteractive(), "the case is still being processed: near-live mode");
            log.clear();

            consolidate(writer);
            waitUntil("the monitor must reload the first consolidation", () -> calls.get() >= 2);
            waitUntil("the failed reload must be logged by the monitor",
                    () -> log.lines(Level.WARN).contains(RETRY_LINE));
            assertEquals(List.of("WARN Near-live reload failed, keeping the previous source: "
                    + new UnsatisfiedLinkError(SLEUTHKIT_ERROR), RETRY_LINE), log.lines(Level.WARN));
            assertSame(first, sessions.getSession().getSource(), "the previous source stays");
            assertEquals(0, first.closed.get());
            Thread thread = monitor.thread();
            assertTrue(thread.isAlive(), "the monitor goes on after a LinkageError of a reload");
            assertNull(monitor.uncaught(), "nothing ends the thread of the monitor");

            consolidate(writer);
            waitUntil("the next consolidation must swap the source", () -> sessions.getSession() != null
                    && sessions.getSession().getSource() == second);
            assertEquals(3, calls.get());
            assertSame(thread, monitor.thread(), "the same thread of the monitor reloaded again");
            assertTrue(thread.isAlive(), "the monitor keeps watching the case");
            assertEquals(List.of(), log.lines(Level.ERROR));
        } finally {
            sessions.close();
        }
        monitor.assertEnded(null);
        assertEquals(3, calls.get(), "no other reload than the ones of the two consolidations");
        assertEquals(1, first.closed.get());
        assertEquals(1, second.closed.get());
    }

    /**
     * The monitor: any other Error of a reload (an OutOfMemoryError here)
     * ends its thread, and goes to the log at ERROR first, with the error;
     * the service does not take it for a failed reload, and the session stays
     * on the previous source.
     */
    @Test
    void anotherErrorEndsTheCommitMonitorWithAnErrorInTheLog() throws Exception {
        Path caseDir = nearLiveCase(tmp.resolve("case"));
        FakeSource first = new FakeSource(caseDir);
        OutOfMemoryError error = new OutOfMemoryError("Java heap space (T254 test)");
        MonitorThreads monitor = new MonitorThreads();
        AtomicInteger calls = new AtomicInteger();
        CaseSessionService sessions = new CaseSessionService(caseDirs -> {
            if (calls.incrementAndGet() == 1) {
                return first;
            }
            monitor.adopt();
            throw error;
        });

        try (LogCapture log = new LogCapture(CaseSessionService.class, CommitMonitor.class);
                FSDirectory directory = FSDirectory.open(indexOf(caseDir));
                IndexWriter writer = new IndexWriter(directory, consolidations())) {
            CaseSession session = sessions.open(List.of(caseDir));
            assertTrue(session.isInteractive(), "the case is still being processed: near-live mode");
            log.clear();

            consolidate(writer);
            waitUntil("the error must end the thread of the monitor", () -> monitor.uncaught() != null);
            monitor.assertEnded(error);
            List<LogCapture.Event> errors = log.events(Level.ERROR);
            assertEquals(1, errors.size(), errors.toString());
            LogCapture.Event logged = errors.get(0);
            assertEquals(CommitMonitor.class.getName(), logged.logger());
            assertEquals("Near-live commit monitor stopped by an error: the case is no longer reloaded",
                    logged.message());
            assertSame(error, logged.thrown(), "the error itself, with its stack");
            assertEquals(List.of(), log.lines(Level.WARN), "no failed reload: the error is not a LinkageError");
            assertEquals(SessionState.READY, sessions.getState());
            assertSame(first, sessions.getSession().getSource(), "the session stays on the previous source");
            assertEquals(2, calls.get());
        } finally {
            sessions.close();
        }
        assertEquals(1, first.closed.get());
    }

    // ------------------------------------------------------------------

    /** The WARN of the monitor after a failed reload. */
    private static final String RETRY_LINE = "WARN Near-live reload skipped/failed, retrying on the next consolidation";

    /** Answers the next opening of the seam: a source, or an error thrown. */
    private static IPEDMultiSource next(List<Object> script) {
        if (script.isEmpty()) {
            fail("unexpected opening of the sources");
        }
        Object answer = script.remove(0);
        if (answer instanceof Error error) {
            throw error;
        }
        return (IPEDMultiSource) answer;
    }

    /**
     * A case folder whose index has its first commit, as the processing
     * writes it right after creating the index, and whose processing status
     * lists one unfinished evidence (the session opens in near-live mode).
     */
    private static Path nearLiveCase(Path folder) throws IOException {
        Path caseDir = CaseSessionLinkageErrorTest.caseLayout(folder);
        try (FSDirectory directory = FSDirectory.open(indexOf(caseDir));
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            writer.commit();
        }
        EvidenceStatus status = new EvidenceStatus(caseDir.toFile());
        status.addProcessingEvidences(argsFor(folder.resolveSibling("evidence.dd").toFile()));
        status.save();
        assertEquals(List.of("evidence.dd"), new EvidenceStatus(caseDir.toFile()).getFailedEvidences());
        return caseDir;
    }

    private static Path indexOf(Path caseDir) {
        return caseDir.resolve(IPEDSource.MODULE_DIR).resolve(IPEDSource.INDEX_DIR);
    }

    /**
     * The writer of the consolidations of a test: it does not commit when it
     * closes, so the monitor, alive until the session closes, sees no other
     * consolidation than the ones of the test.
     */
    private static IndexWriterConfig consolidations() {
        return new IndexWriterConfig().setCommitOnClose(false);
    }

    /** A new consolidation: a new commit generation of the index. */
    private static void consolidate(IndexWriter writer) throws IOException {
        writer.addDocument(new Document());
        writer.commit();
    }

    /** Minimal command line: only what EvidenceStatus reads (as in {@code CaseReadinessTest}). */
    private static CmdLineArgs argsFor(File evidence) {
        return (CmdLineArgs) Proxy.newProxyInstance(CaseSessionReloadErrorTest.class.getClassLoader(),
                new Class<?>[] { CmdLineArgs.class }, (proxy, method, methodArgs) -> switch (method.getName()) {
                    case "getDatasources" -> List.of(evidence);
                    case "getDataSourceName" -> ((File) methodArgs[0]).getName();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void waitUntil(String failure, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                fail(failure + " in " + TIMEOUT_MS + " ms");
            }
            Thread.sleep(50);
        }
    }

    /**
     * A source of one case without an index, whose closes are counted. The
     * session takes its case folders from the atomic sources (the paths the
     * reloads reopen and the monitor watches), so it has one, over the case
     * folder, made without the constructor of {@link IPEDSource} (which opens
     * the case on disk), as {@code InMemoryCase} makes its own: only what the
     * open and the reloads read is set, the case and module folders and an
     * empty reader (no data source to check, no Sleuthkit image).
     */
    private static final class FakeSource extends IPEDMultiSource {

        final AtomicInteger closed = new AtomicInteger();

        FakeSource(Path caseDir) {
            super(new ArrayList<IIPEDSource>(List.of(atomic(caseDir))));
        }

        @Override
        public void init() {
            // nothing to open: no index, no configuration loaded
        }

        @Override
        public void close() {
            closed.incrementAndGet();
        }

        private static IPEDSource atomic(Path caseDir) {
            try {
                Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
                Field theUnsafe = unsafeType.getDeclaredField("theUnsafe");
                theUnsafe.setAccessible(true);
                Object unsafe = theUnsafe.get(null);
                IPEDSource atomic = (IPEDSource) unsafeType.getMethod("allocateInstance", Class.class)
                        .invoke(unsafe, IPEDSource.class);
                set(atomic, "casePath", caseDir.toFile());
                set(atomic, "moduleDir", caseDir.resolve(IPEDSource.MODULE_DIR).toFile());
                set(atomic, "reader", new MultiReader());
                return atomic;
            } catch (ReflectiveOperationException | IOException e) {
                throw new IllegalStateException("Could not make the atomic source of the test case", e);
            }
        }

        private static void set(IPEDSource atomic, String name, Object value) throws ReflectiveOperationException {
            Field field = IPEDSource.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(atomic, value);
        }
    }

    /**
     * The thread of the monitor, as the seam sees it when the monitor calls
     * it: given an uncaught exception handler, so an error that ends it is
     * recorded instead of printed.
     */
    private static final class MonitorThreads {

        private final List<Thread> threads = Collections.synchronizedList(new ArrayList<>());
        private final List<String> names = Collections.synchronizedList(new ArrayList<>());
        private final AtomicReference<Throwable> uncaught = new AtomicReference<>();

        /** Called by the seam, on the thread that reloads. */
        void adopt() {
            Thread current = Thread.currentThread();
            current.setUncaughtExceptionHandler((ended, failure) -> uncaught.set(failure));
            synchronized (threads) {
                if (!threads.contains(current)) {
                    threads.add(current);
                    names.add(current.getName());
                }
            }
        }

        /** The one thread that reloaded, the one of the monitor. */
        Thread thread() {
            synchronized (threads) {
                assertEquals(List.of(MONITOR_THREAD), names, "the reloads come from one commit monitor");
                return threads.get(0);
            }
        }

        Throwable uncaught() {
            return uncaught.get();
        }

        /** The thread of the monitor ended, by {@code failure} (or normally when null). */
        void assertEnded(Throwable failure) throws InterruptedException {
            Thread current = thread();
            current.join(TIMEOUT_MS);
            assertFalse(current.isAlive(), "the thread of the monitor must end");
            assertSame(failure, uncaught.get());
        }
    }

    /**
     * The events of some loggers from INFO up while it is open, kept out of
     * the console (non-additive configurations of those loggers): also the
     * WARN and ERROR lines the open of the test session may log when no engine
     * configuration was loaded in this JVM (the hash and Tika set-up).
     */
    private static final class LogCapture implements AutoCloseable {

        /** An event: its level, logger, formatted message and exception. */
        record Event(Level level, String logger, String message, Throwable thrown) {
        }

        private final List<Event> events = Collections.synchronizedList(new ArrayList<>());
        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final List<String> names = new ArrayList<>();
        private final AbstractAppender appender;

        LogCapture(Class<?>... loggers) {
            appender = new AbstractAppender("T254-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    events.add(new Event(event.getLevel(), event.getLoggerName(),
                            event.getMessage().getFormattedMessage(), event.getThrown()));
                }
            };
            appender.start();
            Configuration configuration = context.getConfiguration();
            for (Class<?> logger : loggers) {
                String name = logger.getName();
                assertFalse(configuration.getLoggers().containsKey(name),
                        "the harness configures " + name + " already: the capture would not see it");
                LoggerConfig config = new LoggerConfig(name, Level.INFO, false);
                config.addAppender(appender, Level.INFO, null);
                configuration.addLogger(name, config);
                names.add(name);
            }
            context.updateLoggers();
        }

        /** The events of {@code level} so far. */
        List<Event> events(Level level) {
            synchronized (events) {
                return events.stream().filter(event -> event.level().equals(level)).toList();
            }
        }

        /** The events of {@code level} so far, as {@code LEVEL message}. */
        List<String> lines(Level level) {
            return events(level).stream().map(event -> event.level() + " " + event.message()).toList();
        }

        void clear() {
            events.clear();
        }

        @Override
        public void close() {
            Configuration configuration = context.getConfiguration();
            for (String name : names) {
                configuration.removeLogger(name);
            }
            context.updateLoggers();
            appender.stop();
        }
    }
}
