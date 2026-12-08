package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDSource;
import iped.engine.util.TikaInitializer;
import iped.rcp.core.session.AnalysisApplication;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.EngineTempFolder;

/**
 * T119 (inventory VW-20): without the engine plugins, the parsers log the
 * missing plugin at the level of the legacy analysis UI. Its {@code AppMain}
 * sets {@code iped.javaVersionChecked}, which those parsers read as "are we
 * in the analysis application?": the DBX parser logs at INFO instead of ERROR
 * ({@code OutlookDBXParser.java:50}), the JPEG 2000 check of the PDF parser
 * at INFO instead of WARN ({@code PDFTextParser.java:120}) and a failed
 * RegRipper check at WARN instead of ERROR ({@code RegRipperParser.java:102}).
 *
 * <p>
 * Two child JVMs open {@code -Dcase.dir} (the flat class path of this harness
 * has no plugin, as a release without them; the messages are logged once per
 * process, when Tika creates the parsers): one through the case session of
 * the RCP, which marks the process, and one through the engine alone, which
 * logs at the levels of the processing, so the test tells the two apart. The
 * RegRipper message only appears where its check fails; when it does, its
 * level is checked too. The bookmark files of the case are put back byte for
 * byte afterwards ({@link CaseBookmarkFiles}).
 */
class MissingPluginLogLevelTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MissingPluginLogLevelTest.class);

    static final String DBX_LOGGER = "iped.parsers.mail.OutlookDBXParser";
    static final String PDF_LOGGER = "iped.parsers.misc.PDFTextParser";
    static final String REGRIPPER_LOGGER = "iped.parsers.registry.RegRipperParser";
    static final String PLUGINS_LOGGER = "iped.rcp.core.session.EnginePlugins";

    private static final String DBX_MESSAGE = "DBX parser not found";
    private static final String PDF_MESSAGE = "Plugin JPEG2000 not found";
    private static final String REGRIPPER_MESSAGE = "Error testing rip (RegRipper)";

    private static final String MARKER_LINE = "T119-MARKER ";
    private static final String LOG_LINE = "T119-LOG ";
    private static final String FAILED_LINE = "T119-FAILED ";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(5);

    @Test
    void aMissingPluginIsLoggedAtTheLevelOfTheLegacyAnalysisUi() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the plugin log levels");
        CaseBookmarkFiles bookmarks = CaseBookmarkFiles.snapshot(List.of(Path.of(caseDir)));
        List<String> session;
        List<String> engine;
        try {
            session = ChildJvm.run(Child.class, CHILD_TIMEOUT, "session", caseDir);
            engine = ChildJvm.run(Child.class, CHILD_TIMEOUT, "engine", caseDir);
        } finally {
            bookmarks.restore();
        }

        assertEquals("true", marker(session), "the case session marks the analysis application");
        assertEquals("INFO", level(session, DBX_LOGGER, DBX_MESSAGE), "DBX, as AppMain has it");
        assertEquals("INFO", level(session, PDF_LOGGER, PDF_MESSAGE), "JPEG 2000, as AppMain has it");
        String regRipper = optionalLevel(session, REGRIPPER_LOGGER, REGRIPPER_MESSAGE);
        assertTrue(regRipper == null || regRipper.equals("WARN"), "RegRipper, as AppMain has it: " + regRipper);
        for (String line : logLines(session)) {
            assertTrue(!line.startsWith(LOG_LINE + "ERROR") && !line.startsWith(LOG_LINE + "WARN ")
                    || line.contains(REGRIPPER_LOGGER), "no other warning or error: " + line);
        }

        assertEquals("null", marker(engine), "the engine alone is not the analysis application");
        assertEquals("ERROR", level(engine, DBX_LOGGER, DBX_MESSAGE), "DBX, at the level of the processing");
        assertEquals("WARN", level(engine, PDF_LOGGER, PDF_MESSAGE), "JPEG 2000, at the level of the processing");
        String engineRegRipper = optionalLevel(engine, REGRIPPER_LOGGER, REGRIPPER_MESSAGE);
        assertTrue(engineRegRipper == null || engineRegRipper.equals("ERROR"),
                "RegRipper, at the level of the processing: " + engineRegRipper);

        LOGGER.info("T119 missing plugin levels: case session {}, engine alone {}", logLines(session),
                logLines(engine));
    }

    private static String marker(List<String> lines) {
        return lines.stream().filter(line -> line.startsWith(MARKER_LINE)).findFirst()
                .map(line -> line.substring(MARKER_LINE.length()))
                .orElseThrow(() -> new AssertionError("no marker line:\n" + String.join("\n", lines)));
    }

    private static List<String> logLines(List<String> lines) {
        return lines.stream().filter(line -> line.startsWith(LOG_LINE)).toList();
    }

    private static String level(List<String> lines, String logger, String message) {
        String level = optionalLevel(lines, logger, message);
        if (level == null) {
            throw new AssertionError("no '" + message + "' from " + logger + ":\n" + String.join("\n", lines));
        }
        return level;
    }

    /** The level of the first {@code T119-LOG <level> <logger> <message>} line with that message, or null. */
    private static String optionalLevel(List<String> lines, String logger, String message) {
        for (String line : logLines(lines)) {
            String[] parts = line.substring(LOG_LINE.length()).split(" ", 3);
            if (parts.length == 3 && parts[1].equals(logger) && parts[2].startsWith(message)) {
                return parts[0];
            }
        }
        return null;
    }

    /**
     * Entry point of the child JVM: {@code session <case>} opens the case
     * through the case session, {@code engine <case>} through the engine
     * alone ({@code IPEDSource} and {@code TikaInitializer}); the events of the
     * parser loggers are printed with their levels.
     */
    static final class Child {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            List<String> events = Collections.synchronizedList(new ArrayList<>());
            try {
                capture(events, List.of(DBX_LOGGER, PDF_LOGGER, REGRIPPER_LOGGER, PLUGINS_LOGGER));
                File caseDir = new File(args[1]);
                if (args[0].equals("session")) {
                    CaseSessionService sessions = new CaseSessionService();
                    sessions.open(List.of(caseDir.toPath()));
                    out.println(MARKER_LINE + System.getProperty(AnalysisApplication.MARKER_PROPERTY));
                    sessions.close();
                } else {
                    out.println(MARKER_LINE + System.getProperty(AnalysisApplication.MARKER_PROPERTY));
                    IPEDSource source = new IPEDSource(caseDir, null, false);
                    try {
                        TikaInitializer.init(ConfigurationManager.get());
                    } finally {
                        source.close();
                    }
                }
                synchronized (events) {
                    events.forEach(event -> out.println(LOG_LINE + event));
                }
            } catch (Throwable e) {
                LoggerFactory.getLogger(Child.class).error("T119 log level child failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                // the engine mode opens the case without the session, which hands the folder
                // over itself: a failed run deletes its folder too (task T201)
                EngineTempFolder.deleteAfterExit();
            }
            // threads of the engine would keep the JVM alive after the case closed
            System.exit(status);
        }

        /** Sends the INFO and higher events of {@code loggers} to {@code events}, as {@code <level> <logger> <message>}. */
        private static void capture(List<String> events, List<String> loggers) {
            LoggerContext context = (LoggerContext) LogManager.getContext(false);
            Configuration configuration = context.getConfiguration();
            AbstractAppender appender = new AbstractAppender("T119LevelCapture", null, null, true,
                    Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    String message = event.getMessage().getFormattedMessage().replace('\n', ' ').replace('\r', ' ');
                    events.add(event.getLevel() + " " + event.getLoggerName() + " " + message);
                }
            };
            appender.start();
            for (String name : loggers) {
                LoggerConfig logger = new LoggerConfig(name, Level.INFO, false);
                logger.addAppender(appender, Level.INFO, null);
                configuration.addLogger(name, logger);
            }
            context.updateLoggers();
        }
    }
}
