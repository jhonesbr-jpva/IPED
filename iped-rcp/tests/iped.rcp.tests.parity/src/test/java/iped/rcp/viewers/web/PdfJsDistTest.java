package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * T136 (user decision DS-01 (a); research R15.8, spike S2) — the pdf.js
 * 6.5.438 legacy dist that {@code iped.rcp.viewers} ships in
 * {@code web/vendor/pdfjs/} (the {@code pdfjs/} route of the local delivery):
 * <ul>
 * <li>every file is the file of {@code pdfjs-6.5.438-legacy-dist.zip}, byte
 * for byte (the manifest {@code pdfjs-dist.sha256} beside this test, written
 * from the zip of the release), and no other file is there;</li>
 * <li>the subset of task T136: no source map, no sample PDF, no scripting
 * sandbox ({@code pdf.sandbox.mjs} and the QuickJS engine only it loads,
 * {@code build/pdf.sandbox.mjs:2492} of the dist: scripting is off), only the
 * locales of the six desktop catalogs, at most 10.7 MB;</li>
 * <li>the files the page loads are there and the local delivery serves each
 * of them with a media type (a file without one would get 404);</li>
 * <li>pdf.js 6.5.438 has no {@code eval}: no {@code new Function} nor
 * {@code eval(} in the library, the worker and the viewer, and no
 * {@code isEvalSupported} option any more (CVE-2024-4367 was the font
 * {@code eval} of older versions); the policy of the page allows no
 * {@code 'unsafe-eval'} either.</li>
 * </ul>
 */
class PdfJsDistTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PdfJsDistTest.class);

    private static final Path DIST = Path.of("..", "..", "bundles", "iped.rcp.viewers", "web", "vendor", "pdfjs") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            .toAbsolutePath().normalize();
    private static final String MANIFEST = "/iped/rcp/viewers/web/pdfjs-dist.sha256"; //$NON-NLS-1$
    private static final long MAX_BYTES = 10_700_000L;
    private static final Pattern EVAL = Pattern.compile("[^A-Za-z0-9_$.]eval\\("); //$NON-NLS-1$
    private static final Set<String> LOCALES = Set.of("de", "en-US", "es-AR", "fr", "it", "pt-BR"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    private static final List<String> RUNTIME = List.of("build/pdf.mjs", "build/pdf.worker.mjs", //$NON-NLS-1$ //$NON-NLS-2$
            "web/viewer.html", "web/viewer.mjs", "web/viewer.css", "web/locale/locale.json", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "web/wasm/openjpeg.wasm", "web/wasm/jbig2.wasm", "web/wasm/qcms_bg.wasm", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "web/iccs/CGATS001Compat-v2-micro.icc", "web/standard_fonts/FoxitSerif.pfb", //$NON-NLS-1$ //$NON-NLS-2$
            "web/cmaps/UniJIS-UTF16-H.bcmap"); //$NON-NLS-1$

    @Test
    void theDistIsTheReleaseZipByteForByte() throws Exception {
        assumeTrue(Files.isDirectory(DIST), "the pdf.js dist is not in the source tree: " + DIST);
        Map<String, String[]> manifest = manifest();
        Map<String, Path> files = files();
        assertEquals(new TreeSet<>(manifest.keySet()), new TreeSet<>(files.keySet()), "the files of the dist");
        long total = 0;
        for (Map.Entry<String, Path> file : files.entrySet()) {
            byte[] bytes = Files.readAllBytes(file.getValue());
            String[] expected = manifest.get(file.getKey());
            assertEquals(expected[0], sha256(bytes), "sha256 of " + file.getKey());
            assertEquals(Long.parseLong(expected[1]), bytes.length, "size of " + file.getKey());
            total += bytes.length;
        }
        assertTrue(total <= MAX_BYTES, "the dist has " + total + " bytes");
        LOGGER.info("T136 pdf.js dist: {} files, {} bytes, equal to the release zip", files.size(), total); //$NON-NLS-1$
    }

    @Test
    void theDistIsTheSubsetOfT136() throws Exception {
        assumeTrue(Files.isDirectory(DIST), "the pdf.js dist is not in the source tree: " + DIST);
        Set<String> paths = files().keySet();
        for (String path : paths) {
            assertFalse(path.endsWith(".map"), "source map: " + path); //$NON-NLS-1$
            assertFalse(path.endsWith(".pdf"), "sample PDF: " + path); //$NON-NLS-1$
            assertFalse(path.contains("sandbox"), "scripting sandbox: " + path); //$NON-NLS-1$
            assertFalse(path.toLowerCase().contains("quickjs"), "QuickJS of the sandbox: " + path); //$NON-NLS-1$
        }
        Set<String> locales = new TreeSet<>();
        for (String path : paths) {
            String[] parts = path.split("/"); //$NON-NLS-1$
            if (parts.length == 4 && parts[0].equals("web") && parts[1].equals("locale")) { //$NON-NLS-1$ //$NON-NLS-2$
                locales.add(parts[2]);
                assertEquals("viewer.ftl", parts[3], path); //$NON-NLS-1$
            }
        }
        assertEquals(new TreeSet<>(LOCALES), locales, "the locales of the six desktop catalogs");
        JsonObject index = JsonParser.parseString(Files.readString(DIST.resolve("web/locale/locale.json"), //$NON-NLS-1$
                StandardCharsets.UTF_8)).getAsJsonObject();
        for (String locale : LOCALES) {
            String mapped = index.get(locale.toLowerCase()).getAsString();
            assertEquals(locale + "/viewer.ftl", mapped, "the l10n index names the shipped file of " + locale); //$NON-NLS-1$
        }
        for (String path : RUNTIME) {
            assertTrue(paths.contains(path), "missing " + path);
        }
    }

    @Test
    void theDeliveryServesEveryFileThePageLoads() throws Exception {
        assumeTrue(Files.isDirectory(DIST), "the pdf.js dist is not in the source tree: " + DIST);
        List<String> unserved = new ArrayList<>();
        for (String path : files().keySet()) {
            if (path.equals("LICENSE") || path.contains("/LICENSE")) { //$NON-NLS-1$ //$NON-NLS-2$
                continue; // license texts, never loaded by the page
            }
            List<String> segments = List.of(path.split("/")); //$NON-NLS-1$
            if (ContentServer.plainPath(segments) == null || ContentServer.resourceMediaType(path) == null) {
                unserved.add(path);
            }
        }
        assertTrue(unserved.isEmpty(), "files the pdfjs/ route would answer with 404: " + unserved);
        assertEquals("text/javascript; charset=UTF-8", ContentServer.resourceMediaType("build/pdf.worker.mjs")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("application/wasm", ContentServer.resourceMediaType("web/wasm/openjpeg.wasm")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("application/vnd.iccprofile", //$NON-NLS-1$
                ContentServer.resourceMediaType("web/iccs/CGATS001Compat-v2-micro.icc")); //$NON-NLS-1$
        // the class path the delivery reads them from (the jar of the bundle)
        try (InputStream in = ContentServer.class.getResourceAsStream(ContentServer.PDFJS_FOLDER + "web/viewer.html")) { //$NON-NLS-1$
            assertNotNull(in, "web/ of the bundle is on its class path (bin.includes)");
        }
    }

    @Test
    void pdfJsRunsNoEval() throws Exception {
        assumeTrue(Files.isDirectory(DIST), "the pdf.js dist is not in the source tree: " + DIST);
        for (String path : List.of("build/pdf.mjs", "build/pdf.worker.mjs", "build/pdf.renderer.mjs", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "web/viewer.mjs")) { //$NON-NLS-1$
            String code = Files.readString(DIST.resolve(path), StandardCharsets.UTF_8);
            assertFalse(code.contains("new Function("), "new Function in " + path); //$NON-NLS-1$
            assertFalse(EVAL.matcher(code).find(), "eval in " + path);
            assertFalse(code.contains("isEvalSupported"), "isEvalSupported in " + path); //$NON-NLS-1$
        }
        assertTrue(Files.readString(DIST.resolve("build/pdf.mjs"), StandardCharsets.UTF_8) //$NON-NLS-1$
                .contains("const api_version = \"6.5.438\";"), "pdf.js 6.5.438"); //$NON-NLS-1$
        assertFalse(ContentServer.CSP_PDFJS.contains("'unsafe-eval'"), ContentServer.CSP_PDFJS); //$NON-NLS-1$
    }

    private static Map<String, Path> files() throws IOException {
        Map<String, Path> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(DIST)) {
            walk.filter(Files::isRegularFile)
                    .forEach(file -> files.put(DIST.relativize(file).toString().replace('\\', '/'), file));
        }
        return files;
    }

    private static Map<String, String[]> manifest() throws IOException {
        Map<String, String[]> rows = new TreeMap<>();
        try (InputStream in = PdfJsDistTest.class.getResourceAsStream(MANIFEST)) {
            assertNotNull(in, "the manifest " + MANIFEST);
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) { //$NON-NLS-1$
                String row = line.strip();
                if (row.isEmpty() || row.startsWith("#")) { //$NON-NLS-1$
                    continue;
                }
                String[] fields = row.split(" ", 3); //$NON-NLS-1$
                rows.put(fields[2], new String[] { fields[0], fields[1] });
            }
        }
        return rows;
    }

    private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); //$NON-NLS-1$
    }
}
