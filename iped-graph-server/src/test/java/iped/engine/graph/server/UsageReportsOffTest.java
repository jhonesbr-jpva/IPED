package iped.engine.graph.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.Test;
import org.neo4j.configuration.Config;
import org.neo4j.configuration.GraphDatabaseSettings;
import org.neo4j.configuration.connectors.BoltConnector;
import org.neo4j.configuration.helpers.SocketAddress;
import org.neo4j.dbms.api.DatabaseManagementService;
import org.neo4j.dbms.api.Neo4jDatabaseManagementServiceBuilder;
import org.neo4j.graphdb.config.Setting;
import org.neo4j.graphdb.event.DatabaseEventListener;
import org.neo4j.logging.LogProvider;

/**
 * No usage reports to Neo4j from the graph JVMs (task T247 of feature 004, approved by the user on
 * 2026-12-14; upstream PR #3036, section 5, "Usage reporting"): the DBMS of {@link GraphServer} and the
 * embedded DBMS of {@link GraphPostImport} are configured with {@code dbms.usage_report.enabled}
 * ({@link GraphDatabaseSettings#udc_enabled}) off, and the collector of the {@code neo4j-udc} jar, which
 * posts statistics of the DBMS and of its databases to {@code udc.neo4j.com}, is not on the runtime class
 * path of this module, from which the assembly {@code neo4j} builds the {@code lib/neo4j} folder of the
 * release (runtime scope).
 *
 * <p>
 * The configuration methods take the builder interface of Neo4j ({@link Neo4jDatabaseManagementServiceBuilder};
 * the class {@code DatabaseManagementServiceBuilder} is final), so a recording builder takes every setting
 * the code applies, and no DBMS is started.
 * </p>
 */
public class UsageReportsOffTest {

    /** The jar of the usage data collector of Neo4j, and its package as a resource path. */
    private static final String UDC_JAR = "neo4j-udc";
    private static final String UDC_PACKAGE = "org/neo4j/udc/";

    /** The service file the collector registers its kernel extension in. */
    private static final String EXTENSION_SERVICES = "META-INF/services/org.neo4j.kernel.extension.ExtensionFactory";

    /** Records the settings a configuration method applies; builds nothing. */
    private static final class RecordingBuilder implements Neo4jDatabaseManagementServiceBuilder {

        final Map<Setting<?>, Object> settings = new LinkedHashMap<>();

        @Override
        public <T> Neo4jDatabaseManagementServiceBuilder setConfig(Setting<T> setting, T value) {
            settings.put(setting, value);
            return this;
        }

        @Override
        public Neo4jDatabaseManagementServiceBuilder setConfig(Map<Setting<?>, Object> config) {
            settings.putAll(config);
            return this;
        }

        @Override
        public DatabaseManagementService build() {
            throw new UnsupportedOperationException("the test starts no DBMS");
        }

        @Override
        public Neo4jDatabaseManagementServiceBuilder addDatabaseListener(DatabaseEventListener listener) {
            throw new UnsupportedOperationException("not a setting");
        }

        @Override
        public Neo4jDatabaseManagementServiceBuilder setUserLogProvider(LogProvider logProvider) {
            throw new UnsupportedOperationException("not a setting");
        }

        @Override
        public Neo4jDatabaseManagementServiceBuilder loadPropertiesFromFile(Path path) {
            throw new UnsupportedOperationException("not a setting");
        }
    }

    /** The value Neo4j gives the switch of the usage reports with {@code settings}. */
    private static boolean usageReportsWith(Map<Setting<?>, Object> settings) {
        return Config.newBuilder().set(settings).build().get(GraphDatabaseSettings.udc_enabled);
    }

    @Test
    public void theSwitchIsTheUsageReportSettingOfNeo4jOnByDefault() {
        assertEquals("dbms.usage_report.enabled", GraphDatabaseSettings.udc_enabled.name());
        assertEquals(Boolean.TRUE, GraphDatabaseSettings.udc_enabled.defaultValue());
        assertTrue("without the setting the reports are on", usageReportsWith(Collections.emptyMap()));
    }

    @Test
    public void theGraphServerTurnsTheUsageReportsOff() {
        RecordingBuilder builder = new RecordingBuilder();
        assertSame(builder, GraphServer.configure(builder, "graph.db", 7687));
        assertEquals(Boolean.FALSE, builder.settings.get(GraphDatabaseSettings.udc_enabled));
        assertFalse("the reports are off with the settings of the graph server", usageReportsWith(builder.settings));
        // the rest of the configuration as before
        assertEquals("graph.db", builder.settings.get(GraphDatabaseSettings.initial_default_database));
        assertEquals(Boolean.FALSE, builder.settings.get(GraphDatabaseSettings.auth_enabled));
        assertEquals(Boolean.TRUE, builder.settings.get(BoltConnector.enabled));
        assertEquals(new SocketAddress("127.0.0.1", 7687), builder.settings.get(BoltConnector.listen_address));
        assertEquals(builder.settings.toString(), 5, builder.settings.size());
    }

    @Test
    public void thePostImportTurnsTheUsageReportsOff() {
        RecordingBuilder builder = new RecordingBuilder();
        assertSame(builder, GraphPostImport.configure(builder, "graph.db"));
        assertEquals(Boolean.FALSE, builder.settings.get(GraphDatabaseSettings.udc_enabled));
        assertFalse("the reports are off with the settings of the post-import", usageReportsWith(builder.settings));
        // the rest of the configuration as before: no Bolt
        assertEquals("graph.db", builder.settings.get(GraphDatabaseSettings.initial_default_database));
        assertEquals(Boolean.FALSE, builder.settings.get(GraphDatabaseSettings.auth_enabled));
        assertNull(builder.settings.get(BoltConnector.enabled));
        assertEquals(builder.settings.toString(), 3, builder.settings.size());
    }

    /**
     * The collector is not on the class path of the tests of this module, which holds the runtime class path
     * that the assembly copies to {@code lib/neo4j} (plus JUnit and Hamcrest): no class of
     * {@code org.neo4j.udc}, no kernel extension of it registered, and no {@code neo4j-udc} jar. The Neo4j
     * engine itself is there (its kernel extensions are found), so the checks are not vacuous.
     */
    @Test
    public void theCollectorIsNotOnTheRuntimeClassPath() throws Exception {
        ClassLoader loader = UsageReportsOffTest.class.getClassLoader();
        for (String name : new String[] { "UserDataCollector", "UserDataCollectorExtensionFactory",
                "UserDataCollectorSource" }) {
            try {
                Class.forName("org.neo4j.udc." + name, false, loader);
                fail("org.neo4j.udc." + name + " is on the class path");
            } catch (ClassNotFoundException expected) {
                // the collector is gone
            }
        }
        assertFalse("a jar holds the package " + UDC_PACKAGE, loader.getResources(UDC_PACKAGE).hasMoreElements());

        List<String> extensions = new ArrayList<>();
        Enumeration<URL> services = loader.getResources(EXTENSION_SERVICES);
        while (services.hasMoreElements()) {
            URL url = services.nextElement();
            try (InputStream in = url.openStream();
                    BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    String entry = line.replaceAll("#.*", "").trim();
                    if (!entry.isEmpty()) {
                        extensions.add(entry);
                    }
                }
            }
        }
        assertFalse("no kernel extension of Neo4j found: the engine is not on the class path", extensions.isEmpty());
        for (String extension : extensions) {
            assertFalse("a kernel extension of the collector is registered: " + extension,
                    extension.startsWith("org.neo4j.udc."));
        }

        List<File> jars = classPathJars();
        assertTrue("the class path of the tests has the jars of Neo4j: " + jars,
                jars.stream().anyMatch(jar -> jar.getName().startsWith("neo4j-kernel-")));
        for (File jar : jars) {
            assertFalse("the jar of the collector is on the class path: " + jar, jar.getName().startsWith(UDC_JAR + "-"));
            if (jar.getName().startsWith("neo4j-")) {
                assertFalse(jar + " holds the package " + UDC_PACKAGE, holdsPackage(jar, UDC_PACKAGE));
            }
        }
    }

    /**
     * The jars of the class path of the tests: the property surefire sets, else {@code java.class.path}
     * (surefire may put the class path in the manifest of a booter jar).
     */
    private static List<File> classPathJars() {
        String classPath = System.getProperty("surefire.test.class.path");
        if (classPath == null || classPath.isBlank()) {
            classPath = System.getProperty("java.class.path", "");
        }
        List<File> jars = new ArrayList<>();
        for (String entry : classPath.split(File.pathSeparator)) {
            File file = new File(entry);
            if (file.getName().endsWith(".jar")) {
                jars.add(file);
            }
        }
        return jars;
    }

    private static boolean holdsPackage(File jar, String prefix) throws IOException {
        try (ZipFile zip = new ZipFile(jar)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                if (entries.nextElement().getName().startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }
}
