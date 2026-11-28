package iped.rcp.tests.parity;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

/**
 * Deterministic evidence folder for the case-creation equivalence test
 * (feature 005, T012): a few small files that exercise the main pipeline
 * stages of a built-in profile in about a minute of processing.
 *
 * <ul>
 * <li>{@value #REPORT}: English text with known keywords, an e-mail address
 * and a URL (parsing, content indexing, regex extraction);</li>
 * <li>{@value #REPORT_COPY}: byte-identical copy of the report (two items
 * sharing a hash);</li>
 * <li>{@value #NOTES_PT}: Portuguese text (language detection);</li>
 * <li>{@value #PAGE}: HTML page with a title and a link (HTML parser);</li>
 * <li>{@value #IMAGE}: PNG gradient written with ImageIO (image metadata,
 * thumbnail, similarity features);</li>
 * <li>{@value #ZIP}: zip holding {@value #ZIP_ENTRY_NAME} (container
 * expansion into a virtual folder and a subitem).</li>
 * </ul>
 *
 * <p>
 * All bytes are fixed (ASCII text, zip entry with a fixed local time), so
 * every hash is known in advance: {@link #create(Path)} returns the expected
 * MD5 of each file and of the zip entry, keyed by the item path relative to
 * the evidence root as IPED builds it ({@code /} separators, {@code >>} after
 * a container).
 */
final class EquivalenceEvidence {

    /** Keyword in the report (twice), its copy, the HTML page and the zip entry. */
    static final String KEYWORD = "zebracorn";

    /** Keyword in the Portuguese notes and in the zip entry. */
    static final String ZIP_KEYWORD = "quokkaline";

    static final String REPORT = "docs/report.txt";
    static final String REPORT_COPY = "dup/report-copy.txt";
    static final String NOTES_PT = "docs/notas.txt";
    static final String PAGE = "web/page.html";
    static final String IMAGE = "images/gradient.png";
    static final String ZIP = "archive/bundle.zip";
    static final String ZIP_ENTRY_NAME = "inner/readme.txt";

    /** Item path of the zip entry once the container is expanded. */
    static final String ZIP_ENTRY = ZIP + ">>" + ZIP_ENTRY_NAME;

    private static final String REPORT_TEXT = "IPED case-creation equivalence evidence (feature 005, T012).\n"
            + "Keyword: " + KEYWORD + " appears twice in this report: " + KEYWORD + ".\n"
            + "Contact: alice.equivalence@example.com\n"
            + "Reference: https://www.example.org/equivalence/report\n";

    private static final String NOTES_PT_TEXT = "Este documento descreve a evidencia de teste usada para comparar "
            + "o caso criado pelo assistente com o caso criado pela linha de comando. "
            + "A palavra-chave " + ZIP_KEYWORD + " aparece neste texto.\n";

    private static final String PAGE_HTML = "<!DOCTYPE html>\n"
            + "<html><head><meta charset=\"utf-8\"><title>Equivalence page</title></head>\n"
            + "<body><h1>" + KEYWORD + " index</h1>"
            + "<p>See <a href=\"https://www.example.org/linked\">the linked page</a>.</p></body></html>\n";

    private static final String ZIP_ENTRY_TEXT = "Text inside the zip: " + ZIP_KEYWORD + " and " + KEYWORD + ".\n";

    /** Fixed DOS (local) time of the zip entry, so the zip bytes never change. */
    private static final LocalDateTime ZIP_ENTRY_TIME = LocalDateTime.of(2024, 1, 15, 10, 30, 0);

    private EquivalenceEvidence() {
    }

    /**
     * Writes the evidence files under {@code root} (created if missing).
     *
     * @return expected upper-case MD5 per item path relative to {@code root},
     *         including the zip entry ({@link #ZIP_ENTRY})
     */
    static Map<String, String> create(Path root) throws IOException {
        Map<String, String> md5 = new TreeMap<>();
        byte[] report = ascii(REPORT_TEXT);
        md5.put(REPORT, write(root, REPORT, report));
        md5.put(REPORT_COPY, write(root, REPORT_COPY, report));
        md5.put(NOTES_PT, write(root, NOTES_PT, ascii(NOTES_PT_TEXT)));
        md5.put(PAGE, write(root, PAGE, ascii(PAGE_HTML)));
        md5.put(IMAGE, write(root, IMAGE, gradientPng()));
        byte[] entry = ascii(ZIP_ENTRY_TEXT);
        md5.put(ZIP, write(root, ZIP, zip(ZIP_ENTRY_NAME, entry)));
        md5.put(ZIP_ENTRY, md5Hex(entry));
        return md5;
    }

    private static String write(Path root, String relativePath, byte[] bytes) throws IOException {
        Path file = root.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        return md5Hex(bytes);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    /** 64x48 RGB gradient: large enough for thumbnails and similarity features. */
    private static byte[] gradientPng() throws IOException {
        BufferedImage image = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, ((x * 4) << 16) | ((y * 5) << 8) | ((x + y) * 2));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            throw new IOException("No ImageIO PNG writer available");
        }
        return out.toByteArray();
    }

    private static byte[] zip(String entryName, byte[] content) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            ZipEntry entry = new ZipEntry(entryName);
            entry.setTimeLocal(ZIP_ENTRY_TIME);
            zip.putNextEntry(entry);
            zip.write(content);
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    static String md5Hex(byte[] bytes) {
        try {
            return HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("MD5").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 not available", e);
        }
    }
}
