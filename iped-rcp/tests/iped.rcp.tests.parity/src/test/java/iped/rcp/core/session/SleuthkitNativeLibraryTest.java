package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleException;

import iped.rcp.core.session.SleuthkitNativeLibrary.ClassSpace;
import iped.rcp.core.session.SleuthkitNativeLibrary.Outcome;

/**
 * Task T239 (inventory CI-13): the parts of {@link SleuthkitNativeLibrary}
 * that need no OSGi framework. The library is looked for in the jar of
 * {@code tskJarPath} as {@code LibraryUtils} of the Sleuthkit looks for it in
 * the class space of {@code SleuthkitJNI} (the platform folder, the
 * extensions in its order); the jar is added to that class space only outside
 * Windows, when the class space has no library of this system and the jar has
 * one; the fragments of the jar are a kind of their own, which the stale
 * cleanup of the engine plugins never removes. The fragment in a framework is
 * {@code SleuthkitJarFrameworkTest}.
 */
class SleuthkitNativeLibraryTest {

    private static final String LINUX_SO = "NATIVELIBS/amd64/linux/libtsk_jni.so";
    private static final String WIN_DLL = "NATIVELIBS/amd64/win/libtsk_jni.dll";
    private static final String WIN32_DLL = "NATIVELIBS/x86_64/win/libtsk_jni.dll";

    @TempDir
    Path folder;

    @Test
    void thePlatformIsTheFolderLibraryUtilsLooksIn() {
        assertEquals("amd64/linux", SleuthkitNativeLibrary.platform("Linux", "amd64"));
        assertEquals("aarch64/linux", SleuthkitNativeLibrary.platform("Linux", "aarch64"));
        assertEquals("amd64/win", SleuthkitNativeLibrary.platform("Windows 11", "amd64"));
        assertEquals("x86_64/mac", SleuthkitNativeLibrary.platform("Mac OS X", "x86_64"));
        assertEquals("amd64/freebsd", SleuthkitNativeLibrary.platform("FreeBSD", "AMD64"));
        // LibraryUtils takes only "Linux" itself as Linux
        assertEquals("amd64/linux-like", SleuthkitNativeLibrary.platform("Linux-like", "amd64"));
        assertEquals(List.of("NATIVELIBS/amd64/linux/libtsk_jni.so", "NATIVELIBS/amd64/linux/libtsk_jni.dylib",
                "NATIVELIBS/amd64/linux/libtsk_jni.dll", "NATIVELIBS/amd64/linux/libtsk_jni.jnilib"),
                SleuthkitNativeLibrary.libraryNames("amd64/linux"), "the extensions of LibraryUtils, in its order");
    }

    @Test
    void windowsIsTheOneOfTheEngine() {
        assertTrue(SleuthkitNativeLibrary.isWindows("Windows 11"));
        assertTrue(SleuthkitNativeLibrary.isWindows("Windows Server 2022"));
        assertFalse(SleuthkitNativeLibrary.isWindows("Linux"));
        assertFalse(SleuthkitNativeLibrary.isWindows("Mac OS X"));
        assertFalse(SleuthkitNativeLibrary.isWindows(null));
    }

    @Test
    void theLibraryIsFoundInTheJar() throws IOException {
        Path linux = jar("linux.jar", LINUX_SO, "NATIVELIBS/x86_64/linux/libtsk_jni.so");
        assertEquals(Optional.of(LINUX_SO), SleuthkitNativeLibrary.libraryEntry(linux, "amd64/linux"));
        assertEquals(Optional.empty(), SleuthkitNativeLibrary.libraryEntry(linux, "aarch64/linux"));

        // the jar of the IPED Maven repository: the library of Windows only
        Path official = jar("official.jar", WIN_DLL, WIN32_DLL);
        assertEquals(Optional.empty(), SleuthkitNativeLibrary.libraryEntry(official, "amd64/linux"));
        assertEquals(Optional.of(WIN_DLL), SleuthkitNativeLibrary.libraryEntry(official, "amd64/win"));

        // the first extension of LibraryUtils wins
        Path both = jar("both.jar", "NATIVELIBS/amd64/linux/libtsk_jni.dylib", LINUX_SO);
        assertEquals(Optional.of(LINUX_SO), SleuthkitNativeLibrary.libraryEntry(both, "amd64/linux"));
    }

    @Test
    void nothingIsDoneOnWindows() throws IOException {
        Path linux = jar("linux.jar", LINUX_SO);
        List<Path> added = new ArrayList<>();
        assertEquals(Outcome.WINDOWS, SleuthkitNativeLibrary.prepare("Windows 11", "amd64", linux, name -> null,
                recorder(added, true)));
        assertEquals(List.of(), added, "no fragment on Windows");
        if (SleuthkitNativeLibrary.isWindows(System.getProperty("os.name"))) {
            // the session's entry point in this JVM: nothing to do, whatever the configuration
            assertDoesNotThrow(SleuthkitNativeLibrary::prepareConfigured);
        }
    }

    @Test
    void theJarIsAddedWhenTheClassSpaceHasNoLibraryOfThisSystem() throws IOException {
        Path linux = jar("linux.jar", LINUX_SO);
        AtomicBoolean visible = new AtomicBoolean();
        List<Path> added = new ArrayList<>();
        ClassSpace classSpace = jar -> {
            added.add(jar);
            visible.set(true);
            return true;
        };
        assertEquals(Outcome.ADDED, SleuthkitNativeLibrary.prepare("Linux", "amd64", linux, lookup(visible, LINUX_SO),
                classSpace));
        assertEquals(List.of(linux), added);
    }

    @Test
    void aClassSpaceThatHasTheLibraryIsLeftAsItIs() throws IOException {
        Path linux = jar("linux.jar", LINUX_SO);
        List<Path> added = new ArrayList<>();
        // a jar of the Sleuthkit built for this system embedded in the bundle
        assertEquals(Outcome.ALREADY_THERE, SleuthkitNativeLibrary.prepare("Linux", "amd64", linux,
                lookup(new AtomicBoolean(true), LINUX_SO), recorder(added, true)));
        assertEquals(List.of(), added);
    }

    @Test
    void aJarWithoutTheLibraryOfThisSystemIsNotAdded() throws IOException {
        List<Path> added = new ArrayList<>();
        Path official = jar("official.jar", WIN_DLL, WIN32_DLL);
        assertEquals(Outcome.NOT_IN_JAR, SleuthkitNativeLibrary.prepare("Linux", "amd64", official, name -> null,
                recorder(added, true)));
        Path notAJar = Files.writeString(folder.resolve("broken.jar"), "not a jar", StandardCharsets.UTF_8);
        assertEquals(Outcome.NOT_IN_JAR, SleuthkitNativeLibrary.prepare("Linux", "amd64", notAJar, name -> null,
                recorder(added, true)));
        assertEquals(Outcome.NOT_IN_JAR, SleuthkitNativeLibrary.prepare("Linux", "amd64",
                folder.resolve("missing.jar"), name -> null, recorder(added, true)));
        assertEquals(List.of(), added);
    }

    @Test
    void outsideOsgiOrAfterAFailureNothingIsAdded() throws IOException {
        Path linux = jar("linux.jar", LINUX_SO);
        List<Path> added = new ArrayList<>();
        assertEquals(Outcome.NOT_ADDED, SleuthkitNativeLibrary.prepare("Linux", "amd64", linux, name -> null,
                recorder(added, false)), "no class space to add it to");
        assertEquals(Outcome.NOT_ADDED, SleuthkitNativeLibrary.prepare("Linux", "amd64", linux, name -> null, jar -> {
            throw new BundleException("not attached", BundleException.RESOLVE_ERROR);
        }), "a fragment that failed");
        assertEquals(Outcome.NOT_ADDED, SleuthkitNativeLibrary.prepare("Linux", "amd64", linux, name -> null,
                recorder(added, true)), "added, but the library is not visible");
    }

    @Test
    void theFragmentsOfTheJarAreAKindOfTheirOwn() {
        EnginePlugins.FragmentKind kind = SleuthkitNativeLibrary.FRAGMENTS;
        EnginePlugins.FragmentKind plugins = EnginePlugins.PLUGIN_FRAGMENTS;
        Bundle tskFragment = bundle(kind.namePrefix() + ".r1n1",
                "reference:file:/tmp/iped-temp1/" + kind.jarPrefix() + "r1n1-123.jar");
        Bundle pluginFragment = bundle(plugins.namePrefix() + ".r1n2",
                "reference:file:/tmp/iped-temp1/" + plugins.jarPrefix() + "r1n2-456.jar");
        assertTrue(EnginePlugins.isFragmentOf(kind, tskFragment));
        assertFalse(EnginePlugins.isFragmentOf(plugins, tskFragment), "the plugin cleanup keeps it");
        assertFalse(EnginePlugins.isEnginePluginFragment(tskFragment));
        assertTrue(EnginePlugins.isFragmentOf(plugins, pluginFragment));
        assertFalse(EnginePlugins.isFragmentOf(kind, pluginFragment), "its cleanup keeps the plugins");
        assertFalse(EnginePlugins.isFragmentOf(kind, bundle(kind.namePrefix() + ".r1n3",
                "reference:file:/tmp/other-" + kind.jarPrefix() + "r1n3.jar")), "a jar of another name");
        assertNull(kind.streamLocationPrefix(), "never installed from a stream");
    }

    /** A class space that records the jars added to it and says whether it took them. */
    private static ClassSpace recorder(List<Path> added, boolean takes) {
        return jar -> {
            added.add(jar);
            return takes;
        };
    }

    /** A resource lookup that finds {@code name} (absolute) while {@code visible} holds. */
    private static Function<String, URL> lookup(AtomicBoolean visible, String name) {
        return resource -> {
            if (!visible.get() || !resource.equals('/' + name)) {
                return null;
            }
            try {
                return URI.create("file:/" + name).toURL();
            } catch (MalformedURLException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    /** A jar with a manifest and the given entries, each holding its own name. */
    private Path jar(String name, String... entries) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        Path path = folder.resolve(name);
        try (OutputStream out = Files.newOutputStream(path); JarOutputStream jar = new JarOutputStream(out, manifest)) {
            for (String entry : entries) {
                jar.putNextEntry(new JarEntry(entry));
                jar.write(entry.getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return path;
    }

    /** A bundle with only a symbolic name and a location. */
    private static Bundle bundle(String symbolicName, String location) {
        return (Bundle) Proxy.newProxyInstance(SleuthkitNativeLibraryTest.class.getClassLoader(),
                new Class<?>[] { Bundle.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "getSymbolicName" -> symbolicName;
                    case "getLocation" -> location;
                    case "toString" -> symbolicName;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
