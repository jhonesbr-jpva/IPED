package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import iped.rcp.core.bfac.BfacClientSettings;
import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ClassRefs;
import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ConstantPoolReader;
import iped.rcp.views.ResultMenu;

/**
 * Task T114 (inventory EX-05): the context menu of the results table and of
 * the gallery decides whether it shows "Open BFAC Client" without a class of
 * the client layer of {@code iped-bfac} ({@code iped/bfac/**}): the static
 * initializer of {@code BfacApiClient} sets
 * {@code jdk.internal.httpclient.disableHostnameVerification} for the whole
 * JVM, so only the BFAC window, when it opens, loads the client. Reads the
 * constant pool of {@link ResultMenu} (with its nested classes) and of
 * {@link BfacClientSettings}, as the toolkit scan of T121 does.
 */
class BfacMenuClientFreeTest {

    @Test
    void theMenuAndItsSettingsReferenceNoClassOfTheClientLayer() throws Exception {
        TreeMap<String, List<String>> found = new TreeMap<>();
        int classes = 0;
        for (Class<?> type : new Class<?>[] { ResultMenu.class, BfacClientSettings.class }) {
            for (byte[] bytes : classFiles(type)) {
                ClassRefs refs = ConstantPoolReader.read(bytes);
                classes++;
                List<String> client = new ArrayList<>();
                for (String name : refs.types()) {
                    if (name.startsWith("iped/bfac/")) {
                        client.add(name);
                    }
                }
                for (String text : refs.strings()) {
                    if (text.startsWith("iped.bfac.") || text.startsWith("iped/bfac/")) {
                        client.add(text);
                    }
                }
                if (!client.isEmpty()) {
                    found.put(refs.name(), client);
                }
            }
        }
        assertTrue(classes >= 2, "the classes were read: " + classes);
        assertTrue(found.isEmpty(), "classes of the menu path that reference the client layer: " + found);
        System.out.println("T114 menu path: " + classes + " classes (ResultMenu with its nested classes and"
                + " BfacClientSettings) reference no class of iped-bfac");
    }

    /** The class file of {@code type} and those of its nested classes, from its jar or folder. */
    private static List<byte[]> classFiles(Class<?> type) throws IOException, URISyntaxException {
        String prefix = type.getName().replace('.', '/');
        Path location = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<byte[]> files = new ArrayList<>();
        if (Files.isDirectory(location)) {
            Path folder = location.resolve(prefix).getParent();
            String simple = type.getSimpleName();
            try (Stream<Path> paths = Files.list(folder)) {
                for (Path path : paths.toList()) {
                    String name = path.getFileName().toString();
                    if (name.equals(simple + ".class") || name.startsWith(simple + "$") && name.endsWith(".class")) {
                        files.add(Files.readAllBytes(path));
                    }
                }
            }
        } else {
            try (JarFile jar = new JarFile(location.toFile())) {
                for (Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements();) {
                    JarEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (name.equals(prefix + ".class") || name.startsWith(prefix + "$") && name.endsWith(".class")) {
                        try (InputStream in = jar.getInputStream(entry)) {
                            files.add(in.readAllBytes());
                        }
                    }
                }
            }
        }
        assertFalse(files.isEmpty(), "no class file of " + type.getName() + " in " + location);
        return files;
    }
}
