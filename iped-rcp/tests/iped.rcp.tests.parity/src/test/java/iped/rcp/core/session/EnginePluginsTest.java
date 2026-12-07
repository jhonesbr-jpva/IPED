package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarInputStream;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.Constants;
import org.osgi.framework.Version;

/**
 * T119 (inventory VW-20): the parts of {@link EnginePlugins} and
 * {@link AnalysisApplication} that need no OSGi framework. The jars of a
 * plugin folder are the ones the wildcard of the legacy class path took, with
 * the jars of their {@code Class-Path} attributes; the generated fragment has
 * only the host and the {@code external:} class path (a payload would keep
 * Equinox from attaching it to the resolved host); outside OSGi nothing is
 * attached; the analysis application marker of the legacy {@code AppMain} is
 * set once. The fragment in a framework is {@code EnginePluginsFrameworkTest}.
 */
class EnginePluginsTest {

    @TempDir
    Path folder;

    @Test
    void theJarsOfTheFolderAreTheOnesOfTheClassPathWildcard() throws IOException {
        Path lower = jar(folder.resolve("b-plugin.jar"), null);
        Path upper = jar(folder.resolve("A-PLUGIN.JAR"), null);
        jar(folder.resolve("mixed.Jar"), null);
        Files.writeString(folder.resolve("Readme.txt"), "not a jar", StandardCharsets.UTF_8);
        Files.createDirectory(folder.resolve("dir.jar"));
        jar(Files.createDirectory(folder.resolve("sub")).resolve("nested.jar"), null);

        assertEquals(List.of(upper, lower), EnginePlugins.pluginJars(folder),
                "files ending in .jar or .JAR, not recursively, by name");
    }

    @Test
    void theClassPathAttributeOfAJarAddsTheJarsItNames() throws IOException {
        Path lib = Files.createDirectory(folder.resolve("lib"));
        Path outside = Files.createDirectory(folder.resolve("outside"));
        Path plugins = Files.createDirectory(folder.resolve("plugins"));
        Path dependency = jar(lib.resolve("dependency.jar"), "../plugins/main.jar");
        Path other = jar(outside.resolve("other.jar"), null);
        Path main = jar(plugins.resolve("main.jar"), "../lib/dependency.jar missing.jar ../outside/other.jar");
        Path second = jar(plugins.resolve("second.jar"), "../lib/dependency.jar");

        assertEquals(List.of(main, dependency, other, second), EnginePlugins.pluginJars(plugins),
                "each jar followed by the existing jars it names, each jar once");
    }

    @Test
    void aFolderThatIsNotThereHasNoJar() throws IOException {
        assertEquals(List.of(), EnginePlugins.pluginJars(folder.resolve("plugins")));
    }

    @Test
    void theFragmentHasOnlyTheHostAndTheExternalClassPath() throws IOException {
        byte[] content = EnginePlugins.fragmentJar("iped.rcp.engineplugins.r1n1", host("4.4.0.v20261207"),
                List.of("iped.rcp.enginePlugin.r1n1.0", "iped.rcp.enginePlugin.r1n1.1"));
        Manifest manifest;
        try (JarInputStream jar = new JarInputStream(new ByteArrayInputStream(content))) {
            manifest = jar.getManifest();
            assertNull(jar.getNextJarEntry(), "the fragment has only its manifest");
        }
        Attributes main = manifest.getMainAttributes();
        assertEquals("2", main.getValue(Constants.BUNDLE_MANIFESTVERSION));
        assertEquals("iped.rcp.engineplugins.r1n1", main.getValue(Constants.BUNDLE_SYMBOLICNAME));
        assertEquals("iped.rcp.libs;bundle-version=\"[4.4.0.v20261207,4.4.0.v20261207]\"",
                main.getValue(Constants.FRAGMENT_HOST));
        assertEquals("external:$iped.rcp.enginePlugin.r1n1.0$,external:$iped.rcp.enginePlugin.r1n1.1$",
                main.getValue(Constants.BUNDLE_CLASSPATH));
        for (String payload : List.of(Constants.IMPORT_PACKAGE, Constants.DYNAMICIMPORT_PACKAGE,
                Constants.EXPORT_PACKAGE, Constants.REQUIRE_BUNDLE, Constants.REQUIRE_CAPABILITY,
                Constants.PROVIDE_CAPABILITY, "Bundle-RequiredExecutionEnvironment",
                Constants.BUNDLE_NATIVECODE, Constants.BUNDLE_ACTIVATOR)) {
            assertNull(main.getValue(payload), payload + " would give the fragment a payload");
        }
    }

    @Test
    void outsideOsgiNothingIsAttached() {
        // the harness runs without a framework: the plugins are the ones of its class path
        assertDoesNotThrow(EnginePlugins::attachConfiguredFolder);
        assertDoesNotThrow(EnginePlugins::detach);
    }

    @Test
    void attachingNoJarIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> EnginePlugins.attach(null, host("1.0.0"), List.of()));
    }

    @Test
    void theAnalysisApplicationMarkerIsSetOnce() {
        String previous = System.getProperty(AnalysisApplication.MARKER_PROPERTY);
        try {
            System.setProperty(AnalysisApplication.MARKER_PROPERTY, "checked");
            AnalysisApplication.mark();
            assertEquals("checked", System.getProperty(AnalysisApplication.MARKER_PROPERTY), "a value set is kept");
            System.clearProperty(AnalysisApplication.MARKER_PROPERTY);
            AnalysisApplication.mark();
            assertEquals("true", System.getProperty(AnalysisApplication.MARKER_PROPERTY), "as AppMain sets it");
            assertEquals("iped.javaVersionChecked", AnalysisApplication.MARKER_PROPERTY,
                    "the property the parsers read");
        } finally {
            if (previous != null) {
                System.setProperty(AnalysisApplication.MARKER_PROPERTY, previous);
            } else {
                System.clearProperty(AnalysisApplication.MARKER_PROPERTY);
            }
        }
    }

    /** A jar with a manifest, with the {@code Class-Path} attribute when given. */
    private static Path jar(Path path, String classPath) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (classPath != null) {
            manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath);
        }
        try (OutputStream out = Files.newOutputStream(path); JarOutputStream jar = new JarOutputStream(out, manifest)) {
            // only the manifest
            jar.finish();
        }
        return path.toAbsolutePath().normalize();
    }

    /** The engine wrapper bundle as the fragment sees it: its name and version. */
    private static Bundle host(String version) {
        return (Bundle) Proxy.newProxyInstance(EnginePluginsTest.class.getClassLoader(), new Class<?>[] { Bundle.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getSymbolicName" -> "iped.rcp.libs";
                    case "getVersion" -> Version.parseVersion(version);
                    case "toString" -> "iped.rcp.libs host";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
