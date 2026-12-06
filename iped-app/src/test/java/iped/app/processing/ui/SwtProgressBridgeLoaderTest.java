package iped.app.processing.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.slf4j.LoggerFactory;

import iped.app.processing.ui.ProgressUiChooser.ProgressUi;
import iped.engine.util.UIPropertyListenerProvider;

/**
 * Class loader of the SWT progress window (task T098, item 6), built as
 * {@link SwtProgressBridge} builds it, under the arrangement of the release:
 * the parent class path carries an SWT older than the one of
 * {@code ui/progress} ({@code iped.jar} lists {@code lib/swt-4.527.jar}, the
 * SWT of {@code iped-viewers-impl}; here the same jar is a transitive
 * dependency of iped-app). With the former parent-first {@link URLClassLoader}
 * the window got that SWT and failed with {@link NoSuchMethodError} on
 * {@code Color(int, int, int)} in every update with task times.
 *
 * <p>
 * The test with the real SWT of {@code ui/progress} takes the jar of this
 * platform (win32 on Windows, GTK on Linux), in the {@code swt.version} of
 * {@code iped-rcp/pom.xml}, from the local Maven repository or its p2 cache,
 * and is skipped when none is there (a build of the root reactor alone); a
 * jar named by {@code -Diped.progress.test.swt.jar} must exist. The other
 * tests need no SWT jar but the one of the class path.
 */
public class SwtProgressBridgeLoaderTest {

    /** The pom of the RCP reactor, whose {@code swt.version} is the SWT the release ships in {@code ui/progress}. */
    private static final String RCP_POM = "../iped-rcp/pom.xml";

    /** Optional override: an SWT jar of a {@code ui/progress} folder, e.g. of a release. */
    private static final String SWT_JAR_PROP = "iped.progress.test.swt.jar";

    private static final String SWT = "org.eclipse.swt.SWT";

    private static final String COLOR = "org.eclipse.swt.graphics.Color";

    private static final String DISPLAY = "org.eclipse.swt.widgets.Display";

    private static final String WINDOW = "iped.rcp.progress.ProgressWindow";

    /** Counts the runs of the class initializer of the failing test window, across class loaders. */
    private static final String WINDOW_INIT_COUNT_PROP = "iped.progress.test.window.inits";

    /** The parent the bridge gives its loader, as in the processing JVM. */
    private static final ClassLoader PARENT = SwtProgressBridge.class.getClassLoader();

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void windowSwtComesFromTheProgressFolderAndSharedTypesFromTheParent() throws Exception {
        String version = progressSwtVersion();
        File swtJar = progressSwtJar(version);
        assumeTrue("no SWT " + version + " jar of ui/progress for this platform in the local Maven repository"
                + " (or -D" + SWT_JAR_PROP + ")", swtJar != null);
        Class<?> oldColor = oldSwtColorOfTheParent();
        File folder = progressFolder();
        File jar = new File(folder, swtJar.getName());
        Files.copy(swtJar.toPath(), jar.toPath());
        String jarUrl = jar.toURI().toURL().toExternalForm();
        try (URLClassLoader loader = SwtProgressBridge.newWindowLoader(folder)) {
            Class<?> swt = Class.forName(SWT, false, loader);
            Class<?> color = Class.forName(COLOR, false, loader);
            assertEquals(jarUrl, codeSource(swt));
            assertEquals(jarUrl, codeSource(color));
            assertSame(loader, color.getClassLoader());
            assertNotSame(oldColor, color);
            assertTrue("Color(int, int, int) of SWT " + version, hasRgbConstructor(color));
            assertSame("a repeated lookup answers the class already defined", color, loader.loadClass(COLOR));

            // SWT reads its own class file through its class loader (Library.isLoadable) and
            // extracts its native libraries from the root of its jar
            assertInJar(jarUrl, loader.getResource("org/eclipse/swt/internal/Library.class"));
            assertInJar(jarUrl, loader.getResource(firstRootNativeLibrary(jar)));

            // the types the window shares with the processing are the parent's Class objects
            for (Class<?> shared : List.of(UIPropertyListenerProvider.class, LoggerFactory.class)) {
                assertSame(shared.getName(), shared, Class.forName(shared.getName(), false, loader));
            }
        }
    }

    @Test
    public void swtNamesAreChildFirstAndOtherNamesParentFirst() throws Exception {
        oldSwtColorOfTheParent();
        Class<?> oldSwt = Class.forName(SWT, false, PARENT);
        File oldSwtJar = new File(oldSwt.getProtectionDomain().getCodeSource().getLocation().toURI());
        String oldNative = firstRootNativeLibrary(oldSwtJar);
        String swtClassFile = SWT.replace('.', '/') + ".class";
        String chooserClassFile = ProgressUiChooser.class.getName().replace('.', '/') + ".class";

        // a progress folder holding copies of names the parent also has
        File folder = progressFolder();
        File jar = new File(folder, "fixture.jar");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(swtClassFile, parentBytes(swtClassFile));
        entries.put(oldNative, "native library stand-in".getBytes(StandardCharsets.UTF_8));
        entries.put(chooserClassFile, parentBytes(chooserClassFile));
        writeJar(jar, entries);
        String jarUrl = jar.toURI().toURL().toExternalForm();

        try (URLClassLoader loader = SwtProgressBridge.newWindowLoader(folder)) {
            // under org.eclipse.swt.: the copy of the folder
            Class<?> swt = loader.loadClass(SWT);
            assertSame(loader, swt.getClassLoader());
            assertNotSame(oldSwt, swt);
            assertEquals(jarUrl, codeSource(swt));
            assertSame("a repeated lookup answers the class already defined", swt, loader.loadClass(SWT));
            assertSame(swt, Class.forName(SWT, false, loader));
            // under org.eclipse.swt. but missing from the folder: the parent's
            assertSame(Class.forName(DISPLAY, false, PARENT), loader.loadClass(DISPLAY));
            // outside the two prefixes: delegated to the parent, although the folder has a copy
            assertSame(ProgressUiChooser.class, loader.loadClass(ProgressUiChooser.class.getName()));
            assertSame(ProgressUiChooser.class, Class.forName(ProgressUiChooser.class.getName(), false, loader));

            // resources: SWT's and the native libraries at the jar root from the folder first
            assertInJar(jarUrl, loader.getResource(swtClassFile));
            assertInJar(jarUrl, loader.getResource(oldNative));
            List<URL> all = Collections.list(loader.getResources(swtClassFile));
            assertTrue(all.toString(), all.size() >= 2);
            assertInJar(jarUrl, all.get(0));
            assertNotInJar(jarUrl, all.get(1));
            // everything else from the parent
            assertNotInJar(jarUrl, loader.getResource(chooserClassFile));
            List<URL> chooser = Collections.list(loader.getResources(chooserClassFile));
            assertNotInJar(jarUrl, chooser.get(0));
            assertInJar(jarUrl, chooser.get(chooser.size() - 1));
        }
    }

    @Test
    public void childFirstNamesStopAtThePackageBoundaries() {
        for (String name : List.of("org.eclipse.swt.SWT", "org.eclipse.swt.graphics.Color",
                "org.eclipse.swt.internal.win32.OS", "iped.rcp.progress.ProgressWindow",
                "iped.rcp.progress.ProgressWindow$Row")) {
            assertTrue(name, ProgressWindowClassLoader.isChildFirstClass(name));
        }
        for (String name : List.of("org.eclipse.swtbot.swt.finder.SWTBot", "org.eclipse.core.runtime.Platform",
                "iped.rcp.progressive.Probe", "iped.rcp.core.session.CaseSession",
                "iped.engine.util.UIPropertyListenerProvider", "org.slf4j.LoggerFactory", "java.lang.String")) {
            assertFalse(name, ProgressWindowClassLoader.isChildFirstClass(name));
        }
        // the resources of the window come from the jar of its classes, as SWT's do
        for (String name : List.of("org/eclipse/swt/internal/Library.class",
                "org/eclipse/swt/internal/SWTMessages.properties", "iped/rcp/progress/ProgressWindow.class",
                "iped/rcp/progress/messages.properties", "swt-win32-4965r11.dll", "swt-gdip-win32-4965r11.dll",
                "WebView2Loader.dll", "libswt-pi3-gtk-4965r11.so", "libswt-pi-cocoa-4965r11.jnilib",
                "libswt-cocoa.dylib")) {
            assertTrue(name, ProgressWindowClassLoader.isChildFirstResource(name));
        }
        for (String name : List.of("version.txt", "about.html", "META-INF/MANIFEST.MF", "lib/swt-win32-4965r11.dll",
                "iped/rcp/progressive/Probe.class", "iped/rcp/core/plugin.properties", "iped/app/icon/stop.png",
                "org/eclipse/swtbot/x.dll")) {
            assertFalse(name, ProgressWindowClassLoader.isChildFirstResource(name));
        }
    }

    @Test
    public void missingOrBrokenProgressFolderKeepsTheLegacyFallback() throws Exception {
        assumeNoConfiguredFolder();
        // one install root per case: a root without a window is not looked up again
        File missing = tmp.newFolder("missing");
        assertEquals("no ui/progress", ProgressUi.LEGACY_FRAME,
                withDisplay(SwtProgressBridge.tryOpen(null, missing.getPath())));
        File empty = tmp.newFolder("empty");
        assertTrue(progressFolderOf(empty).mkdirs());
        assertEquals("empty ui/progress", ProgressUi.LEGACY_FRAME,
                withDisplay(SwtProgressBridge.tryOpen(null, empty.getPath())));

        // a jar that is no jar, and SWT without the window classes
        File broken = tmp.newFolder("broken");
        File folder = progressFolderOf(broken);
        assertTrue(folder.mkdirs());
        Files.write(new File(folder, "broken.jar").toPath(), "not a jar".getBytes(StandardCharsets.UTF_8));
        String swtClassFile = SWT.replace('.', '/') + ".class";
        writeJar(new File(folder, "swt-only.jar"), Map.of(swtClassFile, parentBytes(swtClassFile)));
        assertEquals("broken ui/progress", ProgressUi.LEGACY_FRAME,
                withDisplay(SwtProgressBridge.tryOpen(null, broken.getPath())));
        assertFalse(SwtProgressBridge.showStartupError("title", "message", broken.getPath()));
    }

    /**
     * The progress UI the processing chooses with a display for what the
     * bridge returned, as {@code Main.execute} passes it: without the window,
     * the legacy frame (T039; until T059).
     */
    private static ProgressUi withDisplay(AutoCloseable window) {
        return ProgressUiChooser.choose(false, window != null, false);
    }

    /**
     * A window whose class fails to initialize (a class initializer that
     * touches a display that is not there) is loaded once per install root:
     * the initializer error dialog after the failed open builds no second
     * class loader over the same jars, which could only fail again, with the
     * SWT natives already loaded by the first one, and logs no second warning.
     */
    @Test
    public void aWindowThatFailedToLoadIsNotLoadedAgainForTheSameRoot() throws Exception {
        assumeNoConfiguredFolder();
        File root = tmp.newFolder("failing");
        File folder = progressFolderOf(root);
        assertTrue(folder.mkdirs());
        writeJar(new File(folder, "iped.rcp.progress-test.jar"),
                Map.of(WINDOW.replace('.', '/') + ".class", failingWindowClass()));
        System.clearProperty(WINDOW_INIT_COUNT_PROP);
        try {
            assertNull("a window that fails to initialize", SwtProgressBridge.tryOpen(null, root.getPath()));
            assertEquals("runs of the class initializer of the window", "1",
                    System.getProperty(WINDOW_INIT_COUNT_PROP));
            assertFalse(SwtProgressBridge.showStartupError("title", "message", root.getPath()));
            assertNull(SwtProgressBridge.tryOpen(null, root.getPath()));
            assertEquals("the window was loaded again by a new class loader", "1",
                    System.getProperty(WINDOW_INIT_COUNT_PROP));
        } finally {
            System.clearProperty(WINDOW_INIT_COUNT_PROP);
        }
    }

    /**
     * Premise of the tests: the parent class path carries an SWT that predates
     * {@code Color(int, int, int)}, as the release does.
     */
    private static Class<?> oldSwtColorOfTheParent() {
        Class<?> color;
        try {
            color = Class.forName(COLOR, false, PARENT);
        } catch (ClassNotFoundException e) {
            throw new AssertionError("premise: the class path of iped-app carries the SWT 4.527 of"
                    + " iped-viewers-impl (lib/swt-4.527.jar in the release)", e);
        }
        assertFalse("premise: the SWT of the parent predates Color(int, int, int)", hasRgbConstructor(color));
        return color;
    }

    private static boolean hasRgbConstructor(Class<?> color) {
        try {
            color.getConstructor(int.class, int.class, int.class);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private File progressFolder() throws IOException {
        File folder = progressFolderOf(tmp.newFolder("install"));
        assertTrue(folder.mkdirs());
        return folder;
    }

    /** The {@code ui/progress} folder of an install root, where the bridge looks for the window. */
    private static File progressFolderOf(File root) {
        return new File(root, "ui" + File.separator + "progress");
    }

    private static void assumeNoConfiguredFolder() {
        assumeTrue("a progress UI folder is configured for this JVM",
                System.getProperty(SwtProgressBridge.PROGRESS_UI_DIR_PROP) == null
                        && System.getenv(SwtProgressBridge.PROGRESS_UI_DIR_ENV) == null);
    }

    /**
     * Class file of a stand-in {@value #WINDOW} whose class initializer counts
     * its runs in {@value #WINDOW_INIT_COUNT_PROP} and fails, as one that
     * touches a display that is not there.
     */
    private byte[] failingWindowClass() throws IOException {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        assertNotNull("the tests run on a JDK", javac);
        String simpleName = WINDOW.substring(WINDOW.lastIndexOf('.') + 1);
        File source = new File(tmp.newFolder("window-src"), simpleName + ".java");
        String code = "package " + WINDOW.substring(0, WINDOW.lastIndexOf('.')) + ";\n" //
                + "public class " + simpleName + " {\n" //
                + "    static {\n" //
                + "        String count = \"" + WINDOW_INIT_COUNT_PROP + "\";\n" //
                + "        System.setProperty(count, String.valueOf(Integer.getInteger(count, 0) + 1));\n" //
                + "        if (!Boolean.getBoolean(\"iped.progress.test.window.works\")) {\n" //
                + "            throw new IllegalStateException(\"no display\");\n" //
                + "        }\n" //
                + "    }\n" //
                + "}\n";
        Files.writeString(source.toPath(), code, StandardCharsets.UTF_8);
        File classes = tmp.newFolder("window-classes");
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int exit = javac.run(null, errors, errors, "-d", classes.getPath(), "--release", "21", "-encoding", "UTF-8",
                source.getPath());
        assertEquals(errors.toString(StandardCharsets.UTF_8), 0, exit);
        return Files.readAllBytes(new File(classes, WINDOW.replace('.', '/') + ".class").toPath());
    }

    /**
     * The {@code swt.version} of the RCP reactor beside iped-app, read from
     * its pom so that a bump of the SWT of {@code ui/progress} reaches this
     * test.
     */
    private static String progressSwtVersion() throws IOException {
        File pom = new File(System.getProperty("basedir", "."), RCP_POM);
        assertTrue("the pom of the RCP reactor: " + pom.getAbsolutePath(), pom.isFile());
        Matcher version = Pattern.compile("<swt\\.version>\\s*([^<\\s]+)\\s*</swt\\.version>")
                .matcher(Files.readString(pom.toPath(), StandardCharsets.UTF_8));
        assertTrue("swt.version in " + pom.getAbsolutePath(), version.find());
        return version.group(1);
    }

    /**
     * @return the SWT jar of {@code ui/progress} for this platform, or
     *         {@code null}
     */
    private static File progressSwtJar(String version) {
        String override = System.getProperty(SWT_JAR_PROP);
        if (override != null && !override.isBlank()) {
            File jar = new File(override);
            assertTrue("-D" + SWT_JAR_PROP + " names no file: " + jar.getAbsolutePath(), jar.isFile());
            return jar;
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String bundle;
        if (os.startsWith("windows")) {
            bundle = "org.eclipse.swt.win32.win32.x86_64";
        } else if (os.startsWith("linux")) {
            bundle = "org.eclipse.swt.gtk.linux.x86_64";
        } else {
            // no ui/progress on other platforms (iped-rcp/CLAUDE.md, section 13)
            return null;
        }
        for (File repository : localRepositories()) {
            File maven = new File(repository, "org/eclipse/platform/" + bundle + "/" + version + "/" + bundle + "-"
                    + version + ".jar");
            if (maven.isFile()) {
                return maven;
            }
            File[] p2Versions = new File(repository, "p2/osgi/bundle/" + bundle)
                    .listFiles(dir -> dir.isDirectory() && dir.getName().startsWith(version + "."));
            if (p2Versions != null) {
                for (File p2Version : p2Versions) {
                    File p2 = new File(p2Version, bundle + "-" + p2Version.getName() + ".jar");
                    if (p2.isFile()) {
                        return p2;
                    }
                }
            }
        }
        return null;
    }

    private static List<File> localRepositories() {
        List<File> repositories = new ArrayList<>();
        String configured = System.getProperty("maven.repo.local");
        if (configured != null && !configured.isBlank()) {
            repositories.add(new File(configured));
        }
        repositories.add(new File(System.getProperty("user.home"), ".m2" + File.separator + "repository"));
        return repositories;
    }

    private static String firstRootNativeLibrary(File jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar)) {
            return zip.stream().map(ZipEntry::getName).filter(name -> name.matches("[^/]+\\.(dll|so|jnilib|dylib)"))
                    .findFirst().orElseThrow(() -> new AssertionError("no native library at the root of " + jar));
        }
    }

    private static byte[] parentBytes(String resource) throws IOException {
        try (InputStream in = PARENT.getResourceAsStream(resource)) {
            assertNotNull(resource, in);
            return in.readAllBytes();
        }
    }

    private static void writeJar(File jar, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
    }

    private static String codeSource(Class<?> cls) {
        CodeSource source = cls.getProtectionDomain().getCodeSource();
        return source == null ? null : source.getLocation().toExternalForm();
    }

    private static void assertInJar(String jarUrl, URL resource) {
        assertNotNull("resource of " + jarUrl, resource);
        assertTrue(resource + " in " + jarUrl, resource.toExternalForm().startsWith("jar:" + jarUrl + "!/"));
    }

    private static void assertNotInJar(String jarUrl, URL resource) {
        assertNotNull("resource outside " + jarUrl, resource);
        assertFalse(resource + " not in " + jarUrl, resource.toExternalForm().startsWith("jar:" + jarUrl + "!/"));
    }
}
