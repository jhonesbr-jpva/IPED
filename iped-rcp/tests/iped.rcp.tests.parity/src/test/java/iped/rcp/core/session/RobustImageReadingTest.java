package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.IPEDSource;

/**
 * Task T220 (inventory CI-10): the rule of {@link RobustImageReading} over a
 * fake engine flag and case folders with and without a {@code sleuth.db}. The
 * real engine flag, the case session and the content of real Sleuthkit images
 * are the harness {@code TskImageContentAcrossCasesTest}.
 */
class RobustImageReadingTest {

    @TempDir
    Path folder;

    private File caseA;
    private File caseB;
    private File caseWithoutDatabase;

    @BeforeEach
    void cases() throws IOException {
        caseA = caseFolder("case-a", true);
        caseB = caseFolder("case-b", true);
        caseWithoutDatabase = caseFolder("case-folders", false);
    }

    /** Rule 2: a switch to a case with another sleuth.db turns the flag off, once and for good. */
    @Test
    void aSwitchToACaseWithAnotherDatabaseTurnsTheReadingOffUntilTheEnd() throws IOException {
        FakeFlag flag = new FakeFlag(true);
        RobustImageReading rule = new RobustImageReading(flag);
        try (InfoCapture log = new InfoCapture()) {
            rule.beforeCase(caseA);
            rule.opened(List.of(caseA));
            assertEquals(database(caseA), rule.serversDatabase(), "the first case with a sleuth.db is kept");
            assertEquals(Boolean.TRUE, flag.isOn(), "a case alone keeps the robust reading");

            // reopened: a near-live reload, or the same case again from the menu
            rule.beforeCase(caseA);
            rule.opened(List.of(caseA));
            rule.beforeCase(caseA.toPath().resolve("..").resolve(caseA.getName()).toFile());
            assertEquals(Boolean.TRUE, flag.isOn(), "reopening the same case changes nothing");
            assertTrue(log.messages().isEmpty(), "nothing logged: " + log.messages());

            rule.beforeCase(caseB);
            assertEquals(Boolean.FALSE, flag.isOn(), "a case with another sleuth.db turns the reading off");
            assertEquals(1, flag.turnedOff);
            assertEquals(1, log.messages().size(), "one INFO: " + log.messages());
            String message = log.messages().get(0);
            assertTrue(message.startsWith("INFO "), message);
            assertTrue(message.contains(caseB.toString()) && message.contains(database(caseB).toString())
                    && message.contains(database(caseA).toString()), "names the case and both databases: " + message);

            rule.opened(List.of(caseB));
            assertEquals(database(caseA), rule.serversDatabase(), "the database kept never changes");
            rule.beforeCase(caseA);
            rule.opened(List.of(caseA));
            assertEquals(Boolean.FALSE, flag.isOn(), "back to the first case, the reading stays off");
            assertEquals(1, flag.turnedOff, "turned off once");
            assertEquals(1, log.messages().size(), "logged once: " + log.messages());
        }
    }

    /** Rule 1: a multicase turns the flag off, and keeps no database. */
    @Test
    void aMulticaseTurnsTheReadingOff() {
        FakeFlag flag = new FakeFlag(true);
        RobustImageReading rule = new RobustImageReading(flag);
        try (InfoCapture log = new InfoCapture()) {
            rule.beforeMulticase(List.of(caseA, caseB));
            rule.opened(List.of(caseA, caseB));
            assertEquals(Boolean.FALSE, flag.isOn(), "a multicase reads in this process");
            assertNull(rule.serversDatabase(), "a multicase keeps no database");
            assertEquals(1, log.messages().size(), "one INFO: " + log.messages());
            assertTrue(log.messages().get(0).startsWith("INFO ") && log.messages().get(0).contains("multicase of 2"),
                    log.messages().get(0));

            // its near-live reload, then a case alone: the reading stays off
            rule.beforeMulticase(List.of(caseA, caseB));
            rule.beforeCase(caseA);
            rule.opened(List.of(caseA));
            assertEquals(Boolean.FALSE, flag.isOn());
            assertNull(rule.serversDatabase(), "nothing kept with the reading off");
            assertEquals(1, flag.turnedOff, "turned off once");
            assertEquals(1, log.messages().size(), "logged once: " + log.messages());
        }
    }

    /** A case without sleuth.db neither is kept nor turns the reading off (it has no image item). */
    @Test
    void aCaseWithoutDatabaseChangesNothing() {
        FakeFlag flag = new FakeFlag(true);
        RobustImageReading rule = new RobustImageReading(flag);
        rule.beforeCase(caseWithoutDatabase);
        rule.opened(List.of(caseWithoutDatabase));
        assertNull(rule.serversDatabase(), "no database to keep");

        rule.beforeCase(caseA);
        rule.opened(List.of(caseA));
        assertEquals(database(caseA), rule.serversDatabase(), "the first case with a sleuth.db is kept");
        rule.beforeCase(caseWithoutDatabase);
        assertEquals(Boolean.TRUE, flag.isOn(), "a switch to a case without sleuth.db keeps the reading");

        rule.beforeCase(caseB);
        assertEquals(Boolean.FALSE, flag.isOn(), "then a case with another sleuth.db turns it off");
    }

    /**
     * A case opened near-live before its processing created the sleuth.db gets
     * it later: the reload that sees it keeps it, as the open would have.
     */
    @Test
    void aDatabaseThatShowsUpOnANearLiveReloadIsKept() throws IOException {
        FakeFlag flag = new FakeFlag(true);
        RobustImageReading rule = new RobustImageReading(flag);
        File processing = caseFolder("case-processing", false);
        rule.beforeCase(processing);
        rule.opened(List.of(processing));
        assertNull(rule.serversDatabase(), "no database yet");

        Files.write(processing.toPath().resolve(IPEDSource.SLEUTH_DB), new byte[] { 1 });
        // the reload cycle: the same case reopened, then kept
        rule.beforeCase(processing);
        rule.opened(List.of(processing));
        assertEquals(database(processing), rule.serversDatabase(), "the database of the reloaded case is kept");
        assertEquals(Boolean.TRUE, flag.isOn(), "the same case keeps the reading");

        rule.beforeCase(caseB);
        assertEquals(Boolean.FALSE, flag.isOn(), "a switch to another case turns it off");
    }

    /** A flag that the configuration turns off is left alone, and nothing is logged. */
    @Test
    void aReadingTheConfigurationTurnsOffIsLeftAlone() {
        FakeFlag flag = new FakeFlag(false);
        RobustImageReading rule = new RobustImageReading(flag);
        try (InfoCapture log = new InfoCapture()) {
            rule.beforeCase(caseA);
            rule.opened(List.of(caseA));
            assertNull(rule.serversDatabase(), "with the reading off no server starts: nothing to keep");
            rule.beforeCase(caseB);
            rule.beforeMulticase(List.of(caseA, caseB));
            assertEquals(0, flag.turnedOff, "never set");
            assertTrue(log.messages().isEmpty(), "nothing logged: " + log.messages());
        }
    }

    /** Before the engine configuration is loaded there is no flag to read: nothing happens. */
    @Test
    void withoutAConfigurationNothingHappens() {
        FakeFlag flag = new FakeFlag(null);
        RobustImageReading rule = new RobustImageReading(flag);
        rule.beforeCase(caseA);
        rule.opened(List.of(caseA));
        rule.beforeMulticase(List.of(caseA, caseB));
        assertNull(rule.serversDatabase());
        assertEquals(0, flag.turnedOff);
    }

    /** The database of a case: its own sleuth.db, canonical, or none. */
    @Test
    void theDatabaseOfACaseIsItsSleuthDb() throws IOException {
        assertEquals(caseA.toPath().resolve(IPEDSource.SLEUTH_DB).toRealPath(), RobustImageReading.database(caseA));
        assertEquals(RobustImageReading.database(caseA),
                RobustImageReading.database(caseA.toPath().resolve(".").resolve("..").resolve("case-a").toFile()),
                "the same file by another path");
        assertFalse(RobustImageReading.database(caseA).equals(RobustImageReading.database(caseB)));
        assertNull(RobustImageReading.database(caseWithoutDatabase), "no sleuth.db");
        Files.createDirectory(caseWithoutDatabase.toPath().resolve(IPEDSource.SLEUTH_DB));
        assertNull(RobustImageReading.database(caseWithoutDatabase), "a folder is no database");
        assertSame(RobustImageReading.process(), RobustImageReading.process(), "one rule per process");
    }

    private File caseFolder(String name, boolean withDatabase) throws IOException {
        Path dir = Files.createDirectories(folder.resolve(name).resolve(IPEDSource.MODULE_DIR)).getParent();
        if (withDatabase) {
            Files.write(dir.resolve(IPEDSource.SLEUTH_DB), new byte[] { 1 });
        }
        return dir.toFile();
    }

    private static Path database(File caseDir) {
        try {
            return caseDir.toPath().resolve(IPEDSource.SLEUTH_DB).toRealPath();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** The engine flag, in memory. */
    private static final class FakeFlag implements RobustImageReading.Flag {

        private Boolean on;
        private int turnedOff;

        FakeFlag(Boolean on) {
            this.on = on;
        }

        @Override
        public Boolean isOn() {
            return on;
        }

        @Override
        public void turnOff() {
            turnedOff++;
            on = false;
        }
    }

    /**
     * The events of the logger of {@link RobustImageReading} from INFO up, as
     * {@code LEVEL message}, while it is open; the logger stays out of the
     * console (the harness logs only errors of the code under test).
     */
    private static final class InfoCapture implements AutoCloseable {

        private static final String LOGGER = RobustImageReading.class.getName();

        private final List<String> messages = Collections.synchronizedList(new ArrayList<>());
        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final AbstractAppender appender;

        InfoCapture() {
            appender = new AbstractAppender("T220-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    messages.add(event.getLevel() + " " + event.getMessage().getFormattedMessage());
                }
            };
            appender.start();
            LoggerConfig logger = new LoggerConfig(LOGGER, Level.INFO, false);
            logger.addAppender(appender, Level.INFO, null);
            context.getConfiguration().addLogger(LOGGER, logger);
            context.updateLoggers();
        }

        List<String> messages() {
            synchronized (messages) {
                return List.copyOf(messages);
            }
        }

        @Override
        public void close() {
            context.getConfiguration().removeLogger(LOGGER);
            context.updateLoggers();
            appender.stop();
        }
    }
}
