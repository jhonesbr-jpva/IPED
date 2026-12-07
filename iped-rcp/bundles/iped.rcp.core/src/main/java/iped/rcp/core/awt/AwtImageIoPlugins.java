package iped.rcp.core.awt;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import javax.imageio.spi.IIORegistry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers with ImageIO the service providers of the engine plugins (task
 * T119): readers, writers and stream providers the jars of the plugin folder
 * declare in {@code META-INF/services}, such as the JPEG 2000 reader of
 * {@code jai-imageio-jpeg2000} that {@code PDFTextParser} looks for and that
 * PDFBox uses to decode the JPX images of PDFs. In the legacy UI the jars were
 * on the class path of the JVM, and ImageIO registered their providers when
 * it started. In the RCP the plugins are added to the class loader of the
 * engine when the first case opens ({@code EnginePlugins}), after ImageIO may
 * have started.
 *
 * <p>
 * The registry of ImageIO registers, when it is first used, the providers its
 * thread context class loader sees. Should this be its first use, the context
 * class loader is the class loader of the engine meanwhile, as when the
 * engine (a parser) uses ImageIO first, so the providers embedded in the
 * engine are registered as before. A provider of a class the registry
 * already has is left as it is: registering it again would replace it and
 * drop its orderings.
 */
public final class AwtImageIoPlugins {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwtImageIoPlugins.class);

    /** The service files of the categories of the ImageIO registry. */
    static final List<String> SERVICE_FILES = List.of("META-INF/services/javax.imageio.spi.ImageReaderSpi", //$NON-NLS-1$
            "META-INF/services/javax.imageio.spi.ImageWriterSpi", //$NON-NLS-1$
            "META-INF/services/javax.imageio.spi.ImageTranscoderSpi", //$NON-NLS-1$
            "META-INF/services/javax.imageio.spi.ImageInputStreamSpi", //$NON-NLS-1$
            "META-INF/services/javax.imageio.spi.ImageOutputStreamSpi"); //$NON-NLS-1$

    private AwtImageIoPlugins() {
    }

    /**
     * Registers the ImageIO service providers declared by {@code jars},
     * loading them with {@code loader}.
     *
     * @return how many providers were registered
     */
    public static int register(ClassLoader loader, List<Path> jars) {
        List<String> names = providerNames(jars);
        if (names.isEmpty()) {
            return 0;
        }
        IIORegistry registry = registry(loader);
        int registered = 0;
        for (String name : names) {
            try {
                Class<?> type = Class.forName(name, true, loader);
                if (registry.getServiceProviderByClass(type) != null) {
                    continue;
                }
                registry.registerServiceProvider(type.getDeclaredConstructor().newInstance());
                registered++;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                LOGGER.warn("Could not register the ImageIO service provider {} of the engine plugins", name, e);
            }
        }
        return registered;
    }

    /** The registry of ImageIO, created with {@code loader} as the context class loader if it is its first use. */
    private static IIORegistry registry(ClassLoader loader) {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            return IIORegistry.getDefaultInstance();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    /**
     * The provider classes the jars declare in the service files of the
     * ImageIO categories (comments and blank lines skipped, each class once).
     */
    static List<String> providerNames(List<Path> jars) {
        Set<String> names = new LinkedHashSet<>();
        for (Path jar : jars) {
            try (JarFile file = new JarFile(jar.toFile())) {
                for (String service : SERVICE_FILES) {
                    JarEntry entry = file.getJarEntry(service);
                    if (entry != null) {
                        try (InputStream in = file.getInputStream(entry)) {
                            names.addAll(parseServiceFile(in));
                        }
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Could not read the ImageIO services of the engine plugin {}", jar, e);
            }
        }
        return new ArrayList<>(names);
    }

    /** The class names of a service file (UTF-8, {@code #} comments). */
    static List<String> parseServiceFile(InputStream in) throws IOException {
        List<String> names = new ArrayList<>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            int comment = line.indexOf('#');
            String name = (comment >= 0 ? line.substring(0, comment) : line).trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names;
    }
}
