package iped.rcp.tests.parity;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.jar.JarFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.SleuthkitNativeLibrary;
import iped.utils.UTF8Properties;

/**
 * The native library of the Sleuthkit in the plain JVMs of this module outside
 * Windows (task T239, inventory CI-13): the one of the jar of
 * {@code tskJarPath} of the case copy, as the product and the legacy UI take
 * it, whatever {@code org.sleuthkit:sleuthkit} jar the local Maven repository
 * holds (the one of the IPED repository has only the library of Windows).
 *
 * <p>
 * The product adds that jar to the class space of the Sleuthkit datamodel
 * through a fragment ({@link SleuthkitNativeLibrary}), which needs OSGi. The
 * JVMs of this harness run the engine on a flat class path, and the class
 * initializer of {@code SleuthkitJNI} looks for the library only through
 * {@code SleuthkitJNI.class.getResource} ({@code LibraryUtils}), so:
 * <ul>
 * <li>a child JVM ({@link ChildClassPath#start(ProcessBuilder)}) gets the jar
 * at the end of its class path, after the jars of the class path of this JVM,
 * as the legacy {@code Bootstrap} appends it to the class path of the JVM of
 * the Swing UI and the engine to the one of each {@code SleuthkitServer}, and
 * {@code LibraryUtils} finds the library there;</li>
 * <li>the class path of the surefire JVM is fixed when it starts: before its
 * first test ({@link SleuthkitLibraryStart}), the library is extracted from
 * the jar and loaded by this class, which shares the class loader of
 * {@code SleuthkitJNI} (the system class loader of the flat class path), so
 * the native methods of {@code SleuthkitJNI} find it. {@code LibraryUtils}
 * still prints that it found no library in the jar of the class path.</li>
 * </ul>
 * The jar is the {@code tskJarPath} of the {@code LocalConfig.txt} of the case
 * copy ({@code -Dcase.dir}, else {@code -Dcase.dir2}), else of the processing
 * release ({@code -Diped.install.dir}), when the file exists and holds the
 * library of this system. On Windows, where the engine ignores
 * {@code tskJarPath}, and when the class path already has the library of this
 * system (a jar of the Sleuthkit built for it in the local Maven repository),
 * nothing changes.
 */
public final class TskJarOfCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(TskJarOfCase.class);

    private static final Object LOCK = new Object();

    /** The jar, once looked for; null before. Guarded by {@link #LOCK}. */
    private static Optional<Path> jar;

    /** Whether {@link #loadInThisJvm()} already ran. Guarded by {@link #LOCK}. */
    private static boolean loadAttempted;

    private TskJarOfCase() {
    }

    /**
     * The jar of {@code tskJarPath} of the case copy, outside Windows, when it
     * holds the library of this system and the class path does not.
     *
     * @return the jar, absolute, or empty when nothing is needed or found
     */
    public static Optional<Path> jar() {
        synchronized (LOCK) {
            if (jar == null) {
                jar = find();
            }
            return jar;
        }
    }

    /**
     * {@code classPath} for a child JVM: followed by the jar of {@link #jar()}
     * when there is one and the class path does not name it yet.
     */
    static String childClassPath(String classPath) {
        Optional<Path> found = jar();
        if (found.isEmpty()) {
            return classPath;
        }
        String entry = found.get().toString();
        if (Arrays.asList(classPath.split(File.pathSeparator)).contains(entry)) {
            return classPath;
        }
        return classPath.isEmpty() ? entry : classPath + File.pathSeparator + entry;
    }

    /**
     * Loads the library of the jar of {@link #jar()} in this JVM, once, from
     * this class, which must share the class loader of {@code SleuthkitJNI}.
     * A library that cannot be loaded is logged: the cases of the tests then
     * fail to open with the error of the engine.
     */
    static void loadInThisJvm() {
        synchronized (LOCK) {
            if (loadAttempted) {
                return;
            }
            loadAttempted = true;
            Optional<Path> found = jar();
            if (found.isEmpty()) {
                return;
            }
            Class<?> jni;
            try {
                jni = Class.forName(SleuthkitNativeLibrary.JNI_CLASS, false, TskJarOfCase.class.getClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                LOGGER.warn("T239: no Sleuthkit datamodel on the class path, its native library was not loaded", e);
                return;
            }
            if (jni.getClassLoader() != TskJarOfCase.class.getClassLoader()) {
                LOGGER.warn("T239: {} has another class loader than this harness; its native library was not loaded",
                        SleuthkitNativeLibrary.JNI_CLASS);
                return;
            }
            String platform = platform();
            Path folder = null;
            Path library = null;
            try {
                String entry = SleuthkitNativeLibrary.libraryEntry(found.get(), platform).orElseThrow();
                folder = Files.createTempDirectory("iped-rcp-tsk-jni-");
                library = folder.resolve(entry.substring(entry.lastIndexOf('/') + 1));
                try (JarFile file = new JarFile(found.get().toFile(), false);
                        InputStream in = file.getInputStream(file.getJarEntry(entry))) {
                    Files.copy(in, library);
                }
                // from this class: the library belongs to its class loader, the one of SleuthkitJNI
                System.load(library.toString());
                LOGGER.info("T239: native library {} of the Sleuthkit jar {} (tskJarPath of the case copy) loaded in"
                        + " this JVM", entry, found.get());
            } catch (IOException | RuntimeException | UnsatisfiedLinkError e) {
                LOGGER.warn("T239: could not load the native library of the Sleuthkit jar {}", found.get(), e);
            } finally {
                // outside Windows a loaded library stays mapped once its file is gone
                deleteQuietly(library);
                deleteQuietly(folder);
            }
        }
    }

    private static Optional<Path> find() {
        String osName = System.getProperty("os.name", "");
        if (SleuthkitNativeLibrary.isWindows(osName)) {
            return Optional.empty();
        }
        String platform = platform();
        String visible = onClassPath(platform);
        if (visible != null) {
            LOGGER.info("T239: the class path of this JVM already has the native library {} of the Sleuthkit", visible);
            return Optional.empty();
        }
        for (Path localConfig : localConfigs()) {
            Optional<Path> candidate = tskJarPath(localConfig);
            if (candidate.isEmpty()) {
                continue;
            }
            try {
                if (SleuthkitNativeLibrary.libraryEntry(candidate.get(), platform).isPresent()) {
                    LOGGER.info("T239: the native library of the Sleuthkit comes from {} (tskJarPath of {})",
                            candidate.get(), localConfig);
                    return candidate;
                }
                LOGGER.warn("T239: the Sleuthkit jar {} (tskJarPath of {}) has no native library for {}",
                        candidate.get(), localConfig, platform);
            } catch (IOException e) {
                LOGGER.warn("T239: could not read the Sleuthkit jar {} (tskJarPath of {})", candidate.get(),
                        localConfig, e);
            }
        }
        return Optional.empty();
    }

    private static String platform() {
        return SleuthkitNativeLibrary.platform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
    }

    /** The library of {@code platform} the class path of this JVM gives {@code SleuthkitJNI}, or null. */
    private static String onClassPath(String platform) {
        try {
            Class<?> jni = Class.forName(SleuthkitNativeLibrary.JNI_CLASS, false, TskJarOfCase.class.getClassLoader());
            return SleuthkitNativeLibrary.visibleLibrary(jni::getResource, platform);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    /** The {@code LocalConfig.txt} files that may name the jar, in their order. */
    private static List<Path> localConfigs() {
        List<Path> files = new ArrayList<>();
        for (String property : List.of("case.dir", "case.dir2")) {
            String dir = System.getProperty(property);
            if (isSet(dir)) {
                files.add(Path.of(dir, "iped", "LocalConfig.txt"));
            }
        }
        String install = System.getProperty("iped.install.dir");
        if (isSet(install)) {
            files.add(Path.of(install, "LocalConfig.txt"));
        }
        return files;
    }

    /** The {@code tskJarPath} of a {@code LocalConfig.txt} when the file it names exists. */
    private static Optional<Path> tskJarPath(Path localConfig) {
        if (!Files.isRegularFile(localConfig)) {
            return Optional.empty();
        }
        UTF8Properties properties = new UTF8Properties();
        try {
            properties.load(localConfig.toFile());
        } catch (IOException e) {
            LOGGER.warn("T239: could not read {}", localConfig, e);
            return Optional.empty();
        }
        String value = properties.getProperty("tskJarPath");
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        Path path = Path.of(value.trim()).toAbsolutePath().normalize();
        return Files.isRegularFile(path) ? Optional.of(path) : Optional.empty();
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank() && !value.contains("${");
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            path.toFile().deleteOnExit();
        }
    }
}
