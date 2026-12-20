package iped.rcp.viewers.cad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.apache.tika.mime.MediaType;
import org.apache.tika.mime.MediaTypeRegistry;
import org.apache.tika.mime.MimeTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.viewers.CADViewer;

/**
 * Task T095, step 4/4 (inventory VW-08, VW-10 and VW-35): the rules of the
 * CAD viewer of the Preview that need no widget.
 * <ul>
 * <li>the types are those of the legacy {@code CADViewer.isSupportedType}
 * ({@code CADViewer.java:63-74}), compared with the legacy method itself — on
 * an instance made without the constructor, which builds Swing panels — for
 * every type and alias of the type registry of Tika and the literal types; the
 * DXF stays with the Office viewer, as the DXF line of the legacy list is
 * commented out;</li>
 * <li>the command runs the jar of CaffViewer of the installation
 * ({@code tools/caffviewer/caffviewer.jar}, the legacy {@code CAFFVIEWER_PATH})
 * with the Java runtime of the installation, else with the one of the UI
 * (divergence DV-20: the legacy ran the {@code java} of the PATH), each path one
 * argument; without the jar there is no external viewer;</li>
 * <li>the root of the installation is the {@code osgi.install.area}, or its
 * parent (the product lives in {@code <root>/ui/}), whichever holds the jar;
 * the test property replaces it.</li>
 * </ul>
 * The button, the copy and the notice are checked in the Preview by the SWTBot
 * {@code OfficeViewerTest} (leg {@code p_}), which never starts CaffViewer.
 */
class CadViewerRulesTest {

    private static final List<String> LITERALS = List.of("application/acad", "application/x-acad", //$NON-NLS-1$ //$NON-NLS-2$
            "application/autocad_dwg", "image/x-dwg", "application/dwg", "application/x-dwg", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "application/x-autocad", "image/vnd.dwg", "drawing/dwg", "image/vnd.dxf", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "image/vnd.dxf; format=ascii", "image/vnd.dwg; version=2000", "IMAGE/VND.DWG", "image/vnd.dwf", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "model/vnd.dwf", "image/png", "application/octet-stream", ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    @TempDir
    Path tmp;

    @Test
    void theTypesAreThoseOfTheLegacyViewer() throws Exception {
        CADViewer legacy = allocate(CADViewer.class);
        CadContentViewer viewer = new CadContentViewer();
        Set<String> types = new TreeSet<>(LITERALS);
        MediaTypeRegistry registry = MimeTypes.getDefaultMimeTypes().getMediaTypeRegistry();
        for (MediaType type : registry.getTypes()) {
            types.add(type.toString());
            for (MediaType alias : registry.getAliases(type)) {
                types.add(alias.toString());
            }
        }
        List<String> supported = new ArrayList<>();
        for (String type : types) {
            assertEquals(legacy.isSupportedType(type), viewer.supports(type), "isSupportedType " + type);
            if (viewer.supports(type)) {
                supported.add(type);
            }
        }
        assertEquals(CadContentViewer.TYPES, Set.copyOf(supported), "the legacy list, every type of it in the registry");
        assertFalse(viewer.supports("image/vnd.dxf"), "the DXF goes to the Office viewer"); //$NON-NLS-1$
        assertFalse(viewer.supports(null));
        System.out.println("T095 CAD types: " + types.size() + " compared, supported " + supported); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Test
    void theJarOfCaffViewerIsTheLegacyOne() throws Exception {
        Field path = CADViewer.class.getDeclaredField("CAFFVIEWER_PATH"); //$NON-NLS-1$
        path.setAccessible(true);
        assertEquals(path.get(null), CadLauncher.CAFFVIEWER_PATH);
    }

    @Test
    void theCommandRunsTheJarWithTheJavaOfTheInstallation() throws Exception {
        Path root = Files.createDirectories(tmp.resolve("an iped root")); //$NON-NLS-1$
        Path jar = touch(root.resolve(CadLauncher.CAFFVIEWER_PATH));
        Path javaExe = touch(root.resolve("jre/bin/java.exe")); //$NON-NLS-1$
        Path javaHome = tmp.resolve("the jvm of the ui"); //$NON-NLS-1$
        Path drawing = tmp.resolve("the session/cad-1.dwg"); //$NON-NLS-1$

        Optional<CadLauncher.Installation> windows = CadLauncher.at(root, javaHome, true);
        assertTrue(windows.isPresent());
        assertEquals(List.of(javaExe.toString(), "-jar", jar.toString(), drawing.toString()), //$NON-NLS-1$
                windows.get().command(drawing), "the Java of the installation (DV-20), one argument per path");
        assertEquals(root.toAbsolutePath().normalize(), windows.get().root());

        // without the Java of the installation (the Linux distribution model): the java of the UI
        Files.delete(javaExe);
        assertEquals(javaHome.resolve("bin").resolve("java.exe").toAbsolutePath().normalize(), //$NON-NLS-1$ //$NON-NLS-2$
                CadLauncher.at(root, javaHome, true).get().java());
        touch(root.resolve("jre/bin/java")); //$NON-NLS-1$
        assertEquals(root.resolve("jre/bin/java").toAbsolutePath().normalize(), //$NON-NLS-1$
                CadLauncher.at(root, javaHome, false).get().java(), "java, not java.exe, outside Windows");

        // without the jar: no external viewer
        Files.delete(jar);
        assertTrue(CadLauncher.at(root, javaHome, true).isEmpty());
        assertTrue(CadLauncher.at(null, javaHome, true).isEmpty());
    }

    @Test
    void theRootIsTheInstallAreaOrItsParent() throws Exception {
        Path root = Files.createDirectories(tmp.resolve("an iped root")); //$NON-NLS-1$
        Path ui = Files.createDirectories(root.resolve("ui")); //$NON-NLS-1$
        touch(root.resolve(CadLauncher.CAFFVIEWER_PATH));
        String savedArea = System.getProperty("osgi.install.area"); //$NON-NLS-1$
        String savedRoot = System.getProperty(CadLauncher.ROOT_PROP);
        try {
            System.clearProperty(CadLauncher.ROOT_PROP);
            // the product in <root>/ui/: the parent holds the jar
            System.setProperty("osgi.install.area", areaUrl(ui)); //$NON-NLS-1$
            assertEquals(root.toRealPath(), CadLauncher.installRoot().toRealPath());
            // the area itself holds it
            System.setProperty("osgi.install.area", areaUrl(root)); //$NON-NLS-1$
            assertEquals(root.toRealPath(), CadLauncher.installRoot().toRealPath());
            // neither: the area (no external viewer)
            Path empty = Files.createDirectories(tmp.resolve("empty/ui")); //$NON-NLS-1$
            System.setProperty("osgi.install.area", areaUrl(empty)); //$NON-NLS-1$
            assertEquals(empty.toRealPath(), CadLauncher.installRoot().toRealPath());
            assertTrue(CadLauncher.find().isEmpty());
            // the test property wins
            System.setProperty(CadLauncher.ROOT_PROP, root.toString());
            assertEquals(root.toAbsolutePath(), CadLauncher.installRoot());
            assertTrue(CadLauncher.find().isPresent());
        } finally {
            restore("osgi.install.area", savedArea); //$NON-NLS-1$
            restore(CadLauncher.ROOT_PROP, savedRoot);
        }
    }

    /** An Equinox area URL, not URL-encoded, as the launcher writes it. */
    private static String areaUrl(Path dir) {
        String path = dir.toAbsolutePath().toString().replace(File.separatorChar, '/');
        return "file:" + (path.startsWith("/") ? "" : "/") + path + "/"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static Path touch(Path file) throws Exception {
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] { 1 });
        return file;
    }

    static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader()); //$NON-NLS-1$
        Field field = unsafeClass.getDeclaredField("theUnsafe"); //$NON-NLS-1$
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return type.cast(unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type)); //$NON-NLS-1$
    }
}
