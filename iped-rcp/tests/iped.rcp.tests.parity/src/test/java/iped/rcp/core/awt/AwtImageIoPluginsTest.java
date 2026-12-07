package iped.rcp.core.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.imageio.ImageReader;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T119 (inventory VW-20): the ImageIO service providers of the engine plugins
 * are registered with the registry of ImageIO once, from the service files
 * of the jars ({@code #} comments, blank lines), and a provider of a class the
 * registry already has is left as it is (registering it again would replace it
 * and drop its orderings). The JPEG 2000 reader of the real plugin in the
 * class loader of the engine is {@code EnginePluginsFrameworkTest}.
 */
class AwtImageIoPluginsTest {

    @TempDir
    Path folder;

    @Test
    void theServiceFilesListTheirClassesWithoutComments() throws IOException {
        String content = "# providers\n\n  a.b.First  # the first\nc.d.Second\n#c.d.Commented\n";
        assertEquals(List.of("a.b.First", "c.d.Second"),
                AwtImageIoPlugins.parseServiceFile(new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void theProvidersOfTheJarsAreRegisteredOnce() throws IOException {
        Path withProvider = jar(folder.resolve("reader.jar"), "META-INF/services/javax.imageio.spi.ImageReaderSpi",
                "# T119 test reader\n" + TestReaderSpi.class.getName() + "\n");
        Path withDuplicate = jar(folder.resolve("again.jar"), "META-INF/services/javax.imageio.spi.ImageReaderSpi",
                TestReaderSpi.class.getName() + "\n");
        Path withoutProvider = jar(folder.resolve("plain.jar"), "META-INF/services/other.Service", "x.Y\n");
        List<Path> jars = List.of(withProvider, withDuplicate, withoutProvider);
        assertEquals(List.of(TestReaderSpi.class.getName()), AwtImageIoPlugins.providerNames(jars));

        IIORegistry registry = IIORegistry.getDefaultInstance();
        ClassLoader loader = AwtImageIoPluginsTest.class.getClassLoader();
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        try {
            assertEquals(1, AwtImageIoPlugins.register(loader, jars), "registered");
            TestReaderSpi registered = registry.getServiceProviderByClass(TestReaderSpi.class);
            assertNotNull(registered);
            assertEquals(0, AwtImageIoPlugins.register(loader, jars), "already registered");
            assertSame(registered, registry.getServiceProviderByClass(TestReaderSpi.class), "left as it was");
            assertSame(context, Thread.currentThread().getContextClassLoader(), "context class loader restored");
            assertEquals(0, AwtImageIoPlugins.register(loader, List.of(withoutProvider)), "no provider");
        } finally {
            TestReaderSpi registered = registry.getServiceProviderByClass(TestReaderSpi.class);
            if (registered != null) {
                registry.deregisterServiceProvider(registered);
            }
        }
    }

    private static Path jar(Path path, String entry, String content) throws IOException {
        try (OutputStream out = Files.newOutputStream(path); JarOutputStream jar = new JarOutputStream(out)) {
            jar.putNextEntry(new JarEntry(entry));
            jar.write(content.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return path;
    }

    /** A reader provider that reads nothing. */
    public static final class TestReaderSpi extends ImageReaderSpi {

        public TestReaderSpi() {
            super("IPED", "1.0", new String[] { "t119test" }, new String[] { "t119test" },
                    new String[] { "image/x-t119-test" }, TestReaderSpi.class.getName() + "Reader",
                    new Class<?>[] { ImageInputStream.class }, null, false, null, null, null, null, false, null, null,
                    null, null);
        }

        @Override
        public boolean canDecodeInput(Object source) {
            return false;
        }

        @Override
        public ImageReader createReaderInstance(Object extension) {
            throw new UnsupportedOperationException("T119 test reader");
        }

        @Override
        public String getDescription(Locale locale) {
            return "T119 test reader";
        }
    }
}
