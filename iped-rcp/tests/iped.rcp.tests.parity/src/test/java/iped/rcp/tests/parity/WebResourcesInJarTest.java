package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * T128 (2/2) — the web resources of the viewers ({@code ipedshim.js},
 * {@code ipedhighlight.js}, {@code ipedkeys.js}, {@code ipedtheme.css} and,
 * since T136, {@code ipedpdf.js} and {@code ipedpdf.css}) are in the jar of
 * {@code iped.rcp.viewers} next to its classes
 * ({@code source.. = src/main/java/,src/main/resources/} of its
 * {@code build.properties}; the {@code jar tf} of the Aceite), and so is the
 * pdf.js dist of T136 ({@code web/} in its {@code bin.includes}), without
 * source maps, sample PDF or scripting sandbox: in the jar the reactor builds
 * and in the {@code iped.rcp.viewers} jar of every platform of the
 * materialized product.
 */
class WebResourcesInJarTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebResourcesInJarTest.class);

    private static final List<String> ENTRIES = List.of("iped/rcp/viewers/web/ipedshim.js",
            "iped/rcp/viewers/web/ipedhighlight.js", "iped/rcp/viewers/web/ipedkeys.js",
            "iped/rcp/viewers/web/ipedtheme.css", "iped/rcp/viewers/web/ipedpdf.js", "iped/rcp/viewers/web/ipedpdf.css",
            "web/vendor/pdfjs/LICENSE", "web/vendor/pdfjs/build/pdf.mjs", "web/vendor/pdfjs/build/pdf.worker.mjs",
            "web/vendor/pdfjs/web/viewer.html", "web/vendor/pdfjs/web/viewer.mjs", "web/vendor/pdfjs/web/viewer.css",
            "web/vendor/pdfjs/web/locale/locale.json", "web/vendor/pdfjs/web/locale/pt-BR/viewer.ftl",
            "web/vendor/pdfjs/web/wasm/openjpeg.wasm");

    @Test
    void theWebResourcesAreInTheJarOfTheViewers() throws IOException {
        Path target = Path.of("..", "..", "bundles", "iped.rcp.viewers", "target").toAbsolutePath().normalize();
        List<Path> jars = new ArrayList<>();
        if (Files.isDirectory(target)) {
            try (Stream<Path> files = Files.list(target)) {
                files.filter(f -> f.getFileName().toString().matches("iped\\.rcp\\.viewers-.*\\.jar"))
                        .filter(f -> !f.getFileName().toString().contains("sources")).forEach(jars::add);
            }
        }
        assumeTrue(!jars.isEmpty(), "the bundle of the viewers is not built, skipping");
        Path root = MaterializedProduct.root();
        if (root != null) {
            for (Path plugins : MaterializedProduct.pluginFolders(root)) {
                try (Stream<Path> files = Files.list(plugins)) {
                    files.filter(f -> f.getFileName().toString().startsWith("iped.rcp.viewers_")
                            && f.getFileName().toString().endsWith(".jar")).forEach(jars::add);
                }
            }
        }
        for (Path jar : jars) {
            try (JarFile file = new JarFile(jar.toFile())) {
                for (String entry : ENTRIES) {
                    assertNotNull(file.getEntry(entry), entry + " in " + jar);
                    assertFalse(file.getEntry(entry).isDirectory());
                }
                // T136: the pdf.js dist goes without source maps, the sample PDF and the scripting sandbox
                file.stream().map(JarEntry::getName).filter(name -> name.startsWith("web/vendor/pdfjs/"))
                        .forEach(name -> assertFalse(name.endsWith(".map") || name.endsWith(".pdf")
                                || name.contains("sandbox") || name.contains("quickjs"), name + " in " + jar));
            }
        }
        LOGGER.info("T128 web resources {} in {}", ENTRIES, jars);
    }
}
